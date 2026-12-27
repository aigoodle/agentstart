export const stages = ['待到货', '待验收', '已入库'] as const
export type Stage = typeof stages[number]

export interface Order {
  id: string
  item: string
  supplier: string
  quantity: number
  unitCents: number
  status: Stage
}

export function sampleOrders(): Order[] {
  return [
    { id: 'PO-1032', item: '直线导轨', supplier: '宁波科衡传动', quantity: 16, unitCents: 24650, status: '待到货' },
    { id: 'PO-1031', item: '气动夹爪', supplier: '无锡启川自动化', quantity: 8, unitCents: 46200, status: '待验收' },
    { id: 'PO-1030', item: '屏蔽电缆', supplier: '常州泽远线缆', quantity: 40, unitCents: 3850, status: '待到货' },
    { id: 'PO-1029', item: '电机控制器', supplier: '苏州拓远电控', quantity: 12, unitCents: 68000, status: '已入库' },
    { id: 'PO-1028', item: '工业传感器', supplier: '无锡启川自动化', quantity: 30, unitCents: 12800, status: '待验收' },
    { id: 'PO-1027', item: '轴承座', supplier: '宁波科衡传动', quantity: 60, unitCents: 7290, status: '已入库' },
  ]
}

function validName(value: unknown) {
  return typeof value === 'string' && !!value.trim() && value.length <= 40
}

export function isOrderList(value: unknown): value is Order[] {
  return Array.isArray(value) && value.every(order =>
    order && typeof order.id === 'string' && /^PO-[1-9]\d{0,9}$/.test(order.id)
    && validName(order.item) && validName(order.supplier) && stages.includes(order.status)
    && Number.isInteger(order.quantity) && order.quantity > 0 && order.quantity <= 99999
    && Number.isInteger(order.unitCents) && order.unitCents > 0 && order.unitCents <= 99999999,
  ) && new Set(value.map(order => order.id)).size === value.length
}

export function createOrder(
  orders: readonly Order[],
  draft: { item: string; supplier: string; quantity: string; price: string },
): Order {
  const item = draft.item.trim()
  const supplier = draft.supplier.trim()
  if (!validName(item) || !validName(supplier)) throw new Error('请填写物料和供应商名称，各不超过 40 个字。')
  if (!/^[1-9]\d{0,4}$/.test(draft.quantity)) throw new Error('采购数量需为 1 至 99999 的整数。')
  if (!/^\d{1,6}(\.\d{1,2})?$/.test(draft.price) || Number(draft.price) <= 0)
    throw new Error('单价需在 0.01 至 999999.99 元之间，最多保留两位小数。')
  const last = orders.reduce((max, order) => Math.max(max, Number(order.id.slice(3))), 1000)
  if (last >= 9999999999) throw new Error('订单编号已用完。')
  return {
    id: 'PO-' + (last + 1), item, supplier, quantity: Number(draft.quantity),
    unitCents: Math.round(Number(draft.price) * 100), status: '待到货',
  }
}

export function advanceOrder(order: Order): Order {
  if (order.status === '已入库') throw new Error('该订单已完成入库。')
  return { ...order, status: order.status === '待到货' ? '待验收' : '已入库' }
}

export function filterOrders(orders: readonly Order[], keyword: string, status: string) {
  const term = keyword.trim().toLowerCase()
  return orders.filter(order => (!status || status === order.status)
    && [order.id, order.item, order.supplier].some(field => field.toLowerCase().includes(term)))
}

const currency = new Intl.NumberFormat('zh-CN', { style: 'currency', currency: 'CNY' })
export const money = (cents: number) => currency.format(cents / 100)
