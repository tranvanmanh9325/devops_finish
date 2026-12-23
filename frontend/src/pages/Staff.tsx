import type { Appointment, Doctor, Drug, LogEntry, Prescription } from '../api/types'
import { useAction, useLoad } from '../lib/hooks'
import { Badge, Card, Empty, Field, Form, Messages, when } from '../lib/ui'
import { PrescriptionList } from './Records'

export function Reception() {
  const today = useLoad<Appointment[]>('/api/appointments/today', 10000)
  const action = useAction()
  return (
    <Card title="Tiếp nhận">
      <Messages error={action.error ?? today.error} done={action.done} />
      <Empty when={today.data?.length === 0}>Không có lịch trong hôm nay và ngày mai.</Empty>
      <ul className="rows">
        {today.data?.map((a) => (
          <li key={a.id} className="stack">
            <div><strong>{a.patientName}</strong> · {a.doctorName} · {when(a.startAt)} <Badge status={a.status} /></div>
            <Form submit="Lưu sinh hiệu" busy={action.busy} onSubmit={(v) =>
              action.run(`/api/emr/appointments/${a.id}/vitals`, 'PUT', v, 'Đã lưu sinh hiệu')}>
              <Field label="Mạch, huyết áp, nhiệt độ…" name="data" required />
            </Form>
            <Form submit="Lưu bảo hiểm" busy={action.busy} onSubmit={(v) =>
              action.run(`/api/billing/insurance/${a.patientId}`, 'PUT',
                { type: v.type, cardNumber: v.cardNumber, percent: Number(v.percent) },
                'Đã lưu bảo hiểm, áp dụng cho hóa đơn chưa thanh toán và lịch đặt sau')}>
              <label className="field">
                <span>Loại bảo hiểm</span>
                <select name="type">
                  <option value="BHYT">BHYT</option>
                  <option value="BHTN">BHTN</option>
                </select>
              </label>
              <Field label="Số thẻ" name="cardNumber" required />
              <Field label="Tỷ lệ chi trả (%)" name="percent" type="number" min={0} max={100} required />
            </Form>
          </li>
        ))}
      </ul>
    </Card>
  )
}

export function Dispensing() {
  const waiting = useLoad<Prescription[]>('/api/pharmacy/prescriptions', 5000)
  const action = useAction()
  return (
    <Card title="Phát thuốc">
      <Messages error={action.error ?? waiting.error} done={action.done} />
      <PrescriptionList items={waiting.data} onDispense={async (id) => {
        await action.run(`/api/pharmacy/prescriptions/${id}/dispense`, 'POST', undefined, 'Đã phát thuốc')
        waiting.reload()
      }} />
    </Card>
  )
}

export function Admin() {
  const drugs = useLoad<Drug[]>('/api/pharmacy/drugs', 10000)
  const doctors = useLoad<Doctor[]>('/api/appointments/doctors')
  const records = useLoad<LogEntry[]>('/api/emr/audit')
  const prescriptions = useLoad<LogEntry[]>('/api/pharmacy/audit')
  // Each service keeps its own log: shown together, newest first.
  const entries = [
    ...(records.data ?? []).map((e) => ({ ...e, key: `emr-${e.id}` })),
    ...(prescriptions.data ?? []).map((e) => ({ ...e, key: `pharmacy-${e.id}` })),
  ].sort((a, b) => Date.parse(b.at) - Date.parse(a.at))
  const action = useAction()
  const save = async (path: string, method: string, body: unknown) => {
    const ok = await action.run(path, method, body, 'Đã lưu')
    drugs.reload()
    doctors.reload()
    return ok
  }

  return (
    <>
      <Messages error={action.error} done={action.done} />
      <Card title="Kho thuốc">
        <ul className="rows">
          {drugs.data?.map((d) => (
            <li key={d.id}>
              <div><strong>{d.name}</strong> · còn {d.stock} {d.unit}</div>
              <Form submit="Cập nhật" onSubmit={(v) => save(`/api/pharmacy/drugs/${d.id}/stock`, 'PUT', { add: Number(v.add) })}>
                <Field label="Nhập thêm (số âm để trừ)" name="add" type="number" required />
              </Form>
            </li>
          ))}
        </ul>
        <h3>Thêm thuốc</h3>
        <Form submit="Thêm thuốc" onSubmit={(v) => save('/api/pharmacy/drugs', 'POST', { ...v, stock: Number(v.stock) })}>
          <Field label="Tên thuốc" name="name" required />
          <Field label="Đơn vị" name="unit" required />
          <Field label="Số lượng ban đầu" name="stock" type="number" min={0} required />
        </Form>
      </Card>
      <Card title="Phí khám">
        <Empty when={doctors.data?.length === 0}>Chưa bác sĩ nào khai thông tin.</Empty>
        <ul className="rows">
          {doctors.data?.map((d) => (
            <li key={d.id}>
              <div><strong>{d.name}</strong> · {d.specialty}</div>
              <Form keep submit="Lưu phí" onSubmit={(v) => save(`/api/appointments/doctors/${d.id}/fee`, 'PUT', { fee: Number(v.fee) })}>
                <Field label={`Phí của ${d.name}`} name="fee" type="number" min={0} defaultValue={d.fee} required />
              </Form>
            </li>
          ))}
        </ul>
      </Card>
      <Card title="Nhật ký truy cập bệnh án và đơn thuốc">
        <Messages error={records.error ?? prescriptions.error} />
        <div className="table">
          <table>
            <thead><tr><th>Lúc</th><th>Người</th><th>Hồ sơ</th><th>Hành động</th><th>Kết quả</th><th>IP</th></tr></thead>
            <tbody>
              {entries.map((e) => (
                <tr key={e.key}>
                  <td>{when(e.at)}</td><td>{e.actorRoles} {e.actor.slice(0, 8)}</td><td>{e.patientId.slice(0, 8)}</td>
                  <td>{e.action}</td><td>{e.allowed ? 'Cho phép' : 'Từ chối'}</td><td>{e.ip}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Card>
    </>
  )
}
