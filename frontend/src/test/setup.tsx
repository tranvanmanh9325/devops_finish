import '@testing-library/jest-dom/vitest'
import { cleanup, render } from '@testing-library/react'
import type { ReactNode } from 'react'
import { MemoryRouter } from 'react-router'
import { afterEach, vi } from 'vitest'

export type Reply = [status: number, body: unknown]

/** Answers fetch by "METHOD /path"; anything unlisted is an empty list. */
export function serve(routes: Record<string, Reply>) {
  const fetch = vi.fn(async (input: string, init?: RequestInit) => {
    const [status, body] = routes[`${init?.method ?? 'GET'} ${input}`] ?? [200, []]
    return new Response(JSON.stringify(body), { status })
  })
  vi.stubGlobal('fetch', fetch)
  return fetch
}

export const renderAt = (ui: ReactNode, path = '/') => render(<MemoryRouter initialEntries={[path]}>{ui}</MemoryRouter>)

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})
