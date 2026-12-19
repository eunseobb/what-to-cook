import createClient from 'openapi-fetch'
import type { components, paths } from './schema'

export type Schemas = components['schemas']

/**
 * 백엔드는 null인 필드를 응답에서 뺀다(jackson non_null). 스펙에는 이 표시가 없어 모든 필드가 필수로 생성되므로,
 * 빠질 수 있는 필드만 optional로 되돌린다. 키 이름은 스키마로 검사된다.
 */
export type Omittable<T, K extends keyof T> = Omit<T, K> & { [P in K]?: T[P] | null }

// 쿠키에 의존하지 않는 토큰 방식. 앱(Capacitor) 웹뷰에서도 같은 방식으로 동작한다.
export const DEMO_MODE = import.meta.env.MODE === 'demo'
const ACCESS_KEY = DEMO_MODE ? 'demoAccessToken' : 'accessToken'
const REFRESH_KEY = DEMO_MODE ? 'demoRefreshToken' : 'refreshToken'
// 로그인마다 새로 만들고 재발급(회전) 때는 유지한다. 같은 세션의 회전인지, 다른 계정의 새 로그인인지 구분한다.
const SESSION_KEY = DEMO_MODE ? 'demoAuthSessionId' : 'authSessionId'

export interface Tokens {
  accessToken: string
  refreshToken: string
}

export const tokenStorage = {
  get: () => localStorage.getItem(ACCESS_KEY),
  getRefresh: () => localStorage.getItem(REFRESH_KEY),
  getSession: () => localStorage.getItem(SESSION_KEY),
  /** 로그인: 새 세션을 시작한다. */
  set: (tokens: Tokens) => {
    // randomUUID는 보안 컨텍스트(https·localhost)에서만 있다. LAN IP로 띄운 개발 서버에서도 로그인되게 대체값을 둔다.
    localStorage.setItem(SESSION_KEY, crypto.randomUUID?.() ?? `${Date.now()}-${Math.random()}`)
    tokenStorage.rotate(tokens)
  },
  /** 재발급: 같은 세션의 토큰만 바꾼다. */
  rotate: ({ accessToken, refreshToken }: Tokens) => {
    localStorage.setItem(ACCESS_KEY, accessToken)
    localStorage.setItem(REFRESH_KEY, refreshToken)
  },
  clear: () => {
    localStorage.removeItem(ACCESS_KEY)
    localStorage.removeItem(REFRESH_KEY)
    localStorage.removeItem(SESSION_KEY)
  },
}

// demo는 프론트 프록시를 통해 같은 origin의 API에만 요청한다.
export const API_BASE_URL = DEMO_MODE
  ? ''
  : import.meta.env.VITE_API_BASE_URL || 'http://localhost:8080'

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

