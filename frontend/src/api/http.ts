/*
 * Responsibility: the only place that talks to the backend. Adds the CSRF header to every change, turns
 * errors into ApiError, and reports a lost session. The session cookie itself is invisible to this code.
 */

export interface ApiErrorBody {
  status: number
  error: string
  message: string
  path: string
  /** Only when an import started and then failed. */
  importId?: number
}

export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
    readonly body: Partial<ApiErrorBody> | null = null,
  ) {
    super(message)
  }
}

export interface Page<T> {
  items: T[]
  page: number
  size: number
  total: number
}

type Params = Record<string, string | number | null | undefined>

const CSRF_COOKIE = '__Host-XSRF-TOKEN'

let onSessionLost: () => void = () => {}
/** Called when the backend says nobody is logged in (session expired or cancelled). */
export function whenSessionLost(handler: () => void) {
  onSessionLost = handler
}

/** Empty params are left out. */
export function getJson<T>(path: string, params: Params = {}): Promise<T> {
  const query = new URLSearchParams()
  for (const [name, value] of Object.entries(params)) {
    if (value !== null && value !== undefined && value !== '') query.set(name, String(value))
  }
  return send<T>(query.size ? `${path}?${query}` : path, {})
}

export async function post<T>(path: string, body?: FormData | object): Promise<T> {
  const attempt = async () => {
    const headers: Record<string, string> = { 'X-XSRF-TOKEN': await csrfToken() }
    const isForm = body instanceof FormData
    if (body && !isForm) headers['Content-Type'] = 'application/json'
    return send<T>(path, { method: 'POST', headers, body: isForm ? body : body && JSON.stringify(body) })
  }
  try {
    return await attempt()
  } catch (e) {
    // The cookie may have been removed or replaced in another tab: fetch it again, once.
    if (!(e instanceof ApiError) || e.code !== 'INVALID_CSRF_TOKEN') throw e
    await send('/api/auth/csrf', {})
    return attempt()
  }
}

async function csrfToken(): Promise<string> {
  const read = () => document.cookie.split('; ').find((c) => c.startsWith(`${CSRF_COOKIE}=`))?.slice(CSRF_COOKIE.length + 1)
  if (!read()) await send('/api/auth/csrf', {})
  return read() ?? ''
}

async function send<T>(url: string, init: RequestInit): Promise<T> {
  let res: Response
  try {
    res = await fetch(url, { ...init, headers: { Accept: 'application/json', ...init.headers } })
  } catch {
    throw new ApiError(0, 'NETWORK_ERROR', 'Cannot reach the server')
  }
  if (!res.ok) {
    const body = (await res.json().catch(() => null)) as Partial<ApiErrorBody> | null
    if (body?.error === 'NOT_LOGGED_IN') onSessionLost()
    throw new ApiError(res.status, body?.error ?? `HTTP_${res.status}`, body?.message ?? 'The server did not answer as expected', body)
  }
  return (res.status === 204 ? undefined : await res.json()) as T
}

export function toApiError(e: unknown): ApiError {
  return e instanceof ApiError ? e : new ApiError(0, 'UNKNOWN', e instanceof Error ? e.message : String(e))
}
