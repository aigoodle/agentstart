import { test } from 'node:test'
import assert from 'node:assert/strict'
import { assignTicket, completeTicket, createTicket, seedTickets, team, ticketColumns, validTickets } from './model.ts'

test('service tickets only move forward with a technician and repair result', () => {
  const initial = seedTickets()
  const ticket = createTicket(initial, { title: '  标签打印偏移 ', equipment: ' LP-04 ', urgent: true })
  assert.equal(ticket.id, 1007)
  assert.equal(ticket.title, '标签打印偏移')
  assert.equal(ticket.equipment, 'LP-04')
  assert.throws(() => createTicket([], { ...ticket, title: '  ' }), /故障描述/)
  assert.throws(() => createTicket([], { ...ticket, equipment: ' ' }), /设备/)
  assert.throws(() => assignTicket(ticket, 'unknown'), /维修人员/)
  assert.throws(() => completeTicket(ticket, '测试通过'), /处理中/)
  const active = assignTicket(ticket, team[0])
  assert.equal(active.stage, '处理中')
  assert.equal(ticket.stage, '待处理')
  assert.throws(() => completeTicket(active, '   '), /处理结果/)
  const completed = completeTicket(active, '  对齐后试打正常 ')
  assert.equal(completed.owner, team[0])
  assert.equal(completed.result, '对齐后试打正常')
  assert.equal(completed.stage, '已完成')
  assert.throws(() => assignTicket(completed, team[1]), /待处理/)
  assert.ok(validTickets([completed, ...initial]))
})

test('ticket board filters all three stages by keyword and urgency', () => {
  const tickets = seedTickets()
  const ids = (term, urgent = false) => ticketColumns(tickets, term, urgent).map(c => c.items.map(t => t.id))
  assert.deepEqual(ids('', true), [[1006], [1004], []])
  assert.deepEqual(ids(' wo-1002 '), [[], [], [1002]])
  assert.deepEqual(ids('陈昊', true), [[], [1004], []])
  assert.deepEqual(ids('mc-08'), [[1005], [], []])
  assert.deepEqual(ids('相机'), [[], [1003], []])
})

test('ticket storage rejects partial records, duplicate numbers, and inconsistent workflow data', () => {
  const tickets = seedTickets()
  assert.ok(validTickets(tickets))
  const [first] = tickets
  for (const data of [null, [null], [first, first], [{ ...first, id: -1 }], [{ ...first, stage: '处理中' }],
    [{ ...first, stage: '已完成', owner: '林巧' }], [{ ...first, result: '测试通过' }]]) {
    assert.equal(validTickets(data), false)
  }
})
