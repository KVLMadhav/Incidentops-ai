// Walks the whole product story in a real Chrome against the running stack and writes docs/demo-walkthrough.md with screenshots.
// Run: cd scripts/demo && npm ci && npm run walkthrough   (needs Chrome and a stack started with AI_ENABLED=true, AI_PROVIDER=fake)
import { chromium } from 'playwright-core';
import fs from 'node:fs'; import path from 'node:path'; import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const SHOTS = path.join(ROOT, 'docs/demo'); fs.mkdirSync(SHOTS, { recursive: true });
const env = Object.fromEntries((fs.existsSync(path.join(ROOT, '.env')) ? fs.readFileSync(path.join(ROOT, '.env'), 'utf8') : '').split('\n').filter(l => l.includes('=') && !l.startsWith('#')).map(l => [l.slice(0, l.indexOf('=')), l.slice(l.indexOf('=') + 1).trim()]));
const EMAIL = process.env.BOOTSTRAP_ADMIN_EMAIL || env.BOOTSTRAP_ADMIN_EMAIL, PASSWORD = process.env.BOOTSTRAP_ADMIN_PASSWORD || env.BOOTSTRAP_ADMIN_PASSWORD;
const UI = process.env.UI_URL || 'http://localhost:5173', API = (process.env.BASE_URL || 'http://localhost:8080') + '/api/v1';
const ACK_SECONDS = 5;

async function post(url, body, token) {
  const r = await fetch(API + url, { method: 'POST', headers: { 'Content-Type': 'application/json', ...(token && { Authorization: 'Bearer ' + token }) }, body: JSON.stringify(body) });
  if (!r.ok) throw new Error(`setup ${url} answered ${r.status}`);
  return r.json();
}
// The UI has no screen that creates a team or a service, so these two come from the API. The document says so.
const token = (await post('/auth/login', { email: EMAIL, password: PASSWORD })).accessToken;
const team = await post('/teams', { name: 'Demo ' + new Date().toISOString().slice(0, 19) }, token);
await post(`/teams/${team.id}/services`, { name: 'Checkout API', description: 'Takes payments' }, token);

const browser = await chromium.launch({ channel: 'chrome', headless: true });
const page = await browser.newPage({ viewport: { width: 1280, height: 860 } }); page.setDefaultTimeout(15000);
const pageErrors = []; page.on('pageerror', e => pageErrors.push(String(e)));
const steps = [];
async function step(title, action, { shot = true, full = false } = {}) {
  const n = String(steps.length + 1).padStart(2, '0'), started = Date.now(); let seen = '', error = '';
  try { seen = await action() || ''; } catch (e) { error = String(e.message || e).split('\n')[0]; }
  const file = `${n}.png`; if (shot || error) await page.screenshot({ path: path.join(SHOTS, file), fullPage: full });
  steps.push({ n, title, seen, error, file: shot || error ? file : null, seconds: ((Date.now() - started) / 1000).toFixed(1) });
  console.log(error ? 'FAIL' : 'ok  ', n, title, error || seen);
}
const menu = name => page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name, exact: true }).click();
const text = t => page.getByText(t).first().waitFor({ timeout: 15000 });
const button = name => page.getByRole('button', { name, exact: true });

