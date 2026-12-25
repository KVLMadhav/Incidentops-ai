import React, { useEffect, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { request } from './api';

const friendly = e => e?.status === 403 ? 'Your team role does not allow this action.' :
  e?.status === 404 ? 'Not found, or you do not have access to it.' :
  e?.code === 'EMBEDDING_UNAVAILABLE' ? 'The embedding server is not running. Keyword search still works.' :
  e?.status === 503 ? 'Search is temporarily unavailable. The rest of the application still works.' :
  e?.status === 422 ? (e.message || 'The text could not be processed.') :
  e?.status >= 500 ? 'The server had a problem. Try again later.' : e?.message || 'Something went wrong.';
const Failure = ({ error }) => error ? <p role="alert" className="error">{friendly(error)}{error.correlationId && <small> Reference: {error.correlationId}</small>}</p> : null;
const MAX_FILE = 200000;

function DocumentDetail({ team, token, id }) {
  const [detail, setDetail] = useState(null), [error, setError] = useState(null);
  useEffect(() => { let on = true; setDetail(null); setError(null);
    request(`/teams/${team}/knowledge/documents/${id}`, token).then(d => on && setDetail(d)).catch(e => on && setError(e));
    return () => { on = false; }; }, [team, token, id]);
  if (error) return <Failure error={error}/>;
  if (!detail) return <p role="status">Loading document…</p>;
  const d = detail.document;
  return <section className="card" aria-label="Document detail"><h3>{d.title} · version {d.version} · {d.status}</h3>
    <p>{d.sourceType} · {d.chunkCount} chunks · embedding {d.embeddingModel}</p>
    {detail.chunks.map(c => <article key={c.id}><strong>{c.heading || 'Untitled section'}</strong> {c.active ? '' : '(inactive: replaced by a newer version)'}<p>{c.excerpt}</p></article>)}
    <Link to="/knowledge">Back to the knowledge base</Link></section>;
}

export function KnowledgeBase({ team, token, role, services }) {
  const [params] = useSearchParams();
  const canIngest = role === 'ADMIN' || role === 'INCIDENT_MANAGER';
  const [docs, setDocs] = useState(null), [error, setError] = useState(null), [busy, setBusy] = useState(false), [notice, setNotice] = useState('');
  const [form, setForm] = useState({ title: '', sourceType: 'RUNBOOK_MARKDOWN', serviceId: '', content: '' });
  const [search, setSearch] = useState({ q: '', mode: 'HYBRID' }), [hits, setHits] = useState(null);
  const load = async () => { const r = await request(`/teams/${team}/knowledge/documents?page=0&size=50`, token); setDocs(r.items); };
  useEffect(() => { let on = true; setDocs(null); setError(null); setHits(null);
    request(`/teams/${team}/knowledge/documents?page=0&size=50`, token).then(r => on && setDocs(r.items)).catch(e => on && setError(e));
    return () => { on = false; }; }, [team, token]);
  const pickFile = async e => {
    const file = e.target.files?.[0]; if (!file) return;
    if (file.size > MAX_FILE) { setError({ status: 422, message: 'File is larger than 200 KB.' }); return; }
    if (!/\.(md|markdown|txt)$/i.test(file.name)) { setError({ status: 422, message: 'Only .md and .txt files are supported.' }); return; }
    setError(null); setForm(f => ({ ...f, content: '', title: f.title || file.name.replace(/\.[^.]+$/, '') }));
    const text = await file.text(); setForm(f => ({ ...f, content: text }));
  };
  const ingest = async e => { e.preventDefault(); setBusy(true); setError(null); setNotice('');
    try { const r = await request(`/teams/${team}/knowledge/documents`, token, { method: 'POST', body: JSON.stringify({
      title: form.title, sourceType: form.sourceType, serviceId: form.serviceId || null, content: form.content }) });
      setNotice(r.unchanged ? 'Unchanged: this exact content is already the active version.' : `Saved version ${r.version} with ${r.chunkCount} chunks.`);
      await load(); } catch (err) { setError(err); } finally { setBusy(false); } };
  const runSearch = async e => { e.preventDefault(); setBusy(true); setError(null); setHits(null);
    try { const q = new URLSearchParams({ q: search.q, mode: search.mode, limit: '5' });
      setHits((await request(`/teams/${team}/knowledge/search?${q}`, token)).hits); } catch (err) { setError(err); } finally { setBusy(false); } };
  const docId = params.get('doc');
  return <section><h2>Knowledge base</h2>
    <p>Documents are split into chunks and indexed per team. Search only returns what your team may read.</p>
    <Failure error={error}/>{notice && <p role="status">{notice}</p>}
    {docId && <DocumentDetail team={team} token={token} id={docId}/>}
    {canIngest ? <form className="card" onSubmit={ingest} aria-label="Add document"><h3>Add or update a document</h3>
      <label>Title<input value={form.title} maxLength={200} onChange={e => setForm({ ...form, title: e.target.value })} required/></label>
      <label>Type<select value={form.sourceType} onChange={e => setForm({ ...form, sourceType: e.target.value })}>
        <option value="RUNBOOK_MARKDOWN">Runbook (Markdown)</option><option value="TEXT">Text</option><option value="INCIDENT_SUMMARY">Incident summary</option></select></label>
      <label>Service scope<select value={form.serviceId} onChange={e => setForm({ ...form, serviceId: e.target.value })}>
        <option value="">Whole team</option>{services.map(s => <option key={s.id} value={s.id}>{s.name}</option>)}</select></label>
      <label>File (.md or .txt, up to 200 KB)<input type="file" accept=".md,.markdown,.txt" onChange={pickFile}/></label>
      <label>Content<textarea value={form.content} maxLength={200000} onChange={e => setForm({ ...form, content: e.target.value })} required/></label>
      <button disabled={busy}>Save document</button></form>
      : <p>Your role can search and read documents. A team admin or incident manager can add them.</p>}
    <form className="card" onSubmit={runSearch} aria-label="Search"><h3>Search</h3>
      <label>Query<input value={search.q} maxLength={300} onChange={e => setSearch({ ...search, q: e.target.value })} required/></label>
      <label>Mode<select value={search.mode} onChange={e => setSearch({ ...search, mode: e.target.value })}>
        <option value="HYBRID">Hybrid (keyword + vector)</option><option value="KEYWORD">Keyword</option><option value="VECTOR">Vector similarity</option></select></label>
      <button disabled={busy}>Search</button></form>
    {hits && !hits.length && <p>No authorized documents matched.</p>}
    {hits?.map(h => <article className="card" key={h.chunkId}><strong><Link to={`/knowledge?doc=${h.documentId}`}>{h.documentTitle}</Link></strong> · v{h.documentVersion} · {h.heading || 'Untitled section'}
      <p>{h.excerpt}</p><small>score {h.score.toFixed(3)} · keyword {h.keywordScore.toFixed(3)} · vector {h.vectorScore.toFixed(3)}</small></article>)}
    <h3>Documents</h3>
    {!docs && !error && <p role="status">Loading documents…</p>}
    {docs && !docs.length && <p>No documents yet.</p>}
    {docs?.map(d => <article key={d.id}><Link to={`/knowledge?doc=${d.id}`}>{d.title}</Link> · v{d.version} · {d.sourceType} · {d.chunkCount} chunks</article>)}
  </section>;
}

const ERRORS = { AI_DISABLED: 'AI investigation is turned off for this deployment.', AI_NOT_CONFIGURED: 'No AI provider is configured.',
  AI_TIMEOUT: 'The AI provider took too long. Try again later.', AI_RATE_LIMITED: 'The AI provider is rate limiting requests. Try again later.',
  AI_PROVIDER_ERROR: 'The AI provider failed.', AI_MALFORMED_OUTPUT: 'The AI reply had the wrong shape and was discarded.',
  AI_CITATION_INVALID: 'The AI cited a source that was not retrieved, so the reply was discarded.', RETRIEVAL_FAILED: 'Search for evidence failed.' };

function Result({ inv }) {
  const r = inv.result || {};
  return <section className="card" aria-label="Investigation result"><h3>Investigation {inv.status.replace('_', ' ').toLowerCase()}</h3>
    <p role="note">{inv.fakeProvider ? 'Fake provider: deterministic test output, not a live model.' : `Live provider: ${inv.provider} / ${inv.model}.`} Prompt {inv.promptVersion}.</p>
    {inv.status === 'FAILED' && <p role="alert" className="error">{ERRORS[inv.errorCode] || 'The investigation failed.'}</p>}
    {inv.status === 'INSUFFICIENT_EVIDENCE' && <p>{inv.sources.length ? 'The model read the sources below and found no supported cause.' : 'No authorized knowledge matched this incident, so nothing was analysed.'}</p>}
    {r.summary && <p><strong>Summary:</strong> {r.summary}</p>}
    {r.confidence && <p><strong>Confidence:</strong> {r.confidence}. {r.confidenceExplanation}</p>}
    {!!r.probableCauses?.length && <><h4>Probable causes</h4><ul>{r.probableCauses.map((c, i) => <li key={i}>{c.cause}</li>)}</ul></>}
    {!!r.recommendedActions?.length && <><h4>Recommended actions (advisory only; nothing was changed)</h4><ul>{r.recommendedActions.map((a, i) => <li key={i}>{a}</li>)}</ul></>}
    {!!r.missingEvidence?.length && <><h4>Missing evidence</h4><ul>{r.missingEvidence.map((a, i) => <li key={i}>{a}</li>)}</ul></>}
    {!!r.limitations?.length && <><h4>Limitations</h4><ul>{r.limitations.map((a, i) => <li key={i}>{a}</li>)}</ul></>}
    {!!inv.sources.length && <><h4>Sources</h4><ul>{inv.sources.map(s => <li key={s.chunkId}><Link to={`/knowledge?doc=${s.documentId}`}>{s.documentTitle}</Link> v{s.documentVersion} · {s.heading || 'Untitled section'} · score {s.score.toFixed(3)}<br/><small>{s.excerpt}</small></li>)}</ul></>}
  </section>;
}

export function AiInvestigation({ team, token, role, incidents }) {
  const [params, setParams] = useSearchParams();
  const incidentId = params.get('incident') || '';
  const canRun = role && role !== 'VIEWER';
  const [status, setStatus] = useState(null), [list, setList] = useState(null), [error, setError] = useState(null), [busy, setBusy] = useState(false);
  useEffect(() => { let on = true; setStatus(null);
    request(`/teams/${team}/ai/status`, token).then(s => on && setStatus(s)).catch(e => on && setError(e));
    return () => { on = false; }; }, [team, token]);
  useEffect(() => { let on = true; setList(null); if (!incidentId) return undefined;
    request(`/teams/${team}/incidents/${incidentId}/ai-investigations`, token).then(l => on && setList(l)).catch(e => on && setError(e));
    return () => { on = false; }; }, [team, token, incidentId]);
  const run = async () => { setBusy(true); setError(null);
    try { const inv = await request(`/teams/${team}/incidents/${incidentId}/ai-investigation`, token, { method: 'POST', body: '{}' }); setList(l => [inv, ...(l || [])]); }
    catch (e) { setError(e); } finally { setBusy(false); } };
  const failure = error && <p role="alert" className="error">{ERRORS[error.code] || friendly(error)}{error.correlationId && <small> Reference: {error.correlationId}</small>}</p>;
  return <section><h2>AI investigation</h2>
    <p>A read-only assistant that reads the incident and the knowledge your team may see, then suggests causes and actions with cited sources. It never changes incidents.</p>
    {status && !status.enabled && <p role="status" className="card">AI is turned off for this deployment. Incidents, alerts, SLA, notifications and search work normally.</p>}
    {status?.enabled && <p role="note">{status.fakeProvider ? 'Provider: fake (deterministic test output, not a live model).' : `Provider: ${status.provider} / ${status.model}.`}</p>}
    <label>Incident<select value={incidentId} onChange={e => { setError(null); setParams(e.target.value ? { incident: e.target.value } : {}); }}>
      <option value="">Choose an incident</option>{incidents.map(i => <option key={i.id} value={i.id}>{i.incidentNumber} · {i.title}</option>)}</select></label>
    {incidentId && status?.enabled && canRun && <button disabled={busy} onClick={run}>{busy ? 'Investigating…' : 'Run investigation'}</button>}
    {incidentId && status?.enabled && !canRun && <p>Your role can read past investigations but not run new ones.</p>}
    {failure}
    {incidentId && !list && !error && <p role="status">Loading investigations…</p>}
    {list && !list.length && <p>No investigations for this incident yet.</p>}
    {list?.map(inv => <Result key={inv.id} inv={inv}/>)}
  </section>;
}
