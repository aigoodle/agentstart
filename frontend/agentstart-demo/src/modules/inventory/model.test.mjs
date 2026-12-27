import assert from 'node:assert/strict'
import test from 'node:test'
import { isInventory, isLow, recordMovement, seedInventory } from './model.ts'

test('a replenishment reaching safety stock clears the shortage and logs the new balance', () => {
  const initial = seedInventory()
  const item = initial.items.find(isLow)
  const gap = item.safety - item.quantity
  const next = recordMovement(initial, item.sku, '入库', gap, '  补货  ')
  assert.equal(isLow(next.items.find(row => row.sku === item.sku)), false)
  assert.equal(next.movements[0].balance, item.safety)
  assert.equal(next.movements[0].note, '补货')
  assert.equal(initial.movements.length, 0)
  assert.equal(isLow(item), true)
  const out = recordMovement(next, item.sku, '出库', item.safety, '')
  assert.deepEqual(out.movements.map(row => [row.delta, row.balance]), [[-item.safety, 0], [gap, item.safety]])
  assert.equal(isInventory(JSON.parse(JSON.stringify(out))), true)
})

test('invalid movements cannot create negative or excessive stock', () => {
  const state = seedInventory()
  const { sku, quantity } = state.items[0]
  for (const amount of [0, -1, 0.5, NaN, Infinity]) {
    assert.throws(() => recordMovement(state, sku, '出库', amount, ''), /正整数/)
  }
  assert.throws(() => recordMovement(state, sku, '出库', quantity + 1, ''), /库存不足/)
  assert.throws(() => recordMovement(state, sku, '入库', 999999, ''), /不能超过/)
  assert.throws(() => recordMovement(state, 'unknown', '入库', 1, ''), /未找到/)
  assert.equal(state.movements.length, 0)
  assert.equal(state.items[0].quantity, quantity)
})

test('retain at most 100 movements and reject corrupt snapshots', () => {
  let state = seedInventory()
  for (let i = 0; i <= 100; i++) state = recordMovement(state, state.items[0].sku, '入库', 1, String(i))
  assert.equal(state.movements.length, 100)
  assert.equal(state.movements.at(-1).note, '1')
  assert.equal(isInventory(state), true)
  assert.equal(isInventory({ ...state, items: [...state.items, state.items[0]] }), false)
  assert.equal(isInventory({ ...state, movements: [{ ...state.movements[0], sku: 'unknown' }] }), false)
  state.items[0].safety = 0
  assert.equal(isInventory(state), false)
})
