import { createSignalingServer } from './server.ts'

const env = (name: string, fallback: string) => process.env[name] || fallback
const realm = 'http://localhost/auth/realms/telehealth'

const server = createSignalingServer({
  issuer: env('JWT_ISSUER_URI', realm),
  jwksUri: env('JWT_JWK_SET_URI', `${realm}/protocol/openid-connect/certs`),
  appointmentUri: env('APPOINTMENT_URI', 'http://localhost:8082'),
  allowedOrigin: env('PUBLIC_URL', 'http://localhost'),
  turnSecret: env('TURN_SECRET', ''),
  turnUrls: env('TURN_URLS', 'turn:localhost:3478?transport=udp,turn:localhost:3478?transport=tcp').split(','),
  turnTtlSeconds: 3600,
  joinEarlySeconds: 600,
  authTimeoutMs: 10_000,
})

server.listen(Number(env('PORT', '8085')), () => console.log('INFO signaling-service listening'))

// Docker stops with SIGTERM; browsers reconnect with the button in the room.
process.on('SIGTERM', () => process.exit(0))
