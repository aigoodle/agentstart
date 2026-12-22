import type { ExtraRequestOptions, HttpCore } from './core';

export type MemoryTier = 'SHORT_TERM' | 'LONG_TERM' | 'CONVERSATION';
export type MemoryView = 'ALL' | MemoryTier | 'REVIEW';
export type MemoryIssue = 'EMPTY_CONTENT' | 'NO_EXPIRY' | 'NO_APP' | 'NO_SOURCE' | 'SOURCE_NOT_FOUND';

export interface MemoryOwner {
  ownerId: string;
  conversations: number;
  updatedAt: string | null;
}

export interface MemoryEntry {
  id: string;
  tier: MemoryTier;
  role: string;
  content: string;
  appId?: string | null;
  conversationId?: string | null;
  factKey?: string | null;
  importance?: number | null;
  accessCount?: number | null;
  lastAccessedAt?: string | null;
  createdAt?: string | null;
  updatedAt: string | null;
  expiresAt?: string | null;
  notebook?: string | null;
  issue?: MemoryIssue | null;
}

export interface MemoryOwnerQuery {
  keyword?: string;
  page: number;
  pageSize: number;
}

export interface MemoryQuery extends MemoryOwnerQuery {
  ownerId: string;
  view: MemoryView;
  conversationId?: string;
  appId?: string;
}

export interface MemoryResults {
  records: MemoryEntry[];
  total: number;
  counts: Record<MemoryView, number>;
  workspaceIncomplete: boolean;
}

export interface MemoryNamespace {
  owners(query: MemoryOwnerQuery, options?: ExtraRequestOptions): Promise<{ records: MemoryOwner[]; total: number }>;
  search(query: MemoryQuery, options?: ExtraRequestOptions): Promise<MemoryResults>;
}

export function createMemoryNamespace(core: HttpCore): MemoryNamespace {
  return {
    owners: (query, options) => core.request('/memories/owners', { method: 'POST', body: JSON.stringify(query) }, options),
    search: (query, options) => core.request('/memories/search', { method: 'POST', body: JSON.stringify(query) }, options),
  };
}
