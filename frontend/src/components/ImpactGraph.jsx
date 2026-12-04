import { useEffect, useRef } from 'react';
import cytoscape from 'cytoscape';
import dagre from 'cytoscape-dagre';

cytoscape.use(dagre);

const ROLE_COLORS = {
  CHANGED: '#f97316',
  IMPACTED: '#3b82f6',
  ENTRY_POINT: '#a855f7',
  TEST: '#22c55e',
};

/** Interactive dependency graph of the analysis (nodes/edges come from the backend's VisualGraph). */
export default function ImpactGraph({ graph, selectedId, onSelect }) {
  const container = useRef(null);
  const cyRef = useRef(null);

  useEffect(() => {
    if (!container.current || !graph) return undefined;
    const elements = [
      ...graph.nodes.map((n) => ({
        data: { id: n.id, label: n.label, role: n.role, level: n.level, classFqn: n.classFqn, changeType: n.changeType },
      })),
      ...graph.edges.map((e, i) => ({ data: { id: `e${i}`, source: e.source, target: e.target, relation: e.relation } })),
    ];
    const cy = cytoscape({
      container: container.current,
      elements,
      wheelSensitivity: 0.2,
      style: [
        {
          selector: 'node',
          style: {
            label: 'data(label)',
            'font-size': 10,
            color: '#e5e7eb',
            'text-valign': 'bottom',
            'text-margin-y': 4,
            'text-wrap': 'ellipsis',
            'text-max-width': 170,
            width: 18,
            height: 18,
            'background-color': (el) => ROLE_COLORS[el.data('role')] || '#64748b',
            'border-width': 2,
            'border-color': '#0b1020',
          },
        },
        { selector: 'node[role = "CHANGED"]', style: { width: 26, height: 26, shape: 'diamond' } },
        { selector: 'node[role = "TEST"]', style: { shape: 'round-rectangle' } },
        { selector: 'node:selected', style: { 'border-color': '#facc15', 'border-width': 4 } },
        {
          selector: 'edge',
          style: {
            width: 1.4,
            'line-color': '#475569',
            'target-arrow-color': '#475569',
            'target-arrow-shape': 'triangle',
            'curve-style': 'bezier',
            'arrow-scale': 0.8,
          },
        },
        { selector: 'edge[relation = "OVERRIDES"]', style: { 'line-style': 'dashed', 'line-color': '#a855f7', 'target-arrow-color': '#a855f7' } },
        { selector: 'edge.path', style: { 'line-color': '#facc15', 'target-arrow-color': '#facc15', width: 3 } },
      ],
      layout: { name: 'dagre', rankDir: 'TB', nodeSep: 25, rankSep: 60 },
    });
    cy.on('tap', 'node', (evt) => onSelect && onSelect(evt.target.id()));
    cyRef.current = cy;
    return () => cy.destroy();
  }, [graph, onSelect]);

  useEffect(() => {
    const cy = cyRef.current;
    if (!cy) return;
    cy.elements().unselect();
    cy.edges().removeClass('path');
    if (selectedId) {
      const node = cy.getElementById(selectedId);
      if (node && node.length) {
        node.select();
        cy.animate({ center: { eles: node }, duration: 250 });
      }
    }
  }, [selectedId]);

  if (!graph || graph.nodes.length === 0) {
    return <div className="empty">No impacted methods to visualise.</div>;
  }
  return (
    <div className="graph-wrap">
      <div className="legend">
        {Object.entries(ROLE_COLORS).map(([role, color]) => (
          <span key={role}>
            <i style={{ background: color }} /> {role.replace('_', ' ').toLowerCase()}
          </span>
        ))}
        <span>— calls (caller → callee)</span>
        <span className="dashed">- - overrides</span>
        {graph.truncated && <span className="warn-text">graph truncated for display</span>}
      </div>
      <div ref={container} className="graph" />
    </div>
  );
}
