import '@testing-library/jest-dom/vitest'
import { cleanup, render, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ProfilePage } from './ProfilePage'

const auth = vi.hoisted(() => ({ current: {} as Record<string, unknown> }))
vi.mock('react-oidc-context', () => ({ useAuth: () => auth.current }))

const signedIn = () => ({
  isLoading: false,
  isAuthenticated: true,
  user: { access_token: 'token-1' },
  signoutRedirect: vi.fn(),
})

const respond = (status: number, body: unknown) =>
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify(body), { status })))

describe('ProfilePage', () => {
  beforeEach(() => {
    auth.current = { isLoading: false, isAuthenticated: false, signinRedirect: vi.fn() }
  })
  afterEach(() => {
    cleanup()
    vi.unstubAllGlobals()
  })

  it('offers sign-in when signed out', () => {
    render(<ProfilePage />)
    expect(screen.getByRole('button', { name: 'Đăng nhập' })).toBeInTheDocument()
  })

  it('shows username and roles when signed in', async () => {
    auth.current = signedIn()
    respond(200, { subject: 'u1', username: 'patient1', roles: ['PATIENT'] })
    render(<ProfilePage />)
    expect(await screen.findByText('patient1')).toBeInTheDocument()
    expect(screen.getByText('PATIENT')).toBeInTheDocument()
    expect(fetch).toHaveBeenCalledWith('/api/emr/me', { headers: { Authorization: 'Bearer token-1' } })
  })

  it('says the session expired on 401', async () => {
    auth.current = signedIn()
    respond(401, {})
    render(<ProfilePage />)
    expect(await screen.findByRole('alert')).toHaveTextContent('Phiên đăng nhập đã hết hạn')
  })
})
