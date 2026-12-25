// Submits alerts with unique external ids. Writes data: use a disposable local database, never a shared one.
import http from 'k6/http'; import { check } from 'k6'; import { BASE, login, auth, thresholds } from './common.js';
export const options = { vus: 5, duration: '30s', thresholds: thresholds('alert_submit') };
export function setup() { return { token: login() }; }
export default function (data) {
  const body = { serviceId: __ENV.SERVICE_ID, source: 'k6', externalAlertId: `k6-${__VU}-${__ITER}-${Date.now()}`,
    title: 'k6 synthetic alert', description: 'load test', severity: 'SEV4', occurredAt: new Date().toISOString(), metadata: {} };
  check(http.post(`${BASE}/teams/${__ENV.TEAM_ID}/alerts`, JSON.stringify(body), { ...auth(data.token), tags: { name: 'alert_submit' } }), { 'alert accepted': r => r.status === 200 || r.status === 201 });
}
