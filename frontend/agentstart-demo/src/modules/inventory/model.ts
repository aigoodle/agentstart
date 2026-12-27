export interface Material {
  sku: string
  name: string
  bin: string
  unit: string
  quantity: number
  safety: number
}

interface Movement {
  sku: string
  delta: number
  balance: number
  note: string
  time: number
}

export interface Inventory {
  items: Material[]
  movements: Movement[]
}

export function seedInventory(): Inventory {
  return {
    items: [
      { sku: 'SN-1002', name: '光电传感器', bin: 'A-01-03', unit: '只', quantity: 8, safety: 24 },
      { sku: 'MT-2106', name: '伺服电机', bin: 'B-02-01', unit: '台', quantity: 18, safety: 12 },
      { sku: 'BR-6204', name: '深沟球轴承', bin: 'C-03-02', unit: '套', quantity: 72, safety: 80 },
      { sku: 'AC-1630', name: '双作用气缸', bin: 'B-01-04', unit: '件', quantity: 30, safety: 16 },
      { sku: 'CB-0408', name: '屏蔽信号线', bin: 'D-02-05', unit: '米', quantity: 98, safety: 80 },
      { sku: 'RY-2408', name: '中间继电器', bin: 'A-02-04', unit: '只', quantity: 0, safety: 20 },
      { sku: 'CN-0812', name: '快插接头', bin: 'C-05-02', unit: '个', quantity: 160, safety: 100 },
    ],
    movements: [],
  }
}

const maxStock = 999999
const historyLimit = 100
const validQuantity = (n: number) => Number.isInteger(n) && n >= 0 && n <= maxStock
export const isLow = (item: Material) => item.quantity < item.safety

export function isInventory(value: unknown): value is Inventory {
  const data = value as Inventory
  if (!Array.isArray(data?.items) || !data.items.length || !Array.isArray(data.movements)) return false
  const keys = new Set<string>()
  for (const item of data.items) {
    if (!item || ![item.sku, item.name, item.bin, item.unit].every(s => typeof s === 'string' && s.trim())
      || keys.has(item.sku) || !validQuantity(item.quantity) || !validQuantity(item.safety) || !item.safety) return false
    keys.add(item.sku)
  }
  return data.movements.length <= historyLimit && data.movements.every(row => row && keys.has(row.sku)
    && validQuantity(row.balance) && Number.isInteger(row.delta) && row.delta !== 0
    && validQuantity(row.balance - row.delta) && typeof row.note === 'string'
    && Number.isFinite(row.time) && !Number.isNaN(new Date(row.time).getTime()))
}

export function recordMovement(
  stock: Inventory, sku: string, type: '入库' | '出库', amount: number, note: string,
): Inventory {
  const item = stock.items.find(row => row.sku === sku)
  if (!item) throw new Error('未找到该物料，请刷新后重试。')
  if (!Number.isInteger(amount) || amount <= 0) throw new Error('数量必须是正整数。')
  const delta = type === '入库' ? amount : -amount
  const balance = item.quantity + delta
  if (balance < 0) throw new Error(`库存不足，最多可出库 ${item.quantity} ${item.unit}。`)
  if (balance > maxStock) throw new Error(`入库后库存不能超过 ${maxStock} ${item.unit}。`)
  const entry = { sku, delta, balance, note: note.trim(), time: Date.now() }
  return {
    items: stock.items.map(row => row === item ? { ...row, quantity: balance } : row),
    movements: [entry, ...stock.movements].slice(0, historyLimit),
  }
}
