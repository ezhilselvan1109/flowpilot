import React, { useMemo, useState } from 'react';
import { Link, NavLink, Outlet, useLocation, useNavigate } from 'react-router-dom';
import {
  Activity,
  Bell,
  Bot,
  CheckSquare,
  ChevronRight,
  FolderGit2,
  GitBranch,
  LayoutDashboard,
  ListTodo,
  type LucideIcon,
  Menu,
  Moon,
  Search,
  Settings,
  Sun,
  User,
  Wifi,
  WifiOff,
  X,
} from 'lucide-react';
import { useSession } from '../../app/providers/SessionProvider';
import styles from './AppShell.module.css';

interface NavItem {
  to: string;
  label: string;
  icon: LucideIcon;
}

const NAV_ITEMS: NavItem[] = [
  { to: '/overview', label: 'Overview', icon: LayoutDashboard },
  { to: '/projects', label: 'Projects', icon: FolderGit2 },
  { to: '/tasks', label: 'Tasks', icon: ListTodo },
  { to: '/workflows', label: 'Workflows', icon: GitBranch },
  { to: '/executions', label: 'Executions', icon: Activity },
  { to: '/approvals', label: 'Approvals', icon: CheckSquare },
  { to: '/agents', label: 'Agents', icon: Bot },
  { to: '/settings', label: 'Settings', icon: Settings },
];