function postRefresh(refreshToken: string) {
  const path = DEMO_MODE ? '/api/auth/demo/refresh' : '/api/auth/refresh'
  return fetch(`${API_BASE_URL}${path}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ refreshToken }),
  })
}

async function revokeDemo(accessToken: string, refreshToken?: string) {
  const post = (token: string) => fetch('/api/auth/demo/logout', {
    method: 'POST',
    keepalive: true,
    headers: { Authorization: `Bearer ${token}` },
  })
  const response = await post(accessToken)
  if (response.status === 401 && refreshToken) {
    const renewed = await postRefresh(refreshToken)
    if (renewed.ok) await post((await renewed.json() as Tokens).accessToken)
  }
}

/** 이 기기의 토큰을 바로 지우고, 서버 폐기는 기다리지 않는다. 진행 중인 재발급은 세션을 복원하지 못한다. */
export function endSession() {
  const accessToken = tokenStorage.get()
  const refreshToken = tokenStorage.getRefresh()
  tokenStorage.clear()
  if (DEMO_MODE) {
    if (accessToken) void revokeDemo(accessToken, refreshToken ?? undefined).catch(() => {})
  } else if (refreshToken) {
    revoke(refreshToken)
  }
}

function refreshTokens(sentToken: string | null, sentSession: string | null): Promise<boolean> {
  async function rotate() {
    if (DEMO_MODE && tokenStorage.get() !== sentToken) {
      return tokenStorage.getSession() === sentSession && tokenStorage.get() !== null
    }
    const refreshToken = tokenStorage.getRefresh()
    if (!refreshToken) return false
    // 네트워크 오류와 5xx 등은 던진다. 일시적 장애로 로그아웃시키지 않기 위해서다.
    const session = tokenStorage.getSession()
    const res = await postRefresh(refreshToken)
    // 토큰은 탭끼리 공유하는 localStorage에 있다. 응답을 기다리는 사이 저장된 토큰이 바뀌었으면
    // (어느 탭에서든 로그아웃했거나, 다른 탭이 먼저 재발급·로그인했으면) 이 응답으로 세션을 덮어쓰지 않는다.
    const current = () => tokenStorage.getRefresh()
    // 백엔드는 무효 토큰에 401, 형식 오류에 400을 준다. 다른 탭이 같은 토큰을 먼저 회전시킨 경우가 아니면 세션 만료다.
    if (res.status === 400 || res.status === 401) return current() !== null && current() !== refreshToken
    if (!res.ok) throw new Error(`토큰 재발급 실패: ${res.status}`)
    const tokens: Tokens = await res.json()
    if (current() !== refreshToken) {
      if (DEMO_MODE) {
        if (tokenStorage.getSession() !== session) void revokeDemo(tokens.accessToken).catch(() => {})
      } else {
        revoke(tokens.refreshToken)
      }
      return current() !== null
    }
    tokenStorage.rotate(tokens)
    return true
  }
  async function rotateWithLock() {
    return DEMO_MODE && navigator.locks
      ? await navigator.locks.request('wtc-demo-refresh', rotate)
      : await rotate()
  }
  refreshing ??= rotateWithLock().finally(() => {
    refreshing = null
  })
  return refreshing
}

function withToken(request: Request) {
  const token = tokenStorage.get()
  if (token) request.headers.set('Authorization', `Bearer ${token}`)
  return request
}

export function loginPath(redirect = window.location.pathname + window.location.search, demoExpired = false) {
  return `/login?redirect=${encodeURIComponent(redirect)}${demoExpired ? '&demoExpired=1' : ''}`
}

// Access 토큰이 만료돼 401이 오면 Refresh로 재발급하고 한 번 다시 보낸다. 재발급에 실패하면 로그인 화면으로 보낸다.
export function authFetch(request: Request): Promise<Response> {
  return fetchWithSession(request, true)
}

export async function checkDemoSession(): Promise<Response> {
  const session = tokenStorage.getSession()
  const response = await fetchWithSession(new Request(new URL('/api/auth/demo/heartbeat', window.location.origin), {
    method: 'POST',
  }), false)
  if (response.status === 401 && tokenStorage.getSession() === session) tokenStorage.clear()
  return response
}

async function fetchWithSession(request: Request, redirectOnExpiry: boolean): Promise<Response> {
  const retry = request.clone()
  const sentToken = tokenStorage.get()
  const sentSession = tokenStorage.getSession()
  const res = await fetch(withToken(request))
  if (res.status !== 401 || !tokenStorage.getRefresh()) return res
  // 다른 요청이 이미 재발급했으면 Refresh 토큰을 다시 회전시키지 않고 새 토큰으로 재시도한다.
  if (tokenStorage.get() !== sentToken || (await refreshTokens(sentToken, sentSession))) {
    // 그 사이 다른 계정으로 로그인했으면 이전 계정의 요청을 새 계정 토큰으로 보내지 않고, 새 로그인도 건드리지 않는다.
    return tokenStorage.getSession() === sentSession ? fetch(withToken(retry)) : res
  }
  // 그 사이 (어느 탭에서든) 로그아웃했으면 로그인 화면으로 보내지 않는다
  if (!tokenStorage.getRefresh() || tokenStorage.getSession() !== sentSession) return res
  tokenStorage.clear()
  if (redirectOnExpiry) window.location.assign(loginPath(undefined, DEMO_MODE))
  return res
}

export const api = createClient<paths>({ baseUrl: API_BASE_URL, fetch: authFetch })

/** 백엔드 ErrorResponse(code, message)를 담은 오류. status로 401·409 등을 구분한다. */
export class ApiError extends Error {
  readonly status: number
  readonly code?: string

  constructor(status: number, code: string | undefined, message: string) {
    super(message)
    this.status = status
    this.code = code
  }
}

/** 화면에 보여줄 오류 문구. 401은 로그인 안내로 바꾼다. */
export function errorMessage(e: unknown) {
  if (e instanceof ApiError) return e.status === 401 ? '로그인이 필요해요.' : e.message
  return '요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요.'
}

/** openapi-fetch 결과가 실패면 ApiError를 던진다. */
export function throwIfFailed(response: Response, error: unknown, fallback: string) {
  if (response.ok) return
  const body = error as { code?: string; message?: string } | undefined
  throw new ApiError(response.status, body?.code, body?.message ?? fallback)
}
