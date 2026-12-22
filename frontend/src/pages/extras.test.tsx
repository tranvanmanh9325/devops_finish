import { fireEvent, screen, within } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { renderAt, serve } from '../test/setup'
import { Invoices } from './Invoices'
import { Admin, Reception } from './Staff'

vi.mock('react-oidc-context', () => ({
  useAuth: () => ({ user: { access_token: 't', profile: { sub: 'u1' } } }),
}))

const appointment = { id: 'ab12cd34-0000', doctorName: 'BS Lan', patientName: 'An', patientId: 'p1', doctorId: 'd1',
  startAt: '2030-01-02T02:00:00Z', status: 'CONFIRMED', expiresAt: '2030-01-01T00:00:00Z' }
const entry = { id: 1, actor: 'aaaaaaaa', actorRoles: 'NURSE', patientId: 'bbbbbbbb', allowed: true, ip: '1.1.1.1' }

describe('invoices, insurance and the audit log', () => {
  it('shows what the insurance took off an invoice', async () => {
    serve({
      'GET /api/appointments/mine': [200, [appointment]],
      'GET /api/billing/invoices/mine': [200, [{ appointmentId: appointment.id, fee: 200000, discountPercent: 30,
        amount: 140000, status: 'PAID', insuranceType: 'BHTN', createdAt: '2030-01-01T00:00:00Z' }]],
    })
    renderAt(<Invoices />)
    const invoice = (await screen.findByText('HD-AB12CD34')).closest('li')!
    expect(within(invoice).getByText('BHTN chi trả 30%')).toBeInTheDocument()
    expect(within(invoice).getByText('140.000 đ')).toBeInTheDocument()
    expect(await within(invoice).findByText(/BS Lan/)).toBeInTheDocument()
    expect(within(invoice).getByRole('button', { name: 'In hóa đơn' })).toBeInTheDocument()
  })

  it('lets reception choose BHTN', async () => {
    const fetch = serve({
      'GET /api/appointments/today': [200, [appointment]],
      'PUT /api/billing/insurance/p1': [200, {}],
    })
    renderAt(<Reception />)
    fireEvent.change(await screen.findByLabelText('Loại bảo hiểm'), { target: { value: 'BHTN' } })
    fireEvent.change(screen.getByLabelText('Số thẻ *'), { target: { value: 'TN1' } })
    fireEvent.change(screen.getByLabelText('Tỷ lệ chi trả (%) *'), { target: { value: '30' } })
    fireEvent.click(screen.getByRole('button', { name: 'Lưu bảo hiểm' }))
    await vi.waitFor(() => expect(fetch).toHaveBeenCalledWith('/api/billing/insurance/p1', expect.objectContaining({
      body: '{"type":"BHTN","cardNumber":"TN1","percent":30}' })))
  })

  it('shows record and prescription accesses in one log, newest first', async () => {
    serve({
      'GET /api/emr/audit': [200, [{ ...entry, action: 'READ_RECORDS', at: '2030-01-01T00:00:00Z' }]],
      'GET /api/pharmacy/audit': [200, [{ ...entry, action: 'DISPENSE', at: '2030-01-02T00:00:00Z' }]],
    })
    renderAt(<Admin />)
    await screen.findByText('DISPENSE')
    await screen.findByText('READ_RECORDS')
    const rows = screen.getAllByRole('row').slice(1)
    expect(rows.map((r) => within(r).getAllByRole('cell')[3].textContent)).toEqual(['DISPENSE', 'READ_RECORDS'])
  })
})
