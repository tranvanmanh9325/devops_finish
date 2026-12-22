import { useEffect, useState } from 'react'
import { useAuth } from 'react-oidc-context'
import { Navigate, NavLink, Route, Routes, useLocation } from 'react-router'
import { api, ApiError } from './api/client'
import type { Me, Notification, Role } from './api/types'
import { useLoad } from './lib/hooks'
import { when } from './lib/ui'
import { Appointments } from './pages/Appointments'
import { Booking } from './pages/Booking'
import { Room, Schedule } from './pages/Doctor'
import { MyRecords } from './pages/Records'
import { Admin, Dispensing, Reception } from './pages/Staff'

const MENU: Record<Role, [path: string, label: string][]> = {
  PATIENT: [['/', 'Đặt lịch khám'], ['/appointments', 'Lịch của tôi'], ['/records', 'Hồ sơ và đơn thuốc']],
  DOCTOR: [['/schedule', 'Lịch làm việc']],
  NURSE: [['/reception', 'Tiếp nhận'], ['/dispensing', 'Phát thuốc']],
  ADMIN: [['/admin', 'Quản trị kho']],
}

export default function App() {
  const auth = useAuth()
  const location = useLocation()
  const token = auth.user?.access_token
  const [me, setMe] = useState<Me>()
  const [error, setError] = useState<{ status?: number }>()
  const signIn = () => void auth.signinRedirect({ state: { returnTo: location.pathname + location.search } })

  useEffect(() => {
    if (!token) return
    api<Me>(token, '/api/emr/me').then(
      (result) => {
        setMe(result)
        setError(undefined)
      },
      (e: unknown) => setError({ status: e instanceof ApiError ? e.status : undefined }),
    )
  }, [token])

  if (auth.isLoading) return <p>Đang tải…</p>

  if (!auth.isAuthenticated || error?.status === 401) {
    return (
      <main className="welcome">
        <h1>Khám bệnh trực tuyến</h1>
        {auth.error && <p role="alert" className="error">Đăng nhập thất bại, hãy thử lại</p>}
        {error?.status === 401 && <p role="alert" className="error">Phiên đăng nhập đã hết hạn</p>}
        <button onClick={signIn}>{error ? 'Đăng nhập lại' : 'Đăng nhập'}</button>
      </main>
    )
  }
  // A failed refresh of the profile must not tear down the page someone is working on.
  if (error && !me) return <p role="alert" className="error">Không tải được hồ sơ, hãy tải lại trang</p>
  if (!me) return <p>Đang tải…</p>

  const roles = (['PATIENT', 'DOCTOR', 'NURSE', 'ADMIN'] as const).filter((r) => me.roles.includes(r))
  const has = (role: Role) => roles.includes(role)
  const menu = roles.flatMap((r) => MENU[r])
  const userId = me.subject

  return (
    <>
      <header>
        <span className="brand">Khám bệnh trực tuyến</span>
        <nav aria-label="Chính">
          {menu.map(([path, label]) => <NavLink key={path} to={path} end>{label}</NavLink>)}
        </nav>
        <Notifications />
        <span>{me.username}</span>
        <button className="secondary" onClick={() => void auth.signoutRedirect()}>Đăng xuất</button>
      </header>
      <main>
        {roles.length === 0 && <p>Tài khoản chưa được cấp vai trò. Hãy liên hệ quản trị viên.</p>}
        <Routes>
          {has('PATIENT') && (
            <>
              <Route path="/" element={<Booking />} />
              <Route path="/appointments" element={<Appointments />} />
              <Route path="/records" element={<MyRecords patientId={userId} />} />
            </>
          )}
          {!has('PATIENT') && menu.length > 0 && <Route path="/" element={<Navigate to={menu[0][0]} replace />} />}
          {has('DOCTOR') && <Route path="/schedule" element={<Schedule userId={userId} />} />}
          {has('NURSE') && (
            <>
              <Route path="/reception" element={<Reception />} />
              <Route path="/dispensing" element={<Dispensing />} />
            </>
          )}
          {has('ADMIN') && <Route path="/admin" element={<Admin />} />}
          {(has('PATIENT') || has('DOCTOR')) && <Route path="/room/:id" element={<Room userId={userId} />} />}
          {roles.length > 0 && <Route path="*" element={<p>Không tìm thấy trang.</p>} />}
        </Routes>
      </main>
    </>
  )
}

function Notifications() {
  const list = useLoad<Notification[]>('/api/appointments/notifications', 10000)
  return (
    <details className="notifications">
      <summary>Thông báo ({list.data?.length ?? 0})</summary>
      <ul>{list.data?.map((n) => <li key={n.id}>{n.message} <small>{when(n.createdAt)}</small></li>)}</ul>
    </details>
  )
}
