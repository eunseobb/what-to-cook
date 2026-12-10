// ① 재료 기반 레시피 검색: POST /api/recommendations (로그인, 인기 재료 3~5개, 첫 페이지 20건)
import http from 'k6/http';
import { check } from 'k6';
import { SharedArray } from 'k6/data';
import { markMainStart, markMainEnd, BASE_URL, auth, login, options as base, pick, sample, summary } from './lib.js';

const ingredients = new SharedArray('ingredients', () => JSON.parse(open('./data/ingredients.json')));

export const options = base();

export function setup() {
  return { tokens: login(Number(__ENV.USERS || 200)) };
}

export default function (data) {
  markMainStart();
  const body = JSON.stringify({ ingredients: sample(ingredients, 3 + Math.floor(Math.random() * 3)) });
  const res = http.post(`${BASE_URL}/api/recommendations`, body, { ...auth(pick(data.tokens)), tags: { name: 'search' } });
  check(res, { 'status 200': (r) => r.status === 200 });
}

export const teardown = markMainEnd;
export const handleSummary = summary;
