import { useEffect, useState } from 'react'
import { useAuth } from 'react-oidc-context'
import { ApiError, apiGet } from '../api/client'

type MeResponse = { subject: string; username: string; roles: string[] }

export function ProfilePage() {
  const auth = useAuth()
  const token = auth.user?.access_token
  const [me, setMe] = useState<MeResponse>()
  const [error, setError] = useState<string>()

  useEffect(() => {
    if (!token) return
    let stale = false
    apiGet<MeResponse>('/api/emr/me', token).then(
      (result) => {
        if (stale) return
        setMe(result)
        setError(undefined)
      },
      (e: unknown) => {
        if (stale) return
        setError(
          e instanceof ApiError && e.status === 401
            ? 'Phiên đăng nhập đã hết hạn'
            : 'Không tải được hồ sơ, hãy thử lại',
        )
      },
    )
    return () => {
      stale = true
    }
  }, [token])

  if (auth.isLoading) return <p>Đang tải…</p>

  if (!auth.isAuthenticated) {
    return (
      <main>
        <h1>Khám bệnh trực tuyến</h1>
        {auth.error && <p role="alert">Đăng nhập thất bại, hãy thử lại</p>}
        <button onClick={() => void auth.signinRedirect()}>Đăng nhập</button>
      </main>
    )
  }

  return (
    <main>
      <h1>Hồ sơ của bạn</h1>
      {error && <p role="alert">{error}</p>}
      {me && (
        <>
          <p>{me.username}</p>
          <ul>
            {me.roles.map((role) => (
              <li key={role}>{role}</li>
            ))}
          </ul>
        </>
      )}
      <button onClick={() => void auth.signoutRedirect()}>Đăng xuất</button>
    </main>
  )
}
