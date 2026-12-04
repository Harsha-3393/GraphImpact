const TYPE_CLASS = { ADDED: 'ok', MODIFIED: 'warn', DELETED: 'crit', FIELD_DEPENDENCY: 'info', RENAMED: 'info', COPIED: 'info' };

export function ChangedFiles({ files }) {
  return (
    <section className="card">
      <h3>Changed Java files ({files.length})</h3>
      <table>
        <thead>
          <tr>
            <th>Change</th>
            <th>File</th>
            <th>+ / ~ / − methods</th>
            <th>Class-level changes</th>
          </tr>
        </thead>
        <tbody>
          {files.map((f, i) => (
            <tr key={i}>
              <td><span className={`pill ${TYPE_CLASS[f.changeType] || ''}`}>{f.changeType}</span>{f.testFile && <span className="pill">test</span>}</td>
              <td className="mono small">
                {f.changeType === 'RENAMED' ? `${f.oldPath} → ${f.newPath}` : f.newPath || f.oldPath}
                {f.parseProblems?.length > 0 && <div className="warn-text">parse problems: {f.parseProblems.join('; ')}</div>}
              </td>
              <td>{f.methodsAdded} / {f.methodsModified} / {f.methodsDeleted}</td>
              <td className="small">{f.changedMembers.join(', ') || '—'}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  );
}

export function ChangedMethods({ methods }) {
  return (
    <section className="card">
      <h3>Changed methods ({methods.length})</h3>
      <table>
        <thead>
          <tr>
            <th>Change</th>
            <th>Method</th>
            <th>Complexity</th>
            <th>Detail</th>
          </tr>
        </thead>
        <tbody>
          {methods.map((m) => (
            <tr key={m.id + m.changeType}>
              <td>
                <span className={`pill ${TYPE_CLASS[m.changeType] || ''}`}>{m.changeType}</span>
                {m.testMethod && <span className="pill">test</span>}
              </td>
              <td className="mono small" title={m.id}>{m.label}</td>
              <td>{m.complexity}</td>
              <td className="small muted">{m.detail}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  );
}
