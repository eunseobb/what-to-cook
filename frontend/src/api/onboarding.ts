import { api, throwIfFailed, type Schemas } from './client'
import type { TagResponse } from './recipe'

// 백엔드 TagController(/api/tags), IngredientController(/api/ingredients/autocomplete),
// OnboardingController(/api/users/me/onboarding)와 같은 모양.

export type Ingredient = Schemas['IngredientAutocompleteResponse']

export type OnboardingRequest = Schemas['OnboardingRequest']

// 백엔드 ErrorResponse의 message를 그대로 보여준다
const FAILED = '요청을 처리하지 못했습니다. 잠시 후 다시 시도해 주세요.'

export async function getTags(): Promise<TagResponse[]> {
  const { data, error, response } = await api.GET('/api/tags')
  throwIfFailed(response, error, FAILED)
  return data!
}

export async function autocompleteIngredients(q: string, signal?: AbortSignal): Promise<Ingredient[]> {
  const { data, error, response } = await api.GET('/api/ingredients/autocomplete', { params: { query: { q } }, signal })
  throwIfFailed(response, error, FAILED)
  return data!
}

export async function saveOnboarding(request: OnboardingRequest) {
  const { error, response } = await api.PUT('/api/users/me/onboarding', { body: request })
  throwIfFailed(response, error, FAILED)
}
