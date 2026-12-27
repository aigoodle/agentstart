import { test } from 'node:test'
import assert from 'node:assert/strict'
import { effectScope, nextTick } from 'vue'
import { createModuleStorage } from '../src/framework/module-storage.ts'

const seed = () => ({ count: 0 })
const valid = value => Number.isInteger(value?.count)
const use = (store, module = 'orders', key = 'list-v1') => store.use(module, key, seed, valid)

test('widgets share page state, persist nested edits and stop watching on logout', async () => {
  const records = new Map()
  const create = (product = 'a', tenant = 'b', user = 'c') => createModuleStorage(product, tenant, user, () => ({
    getItem: key => records.get(key) ?? null,
    setItem: (key, value) => records.set(key, value),
  }))
  const session = effectScope()
  const store = session.run(() => create())
  const widget = use(store)
  assert.equal(use(store), widget)
  widget.value.count++
  await nextTick()
  session.stop()
  widget.value.count++
  await nextTick()
  assert.equal(use(create()).value.count, 1)
  for (const other of [create('d'), create('a', 'd'), create('a', 'b', 'd')]) {
    assert.deepEqual(use(other).value, seed())
  }
  assert.deepEqual(use(create(), 'other').value, seed())
  assert.deepEqual(use(create(), 'orders', 'list-v2').value, seed())
})

test('incompatible saved values are ignored, disabled storage does not block work', async () => {
  for (const raw of ['{', 'null', '{"count":"2"}']) {
    const store = createModuleStorage('a', 'b', 'c', () => ({ getItem: () => raw }))
    assert.deepEqual(use(store).value, seed())
  }
  for (const access of [
    () => { throw Error('disabled') },
    () => ({ getItem: () => null, setItem() { throw Error('quota') } }),
  ]) {
    const store = createModuleStorage('a', 'b', 'c', access)
    use(store).value.count++
    await nextTick()
    assert.equal(store.temporary.value, true)
    assert.equal(use(store).value.count, 1)
  }
})
