// node --test tests/core.test.js
const test = require('node:test')
const assert = require('node:assert/strict')
const C = require('../ui/core.js')

const e = (id, start, end, more = {}) => ({ id, title: id, kind: 'event', start, ...(start.length === 10 ? { last_day: end || start } : { end }), ...more })

test('days and months across a year', () => {
  assert.equal(C.add('2026-12-31', 1), '2027-01-01')
  assert.equal(C.monday('2027-01-01'), '2026-12-28')
  assert.equal(C.addMonths('2026-12', 1), '2027-01')
  assert.equal(C.addMonths('2027-01', -1), '2026-12')
  assert.equal(C.lastDay('2028-02'), '2028-02-29')
  assert.deepEqual(C.monthsIn('2026-11-30', '2027-01-10'), ['2026-11', '2026-12', '2027-01'])
  assert.equal(C.between('2027-03-27', '2027-03-29'), 2) // over the change to summer time
  assert.equal(C.at('2026-12-31', 1500), '2027-01-01T01:00')
  assert.equal(C.length('2026-12-31T23:00', '2027-01-01T01:30'), 150)
})

test('an entry that ends at midnight stays on its day', () => {
  assert.equal(C.last(e('a', '2026-12-28T22:00', '2026-12-29T00:00')), '2026-12-28')
  assert.equal(C.lastShown(e('a', '2026-12-28T22:00', '2026-12-29T02:00')), '2026-12-28')
  assert.equal(C.lastShown(e('a', '2026-12-28T22:00', '2026-12-30T02:00')), '2026-12-30')
})

test('bars come first and keep their lane, the rest is counted', () => {
  const items = [e('trip', '2026-12-26', '2026-12-29'), e('x', '2026-12-28T09:00', '2026-12-28T10:00'), e('y', '2026-12-28T11:00', '2026-12-28T12:00'), e('z', '2026-12-30T09:00', '2026-12-30T10:00')]
  const chips = C.lanes(items, '2026-12-28', 7)
  assert.deepEqual(chips.map(c => [c.item.id, c.from, c.to, c.lane]), [['trip', 0, 1, 0], ['x', 0, 0, 1], ['y', 0, 0, 2], ['z', 2, 2, 0]])
  assert.equal(chips[0].before, true)
  const { chips: shown, over } = C.fit(chips, 2)
  assert.deepEqual(shown.map(c => c.item.id), ['trip', 'z'])
  assert.deepEqual(over, [2, 0, 0, 0, 0, 0, 0])
  assert.equal(C.fit(chips, 3).chips.length, 4)
})

test('entries at the same time stand side by side', () => {
  const list = C.columns([e('a', '2026-12-28T09:00', '2026-12-28T11:00'), e('b', '2026-12-28T10:00', '2026-12-28T12:00'), e('c', '2026-12-28T11:00', '2026-12-28T11:30'),
    e('late', '2026-12-28T23:00', '2026-12-29T01:00'), e('all', '2026-12-28')], '2026-12-28')
  assert.deepEqual(list.map(x => [x.item.id, x.column, x.columns]), [['a', 0, 2], ['b', 1, 2], ['c', 0, 2], ['late', 0, 1]])
  assert.equal(list[3].end, 1440)
  assert.deepEqual(C.columns([e('late', '2026-12-28T23:00', '2026-12-29T01:00')], '2026-12-29').map(x => [x.top, x.end]), [[0, 60]])
})

test('repeats', () => {
  for (const r of ['daily', 'weekdays', 'weekly', 'monthly', 'yearly']) assert.equal(C.repeatOf(C.rrule(r, '2026-12-28')), r)
  assert.equal(C.rrule('weekly', '2027-01-03'), 'FREQ=WEEKLY;BYDAY=SU')
  assert.equal(C.repeatOf('FREQ=WEEKLY;UNTIL=20270101T000000Z;BYDAY=MO'), 'other')
  assert.equal(C.repeatOf('FREQ=WEEKLY;INTERVAL=2'), 'other')
  assert.equal(C.repeatOf('FREQ=YEARLY;WKST=MO'), 'yearly')
})

test('words', () => {
  assert.equal(C.span('2026-12-28', '2027-01-03'), 'Dec 2026 – Jan 2027')
  assert.equal(C.heading('2026-12-29', '2026-12-28'), 'Tomorrow · Tue 29 Dec')
  assert.equal(C.when(e('a', '2027-01-15T11:59', '2027-01-15T12:59'), '2026-12-28'), 'Friday, 15 January 2027 · 11:59 – 12:59')
  assert.equal(C.alertLabel(1440), '1 day before')
  assert.equal(C.timeOn(e('a', '2026-12-28T22:00', '2026-12-30T02:00'), '2026-12-29'), 'All day')
  assert.equal(C.ink('#ffffff'), '#1b2422')
  assert.equal(C.ink('#0b6e66'), '#ffffff')
})

test('reminders: overdue first, a series once, done ones only when asked', () => {
  const r = (id, start, more) => ({ id, title: id, kind: 'reminder', start, ...more })
  const items = [r('1:1', '2026-12-27T09:00', {}), r('2:1', '2026-12-28T08:00', {}), r('3:1', '2026-12-20T08:00', { rrule: 'FREQ=DAILY' }), r('3:2', '2026-12-29T08:00', { rrule: 'FREQ=DAILY' }),
    r('3:3', '2026-12-30T08:00', { rrule: 'FREQ=DAILY' }), r('4:1', '2026-12-28T07:00', { done: true })]
  const ids = done => C.agenda(items, '2026-12-28T12:00', done).map(([g, l]) => [g, l.map(i => i.id)])
  assert.deepEqual(ids(false), [['Overdue', ['1:1']], ['2026-12-28', ['2:1']], ['2026-12-29', ['3:2']]])
  assert.deepEqual(ids(true)[1], ['2026-12-28', ['4:1', '2:1']])
})

test('only what changed is sent', () => {
  const was = { title: 'a', location: '', notes: 'n', alert_minutes: 10, start: '2026-12-28T09:00', end: '2026-12-28T10:00', rrule: '' }
  assert.deepEqual(C.changes(was, { ...was }), {})
  assert.deepEqual(C.changes(was, { ...was, title: 'b' }), { title: 'b' })
  assert.deepEqual(C.changes(was, { ...was, end: '2026-12-28T11:00' }), { start: '2026-12-28T09:00', end: '2026-12-28T11:00' })
})

test('what is next of the subgoals', () => {
  assert.equal(C.goals([{ text: 'a', done: true }, { text: 'b' }]), '1 of 2 · next: b')
  assert.equal(C.goals([{ text: 'a', done: true }, { text: 'b', done: true }]), 'All 2 subgoals done')
})
