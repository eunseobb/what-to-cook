// 시나리오 공통: 기본 주소, 부하 모양, 더미 사용자 로그인.
import http from 'k6/http';
import exec from 'k6/execution';

export const BASE_URL = __ENV.BASE_URL || 'http://localhost:18080';
const VUS = Number(__ENV.VUS || 50);
const DURATION = __ENV.DURATION || '60s';

// 닫힌 모델: VU마다 쉬지 않고 요청한다(최대 처리량 측정). 앞 10초는 워밍업으로 램프업한다.
// 지표는 {scenario:main}만 본다: setup의 로그인 요청(BCrypt라 느림)이 섞이지 않게 한다. 임계값은 요약에 띄우기 위한 것.
// names: 요청 태그 name별로도 요약에 띄울 이름 목록.
export function options(names = [], extra = {}, grace = {}) {
  const thresholds = {
    'http_req_duration{scenario:main}': ['max>=0'],
    'http_req_failed{scenario:main}': ['rate>=0'],
    'http_reqs{scenario:main}': ['count>=0'],
  };
  for (const n of names) {
    thresholds[`http_req_duration{name:${n}}`] = ['max>=0'];
    thresholds[`http_reqs{name:${n}}`] = ['count>=0'];
  }
  return {
    thresholds,
    scenarios: {
      main: {
        executor: 'ramping-vus',
        startVUs: 1,
        stages: [{ duration: '10s', target: VUS }, { duration: DURATION, target: VUS }],
        gracefulRampDown: '5s',
        ...grace,
      },
    },
    summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
    setupTimeout: '300s',
    ...extra,
  };
}

export const JSON_HEADERS = { 'Content-Type': 'application/json' };

export function auth(token) {
  return { headers: { ...JSON_HEADERS, Authorization: `Bearer ${token}` } };
}

/**
 * 더미 사용자 user{from}..user{from+count-1}로 로그인해 토큰 목록을 준다.
 * BCrypt 검증이 느려 setup에서 한 번만 하고, 20개씩 병렬로 보낸다.
 */
export function login(count, from = Number(__ENV.USER_FROM || 1)) {
  const tokens = [];
  for (let i = 0; i < count; i += 20) {
    const batch = [];
    for (let n = from + i; n < from + Math.min(i + 20, count); n++) {
      batch.push(['POST', `${BASE_URL}/api/auth/login`,
        JSON.stringify({ email: `user${n}@dummy.example.com`, password: 'dummy1234!' }), { headers: JSON_HEADERS }]);
    }
    for (const res of http.batch(batch)) {
      if (res.status !== 200) throw new Error(`login failed: ${res.status} ${res.body}`);
      tokens.push(res.json('accessToken'));
    }
  }
  return tokens;
}

export function pick(arr) {
  return arr[Math.floor(Math.random() * arr.length)];
}

/** arr에서 서로 다른 k개를 뽑는다. */
export function sample(arr, k) {
  const copy = arr.slice();
  for (let i = 0; i < k; i++) {
    const j = i + Math.floor(Math.random() * (copy.length - i));
    [copy[i], copy[j]] = [copy[j], copy[i]];
  }
  return copy.slice(0, k);
}

const millisecondsPerUnit = { h: 3_600_000, m: 60_000, s: 1_000, ms: 1, µs: 0.001, ns: 0.000001 };

// k6가 검증하고 정규화한 단계 시간을 밀리초로 환산한다.
function durationMs(duration) {
  let total = 0;
  for (const [, amount, unit] of duration.matchAll(/(\d+(?:\.\d+)?)(ms|µs|ns|h|m|s)/g)) {
    total += Number(amount) * millisecondsPerUnit[unit];
  }
  return total;
}

// 첫 반복에서 시나리오의 시작과 예정된 단계 종료 시각을 남긴다.
export function markMainStart() {
  if (__ENV.RESOURCE_WINDOW && exec.scenario.iterationInTest === 0) {
    const start = exec.scenario.startTime;
    const { stages } = exec.test.options.scenarios[exec.scenario.name];
    const duration = stages.reduce((sum, stage) => sum + durationMs(stage.duration), 0);
    console.log(`WTC_MAIN_START=${start}`);
    console.log(`WTC_MAIN_END=${start + Math.floor(duration)}`);
  }
}

// 시나리오 끝에 요약을 JSON으로도 남긴다 (리포트 작성용). RESULT=경로 를 주면 그 파일에 쓴다.
export function summary(data) {
  const out = { stdout: textSummary(data) };
  if (__ENV.RESULT) out[__ENV.RESULT] = JSON.stringify(data, null, 2);
  return out;
}

function textSummary(data) {
  const lines = [];
  for (const [name, m] of Object.entries(data.metrics)) {
    const v = m.values;
    if (m.type === 'trend') {
      lines.push(`${name}: avg=${v.avg.toFixed(1)} p95=${v['p(95)'].toFixed(1)} p99=${v['p(99)'].toFixed(1)} max=${v.max.toFixed(1)}`);
    } else if (m.type === 'counter') {
      lines.push(`${name}: count=${v.count} rate=${v.rate.toFixed(2)}/s`);
    } else if (m.type === 'rate') {
      lines.push(`${name}: ${(v.rate * 100).toFixed(2)}%`);
    }
  }
  return lines.join('\n') + '\n';
}
