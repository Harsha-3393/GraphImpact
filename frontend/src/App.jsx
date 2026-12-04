import { useCallback, useEffect, useMemo, useState } from 'react';
import { api } from './api.js';
import { firstLine, num, riskColor, short } from './format.js';
import ImpactGraph from './components/ImpactGraph.jsx';
import RiskPanel from './components/RiskPanel.jsx';
import { ChangedFiles, ChangedMethods } from './components/ChangeTables.jsx';
import { ImpactLevels, ImpactTable, PathExplanation } from './components/ImpactViews.jsx';
import TestsPanel from './components/TestsPanel.jsx';
import HistoryPanel from './components/HistoryPanel.jsx';
import GraphPanel from './components/GraphPanel.jsx';
import EvaluationPanel from './components/EvaluationPanel.jsx';

const TABS = ['Overview', 'Impact graph', 'Explanations', 'Tests', 'History', 'Graph updates', 'Evaluation'];

export default function App() {
  const [repos, setRepos] = useState([]);
  const [repoId, setRepoId] = useState('');
  const [repoDetail, setRepoDetail] = useState(null);
  const [commits, setCommits] = useState([]);
  const [base, setBase] = useState('');
  const [target, setTarget] = useState('');
  const [depth, setDepth] = useState(5);
  const [newPath, setNewPath] = useState('');
  const [newName, setNewName] = useState('');
  const [coveragePath, setCoveragePath] = useState('');
  const [coverageAggregate, setCoverageAggregate] = useState(false);
  const [analysis, setAnalysis] = useState(null);
  const [history, setHistory] = useState(null);
  const [stats, setStats] = useState(null);
  const [lastUpdate, setLastUpdate] = useState(null);
  const [verify, setVerify] = useState(null);
  const [tab, setTab] = useState('Overview');
  const [selected, setSelected] = useState(null);
  const [busy, setBusy] = useState(null);
  const [error, setError] = useState(null);
  const [info, setInfo] = useState(null);

  const run = useCallback(async (label, fn) => {
    setBusy(label);
    setError(null);
    setInfo(null);
    try {
      return await fn();
    } catch (e) {
      setError(e.message);
      return undefined;
    } finally {
      setBusy(null);
    }
  }, []);

  const loadRepos = useCallback(async () => {
    const list = await run('Loading repositories', api.listRepositories);
    if (list) {
      setRepos(list);
      if (!repoId && list.length) setRepoId(list[0].id);
    }
  }, [run, repoId]);

  useEffect(() => {
    loadRepos();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const refreshRepo = useCallback(async (id) => {
    if (!id) return;
    const [detail, list, s, h] = await Promise.all([
      api.repository(id), api.commits(id), api.graphStats(id), api.history(id),
    ]).catch((e) => {
      setError(e.message);
      return [null, null, null, null];
    });
    if (detail) setRepoDetail(detail);
    if (list) {
      setCommits(list);
      setTarget((t) => (t && list.some((c) => c.sha === t) ? t : list[0]?.sha || ''));
      setBase((b) => (b && list.some((c) => c.sha === b) ? b : list[1]?.sha || list[0]?.sha || ''));
    }
    if (s) setStats(s);
    if (h) setHistory(h);
  }, []);

  useEffect(() => {
    setAnalysis(null);
    setVerify(null);
    setLastUpdate(null);
    setSelected(null);
    refreshRepo(repoId);
  }, [repoId, refreshRepo]);

  const register = async () => {
    const repo = await run('Registering repository', () => api.registerRepository(newPath.trim(), newName.trim() || undefined));
    if (repo) {
      setNewPath('');
      setNewName('');
      await loadRepos();
      setRepoId(repo.id);
      setInfo(`Registered ${repo.name}`);
    }
  };

  const removeRepo = async () => {
    if (!repoId || !window.confirm('Remove this repository and its graph from GraphImpact? (The Git repository itself is not touched.)')) return;
    await run('Removing repository', () => api.deleteRepository(repoId));
    setRepoId('');
    setRepoDetail(null);
    setCommits([]);
    loadRepos();
  };

  const index = async (mode) => {
    const r = await run(mode === 'FULL' ? 'Rebuilding graph' : 'Updating graph', () => api.index(repoId, target || 'HEAD', mode));
    if (r) {
      setLastUpdate(r);
      setInfo(`Graph ${r.effectiveMode.toLowerCase()} update to ${short(r.toCommit)} in ${r.timingsMs.total} ms`);
      refreshRepo(repoId);
    }
  };

  const analyze = async () => {
    const r = await run('Analysing impact', () => api.analyze(repoId, base, target, depth));
    if (r) {
      setAnalysis(r);
      setLastUpdate(r.graphUpdate);
      setSelected(r.impactedMethods[0]?.id || null);
      setTab('Overview');
      refreshRepo(repoId);
    }
  };

  const mine = async () => {
    const r = await run('Mining history', () => api.mineHistory(repoId, 500));
    if (r) {
      setInfo(`Mined ${r.commitsMined} new commit(s) (${r.alreadyMined} already mined), ${r.coChangePairs} co-change pairs, ${r.durationMs} ms`);
      setHistory(await api.history(repoId));
    }
  };

  const doVerify = async () => {
    const r = await run('Verifying graph', () => api.verifyGraph(repoId));
    if (r) setVerify(r);
  };

  const importCoverage = async () => {
    const r = await run('Importing coverage', () => api.importCoverage(repoId, coveragePath.trim(), coverageAggregate));
    if (r) setInfo(`Coverage: ${r.reportsRead} report(s), ${r.testsMatched} test(s) matched, ${r.relationshipsWritten} TESTS relationships`);
  };

  const selectedMethod = useMemo(
    () => (analysis && selected ? analysis.impactedMethods.find((m) => m.id === selected || `${analysis.repositoryId}::${m.id}` === selected) : null),
    [analysis, selected]
  );
  const onGraphSelect = useCallback((uid) => setSelected(uid.includes('::') ? uid.substring(uid.indexOf('::') + 2) : uid), []);
  const graphSelectedId = selected && analysis ? `${analysis.repositoryId}::${selected}` : null;
  const indexed = repoDetail?.indexState?.commit;
  const s = analysis?.changeSummary;

  return (
    <div className="app">
      <aside className="sidebar">
        <div className="brand">
          <span className="logo">◆</span>
          <div>
            <b>GraphImpact</b>
            <div className="muted small">Incremental · Explainable · History-aware</div>
          </div>
        </div>

        <section>
          <h5>Repository</h5>
          <select value={repoId} onChange={(e) => setRepoId(e.target.value)}>
            <option value="">— select —</option>
            {repos.map((r) => <option key={r.id} value={r.id}>{r.name}</option>)}
          </select>
          {repoDetail && (
            <div className="small muted path-line" title={repoDetail.repository.path}>
              {repoDetail.repository.path}
              <div>Indexed at <span className="mono">{short(indexed)}</span></div>
            </div>
          )}
          <details>
            <summary>Register a local Git repository</summary>
            <input placeholder="/absolute/path/to/repo" value={newPath} onChange={(e) => setNewPath(e.target.value)} />
            <input placeholder="Display name (optional)" value={newName} onChange={(e) => setNewName(e.target.value)} />
            <button onClick={register} disabled={!newPath.trim() || !!busy}>Register</button>
          </details>
          {repoId && <button className="link danger" onClick={removeRepo}>Remove repository</button>}
        </section>

        {repoId && (
          <>
            <section>
              <h5>Change to analyse</h5>
              <label>Base commit
                <select value={base} onChange={(e) => setBase(e.target.value)}>
                  {commits.map((c) => <option key={c.sha} value={c.sha}>{c.shortSha} · {firstLine(c.message).substring(0, 44)}</option>)}
                </select>
              </label>
              <label>Target commit
                <select value={target} onChange={(e) => setTarget(e.target.value)}>
                  {commits.map((c) => <option key={c.sha} value={c.sha}>{c.shortSha} · {firstLine(c.message).substring(0, 44)}</option>)}
                </select>
              </label>
              <label>Max dependency depth
                <input type="number" min="1" max="20" value={depth} onChange={(e) => setDepth(Number(e.target.value))} />
              </label>
              <button className="primary" onClick={analyze} disabled={!base || !target || base === target || !!busy}>Analyse impact</button>
            </section>

            <section>
              <h5>Dependency graph</h5>
              <div className="btn-row">
                <button onClick={() => index('AUTO')} disabled={!!busy}>Update to target</button>
                <button onClick={() => index('FULL')} disabled={!!busy}>Full rebuild</button>
              </div>
            </section>

            <section>
              <h5>JaCoCo coverage</h5>
              <input placeholder="Directory of per-test XML reports" value={coveragePath} onChange={(e) => setCoveragePath(e.target.value)} />
              <label className="check"><input type="checkbox" checked={coverageAggregate} onChange={(e) => setCoverageAggregate(e.target.checked)} /> aggregate report</label>
              <button onClick={importCoverage} disabled={!coveragePath.trim() || !!busy}>Import coverage</button>
            </section>
          </>
        )}
      </aside>

      <main>
        {busy && <div className="banner busy">{busy}…</div>}
        {error && <div className="banner error" onClick={() => setError(null)}>{error}</div>}
        {info && <div className="banner info" onClick={() => setInfo(null)}>{info}</div>}

        <nav className="tabs">
          {TABS.map((t) => (
            <button key={t} className={tab === t ? 'active' : ''} onClick={() => setTab(t)}>{t}</button>
          ))}
        </nav>

        {!repoId && <div className="empty big">Register a local Git repository (for example the bundled sample: run scripts/create-sample-repo.sh) to start.</div>}

        {repoId && tab === 'Overview' && (
          !analysis ? (
            <div className="empty big">Choose a base and a target commit and press <b>Analyse impact</b>.</div>
          ) : (
            <div className="stack">
              <div className="headline">
                <span className="mono">{analysis.base.shortSha}</span> → <span className="mono">{analysis.target.shortSha}</span>
                <span className="muted"> · {firstLine(analysis.target.message)}</span>
              </div>
              <div className="cards">
                <div className="stat"><b>{s.filesChanged}</b><span>Java files changed</span></div>
                <div className="stat"><b>{s.methodsAdded}/{s.methodsModified}/{s.methodsDeleted}</b><span>methods added / modified / deleted</span></div>
                <div className="stat"><b>{s.impactedMethods}</b><span>impacted methods</span></div>
                <div className="stat"><b>{s.maxImpactDepth}</b><span>max propagation depth</span></div>
                <div className="stat"><b>{s.impactedEntryPoints}</b><span>impacted entry points</span></div>
                <div className="stat"><b>{s.recommendedTests}</b><span>recommended tests</span></div>
                <div className="stat" style={{ borderColor: riskColor(analysis.risk.category) }}>
                  <b style={{ color: riskColor(analysis.risk.category) }}>{num(analysis.risk.score, 1)}</b><span>risk · {analysis.risk.category}</span>
                </div>
                <div className="stat"><b>{analysis.timingsMs.total} ms</b><span>analysis time ({analysis.graphUpdate.effectiveMode.toLowerCase()} graph update {analysis.timingsMs.graphUpdate} ms)</span></div>
              </div>
              {analysis.notes.length > 0 && <div className="banner note">{analysis.notes.join(' · ')}</div>}
              {analysis.truncated && <div className="banner note">Traversal truncated at the configured maximum number of impacted methods.</div>}
              <RiskPanel risk={analysis.risk} />
              <ChangedFiles files={analysis.changedFiles} />
              <ChangedMethods methods={analysis.changedMethods} />
              {analysis.brokenReferences.length > 0 && (
                <section className="card">
                  <h3>Possibly broken references to deleted methods</h3>
                  <ul>{analysis.brokenReferences.map((b) => <li key={b.methodId} className="mono small">{b.label}: {b.unresolvedCalls.join('; ')}</li>)}</ul>
                </section>
              )}
            </div>
          )
        )}

        {repoId && tab === 'Impact graph' && analysis && (
          <div className="split">
            <section className="card grow">
              <h3>Dependency graph of the change</h3>
              <ImpactGraph graph={analysis.graph} selectedId={graphSelectedId} onSelect={onGraphSelect} />
            </section>
            <aside className="side">
              <section className="card">
                <h3>Impacted methods by level</h3>
                <ImpactLevels analysis={analysis} selected={selected} onSelect={setSelected} />
              </section>
              <section className="card">
                <h3>Why is it impacted?</h3>
                <PathExplanation method={selectedMethod} />
              </section>
            </aside>
          </div>
        )}

        {repoId && tab === 'Explanations' && analysis && (
          <div className="split">
            <section className="card grow">
              <h3>Explainable impact paths ({analysis.impactedMethods.length})</h3>
              <ImpactTable methods={analysis.impactedMethods} onSelect={setSelected} />
            </section>
            <aside className="side">
              <section className="card"><PathExplanation method={selectedMethod} /></section>
            </aside>
          </div>
        )}

        {repoId && tab === 'Tests' && analysis && <TestsPanel tests={analysis.testRecommendations} />}

        {repoId && tab === 'History' && (
          <HistoryPanel history={history} candidates={analysis?.historicalCandidates} onMine={mine} busy={!!busy} />
        )}

        {repoId && tab === 'Graph updates' && (
          <GraphPanel stats={stats} lastUpdate={lastUpdate} verify={verify} onVerify={doVerify} busy={!!busy} />
        )}

        {repoId && tab === 'Evaluation' && <EvaluationPanel api={api} repoId={repoId} commits={commits} setError={setError} />}

        {repoId && !analysis && ['Impact graph', 'Explanations', 'Tests'].includes(tab) && (
          <div className="empty big">Run an impact analysis first.</div>
        )}
      </main>
    </div>
  );
}
