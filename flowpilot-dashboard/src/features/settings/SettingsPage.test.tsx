import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { SessionProvider } from '../../app/providers/SessionProvider';
import { ToastProvider } from '../../components/feedback';
import { SettingsPage } from './SettingsPage';

describe('SettingsPage in-memory authentication', () => {
  beforeEach(() => {
    window.localStorage.clear();
    window.sessionStorage.clear();
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('connects using bearer token kept strictly in memory without persisting to localStorage/sessionStorage', async () => {
    const user = userEvent.setup();
    const secretToken = 'secret-session-bearer-token-999';

    vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      new Response(
        JSON.stringify([{ projectId: 'alpha', projectName: 'Alpha Workspace' }]),
        { status: 200, headers: { 'Content-Type': 'application/json' } },
      ),
    );

    render(
      <SessionProvider>
        <ToastProvider>
          <MemoryRouter>
            <SettingsPage />
          </MemoryRouter>
        </ToastProvider>
      </SessionProvider>,
    );

    await user.type(screen.getByLabelText(/Bearer Token/i), secretToken);
    await user.click(screen.getByRole('button', { name: 'Connect Session' }));

    await waitFor(() => {
      expect(screen.getByText(/Session Authenticated \(connected\)/i)).toBeInTheDocument();
    });

    // Strict non-persistence guarantee: bearer token must NEVER appear in web storage
    const localDump = JSON.stringify(window.localStorage);
    const sessionDump = JSON.stringify(window.sessionStorage);
    expect(localDump).not.toContain(secretToken);
    expect(sessionDump).not.toContain(secretToken);

    await user.click(screen.getByRole('button', { name: 'Clear Session Token' }));
    expect(screen.getByText('Unauthenticated')).toBeInTheDocument();
  });
});
