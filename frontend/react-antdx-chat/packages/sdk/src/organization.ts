import { createContext, useContext, useSyncExternalStore } from 'react';

export interface Member {
  id: string;
  tenantId: string;
  displayName: string;
  avatarUrl?: string;
  roleIds: string[];
  departmentIds: string[];
  primaryDepartmentId?: string;
  publicChat?: boolean;
  status: string;
}

export interface Department { id: string; name: string; parentId?: string; leaderUserId?: string }
export interface MemberPage { items: Member[]; total: number; page: number; size: number }

export interface ConversationInput {
  type: 'DIRECT' | 'GROUP' | 'AGENT';
  name?: string;
  memberIds: string[];
  agentUserId?: string;
}
export interface Conversation extends ConversationInput {
  id: string;
  ownerId: string;
  lastSeq: number;
  readSeq: number;
  unread: number;
  lastMessage?: string;
  updatedAt: string;
}
export interface MessageInput {
  text: string;
  replyToId?: string;
  mentionIds?: string[];
  agentUserId?: string;
}
export interface Message extends MessageInput {
  id: string;
  conversationId: string;
  seq: number;
  senderId: string;
  senderName: string;
  senderType: 'USER' | 'AGENT' | 'SYSTEM';
  createdAt: string;
  workItemId?: string;
  workStatus?: WorkStatus;
}

export type ExecutionMode = 'HUMAN_ONLY' | 'DRAFT_CONFIRM' | 'AUTO_LIMITED';
export interface AgentSettings {
  appId: string;
  mode: ExecutionMode;
  paused: boolean;
  publicChat: boolean;
  allowCalculator: boolean;
  taskTypes: string[];
  skills: string[];
}
export interface PersonalAgent extends AgentSettings {
  version: number;
  versionId?: string;
  apps: { id: string; name: string; versionId: string }[];
  evidence: { skill: string; source: string; contribution: string; createdAt: string | number }[];
  bindingSource: 'PERSONAL' | 'CHANNEL' | 'NONE';
}
export interface Assignment {
  mode: 'USER' | 'DEPARTMENT_LEADER' | 'ROLE' | 'SMART';
  userId?: string;
  departmentId?: string;
  roleId?: string;
  skills?: string[];
  useLlm?: boolean;
}
export interface PreviewInput { title: string; taskType: string; description: string; assignment: Assignment }
export interface AssignmentPreview {
  candidates: { userId: string; name: string; reasons: string[] }[];
  recommendedUserId?: string | null;
  source: 'RULE' | 'LLM' | 'NONE';
  llmStatus: 'OFF' | 'UNAVAILABLE' | 'APPLIED' | 'ABSTAIN';
}
export interface WorkInput extends PreviewInput {
  conversationId?: string;
  messageId?: string;
  execution: { mode: ExecutionMode };
  timeoutSeconds?: number;
  remindAfterSeconds?: number;
  escalateAfterSeconds?: number;
  parentId?: string;
}
export type WorkStatus = 'UNASSIGNED' | 'ASSIGNED' | 'IN_PROGRESS' | 'WAITING_REVIEW' | 'NEEDS_ATTENTION'
  | 'COMPLETED' | 'REJECTED' | 'CANCELLED' | 'EXPIRED';
export type WorkAction = 'CLAIM' | 'TAKEOVER' | 'SUBMIT' | 'CONFIRM' | 'RETURN' | 'REJECT'
  | 'REASSIGN' | 'CANCEL' | 'RETRY' | 'ACCEPT';
export interface WorkEvent { id: string; action: string; actorId: string; actorName?: string; text: string; createdAt: string }
export interface WorkItem {
  id: string;
  title: string;
  description: string;
  taskType: string;
  conversationId?: string;
  messageId?: string;
  parentId?: string;
  assigneeUserId?: string;
  requesterUserId: string;
  assigneeName?: string;
  requesterName: string;
  runId?: string;
  nodeId?: string;
  agentRunId?: string;
  status: WorkStatus;
  executionMode: ExecutionMode;
  version: number;
  assignmentRevision: number;
  createdAt: string;
  updatedAt: string;
  dueAt?: string;
  acceptedAt?: string;
  allowedActions: string[];
  draft?: string;
  result?: Record<string, unknown>;
  resultSchema?: Record<string, unknown>;
  events?: WorkEvent[];
}
export interface WorkVersion { expectedVersion: number; assignmentRevision: number }
export interface WorkDecision extends WorkVersion {
  action: WorkAction;
  assigneeUserId?: string;
  reason?: string;
  result?: Record<string, unknown>;
}

export interface FlowChoice { appId: string; name: string; workflowId: string }
export interface FlowReceipt {
  status: 'RUNNING' | 'WAITING' | 'SUCCEEDED' | 'FAILED' | 'UNCERTAIN';
  runId?: string;
  workItemId?: string;
}

export interface OrganizationSnapshot {
  revision: number;
  unread: number;
  pending: number;
  status: 'connecting' | 'live' | 'polling' | 'unavailable';
  error?: string;
}
export interface OrganizationService {
  /** Ephemeral key, changed on every authenticated session switch. */
  sessionKey: string;
  subscribe(listener: () => void): () => void;
  snapshot(): OrganizationSnapshot;
  refresh(): void;
  flows(signal?: AbortSignal): Promise<FlowChoice[]>;
  launch(appId: string, input: { conversationId: string; messageId: string; workflowId: string }, clientRequestId: string): Promise<FlowReceipt>;
  me(signal?: AbortSignal): Promise<Member>;
  members(query: string, page: number, signal?: AbortSignal): Promise<MemberPage>;
  departments(parentId: string, signal?: AbortSignal): Promise<Department[]>;
  agent(signal?: AbortSignal): Promise<PersonalAgent>;
  updateAgent(input: AgentSettings & { expectedVersion: number }): Promise<PersonalAgent>;
  suggestions(): Promise<{ skills: string[] }>;
  preview(input: PreviewInput): Promise<AssignmentPreview>;
  conversations(signal?: AbortSignal): Promise<Conversation[]>;
  open(input: ConversationInput, clientRequestId: string): Promise<Conversation>;
  setMembers(id: string, memberIds: string[]): Promise<Conversation>;
  leave(id: string): Promise<boolean>;
  messages(id: string, query: { before?: number; after?: number }, signal?: AbortSignal): Promise<Message[]>;
  send(id: string, input: MessageInput, clientMessageId: string): Promise<Message>;
  markRead(id: string, seq: number): Promise<boolean>;
  listWork(view: 'all' | 'inbox' | 'mine' | 'closed', signal?: AbortSignal): Promise<WorkItem[]>;
  work(id: string, signal?: AbortSignal): Promise<WorkItem>;
  createWork(input: WorkInput, clientRequestId: string): Promise<WorkItem>;
  draft(id: string, input: WorkVersion & { draft: string }): Promise<WorkItem>;
  decide(id: string, input: WorkDecision, clientRequestId: string): Promise<WorkItem>;
}

export const OrganizationContext = createContext<OrganizationService | null>(null);
export function useOrganization() {
  const service = useContext(OrganizationContext);
  if (!service) throw new Error('智能组织服务未装配');
  return service;
}

const idle: OrganizationSnapshot = { revision: 0, unread: 0, pending: 0, status: 'connecting' };
const noSubscription = () => () => {};
const noSnapshot = () => idle;
/** The workbench shell also supports installations without the organization feature. */
export function useOrganizationSummary() {
  const service = useContext(OrganizationContext);
  return useSyncExternalStore(service?.subscribe ?? noSubscription, service?.snapshot ?? noSnapshot);
}
