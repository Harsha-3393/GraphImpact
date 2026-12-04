import { num, riskColor } from '../format.js';

export default function RiskPanel({ risk }) {
  if (!risk) return null;
  return (
    <section className="card">
      <div className="card-head">
        <h3>Change risk</h3>
        <span className="tag">{risk.model}</span>
      </div>
      <div className="risk-top">
        <div className="risk-score" style={{ borderColor: riskColor(risk.category) }}>
          <b style={{ color: riskColor(risk.category) }}>{num(risk.score, 1)}</b>
          <span>{risk.category}</span>
        </div>
        <p className="muted">{risk.explanation}</p>
      </div>
      <table>
        <thead>
          <tr>
            <th>Factor</th>
            <th>Measured</th>
            <th>Normalised</th>
            <th>Weight</th>
            <th>Points</th>
            <th>Explanation</th>
          </tr>
        </thead>
        <tbody>
          {risk.factors.map((f) => (
            <tr key={f.name} className={f.available ? '' : 'unavailable'}>
              <td className="mono">{f.name}</td>
              <td>{f.available ? num(f.rawValue) : 'n/a'}</td>
              <td>
                <div className="bar">
                  <div style={{ width: `${(f.normalizedValue || 0) * 100}%` }} />
                </div>
              </td>
              <td>{num(f.effectiveWeight, 3)}</td>
              <td>{num(f.contribution, 1)}</td>
              <td className="muted">{f.explanation}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  );
}
