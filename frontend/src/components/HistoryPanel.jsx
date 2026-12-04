import { firstLine, num, when } from '../format.js';

export default function HistoryPanel({ history, candidates, onMine, busy }) {
  const ov = history?.overview || {};
  return (
    <div className="stack">
      <section className="card">
        <div className="card-head">
          <h3>Historical change analysis</h3>
          <button onClick={onMine} disabled={busy}>Mine Git history</button>
        </div>
        {!history?.historyAvailable ? (
          <div className="empty">History not mined yet. Mining is incremental: already mined commits are skipped.</div>
        ) : (
          <div className="cards">
            <div className="stat"><b>{ov.commits}</b><span>commits mined</span></div>
            <div className="stat"><b>{ov.bugFixCommits}</b><span>bug-fixing commits (keyword heuristic)</span></div>
            <div className="stat"><b>{when(ov.firstTime)}</b><span>first commit</span></div>
            <div className="stat"><b>{when(ov.lastTime)}</b><span>last commit</span></div>
          </div>
        )}
      </section>
      {candidates && candidates.length > 0 && (
        <section className="card">
          <h3>History-suggested candidates for this change ({candidates.length})</h3>
          <p className="muted small">Methods that changed together with the changed methods in the past but are not reachable through dependencies. Logical coupling, not a dependency.</p>
          <table>
            <thead><tr><th>Method</th><th>Co-changed with</th><th>Support</th><th>Confidence</th><th>Explanation</th></tr></thead>
            <tbody>
              {candidates.map((c) => (
                <tr key={c.id}>
                  <td className="mono small">{c.label}{!c.existsInCurrentGraph && <span className="pill">deleted</span>}{c.testMethod && <span className="pill ok">test</span>}</td>
                  <td className="mono small">{c.coChangedWithId.split('#').pop()}</td>
                  <td>{c.support}</td>
                  <td>{num(c.confidence, 2)}</td>
                  <td className="small muted">{c.explanation}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </section>
      )}
      {history?.historyAvailable && (
        <>
          <div className="grid2">
            <section className="card">
              <h3>Frequently modified methods</h3>
              <table>
                <thead><tr><th>Method</th><th>Changes</th><th>Bug fixes</th></tr></thead>
                <tbody>
                  {history.frequentlyChangedMethods.map((m) => (
                    <tr key={m.id}><td className="mono small" title={m.id}>{m.label}{!m.existsNow && <span className="pill">deleted</span>}</td><td>{m.changeCount}</td><td>{m.bugFixCount}</td></tr>
                  ))}
                </tbody>
              </table>
            </section>
            <section className="card">
              <h3>Methods associated with bug fixes</h3>
              <table>
                <thead><tr><th>Method</th><th>Bug fixes</th><th>Changes</th></tr></thead>
                <tbody>
                  {history.bugFixMethods.map((m) => (
                    <tr key={m.id}><td className="mono small" title={m.id}>{m.label}{!m.existsNow && <span className="pill">deleted</span>}</td><td>{m.bugFixCount}</td><td>{m.changeCount}</td></tr>
                  ))}
                </tbody>
              </table>
            </section>
          </div>
          <section className="card">
            <h3>Recurring change propagation patterns (co-change)</h3>
            <table>
              <thead><tr><th>Method A</th><th>Method B</th><th>Support</th><th>Conf A→B</th><th>Conf B→A</th><th>Relation</th></tr></thead>
              <tbody>
                {history.coChangePatterns.map((p, i) => (
                  <tr key={i} title={p.explanation}>
                    <td className="mono small">{p.aLabel}</td>
                    <td className="mono small">{p.bLabel}</td>
                    <td>{p.support}</td>
                    <td>{num(p.confidenceAB, 2)}</td>
                    <td>{num(p.confidenceBA, 2)}</td>
                    <td>
                      <span className={`pill ${p.relation === 'STRUCTURAL_PROPAGATION' ? 'info' : p.relation === 'LOGICAL_COUPLING_ONLY' ? 'warn' : ''}`}>{p.relation}</span>
                      {p.callDistance > 0 && <span className="muted small"> distance {p.callDistance}</span>}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </section>
          <div className="grid2">
            <section className="card">
              <h3>Change hotspots (classes)</h3>
              <table>
                <thead><tr><th>Class</th><th>Method changes</th><th>Bug-fix changes</th></tr></thead>
                <tbody>{history.hotspotClasses.map((h) => <tr key={h.cls}><td className="mono small">{h.cls}</td><td>{h.changes}</td><td>{h.bugFixes}</td></tr>)}</tbody>
              </table>
            </section>
            <section className="card">
              <h3>Recent commits</h3>
              <table>
                <thead><tr><th>Commit</th><th>Message</th><th>Methods</th></tr></thead>
                <tbody>
                  {history.recentCommits.map((c) => (
                    <tr key={c.sha}><td className="mono small">{c.sha.substring(0, 8)}</td><td className="small">{firstLine(c.message)}{c.isBugFix && <span className="pill crit">fix</span>}</td><td>{c.methods}</td></tr>
                  ))}
                </tbody>
              </table>
            </section>
          </div>
        </>
      )}
    </div>
  );
}
