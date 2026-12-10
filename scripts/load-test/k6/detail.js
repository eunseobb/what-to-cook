// ② 레시피 상세 조회: GET /api/recipes/{id} (비로그인, 공개 커뮤니티 레시피 5,000개 중 무작위)
import http from 'k6/http';
import { check } from 'k6';
import { SharedArray } from 'k6/data';
import { markMainStart, markMainEnd, BASE_URL, options as base, pick, summary } from './lib.js';

const recipeIds = new SharedArray('recipeIds', () => JSON.parse(open('./data/recipe-ids.json')));

export const options = base();

export default function () {
  markMainStart();
  const res = http.get(`${BASE_URL}/api/recipes/${pick(recipeIds)}`, { tags: { name: 'detail' } });
  check(res, { 'status 200': (r) => r.status === 200 });
}

export const teardown = markMainEnd;
export const handleSummary = summary;
