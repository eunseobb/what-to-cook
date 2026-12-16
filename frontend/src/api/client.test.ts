import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { authFetch, endSession, tokenStorage } from './client'

const API = 'http://localhost:8080'
const json = (status: number, body?: unknown) =>
  new Response(body === undefined ? null : JSON.stringify(body), { status })

function deferred<T>() {
  let resolve!: (value: T) => void
  const promise = new Promise<T>((r) => (resolve = r))
  return { promise, resolve }
}

/** 보호된 API는 Authorization 헤더의 토큰이 valid와 같을 때만 200을 준다. 재발급·로그아웃 응답은 테스트가 정한다. */
function mockServer(valid: string, refresh: () => Promise<Response> | Response) {
  const calls: { url: string; auth: string | null; body?: string }[] = []
  const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const request = input instanceof Request ? input : new Request(input, init)
    const url = request.url.replace(API, '')
    const body = url.startsWith('/api/auth/') ? await request.text() : undefined
    calls.push({ url, auth: request.headers.get('Authorization'), body })
    if (url === '/api/auth/refresh') return refresh()
    if (url === '/api/auth/logout') return json(204)
    return request.headers.get('Authorization') === `Bearer ${valid}` ? json(200, { ok: true }) : json(401)
  })
  vi.stubGlobal('fetch', fetchMock)
  return calls
}

const get = () => authFetch(new Request(`${API}/api/recipes/1/me`))
const assign = vi.fn()

beforeEach(() => {
  localStorage.clear()
  tokenStorage.set({ accessToken: 'old-access', refreshToken: 'old-refresh' })
  // jsdom의 location.assign은 페이지 이동을 구현하지 않아, 로그인 화면 이동 여부만 기록한다
  vi.stubGlobal('location', { ...window.location, pathname: '/mypage', search: '', assign })
})

afterEach(() => {
  vi.unstubAllGlobals()
  assign.mockReset()
})

describe('authFetch 토큰 재발급', () => {
  it('동시에 온 401 여러 개는 재발급을 한 번만 하고 모두 새 토큰으로 재시도한다', async () => {
    const calls = mockServer('new-access', () => json(200, { accessToken: 'new-access', refreshToken: 'new-refresh' }))

    const responses = await Promise.all([get(), get(), get()])

    expect(responses.map((r) => r.status)).toEqual([200, 200, 200])
    expect(calls.filter((c) => c.url === '/api/auth/refresh')).toHaveLength(1)
    expect(tokenStorage.get()).toBe('new-access')
    expect(tokenStorage.getRefresh()).toBe('new-refresh')
  })

  it('재발급 중 로그아웃하면 늦게 온 재발급 응답이 세션을 되살리지 않고, 새 Refresh 토큰을 서버에서 폐기한다', async () => {
    const pending = deferred<Response>()
    const calls = mockServer('new-access', () => pending.promise)

    const result = get()
    await vi.waitFor(() => expect(calls.some((c) => c.url === '/api/auth/refresh')).toBe(true))
    endSession()
    pending.resolve(json(200, { accessToken: 'new-access', refreshToken: 'new-refresh' }))

    expect((await result).status).toBe(401)
    expect(tokenStorage.get()).toBeNull()
    expect(tokenStorage.getRefresh()).toBeNull()
    const revoked = calls.filter((c) => c.url === '/api/auth/logout').map((c) => JSON.parse(c.body!).refreshToken)
    expect(revoked).toEqual(['old-refresh', 'new-refresh'])
    // 사용자가 직접 로그아웃했으므로 로그인 화면으로 보내지 않는다
    expect(assign).not.toHaveBeenCalled()
  })

  it('재발급 중 다른 탭이 먼저 회전시켰으면 그 토큰을 덮어쓰지 않고 이 응답의 토큰을 폐기한 뒤 재시도한다', async () => {
    const pending = deferred<Response>()
    const calls = mockServer('tab2-access', () => pending.promise)

    const result = get()
    await vi.waitFor(() => expect(calls.some((c) => c.url === '/api/auth/refresh')).toBe(true))
    tokenStorage.rotate({ accessToken: 'tab2-access', refreshToken: 'tab2-refresh' })
    pending.resolve(json(200, { accessToken: 'mine-access', refreshToken: 'mine-refresh' }))

    expect((await result).status).toBe(200)
    expect(tokenStorage.get()).toBe('tab2-access')
    expect(tokenStorage.getRefresh()).toBe('tab2-refresh')
    expect(calls.filter((c) => c.url === '/api/auth/logout').map((c) => JSON.parse(c.body!).refreshToken)).toEqual([
      'mine-refresh',
    ])
  })

  it('다른 탭이 같은 Refresh 토큰을 먼저 써서 401이 오면 세션 만료로 보지 않고 그 탭의 토큰으로 재시도한다', async () => {
    const pending = deferred<Response>()
    const calls = mockServer('tab2-access', () => pending.promise)

    const result = get()
    await vi.waitFor(() => expect(calls.some((c) => c.url === '/api/auth/refresh')).toBe(true))
    tokenStorage.rotate({ accessToken: 'tab2-access', refreshToken: 'tab2-refresh' })
    pending.resolve(json(401))

    expect((await result).status).toBe(200)
    expect(tokenStorage.get()).toBe('tab2-access')
    expect(assign).not.toHaveBeenCalled()
  })

  it('재발급 중 다른 계정으로 로그인하면 이전 계정의 요청을 새 계정 토큰으로 다시 보내지 않는다', async () => {
    const pending = deferred<Response>()
    const calls = mockServer('other-access', () => pending.promise)

    const result = get()
    await vi.waitFor(() => expect(calls.some((c) => c.url === '/api/auth/refresh')).toBe(true))
    tokenStorage.set({ accessToken: 'other-access', refreshToken: 'other-refresh' })
    pending.resolve(json(200, { accessToken: 'mine-access', refreshToken: 'mine-refresh' }))

    expect((await result).status).toBe(401)
    expect(calls.filter((c) => c.auth === 'Bearer other-access')).toHaveLength(0)
    expect(tokenStorage.get()).toBe('other-access')
    expect(tokenStorage.getRefresh()).toBe('other-refresh')
  })

  it('Refresh 토큰이 만료(401)되면 토큰을 지우고 로그인 화면으로 보낸다', async () => {
    mockServer('new-access', () => json(401))

    expect((await get()).status).toBe(401)
    expect(tokenStorage.get()).toBeNull()
    expect(assign).toHaveBeenCalledWith('/login?redirect=%2Fmypage')
  })

  it('재발급이 5xx로 실패하면 일시 장애로 보고 로그아웃시키지 않는다', async () => {
    mockServer('new-access', () => json(503))

    await expect(get()).rejects.toThrow('503')
    expect(tokenStorage.get()).toBe('old-access')
    expect(tokenStorage.getRefresh()).toBe('old-refresh')
    expect(assign).not.toHaveBeenCalled()
  })
})
