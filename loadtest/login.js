import http from 'k6/http'; import { check } from 'k6'; import { BASE, json, thresholds } from './common.js';
export const options = { vus: 5, duration: '30s', thresholds: thresholds('login') };
export default function () {
  const r = http.post(`${BASE}/auth/login`, JSON.stringify({ email: __ENV.EMAIL, password: __ENV.PASSWORD }), { headers: json, tags: { name: 'login' } });
  check(r, { 'login 200': x => x.status === 200 });
}
