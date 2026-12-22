import { act, renderHook, waitFor } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { serve } from '../test/setup'
import { useLoad } from './hooks'

vi.mock('react-oidc-context', () => ({ useAuth: () => ({ user: { access_token: 't' } }) }))

describe('useLoad', () => {
  it('keeps what it has when a later poll fails, so open forms and calls survive', async () => {
    serve({ 'GET /api/x': [200, { n: 1 }] })
    const { result } = renderHook(() => useLoad<{ n: number }>('/api/x'))
    await waitFor(() => expect(result.current.data).toEqual({ n: 1 }))
    serve({ 'GET /api/x': [504, {}] })
    act(() => result.current.reload())
    await waitFor(() => expect(result.current.error).toBeDefined())
    expect(result.current.data).toEqual({ n: 1 })
  })
})
