import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { autocompleteIngredients, type IngredientOption } from '../../api/search'
import { IngredientSearchBar } from './IngredientSearchBar'

vi.mock('../../api/search', () => ({ autocompleteIngredients: vi.fn() }))

// 검색어별 응답을 테스트가 원하는 순서로 돌려준다. 취소(abort)는 무시해 늦게 온 응답을 재현한다.
const pending = new Map<string, (items: IngredientOption[]) => void>()
const mocked = vi.mocked(autocompleteIngredients)

beforeEach(() => {
  pending.clear()
  mocked.mockReset()
  mocked.mockImplementation((q) => new Promise((resolve) => pending.set(q, resolve)))
})

const input = () => screen.getByRole('combobox', { name: '재료 입력' })

async function type(text: string) {
  fireEvent.change(input(), { target: { value: text } })
  await waitFor(() => expect(pending.has(text.trim())).toBe(true))
}

describe('IngredientSearchBar 자동완성', () => {
  it('입력이 바뀐 뒤 도착한 이전 검색어의 후보는 보여주지도, Enter로 고르지도 않는다', async () => {
    const onSearch = vi.fn()
    render(<IngredientSearchBar onSearch={onSearch} />)

    await type('감')
    await type('감자')
    pending.get('감')!([{ id: 1, name: '감' }])
    await act(async () => {}) // 늦게 온 응답의 then(setSuggestions)까지 반영한다

    expect(screen.queryAllByRole('option')).toHaveLength(0)
    fireEvent.keyDown(input(), { key: 'Enter' })
    expect(screen.queryByRole('button', { name: '감 빼기' })).toBeNull()

    pending.get('감자')!([{ id: 2, name: '감자' }])
    expect(await screen.findByRole('option', { name: '감자' })).toBeTruthy()
    fireEvent.keyDown(input(), { key: 'Enter' })
    expect(screen.getByRole('button', { name: '감자 빼기' })).toBeTruthy()
    expect(input()).toHaveProperty('value', '')
  })

  it('앞뒤 공백만 다른 입력은 같은 검색어로 보고 후보를 유지한다', async () => {
    render(<IngredientSearchBar onSearch={vi.fn()} />)

    await type('양파')
    pending.get('양파')!([{ id: 3, name: '양파' }])
    expect(await screen.findByRole('option', { name: '양파' })).toBeTruthy()

    fireEvent.change(input(), { target: { value: '양파 ' } })
    expect(screen.getByRole('option', { name: '양파' })).toBeTruthy()
  })

  it('이미 칩으로 고른 재료는 후보에서 뺀다', async () => {
    render(<IngredientSearchBar initialIngredients={[{ id: 4, name: '대파' }]} onSearch={vi.fn()} />)

    await type('파')
    pending.get('파')!([
      { id: 4, name: '대파' },
      { id: 5, name: '쪽파' },
    ])

    expect(await screen.findByRole('option', { name: '쪽파' })).toBeTruthy()
    expect(screen.queryByRole('option', { name: '대파' })).toBeNull()
  })
})
