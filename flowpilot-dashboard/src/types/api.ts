export type ExecutionMode = 'MANUAL' | 'AUTOMATIC' | 'HYBRID';
export type Priority = 'CRITICAL' | 'HIGH' | 'MEDIUM' | 'LOW';
export type TaskStatus =
  | 'PENDING'
  | 'READY'
  | 'WAITING_FOR_APPROVAL'
  | 'SUBMITTED'
  | 'RUNNING'
  | 'VERIFYING'
  | 'COMPLETED'
  | 'FAILED'
  | 'RETRYING'
  | 'PAUSED_FOR_INTERVENTION'
  | 'PAUSED'
  | 'STOPPED'
  | 'SKIPPED';

export type DashboardSseEventType =
  | 'RUN_STARTED'
  | 'RUN_PAUSED'
  | 'RUN_RESUMED'
  | 'RUN_COMPLETED'
  | 'RUN_STOPPED'
  | 'RUN_FAILED'
  | 'TASK_TRANSITIONED'
  | 'TASK_SKIPPED'
  | 'APPROVAL_REQUESTED'
  | 'APPROVAL_DECIDED'
  | 'ATTEMPT_STARTED'
  | 'ATTEMPT_FINISHED'
  | 'VERIFICATION_COMPLETED'
  | 'TASK_TIMED_OUT'
  | 'RETRY_SCHEDULED'
  | 'LOG_LINE'
  | 'HEARTBEAT';

export interface ProjectSummary {
  projectId: string;
  projectName: string;
  version: string;
  defaultWorkflow: string;
  executionMode: ExecutionMode;
  preferredAdapter: string;
  latestRunId: string | null;
  latestRunStatus: string | null;
  totalTasks: number;
  completedTasks: number;
  pendingTasks: number;
  runningTasks: number;
  failedTasks: number;
  completionPercentage: number;
}

export interface WorkspacePathsDto {
  docsDir: string;
  tasksDir: string;
  workflowsDir: string;
  skillsDir: string;
  rulesDir: string;
  templatesDir: string;
  databaseFile: string;
  logsDir: string;
}

export interface ProjectDetail {
  summary: ProjectSummary;
  language: string;
  javaVersion: string;
  buildTool: string;
  paths: WorkspacePathsDto;
  fallbackAdapters: string[];
  allowExperimentalAdapters: boolean;
  sandboxEnabled: boolean;
  maxPromptTokens: number;
  taskTimeoutSeconds: number;
  maxRetries: number;
  activeRules: string[];
  requireIndependentVerification: boolean;
  commandAllowlistPrefixes: string[];
  commandDenylistPatterns: string[];
}

export interface UpdateProjectSettingsRequest {
  defaultWorkflow?: string;
  executionMode?: ExecutionMode;
  preferredAdapter?: string;
  fallbackAdapters?: string[];
  allowExperimentalAdapters?: boolean;
  sandboxEnabled?: boolean;
  maxPromptTokens?: number;
  taskTimeoutSeconds?: number;
  maxRetries?: number;
  requireIndependentVerification?: boolean;
  commandAllowlistPrefixes?: string[];
  commandDenylistPatterns?: string[];
}

export interface TaskSummary {
  taskId: string;
  title: string;
  phase: string;
  priority: Priority;
  executionMode: ExecutionMode;
  status: TaskStatus;
  dependencies: string[];
  eligible: boolean;
  attemptCount: number;
  maxRetries: number;
  lastError: string | null;
  updatedAt: string | null;
}

export interface CheckResultDto {
  checkName: string;
  passed: boolean;
  details: string;
  durationMillis: number;
}

export interface VerificationReportDto {
  taskId: string;
  attemptNumber: number;
  passed: boolean;
  checks: CheckResultDto[];
  verifiedAt: string;
}

export interface AttemptSummary {
  attemptId: string;
  attemptNumber: number;
  adapterId: string;
  promptHash: string;
  promptPreview: string | null;
  agentStatus: string | null;
  tokenTotal: number;
  startedAt: string;
  finishedAt: string | null;
}

export interface TaskDetail {
  summary: TaskSummary;
  objective: string;
  timeoutSeconds: number;
  expectedFiles: string[];
  acceptanceCriteria: string[];
  verificationCommands: string[];
  dependents: string[];
  attempts: AttemptSummary[];
  verificationReports: VerificationReportDto[];
}

export interface WorkflowSummary {
  workflowId: string;
  workflowName: string;
  relativePath: string;
  version: string | null;
  description: string | null;
  approvalMode: string;
  maxRetries: number;
  defaultTaskTimeoutSeconds: number;
}

export interface TaskDagNode {
  taskId: string;
  title: string;
  phase: string;
  priority: Priority;
  executionMode: ExecutionMode;
  status: TaskStatus;
  eligible: boolean;
  attemptCount: number;
  maxRetries: number;
  lastError: string | null;
  dependencies: string[];
  dependents: string[];
}

