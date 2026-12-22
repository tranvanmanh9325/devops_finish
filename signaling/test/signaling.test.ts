import assert from 'node:assert/strict'
import { createHmac, randomUUID } from 'node:crypto'
import { createServer, type Server } from 'node:http'
import type { AddressInfo } from 'node:net'
import { after, before, describe, test } from 'node:test'
import { exportJWK, generateKeyPair, SignJWT } from 'jose'
import WebSocket from 'ws'
import { createSignalingServer } from '../src/server.ts'

const SECRET = 'test-turn-secret-0123456789'
const ISSUER = 'http://web.test/auth/realms/telehealth'
const { privateKey, publicKey } = await generateKeyPair('RS256')

/** Stands in for Keycloak's keys and for appointment-service. */
const appointments = new Map<string, object>()
let delay = 0
const backend = createServer(async (req, res) => {
  res.setHeader('Content-Type', 'application/json')
  if (req.url === '/certs') {
    res.end(JSON.stringify({ keys: [{ ...(await exportJWK(publicKey)), kid: 'k1', alg: 'RS256' }] }))
    return
  }
  const found = appointments.get(req.url!.replace('/api/appointments/', ''))
  setTimeout(() => {
    res.statusCode = found ? 200 : 403
    res.end(JSON.stringify(found ?? {}))
  }, delay)
})

let service: Server
const clients: Client[] = []
let url: string
let base: string

const listen = (server: Server) =>
  new Promise<number>((done) => server.listen(0, '127.0.0.1', () => done((server.address() as AddressInfo).port)))

before(async () => {
  const port = await listen(backend)
  service = createSignalingServer({
    issuer: ISSUER,
    jwksUri: `http://127.0.0.1:${port}/certs`,
    appointmentUri: `http://127.0.0.1:${port}`,
    allowedOrigin: 'http://web.test',
    turnSecret: SECRET,
    turnUrls: ['turn:turn.test:3478'],
    turnTtlSeconds: 3600,
    joinEarlySeconds: 600,
    authTimeoutMs: 1000,
  })
  const own = await listen(service)
  url = `ws://127.0.0.1:${own}/ws/signaling`
  base = `http://127.0.0.1:${own}`
})

after(() => {
  // Upgraded sockets are not closed by closeAllConnections and would keep the run alive.
  clients.forEach((c) => c.socket.terminate())
  service.closeAllConnections()
  service.close()
  backend.closeAllConnections()
  backend.close()
})

function appointment(patientId: string, doctorId: string, status = 'CONFIRMED', startsInSeconds = 60) {
  const id = randomUUID()
  const start = Date.now() + startsInSeconds * 1000
  appointments.set(id, { id, patientId, doctorId, status,
    startAt: new Date(start).toISOString(), endAt: new Date(start + 1_200_000).toISOString() })
  return id
}

const token = (sub: string, claims: { aud?: string; iss?: string; exp?: string } = {}) =>
  new SignJWT({}).setProtectedHeader({ alg: 'RS256', kid: 'k1' }).setSubject(sub)
    .setIssuer(claims.iss ?? ISSUER).setAudience(claims.aud ?? 'telehealth-api')
    .setExpirationTime(claims.exp ?? '5m').sign(privateKey)

class Client {
  socket: WebSocket
  private inbox: any[] = []
  private waiting: ((m: any) => void)[] = []
  closeCode: Promise<number>
  opened: Promise<unknown>

  constructor(origin = 'http://web.test') {
    clients.push(this)
    this.socket = new WebSocket(url, { origin })
    this.closeCode = new Promise((done) => this.socket.on('close', done))
    this.opened = new Promise((done, fail) => this.socket.once('open', done).once('error', fail))
    this.socket.on('message', (data) => {
      const message = JSON.parse(data.toString())
      const next = this.waiting.shift()
      if (next) next(message)
      else this.inbox.push(message)
    })
  }

  async send(body: unknown) {
    await this.opened
    this.socket.send(typeof body === 'string' ? body : JSON.stringify(body))
  }

  async join(sub: string, appointmentId: string, claims?: Parameters<typeof token>[1]) {
    await this.send({ type: 'auth', token: await token(sub, claims), appointmentId })
    return this
  }

  next(): Promise<any> {
    if (this.inbox.length) return Promise.resolve(this.inbox.shift())
    return new Promise((done, fail) => {
      const timer = setTimeout(() => fail(new Error('no message')), 5000)
      this.waiting.push((m) => (clearTimeout(timer), done(m)))
    })
  }
}

