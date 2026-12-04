import { short } from '../format.js';

function UpdateReport({ report }) {
  if (!report) return null;
  const rows = [
    ['Mode', `${report.effectiveMode}${report.fallbackReason ? ` — ${report.fallbackReason}` : ''}`],
    ['Commits', `${short(report.fromCommit)} → ${short(report.toCommit)}`],
    ['Files added / modified / renamed / deleted', `${report.filesAdded} / ${report.filesModified} / ${report.filesRenamed} / ${report.filesDeleted}`],
    ['Files re-analysed (changed + dependents)', `${report.filesReanalysed} + ${report.dependentFilesReanalysed} of ${report.totalJavaFiles}`],
    ['Methods added / modified / moved / removed', `${report.methodsAdded} / ${report.methodsModified} / ${report.methodsMoved} / ${report.methodsRemoved}`],
    ['Calls added / updated / removed', `${report.callsAdded} / ${report.callsUpdated} / ${report.callsRemoved}`],
    ['Overrides added / removed', `${report.overridesAdded} / ${report.overridesRemoved}`],
    ['Neo4j nodes created / deleted', `${report.nodesCreated} / ${report.nodesDeleted}`],
    ['Neo4j relationships created / deleted', `${report.relationshipsCreated} / ${report.relationshipsDeleted}`],
    ['Unresolved calls (project candidates)', `${report.unresolvedCalls} (${report.unresolvedProjectCandidates})`],
    ['Timings (ms)', Object.entries(report.timingsMs).map(([k, v]) => `${k} ${v}`).join(' · ')],
  ];
  return (
    <section className="card">
      <h3>Last graph update</h3>
      <table><tbody>{rows.map(([k, v]) => <tr key={k}><th>{k}</th><td className="small">{v}</td></tr>)}</tbody></table>
      {report.dependentFiles?.length > 0 && <p className="small muted">Dependent files: {report.dependentFiles.join(', ')}</p>}
      {report.parseProblems?.length > 0 && <p className="small warn-text">Parse problems: {report.parseProblems.join('; ')}</p>}
    </section>
  );
}

export default function GraphPanel({ stats, lastUpdate, verify, onVerify, busy }) {
  const counts = stats?.counts || {};
  return (
    <div className="stack">
      <section className="card">
        <div className="card-head">
          <h3>Dependency graph in Neo4j</h3>
          <button onClick={onVerify} disabled={busy}>Verify against full rebuild</button>
        </div>
        <p className="small muted">Indexed commit: <span className="mono">{short(stats?.indexState?.commit)}</span></p>
        <div className="cards">
          {Object.entries(counts).map(([k, v]) => (
            <div className="stat" key={k}><b>{v}</b><span>{k.replace('node:', '').replace('rel:', '→ ')}</span></div>
          ))}
          {stats?.unresolved && (
            <div className="stat"><b>{stats.unresolved.unresolved}</b><span>unresolved calls ({stats.unresolved.candidates} project candidates)</span></div>
          )}
        </div>
      </section>
      {verify && (
        <section className="card">
          <h3>Consistency check {verify.consistent ? <span className="pill ok">consistent</span> : <span className="pill crit">differences</span>}</h3>
          <p className="small muted">Incremental graph compared element-by-element with a from-scratch rebuild (full rebuild took {verify.fullRebuildMs} ms).</p>
          <table>
            <thead><tr><th>Element</th><th>Incremental</th><th>Full</th><th>Only incremental</th><th>Only full</th></tr></thead>
            <tbody>{Object.entries(verify.counts).map(([k, v]) => <tr key={k}><td>{k}</td>{v.map((x, i) => <td key={i}>{x}</td>)}</tr>)}</tbody>
          </table>
          {[...verify.onlyInIncremental, ...verify.onlyInFull].length > 0 && (
            <pre className="small">{[...verify.onlyInIncremental.map((x) => `+inc ${x}`), ...verify.onlyInFull.map((x) => `+full ${x}`)].join('\n')}</pre>
          )}
        </section>
      )}
      <UpdateReport report={lastUpdate} />
      <section className="card">
        <h3>Graph update history</h3>
        <table>
          <thead><tr><th>When</th><th>Mode</th><th>Commits</th><th>Files Δ</th><th>Methods +/~/−</th><th>Calls +/−</th><th>ms</th></tr></thead>
          <tbody>
            {(stats?.recentUpdates || []).map((u, i) => (
              <tr key={i}>
                <td className="small">{new Date(u.timestamp).toLocaleString()}</td>
                <td>{u.effectiveMode}</td>
                <td className="mono small">{short(u.fromCommit)} → {short(u.toCommit)}</td>
                <td>{u.filesAdded + u.filesModified + u.filesDeleted + u.filesRenamed}</td>
                <td>{u.methodsAdded}/{u.methodsModified}/{u.methodsRemoved}</td>
                <td>{u.callsAdded}/{u.callsRemoved}</td>
                <td>{u.durationMs}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </section>
    </div>
  );
}
