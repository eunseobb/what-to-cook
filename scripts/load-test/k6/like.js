// ③ 좋아요 동시 요청: VU마다 다른 사용자가 같은 인기 레시피 몇 개(HOT개)에 좋아요 → 취소를 반복한다.
// 같은 행(recipe.like_count)·같은 Redis 키에 요청이 몰리는 상황을 만든다. 이미 좋아요한 레시피면 409(L001)가 정상 응답이다.
// 끝난 뒤 정합성 확인: docs/performance/load-test-round1.md의 like_count 검증 쿼리.
import http from 'k6/http';
import { check } from 'k6';
import { SharedArray } from 'k6/data';
import { markMainStart, markMainEnd, BASE_URL, auth, login, options as base, pick, summary } from './lib.js';

const recipeIds = new SharedArray('recipeIds', () => JSON.parse(open('./data/recipe-ids.json')));
const HOT = recipeIds.slice(0, Number(__ENV.HOT || 5));

export const options = base(['like', 'unlike']);

export function setup() {
  return { tokens: login(Number(__ENV.VUS || 50)) };
}

export default function (data) {
  markMainStart();
  const params = auth(data.tokens[(__VU - 1) % data.tokens.length]);
  const url = `${BASE_URL}/api/recipes/${pick(HOT)}/likes`;
  const like = http.post(url, null, {
    ...params, tags: { name: 'like' }, responseCallback: http.expectedStatuses(204, 409),
  });
  check(like, { 'like 204/409': (r) => r.status === 204 || r.status === 409 });
  const unlike = http.del(url, null, { ...params, tags: { name: 'unlike' } });
  check(unlike, { 'unlike 204': (r) => r.status === 204 });
}

export const teardown = markMainEnd;
export const handleSummary = summary;
