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
  empty ? <p className="muted">{children}</p> : null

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
