import { createHmac } from 'node:crypto'
import { createServer, type IncomingMessage, type Server } from 'node:http'
import type { Duplex } from 'node:stream'
import { createRemoteJWKSet, jwtVerify } from 'jose'
import { type RawData, WebSocket, WebSocketServer } from 'ws'

/**
 * Passes WebRTC offers, answers and candidates between the two people of a confirmed appointment.
 * Rooms live in memory: there is one instance of this service.
 */
export interface Config {
  issuer: string
  jwksUri: string
  appointmentUri: string
  allowedOrigin: string
  turnSecret: string
  turnUrls: string[]
  turnTtlSeconds: number
  joinEarlySeconds: number
  authTimeoutMs: number
}

interface Appointment {
  patientId: string
  doctorId: string
  status: string
  startAt: string
  endAt: string
}

const RELAYED = new Set(['offer', 'answer', 'ice'])
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
const POLICY_VIOLATION = 1008
const MAX_BUFFERED = 256 * 1024

export function createSignalingServer(config: Config): Server {
  if (config.turnSecret.length < 16) throw new Error('TURN_SECRET needs at least 16 characters')
  const keys = createRemoteJWKSet(new URL(config.jwksUri))
  const rooms = new Map<string, Map<string, WebSocket>>()
  const requests = new Map<string, number>()

  /** Temporary TURN credentials, checked by coturn with the same secret (use-auth-secret). */
  function iceServers(userId: string) {
    const username = `${Math.floor(Date.now() / 1000) + config.turnTtlSeconds}:${userId}`
    const credential = createHmac('sha1', config.turnSecret).update(username).digest('base64')
    return [{ urls: config.turnUrls, username, credential }]
  }

  function send(socket: WebSocket, message: object) {
    if (socket.readyState !== WebSocket.OPEN) return
    // A peer that stops reading must not fill the memory.
    if (socket.bufferedAmount > MAX_BUFFERED) return socket.terminate()
    socket.send(JSON.stringify(message))
  }

  /** The room and user of an allowed caller, or null. */
  async function authorise(token: unknown, appointmentId: unknown) {
    if (typeof token !== 'string' || typeof appointmentId !== 'string' || !UUID.test(appointmentId)) return null
    // Same rules as the Java services: signed by Keycloak, for this API, for a known user.
    const { payload } = await jwtVerify(token, keys, {
      issuer: config.issuer,
      audience: 'telehealth-api',
      algorithms: ['RS256'],
      requiredClaims: ['exp', 'sub'],
    })
    const userId = payload.sub
    if (!userId) return null
    // Asked with the caller's own token, so appointment-service applies its rules too.
    const response = await fetch(`${config.appointmentUri}/api/appointments/${appointmentId}`, {
      headers: { Authorization: `Bearer ${token}` },
      signal: AbortSignal.timeout(5000),
    })
    if (!response.ok) return null
    const appointment = (await response.json()) as Appointment
    const now = Date.now()
    const participant = userId === appointment.patientId || userId === appointment.doctorId
    const open = now > Date.parse(appointment.startAt) - config.joinEarlySeconds * 1000
      && now < Date.parse(appointment.endAt) + 30 * 60_000
    return participant && appointment.status === 'CONFIRMED' && open
      ? { room: appointmentId.toLowerCase(), userId }
      : null
  }

  function join(socket: WebSocket, roomId: string, userId: string) {
    // Nothing here waits, so two arrivals cannot interleave and "joined" precedes "peer-joined".
    const room = rooms.get(roomId) ?? new Map<string, WebSocket>()
    rooms.set(roomId, room)
    const previous = room.get(userId)
    room.set(userId, socket)
    const peers = () => [...room].filter(([other]) => other !== userId).map(([, peer]) => peer)
    send(socket, { type: 'joined', peerPresent: peers().length > 0, iceServers: iceServers(userId) })
    peers().forEach((peer) => send(peer, { type: 'peer-joined' }))
    // A reconnect replaces the old tab.
    previous?.close(1000)

    socket.on('close', () => {
      if (room.get(userId) !== socket) return
      room.delete(userId)
      peers().forEach((peer) => send(peer, { type: 'peer-left' }))
      if (room.size === 0 && rooms.get(roomId) === room) rooms.delete(roomId)
    })

    return (type: string, payload: unknown) => {
      if (type === 'ping') send(socket, { type: 'pong' })
      else if (RELAYED.has(type)) peers().forEach((peer) => send(peer, { type, payload }))
    }
  }

  const sockets = new WebSocketServer({ noServer: true, maxPayload: 64 * 1024 }) // SDP offers are a few kilobytes

  sockets.on('connection', (socket) => {
    const timer = setTimeout(() => socket.close(POLICY_VIOLATION), config.authTimeoutMs)
    let joining = false
    let relay: ((type: string, payload: unknown) => void) | undefined
    // ws closes the socket itself; without a listener an oversized frame would end the process.
    socket.on('error', () => {})
    socket.on('close', () => clearTimeout(timer))

    async function handle(data: RawData) {
      const message = JSON.parse(data.toString()) as Record<string, unknown>
      const type = typeof message.type === 'string' ? message.type : ''
      if (relay) return relay(type, message.payload)
      if (type !== 'auth' || joining) return socket.close(POLICY_VIOLATION)
      joining = true
      const allowed = await authorise(message.token, message.appointmentId)
      if (socket.readyState !== WebSocket.OPEN) return // gone, or timed out, while being checked
      if (!allowed) return socket.close(POLICY_VIOLATION)
      clearTimeout(timer)
      relay = join(socket, allowed.room, allowed.userId)
    }

    socket.on('message', (data) => {
      handle(data).catch((e: Error) => {
        // Never log the message: it can carry a token.
        console.warn(`WARN Refused a signaling message: ${e.name}`)
        socket.close(POLICY_VIOLATION)
      })
    })
  })

  /** Same paths and metric names as the Java services, so monitoring needs no special case. */
  function metrics() {
    const { heapUsed } = process.memoryUsage()
    return [
      '# TYPE jvm_memory_used_bytes gauge',
      `jvm_memory_used_bytes{area="heap"} ${heapUsed}`,
      '# TYPE signaling_connections gauge',
      `signaling_connections ${sockets.clients.size}`,
      '# TYPE http_server_requests_seconds_count counter',
      ...[...requests].map(([status, count]) => `http_server_requests_seconds_count{status="${status}"} ${count}`),
      '',
    ].join('\n')
  }

  const server = createServer((req, res) => {
    res.on('finish', () => requests.set(String(res.statusCode), (requests.get(String(res.statusCode)) ?? 0) + 1))
    if (req.url === '/actuator/health') {
      res.writeHead(200, { 'Content-Type': 'application/json' }).end('{"status":"UP"}')
    } else if (req.url === '/actuator/prometheus') {
      res.writeHead(200, { 'Content-Type': 'text/plain; version=0.0.4' }).end(metrics())
    } else {
      res.writeHead(404).end()
    }
  })

  server.on('upgrade', (req: IncomingMessage, socket: Duplex, head: Buffer) => {
    const refuse = (status: string) => socket.end(`HTTP/1.1 ${status}\r\nConnection: close\r\n\r\n`)
    if (req.url !== '/ws/signaling') return refuse('404 Not Found')
    // Browsers always send Origin; only this site's pages may open the socket.
    if (req.headers.origin !== config.allowedOrigin) return refuse('403 Forbidden')
    sockets.handleUpgrade(req, socket, head, (ws) => sockets.emit('connection', ws, req))
  })

  return server
}
