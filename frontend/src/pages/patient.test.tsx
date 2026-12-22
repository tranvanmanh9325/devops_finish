import { fireEvent, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { renderAt, serve } from '../test/setup'
import { Appointments } from './Appointments'
import { Booking } from './Booking'

vi.mock('react-oidc-context', () => ({
  useAuth: () => ({ user: { access_token: 't', profile: { sub: 'p1' } } }),
}))

const slot = { id: 's1', doctorId: 'd1', startAt: '2030-01-02T02:00:00Z', endAt: '2030-01-02T02:20:00Z' }

describe('patient pages', () => {
  it('says when someone else took the slot first', async () => {
    serve({
      'GET /api/appointments/doctors': [200, [{ id: 'd1', name: 'BS Lan', specialty: 'Nội', fee: 200000 }]],
      'GET /api/appointments/slots?doctorId=d1': [200, [slot]],
      'POST /api/appointments': [409, { detail: 'Ca khám vừa có người đặt' }],
    })
    renderAt(<Booking />)
    fireEvent.click(await screen.findByRole('button', { name: /BS Lan/ }))
    fireEvent.click(await screen.findByRole('button', { name: /Đặt ca/ }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Ca khám vừa có người đặt')
  })

  it('pays a held appointment through the simulated gateway', async () => {
    const fetch = serve({
      'GET /api/appointments/mine': [200, [{ id: 'a1', doctorName: 'BS Lan', startAt: slot.startAt,
        status: 'PENDING_PAYMENT', expiresAt: '2030-01-01T00:00:00Z', patientId: 'p1', doctorId: 'd1' }]],
      'GET /api/billing/invoices/mine': [200, [{ appointmentId: 'a1', amount: 40000, discountPercent: 80, status: 'UNPAID' }]],
      'POST /api/billing/invoices/a1/pay': [200, {}],
    })
    renderAt(<Appointments />)
    fireEvent.click(await screen.findByRole('button', { name: /Thanh toán 40.000/ }))
    await vi.waitFor(() => expect(fetch).toHaveBeenCalledWith('/api/billing/invoices/a1/pay',
      expect.objectContaining({ method: 'POST', body: '{"success":true}' })))
  })

  it('offers no self-service cancel once the room is open', async () => {
    const soon = new Date(Date.now() + 5 * 60_000).toISOString()
    serve({ 'GET /api/appointments/mine': [200, [{ id: 'a2', doctorName: 'BS Lan', startAt: soon,
      status: 'CONFIRMED', expiresAt: soon, patientId: 'p1', doctorId: 'd1' }]] })
    renderAt(<Appointments />)
    expect(await screen.findByRole('link', { name: 'Vào phòng khám' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Hủy lịch' })).not.toBeInTheDocument()
  })
})
