import { describe, expect, it, vi } from 'vitest'
import { startCall, type Peer, type Socket } from './callSession'

function setup() {
  const sent: Record<string, unknown>[] = []
  const socket = { send: (d: string) => sent.push(JSON.parse(d)), close: vi.fn() } as unknown as Socket
  const peers: ReturnType<typeof fakePeer>[] = []
  const makePeer = vi.fn(() => {
    const peer = fakePeer()
    peers.push(peer)
    return peer as unknown as Peer
  })
  const call = startCall({ socket, makePeer, token: 't', appointmentId: 'a1', tracks: [], relayOnly: true,
    onRemote: vi.fn(), onState: vi.fn() })
  const receive = async (message: object) => {
    socket.onmessage!({ data: JSON.stringify(message) } as MessageEvent)
    await call.settled()
  }
  return { sent, socket, peers, makePeer, receive }
}

function fakePeer() {
  return {
    remoteDescription: null as unknown,
    candidates: [] as unknown[],
    addTrack: vi.fn(),
    close: vi.fn(),
    createOffer: async () => ({ type: 'offer', sdp: 'o' }),
    createAnswer: async () => ({ type: 'answer', sdp: 'a' }),
    setLocalDescription: async () => {},
    async setRemoteDescription(d: unknown) { this.remoteDescription = d },
    async addIceCandidate(c: unknown) { this.candidates.push(c) },
  }
}

describe('call session', () => {
  it('authenticates first, then offers when the other side arrives', async () => {
    const { sent, socket, makePeer, receive } = setup()
    socket.onopen!(new Event('open'))
    expect(sent[0]).toEqual({ type: 'auth', token: 't', appointmentId: 'a1' })
    await receive({ type: 'joined', peerPresent: false, iceServers: [{ urls: ['turn:x'] }] })
    await receive({ type: 'peer-joined' })
    expect(makePeer).toHaveBeenCalledWith({ iceServers: [{ urls: ['turn:x'] }], iceTransportPolicy: 'relay' })
    expect(sent[1]).toEqual({ type: 'offer', payload: { type: 'offer', sdp: 'o' } })
  })

  it('answers an offer and keeps candidates that arrive too early', async () => {
    const { sent, peers, receive } = setup()
    await receive({ type: 'joined', peerPresent: true, iceServers: [] })
    await receive({ type: 'ice', payload: { candidate: 'early' } })
    await receive({ type: 'offer', payload: { type: 'offer', sdp: 'o' } })
    expect(sent.at(-1)).toEqual({ type: 'answer', payload: { type: 'answer', sdp: 'a' } })
    expect(peers.at(-1)!.candidates).toEqual([{ candidate: 'early' }])
  })

  it('keeps the signaling socket alive and reports a dead media path', async () => {
    vi.useFakeTimers()
    const states: string[] = []
    const sent: string[] = []
    const socket = { send: (d: string) => sent.push(d), close: vi.fn() } as unknown as Socket
    const peer = fakePeer() as unknown as Peer & { connectionState: string }
    const call = startCall({ socket, makePeer: () => peer, token: 't', appointmentId: 'a', tracks: [],
      relayOnly: false, onRemote: vi.fn(), onState: (s) => states.push(s) })
    socket.onopen!(new Event('open'))
    vi.advanceTimersByTime(25_000)
    expect(sent).toContain('{"type":"ping"}')
    socket.onmessage!({ data: JSON.stringify({ type: 'peer-joined' }) } as MessageEvent)
    await call.settled()
    peer.connectionState = 'failed'
    peer.onconnectionstatechange!(new Event('x'))
    expect(states.at(-1)).toBe('closed')
    call.stop()
    vi.useRealTimers()
  })
})
