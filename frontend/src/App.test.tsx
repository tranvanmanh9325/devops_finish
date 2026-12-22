import { fireEvent, screen, waitFor } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import App from './App'
import { renderAt, serve } from './test/setup'

const auth = vi.hoisted(() => ({ current: {} as Record<string, unknown> }))
vi.mock('react-oidc-context', () => ({ useAuth: () => auth.current }))

const signedIn = () => ({
  isLoading: false,
  isAuthenticated: true,
  user: { access_token: 'token-1', profile: { sub: 'u1' } },
  signoutRedirect: vi.fn(),
  signinRedirect: vi.fn(),
})
const me = (role: string) => ({ 'GET /api/emr/me': [200, { subject: 'u1', username: 'an', roles: [role] }] as [number, unknown] })

describe('App', () => {
  beforeEach(() => {
    auth.current = { isLoading: false, isAuthenticated: false, signinRedirect: vi.fn() }
  })

  it('offers sign-in when signed out and remembers the page asked for', () => {
    renderAt(<App />, '/appointments')
    fireEvent.click(screen.getByRole('button', { name: 'Đăng nhập' }))
    expect(auth.current.signinRedirect).toHaveBeenCalledWith({ state: { returnTo: '/appointments' } })
  })

  it.each([
    ['PATIENT', 'Đặt lịch khám', 'Tiếp nhận'],
    ['DOCTOR', 'Lịch làm việc', 'Đặt lịch khám'],
    ['NURSE', 'Tiếp nhận', 'Quản trị kho'],
    ['ADMIN', 'Quản trị kho', 'Đặt lịch khám'],
  ])('shows %s only their own menu', async (role, has, hasNot) => {
    auth.current = signedIn()
    serve(me(role))
    renderAt(<App />)
    expect(await screen.findByRole('link', { name: has })).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: hasNot })).not.toBeInTheDocument()
  })

  it('asks to sign in again when the session has expired, and hides old data', async () => {
    auth.current = signedIn()
    serve({ 'GET /api/emr/me': [401, {}] })
    renderAt(<App />)
    expect(await screen.findByRole('alert')).toHaveTextContent('Phiên đăng nhập đã hết hạn')
    fireEvent.click(screen.getByRole('button', { name: 'Đăng nhập lại' }))
    await waitFor(() => expect(auth.current.signinRedirect).toHaveBeenCalled())
    expect(screen.queryByRole('navigation')).not.toBeInTheDocument()
  })

  it('gives someone with two roles both menus', async () => {
    auth.current = signedIn()
    serve({ 'GET /api/emr/me': [200, { subject: 'u1', username: 'an', roles: ['PATIENT', 'DOCTOR'] }] })
    renderAt(<App />)
    expect(await screen.findByRole('link', { name: 'Đặt lịch khám' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Lịch làm việc' })).toBeInTheDocument()
  })
})