await step('Log in as the administrator', async () => {
  await page.goto(UI); await page.getByLabel('Email').fill(EMAIL); await page.getByLabel('Password').fill(PASSWORD); await button('Sign in').click();
  await page.getByRole('heading', { name: 'Dashboard' }).waitFor();
  await page.getByLabel('Team', { exact: false }).first().selectOption(team.id); await text('Total incidents: 0'); return 'Dashboard shows 0 incidents for the new team';
});
await step(`Shorten the SEV1 acknowledge deadline to ${ACK_SECONDS} seconds, so a breach happens during the demo`, async () => {
  await menu('SLA policies'); const form = page.locator('form.card').filter({ hasText: 'SEV1' }); await form.getByLabel('Acknowledge within (seconds)').fill(String(ACK_SECONDS));
  await form.getByRole('button', { name: 'Publish next version' }).click(); await text('SEV1 · version 2 · Active'); return 'SEV1 policy version 2 is active; version 1 is kept';
});
await step('Submit an alert', async () => {
  await menu('Alerts'); await page.getByRole('link', { name: 'Submit alert' }).click(); await page.getByRole('heading', { name: 'Submit alert' }).waitFor();
  await page.getByLabel('Service').selectOption({ label: 'Checkout API' }); await page.getByLabel('Title').fill('Connection pool exhausted');
  await page.getByLabel('Description').fill('connection is not available, request timed out'); await page.getByLabel('Severity').selectOption('SEV1');
  await page.getByLabel('Source').fill('prometheus'); await page.getByLabel('External alert ID').fill('demo-1'); await button('Submit alert').click();
  await page.getByRole('heading', { name: 'Alerts' }).waitFor(); await text('SEV1 · prometheus · demo-1'); return 'The alert is listed';
});
await step('Create an incident from that alert', async () => {
  await menu('Incidents'); await page.getByRole('link', { name: 'Create incident' }).click(); await page.getByRole('heading', { name: 'Create incident' }).waitFor();
  await page.getByLabel('Service').selectOption({ label: 'Checkout API' }); await page.getByLabel('Title').fill('Checkout cannot reach the database');
  await page.getByLabel('Description').fill('connection is not available, request timed out'); await page.getByLabel('Severity').selectOption('SEV1');
  await page.getByLabel('Related alert').selectOption({ label: 'Connection pool exhausted' }); await button('Create incident').click();
  await page.getByRole('heading', { name: 'SLA targets' }).waitFor(); await text('SEV1 · OPEN'); await text('ALERT_LINK'); return 'Incident is OPEN and linked to the alert';
});
await step('Let the acknowledge deadline pass', async () => {
  await page.getByText(/Breach detected/).first().waitFor({ timeout: 60000 }); await text('SLA_BREACHED'); return 'The scheduler recorded one breach; the timeline shows it';
}, { full: true });
await step('See the escalation in the team inbox', async () => {
  await menu('Notifications'); await page.getByText(/Team notifications/).click(); await page.getByText(/ACKNOWLEDGE SLA breached/).first().waitFor({ timeout: 30000 });
  await page.getByText(/DELIVERED/).first().waitFor({ timeout: 30000 }); return 'The breach travelled outbox -> Kafka -> consumer -> inbox';
});
await step('Add a runbook', async () => {
  await menu('Knowledge base'); await page.getByLabel('File (.md or .txt, up to 200 KB)').setInputFiles(path.join(ROOT, 'evals/starter/runbooks/db-connection-pool.md'));
  await page.waitForFunction(() => document.querySelector('form[aria-label="Add document"] textarea')?.value.length > 100);
  await button('Save document').click(); await page.getByText(/Saved version 1 with \d+ chunks/).waitFor(); return await page.getByText(/Saved version 1/).innerText();
});
await step('Search it', async () => {
  await page.getByLabel('Query').fill('connection timeout pool'); await button('Search').click(); await page.getByText(/score \d/).first().waitFor(); return await page.getByText(/score \d/).first().innerText();
});
const openIncident = async () => { await menu('Incidents'); await page.getByRole('button', { name: /Checkout cannot reach the database/ }).click(); await page.getByRole('heading', { name: 'SLA targets' }).waitFor(); };
const move = async (status, reason) => { if (reason) await page.getByLabel('Reason').fill(reason); await button('Move to ' + status).click(); await page.getByText(new RegExp(`^SEV1 · ${status} · version`)).last().waitFor({ timeout: 15000 }); };
await step('Acknowledge and start investigating', async () => { await openIncident(); await move('ACKNOWLEDGED'); await move('INVESTIGATING'); return 'OPEN -> ACKNOWLEDGED -> INVESTIGATING'; });
await step('Run the investigation (fake provider)', async () => {
  await page.getByRole('link', { name: 'AI investigation for this incident' }).click(); await button('Run investigation').click();
  await page.getByText(/Fake provider: deterministic test output/).waitFor(); await page.getByRole('heading', { name: 'Sources' }).waitFor();
  return 'The page labels the output as fake and lists the cited runbook sections. This shows the wiring, not the quality of a model';
}, { full: true });
await step('Mitigate, resolve and close', async () => { await openIncident(); await move('MITIGATED'); await move('RESOLVED', 'Restarted instances one at a time'); await move('CLOSED'); return 'MITIGATED -> RESOLVED -> CLOSED, each with an audit entry'; }, { full: true });
await browser.close();

const failed = steps.filter(s => s.error);
const md = ['# Browser walkthrough', '', `Recorded ${new Date().toISOString().slice(0, 16)}Z by \`scripts/demo/walkthrough.mjs\` in real Chrome against the Docker stack${process.env.RUN_LOCATION ? ` (${process.env.RUN_LOCATION})` : ''}.`,
  `Result: **${steps.length - failed.length} of ${steps.length} steps passed**. JavaScript errors on the page: ${pageErrors.length}.`, '',
  'Setup outside the browser: the team and its service were created through the API, because the UI has no screen for that.',
  'An alert does not open an incident by itself. A person creates the incident and links the alert; later alerts with the same grouping labels join it automatically.', ''];
for (const s of steps) md.push(`## ${Number(s.n)}. ${s.title}`, '', s.error ? `**FAILED** after ${s.seconds} s: \`${s.error}\`` : `${s.seen}. (${s.seconds} s)`, '', ...(s.file ? [`![Step ${Number(s.n)}](demo/${s.file})`, ''] : []));
if (pageErrors.length) md.push('## Page errors', '', ...pageErrors.map(e => `- \`${e}\``), '');
fs.writeFileSync(path.join(ROOT, 'docs/demo-walkthrough.md'), md.join('\n'));
process.exit(failed.length ? 1 : 0);
