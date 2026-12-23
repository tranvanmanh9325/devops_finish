import { CalendarCheck, CalendarDays, Clock, Video } from 'lucide-react'
import { useState } from 'react'
import { Link, useParams, useSearchParams } from 'react-router'
import type { Appointment, Chart, Drug, Prescription, Profile, Slot } from '../api/types'
import { useAction, useLoad } from '../lib/hooks'
import { Badge, Card, DateBlock, Empty, Field, Form, Messages, Stat, time, when } from '../lib/ui'
import { VideoCall } from '../video/VideoCall'
import { ChartView } from './Records'

export function Schedule({ userId }: { userId: string }) {
  const appointments = useLoad<Appointment[]>('/api/appointments/schedule', 5000)
  const free = useLoad<Slot[]>(`/api/appointments/slots?doctorId=${userId}`, 10000)
  const change = useAction()
  const act = async (path: string, method: string) => {
    await change.run(path, method)
    appointments.reload()
    free.reload()
  }
  const profile = useAction()
  const slot = useAction()

  const today = new Date().toDateString()
  const count = (keep: (a: Appointment) => boolean) => appointments.data?.filter(keep).length ?? '–'

  return (
    <>
      <div className="stats">
        <Stat icon={<CalendarDays size={22} />} label="Lịch hẹn hôm nay" value={count((a) => new Date(a.startAt).toDateString() === today)} />
        <Stat icon={<CalendarCheck size={22} />} label="Đã xác nhận, chờ khám" value={count((a) => a.status === 'CONFIRMED')} />
        <Stat icon={<Clock size={22} />} label="Ca còn trống" value={free.data?.length ?? '–'} />
      </div>
      <div className="columns">
      <Card title="Lịch hẹn">
        <Messages error={change.error ?? appointments.error} />
        <Empty when={appointments.data?.length === 0}>Chưa có lịch hẹn.</Empty>
        <ul className="rows">
          {appointments.data?.map((a) => (
            <li key={a.id}>
              <div className="visit">
                <DateBlock iso={a.startAt} />
                <div>
                  <strong>{a.patientName}</strong>
                  <p className="meta"><span><Clock aria-hidden size={14} /> {time(a.startAt)}</span><Badge status={a.status} /></p>
                </div>
              </div>
              <div className="actions">
                {(a.status === 'CONFIRMED' || a.status === 'COMPLETED') && (
                  <Link className="button" to={`/room/${a.id}`}><Video aria-hidden size={18} />Mở phòng khám</Link>
                )}
                {(a.status === 'CONFIRMED' || a.status === 'PENDING_PAYMENT') && (
                  <button className="danger" disabled={change.busy} onClick={() => {
                    if (window.confirm(`Hủy lịch của ${a.patientName}? Tiền đã trả sẽ được hoàn.`)) {
                      void act(`/api/appointments/${a.id}/cancel`, 'POST')
                    }
                  }}>Hủy lịch</button>
                )}
              </div>
            </li>
          ))}
        </ul>
      </Card>
      <div>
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
          <Field label="Số phút" name="minutes" type="number" min={5} max={240} defaultValue={15} required />
        </Form>
        <ul className="rows">
          {free.data?.map((s) => (
            <li key={s.id}>
              <div>Ca trống {when(s.startAt)}</div>
              <button className="secondary" disabled={change.busy} onClick={() => void act(`/api/appointments/slots/${s.id}`, 'DELETE')}>Đóng ca</button>
            </li>
          ))}
        </ul>
      </Card>
      </div>
      </div>
    </>
  )
}

/** Video beside the chart: the doctor writes while talking. The patient gets the video only. */
export function Room({ userId }: { userId: string }) {
  const { id = '' } = useParams()
  const [search] = useSearchParams()
  const appointment = useLoad<Appointment>(`/api/appointments/${id}`, 5000)
  const a = appointment.data
  // Only a first load that fails replaces the page; later failures leave the call running.
  if (!a) return appointment.error ? <Messages error={appointment.error} /> : <p>Đang tải…</p>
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
  const written = useLoad<Prescription[]>('/api/pharmacy/prescriptions/mine')
  const drafted = written.data?.some((p) => p.appointmentId === appointment.id && p.status === 'DRAFT')
  const record = useAction()
  const prescription = useAction()
  const finish = useAction()
  const [items, setItems] = useState<{ drugId: string; quantity: number; dosage: string; label: string }[]>([])

  const prescribe = async () => {
    const ok = await prescription.run('/api/pharmacy/prescriptions', 'POST', {
      appointmentId: appointment.id,
      items: items.map(({ drugId, quantity, dosage }) => ({ drugId, quantity, dosage })),
    }, 'Đã gửi đơn thuốc')
    if (ok) {
      setItems([])
      written.reload()
    }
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
        {drafted && <p className="muted">Đơn nháp đã được tạo từ lịch hẹn: thêm thuốc rồi gửi.</p>}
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
