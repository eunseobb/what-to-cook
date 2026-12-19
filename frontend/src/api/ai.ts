import { api, type Omittable, type Schemas } from './client'
import type { RecipeDetail } from './recipe'
import { ApiError, unwrap } from './search'

/** 백엔드 RecipeDetailResponse. 카드에 쓰는 필드만 쓴다. tags는 종류·id 순으로 정렬돼 온다 */
export type AiRecipe = RecipeDetail

/** recipes는 COMPLETED일 때만, errorCode·errorMessage는 FAILED일 때만 온다 (AI003 서킷 오픈, AI004 타임아웃, AI005 생성 실패) */
type AiRecommendationResponse = Omittable<Omit<Schemas['AiRecommendationResponse'], 'recipes'>, 'errorCode' | 'errorMessage'> & {
  recipes?: AiRecipe[]
}

const POLL_INTERVAL_MS = 2000
// 백엔드 LLM 타임아웃(30s)과 재시도를 넉넉히 덮는 시간. 넘으면 타임아웃(AI004)으로 본다.
const POLL_LIMIT_MS = 120_000

const sleep = (ms: number, signal: AbortSignal) =>
  new Promise<void>((resolve, reject) => {
    const id = setTimeout(resolve, ms)
    signal.addEventListener(
      'abort',
      () => {
        clearTimeout(id)
        reject(signal.reason)
      },
      { once: true },
    )
  })

/**
 * AI 레시피를 요청하고 생성이 끝날 때까지 결과를 폴링한다.
 * 같은 재료로 만든 레시피가 있으면 바로 돌려받는다. 실패하면 ApiError(code = 백엔드 ErrorCode)를 던진다.
 */
export async function recommendWithAi(ingredients: string[], signal: AbortSignal): Promise<AiRecipe[]> {
  // 제한 시간은 최초 요청부터 센다. 서버가 POST·GET을 붙잡고 있어도 이 시점에 끊는다.
  const timeout = AbortSignal.timeout(POLL_LIMIT_MS)
  const limited = AbortSignal.any([signal, timeout])
  let job: AiRecommendationResponse
  try {
    job = await unwrap(api.POST('/api/recommendations/ai', { body: { ingredients }, signal: limited }))
    while (job.status === 'PENDING') {
      await sleep(POLL_INTERVAL_MS, limited)
      const { jobId } = job
      job = await unwrap(api.GET('/api/recommendations/ai/{jobId}', { params: { path: { jobId } }, signal: limited }))
    }
  } catch (e) {
    // 화면 이탈로 인한 취소는 그대로 두고, 제한 시간 만료만 재시도 가능한 타임아웃으로 바꾼다
    if (timeout.aborted && !signal.aborted) throw new ApiError(504, 'AI 레시피 생성 시간이 초과되었습니다.', 'AI004')
    throw e
  }
  if (job.status === 'FAILED') {
    throw new ApiError(200, job.errorMessage ?? 'AI 레시피를 만들지 못했습니다.', job.errorCode ?? undefined)
  }
  return job.recipes ?? []
}
