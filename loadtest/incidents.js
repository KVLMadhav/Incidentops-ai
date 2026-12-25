// Incident list (bounded page) and one incident detail.
import http from 'k6/http'; import { check } from 'k6'; import { BASE, login, auth, thresholds } from './common.js';
export const options = { vus: 10, duration: '30s', thresholds: thresholds('incident_list', 'incident_detail') };
export function setup() { return { token: login() }; }
export default function (data) {
  const p = auth(data.token);
  const list = http.get(`${BASE}/teams/${__ENV.TEAM_ID}/incidents?page=0&size=20`, { ...p, tags: { name: 'incident_list' } });
  check(list, { 'list 200': r => r.status === 200 });
  const first = list.status === 200 ? list.json('items.0.id') : null;
  if (first) check(http.get(`${BASE}/teams/${__ENV.TEAM_ID}/incidents/${first}`, { ...p, tags: { name: 'incident_detail' } }), { 'detail 200': r => r.status === 200 });
}
