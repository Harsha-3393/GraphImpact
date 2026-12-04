export const short = (sha) => (sha ? sha.substring(0, 8) : '—');
export const pct = (v) => (v === null || v === undefined ? '—' : `${Math.round(v * 100)}%`);
export const num = (v, d = 2) => (v === null || v === undefined ? '—' : Number(v).toFixed(d).replace(/\.?0+$/, ''));
export const when = (epochSeconds) => (epochSeconds ? new Date(epochSeconds * 1000).toLocaleString() : '—');
export const firstLine = (s) => (s || '').split('\n')[0];
export const riskColor = (category) =>
  ({ LOW: 'var(--ok)', MEDIUM: 'var(--warn)', HIGH: 'var(--high)', CRITICAL: 'var(--crit)' }[category] || 'var(--muted)');
