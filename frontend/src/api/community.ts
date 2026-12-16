// 좋아요·저장·댓글·신고 API.

import { api, throwIfFailed, tokenStorage, type Omittable, type Schemas } from './client'
import type { CursorPage } from './recipe'

/** 백엔드 CommentResponse. 삭제·숨김된 댓글은 content가 가려지고 작성자가 빠진 채 내려온다. 최상위 댓글만 replies에 대댓글을 담는다 */
export interface CommentItem
  extends Omittable<Omit<Schemas['CommentResponse'], 'replies'>, 'authorId' | 'authorNickname'> {
  replies: CommentItem[]
}

export type ReportTargetType = Schemas['ReportCreateRequest']['targetType']

/** 백엔드 MyRecipeStatusResponse. */
export type MyRecipeStatus = Schemas['MyRecipeStatusResponse']

/** 상세 화면 좋아요·저장 버튼의 초기 상태. 로그인하지 않았으면 요청하지 않고 둘 다 꺼진 상태로 본다. */
export async function fetchMyStatus(recipeId: number): Promise<MyRecipeStatus> {
  if (!tokenStorage.get()) return { liked: false, bookmarked: false }
  const { data, error, response } = await api.GET('/api/recipes/{recipeId}/me', { params: { path: { recipeId } } })
  throwIfFailed(response, error, '좋아요·저장 상태를 불러오지 못했어요')
  return data!
}

/** 좋아요(on=true) 또는 취소. 이미 그 상태면 ApiError(409 L001 / 404 L002)를 던진다. */
export async function setLike(recipeId: number, on: boolean) {
  const params = { params: { path: { recipeId } } }
  const { error, response } = on
    ? await api.POST('/api/recipes/{recipeId}/likes', params)
    : await api.DELETE('/api/recipes/{recipeId}/likes', params)
  throwIfFailed(response, error, '좋아요를 처리하지 못했어요')
}

/** 저장(on=true) 또는 해제. 서버가 멱등으로 처리한다. */
export async function setBookmark(recipeId: number, on: boolean) {
  const params = { params: { path: { recipeId } } }
  const { error, response } = on
    ? await api.POST('/api/recipes/{recipeId}/bookmarks', params)
    : await api.DELETE('/api/recipes/{recipeId}/bookmarks', params)
  throwIfFailed(response, error, '저장을 처리하지 못했어요')
}

/** 최상위 댓글을 오래된 순으로 커서 페이지 조회한다. 대댓글은 replies에 붙어 온다. */
export async function fetchComments(recipeId: number, cursor?: string): Promise<CursorPage<CommentItem>> {
  const { data, error, response } = await api.GET('/api/recipes/{recipeId}/comments', {
    // 댓글 커서는 댓글 id(Long)라 스펙에서 숫자다. 받은 nextCursor 문자열을 숫자로 바꿔 보낸다(쿼리스트링은 같다).
    params: { path: { recipeId }, query: { cursor: cursor === undefined ? undefined : Number(cursor), size: 20 } },
  })
  throwIfFailed(response, error, '댓글을 불러오지 못했어요')
  return data!
}

/** parentId가 있으면 대댓글. */
export async function createComment(recipeId: number, content: string, parentId?: number) {
  const { data, error, response } = await api.POST('/api/recipes/{recipeId}/comments', {
    params: { path: { recipeId } },
    body: { content, parentId },
  })
  throwIfFailed(response, error, '댓글을 등록하지 못했어요')
  return data!.commentId
}

export async function report(targetType: ReportTargetType, targetId: number) {
  const { error, response } = await api.POST('/api/reports', { body: { targetType, targetId } })
  throwIfFailed(response, error, '신고하지 못했어요')
}
