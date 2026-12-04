// Thin client for the GraphImpact REST API. Errors are RFC 7807 problem details.
async function request(method, path, body) {
  const res = await fetch(`/api${path}`, {
    method,
    headers: body !== undefined ? { 'Content-Type': 'application/json' } : undefined,
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
  const text = await res.text();
  let data = null;
  try {
    data = text ? JSON.parse(text) : null;
  } catch {
    data = text;
  }
  if (!res.ok) {
    const detail = data && typeof data === 'object' ? data.detail || data.title || JSON.stringify(data) : text;
    const err = new Error(detail || `${res.status} ${res.statusText}`);
    err.status = res.status;
    throw err;
  }
  return data;
}

export const api = {
  listRepositories: () => request('GET', '/repositories'),
  registerRepository: (path, name) => request('POST', '/repositories', { path, name }),
  deleteRepository: (id) => request('DELETE', `/repositories/${id}`),
  repository: (id) => request('GET', `/repositories/${id}`),
  commits: (id, limit = 200) => request('GET', `/repositories/${id}/commits?limit=${limit}`),
  index: (id, commit, mode) => request('POST', `/repositories/${id}/index`, { commit, mode }),
  graphStats: (id) => request('GET', `/repositories/${id}/graph/stats`),
  verifyGraph: (id) => request('POST', `/repositories/${id}/graph/verify`),
  analyze: (id, baseCommit, targetCommit, maxDepth) =>
    request('POST', `/repositories/${id}/impact`, { baseCommit, targetCommit, maxDepth }),
  mineHistory: (id, maxCommits) => request('POST', `/repositories/${id}/history/mine`, { maxCommits }),
  history: (id, limit = 15) => request('GET', `/repositories/${id}/history?limit=${limit}`),
  importCoverage: (id, path, aggregate) => request('POST', `/repositories/${id}/coverage`, { path, aggregate }),
  riskModel: () => request('GET', '/risk/model'),
  evalIncremental: (id, body) => request('POST', `/repositories/${id}/evaluation/incremental`, body),
  evalImpact: (id, body) => request('POST', `/repositories/${id}/evaluation/impact`, body),
  evalTests: (id, body) => request('POST', `/repositories/${id}/evaluation/tests`, body),
};
