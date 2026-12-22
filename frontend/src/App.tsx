import { Bell, CalendarPlus, CalendarClock, ClipboardList, FileHeart, Receipt, HeartPulse, LogOut, Package, Pill, ShieldCheck, Video } from 'lucide-react'
import { useEffect, useState } from 'react'
import { useAuth } from 'react-oidc-context'
import { Navigate, NavLink, Route, Routes, useLocation } from 'react-router'
import { api, ApiError } from './api/client'
import type { Me, Notification, Role } from './api/types'
import { useLoad } from './lib/hooks'
import { Avatar, when } from './lib/ui'
import { Appointments } from './pages/Appointments'
import { Booking } from './pages/Booking'
import { Invoices } from './pages/Invoices'
import { Room, Schedule } from './pages/Doctor'
import { MyRecords } from './pages/Records'
import { Admin, Dispensing, Reception } from './pages/Staff'

const MENU: Record<Role, [path: string, label: string, Icon: typeof Bell][]> = {
  PATIENT: [['/', 'Đặt lịch khám', CalendarPlus], ['/appointments', 'Lịch của tôi', CalendarClock], ['/records', 'Hồ sơ và đơn thuốc', FileHeart], ['/invoices', 'Hóa đơn', Receipt]],
  DOCTOR: [['/schedule', 'Lịch làm việc', CalendarClock]],
  NURSE: [['/reception', 'Tiếp nhận', ClipboardList], ['/dispensing', 'Phát thuốc', Pill]],
  ADMIN: [['/admin', 'Quản trị kho', Package]],
}
const ROLE_NAME: Record<Role, string> = { PATIENT: 'Bệnh nhân', DOCTOR: 'Bác sĩ', NURSE: 'Y tá', ADMIN: 'Quản trị' }

const Brand = () => (
  <span className="brand">
    <span className="brand-mark" aria-hidden><HeartPulse size={22} /></span>
    Khám bệnh trực tuyến
  </span>
)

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
        <section className="hero">
          <h2>Gặp bác sĩ ngay tại nhà</h2>
          <ul>
            <li><CalendarPlus aria-hidden /> Chọn bác sĩ và giữ ca khám trong vài bước</li>
            <li><Video aria-hidden /> Khám qua video, kết nối mã hóa</li>
            <li><ShieldCheck aria-hidden /> Bệnh án được mã hóa, mọi lượt xem đều được ghi lại</li>
          </ul>
        </section>
        <section className="signin">
          <Brand />
          <h1>Khám bệnh trực tuyến</h1>
          <p className="muted">Đăng nhập để đặt lịch hoặc vào phòng khám</p>
          {auth.error && <p role="alert" className="error">Đăng nhập thất bại, hãy thử lại</p>}
          {error?.status === 401 && <p role="alert" className="error">Phiên đăng nhập đã hết hạn</p>}
          <button onClick={signIn}>{error ? 'Đăng nhập lại' : 'Đăng nhập'}</button>
        </section>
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
  const title = menu.find(([path]) => path === location.pathname)?.[1]
    ?? (location.pathname.startsWith('/room/') ? 'Phòng khám' : 'Khám bệnh trực tuyến')

  return (
    <div className="shell">
      <aside className="sidebar">
        <Brand />
        <nav aria-label="Chính">
          {menu.map(([path, label, Icon]) => (
            <NavLink key={path} to={path} end><Icon aria-hidden size={20} />{label}</NavLink>
          ))}
        </nav>
        <div className="account">
          <div className="person">
            <Avatar name={me.username} />
            <div><strong>{me.username}</strong><span className="muted">{roles.map((r) => ROLE_NAME[r]).join(', ')}</span></div>
          </div>
          <button className="secondary" onClick={() => void auth.signoutRedirect()}><LogOut aria-hidden size={18} /><span>Đăng xuất</span></button>
        </div>
      </aside>
      <div className="content">
        <div className="topbar">
          <h1>{title}</h1>
          <Notifications />
        </div>
        <main className="page">
        {roles.length === 0 && <p>Tài khoản chưa được cấp vai trò. Hãy liên hệ quản trị viên.</p>}
        <Routes>
          {has('PATIENT') && (
            <>
              <Route path="/" element={<Booking />} />
              <Route path="/appointments" element={<Appointments />} />
              <Route path="/records" element={<MyRecords patientId={userId} />} />
              <Route path="/invoices" element={<Invoices />} />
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
      </div>
    </div>
  )
}

function Notifications() {
  const list = useLoad<Notification[]>('/api/appointments/notifications', 10000)
  return (
    <details className="notifications">
      <summary>
        <Bell aria-hidden size={20} />
        <span className="sr-only">Thông báo ({list.data?.length ?? 0})</span>
        {Boolean(list.data?.length) && <span className="count" aria-hidden>{list.data!.length}</span>}
      </summary>
      <ul>
        {list.data?.length === 0 && <li className="muted">Chưa có thông báo.</li>}
        {list.data?.map((n) => <li key={n.id}>{n.message} <small>{when(n.createdAt)}</small></li>)}
      </ul>
    </details>
  )
}
