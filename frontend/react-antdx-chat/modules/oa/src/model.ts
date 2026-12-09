import type { OaItem, OaSnapshot, OaView } from './types';
export const statusLabels = { pending: '待处理', processing: '审批中', completed: '已完成', returned: '已退回', unread: '待阅', read: '已阅' };
export const categoryLabels = { expense: '费用报销', leave: '休假申请', purchase: '采购申请', travel: '出差申请', notice: '办公通知', attendance: '考勤补卡' };
export const viewLabels: Record<OaView, string> = { overview: '办公概览', pending: '待我处理', applications: '我发起的', copied: '抄送我的', calendar: '我的日程', services: '常用服务' };
export function shanghaiDay(value: string | Date) {
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit' }).format(new Date(value));
}
export function formatTime(value: string) {
  return new Intl.DateTimeFormat('zh-CN', { timeZone: 'Asia/Shanghai', hour: '2-digit', minute: '2-digit', hour12: false }).format(new Date(value));
}
export function formatDate(value: string) {
  return new Intl.DateTimeFormat('zh-CN', { timeZone: 'Asia/Shanghai', month: 'numeric', day: 'numeric' }).format(new Date(value));
}
export function isActionable(item: OaItem) { return item.relation === 'pending' && item.status === 'pending'; }
export function isDueSoon(item: OaItem, now: Date) {
  return isActionable(item) && !!item.dueAt && new Date(item.dueAt).getTime() <= now.getTime() + 24 * 3600_000;
}
export function selectItems(items: OaItem[], view: OaView, query = '', category = 'all') {
  const q = query.trim().toLocaleLowerCase();
  return items.filter(item => (view === 'overview' ? item.relation === 'pending' : item.relation === view)
    && (category === 'all' || item.category === category)
    && (!q || [item.title, item.id, item.initiator, item.node, categoryLabels[item.category]].some(text => text.toLocaleLowerCase().includes(q))))
    .sort((a, b) => (isActionable(a) ? 0 : 1) - (isActionable(b) ? 0 : 1)
      || (a.dueAt ? new Date(a.dueAt).getTime() : Infinity) - (b.dueAt ? new Date(b.dueAt).getTime() : Infinity)
      || new Date(b.updatedAt).getTime() - new Date(a.updatedAt).getTime());
}
/** No executable schemes or untrusted relative/protocol-relative links. Hosts allowlist OA origins on the server. */
export function safeSourceUrl(value?: string) {
  if (!value) return undefined;
  try { const url = new URL(value); return url.protocol === 'https:' || url.protocol === 'http:' ? url.href : undefined; } catch { return undefined; }
}
export interface OaAnswer { title: string; text: string; items: OaItem[]; events: OaSnapshot['events']; }
/** Transparent, local summary of the loaded personal snapshot; no model call or persistence. */
export function summarizeOffice(snapshot: OaSnapshot, question: string, now: Date): OaAnswer {
  const q = question.trim();
  const todayEvents = snapshot.events.filter(event => shanghaiDay(event.startAt) === shanghaiDay(now));
  if (/审批|同意|驳回|撤回|提交/.test(q) && /帮我|直接|执行|全部/.test(q) && !/查询|查看|进度|哪些|多少/.test(q))
    return { title: '请在 OA 中办理', text: '这里提供个人事项查询与整理。请打开具体事项，前往 OA 核对内容并办理。', items: [], events: [] };
  if (/报销|申请|进度/.test(q)) {
    const items = snapshot.items.filter(item => item.relation === 'applications' && (!/报销/.test(q) || item.category === 'expense'));
    return { title: /报销/.test(q) ? '我的报销进度' : '我的申请进度', text: items.length ? `找到 ${items.length} 项个人申请，当前节点如下。` : '当前快照没有匹配的个人申请。', items, events: [] };
  }
  if (/日程|会议/.test(q)) return { title: '今天的日程', text: todayEvents.length ? `今天有 ${todayEvents.length} 项安排，请为会议和事项处理预留时间。` : '今天暂无日程安排。', items: [], events: todayEvents };
  if (/今天|待办|处理|安排|到期/.test(q)) {
    const items = selectItems(snapshot.items.filter(isActionable), 'pending');
    const urgent = items.filter(item => isDueSoon(item, now));
    return { title: '今日办公简报', text: `有 ${items.length} 项待处理，其中 ${urgent.length} 项已到期或将在 24 小时内到期。建议先处理临近截止事项，再预留时间参加今天的 ${todayEvents.length} 项日程。`, items, events: todayEvents };
  }
  return { title: '可以这样查询', text: '支持整理个人待办、查看申请或报销进度、查询今天的日程。试试“今天有哪些需要我处理的事？”', items: [], events: [] };
}
