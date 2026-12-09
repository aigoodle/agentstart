import type { OaSnapshot } from './types';
type RecordValue = Record<string, unknown>;
const record = (value: unknown): value is RecordValue => !!value && typeof value === 'object' && !Array.isArray(value);
const text = (value: unknown): value is string => typeof value === 'string' && value.length > 0;
const date = (value: unknown): value is string => text(value) && Number.isFinite(Date.parse(value));
const categories = ['expense', 'leave', 'purchase', 'travel', 'notice', 'attendance'];
const statuses = ['pending', 'processing', 'completed', 'returned', 'unread', 'read'];
const optionalUrl = (value: RecordValue) => value.sourceUrl === undefined || typeof value.sourceUrl === 'string';
function uniqueRecords(value: unknown, validate: (row: RecordValue) => boolean) {
  if (!Array.isArray(value)) return false;
  const ids = new Set<string>();
  return value.every(row => {
    if (!record(row) || !text(row.id) || ids.has(row.id) || !validate(row)) return false;
    ids.add(row.id); return true;
  });
}
export function validateLiveSnapshot(value: unknown): asserts value is OaSnapshot {
  if (!record(value) || value.mode !== 'live' || !text(value.sourceName) || !date(value.fetchedAt)
    || !uniqueRecords(value.items, row => ['title', 'initiator', 'department', 'node', 'summary'].every(key => text(row[key]))
      && categories.includes(String(row.category)) && ['pending', 'applications', 'copied'].includes(String(row.relation))
      && statuses.includes(String(row.status)) && date(row.updatedAt) && (row.dueAt === undefined || date(row.dueAt)) && optionalUrl(row))
    || !uniqueRecords(value.events, row => text(row.title) && text(row.location) && date(row.startAt) && date(row.endAt)
      && Date.parse(row.endAt) >= Date.parse(row.startAt) && ['meeting', 'focus', 'deadline'].includes(String(row.kind)) && optionalUrl(row))
    || !uniqueRecords(value.shortcuts, row => text(row.label) && text(row.description) && categories.includes(String(row.category)) && optionalUrl(row))) {
    throw new Error('OA 返回的数据格式不正确，请联系管理员。');
  }
}
