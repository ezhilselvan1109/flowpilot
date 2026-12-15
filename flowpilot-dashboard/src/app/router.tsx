import React from 'react';
import { Navigate, Route, Routes } from 'react-router-dom';
import { AppShell } from '../components/layout/AppShell';
import { AgentsPage } from '../features/agents/AgentsPage';
import { ApprovalsPage } from '../features/approvals/ApprovalsPage';
import { ExecutionsPage } from '../features/executions/ExecutionsPage';
import { OverviewPage } from '../features/overview/OverviewPage';
import { ProjectsPage } from '../features/projects/ProjectsPage';
import { SettingsPage } from '../features/settings/SettingsPage';
import { TasksPage } from '../features/tasks/TasksPage';
import { WorkflowsPage } from '../features/workflows/WorkflowsPage';

export const AppRoutes: React.FC = () => (
  <Routes>
    <Route element={<AppShell />}>
      <Route path="/" element={<Navigate to="/overview" replace />} />
      <Route path="/overview" element={<OverviewPage />} />
      <Route path="/projects" element={<ProjectsPage />} />
      <Route path="/projects/:projectId" element={<ProjectsPage />} />
      <Route path="/tasks" element={<TasksPage />} />
      <Route path="/tasks/:taskId" element={<TasksPage />} />
      <Route path="/workflows" element={<WorkflowsPage />} />
      <Route path="/executions" element={<ExecutionsPage />} />
      <Route path="/executions/:executionId" element={<ExecutionsPage />} />
      <Route path="/approvals" element={<ApprovalsPage />} />
      <Route path="/agents" element={<AgentsPage />} />
      <Route path="/settings" element={<SettingsPage />} />
      <Route path="*" element={<Navigate to="/overview" replace />} />
    </Route>
  </Routes>
);
