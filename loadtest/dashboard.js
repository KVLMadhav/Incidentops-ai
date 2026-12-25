// Dashboard summary (cached up to 10 seconds; exercises Redis when available).
import http from 'k6/http'; import { check } from 'k6'; import { BASE, login, auth, thresholds } from './common.js';
export const options = { vus: 10, duration: '30s', thresholds: thresholds('dashboard') };
export function setup() { return { token: login() }; }
export default function (data) {
  check(http.get(`${BASE}/teams/${__ENV.TEAM_ID}/summary`, { ...auth(data.token), tags: { name: 'dashboard' } }), { 'summary 200': r => r.status === 200 });
}
