export class ApiError extends Error {
  status: number

  constructor(status: number, detail?: string) {
    super(detail ?? `Yêu cầu thất bại (mã ${status})`)
    this.status = status
  }
}

export async function api<T>(token: string, path: string, method = 'GET', body?: unknown): Promise<T> {
  const headers: Record<string, string> = { Authorization: `Bearer ${token}` }
  if (body !== undefined) headers['Content-Type'] = 'application/json'
  const response = await fetch(path, method === 'GET' ? { headers } : {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  const data = await response.json().catch(() => undefined)
  if (!response.ok) throw new ApiError(response.status, (data as { detail?: string } | undefined)?.detail)
  return data as T
}
