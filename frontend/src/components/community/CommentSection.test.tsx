import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createComment, fetchComments, type CommentItem } from '../../api/community'
import type { CursorPage } from '../../api/recipe'
import { CommentSection } from './CommentSection'

vi.mock('../../api/community', () => ({ fetchComments: vi.fn(), createComment: vi.fn(), report: vi.fn() }))

const fetchMock = vi.mocked(fetchComments)
const createMock = vi.mocked(createComment)

function deferred<T>() {
  let resolve!: (value: T) => void
  const promise = new Promise<T>((r) => (resolve = r))
  return { promise, resolve }
}

const comment = (id: number, nickname: string, replies: CommentItem[] = []): CommentItem => ({
  id,
  content: `댓글 ${id}`,
  authorId: id,
  authorNickname: nickname,
  deleted: false,
  hidden: false,
  createdAt: new Date().toISOString(),
  replies,
})
const page = (items: CommentItem[], nextCursor: string | null = null): CursorPage<CommentItem> => ({
  items,
  nextCursor,
  hasNext: nextCursor !== null,
})

/** 화면 순서대로 최상위 댓글의 "작성자:내용"을 돌려준다. */
const threads = () =>
  screen
    .getAllByRole('listitem')
    .filter((li) => li.classList.contains('comments__thread'))
    .map((li) => {
      const row = li.querySelector('.comment')!
      return `${row.querySelector('.comment__author')!.textContent}:${row.querySelector('.comment__content')!.textContent}`
    })

async function post(content: string, form = screen.getByRole('textbox', { name: '댓글을 남겨 주세요' })) {
  fireEvent.change(form, { target: { value: content } })
  fireEvent.submit(form.closest('form')!)
}

beforeEach(() => {
  fetchMock.mockReset()
  createMock.mockReset()
})

describe('CommentSection 댓글 병합', () => {
  it('첫 페이지보다 먼저 등록된 내 댓글은 늦게 온 첫 페이지 뒤에 남는다', async () => {
    const first = deferred<CursorPage<CommentItem>>()
    fetchMock.mockReturnValueOnce(first.promise)
    createMock.mockResolvedValueOnce(9)
    render(<CommentSection recipeId={1} />)

    await post('댓글 9')
    await waitFor(() => expect(threads()).toEqual(['나:댓글 9']))
    first.resolve(page([comment(1, '민지'), comment(2, '철수')]))

    await waitFor(() => expect(threads()).toEqual(['민지:댓글 1', '철수:댓글 2', '나:댓글 9']))
  })

  it('늦게 온 첫 페이지에 내 댓글이 있으면 실제 닉네임이 담긴 조회 항목 하나만 남긴다', async () => {
    const first = deferred<CursorPage<CommentItem>>()
    fetchMock.mockReturnValueOnce(first.promise)
    createMock.mockResolvedValueOnce(2)
    render(<CommentSection recipeId={1} />)

    await post('댓글 2')
    await waitFor(() => expect(threads()).toEqual(['나:댓글 2']))
    first.resolve(page([comment(1, '민지'), comment(2, '수아')]))

    await waitFor(() => expect(threads()).toEqual(['민지:댓글 1', '수아:댓글 2']))
  })

  it("'더 보기'로 이미 붙여 둔 내 댓글이 다시 와도 중복으로 붙이지 않는다", async () => {
    fetchMock.mockResolvedValueOnce(page([comment(1, '민지')], 'c1'))
    createMock.mockResolvedValueOnce(5)
    render(<CommentSection recipeId={1} />)
    await waitFor(() => expect(threads()).toEqual(['민지:댓글 1']))

    await post('댓글 5')
    await waitFor(() => expect(threads()).toEqual(['민지:댓글 1', '나:댓글 5']))
    fetchMock.mockResolvedValueOnce(page([comment(4, '철수'), comment(5, '수아')]))
    fireEvent.click(screen.getByRole('button', { name: '댓글 더 보기' }))

    await waitFor(() => expect(threads()).toEqual(['민지:댓글 1', '나:댓글 5', '철수:댓글 4']))
    expect(fetchMock).toHaveBeenLastCalledWith(1, 'c1')
  })

  it('등록 응답보다 목록에 먼저 들어온 댓글은 "나"로 덮어쓰거나 중복으로 붙이지 않는다', async () => {
    fetchMock.mockResolvedValueOnce(page([comment(1, '민지')], 'c1'))
    const created = deferred<number>()
    createMock.mockReturnValueOnce(created.promise)
    render(<CommentSection recipeId={1} />)
    await waitFor(() => expect(threads()).toEqual(['민지:댓글 1']))

    await post('댓글 3')
    fetchMock.mockResolvedValueOnce(page([comment(3, '수아')]))
    fireEvent.click(screen.getByRole('button', { name: '댓글 더 보기' }))
    await waitFor(() => expect(threads()).toEqual(['민지:댓글 1', '수아:댓글 3']))
    created.resolve(3)

    await waitFor(() => expect(screen.getByRole('textbox', { name: '댓글을 남겨 주세요' })).toHaveProperty('value', ''))
    expect(threads()).toEqual(['민지:댓글 1', '수아:댓글 3'])
  })

  it('대댓글은 부모 댓글 스레드 끝에 붙인다', async () => {
    fetchMock.mockResolvedValueOnce(page([comment(1, '민지', [comment(11, '철수')]), comment(2, '수아')]))
    createMock.mockResolvedValueOnce(12)
    render(<CommentSection recipeId={1} />)
    await waitFor(() => expect(threads()).toHaveLength(2))

    const firstThread = screen.getAllByRole('listitem').find((li) => li.classList.contains('comments__thread'))!
    fireEvent.click(within(firstThread).getByRole('button', { name: '답글 달기' }))
    await post('댓글 12', screen.getByRole('textbox', { name: '답글을 남겨 주세요' }))

    await waitFor(() =>
      expect(within(firstThread).getAllByText(/^댓글 1\d$/).map((p) => p.textContent)).toEqual(['댓글 11', '댓글 12']),
    )
    expect(createMock).toHaveBeenCalledWith(1, '댓글 12', 1)
    expect(screen.getByRole('heading', { name: '댓글 4' })).toBeTruthy()
  })
})
