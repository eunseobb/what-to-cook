import { api } from './client'
import type { CursorPage, RecipeSummary, TagResponse } from './recipe'

// 백엔드 MyPageController(/api/me)·OnboardingController와 같은 모양.

/** 내 레시피(/api/me/recipes), 저장한 레시피(/api/me/bookmarks) */
export type MyRecipeList = 'recipes' | 'bookmarks'

const LOAD_FAILED = '목록을 불러오지 못했습니다. 잠시 후 다시 시도해 주세요.'

export async function fetchMyRecipes(
  list: MyRecipeList,
  cursor: string | null,
  size: number,
): Promise<CursorPage<RecipeSummary>> {
  // 커서는 스펙에서 숫자(id)다. 받은 nextCursor 문자열을 숫자로 바꿔 보낸다(쿼리스트링은 같다).
  const params = { query: { size, cursor: cursor ? Number(cursor) : undefined } }
  const { data } =
    list === 'recipes' ? await api.GET('/api/me/recipes', { params }) : await api.GET('/api/me/bookmarks', { params })
  if (!data) throw new Error(LOAD_FAILED)
  return data
}

/** 온보딩에서 고른 선호 태그. 프로필의 취향 요약에 쓴다. */
export async function fetchMyPreferenceTags(): Promise<TagResponse[]> {
  const { data } = await api.GET('/api/users/me/onboarding')
  if (!data) throw new Error(LOAD_FAILED)
  return data.preferenceTags
}
