import { api, throwIfFailed, type Schemas } from './client'
import type { RecipeDetail, TagResponse } from './recipe'

// 레시피 작성·수정 화면이 쓰는 API: 백엔드 RecipeController, UploadController, TagController, IngredientController와 같은 모양.

export type IngredientOption = Schemas['IngredientAutocompleteResponse']

export type { RecipeDetail }

/** 등록 요청. 수정(PATCH)도 tagIds까지 같은 모양을 보내 모든 필드를 통째로 바꾼다. mainImageUrl은 수정 시 빈 문자열이면 지운다. */
export type RecipeWriteRequest = Schemas['RecipeCreateRequest'] & Required<Pick<Schemas['RecipeCreateRequest'], 'tagIds'>>

// 백엔드 ErrorResponse의 message를 그대로 보여준다
const FAILED = '요청을 처리하지 못했습니다. 잠시 후 다시 시도해 주세요.'

export async function getRecipe(recipeId: number): Promise<RecipeDetail> {
  const { data, error, response } = await api.GET('/api/recipes/{recipeId}', { params: { path: { recipeId } } })
  throwIfFailed(response, error, FAILED)
  return data!
}

export async function listTags(): Promise<TagResponse[]> {
  const { data, error, response } = await api.GET('/api/tags')
  throwIfFailed(response, error, FAILED)
  return data!
}

export async function autocompleteIngredients(q: string, signal?: AbortSignal): Promise<IngredientOption[]> {
  const { data, error, response } = await api.GET('/api/ingredients/autocomplete', { params: { query: { q } }, signal })
  throwIfFailed(response, error, FAILED)
  return data!
}

export async function createRecipe(body: RecipeWriteRequest) {
  const { data, error, response } = await api.POST('/api/recipes', { body })
  throwIfFailed(response, error, FAILED)
  return data!.recipeId
}

export async function updateRecipe(recipeId: number, body: RecipeWriteRequest) {
  const { error, response } = await api.PATCH('/api/recipes/{recipeId}', {
    params: { path: { recipeId } },
    body: { ...body, mainImageUrl: body.mainImageUrl ?? '' },
  })
  throwIfFailed(response, error, FAILED)
}

// Presigned URL을 받아 스토리지에 직접 PUT하고, 레시피에 넣을 이미지 주소를 돌려준다.
export async function uploadImage(file: File) {
  const { data, error, response } = await api.POST('/api/uploads/presigned-url', {
    body: { fileName: file.name, contentType: file.type, fileSize: file.size },
  })
  throwIfFailed(response, error, FAILED)
  const { uploadUrl, imageUrl } = data!
  // 스토리지 요청이라 우리 토큰을 붙이지 않는다. Content-Length는 브라우저가 파일 크기로 채운다.
  const res = await fetch(uploadUrl, { method: 'PUT', headers: { 'Content-Type': file.type }, body: file })
  if (!res.ok) throw new Error('사진을 올리지 못했습니다. 잠시 후 다시 시도해 주세요.')
  return imageUrl
}
