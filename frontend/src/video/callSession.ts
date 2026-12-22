/** The part of WebSocket the call uses. */
export type Socket = {
  send: (data: string) => void
  close: () => void
  onopen: ((event: Event) => void) | null
  onmessage: ((event: MessageEvent) => void) | null
  onclose: ((event: CloseEvent) => void) | null
}
export type Peer = RTCPeerConnection

type Options = {
  socket: Socket
  makePeer: (config: RTCConfiguration) => Peer
  token: string
  appointmentId: string
  tracks: { track: MediaStreamTrack; stream: MediaStream }[]
  relayOnly: boolean
  onRemote: (stream: MediaStream | null) => void
  onState: (state: 'waiting' | 'connecting' | 'connected' | 'closed') => void
}

/** The browser side of the signaling protocol. Whoever was in the room first makes the offer. */
export function startCall(options: Options) {
  const { socket, onRemote, onState } = options
  let iceServers: RTCIceServer[] = []
  let peer: Peer | undefined
  let early: RTCIceCandidateInit[] = []
  let queue = Promise.resolve()

  const send = (type: string, payload: unknown) => socket.send(JSON.stringify({ type, payload }))

  const freshPeer = () => {
    peer?.close()
    const next = options.makePeer({ iceServers, iceTransportPolicy: options.relayOnly ? 'relay' : 'all' })
    options.tracks.forEach(({ track, stream }) => next.addTrack(track, stream))
    next.onicecandidate = (e) => e.candidate && send('ice', e.candidate)
    next.ontrack = (e) => onRemote(e.streams[0])
    next.onconnectionstatechange = () => {
      if (next !== peer) return
      if (next.connectionState === 'connected') onState('connected')
      // The route is gone (network change): offer the reconnect button.
      if (next.connectionState === 'failed') onState('closed')
    }
    peer = next
    return next
  }

  const flush = async () => {
    for (const candidate of early.splice(0)) await peer!.addIceCandidate(candidate)
  }

  const handle = async (message: { type: string; payload?: never; iceServers?: RTCIceServer[]; peerPresent?: boolean }) => {
    switch (message.type) {
      case 'joined':
        iceServers = message.iceServers ?? []
        onState(message.peerPresent ? 'connecting' : 'waiting')
        break
      case 'peer-joined': {
        early = []
        onState('connecting')
        const next = freshPeer()
        const offer = await next.createOffer()
        await next.setLocalDescription(offer)
        send('offer', offer)
        break
      }
      case 'offer': {
        const next = freshPeer()
        await next.setRemoteDescription(message.payload!)
        await flush()
        const answer = await next.createAnswer()
        await next.setLocalDescription(answer)
        send('answer', answer)
        break
      }
      case 'answer':
        await peer?.setRemoteDescription(message.payload!)
        if (peer) await flush()
        break
      case 'ice':
        if (peer?.remoteDescription) await peer.addIceCandidate(message.payload!)
        else early.push(message.payload!)
        break
      case 'peer-left':
        peer?.close()
        peer = undefined
        early = []
        onRemote(null)
        onState('waiting')
        break
    }
  }

  // Proxies drop idle sockets; a visit can be long and silent on this channel.
  let heartbeat: ReturnType<typeof setInterval> | undefined
  socket.onopen = () => {
    socket.send(JSON.stringify({ type: 'auth', token: options.token, appointmentId: options.appointmentId }))
    heartbeat = setInterval(() => socket.send(JSON.stringify({ type: 'ping' })), 25_000)
  }
  // One message at a time: an offer must be applied before the candidates that follow it.
  socket.onmessage = (event) => {
    queue = queue.then(() => handle(JSON.parse(event.data as string))).catch(() => onState('closed'))
  }
  socket.onclose = () => {
    clearInterval(heartbeat)
    onState('closed')
  }

  return {
    settled: () => queue,
    stop: () => {
      socket.onclose = null
      clearInterval(heartbeat)
      socket.close()
      peer?.close()
    },
  }
}
