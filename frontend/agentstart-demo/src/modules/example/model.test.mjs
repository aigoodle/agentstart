import assert from 'node:assert/strict'
import test from 'node:test'
import { advanceOrder, createOrder, filterOrders, isOrderList, sampleOrders } from './model.ts'

const draft = { item: ' 夹具 ', supplier: ' 测试工厂 ', quantity: '3', price: '0.29' }

test('验收旧样例保留原单号，组合搜索按单号、物料和供应商过滤', () => {
  const orders = sampleOrders()
  assert.equal(filterOrders(orders, ' po-1028 ', '待验收')[0].item, '工业传感器')
  assert.equal(filterOrders(orders, '电机控制器', '已入库')[0].id, 'PO-1029')
  assert.equal(filterOrders(orders, '无锡启川', '待验收').length, 2)
  assert.equal(filterOrders(orders, 'PO-1028', '已入库').length, 0)
})

test('拒绝损坏的本地数据和重复单号', () => {
  const orders = sampleOrders()
  assert.ok(isOrderList(orders))
  assert.ok(isOrderList([]))
  assert.ok(!isOrderList([orders[0], ...orders]))
  for (const change of [{ quantity: -1 }, { unitCents: 1.1 }, { status: '未知' }, { item: ' ' }, { id: null }]) {
    assert.ok(!isOrderList([{ ...orders[0], ...change }]))
  }
})

test('新单号按最大编号递增，单价按分保存，验收入库后禁止重复操作', () => {
  const orders = sampleOrders().reverse()
  const order = createOrder(orders, draft)
  assert.deepEqual(order, {
    id: 'PO-1033', item: '夹具', supplier: '测试工厂', quantity: 3, unitCents: 29, status: '待到货',
  })
  assert.ok(isOrderList([order, ...orders]))
  const receiving = advanceOrder(order)
  const complete = advanceOrder(receiving)
  assert.deepEqual([order.status, receiving.status, complete.status], ['待到货', '待验收', '已入库'])
  assert.throws(() => advanceOrder(complete), /已完成入库/)
})

test('新建订单拒绝空名称、非法数量和超出精度的单价', () => {
  for (const invalid of [
    { item: ' ' }, { supplier: '甲'.repeat(41) },
    { quantity: '0' }, { quantity: '0.5' }, { quantity: '100000' },
    { price: '' }, { price: '0.00' }, { price: '-1' }, { price: '10.001' }, { price: '1e3' }, { price: '1000000' },
  ]) {
    assert.throws(() => createOrder([], { ...draft, ...invalid }))
  }
})
