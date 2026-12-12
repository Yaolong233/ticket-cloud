import http from 'k6/http';
import { check, sleep } from 'k6';
import { Counter, Trend } from 'k6/metrics';

// 使用示例：
// k6 run -e BASE_URL=http://localhost:8080 -e SESSION_ID=36 -e FORMAT=json perf/seat-map-load.js
// k6 run -e BASE_URL=http://localhost:8080 -e SESSION_ID=36 -e FORMAT=compact perf/seat-map-load.js

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const SESSION_ID = __ENV.SESSION_ID || '36';
const FORMAT = __ENV.FORMAT || 'compact';

export const options = {
  vus: Number(__ENV.VUS || 50),
  duration: __ENV.DURATION || '30s',
  thresholds: {
    http_req_duration: ['p(95)<300'],
  },
};

const payloadBytes = new Trend('seat_map_payload_bytes', true);
const status200 = new Counter('http_status_200');
const status429 = new Counter('http_status_429');
const status503 = new Counter('http_status_503');

export default function () {
  const url = `${BASE_URL}/api/v1/sessions/${SESSION_ID}/seats?format=${FORMAT}`;
  const res = http.get(url);

  if (res.status === 200) {
    status200.add(1);
    payloadBytes.add(res.body ? res.body.length : 0);
  } else if (res.status === 429) {
    status429.add(1);
  } else if (res.status === 503) {
    status503.add(1);
  }

  check(res, {
    'status is 200 or expected protection (429/503)': (r) =>
      r.status === 200 || r.status === 429 || r.status === 503,
  });

  sleep(Number(__ENV.SLEEP || 0.05));
}
