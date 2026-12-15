import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { ToastProvider } from '../components/feedback';
import { SessionProvider } from './providers/SessionProvider';
import { SseProvider } from './providers/SseProvider';
import { AppRoutes } from './router';

describe('AppShell foundation', () => {
  beforeEach(() => {
    window.localStorage.clear();
    document.documentElement.dataset.theme = 'light';
  });

  it('renders all 8 navigation links, toggles light/dark themes, and updates breadcrumbs on route transitions', async () => {
    const user = userEvent.setup();
    render(
      <SessionProvider>
        <ToastProvider>
          <SseProvider>
            <MemoryRouter initialEntries={['/overview']}>
              <AppRoutes />
            </MemoryRouter>
          </SseProvider>
        </ToastProvider>
      </SessionProvider>,
    );

    const expectedRoutes = [
      'Overview',
      'Projects',
      'Tasks',
      'Workflows',
      'Executions',
      'Approvals',
      'Agents',
      'Settings',
    ];
    for (const label of expectedRoutes) {
      expect(screen.getByRole('link', { name: label })).toBeInTheDocument();
    }

    await user.click(screen.getByRole('link', { name: 'Executions' }));
    expect(screen.getByLabelText('Breadcrumb')).toHaveTextContent('Executions');

    await user.click(screen.getByRole('link', { name: 'Settings' }));
    expect(screen.getByRole('heading', { name: 'Settings & Connection' })).toBeInTheDocument();
    expect(screen.getByLabelText('Breadcrumb')).toHaveTextContent('Settings');

    const themeBtn = screen.getByRole('button', { name: /Switch to dark theme/i });
    await user.click(themeBtn);
    expect(document.documentElement.dataset.theme).toBe('dark');
  });

  it('opens notification center and operator menu cleanly', async () => {
    const user = userEvent.setup();
    render(
      <SessionProvider>
        <ToastProvider>
          <SseProvider>
            <MemoryRouter initialEntries={['/overview']}>
              <AppRoutes />
            </MemoryRouter>
          </SseProvider>
        </ToastProvider>
      </SessionProvider>,
    );

    await user.click(screen.getByRole('button', { name: 'Notifications' }));
    expect(screen.getByRole('dialog', { name: 'Notification center' })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Operator menu' }));
    expect(screen.getByRole('menu', { name: 'Operator actions' })).toBeInTheDocument();
  });
});
