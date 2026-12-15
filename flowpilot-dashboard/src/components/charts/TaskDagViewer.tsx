import React, { useMemo, useState } from 'react';
import { ZoomIn, ZoomOut, RotateCcw } from 'lucide-react';
import type { TaskDag, TaskDagNode } from '../../types/api';
import { Badge, Button, DataTable, StatusBadge } from '../common';
import styles from './TaskDagViewer.module.css';

interface PositionedNode {
  node: TaskDagNode;
  x: number;
  y: number;
}

function colorForNode(node: TaskDagNode, isNextEligible: boolean): { fill: string; stroke: string } {
  if (node.status === 'COMPLETED' || node.status === 'SKIPPED') {
    return { fill: '#ecfdf5', stroke: '#16a34a' };
  }
  if (node.status === 'FAILED') {
    return { fill: '#fef2f2', stroke: '#dc2626' };
  }
  if (node.status === 'RUNNING' || node.status === 'VERIFYING' || node.status === 'SUBMITTED') {
    return { fill: '#eff6ff', stroke: '#2563eb' };
  }
  if (node.status === 'WAITING_FOR_APPROVAL' || node.status === 'PAUSED' || node.status === 'PAUSED_FOR_INTERVENTION') {
    return { fill: '#fffbeb', stroke: '#d97706' };
  }
  if (isNextEligible) {
    return { fill: '#f0f9ff', stroke: '#0284c7' };
  }
  return { fill: '#f8fafc', stroke: '#94a3b8' };
}