describe('signaling', () => {
  test('the two participants exchange messages and learn when the other leaves', async () => {
    const id = appointment('p1', 'd1')
    const patient = await new Client().join('p1', id)
    assert.equal((await patient.next()).type, 'joined')
    const doctor = await new Client().join('d1', id)
    const joined = await doctor.next()
    assert.equal(joined.peerPresent, true)
    assert.equal((await patient.next()).type, 'peer-joined')
    await patient.send({ type: 'offer', payload: { sdp: 'v=0' } })
    assert.deepEqual(await doctor.next(), { type: 'offer', payload: { sdp: 'v=0' } })
    doctor.socket.close()
    assert.equal((await patient.next()).type, 'peer-left')
  })

  test('TURN passwords are short-lived HMACs of the shared secret', async () => {
    const patient = await new Client().join('p2', appointment('p2', 'd2'))
    const [server] = (await patient.next()).iceServers
    assert.deepEqual(server.urls, ['turn:turn.test:3478'])
    assert.equal(server.credential, createHmac('sha1', SECRET).update(server.username).digest('base64'))
    const left = Number(server.username.split(':')[0]) - Date.now() / 1000
    assert.ok(left > 60 && left <= 7200)
  })

  test('refuses outsiders, unpaid, early calls and bad ids', async () => {
    const mine = appointment('p3', 'd3')
    const cases: [string, string][] = [
      ['n1', mine],
      ['p3', appointment('p3', 'd3', 'PENDING_PAYMENT')],
      ['p3', appointment('p3', 'd3', 'CONFIRMED', 3600)],
      ['p3', 'not-a-uuid'],
      ['p3', randomUUID()],
    ]
    for (const [sub, id] of cases) assert.equal(await (await new Client().join(sub, id)).closeCode, 1008)
  })

  test('refuses tokens that are expired or meant for someone else', async () => {
    const id = appointment('p4', 'd4')
    for (const claims of [{ aud: 'other-api' }, { iss: 'http://evil.test' }, { exp: '-5m' }]) {
      assert.equal(await (await new Client().join('p4', id, claims)).closeCode, 1008)
    }
  })

  test('relays nothing before authentication and drops silent sockets', async () => {
    const early = new Client()
    await early.send({ type: 'offer', payload: {} })
    assert.equal(await early.closeCode, 1008)
    assert.equal(await new Client().closeCode, 1008)
  })

  test('rejects other websites', async () => {
    await assert.rejects(new Client('http://evil.test').opened, /403/)
  })

  test('answers heartbeats', async () => {
    const patient = await new Client().join('p5', appointment('p5', 'd5'))
    await patient.next()
    await patient.send({ type: 'ping' })
    assert.equal((await patient.next()).type, 'pong')
  })

  test('two people arriving together each get TURN servers first, one is told to offer', async () => {
    for (let i = 0; i < 10; i++) {
      const id = appointment('pa', 'da')
      const [a, b] = await Promise.all([new Client().join('pa', id), new Client().join('da', id)])
      const [one, two] = [await a.next(), await b.next()]
      assert.deepEqual([one.type, two.type], ['joined', 'joined'])
      assert.equal((await (one.peerPresent ? b : a).next()).type, 'peer-joined')
      a.socket.terminate()
      b.socket.terminate()
    }
  })

  test('a reconnect replaces the old tab without telling the peer they left', async () => {
    const id = appointment('p6', 'd6')
    const old = await new Client().join('p6', id)
    await old.next()
    const fresh = await new Client().join('p6', id)
    assert.equal((await fresh.next()).peerPresent, false)
    assert.equal(await old.closeCode, 1000)
  })

  test('someone who hangs up while being checked never appears in the room', async () => {
    const id = appointment('p7', 'd7')
    delay = 200
    const gone = await new Client().join('p7', id)
    setTimeout(() => gone.socket.close(), 50)
    await new Promise((done) => setTimeout(done, 400))
    delay = 0
    const doctor = await new Client().join('d7', id)
    assert.equal((await doctor.next()).peerPresent, false)
  })

  test('an oversized message closes that socket and the service keeps running', async () => {
    const loud = new Client()
    await loud.send('x'.repeat(70_000))
    assert.equal(await loud.closeCode, 1009)
    assert.equal((await fetch(`${base}/actuator/health`)).status, 200)
  })

  test('health and metrics keep the paths the monitoring already scrapes', async () => {
    assert.deepEqual(await (await fetch(`${base}/actuator/health`)).json(), { status: 'UP' })
    const metrics = await (await fetch(`${base}/actuator/prometheus`)).text()
    assert.match(metrics, /^jvm_memory_used_bytes\{area="heap"/m)
    assert.match(metrics, /^signaling_connections \d+/m)
  })
})
