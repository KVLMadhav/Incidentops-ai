import React from 'react';
import { describe, test, expect, beforeEach, vi } from 'vitest';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import App from './App';
import { clearSession } from './api';

const TEAM = 't1';
let calls, role, userRole, incident, failNext, incidentList, aiEnabled, investigations, docs;
const json = (body, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
const makeIncident = (o = {}) => ({ id: 'i1', incidentNumber: 'INC-1', title: 'DB down', description: 'd', severity: 'SEV1', status: 'OPEN',
  version: 1, assigneeUserId: 'me', serviceId: 's1', ...o });

const makeInvestigation = () => ({ id: 'inv1', incidentId: 'i1', status: 'COMPLETED', provider: 'fake', model: 'fake-deterministic-v1', fakeProvider: true, promptVersion: 'investigation-v1', errorCode: null,
  result: { summary: 'Pool exhaustion likely', confidence: 'MEDIUM', confidenceExplanation: 'Two sources matched.', probableCauses: [{ cause: 'Pool too small', evidence: ['c1'] }],
    recommendedActions: ['Restart instances one at a time'], missingEvidence: ['No metrics supplied'], limitations: ['Fake provider'] },
  sources: [{ chunkId: 'c1', documentId: 'd1', documentTitle: 'Pool runbook', documentVersion: 1, heading: 'Mitigation', excerpt: 'Restart instances', rank: 1, score: 0.9 }] });
function fetchStub(url, options = {}) {
  const u = new URL(url, 'http://x'); const method = options.method || 'GET';
  calls.push({ method, path: u.pathname, query: u.search, body: options.body ? JSON.parse(options.body) : null });
  if (failNext?.(u.pathname, method)) { const f = failNext; failNext = null; return json(f.body, f.status); }
  const p = u.pathname.replace('/api/v1', '');
  if (p === '/auth/login') return json({ accessToken: 'a', refreshToken: 'r', expiresIn: 900 });
  if (p === '/teams') return json({ items: [{ id: TEAM, name: 'Platform', role }] });
  if (p === '/users/me') return json({ id: 'me', role: userRole });
  if (p === '/users') return userRole === 'ADMIN' ? json({ items: [{ id: 'u', displayName: 'Ada', email: 'a@x.io', role: 'ADMIN', enabled: true }], totalPages: 1 }) : json({ code: 'FORBIDDEN', message: 'no' }, 403);
  if (p.endsWith('/ai/status')) return json({ enabled: aiEnabled, provider: 'fake', model: 'fake-deterministic-v1', fakeProvider: true, embeddingModel: 'local-hashing-v1', embeddingDimension: 64 });
  if (p.endsWith('/ai-investigations')) return json(investigations);
  if (p.endsWith('/ai-investigation') && method === 'POST') { const inv = makeInvestigation(); investigations = [inv, ...investigations]; return json(inv, 201); }
  if (p.endsWith('/knowledge/documents') && method === 'POST') return json({ id: 'd2', title: 'New', version: 1, chunkCount: 3, unchanged: false }, 201);
  if (p.endsWith('/knowledge/documents')) return json({ items: docs, totalPages: 1 });
  if (p.endsWith('/knowledge/search')) return json({ mode: 'HYBRID', count: 1, hits: [{ chunkId: 'c1', documentId: 'd1', documentTitle: 'Pool runbook', documentVersion: 1, heading: 'Mitigation', excerpt: 'Restart instances one at a time', score: 0.91, keywordScore: 2.1, vectorScore: 0.8 }] });
  if (p.endsWith('/services')) return json({ items: [{ id: 's1', name: 'api', active: true }] });
  if (p.endsWith('/members')) return json({ items: [{ userId: 'me', displayName: 'Me', role }] });
  if (p.endsWith('/summary')) return json({ active: 3, total: 9, breachedTargets: 1, generatedAt: new Date().toISOString() });
  if (p.endsWith('/notifications')) return json([]);
  if (p.endsWith('/alerts')) return json({ items: [], totalPages: 0 });
  if (p.endsWith('/timeline') || p.endsWith('/audit')) return json([]);
  if (p.endsWith('/sla')) return json([]);
  if (p.endsWith('/transitions')) { incident = { ...incident, status: JSON.parse(options.body).status, version: incident.version + 1 }; return json(incident); }
  if (p.endsWith('/incidents/i1')) return incident ? json(incident) : json({ code: 'NOT_FOUND', message: 'missing' }, 404);
  if (p.endsWith('/incidents')) return json({ items: incidentList ?? [incident], totalPages: 1 });
  return json({ code: 'NOT_FOUND', message: 'unmapped ' + p }, 404);
}
const open = (path = '/dashboard') => render(<MemoryRouter initialEntries={[path]}><App /></MemoryRouter>);
async function signIn() {
  const user = userEvent.setup();
  await user.type(await screen.findByLabelText('Email'), 'a@x.io');
  await user.type(screen.getByLabelText('Password'), 'correct-horse-battery');
  await user.click(screen.getByRole('button', { name: 'Sign in' }));
  return user;
}
beforeEach(() => { clearSession(); calls = []; role = 'ADMIN'; userRole = 'ADMIN'; incident = makeIncident(); failNext = null; incidentList = null; aiEnabled = true; investigations = []; docs = [{ id: 'd1', title: 'Pool runbook', version: 1, sourceType: 'RUNBOOK_MARKDOWN', chunkCount: 4 }];
  global.fetch = vi.fn(async (u, o) => fetchStub(u, o)); global.crypto.randomUUID ??= () => 'uuid'; });

describe('authentication and protected routes', () => {
  test('anonymous visitors are sent to login, then back to the page they wanted', async () => {
    open('/incidents');
    expect(await screen.findByRole('button', { name: 'Sign in' })).toBeInTheDocument();
    await signIn();
    expect(await screen.findByText('DB down', { exact: false })).toBeInTheDocument();
    expect(calls.some(c => c.path.endsWith('/teams/t1/incidents'))).toBe(true);
  });
  test('wrong credentials show the server message and keep the user on login', async () => {
    failNext = (p) => p.endsWith('/auth/login'); failNext.status = 401; failNext.body = { code: 'INVALID_CREDENTIALS', message: 'Email or password is incorrect.' };
    open('/dashboard'); await signIn();
    expect(await screen.findByRole('alert')).toHaveTextContent('Email or password is incorrect.');
  });
  test('unknown address shows Not Found after login', async () => {
    open('/nope'); await signIn();
    expect(await screen.findByText('Page not found')).toBeInTheDocument();
  });
});

describe('role-aware screens', () => {
  test('viewer sees no create link and is told "Not allowed" on the create route', async () => {
    role = 'VIEWER'; userRole = 'VIEWER';
    open('/incidents'); await signIn();
    await screen.findByText('DB down', { exact: false });
    expect(screen.queryByRole('link', { name: 'Create incident' })).toBeNull();
    expect(screen.queryByRole('link', { name: 'Users' })).toBeNull();
  });
  test('viewer opening /incidents/new gets the unauthorized screen', async () => {
    role = 'VIEWER'; userRole = 'VIEWER';
    open('/incidents/new'); await signIn();
    expect(await screen.findByText('Not allowed')).toBeInTheDocument();
  });
  test('admin sees the Users page; non-admin deep link is unauthorized', async () => {
    open('/users'); await signIn();
    expect(await screen.findByText(/Ada/)).toBeInTheDocument();
  });
  test('non-admin deep link to /users is unauthorized', async () => {
    role = 'RESPONDER'; userRole = 'RESPONDER';
    open('/users'); await signIn();
    expect(await screen.findByText('Not allowed')).toBeInTheDocument();
  });
  test('manager sees the create link', async () => {
    open('/incidents'); await signIn();
    expect(await screen.findByRole('link', { name: 'Create incident' })).toBeInTheDocument();
  });
});

describe('incident list and detail', () => {
  test('filters are sent to the server', async () => {
    open('/incidents'); const user = await signIn();
    await screen.findByText('DB down', { exact: false });
    await user.selectOptions(screen.getByLabelText('Severity'), 'SEV1');
    await waitFor(() => expect(calls.some(c => c.path.endsWith('/incidents') && c.query.includes('severity=SEV1'))).toBe(true));
  });
  test('empty list shows an empty state', async () => {
    incidentList = []; open('/incidents'); await signIn();
    expect(await screen.findByText('No incidents match these filters.')).toBeInTheDocument();
  });
  test('status transition posts the current version and updates from the response', async () => {
    open('/incidents/i1'); const user = await signIn();
    await user.click(await screen.findByRole('button', { name: 'Move to ACKNOWLEDGED' }));
    await waitFor(() => expect(calls.find(c => c.path.endsWith('/transitions')).body).toMatchObject({ version: 1, status: 'ACKNOWLEDGED' }));
    expect((await screen.findAllByText(/ACKNOWLEDGED · version 2/)).length).toBeGreaterThan(0);
  });
  test('409 STALE_VERSION explains the conflict and reloads current data', async () => {
    open('/incidents/i1'); const user = await signIn();
    const button = await screen.findByRole('button', { name: 'Move to ACKNOWLEDGED' });
    incident = makeIncident({ status: 'INVESTIGATING', version: 5 });
    failNext = (p, m) => p.endsWith('/transitions') && m === 'POST'; failNext.status = 409; failNext.body = { code: 'STALE_VERSION', message: 'stale' };
    await user.click(button);
    expect(await screen.findByRole('alert')).toHaveTextContent('Another person changed this incident');
    expect((await screen.findAllByText(/INVESTIGATING · version 5/)).length).toBeGreaterThan(0);
  });
  test('missing incident shows a not-found message, not a success screen', async () => {
    incident = null; incidentList = []; open('/incidents/i1'); await signIn();
    expect(await screen.findByRole('alert')).toHaveTextContent('Not found, or you do not have access to it.');
  });
  test('server error on a mutation is shown with guidance', async () => {
    open('/incidents/i1'); const user = await signIn();
    const button = await screen.findByRole('button', { name: 'Move to ACKNOWLEDGED' });
    failNext = (p, m) => p.endsWith('/transitions'); failNext.status = 500; failNext.body = { code: 'INTERNAL', message: 'boom', correlationId: 'c-1' };
    await user.click(button);
    expect(await screen.findByRole('alert')).toHaveTextContent('The server had a problem');
  });
});

describe('knowledge base', () => {
  test('lists documents and searches with scores and links', async () => {
    open('/knowledge'); const user = await signIn();
    expect(await screen.findByText(/4 chunks/)).toBeInTheDocument();
    await user.type(screen.getByLabelText('Query'), 'pool timeout');
    await user.click(screen.getByRole('button', { name: 'Search' }));
    expect(await screen.findByText('Restart instances one at a time')).toBeInTheDocument();
    expect(calls.some(c => c.path.endsWith('/knowledge/search') && c.query.includes('mode=HYBRID'))).toBe(true);
    expect(screen.getAllByRole('link', { name: 'Pool runbook' }).length).toBeGreaterThan(0);
  });
  test('manager can add a document; viewer only reads', async () => {
    open('/knowledge'); const user = await signIn();
    await user.type(await screen.findByLabelText('Title'), 'New');
    await user.type(screen.getByLabelText('Content'), 'some words');
    await user.click(screen.getByRole('button', { name: 'Save document' }));
    expect(await screen.findByText('Saved version 1 with 3 chunks.')).toBeInTheDocument();
  });
  test('vector search sends the VECTOR mode and an embedding outage says keyword search still works', async () => {
    open('/knowledge'); const user = await signIn();
    await user.type(await screen.findByLabelText('Query'), 'pool');
    await user.selectOptions(screen.getByLabelText('Mode'), 'VECTOR');
    failNext = p => p.endsWith('/knowledge/search'); failNext.status = 503; failNext.body = { code: 'EMBEDDING_UNAVAILABLE', message: 'x' };
    await user.click(screen.getByRole('button', { name: 'Search' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Keyword search still works');
    expect(calls.at(-1).query).toContain('mode=VECTOR');
  });
  test('viewer sees no add form', async () => {
    role = 'VIEWER'; userRole = 'VIEWER'; open('/knowledge'); await signIn();
    expect(await screen.findByText(/can search and read documents/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Save document' })).toBeNull();
  });
});

describe('AI investigation', () => {
  test('runs an investigation and labels fake-provider output with sources and advisory actions', async () => {
    open('/ai-investigation?incident=i1'); const user = await signIn();
    await user.click(await screen.findByRole('button', { name: 'Run investigation' }));
    expect(await screen.findByText(/Fake provider: deterministic test output/)).toBeInTheDocument();
    expect(screen.getByText(/Pool exhaustion likely/)).toBeInTheDocument();
    expect(screen.getByText(/Recommended actions \(advisory only/)).toBeInTheDocument();
    expect(screen.getByText('No metrics supplied')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Pool runbook' })).toHaveAttribute('href', '/knowledge?doc=d1');
  });
  test('a refusal with sources is explained as no supported cause, not as missing documents', async () => {
    investigations = [{ ...makeInvestigation(), status: 'INSUFFICIENT_EVIDENCE', result: { summary: 'The sources do not explain this.', probableCauses: [], missingEvidence: ['Pool metrics'] } }];
    open('/ai-investigation?incident=i1'); await signIn();
    expect(await screen.findByText(/read the sources below and found no supported cause/)).toBeInTheDocument();
    expect(screen.queryByText(/No authorized knowledge matched/)).toBeNull();
    expect(screen.getByText('Pool metrics')).toBeInTheDocument();
  });
  test('AI disabled: explains it, offers no run button, rest of the app still works', async () => {
    aiEnabled = false; open('/ai-investigation?incident=i1'); const user = await signIn();
    expect(await screen.findByText(/AI is turned off for this deployment/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Run investigation' })).toBeNull();
    await user.click(screen.getByRole('link', { name: 'Dashboard' }));
    expect(await screen.findByText(/Active incidents: 3/)).toBeInTheDocument();
  });
  test('provider timeout shows a clear message and keeps the page usable', async () => {
    open('/ai-investigation?incident=i1'); const user = await signIn();
    const button = await screen.findByRole('button', { name: 'Run investigation' });
    failNext = (p, m) => p.endsWith('/ai-investigation') && m === 'POST'; failNext.status = 504; failNext.body = { code: 'AI_TIMEOUT', message: 'x' };
    await user.click(button);
    expect(await screen.findByRole('alert')).toHaveTextContent('The AI provider took too long');
    expect(screen.getByRole('button', { name: 'Run investigation' })).toBeEnabled();
  });
  test('viewer cannot run but sees why', async () => {
    role = 'VIEWER'; userRole = 'VIEWER'; open('/ai-investigation?incident=i1'); await signIn();
    expect(await screen.findByText(/read past investigations but not run new ones/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Run investigation' })).toBeNull();
  });
  test('audit log screen is still honest about having no team-wide API', async () => {
    open('/audit-logs'); await signIn();
    expect(await screen.findByText('Not available in this backend.')).toBeInTheDocument();
  });
});
