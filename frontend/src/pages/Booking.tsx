import { useState } from 'react'
import { useNavigate } from 'react-router'
import type { Doctor, Slot } from '../api/types'
import { useAction, useLoad } from '../lib/hooks'
import { Card, Empty, Messages, money, when } from '../lib/ui'

export function Booking() {
  const doctors = useLoad<Doctor[]>('/api/appointments/doctors')
  const [doctor, setDoctor] = useState<Doctor>()
  const slots = useLoad<Slot[]>(doctor ? `/api/appointments/slots?doctorId=${doctor.id}` : null)
  const [filter, setFilter] = useState('')
  const action = useAction()
  const navigate = useNavigate()

  const book = async (slot: Slot) => {
    if (await action.run('/api/appointments', 'POST', { slotId: slot.id })) navigate('/appointments')
    else slots.reload()
  }
  const found = doctors.data?.filter((d) => `${d.name} ${d.specialty}`.toLowerCase().includes(filter.toLowerCase()))

  return (
    <>
      <Card title="Chọn bác sĩ">
        <label className="field">
          <span>Tìm theo tên hoặc chuyên khoa</span>
          <input type="search" value={filter} onChange={(e) => setFilter(e.target.value)} />
        </label>
        <Messages error={doctors.error} />
        <div className="choices">
          {found?.map((d) => (
            <button key={d.id} className="choice" aria-pressed={doctor?.id === d.id} onClick={() => setDoctor(d)}>
              <strong>{d.name}</strong> <span>{d.specialty}</span> <span>{money(d.fee)}</span>
            </button>
          ))}
        </div>
        <Empty when={found?.length === 0}>Chưa có bác sĩ phù hợp.</Empty>
      </Card>
      {doctor && (
        <Card title={`Ca còn trống của ${doctor.name}`}>
          <Messages error={action.error ?? slots.error} />
          <div className="choices">
            {slots.data?.map((s) => (
              <button key={s.id} className="choice" disabled={action.busy} onClick={() => void book(s)}>
                Đặt ca {when(s.startAt)}
              </button>
            ))}
          </div>
          <Empty when={slots.data?.length === 0}>Không còn ca trống.</Empty>
        </Card>
      )}
    </>
  )
}
