import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { tokenStorage } from '../../api/client'
import { DemoLoginPage } from './DemoLoginPage'

const json = (status: number, body?: unknown) =>
  new Response(body === undefined ? null : JSON.stringify(body), { status })
const TOKENS = { accessToken: 'demo-access', refreshToken: 'demo-refresh' }

let replies: (() => Response | Promise<Response>)[]
const keys: (string | null)[] = []

beforeEach(() => {
  localStorage.clear()
  keys.length = 0
  vi.stubGlobal(
    'fetch',
    vi.fn(async (_url: string, init?: RequestInit) => {
      keys.push(new Headers(init?.headers).get('Idempotency-Key'))
      return replies.shift()!()
    }),
  )
})

afterEach(() => vi.unstubAllGlobals())

function renderPage() {
  render(
    <MemoryRouter initialEntries={['/login']}>
      <Routes>
        <Route path="/login" element={<DemoLoginPage />} />
        <Route path="/" element={<p>홈 화면</p>} />
      </Routes>
    </MemoryRouter>,
  )
}

/** 제출 버튼을 누르고 요청이 끝나 버튼이 다시 눌릴 수 있게 될 때까지 기다린다. */
async function submit() {
  const count = keys.length
  fireEvent.click(screen.getByRole('button', { name: /체험 시작|다시 시도/ }))
  await waitFor(() => expect(keys).toHaveLength(count + 1))
  await waitFor(() => expect(screen.queryByRole('button', { name: '계정 배정 중…' })).toBeNull())
}

describe('데모 로그인 Idempotency-Key', () => {
  it.each([
    ['네트워크 오류', () => Promise.reject(new TypeError('Failed to fetch'))],
    ['본문 유실(성공 응답의 JSON 파싱 실패)', () => new Response('', { status: 200 })],
    ['프록시 오류(코드 없음)', () => json(502)],
    ['429', () => json(429, { code: 'C429' })],
    ['A009', () => json(409, { code: 'A009' })],
  ])('%s 뒤 재시도는 같은 키를 보낸다(이미 배정된 계정을 돌려받기 위해)', async (_, failure) => {
    replies = [failure, () => json(200, TOKENS)]
    renderPage()

    await submit()
    await submit()

    expect(keys[0]).toBeTruthy()
    expect(keys[1]).toBe(keys[0])
    expect(await screen.findByText('홈 화면')).toBeTruthy()
    expect(tokenStorage.get()).toBe('demo-access')
  })

  it.each(['A008', 'A012', 'A013'])('%s는 배정이 없었음이 확실하므로 재시도에 새 키를 쓴다', async (code) => {
    replies = [() => json(409, { code }), () => json(200, TOKENS)]
    renderPage()

    await submit()
    await submit()

    expect(keys[0]).toBeTruthy()
    expect(keys[1]).toBeTruthy()
    expect(keys[1]).not.toBe(keys[0])
  })

  it('A008이면 계정이 모두 사용 중이라고 안내한다', async () => {
    replies = [() => json(409, { code: 'A008' })]
    renderPage()

    await submit()

    expect(screen.getByText(/테스트 계정 10개가 모두 사용 중이에요/)).toBeTruthy()
  })

  it('버튼이 비활성화되기 전에 두 번 제출돼도 로그인 요청은 한 번만 보낸다', async () => {
    replies = [() => json(200, TOKENS)]
    renderPage()

    // 비활성 버튼 클릭은 무시되므로, 폼 제출을 직접 두 번 보내 동기 가드(submitting ref)만 검증한다
    const form = screen.getByRole('button', { name: '체험 시작' }).closest('form')!
    fireEvent.submit(form)
    fireEvent.submit(form)

    expect(await screen.findByText('홈 화면')).toBeTruthy()
    expect(keys).toHaveLength(1)
  })
})
