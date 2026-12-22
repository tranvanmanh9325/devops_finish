import { Printer } from 'lucide-react'
import type { Appointment, Invoice } from '../api/types'
import { useLoad } from '../lib/hooks'
import { Badge, Card, Empty, Messages, money, when } from '../lib/ui'

const number = (invoice: Invoice) => `HD-${invoice.appointmentId.slice(0, 8).toUpperCase()}`

/** Prints only the invoice whose button was pressed (see the print rules in index.css). */
function print(button: HTMLElement) {
  const row = button.closest('li')!
  row.classList.add('printing')
  window.print()
  row.classList.remove('printing')
}

export function Invoices() {
  const invoices = useLoad<Invoice[]>('/api/billing/invoices/mine', 10000)
  const appointments = useLoad<Appointment[]>('/api/appointments/mine')

  return (
    <Card title="Hóa đơn của tôi">
      <Messages error={invoices.error} />
      <Empty when={invoices.data?.length === 0}>Chưa có hóa đơn nào.</Empty>
      <ul className="rows invoices">
        {invoices.data?.map((i) => {
          const visit = appointments.data?.find((a) => a.id === i.appointmentId)
          return (
            <li key={i.appointmentId} className="stack">
              <div className="invoice-head">
                <strong>{number(i)}</strong>
                <Badge status={i.status} />
              </div>
              <p className="muted">
                Lập lúc {when(i.createdAt)}
                {visit && ` · Khám với ${visit.doctorName}, ${when(visit.startAt)}`}
              </p>
              <dl>
                <dt>Phí khám</dt><dd>{money(i.fee)}</dd>
                <dt>{i.discountPercent > 0 ? `${i.insuranceType} chi trả ${i.discountPercent}%` : 'Bảo hiểm'}</dt>
                <dd>{i.discountPercent > 0 ? `− ${money(i.fee - i.amount)}` : 'Không áp dụng'}</dd>
                <dt>Thành tiền</dt><dd className="total">{money(i.amount)}</dd>
              </dl>
              <div className="actions no-print">
                <button className="secondary" onClick={(e) => print(e.currentTarget)}>
                  <Printer aria-hidden size={18} />In hóa đơn
                </button>
              </div>
            </li>
          )
        })}
      </ul>
    </Card>
  )
}
