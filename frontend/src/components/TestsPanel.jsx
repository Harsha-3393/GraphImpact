import { num } from '../format.js';

const CAT = { CONFIRMED_COVERAGE: 'ok', STATIC_CALL_GRAPH: 'info', HEURISTIC: 'warn' };

export default function TestsPanel({ tests }) {
  if (!tests || tests.length === 0) {
    return <div className="empty">No regression tests were linked to this change (no coverage, call-graph, naming or history evidence).</div>;
  }
  return (
    <section className="card">
      <h3>Recommended regression tests ({tests.length})</h3>
      <p className="muted small">
        CONFIRMED_COVERAGE = per-test JaCoCo coverage shows the test executes changed/impacted code. STATIC_CALL_GRAPH = the
        test reaches the change through resolved calls. HEURISTIC = naming convention, changed test or co-change history only.
      </p>
      <table>
        <thead>
          <tr>
            <th>#</th>
            <th>Test</th>
            <th>Category</th>
            <th>Score</th>
            <th>Evidence</th>
          </tr>
        </thead>
        <tbody>
          {tests.map((t) => (
            <tr key={t.testId}>
              <td>{t.priority}</td>
              <td className="mono small" title={t.testId}>{t.label}<div className="muted small">{t.filePath}</div></td>
              <td><span className={`pill ${CAT[t.category]}`}>{t.category}</span></td>
              <td>{num(t.score, 2)}</td>
              <td className="small">
                <ul className="evidence">
                  {t.evidence.map((e, i) => (
                    <li key={i}>
                      <span className={`pill ${e.confirmed ? 'ok' : ''}`}>{e.type}</span> {e.description} <span className="muted">({num(e.score, 2)})</span>
                    </li>
                  ))}
                </ul>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  );
}
