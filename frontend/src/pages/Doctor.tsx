import { useState } from 'react'
import { Link, useParams, useSearchParams } from 'react-router'
import type { Appointment, Chart, Drug, Profile } from '../api/types'
import { useAction, useLoad } from '../lib/hooks'
import { Badge, Card, Empty, Field, Form, Messages, when } from '../lib/ui'
import { VideoCall } from '../video/VideoCall'
import { ChartView } from './Records'

export function Schedule() {
  const appointments = useLoad<Appointment[]>('/api/appointments/mine', 5000)
  const profile = useAction()
  const slot = useAction()

  return (
    <>
      <Card title="Lịch hẹn">
        <Messages error={appointments.error} />
        <Empty when={appointments.data?.length === 0}>Chưa có lịch hẹn.</Empty>
        <ul className="rows">
          {appointments.data?.map((a) => (
            <li key={a.id}>
              <div><strong>{a.patientName}</strong> · {when(a.startAt)} <Badge status={a.status} /></div>
              {(a.status === 'CONFIRMED' || a.status === 'COMPLETED') && (
                <Link className="button" to={`/room/${a.id}`}>Mở phòng khám</Link>
              )}
            </li>
          ))}
        </ul>
      </Card>
      <Card title="Thông tin hành nghề">
        <Messages error={profile.error} done={profile.done} />
        <Form keep submit="Lưu" busy={profile.busy} onSubmit={(v) => profile.run('/api/appointments/doctors/me', 'PUT', v, 'Đã lưu')}>
          <Field label="Tên hiển thị" name="name" required />
          <Field label="Chuyên khoa" name="specialty" required />
        </Form>
      </Card>
      <Card title="Mở ca khám">
        <Messages error={slot.error} done={slot.done} />
        <Form submit="Thêm ca" busy={slot.busy} onSubmit={(v) => slot.run('/api/appointments/slots', 'POST',
          { startAt: new Date(v.startAt).toISOString(), minutes: Number(v.minutes) }, 'Đã thêm ca')}>
          <Field label="Bắt đầu" name="startAt" type="datetime-local" required />
          <Field label="Số phút" name="minutes" type="number" min={5} max={240} defaultValue={20} required />
        </Form>
      </Card>
    </>
  )
}

/** Video beside the chart: the doctor writes while talking. The patient gets the video only. */
export function Room({ userId }: { userId: string }) {
  const { id = '' } = useParams()
  const [search] = useSearchParams()
  const appointment = useLoad<Appointment>(`/api/appointments/${id}`, 5000)
  const a = appointment.data
  if (appointment.error) return <Messages error={appointment.error} />
  if (!a) return <p>Đang tải…</p>
  const isDoctor = a.doctorId === userId

  return (
    <div className={isDoctor ? 'room' : undefined}>
      <Card title={`Phòng khám: ${isDoctor ? a.patientName : a.doctorName}`}>
        <p><Badge status={a.status} /> {when(a.startAt)}</p>
        {a.status === 'CONFIRMED' && <VideoCall appointmentId={id} relayOnly={search.has('relay')} />}
      </Card>
      {isDoctor && <Consultation appointment={a} onCompleted={appointment.reload} />}
    </div>
  )
}

function Consultation({ appointment, onCompleted }: { appointment: Appointment; onCompleted: () => void }) {
  const base = `/api/emr/patients/${appointment.patientId}`
  const profile = useLoad<Profile>(base)
  const chart = useLoad<Chart>(`${base}/records`)
  const drugs = useLoad<Drug[]>('/api/pharmacy/drugs')
  const record = useAction()
  const prescription = useAction()
  const finish = useAction()
  const [items, setItems] = useState<{ drugId: string; quantity: number; dosage: string; label: string }[]>([])

  const prescribe = async () => {
    const ok = await prescription.run('/api/pharmacy/prescriptions', 'POST', {
      appointmentId: appointment.id,
      items: items.map(({ drugId, quantity, dosage }) => ({ drugId, quantity, dosage })),
    }, 'Đã gửi đơn thuốc')
    if (ok) setItems([])
  }

  return (
    <div>
      <Card title="Bệnh án">
        <Messages error={profile.error ?? chart.error} />
        {profile.data?.history && <p><strong>Tiền sử:</strong> {profile.data.history}</p>}
        <ChartView chart={chart.data} />
      </Card>
      <Card title="Ghi kết quả khám">
        <Messages error={record.error} done={record.done} />
        <Form submit="Lưu bệnh án" busy={record.busy} onSubmit={async (v) => {
          const ok = await record.run('/api/emr/records', 'POST', { appointmentId: appointment.id, ...v }, 'Đã lưu bệnh án')
          if (ok) chart.reload()
          return ok
        }}>
          <Field label="Chẩn đoán" name="diagnosis" required multiline />
          <Field label="Ghi chú" name="notes" multiline />
          <Field label="Kết quả xét nghiệm" name="results" multiline />
        </Form>
      </Card>
      <Card title="Kê đơn">
        <Messages error={prescription.error ?? drugs.error} done={prescription.done} />
        <Form submit="Thêm vào đơn" onSubmit={(v) => {
          const drug = drugs.data?.find((d) => d.id === v.drugId)
          if (!drug || items.some((i) => i.drugId === drug.id)) return
          setItems([...items, { drugId: drug.id, quantity: Number(v.quantity), dosage: v.dosage, label: drug.name }])
          return Promise.resolve(true)
        }}>
          <label className="field">
            <span>Thuốc *</span>
            <select name="drugId" required>
              {drugs.data?.map((d) => <option key={d.id} value={d.id}>{d.name} (còn {d.stock} {d.unit})</option>)}
            </select>
          </label>
          <Field label="Số lượng" name="quantity" type="number" min={1} max={1000} required />
          <Field label="Cách dùng" name="dosage" required />
        </Form>
        <ul>{items.map((i) => <li key={i.drugId}>{i.label} × {i.quantity}: {i.dosage}</li>)}</ul>
        {items.length > 0 && <button disabled={prescription.busy} onClick={() => void prescribe()}>Gửi đơn thuốc</button>}
      </Card>
      {appointment.status === 'CONFIRMED' && (
        <>
          <Messages error={finish.error} />
          <button disabled={finish.busy} onClick={async () => {
            if (await finish.run(`/api/appointments/${appointment.id}/complete`, 'POST')) onCompleted()
          }}>Kết thúc ca khám</button>
        </>
      )}
    </div>
  )
}
