import { api, type Schemas } from './client'
import type { CursorPage, RecipeListQuery, RecipeSummary } from './recipe'
import { ApiError, type ErrorResponse } from './search'

// 메인 화면 섹션과 "전체 보기" 목록이 쓰는 레시피 목록 API.

export type PersonalizedRecipe = Omit<Schemas['PersonalizedRecipeResponse'], 'recipe'> & { recipe: RecipeSummary }

async function unwrap<T>(
  call: Promise<{ data?: T; error?: ErrorResponse; response: Response }>,
): Promise<T> {
  const { data, error, response } = await call
  if (data === undefined) throw new ApiError(response.status, error?.message ?? '요청에 실패했어요')
  return data
}

/** 레시피 목록 (F5-9). 로그인하면 알레르기 재료가 든 레시피는 빠진다. */
export const listRecipes = (query: RecipeListQuery): Promise<CursorPage<RecipeSummary>> =>
  unwrap(api.GET('/api/recipes', { params: { query } }))

/** 내 취향 추천 (F2-4). 로그인이 필요하다(401). */
export const listPersonalized = (cursor?: string, size?: number): Promise<CursorPage<PersonalizedRecipe>> =>
  unwrap(api.GET('/api/recommendations/personalized', { params: { query: { cursor, size } } }))
