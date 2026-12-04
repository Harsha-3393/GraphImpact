import { useState } from 'react';

function ResultTable({ result }) {
  if (!result) return null;
  const rows = result.rows || [];
  const headers = rows.length ? Object.keys(rows.reduce((a, r) => ({ ...a, ...r }), {})) : [];
  return (
    <div className="eval-result">
      <h4>Summary</h4>
      <pre className="small">{JSON.stringify(result.summary, null, 2)}</pre>
      {result.csvFile && <p className="small muted">CSV written to <span className="mono">{result.csvFile}</span></p>}
      {rows.length > 0 && (
        <div className="scroll-x">
          <table>
            <thead><tr>{headers.map((h) => <th key={h}>{h}</th>)}</tr></thead>
            <tbody>
              {rows.map((r, i) => (
                <tr key={i}>{headers.map((h) => <td key={h} className="small">{r[h] === null || r[h] === undefined ? '' : String(r[h])}</td>)}</tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}

export default function EvaluationPanel({ api, repoId, commits, setError }) {
  const oldest = commits.length ? commits[commits.length - 1].sha : '';
  const [from, setFrom] = useState(oldest);
  const [steps, setSteps] = useState(20);
  const [maxCommits, setMaxCommits] = useState(200);
  const [depth, setDepth] = useState(3);
  const [busy, setBusy] = useState(null);
  const [results, setResults] = useState({});

  const run = async (key, fn) => {
    setBusy(key);
    setError(null);
    try {
      const r = await fn();
      setResults((prev) => ({ ...prev, [key]: r }));
    } catch (e) {
      setError(e.message);
    } finally {
      setBusy(null);
    }
  };

  return (
    <div className="stack">
      <section className="card">
        <h3>E1 · Incremental update vs full rebuild</h3>
        <p className="small muted">Replays first-parent history; at each commit applies an incremental update and a full rebuild to two shadow graphs, times both and checks they are identical.</p>
        <div className="row">
          <label>From commit
            <select value={from || oldest} onChange={(e) => setFrom(e.target.value)}>
              {commits.map((c) => <option key={c.sha} value={c.sha}>{c.shortSha} {c.message.split('\n')[0].substring(0, 50)}</option>)}
            </select>
          </label>
          <label>Max steps <input type="number" min="1" value={steps} onChange={(e) => setSteps(Number(e.target.value))} /></label>
          <button disabled={!!busy} onClick={() => run('inc', () => api.evalIncremental(repoId, { fromCommit: from || oldest, toCommit: 'HEAD', maxSteps: steps, checkConsistency: true }))}>
            {busy === 'inc' ? 'Running…' : 'Run'}
          </button>
        </div>
        <ResultTable result={results.inc} />
      </section>
      <section className="card">
        <h3>E2 · Impact prediction precision / recall</h3>
        <p className="small muted">Ground truth: other methods changed in the same commit (co-change proxy). Structural (call graph), historical (co-change learned only from earlier commits) and combined predictions.</p>
        <div className="row">
          <label>Max commits <input type="number" min="1" value={maxCommits} onChange={(e) => setMaxCommits(Number(e.target.value))} /></label>
          <label>Max depth <input type="number" min="1" max="20" value={depth} onChange={(e) => setDepth(Number(e.target.value))} /></label>
          <button disabled={!!busy} onClick={() => run('impact', () => api.evalImpact(repoId, { toCommit: 'HEAD', maxCommits, maxDepth: depth }))}>
            {busy === 'impact' ? 'Running…' : 'Run'}
          </button>
        </div>
        <ResultTable result={results.impact} />
      </section>
      <section className="card">
        <h3>E3 · Test recommendation relevance</h3>
        <p className="small muted">Requires imported per-test JaCoCo coverage. Compares call-graph and naming-based test selection with coverage ground truth.</p>
        <button disabled={!!busy} onClick={() => run('tests', () => api.evalTests(repoId, { maxMethods: 500, maxDepth: 5 }))}>
          {busy === 'tests' ? 'Running…' : 'Run'}
        </button>
        <ResultTable result={results.tests} />
      </section>
    </div>
  );
}
