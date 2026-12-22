import type { MemoryEntry, MemoryOwnerQuery, MemoryQuery, MemoryResults, MemoryView } from 'vue-agent-start/memory-hub'

const now = Date.now()
const at = (minutesAgo: number) => new Date(now - minutesAgo * 60000).toISOString()
const entries = new Map<string, MemoryEntry[]>()
function conversation(owner: string, appId: string, conversationId: string, minutesAgo: number,
  question: string, answer: string, fact?: string, transcriptOnly = false) {
  const rows = entries.get(owner) ?? []
  entries.set(owner, rows)
  const base = { appId, conversationId }
  for (const [role, content, minutes] of [['USER', question, minutesAgo + 1], ['ASSISTANT', answer, minutesAgo]] as const) {
    const message = { ...base, content, role, createdAt: at(minutes), updatedAt: at(minutes) }
    rows.push({ ...message, id: 'msg-' + rows.length, tier: 'CONVERSATION' })
    if (!transcriptOnly) rows.push({ ...message, id: 'short-' + rows.length, tier: 'SHORT_TERM',
      expiresAt: at(minutes - 10080), importance: 0.5, accessCount: 0 })
  }
  if (fact) rows.push({ ...base, id: 'fact-' + rows.length, content: fact, tier: 'LONG_TERM', role: 'FACT',
    createdAt: at(minutesAgo), updatedAt: at(minutesAgo - 1), importance: 0.9, accessCount: 2, lastAccessedAt: at(1) })
}

conversation('lin.xia', 'travel-assistant', 'trip-2026-1208', 5,
  '我出差一般坐高铁，习惯选靠窗的位置。下周二去杭州，帮我记一下。',
  '记下了，之后安排高铁出行时会优先考虑靠窗的座位。', '用户出差偏好高铁，选座时优先考虑靠窗位置。')
conversation('lin.xia', 'office-assistant', 'weekly-248', 85,
  '以后周报请用中文，先写本周结论，再按项目列出进度和风险。',
  '好的，我会按结论、项目进度和风险的顺序整理中文周报。', '周报使用中文，先写结论，随后按项目列出进度与风险。')
conversation('lin.xia', 'travel-assistant', 'trip-2026-1202', 9110,
  '去苏州的行程安排在下午。', '好的，已将下午作为出发时段。')
entries.get('lin.xia')!.push({ id: 'fact-legacy', appId: 'office-assistant', content: '用户希望会议纪要附带行动项及负责人。',
  tier: 'LONG_TERM', role: 'FACT', updatedAt: at(35), issue: 'NO_SOURCE', importance: 0.8, accessCount: 0 })
conversation('chen.yu', 'design-helper', 'design-182', 22, '请用深蓝色作为封面主色。', '封面将采用深蓝色。', undefined, true)
entries.get('chen.yu')!.push({ id: 'sdk-note', appId: 'design-helper', tier: 'LONG_TERM', role: 'SUMMARY',
  content: '用户偏好深蓝色封面。', updatedAt: at(20), notebook: 'MEMORY.md' })
conversation('zhou.ming', 'dev-helper', 'dev-301', 49, '代码示例请使用 Java 21。', '好的，示例会使用 Java 21。', '常用 Java 21。')
conversation('wang.qi', 'office-assistant', 'report-008', 110, '帮我列出今天的会议。', '请提供会议日程。', undefined, true)
conversation('fang.jing', 'travel-assistant', 'trip-2026-1182', 1800, '帮我对比两家酒店。', '请发来酒店名称。')
conversation('li.wei', 'dev-helper', 'dev-288', 3500, '我使用的是 PostgreSQL。', '已记录数据库类型。', '使用 PostgreSQL 数据库。')

function slice<T>(rows: T[], query: MemoryOwnerQuery) {
  return { records: rows.slice((query.page - 1) * query.pageSize, query.page * query.pageSize), total: rows.length }
}

export function owners(query: MemoryOwnerQuery) {
  const rows = [...entries].filter(([owner]) => owner.includes(query.keyword?.toLowerCase() ?? ''))
    .map(([ownerId, items]) => ({ ownerId, conversations: new Set(items.map(item => item.conversationId).filter(Boolean)).size,
      updatedAt: items.map(item => item.updatedAt).sort().at(-1) }))
  return slice(rows, query)
}

export function memories(query: MemoryQuery): MemoryResults {
  const matches = (entries.get(query.ownerId) ?? []).filter(row =>
    (!query.conversationId || query.conversationId === row.conversationId)
    && (!query.appId || query.appId === row.appId)
    && [row.appId, row.content, row.conversationId].some(value => value?.toLowerCase().includes(query.keyword?.toLowerCase() ?? '')))
    .sort((a, b) => b.updatedAt!.localeCompare(a.updatedAt!))
  const groups: Record<MemoryView, MemoryEntry[]> = {
    ALL: matches.filter(row => row.tier !== 'CONVERSATION'),
    SHORT_TERM: matches.filter(row => row.tier === 'SHORT_TERM'),
    LONG_TERM: matches.filter(row => row.tier === 'LONG_TERM'),
    CONVERSATION: matches.filter(row => row.tier === 'CONVERSATION'),
    REVIEW: matches.filter(row => row.issue),
  }
  const counts = Object.fromEntries(Object.entries(groups).map(([key, rows]) => [key, rows.length])) as MemoryResults['counts']
  return { ...slice(groups[query.view], query), counts, workspaceIncomplete: false }
}
