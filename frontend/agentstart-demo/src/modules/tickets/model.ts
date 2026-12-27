export const team = ['陈昊', '林巧', '周杰']
export const stages = ['待处理', '处理中', '已完成'] as const
export interface Ticket {
  id: number
  title: string
  equipment: string
  urgent: boolean
  stage: typeof stages[number]
  owner: string
  result: string
}

export function seedTickets(): Ticket[] {
  return [
    { id: 1006, title: '传送带跑偏，已停线', equipment: '包装二线 · 输送机 BC-02', urgent: true, stage: '待处理', owner: '', result: '' },
    { id: 1005, title: '更换冷却液滤芯', equipment: '机加车间 · 加工中心 MC-08', urgent: false, stage: '待处理', owner: '', result: '' },
    { id: 1004, title: '气压低于设定值', equipment: '动力站 · 空压机 AC-01', urgent: true, stage: '处理中', owner: '陈昊', result: '' },
    { id: 1003, title: '定位相机图像模糊', equipment: '装配一线 · 视觉工位 V-03', urgent: false, stage: '处理中', owner: '林巧', result: '' },
    { id: 1002, title: '补打标签时卡纸', equipment: '成品库 · 标签机 LP-06', urgent: false, stage: '已完成', owner: '周杰', result: '调整导纸轮，连续试打 20 张正常。' },
    { id: 1001, title: '校准扭矩传感器', equipment: '装配一线 · 拧紧机 T-12', urgent: false, stage: '已完成', owner: '陈昊', result: '校准完成，复测结果已归档。' },
  ]
}

function validText(value: unknown, max: number) {
  return typeof value === 'string' && !!value.trim() && value.length <= max
}

export function validTickets(value: unknown): value is Ticket[] {
  if (!Array.isArray(value)) return false
  const ids = new Set<number>()
  return value.every(t => {
    if (!Number.isSafeInteger(t?.id) || t.id <= 0 || ids.has(t.id)
      || !validText(t.title, 60) || !validText(t.equipment, 40) || typeof t.urgent !== 'boolean'
      || !stages.includes(t.stage)) return false
    ids.add(t.id)
    const hasOwner = t.stage === '待处理' ? t.owner === '' : validText(t.owner, 32)
    return hasOwner && (t.stage === '已完成' ? validText(t.result, 120) : t.result === '')
  })
}

export function createTicket(tickets: Ticket[], input: Pick<Ticket, 'title' | 'equipment' | 'urgent'>): Ticket {
  const id = tickets.reduce((max, t) => Math.max(max, t.id), 1000) + 1
  if (!Number.isSafeInteger(id)) throw new Error('工单编号已用完')
  if (!validText(input.title, 60)) throw new Error('请填写 60 字以内的故障描述')
  if (!validText(input.equipment, 40)) throw new Error('请填写 40 字以内的设备或位置')
  return { id, title: input.title.trim(), equipment: input.equipment.trim(), urgent: input.urgent,
    stage: '待处理', owner: '', result: '' }
}

export function assignTicket(ticket: Ticket, owner: string): Ticket {
  if (ticket.stage !== '待处理') throw new Error('只有待处理工单可以分派')
  if (!team.includes(owner)) throw new Error('请选择维修人员')
  return { ...ticket, owner, stage: '处理中' }
}

export function completeTicket(ticket: Ticket, result: string): Ticket {
  if (ticket.stage !== '处理中') throw new Error('只能完成处理中的工单')
  if (!validText(result, 120)) throw new Error('请填写 120 字以内的处理结果')
  return { ...ticket, result: result.trim(), stage: '已完成' }
}

export function ticketColumns(tickets: Ticket[], query = '', urgentOnly = false) {
  const keyword = query.trim().toLowerCase()
  const visible = tickets.filter(t => (!urgentOnly || t.urgent)
    && `WO-${t.id} ${t.title} ${t.equipment} ${t.owner}`.toLowerCase().includes(keyword))
  return stages.map(stage => ({ stage, items: visible.filter(t => t.stage === stage) }))
}
