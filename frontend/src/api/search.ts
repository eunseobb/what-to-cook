import { api, type Schemas } from './client'
import type { CursorPage, RecipeSummary } from './recipe'

export type { CursorPage }

/** 자동완성·ID 조회 결과. 별칭으로 찾아도 표준 재료를 준다. */
export type IngredientOption = Schemas['IngredientAutocompleteResponse']

/** matchRate: 재료 일치율 0~1 (기본 양념 제외) */
export type RecommendedRecipe = Omit<Schemas['RecommendedRecipeResponse'], 'recipe'> & { recipe: RecipeSummary }

/** 백엔드 ErrorResponse. springdoc이 @RestControllerAdvice 응답을 스펙에 넣지 않아 여기 둔다. */
export interface ErrorResponse {
  code: string
  message: string
}

/** API 오류. status 401이면 로그인이 필요하다. code는 백엔드 ErrorCode(예: AI006)다. */
export class ApiError extends Error {
  readonly status: number
  readonly code?: string

  constructor(status: number, message: string, code?: string) {
    super(message)
    this.status = status
    this.code = code
  }
}

export async function unwrap<T>(
  call: Promise<{ data?: T; error?: ErrorResponse; response: Response }>,
): Promise<T> {
  const { data, error, response } = await call
  if (data === undefined) throw new ApiError(response.status, error?.message ?? '요청에 실패했어요', error?.code)
  return data
}

export const autocompleteIngredients = (q: string, signal?: AbortSignal) =>
  unwrap(api.GET('/api/ingredients/autocomplete', { params: { query: { q } }, signal }))

export const getIngredients = (ids: number[]) =>
  unwrap(api.GET('/api/ingredients', { params: { query: { id: ids } } }))

export const getTags = () => unwrap(api.GET('/api/tags'))

export const recommendByIngredients = (
  ingredient: number[],
  tag: number[],
  cursor?: string,
): Promise<CursorPage<RecommendedRecipe>> =>
  unwrap(api.GET('/api/recommendations', { params: { query: { ingredient, tag, cursor } } }))