export const AppShell: React.FC = () => {
  const location = useLocation();
  const navigate = useNavigate();
  const {
    theme,
    toggleTheme,
    token,
    operatorName,
    projects,
    selectedProjectId,
    setSelectedProjectId,
    globalSearch,
    setGlobalSearch,
    connectionState,
    notifications,
    clearNotifications,
    signOut,
  } = useSession();

  const [mobileNavOpen, setMobileNavOpen] = useState(false);
  const [notifOpen, setNotifOpen] = useState(false);
  const [userMenuOpen, setUserMenuOpen] = useState(false);

  const breadcrumbs = useMemo(() => {
    const segments = location.pathname.split('/').filter(Boolean);
    if (segments.length === 0) {
      return [{ label: 'Overview', to: '/overview' }];
    }
    return segments.map((seg, idx) => ({
      label: seg.charAt(0).toUpperCase() + seg.slice(1),
      to: '/' + segments.slice(0, idx + 1).join('/'),
    }));
  }, [location.pathname]);

  const connClass =
    connectionState === 'connected'
      ? styles.connConnected
      : connectionState === 'reconnecting' || connectionState === 'connecting'
        ? styles.connReconnecting
        : connectionState === 'error'
          ? styles.connError
          : '';

  const connLabel =
    connectionState === 'connected'
      ? 'Connected'
      : connectionState === 'connecting'
        ? 'Connecting'
        : connectionState === 'reconnecting'
          ? 'Reconnecting'
          : connectionState === 'error'
            ? 'Disconnected'
            : token
              ? 'Ready'
              : 'Unauthenticated';

  const handleGlobalSearchSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!location.pathname.startsWith('/tasks')) {
      navigate('/tasks');
    }
  };

  return (
    <div className={styles.shell}>
      {mobileNavOpen && (
        <div
          className={styles.backdrop}
          aria-hidden="true"
          onClick={() => setMobileNavOpen(false)}
        />
      )}

      <aside
        className={`${styles.sidebar} ${mobileNavOpen ? styles.sidebarOpen : ''}`}
        aria-label="Primary sidebar"
      >
        <div className={styles.brandRow}>
          <div className={styles.brandTitle}>
            <span>FLOWPILOT</span>
            <span className={styles.brandBadge}>v1</span>
          </div>
          <button
            type="button"
            className={styles.mobileClose}
            aria-label="Close navigation menu"
            onClick={() => setMobileNavOpen(false)}
          >
            <X size={18} />
          </button>
        </div>

        <nav className={styles.navList} aria-label="Dashboard sections">
          {NAV_ITEMS.map(({ to, label, icon: Icon }) => (
            <NavLink
              key={to}
              to={to}
              onClick={() => setMobileNavOpen(false)}
              className={({ isActive }) =>
                `${styles.navLink} ${isActive ? styles.navLinkActive : ''}`
              }
            >
              <Icon size={17} />
              <span>{label}</span>
            </NavLink>
          ))}
        </nav>

        <div className={styles.sidebarFooter}>
          <div>Session auth: {token ? 'Bearer (in-memory)' : 'Not signed in'}</div>
        </div>
      </aside>

      <div className={styles.mainColumn}>
        <header className={styles.topbar}>
          <div className={styles.topbarLeft}>
            <button
              type="button"
              className={styles.mobileMenuBtn}
              aria-label="Open navigation menu"
              onClick={() => setMobileNavOpen(true)}
            >
              <Menu size={18} />
            </button>

            <nav className={styles.breadcrumbs} aria-label="Breadcrumb">
              <Link to="/overview">Dashboard</Link>
              {breadcrumbs.map((crumb, idx) => (
                <React.Fragment key={crumb.to}>
                  <ChevronRight size={14} aria-hidden="true" />
                  {idx === breadcrumbs.length - 1 ? (
                    <span className={styles.breadcrumbCurrent} aria-current="page">
                      {crumb.label}
                    </span>
                  ) : (
                    <Link to={crumb.to}>{crumb.label}</Link>
                  )}
                </React.Fragment>
              ))}
            </nav>
          </div>

          <div className={styles.topbarControls}>
            <select
              aria-label="Active project selector"
              className={styles.projectSelect}
              value={selectedProjectId}
              onChange={(e) => setSelectedProjectId(e.target.value)}
            >
              {projects.length === 0 ? (
                <option value="">No project loaded</option>
              ) : (
                projects.map((p) => (
                  <option key={p.projectId} value={p.projectId}>
                    {p.projectName} ({p.projectId})
                  </option>
                ))
              )}
            </select>

            <form className={styles.searchWrap} onSubmit={handleGlobalSearchSubmit} role="search">
              <Search size={15} className={styles.searchIcon} aria-hidden="true" />
              <input
                type="search"
                aria-label="Global search"
                placeholder="Search tasks or ID..."
                maxLength={200}
                className={styles.searchInput}
                value={globalSearch}
                onChange={(e) => setGlobalSearch(e.target.value)}
              />
            </form>

            <div className={`${styles.connectionPill} ${connClass}`} role="status">
              {connectionState === 'connected' ? <Wifi size={14} /> : <WifiOff size={14} />}
              <span className={styles.connectionText}>{connLabel}</span>
            </div>

            <div className={styles.popoverWrap}>
              <button
                type="button"
                className={styles.iconAction}
                aria-label="Notifications"
                aria-expanded={notifOpen}
                onClick={() => {
                  setNotifOpen((o) => !o);
                  setUserMenuOpen(false);
                }}
              >
                <Bell size={17} />
                {notifications.length > 0 && (
                  <span className={styles.notifBadge}>{notifications.length}</span>
                )}
              </button>

              {notifOpen && (
                <div className={styles.popover} role="dialog" aria-label="Notification center">
                  <div className={styles.popoverHeader}>
                    <span>Notifications ({notifications.length})</span>
                    {notifications.length > 0 && (
                      <button
                        type="button"
                        className={styles.popoverClearBtn}
                        onClick={clearNotifications}
                      >
                        Clear all
                      </button>
                    )}
                  </div>
                  <div className={styles.popoverList}>
                    {notifications.length === 0 ? (
                      <div className={styles.popoverItem}>No notifications for this session.</div>
                    ) : (
                      notifications.map((n) => (
                        <div key={n.id} className={styles.popoverItem}>
                          <strong>{n.title}</strong>
                          <div>{n.message}</div>
                        </div>
                      ))
                    )}
                  </div>
                </div>
              )}
            </div>

            <button
              type="button"
              className={styles.iconAction}
              aria-label={`Switch to ${theme === 'light' ? 'dark' : 'light'} theme`}
              onClick={toggleTheme}
            >
              {theme === 'light' ? <Moon size={17} /> : <Sun size={17} />}
            </button>

            <div className={styles.popoverWrap}>
              <button
                type="button"
                className={styles.operatorBtn}
                aria-label="Operator menu"
                aria-expanded={userMenuOpen}
                onClick={() => {
                  setUserMenuOpen((o) => !o);
                  setNotifOpen(false);
                }}
              >
                <User size={15} />
                <span>{operatorName}</span>
              </button>

              {userMenuOpen && (
                <div className={styles.popover} role="menu" aria-label="Operator actions">
                  <div className={styles.popoverHeader}>
                    <span>Session: {token ? 'Authenticated' : 'Signed out'}</span>
                  </div>
                  <button
                    type="button"
                    role="menuitem"
                    className={styles.menuBtn}
                    onClick={() => {
                      setUserMenuOpen(false);
                      navigate('/settings');
                    }}
                  >
                    Connection & Settings
                  </button>
                  {token && (
                    <button
                      type="button"
                      role="menuitem"
                      className={styles.menuBtn}
                      onClick={() => {
                        setUserMenuOpen(false);
                        signOut();
                      }}
                    >
                      Clear Session Token
                    </button>
                  )}
                </div>
              )}
            </div>
          </div>
        </header>

        <main className={styles.contentArea}>
          <Outlet />
        </main>
      </div>
    </div>
  );
};
