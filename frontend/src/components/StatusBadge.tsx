import { ItemStatus } from '../api';

// Every status has its own icon and word, so it reads without colour.
const LOOK: Record<ItemStatus, { icon: string; label: string; cls: string }> = {
  OK: { icon: '✓', label: 'Done', cls: 'ok' },
  TODO: { icon: '○', label: 'To do', cls: 'todo' },
  WARN: { icon: '!', label: 'Check', cls: 'warn' },
  FAIL: { icon: '✕', label: 'Problem', cls: 'fail' },
  UNKNOWN: { icon: '?', label: 'Unknown', cls: 'unknown' },
  'N/A': { icon: '–', label: 'N/A', cls: 'na' },
};

export function StatusBadge({ status }: { status: ItemStatus }) {
  const look = LOOK[status] ?? LOOK.UNKNOWN;
  return (
    <span className={`badge badge-${look.cls}`}>
      <span className="badge-icon" aria-hidden="true">{look.icon}</span>
      <span>{look.label}</span>
    </span>
  );
}
