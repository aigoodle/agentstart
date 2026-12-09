export type OaCategory = 'expense' | 'leave' | 'purchase' | 'travel' | 'notice' | 'attendance';
export type OaRelation = 'pending' | 'applications' | 'copied';
export type OaStatus = 'pending' | 'processing' | 'completed' | 'returned' | 'unread' | 'read';
export type OaView = 'overview' | OaRelation | 'calendar' | 'services';
/** Only a personal summary. Full forms, attachments and approval history remain in OA. */
export interface OaItem {
  id: string;
  title: string;
  category: OaCategory;
  relation: OaRelation;
  status: OaStatus;
  initiator: string;
  department: string;
  node: string;
  summary: string;
  updatedAt: string;
  dueAt?: string;
  sourceUrl?: string;
}
export interface OaEvent {
  id: string;
  title: string;
  startAt: string;
  endAt: string;
  location: string;
  kind: 'meeting' | 'focus' | 'deadline';
  sourceUrl?: string;
}
export interface OaShortcut {
  id: string;
  label: string;
  description: string;
  category: OaCategory;
  sourceUrl?: string;
}
export interface OaSnapshot {
  mode: 'demo' | 'live';
  sourceName: string;
  fetchedAt: string;
  items: OaItem[];
  events: OaEvent[];
  shortcuts: OaShortcut[];
}
/** Implemented by the host; the server derives employee/tenant from its authenticated session. */
export interface OaService {
  load(signal?: AbortSignal): Promise<OaSnapshot>;
}
