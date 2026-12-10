// ④ 인기 레시피 목록: GET /api/recipes?sort=POPULAR (메인 인기 섹션) 와 ?sort=POPULAR&days=7 (둘러보기)를 반씩.
// 30%는 첫 페이지의 nextCursor로 다음 페이지까지 본다. 비로그인.
import http from 'k6/http';
import { check } from 'k6';
import { markMainStart, markMainEnd, BASE_URL, options as base, summary } from './lib.js';

export const options = base(['popular-all', 'popular-all-page2', 'popular-7d', 'popular-7d-page2']);

export default function () {
  markMainStart();
  const weekly = Math.random() < 0.5;
  const query = weekly ? 'sort=POPULAR&days=7&size=20' : 'sort=POPULAR&size=20';
  const name = weekly ? 'popular-7d' : 'popular-all';
  const res = http.get(`${BASE_URL}/api/recipes?${query}`, { tags: { name } });
  check(res, { 'status 200': (r) => r.status === 200 });
  const cursor = res.status === 200 ? res.json('nextCursor') : null;
  if (cursor && Math.random() < 0.3) {
    const next = http.get(`${BASE_URL}/api/recipes?${query}&cursor=${encodeURIComponent(cursor)}`, { tags: { name: `${name}-page2` } });
    check(next, { 'page2 200': (r) => r.status === 200 });
  }
}

export const teardown = markMainEnd;
export const handleSummary = summary;
