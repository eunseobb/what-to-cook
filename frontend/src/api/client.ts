import createClient from 'openapi-fetch'
import type { paths } from './schema'

// 쿠키에 의존하지 않는 토큰 방식. 앱(Capacitor) 웹뷰에서도 같은 방식으로 동작한다.
const ACCESS_KEY = 'accessToken'
const REFRESH_KEY = 'refreshToken'

export interface Tokens {
  accessToken: string
  refreshToken: string
}

export const tokenStorage = {
  get: () => localStorage.getItem(ACCESS_KEY),
  getRefresh: () => localStorage.getItem(REFRESH_KEY),
  set: ({ accessToken, refreshToken }: Tokens) => {
    localStorage.setItem(ACCESS_KEY, accessToken)
    localStorage.setItem(REFRESH_KEY, refreshToken)
  },
  clear: () => {
    localStorage.removeItem(ACCESS_KEY)
    localStorage.removeItem(REFRESH_KEY)
  },
}

// 앱으로 전환하면 웹뷰 origin이 API 서버와 달라지므로 API 주소는 환경변수로 받은 절대 주소를 쓴다.
export const API_BASE_URL = import.meta.env.VITE_API_BASE_URL || 'http://localhost:8080'

// Refresh 토큰은 한 번 쓰면 무효가 되므로, 동시에 401이 여러 개 와도 재발급은 한 번만 한다.
let refreshing: Promise<boolean> | null = null
// 로그아웃할 때마다 올린다. 요청이 끝났을 때 값이 바뀌었으면 그 사이 로그아웃된 것이다.
let session = 0

// 서버의 Refresh 토큰을 폐기한다. 실패해도 이 기기의 로그아웃은 이미 끝났으므로 무시한다.
function revoke(refreshToken: string) {
  fetch(`${API_BASE_URL}/api/auth/logout`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ refreshToken }),
  }).catch(() => {})
}

/** 이 기기의 토큰을 바로 지우고, 서버 폐기는 기다리지 않는다. 진행 중인 재발급은 세션을 복원하지 못한다. */
export function endSession() {
  session++
  const refreshToken = tokenStorage.getRefresh()
  tokenStorage.clear()
  if (refreshToken) revoke(refreshToken)
}

function refreshTokens(): Promise<boolean> {
  refreshing ??= (async () => {
    const started = session
    const refreshToken = tokenStorage.getRefresh()
    if (!refreshToken) return false
    // 네트워크 오류와 5xx 등은 던진다. 일시적 장애로 로그아웃시키지 않기 위해서다.
    const res = await fetch(`${API_BASE_URL}/api/auth/refresh`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ refreshToken }),
    })
    // 백엔드는 무효 토큰에 401, 형식 오류에 400을 준다. 이 둘만 세션 만료로 본다.
    if (res.status === 400 || res.status === 401) return false
    if (!res.ok) throw new Error(`토큰 재발급 실패: ${res.status}`)
    const tokens: Tokens = await res.json()
    // 재발급 도중 로그아웃했으면 새 토큰을 저장하지 않고, 회전된 Refresh 토큰도 폐기한다
    if (session !== started) {
      revoke(tokens.refreshToken)
      return false
    }
    tokenStorage.set(tokens)
    return true
  })().finally(() => {
    refreshing = null
  })
  return refreshing
}

function withToken(request: Request) {
  const token = tokenStorage.get()
  if (token) request.headers.set('Authorization', `Bearer ${token}`)
  return request
}

export function loginPath(redirect = window.location.pathname + window.location.search) {
  return `/login?redirect=${encodeURIComponent(redirect)}`
}

// Access 토큰이 만료돼 401이 오면 Refresh로 재발급하고 한 번 다시 보낸다. 재발급에 실패하면 로그인 화면으로 보낸다.
export async function authFetch(request: Request): Promise<Response> {
  const retry = request.clone()
  const started = session
  const sentToken = tokenStorage.get()
  const res = await fetch(withToken(request))
  if (res.status !== 401 || !tokenStorage.getRefresh()) return res
  // 다른 요청이 이미 재발급했으면 Refresh 토큰을 다시 회전시키지 않고 새 토큰으로 재시도한다.
  if (tokenStorage.get() !== sentToken || (await refreshTokens())) return fetch(withToken(retry))
  // 그 사이 사용자가 로그아웃했으면 로그인 화면으로 보내지 않는다
  if (session !== started) return res
  tokenStorage.clear()
  window.location.assign(loginPath())
  return res
}

export const api = createClient<paths>({ baseUrl: API_BASE_URL, fetch: authFetch })
