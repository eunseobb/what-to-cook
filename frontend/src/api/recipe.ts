import { api, throwIfFailed, type Omittable, type Schemas } from './client'
import type { paths } from './schema'

export type RecipeSource = Schemas['RecipeSummaryResponse']['source']
export type Difficulty = Schemas['RecipeSummaryResponse']['difficulty']
export type TagType = Schemas['TagResponse']['type']

/** colorKey는 디자인 토큰 이름. accent-sage → --color-accent-sage */
export type TagResponse = Schemas['TagResponse']

/** 백엔드 RecipeSummaryResponse(목록 항목). 태그가 없으면 representativeTag가 없다. */
export type RecipeSummary = Omittable<
  Schemas['RecipeSummaryResponse'],
  'mainImageUrl' | 'authorId' | 'authorNickname' | 'representativeTag'
>

/** 백엔드 CursorPageResponse. 스펙에는 항목 타입마다 따로 생성돼 항목만 바꿔 끼운다. */
export type CursorPage<T> = Omittable<Omit<Schemas['CursorPageResponseRecipeSummaryResponse'], 'items'>, 'nextCursor'> & {
  items: T[]
}

export type RecipeListQuery = NonNullable<paths['/api/recipes']['get']['parameters']['query']>

/** 백엔드 RecipeDetailResponse. steps의 order는 1부터 */
export type RecipeDetail = Omit<
  Omittable<Schemas['RecipeDetailResponse'], 'mainImageUrl' | 'authorId' | 'authorNickname'>,
  'ingredients' | 'steps'
> & {
  ingredients: Omittable<Schemas['IngredientItem'], 'quantity' | 'unit'>[]
  steps: Omittable<Schemas['StepItem'], 'imageUrl'>[]
}

/** 레시피 목록(커서 페이지). 실패하면 예외를 던진다. */
export async function fetchRecipes(query: RecipeListQuery): Promise<CursorPage<RecipeSummary>> {
  const { data, error } = await api.GET('/api/recipes', {
    params: { query },
  })
  if (error !== undefined || !data) throw new Error('레시피 목록을 불러오지 못했어요')
  return data
}

/** 레시피 상세. 없거나 삭제된 레시피면 ApiError(404)를 던진다. */
export async function fetchRecipeDetail(recipeId: number): Promise<RecipeDetail> {
  const { data, error, response } = await api.GET('/api/recipes/{recipeId}', {
    params: { path: { recipeId } },
  })
  throwIfFailed(response, error, '레시피를 불러오지 못했어요')
  return data!
}
