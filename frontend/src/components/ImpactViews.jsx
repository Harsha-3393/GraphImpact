import { num } from '../format.js';

export function ImpactLevels({ analysis, selected, onSelect }) {
  const byId = Object.fromEntries(analysis.impactedMethods.map((m) => [m.id, m]));
  const levels = Object.entries(analysis.impactedByLevel || {});
  if (levels.length === 0) return <div className="empty">No production methods depend on the changed methods.</div>;
  return (
    <div className="levels">
      {levels.map(([level, ids]) => (
        <div key={level} className="level">
          <div className="level-head">
            Level {level} <span className="muted">({ids.length} method{ids.length > 1 ? 's' : ''})</span>
          </div>
          {ids.map((id) => {
            const m = byId[id];
            return (
              <button key={id} className={`level-item ${selected === id ? 'active' : ''}`} onClick={() => onSelect(id)} title={id}>
                <span className="mono small">{m.label}</span>
                <span className="badges">
                  {m.entryPoint && <span className="pill purple">entry</span>}
                  {m.relationType === 'DYNAMIC_DISPATCH' && <span className="pill info">dispatch</span>}
                  <span className="pill">p {num(m.priorityScore, 2)}</span>
                </span>
              </button>
            );
          })}
        </div>
      ))}
    </div>
  );
}

export function PathExplanation({ method }) {
  if (!method) return <div className="empty">Select an impacted method to see why it is impacted.</div>;
  return (
    <div className="explain">
      <h4 className="mono">{method.label}</h4>
      <p>{method.reason}</p>
      <dl>
        <dt>Changed method</dt>
        <dd className="mono small">{method.changedMethodId} <span className="pill warn">{method.changedMethodChangeType}</span></dd>
        <dt>Direct dependency</dt>
        <dd className="mono small">{method.directDependencyId}</dd>
        <dt>Relationship</dt>
        <dd className="mono small">{method.relationType}</dd>
        <dt>Dependency levels</dt>
        <dd>{method.level}</dd>
        <dt>Reached from</dt>
        <dd className="small">{method.reachedFromChanges.length} changed method(s), {method.shortestPathCount} link(s) at minimal depth</dd>
        <dt>Signals</dt>
        <dd className="small">
          fan-in {method.fanIn} · complexity {method.complexity} · {method.historicalChangeCount} past change(s) ·{' '}
          {method.historicalBugFixCount} bug-fix(es) · {method.coveredByTests ? 'covered by tests (JaCoCo)' : 'no coverage data'}
        </dd>
      </dl>
      <div className="path">
        {method.path.map((step, i) => (
          <div key={i} className="step">
            {i > 0 && (
              <div className="arrow">
                ↓ {step.relationToPrevious === 'DYNAMIC_DISPATCH' ? 'dynamic dispatch (overridden declaration)' : `called by (${step.callKinds.join(', ').toLowerCase()}${step.lines.length ? `, line ${step.lines.join(', ')}` : ''})`}
              </div>
            )}
            <div className={`step-box ${i === 0 ? 'changed' : ''}`}>
              <span className="mono small">{step.label}</span>
              {i === 0 && <span className="pill warn">changed</span>}
            </div>
          </div>
        ))}
      </div>
    </div>
  );
}

export function ImpactTable({ methods, onSelect }) {
  return (
    <table>
      <thead>
        <tr>
          <th>Lvl</th>
          <th>Impacted method</th>
          <th>Via</th>
          <th>Path</th>
          <th>Priority</th>
        </tr>
      </thead>
      <tbody>
        {methods.map((m) => (
          <tr key={m.id} onClick={() => onSelect(m.id)} className="clickable">
            <td>{m.level}</td>
            <td className="mono small" title={m.id}>{m.label}{m.entryPoint && <span className="pill purple">entry</span>}</td>
            <td className="small">{m.relationType}</td>
            <td className="small mono">{m.path.map((s) => s.label).join(' → ')}</td>
            <td>{num(m.priorityScore, 2)}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}
