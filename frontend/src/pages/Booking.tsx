import { Search } from 'lucide-react'
import { useState } from 'react'
import { useNavigate } from 'react-router'
import type { Doctor, Slot } from '../api/types'
import { useAction, useLoad } from '../lib/hooks'
import { Avatar, Card, Empty, Messages, money, time, when } from '../lib/ui'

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

  const days = new Map<string, Slot[]>()
  for (const s of slots.data ?? []) {
    const day = new Date(s.startAt).toLocaleDateString('vi-VN', { weekday: 'long', day: 'numeric', month: 'numeric' })
    days.set(day, [...(days.get(day) ?? []), s])
  }

  return (
    <>
      <Card title="Chọn bác sĩ">
        <label className="search">
          <span className="sr-only">Tìm theo tên hoặc chuyên khoa</span>
          <Search aria-hidden size={18} />
          <input type="search" placeholder="Tìm theo tên hoặc chuyên khoa" value={filter} onChange={(e) => setFilter(e.target.value)} />
        </label>
        <Messages error={doctors.error} />
        <div className="doctors">
          {found?.map((d) => (
            <button key={d.id} className="choice doctor" aria-pressed={doctor?.id === d.id} onClick={() => setDoctor(d)}>
              <Avatar name={d.name} />
              <div>
                <strong>{d.name}</strong>
                <span>{d.specialty}</span>
                <span className="fee">{money(d.fee)}</span>
              </div>
            </button>
          ))}
        </div>
        <Empty when={found?.length === 0}>Chưa có bác sĩ phù hợp.</Empty>
      </Card>
      {doctor && (
        <Card title={`Ca còn trống của ${doctor.name}`}>
          <Messages error={action.error ?? slots.error} />
          {[...days].map(([day, list]) => (
            <div key={day} className="day">
              <h3>{day}</h3>
              <div className="choices">
                {list.map((s) => (
                  <button key={s.id} className="choice slot" aria-label={`Đặt ca ${when(s.startAt)}`} disabled={action.busy} onClick={() => void book(s)}>
                    {time(s.startAt)}
                  </button>
                ))}
              </div>
            </div>
          ))}
          <Empty when={slots.data?.length === 0}>Không còn ca trống.</Empty>
        </Card>
      )}
    </>
  )
}
