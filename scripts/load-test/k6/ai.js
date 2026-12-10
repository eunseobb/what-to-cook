// ⑤ AI 추천: MODE=hit | miss
// - hit: 저장된 AI 레시피의 재료 집합으로 요청한다 → 200 COMPLETED (DB 재사용)
// - miss: 무작위 재료 3~4개 조합으로 요청한다 → 202 PENDING 후 GET /{jobId}를 0.5초마다 폴링해 끝날 때까지 기다린다.
//   LLM은 scripts/load-test/openai-stub.py가 대신한다 (지연은 스텁의 --delay-ms). 실제 OpenAI는 부르지 않는다.
// ai_e2e_ms: 요청부터 결과(COMPLETED/FAILED)까지 걸린 시간. ai_result: 결과별 개수(태그 outcome).
import http from 'k6/http';
import { check, sleep } from 'k6';
import { SharedArray } from 'k6/data';
import { Counter, Trend } from 'k6/metrics';
import { markMainStart, markMainEnd, BASE_URL, auth, login, options as base, pick, sample, summary } from './lib.js';

const MODE = __ENV.MODE || 'hit';
const hitSets = new SharedArray('hitSets', () => JSON.parse(open('./data/ai-hit-sets.json')));
const allIngredients = new SharedArray('all', () => JSON.parse(open('./data/all-ingredients.json')));
const e2e = new Trend('ai_e2e_ms', true);
const result = new Counter('ai_result');
const accepted = new Counter('ai_accepted');
const settled = new Counter('ai_settled');
const POLL_LIMIT_MS = 120_000;
const REQUEST_TIMEOUT_MS = 10_000;
const grace = `${POLL_LIMIT_MS + REQUEST_TIMEOUT_MS + 1_000}ms`;

export const options = base(['ai-hit', 'ai-miss', 'ai-poll'], { setupTimeout: '600s' },
  { gracefulStop: grace, gracefulRampDown: grace });
// 결과별 개수를 요약에 띄운다.
for (const o of ['reused', 'completed', 'failed_AI003', 'failed_AI004', 'failed_AI005', 'failed_C007',
  'http_429_C007', 'http_429_AI006', 'http_400_AI001', 'poll_timeout']) {
  options.thresholds[`ai_result{outcome:${o}}`] = ['count>=0'];
}
for (const o of ['reused', 'completed']) {
  options.thresholds[`ai_e2e_ms{outcome:${o}}`] = ['max>=0'];
}

export function setup() {
  return { tokens: login(Number(__ENV.USERS || 500)) };
}

export default function (data) {
  markMainStart();
  const params = auth(pick(data.tokens));
  const ingredients = MODE === 'hit' ? pick(hitSets) : sample(allIngredients, 3 + Math.floor(Math.random() * 2));
  const started = Date.now();
  const res = http.post(`${BASE_URL}/api/recommendations/ai`, JSON.stringify({ ingredients }), {
    ...params, timeout: REQUEST_TIMEOUT_MS, tags: { name: `ai-${MODE}` }, responseCallback: http.expectedStatuses(200, 202),
  });
  check(res, { 'ai 200/202': (r) => r.status === 200 || r.status === 202 });
  if (res.status === 200) {
    result.add(1, { outcome: 'reused' });
    e2e.add(Date.now() - started, { outcome: 'reused' });
    return;
  }
  if (res.status !== 202) {
    result.add(1, { outcome: `http_${res.status}_${errorCode(res)}` });
    return;
  }
  accepted.add(1);
  const jobId = res.json('jobId');
  const deadline = Date.now() + POLL_LIMIT_MS;
  while (deadline - Date.now() > 500) {
    sleep(0.5);
    const remaining = deadline - Date.now();
    if (remaining <= 0) break;
    const poll = http.get(`${BASE_URL}/api/recommendations/ai/${jobId}`, {
      ...params, timeout: Math.min(remaining, REQUEST_TIMEOUT_MS), tags: { name: 'ai-poll' },
    });
    const status = poll.status === 200 ? poll.json('status') : `http_${poll.status}`;
    if (status === 'PENDING') continue;
    const outcome = status === 'FAILED' ? `failed_${poll.json('errorCode')}` : status.toLowerCase();
    if (status === 'COMPLETED' || status === 'FAILED') settled.add(1);
    result.add(1, { outcome });
    e2e.add(Date.now() - started, { outcome });
    return;
  }
  result.add(1, { outcome: 'poll_timeout' });
}

function errorCode(res) {
  try {
    return res.json('code');
  } catch (e) {
    return 'none';
  }
}

export const teardown = markMainEnd;
export function handleSummary(data) {
  const count = (name) => data.metrics[name]?.values.count ?? 0;
  const incomplete = count('ai_accepted') - count('ai_settled');
  const details = { accepted: count('ai_accepted'), settled: count('ai_settled'), incomplete };
  const output = summary({ ...data, ai_jobs: details });
  output.stdout += `ai_jobs: accepted=${details.accepted} settled=${details.settled} incomplete=${details.incomplete}\n`;
  return output;
}
