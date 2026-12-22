import type { Chart, Prescription, Profile } from '../api/types'
import { useAction, useLoad } from '../lib/hooks'
import { Badge, Card, Empty, Field, Form, Messages, when } from '../lib/ui'

export function ChartView({ chart }: { chart?: Chart }) {
  return (
    <>
      <Empty when={chart !== undefined && chart.records.length === 0}>Chưa có lần khám nào được ghi.</Empty>
      <ul className="rows">
        {chart?.records.map((r) => (
          <li key={r.id}>
            <div>
              <strong>{r.diagnosis}</strong> · {when(r.createdAt)}
              {r.notes && <p>{r.notes}</p>}
              {r.results && <p className="muted">Kết quả: {r.results}</p>}
            </div>
          </li>
        ))}
      </ul>
      {chart && chart.vitals.length > 0 && (
        <>
          <h3>Sinh hiệu</h3>
          <ul>{chart.vitals.map((v) => <li key={v.appointmentId}>{when(v.recordedAt)}: {v.data}</li>)}</ul>
        </>
      )}
    </>
  )
}

export function PrescriptionList({ items, onDispense }: { items?: Prescription[]; onDispense?: (id: string) => void }) {
  return (
    <>
      <Empty when={items?.length === 0}>Chưa có đơn thuốc.</Empty>
      <ul className="rows">
        {items?.map((p) => (
          <li key={p.id}>
            <div>
              {when(p.createdAt)} <Badge status={p.status} />
              <ul>{p.items.map((i) => <li key={i.drugId}>{i.name}: {i.quantity} {i.unit}, {i.dosage}</li>)}</ul>
            </div>
            {onDispense && <button onClick={() => onDispense(p.id)}>Phát thuốc</button>}
          </li>
        ))}
      </ul>
    </>
  )
}

/** The patient's own profile, chart and prescriptions. */
export function MyRecords({ patientId }: { patientId: string }) {
  const profile = useLoad<Profile>(`/api/emr/patients/${patientId}`)
  const chart = useLoad<Chart>(`/api/emr/patients/${patientId}/records`)
  const prescriptions = useLoad<Prescription[]>('/api/pharmacy/prescriptions/mine')
  const action = useAction()
  const p = profile.data

  return (
    <div className="columns">
      <Card title="Hồ sơ cá nhân">
        <Messages error={action.error ?? profile.error} done={action.done} />
        {p && (
          <Form keep submit="Lưu hồ sơ" busy={action.busy} onSubmit={(v) =>
            action.run(`/api/emr/patients/${patientId}`, 'PUT', { ...v, dateOfBirth: v.dateOfBirth || null }, 'Đã lưu')}>
            <Field label="Họ tên" name="fullName" required defaultValue={p.fullName} />
            <Field label="Ngày sinh" name="dateOfBirth" type="date" defaultValue={p.dateOfBirth ?? ''} />
            <Field label="Điện thoại" name="phone" type="tel" defaultValue={p.phone ?? ''} />
            <Field label="Tiền sử bệnh, dị ứng" name="history" multiline defaultValue={p.history ?? ''} />
          </Form>
        )}
      </Card>
      <div>
      <Card title="Bệnh án">
        <Messages error={chart.error} />
        <ChartView chart={chart.data} />
      </Card>
      <Card title="Đơn thuốc">
        <Messages error={prescriptions.error} />
        <PrescriptionList items={prescriptions.data} />
      </Card>
      </div>
    </div>
  )
}
