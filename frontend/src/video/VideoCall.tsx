import { useEffect, useRef, useState } from 'react'
import { useToken } from '../lib/hooks'
import { startCall, type Socket } from './callSession'

const STATE = {
  starting: 'Đang mở camera…',
  waiting: 'Đang chờ người bên kia vào phòng',
  connecting: 'Đang kết nối…',
  connected: 'Đang trong cuộc gọi',
  closed: 'Đã ngắt kết nối. Chỉ vào được phòng của lịch đã xác nhận, từ 10 phút trước giờ khám.',
  nomedia: 'Không mở được camera hoặc micro. Hãy cho phép trình duyệt truy cập.',
}

export function VideoCall({ appointmentId, relayOnly }: { appointmentId: string; relayOnly: boolean }) {
  const token = useToken()
  const local = useRef<HTMLVideoElement>(null)
  const remote = useRef<HTMLVideoElement>(null)
  const [state, setState] = useState<keyof typeof STATE>('starting')
  const [attempt, setAttempt] = useState(0)
  // A renewed token must not restart a running call: it is only read when joining.
  const latestToken = useRef(token)
  useEffect(() => {
    latestToken.current = token
  }, [token])

  useEffect(() => {
    let stopped = false
    let cleanup = () => {}
    navigator.mediaDevices
      .getUserMedia({ video: true, audio: true })
      .then((stream) => {
        const stopMedia = () => stream.getTracks().forEach((t) => t.stop())
        if (stopped) return stopMedia()
        local.current!.srcObject = stream
        const scheme = location.protocol === 'https:' ? 'wss' : 'ws'
        const call = startCall({
          socket: new WebSocket(`${scheme}://${location.host}/ws/signaling`) as Socket,
          makePeer: (config) => new RTCPeerConnection(config),
          token: latestToken.current,
          appointmentId,
          tracks: stream.getTracks().map((track) => ({ track, stream })),
          relayOnly,
          onRemote: (s) => remote.current && (remote.current.srcObject = s),
          onState: setState,
        })
        cleanup = () => {
          call.stop()
          stopMedia()
        }
      })
      .catch(() => setState('nomedia'))
    return () => {
      stopped = true
      cleanup()
    }
  }, [appointmentId, relayOnly, attempt])

  return (
    <div className="video">
      <div className="stage">
        <p role="status">{STATE[state]}</p>
        <video ref={remote} autoPlay playsInline className="remote" aria-label="Video người bên kia" />
        <video ref={local} autoPlay playsInline muted className="local" aria-label="Video của bạn" />
      </div>
      {state === 'closed' && <button onClick={() => setAttempt((a) => a + 1)}>Kết nối lại</button>}
    </div>
  )
}
