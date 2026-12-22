import { Clock, Video } from 'lucide-react'
import { Link } from 'react-router'
import type { Appointment, Invoice } from '../api/types'
import { useAction, useLoad } from '../lib/hooks'
import { Badge, Card, DateBlock, Empty, Messages, money, time, when } from '../lib/ui'

/** From ten minutes before the visit a patient can no longer cancel for a refund. */
const roomOpen = (startAt: string) => Date.now() > new Date(startAt).getTime() - 10 * 60_000

export function Appointments() {
  const appointments = useLoad<Appointment[]>('/api/appointments/mine', 3000)
  const invoices = useLoad<Invoice[]>('/api/billing/invoices/mine', 3000)
  const action = useAction()

  const act = async (path: string, body?: unknown) => {
    await action.run(path, 'POST', body)
    appointments.reload()
    invoices.reload()
  }

  return (
    <Card title="Lịch khám của tôi">
      <Messages error={action.error ?? appointments.error} />
      <Empty when={appointments.data?.length === 0}>Bạn chưa đặt lịch nào.</Empty>
      <ul className="rows">
        {appointments.data?.map((a) => {
          const invoice = invoices.data?.find((i) => i.appointmentId === a.id)
          return (
            <li key={a.id}>
              <div className="visit">
                <DateBlock iso={a.startAt} />
                <div>
                  <strong>{a.doctorName}</strong>
                  <p className="meta"><span><Clock aria-hidden size={14} /> {time(a.startAt)}</span><Badge status={a.status} /></p>
                  {a.status === 'PENDING_PAYMENT' && <p className="muted">Giữ chỗ đến {when(a.expiresAt)}</p>}
                  {invoice?.status === 'REFUNDED' && <p className="muted">Đã hoàn {money(invoice.amount)}</p>}
                </div>
              </div>
              <div className="actions">
                {a.status === 'PENDING_PAYMENT' && invoice?.status === 'UNPAID' && (
                  <>
                    <button disabled={action.busy} onClick={() => void act(`/api/billing/invoices/${a.id}/pay`, { success: true })}>
                      Thanh toán {money(invoice.amount)}
                      {invoice.discountPercent > 0 && ` (${invoice.insuranceType ?? 'BHYT'} giảm ${invoice.discountPercent}%)`}
                    </button>
                    <button className="secondary" disabled={action.busy} onClick={() => void act(`/api/billing/invoices/${a.id}/pay`, { success: false })}>
                      Giả lập thất bại
                    </button>
                  </>
                )}
                {a.status === 'CONFIRMED' && <Link className="button" to={`/room/${a.id}`}><Video aria-hidden size={18} />Vào phòng khám</Link>}
                {(a.status === 'PENDING_PAYMENT' || (a.status === 'CONFIRMED' && !roomOpen(a.startAt))) && (
                  <button className="danger" disabled={action.busy} onClick={() => void act(`/api/appointments/${a.id}/cancel`)}>Hủy lịch</button>
                )}
              </div>
            </li>
          )
        })}
      </ul>
    </Card>
  )
}
