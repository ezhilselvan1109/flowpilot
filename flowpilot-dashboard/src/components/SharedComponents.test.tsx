import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import {
  Breadcrumb,
  Button,
  Card,
  DataTable,
  Pagination,
  StatCard,
  StatusBadge,
  Tabs,
} from './common';
import { Input, SearchInput, Select } from './forms';
import {
  ConfirmationDialog,
  Dropdown,
  EmptyState,
  ErrorState,
  LoadingState,
  ToastProvider,
  useToast,
} from './feedback';
import { CodeBlock, LogViewer, Timeline } from './charts';

const ToastTester = () => {
  const { addToast } = useToast();
  return (
    <Button onClick={() => addToast({ tone: 'success', title: 'Saved', description: 'OK' })}>
      Trigger Toast
    </Button>
  );
};

describe('Shared component library', () => {
  it('renders badges, stats, table, pagination, tabs keyboard nav, and forms cleanly', async () => {
    const user = userEvent.setup();
    const onTab = vi.fn();
    const onPage = vi.fn();
    const onSearch = vi.fn();

    render(
      <MemoryRouter>
        <Breadcrumb items={[{ label: 'Dashboard', to: '/overview' }, { label: 'Tasks' }]} />
        <StatCard label="Completed" value={42} detail="All passing" />
        <StatusBadge status="WAITING_FOR_APPROVAL" />
        <Tabs
          tabs={[
            { id: 'summary', label: 'Summary' },
            { id: 'logs', label: 'Logs', count: 3 },
          ]}
          activeTab="summary"
          onChange={onTab}
        />
        <SearchInput value="TASK" onChange={onSearch} />
        <Input label="Owner" hint="Operator handle" error="Required" defaultValue="" />
        <Select
          label="Mode"
          options={[
            { value: 'HYBRID', label: 'HYBRID' },
            { value: 'MANUAL', label: 'MANUAL' },
          ]}
        />
        <Card title="Rows">
          <DataTable
            columns={[{ key: 'id', header: 'ID', render: (r: { id: string }) => r.id }]}
            rows={[{ id: 'TASK-001' }]}
            rowKey={(r) => r.id}
          />
          <Pagination page={1} pageSize={1} totalItems={3} onPageChange={onPage} />
        </Card>
      </MemoryRouter>,
    );

    expect(screen.getByText('WAITING_FOR_APPROVAL')).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent('Required');
    await user.click(screen.getByRole('button', { name: 'Clear search' }));
    expect(onSearch).toHaveBeenCalledWith('');

    const summaryTab = screen.getByRole('tab', { name: /Summary/i });
    summaryTab.focus();
    await user.keyboard('{ArrowRight}');
    expect(onTab).toHaveBeenCalledWith('logs');

    await user.click(screen.getByRole('button', { name: 'Next' }));
    expect(onPage).toHaveBeenCalledWith(2);
  });

  it('handles confirmation dialog, dropdown, error retry, logs filtering, timeline, and toasts', async () => {
    const user = userEvent.setup();
    const onConfirm = vi.fn();
    const onCancel = vi.fn();
    const onRetry = vi.fn();
    const onAction = vi.fn();

    render(
      <ToastProvider>
        <LoadingState label="Syncing" />
        <EmptyState title="Empty" description="No runs yet" />
        <ErrorState message="Request failed" details={['401 Unauthorized']} onRetry={onRetry} />
        <ConfirmationDialog
          open
          title="Stop execution?"
          message="Confirm cooperative cancellation."
          danger
          onConfirm={onConfirm}
          onCancel={onCancel}
        />
        <Dropdown triggerLabel="Actions" items={[{ label: 'Inspect', onSelect: onAction }]} />
        <LogViewer
          entries={[
            { id: '1', timestamp: '2026-12-15T00:00:00Z', level: 'INFO', message: 'Started' },
            { id: '2', timestamp: '2026-12-15T00:00:01Z', level: 'ERROR', message: 'Failed check' },
          ]}
        />
        <CodeBlock title="JSON" content='{"ok":true}' />
        <Timeline items={[{ id: 'e1', title: 'RUN_STARTED', timestamp: '2026-12-15T00:00:00Z' }]} />
        <ToastTester />
      </ToastProvider>,
    );

    await user.click(screen.getByRole('button', { name: 'Retry' }));
    expect(onRetry).toHaveBeenCalledTimes(1);

    await user.click(screen.getByRole('button', { name: 'Confirm' }));
    expect(onConfirm).toHaveBeenCalledTimes(1);

    await user.click(screen.getByRole('button', { name: 'Actions' }));
    await user.click(screen.getByRole('menuitem', { name: 'Inspect' }));
    expect(onAction).toHaveBeenCalledTimes(1);

    await user.selectOptions(screen.getByLabelText('Filter log level'), 'ERROR');
    expect(screen.getByText('Failed check')).toBeInTheDocument();
    expect(screen.queryByText('Started')).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Trigger Toast' }));
    expect(screen.getByText('Saved')).toBeInTheDocument();
  });
});
