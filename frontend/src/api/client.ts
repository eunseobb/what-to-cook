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

// 서버의 Refresh 토큰을 폐기한다. keepalive라 로그아웃 직후 탭을 닫아도 요청이 끝까지 간다. 실패는 무시한다.
function revoke(refreshToken: string) {
  fetch(`${API_BASE_URL}/api/auth/logout`, {
    method: 'POST',
    keepalive: true,
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ refreshToken }),
  }).catch(() => {})
}

/** 이 기기의 토큰을 바로 지우고, 서버 폐기는 기다리지 않는다. 진행 중인 재발급은 세션을 복원하지 못한다. */
export function endSession() {
  const refreshToken = tokenStorage.getRefresh()
  tokenStorage.clear()
  if (refreshToken) revoke(refreshToken)
}

function refreshTokens(): Promise<boolean> {
  refreshing ??= (async () => {
    const refreshToken = tokenStorage.getRefresh()
    if (!refreshToken) return false
    // 네트워크 오류와 5xx 등은 던진다. 일시적 장애로 로그아웃시키지 않기 위해서다.
    const res = await fetch(`${API_BASE_URL}/api/auth/refresh`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ refreshToken }),
    })
    // 토큰은 탭끼리 공유하는 localStorage에 있다. 응답을 기다리는 사이 저장된 토큰이 바뀌었으면
    // (어느 탭에서든 로그아웃했거나, 다른 탭이 먼저 재발급·로그인했으면) 이 응답으로 세션을 덮어쓰지 않는다.
    const current = () => tokenStorage.getRefresh()
    // 백엔드는 무효 토큰에 401, 형식 오류에 400을 준다. 다른 탭이 같은 토큰을 먼저 회전시킨 경우가 아니면 세션 만료다.
    if (res.status === 400 || res.status === 401) return current() !== null && current() !== refreshToken
    if (!res.ok) throw new Error(`토큰 재발급 실패: ${res.status}`)
    const tokens: Tokens = await res.json()
    if (current() !== refreshToken) {
      revoke(tokens.refreshToken)
      return current() !== null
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
  const sentToken = tokenStorage.get()
  const res = await fetch(withToken(request))
  if (res.status !== 401 || !tokenStorage.getRefresh()) return res
  // 다른 요청이 이미 재발급했으면 Refresh 토큰을 다시 회전시키지 않고 새 토큰으로 재시도한다.
  if (tokenStorage.get() !== sentToken || (await refreshTokens())) return fetch(withToken(retry))
  // 그 사이 (어느 탭에서든) 로그아웃했으면 로그인 화면으로 보내지 않는다
  if (!tokenStorage.getRefresh()) return res
  tokenStorage.clear()
  window.location.assign(loginPath())
  return res
}

export const api = createClient<paths>({ baseUrl: API_BASE_URL, fetch: authFetch })
