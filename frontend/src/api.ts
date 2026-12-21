export const apiBase = import.meta.env.VITE_API_BASE_URL ?? ''

export type ApiResponse<T> = { code?: number; message?: string; data?: T }

export type DocumentItem = {
  fileMd5: string
  fileName: string
  totalSize?: number
  status?: number | string
  orgTag?: string
  orgTagName?: string
  isPublic?: boolean
  createdAt?: string
  actualChunkCount?: number
}

export type Reference = {
  fileMd5?: string
  fileName?: string
  pageNumber?: number
  anchorText?: string
  matchedChunkText?: string
  evidenceSnippet?: string
  score?: number
  chunkId?: string
}

export class ApiError extends Error {
  constructor(public status: number, message: string) { super(message) }
}

async function request<T>(path: string, init: RequestInit, token: string | null): Promise<ApiResponse<T>> {
  const headers = new Headers(init.headers)
  if (token) headers.set('Authorization', `Bearer ${token}`)
  if (init.body && !(init.body instanceof FormData)) headers.set('Content-Type', 'application/json')
  const response = await fetch(apiBase + path, { ...init, headers, signal: init.signal ?? AbortSignal.timeout(120000) })
  const rotated = response.headers.get('New-Token')
  if (rotated && token && token === localStorage.getItem('rag_token')) localStorage.setItem('rag_token', rotated)
  const body = await response.json().catch(() => null) as ApiResponse<T> | null
  const status = response.ok ? (body?.code ?? (body && 'data' in body ? 200 : 502)) : response.status
  if (status < 200 || status >= 300) {
    const fallback = status === 403 ? '权限不足' : status === 401 ? '登录已失效' : '请求失败'
    throw new ApiError(status, `${body?.message || fallback}（${status}）`)
  }
  return body!
}

let sessionGeneration = 0
export function clearSession() {
  sessionGeneration++
  localStorage.removeItem('rag_token')
  localStorage.removeItem('rag_refresh_token')
  window.dispatchEvent(new Event('session-ended'))
}

let refreshing: Promise<void> | undefined
async function refresh(token: string) {
  const credential = localStorage.getItem('rag_refresh_token')
  try {
    if (!credential) throw new ApiError(401, '请重新登录')
    const result = await request<{token: string; refreshToken: string}>('/api/v1/auth/refreshToken', {
      method: 'POST', body: JSON.stringify({refreshToken: credential})
    }, null)
    if (localStorage.getItem('rag_token') !== token) throw new Error('会话已变更')
    if (!result.data?.token || !result.data.refreshToken) throw new Error('刷新响应不完整')
    localStorage.setItem('rag_token', result.data.token)
    localStorage.setItem('rag_refresh_token', result.data.refreshToken)
  } catch (error) {
    if (error instanceof ApiError && error.status === 401 && localStorage.getItem('rag_token') === token) clearSession()
    throw error
  }
}

export async function api<T>(path: string, init: RequestInit = {}): Promise<ApiResponse<T>> {
  const token = localStorage.getItem('rag_token')
  const generation = sessionGeneration
  try { return await request<T>(path, init, token) }
  catch (error) {
    if (!token || !(error instanceof ApiError) || error.status !== 401 || /users\/(login|register|logout)/.test(path)) throw error
    if (localStorage.getItem('rag_token') === token) {
      refreshing ??= refresh(token).finally(() => { refreshing = undefined })
      await refreshing
    } else if (generation !== sessionGeneration) {
      // A different login may have replaced this session.
      throw error
    }
    const replacement = localStorage.getItem('rag_token')
    if (!replacement) throw error
    try { return await request<T>(path, init, replacement) }
    catch (retryError) {
      if (retryError instanceof ApiError && retryError.status === 401 && localStorage.getItem('rag_token') === replacement) clearSession()
      throw retryError
    }
  }
}

export function errorMessage(error: unknown) {
  return error instanceof Error ? error.message : '请求失败，请稍后重试'
}

export function formatBytes(bytes = 0) {
  if (bytes < 1024 * 1024) return `${Math.max(1, Math.round(bytes / 1024))} KB`
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`
}

export function documentStatus(status: DocumentItem['status'], chunks = 0) {
  switch (Number(status)) {
    case 0: return { label: '分片上传中', tone: 'warning' }
    case 1: return chunks > 0 ? { label: '已索引', tone: 'success' } : { label: '已合并，待确认索引', tone: 'neutral' }
    case 2: return { label: '合并中', tone: 'warning' }
    default: return { label: '未知状态', tone: 'neutral' }
  }
}
export function showDocument(source: Reference, download = false) {
  window.dispatchEvent(new CustomEvent('open-document', { detail: { source, download } }))
}