export const TaskDagViewer: React.FC<{
  dag: TaskDag;
  currentTaskId?: string | null;
  onSelectTask?: (taskId: string) => void;
}> = ({ dag, currentTaskId, onSelectTask }) => {
  const [viewMode, setViewMode] = useState<'graph' | 'table'>('graph');
  const [zoom, setZoom] = useState<number>(1);
  const [selectedTaskId, setSelectedTaskId] = useState<string | null>(null);

  const layout = useMemo(() => {
    const byId = new Map<string, TaskDagNode>();
    dag.nodes.forEach((n) => byId.set(n.taskId, n));

    const layerById = new Map<string, number>();
    const computeLayer = (id: string, visiting: Set<string>): number => {
      const cached = layerById.get(id);
      if (cached !== undefined) return cached;
      if (visiting.has(id)) return 0;
      visiting.add(id);
      const node = byId.get(id);
      let maxDep = -1;
      if (node) {
        for (const dep of node.dependencies) {
          if (byId.has(dep)) {
            maxDep = Math.max(maxDep, computeLayer(dep, visiting));
          }
        }
      }
      visiting.delete(id);
      const layer = maxDep + 1;
      layerById.set(id, layer);
      return layer;
    };

    dag.topologicalOrder.forEach((id) => computeLayer(id, new Set()));
    dag.nodes.forEach((n) => computeLayer(n.taskId, new Set()));

    const byLayer = new Map<number, TaskDagNode[]>();
    for (const n of dag.nodes) {
      const layer = layerById.get(n.taskId) ?? 0;
      const arr = byLayer.get(layer) ?? [];
      arr.push(n);
      byLayer.set(layer, arr);
    }

    const NODE_W = 190;
    const NODE_H = 66;
    const GAP_X = 64;
    const GAP_Y = 24;
    const positioned = new Map<string, PositionedNode>();
    let maxRows = 1;
    let maxLayer = 0;

    for (const [layer, nodes] of byLayer.entries()) {
      maxLayer = Math.max(maxLayer, layer);
      maxRows = Math.max(maxRows, nodes.length);
      nodes.forEach((node, rowIdx) => {
        positioned.set(node.taskId, {
          node,
          x: 24 + layer * (NODE_W + GAP_X),
          y: 24 + rowIdx * (NODE_H + GAP_Y),
        });
      });
    }

    const width = Math.max(480, 48 + (maxLayer + 1) * NODE_W + maxLayer * GAP_X);
    const height = Math.max(200, 48 + maxRows * NODE_H + Math.max(0, maxRows - 1) * GAP_Y);
    return { positioned, width, height, nodeW: NODE_W, nodeH: NODE_H };
  }, [dag]);

  const selectedNode = dag.nodes.find((n) => n.taskId === selectedTaskId) ?? null;

  return (
    <div>
      <div className={styles.toolbar}>
        <div className={styles.legend}>
          <Badge tone="info">Active: {currentTaskId ?? 'None'}</Badge>
          <Badge tone="neutral">Next Eligible: {dag.nextEligibleTaskId ?? 'None'}</Badge>
        </div>

        <div style={{ display: 'flex', gap: '8px', flexWrap: 'wrap' }}>
          {viewMode === 'graph' && (
            <>
              <Button
                size="sm"
                aria-label="Zoom out DAG"
                onClick={() => setZoom((z) => Math.max(0.5, Number((z - 0.15).toFixed(2))))}
              >
                <ZoomOut size={14} />
              </Button>
              <Button
                size="sm"
                aria-label="Reset DAG zoom"
                onClick={() => setZoom(1)}
              >
                <RotateCcw size={14} />
              </Button>
              <Button
                size="sm"
                aria-label="Zoom in DAG"
                onClick={() => setZoom((z) => Math.min(1.75, Number((z + 0.15).toFixed(2))))}
              >
                <ZoomIn size={14} />
              </Button>
            </>
          )}
          <Button
            size="sm"
            variant="secondary"
            onClick={() => setViewMode((m) => (m === 'graph' ? 'table' : 'graph'))}
          >
            {viewMode === 'graph' ? 'Table View' : 'Graph View'}
          </Button>
        </div>
      </div>

      {viewMode === 'table' ? (
        <DataTable
          rowKey={(n) => n.taskId}
          rows={dag.nodes}
          onRowClick={(n) => {
            setSelectedTaskId(n.taskId);
            onSelectTask?.(n.taskId);
          }}
          emptyMessage="DAG contains zero tasks."
          columns={[
            { key: 'id', header: 'Task ID', render: (n) => <span className="mono">{n.taskId}</span> },
            { key: 'title', header: 'Title', render: (n) => n.title },
            { key: 'status', header: 'Status', render: (n) => <StatusBadge status={n.status} /> },
            {
              key: 'eligible',
              header: 'Eligible',
              render: (n) => (n.eligible ? 'Yes' : 'Blocked/Done'),
            },
            {
              key: 'deps',
              header: 'Dependencies',
              render: (n) => (n.dependencies.length ? n.dependencies.join(', ') : 'None'),
            },
          ]}
        />
      ) : (
        <div className={styles.canvasViewport} role="region" aria-label="Task dependency graph">
          <svg
            width={Math.round(layout.width * zoom)}
            height={Math.round(layout.height * zoom)}
            viewBox={`0 0 ${layout.width} ${layout.height}`}
          >
            <defs>
              <marker
                id="fp-dag-arrow"
                viewBox="0 0 10 10"
                refX="8"
                refY="5"
                markerWidth="6"
                markerHeight="6"
                orient="auto-start-reverse"
              >
                <path d="M 0 1 L 10 5 L 0 9 z" fill="#64748b" />
              </marker>
            </defs>

            {dag.edges.map((edge) => {
              const from = layout.positioned.get(edge.fromTaskId);
              const to = layout.positioned.get(edge.toTaskId);
              if (!from || !to) return null;
              const x1 = from.x + layout.nodeW;
              const y1 = from.y + layout.nodeH / 2;
              const x2 = to.x;
              const y2 = to.y + layout.nodeH / 2;
              return (
                <path
                  key={`${edge.fromTaskId}->${edge.toTaskId}`}
                  d={`M ${x1} ${y1} C ${x1 + 28} ${y1}, ${x2 - 28} ${y2}, ${x2} ${y2}`}
                  fill="none"
                  stroke="#94a3b8"
                  strokeWidth={1.6}
                  markerEnd="url(#fp-dag-arrow)"
                />
              );
            })}

            {Array.from(layout.positioned.values()).map(({ node, x, y }) => {
              const isEligible = node.taskId === dag.nextEligibleTaskId;
              const isCurrent = node.taskId === currentTaskId;
              const colors = colorForNode(node, isEligible);
              return (
                <g
                  key={node.taskId}
                  transform={`translate(${x}, ${y})`}
                  className={styles.nodeCard}
                  role="button"
                  tabIndex={0}
                  aria-label={`${node.taskId} ${node.title} status ${node.status}`}
                  onClick={() => {
                    setSelectedTaskId(node.taskId);
                    onSelectTask?.(node.taskId);
                  }}
                  onKeyDown={(e) => {
                    if (e.key === 'Enter' || e.key === ' ') {
                      e.preventDefault();
                      setSelectedTaskId(node.taskId);
                      onSelectTask?.(node.taskId);
                    }
                  }}
                >
                  <rect
                    width={layout.nodeW}
                    height={layout.nodeH}
                    rx={8}
                    fill={colors.fill}
                    stroke={isCurrent ? '#1d4ed8' : colors.stroke}
                    strokeWidth={isCurrent ? 2.8 : 1.5}
                  />
                  <text
                    x={10}
                    y={22}
                    fontSize={12}
                    fontWeight={700}
                    fontFamily="monospace"
                    fill="#0f172a"
                  >
                    {node.taskId}
                  </text>
                  <text x={10} y={40} fontSize={11} fill="#334155">
                    {node.title.length > 24 ? `${node.title.slice(0, 22)}...` : node.title}
                  </text>
                  <text x={10} y={56} fontSize={10} fontWeight={600} fill="#475569">
                    {node.status}
                  </text>
                </g>
              );
            })}
          </svg>
        </div>
      )}

      {selectedNode && (
        <div
          style={{
            marginTop: '12px',
            padding: '12px',
            borderRadius: '6px',
            border: '1px solid var(--fp-border-subtle)',
            backgroundColor: 'var(--fp-bg-subtle)',
            fontSize: '0.8125rem',
          }}
        >
          <strong>
            {selectedNode.taskId}: {selectedNode.title}
          </strong>{' '}
          — <StatusBadge status={selectedNode.status} /> · Mode: {selectedNode.executionMode} ·
          Dependencies: {selectedNode.dependencies.join(', ') || 'None'}
          {selectedNode.lastError && (
            <div style={{ color: 'var(--fp-status-danger-text)', marginTop: '4px' }}>
              Last error: {selectedNode.lastError}
            </div>
          )}
        </div>
      )}
    </div>
  );
};