export interface TaskDagEdge {
  fromTaskId: string;
  toTaskId: string;
}

export interface TaskDag {
  runId: string | null;
  topologicalOrder: string[];
  nextEligibleTaskId: string | null;
  nodes: TaskDagNode[];
  edges: TaskDagEdge[];
  snapshotAt: string;
}

export interface WorkflowCatalog {
  projectId: string;
  workflows: WorkflowSummary[];
  baselineDag: TaskDag;
}

export interface RunSummary {
  runId: string;
  projectId: string;
  workflowId: string;
  executionMode: ExecutionMode;
  status: string;
  currentTaskId: string | null;
  leaseOwner: string | null;
  leaseExpiresAt: string | null;
  startedAt: string;
  updatedAt: string;
  completedAt: string | null;
  totalTasks: number;
  completedTasks: number;
  failedTasks: number;
  skippedTasks: number;
  pausedOrWaitingTasks: number;
}

export interface TaskStatusSnapshot {
  taskId: string;
  phase: string;
  status: TaskStatus;
  attemptCount: number;
  maxRetries: number;
  lastError: string | null;
  updatedAt: string;
  attempts: AttemptSummary[];
}

export interface ApprovalDecisionDto {
  approvalId: string;
  taskId: string;
  decision: string;
  decidedBy: string;
  comment: string | null;
  decidedAt: string;
}

export interface AuditEventDto {
  eventId: number | null;
  taskId: string | null;
  eventType: string;
  payloadJson: string;
  createdAt: string;
}

export interface RunDetail {
  run: RunSummary;
  tasks: TaskStatusSnapshot[];
  verificationReports: VerificationReportDto[];
  approvals: ApprovalDecisionDto[];
  auditEvents: AuditEventDto[];
  totalTokens: number;
  snapshotAt: string;
}

export interface ExecutionLogEntry {
  sequence: number;
  source: 'AUDIT_EVENT' | 'EXECUTION_EVENT' | 'WORKER_LOG';
  level: 'INFO' | 'WARN' | 'ERROR';
  taskId: string | null;
  eventType: string | null;
  message: string;
  timestamp: string;
}

export interface ExecutionLogsPage {
  executionId: string;
  entries: ExecutionLogEntry[];
  nextSequence: number;
}

export interface StartExecutionRequest {
  projectId: string;
  workflowPath?: string | null;
  executionMode?: ExecutionMode | null;
  adapterId?: string | null;
  fromTaskId?: string | null;
  ownerId: string;
  nonInteractive?: boolean;
}

export interface ResumeRequest {
  ownerId: string;
  forceClaim?: boolean;
  resetRetries?: boolean;
  remediationNote?: string | null;
}

export interface ControlActionResult {
  runId: string;
  action: 'START' | 'PAUSE' | 'RESUME' | 'CANCEL';
  accepted: boolean;
  resultingStatus: string;
  message: string;
  executedAt: string;
}

export interface PendingApprovalItem {
  approvalId: string;
  executionId: string;
  projectId: string;
  taskId: string;
  taskTitle: string;
  phase: string;
  executionMode: ExecutionMode;
  reason: string;
  requestedAction: 'APPROVE_OR_REJECT_TASK';
  promptPreview: string | null;
  requestedAt: string;
}

export interface ApprovalQueue {
  pendingApprovals: PendingApprovalItem[];
  history: ApprovalDecisionDto[];
}

export interface ApprovalDecisionInput {
  decidedBy: string;
  comment?: string | null;
}

export interface ApprovalActionResult {
  approvalId: string;
  runId: string;
  taskId: string;
  decision: string;
  decidedBy: string;
  comment: string | null;
  decidedAt: string;
}

export interface AdapterCapabilitiesDto {
  supportsStreaming: boolean;
  supportsCancellation: boolean;
  supportsSandbox: boolean;
  supportsSessionResume: boolean;
  maxPromptChars: number;
}

export interface AgentAdapterStatus {
  adapterId: string;
  adapterType: 'CLI' | 'PYTHON_IPC' | 'IDE_EXPERIMENTAL' | 'MOCK';
  experimental: boolean;
  enabled: boolean;
  healthy: boolean;
  healthSummary: string;
  capabilities: AdapterCapabilitiesDto;
  lastRunId: string | null;
  lastTaskId: string | null;
  lastAgentStatus: string | null;
  lastFinishedAt: string | null;
}

export interface DashboardSseEvent {
  eventId: string;
  eventType: DashboardSseEventType;
  projectId: string | null;
  runId: string | null;
  taskId: string | null;
  fromStatus: string | null;
  toStatus: string | null;
  message: string;
  occurredAt: string;
}

export interface ErrorResponse {
  errorCode: string;
  message: string;
  path?: string | null;
  details?: string[];
  timestamp: string;
}
