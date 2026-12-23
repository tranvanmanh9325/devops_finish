import { Inbox } from 'lucide-react'
import type { FormEvent, ReactNode } from 'react'

export const when = (iso: string) =>
  new Date(iso).toLocaleString('vi-VN', { dateStyle: 'short', timeStyle: 'short' })
export const money = (vnd: number) => `${vnd.toLocaleString('vi-VN')} đ`

export const STATUS: Record<string, string> = {
  PENDING_PAYMENT: 'Chờ thanh toán',
  CONFIRMED: 'Đã xác nhận',
  COMPLETED: 'Đã khám',
  CANCELLED: 'Đã hủy',
  EXPIRED: 'Hết hạn',
  ISSUED: 'Chờ phát thuốc',
  DISPENSED: 'Đã phát thuốc',
  DRAFT: 'Đơn nháp',
  UNPAID: 'Chưa thanh toán',
  PAID: 'Đã thanh toán',
  FAILED: 'Thanh toán lỗi',
  VOID: 'Đã hủy',
  REFUNDED: 'Đã hoàn tiền',
}

export const Badge = ({ status }: { status: string }) => (
  <span className={`badge badge-${status.toLowerCase()}`}>{STATUS[status] ?? status}</span>
)

export function Card({ title, children }: { title: string; children: ReactNode }) {
  return (
    <section className="card">
      <h2>{title}</h2>
      {children}
    </section>
  )
}

export const Messages = ({ error, done }: { error?: string; done?: string }) => (
  <>
    {error && <p role="alert" className="error">{error}</p>}
    {done && <p role="status" className="done">{done}</p>}
  </>
)

export const Empty = ({ when: empty, children }: { when: boolean; children: ReactNode }) =>
  empty ? (
    <div className="empty">
      <Inbox aria-hidden size={28} />
      <p>{children}</p>
    </div>
  ) : null

/** Initials of the last two words, which is how Vietnamese names are usually shortened. */
export const Avatar = ({ name }: { name: string }) => (
  <span className="avatar" aria-hidden>
    {name.trim().split(/\s+/).slice(-2).map((w) => w[0]?.toUpperCase()).join('')}
  </span>
)

export function DateBlock({ iso }: { iso: string }) {
  const date = new Date(iso)
  return (
    <div className="date" aria-hidden>
      <b>{date.getDate()}</b>
      <span>THÁNG {date.getMonth() + 1}</span>
    </div>
  )
}

export const time = (iso: string) => new Date(iso).toLocaleTimeString('vi-VN', { hour: '2-digit', minute: '2-digit' })

export const Stat = ({ icon, value, label }: { icon: ReactNode; value: ReactNode; label: string }) => (
  <div className="stat">
    <span className="icon-tile" aria-hidden>{icon}</span>
    <div><b>{value}</b><span>{label}</span></div>
  </div>
)

export function Field({ label, name, type = 'text', required, defaultValue, multiline, ...rest }: {
  label: string
  name: string
  type?: string
  required?: boolean
  defaultValue?: string | number
  multiline?: boolean
  min?: number
  max?: number
}) {
  return (
    <label className="field">
      <span>{label}{required && ' *'}</span>
      {multiline ? (
        <textarea name={name} required={required} defaultValue={defaultValue} rows={3} />
      ) : (
        <input name={name} type={type} required={required} defaultValue={defaultValue} {...rest} />
      )}
    </label>
  )
}

/** Hands the form's fields to the handler and clears it when the handler succeeds. */
export function Form({ onSubmit, children, submit, keep, busy }: {
  onSubmit: (values: Record<string, string>) => Promise<boolean> | void
  children: ReactNode
  submit: string
  keep?: boolean
  busy?: boolean
}) {
  const handle = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    const form = event.currentTarget
    const values = Object.fromEntries(new FormData(form)) as Record<string, string>
    if ((await onSubmit(values)) && !keep) form.reset()
  }
  return (
    <form onSubmit={handle}>
      {children}
      <button type="submit" disabled={busy}>{submit}</button>
    </form>
  )
}
