import type { Conversation, Department, ExecutionMode, Member, Message, OrganizationService, WorkAction, WorkItem, WorkStatus } from '@agentstart/sdk/organization';

export const statuses: Record<WorkStatus, string> = {
  UNASSIGNED: '待分配', ASSIGNED: '待接单', IN_PROGRESS: '处理中', WAITING_REVIEW: '待确认',
  NEEDS_ATTENTION: '需介入', COMPLETED: '已完成', REJECTED: '已拒绝', CANCELLED: '已取消', EXPIRED: '已过期',
};
export const executionModes: Record<ExecutionMode, string> = {
  HUMAN_ONLY: '本人处理', DRAFT_CONFIRM: '智能体拟稿，本人确认', AUTO_LIMITED: '限授权范围自动完成',
};
export const actions: Record<WorkAction, string> = {
  CLAIM: '接单', TAKEOVER: '本人接管', SUBMIT: '提交结果', CONFIRM: '确认方案', RETURN: '退回补证',
  REJECT: '拒绝任务', REASSIGN: '改派', CANCEL: '取消任务', RETRY: '重新执行', ACCEPT: '验收通过',
};
export const filters = { inbox: '待我处理', agent: '智能体处理中', mine: '我发起的', closed: '已结束', all: '全部' };
export function closed(work: WorkItem) {
  return ['COMPLETED', 'REJECTED', 'CANCELLED', 'EXPIRED'].includes(work.status);
}
export function inView(task: WorkItem, view: string, me: string) {
  const assigned = task.assigneeUserId === me;
  if (view === 'closed') return closed(task);
  if (view === 'mine') return task.requesterUserId === me;
  if (view === 'agent') return assigned && task.executionMode !== 'HUMAN_ONLY' &&
    ['ASSIGNED', 'IN_PROGRESS'].includes(task.status) && task.allowedActions?.includes('TAKEOVER');
  if (view === 'inbox') return !closed(task) && (assigned || !task.assigneeUserId || task.requesterUserId !== me);
  return true;
}
export function formatDate(time?: string | number, short = false) {
  if (!time || !Number.isFinite(new Date(time).getTime())) return '';
  const date = new Date(time);
  const today = date.toDateString() === new Date().toDateString();
  if (short && !today) return date.toLocaleDateString('zh-CN', { month: 'numeric', day: 'numeric' });
  const clock = date.toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' });
  return today && short ? clock : date.toLocaleDateString('zh-CN') + ' ' + clock;
}
export function memberName(id: string | undefined, members: Member[], fallback = '未分配') {
  return members.find(m => m.id === id)?.displayName || id || fallback;
}
export function roomName(room: Conversation, me: string, members: Member[]) {
  if (room.type === 'GROUP') return room.name || '工作群';
  const id = room.type === 'AGENT' ? room.agentUserId : room.memberIds.find(id => id !== me);
  return id ? memberName(id, members) + (room.type === 'AGENT' ? '的智能体' : '') : room.name || '单聊';
}

export async function directory(api: OrganizationService, signal: AbortSignal) {
  const result: Member[] = [];
  for (let page = 1; ; page++) {
    const batch = await api.members('', page, signal);
    result.push(...batch.items);
    if (batch.page * batch.size >= batch.total || !batch.size) break;
  }
  return result;
}
export async function departments(api: OrganizationService, signal: AbortSignal) {
  const seen = new Map<string, Department>();
  const queue = [''];
  for (const parent of queue) {
    const list = await api.departments(parent, signal);
    for (const item of list) {
      if (!item.id || seen.has(item.id)) continue;
      seen.set(item.id, item);
      queue.push(item.id);
    }
  }
  return [...seen.values()];
}
export function departmentPath(id: string, all: Department[]) {
  const names: string[] = [];
  const seen = new Set<string>();
  let current = all.find(item => item.id === id);
  while (current && !seen.has(current.id)) {
    names.unshift(current.name);
    seen.add(current.id);
    const parent = current.parentId;
    current = all.find(item => item.id === parent);
  }
  return names.join(' / ') || id;
}

/** Messages are durable server facts. The push feed contains only invalidations. */
export function mergeMessages(items: Message[], incoming: Message[]) {
  const byId = new Map([...items, ...incoming].map(message => [message.id, message]));
  return [...byId.values()].sort((a, b) => a.seq - b.seq);
}
export async function catchUp(api: OrganizationService, id: string, after: number | undefined, last: number, signal: AbortSignal) {
  let cursor = after;
  const result: Message[] = [];
  do {
    const list = await api.messages(id, { after: cursor }, signal);
    const end = list.at(-1)?.seq;
    if (!end || (cursor != null && end <= cursor)) break;
    result.push(...list);
    cursor = end;
  } while (cursor < last);
  return result;
}
/** Agent drafts can be plain text even when the workflow expects {text: string}. */
export function deliveryDraft(task: WorkItem) {
  const draft = task.draft || '';
  const properties = task.resultSchema?.properties as Record<string, { type?: string }> | undefined;
  if (!draft || properties?.text?.type !== 'string' || draft.trimStart().startsWith('{')) return draft;
  return JSON.stringify({ text: draft });
}

export function taskDescription(description: string, workflow: boolean) {
  if (workflow) {
    try {
      const inputs = JSON.parse(description);
      if (typeof inputs?.description === 'string' && Object.keys(inputs).every(key => ['description', 'sourceTask'].includes(key))) {
        return { text: inputs.description as string, sourceId: typeof inputs.sourceTask === 'string' ? inputs.sourceTask as string : undefined };
      }
    } catch { /* A workflow may also supply plain text. */ }
  }
  return { text: description };
}

export function resultText(task: WorkItem) {
  if (!task.result) return '';
  return formatDelivery(JSON.stringify(task.result), task.resultSchema);
}
export function formatDelivery(text: string, schema?: Record<string, unknown>) {
  try {
    const result = JSON.parse(text);
    if (result && Object.keys(result).length === 1 && typeof result.text === 'string') return result.text;
    return schema ? JSON.stringify(result, null, 2) : text;
  } catch { return text; }
}
export function parseResult(text: string, schema?: Record<string, unknown>) {
  if (!text.trim()) throw new Error('请填写处理结果。');
  if (!schema || !Object.keys(schema).length) return { text: text.trim() };
  let value;
  try { value = JSON.parse(text); } catch { throw new Error('处理结果需要使用有效的 JSON 对象。'); }
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw new Error('请填写 JSON 对象。');
  if (Array.isArray(schema.required)) {
    const missing = schema.required.filter(name => !Object.hasOwn(value, name) || value[name] == null || value[name] === '');
    if (missing.length) throw new Error('请补齐必填字段 ' + missing.join('、'));
  }
  return value as Record<string, unknown>;
}
