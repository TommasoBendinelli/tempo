'use strict'
/* Tempo for the Mac: what is on screen. The calendar is the phone's (Phone.swift); every month shown is kept as a copy
 * for when the phone is away. Text from entries only ever becomes text nodes: others wrote some of it. */
const $ = id => document.getElementById(id)
const native = message => webkit.messageHandlers.tempo.postMessage(message)

function h(tag, props = {}, ...children) {
  const el = document.createElement(tag)
  for (const [key, value] of Object.entries(props)) {
    if (value === undefined || value === null || value === false) continue
    if (key.startsWith('on')) el.addEventListener(key.slice(2), value)
    else if (key === 'style') for (const [name, v] of Object.entries(value)) el.style.setProperty(name, v)
    else if (key === 'value' || key === 'checked') el[key] = value
    else el.setAttribute(key, value === true ? '' : value)
  }
  el.append(...children.flat(Infinity).filter(c => c !== null && c !== undefined && c !== false))
  return el
}
function icon(...paths) {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg')
  svg.setAttribute('viewBox', '0 0 24 24')
  for (const d of paths) { const p = document.createElementNS(svg.namespaceURI, 'path'); p.setAttribute('d', d); svg.append(p) }
  return svg
}
const ICONS = {
  tick: ['M5 12.5l4.5 4.5L19 7.5'], place: ['M12 21s7-6.2 7-11.5A7 7 0 0 0 5 9.5C5 14.8 12 21 12 21z', 'M12 7v5'], repeat: ['M4 11V9a3 3 0 0 1 3-3h12l-3-3', 'M20 13v2a3 3 0 0 1-3 3H5l3 3'],
  bell: ['M6 17V11a6 6 0 0 1 12 0v6l1.5 1.5h-15z', 'M10.5 21h3'], people: ['M9 11a3.5 3.5 0 1 0 0-7 3.5 3.5 0 0 0 0 7z', 'M2.5 20a6.5 6.5 0 0 1 13 0', 'M16 4.5a3.5 3.5 0 0 1 0 6', 'M18 14.5a6.500 6.500 0 0 1 3.500 5.500'],
  text: ['M5 7h14M5 12h14M5 17h9'], calendar: ['M5 6h14v14H5z', 'M5 10h14M9 3v4M15 3v4'],
}

// ---- What is known

const S = {
  view: 'month', day: Core.local(new Date()).slice(0, 10), mini: null,
  cals: [], shown: {}, reminders: false, showDone: false,
  months: new Map(), // "2026-12" → {items, at}: at 0 is a kept copy
  lists: null, // the Reminders tab: {items, waiting, at}
  found: null, // {query, items} while searching
  away: false, busy: 0, synced: 0,
}
const now = () => Core.local(new Date())
const today = () => now().slice(0, 10)
/** The phone is asked again when this old (and after every change): each question wakes it for a second or two. */
const FRESH = 170000

async function load(name) {
  try { return JSON.parse(await native({ op: 'load', name })) } catch { return null }
}
const save = (name, value) => native({ op: 'save', name, text: JSON.stringify(value) }).catch(() => {})
const saveSettings = () => save('settings', { view: S.view, shown: S.shown, reminders: S.reminders })

/** patient: the user is waiting for it, so the phone is tried even if it was away a moment ago. */
async function phone(method, arg = {}, patient = false) {
  S.busy++
  status()
  try {
    const out = JSON.parse(await native({ op: 'phone', method, arg: JSON.stringify(arg), patient }))
    S.away = false
    S.synced = Date.now()
    return out
  } catch (error) {
    if (error.message === 'away') {
      S.away = true
      throw new Error('The phone can’t be reached right now.')
    }
    throw error
  } finally {
    S.busy--
    status()
  }
}

async function loadCalendars(patient) {
  const { calendars } = await phone('status', { look: true }, patient)
  if (JSON.stringify(calendars) === JSON.stringify(S.cals)) return
  S.cals = calendars
  save('calendars', calendars)
  drawCalendars()
}

/** Newer answers win: a slow one from before a change must not put back what was there. */
let generation = 0

/** The [months] in a row, in one question. True when something in them is new. */
async function loadMonths(months, patient) {
  if (!months.length) return false
  const mine = generation, from = months[0] + '-01', to = Core.lastDay(months.at(-1))
  const { items, not_shown: more } = await phone('list_entries', { from, to, limit: 400, look: true }, patient)
  if (mine !== generation) return false
  if (more && months.length > 1) return (await Promise.all(months.map(m => loadMonths([m], patient)))).some(Boolean)
  let news = false
  for (const month of months) {
    const own = items.filter(i => Core.first(i) <= Core.lastDay(month) && Core.last(i) >= month + '-01'), was = S.months.get(month)
    if (!was || JSON.stringify(was.items) !== JSON.stringify(own)) { news = true; save('month-' + month, own) }
    S.months.set(month, { items: own, at: Date.now() })
  }
  return news
}

async function loadLists(patient) {
  const mine = generation, day = today()
  const ask = kind => phone('list_entries', { from: Core.add(day, -60), to: Core.add(day, 330), kind, limit: 400, look: true }, patient)
  const [reminders, todos, waiting] = await Promise.all([ask('reminder'), ask('todo'), phone('list_waiting', { look: true }, patient)])
  if (mine !== generation) return false
  const next = { items: [...reminders.items, ...todos.items], waiting: waiting.items }
  const same = S.lists && JSON.stringify([S.lists.items, S.lists.waiting]) === JSON.stringify([next.items, next.waiting])
  S.lists = { ...next, at: Date.now() }
  if (!same) save('reminders', next)
  return !same
}

/** The days on screen. */
function range() {
  if (S.view === 'day') return [S.day, S.day]
  if (S.view === 'week') return [Core.monday(S.day), Core.add(Core.monday(S.day), 6)]
  if (S.view === 'schedule') return [S.day, Core.add(S.day, 41)]
  const month = Core.monthOf(S.day), from = Core.monday(month + '-01'), end = Core.lastDay(month)
  return [from, Core.add(from, Math.ceil((Core.between(from, end) + 1) / 7) * 7 - 1)]
}

let running = null
/** Brings what is on screen up to date, then the months beside it. */
async function refresh({ force = false, patient = false } = {}) {
  const token = running = {}
  const old = entry => force || !entry || Date.now() - entry.at > FRESH
  const redraw = news => { if (news && running === token) draw() }
  const jobs = []
  if (!S.cals.length || patient || Date.now() - (S.calsAt || 0) > FRESH * 5) { S.calsAt = Date.now(); jobs.push(loadCalendars(patient)) }
  if (S.view === 'reminders') { if (old(S.lists)) jobs.push(loadLists(patient).then(redraw)) }
  else jobs.push(loadMonths(Core.monthsIn(...range()).filter(m => old(S.months.get(m))), patient).then(redraw))
  try {
    await Promise.all(jobs)
    if (S.view === 'reminders' || running !== token) return
    const [from, to] = range().map(Core.monthOf)
    await Promise.all([Core.addMonths(to, 1), Core.addMonths(from, -1)].filter(m => !S.months.get(m)?.at).map(m => loadMonths([m])))
  } catch (error) {
    if (patient || !S.away) toast(error.message)
  }
}

/** The copies kept from before, so there is something to see at once. */
async function recall() {
  const missing = S.view === 'reminders' ? [] : Core.monthsIn(...range()).filter(m => !S.months.has(m))
  if (S.view === 'reminders' && !S.lists) { const kept = await load('reminders'); if (kept && !S.lists) S.lists = { ...kept, at: 0 } }
  for (const month of missing) { const items = await load('month-' + month); if (items && !S.months.has(month)) S.months.set(month, { items, at: 0 }) }
}

async function show(change = {}) {
  Object.assign(S, change)
  S.found = null
  $('find').querySelector('input').value = ''
  if (change.view) saveSettings()
  S.mini = Core.monthOf(S.day)
  close()
  await recall()
  draw(true)
  refresh()
}

const calendar = id => S.cals.find(c => c.id === id)
const visible = item => { const c = calendar(item.calendar_id); return c ? S.shown[c.id] ?? c.shown_in_tempo : true }
/** The entries from one day to another, each once. */
function entries(from, to, kinds = S.reminders ? null : ['event']) {
  const seen = new Map()
  for (const month of Core.monthsIn(from, to)) for (const item of S.months.get(month)?.items || [])
    if (visible(item) && (!kinds || kinds.includes(item.kind)) && Core.first(item) <= to && Core.last(item) >= from) seen.set(item.id, item)
  return [...seen.values()].sort(Core.order)
}
const known = (from, to) => Core.monthsIn(from, to).every(m => S.months.has(m))

// ---- Looks

const colors = item => ({ '--c': item.color || '#0b6e66', '--k': Core.ink(item.color || '#0b6e66') })
const past = item => item.kind === 'event' && (Core.allDay(item) ? Core.last(item) < today() : (item.end || item.start) < now())
const look = item => (item.kind === 'event' ? (item.invitation_not_answered ? ' ask' : '') : ' soft' + (item.kind === 'todo' ? ' todo' : '')) + (item.done ? ' done' : past(item) ? ' past' : '')
const opens = item => ({ onclick: event => { event.stopPropagation(); openEntry(item, event.currentTarget) } })

function chip(item, props = {}, extra = '') {
  const timed = !Core.allDay(item) && Core.first(item) === Core.lastShown(item)
  const plain = timed && item.kind === 'event' && !item.invitation_not_answered
  return h('button', { class: 'chip' + look(item) + (plain ? ' timed' : '') + extra, title: item.title, ...opens(item), ...props, style: { ...colors(item), ...props.style } },
    timed && h('time', {}, item.start.slice(11)), h('span', {}, item.title))
}

function draw(fresh = false) {
  const view = $('view'), scroll = view.querySelector('.list, #hours')?.scrollTop
  for (const b of $('views').children) b.classList.toggle('on', !S.found && b.dataset.view === S.view)
  drawMini()
  const [from, to] = range()
  $('title').textContent = S.found ? `“${S.found.query}”` : S.view === 'reminders' ? 'Reminders' : S.view === 'day' ? Core.short(S.day) + ' ' + S.day.slice(0, 4)
    : S.view === 'month' ? Core.span(S.day, S.day) : Core.span(from, to)
  const still = S.view === 'reminders' || !!S.found
  for (const id of ['prev', 'next']) $(id).disabled = still
  $('prev').parentElement.style.display = $('today').style.display = still ? 'none' : ''
  view.replaceChildren(...(S.found ? drawFound() : { month: drawMonth, week: () => drawHours(7), day: () => drawHours(1), schedule: drawSchedule, reminders: drawReminders }[S.view]()))
  if (S.view === 'month' && !S.found) fillMonth()
  const box = view.querySelector('.list, #hours')
  if (box?.id === 'hours') {
    // Room for the scroll bar, so the names stand over their days.
    view.style.setProperty('--bar', box.offsetWidth - box.clientWidth + 'px')
    box.scrollTop = fresh || scroll === undefined ? (from <= today() && today() <= to ? Math.max(0, Core.minutes(now()) - 180) : 420) * 52 / 60 : scroll
  } else if (box && !fresh && scroll !== undefined) box.scrollTop = scroll
}

// ---- Month

function drawMonth() {
  const [from, to] = range(), month = Core.monthOf(S.day), weeks = (Core.between(from, to) + 1) / 7
  const names = h('div', { class: 'names' }, Core.WEEKDAYS.map((name, i) => h('b', { class: month === Core.monthOf(today()) && i === Core.weekday(today()) ? 'on' : '' }, name.slice(0, 3))))
  const grid = h('div', { id: 'month', style: { '--weeks': weeks } })
  for (let w = 0; w < weeks; w++) {
    const row = h('div', { class: 'week', 'data-day': Core.add(from, w * 7) })
    for (let d = 0; d < 7; d++) {
      const day = Core.add(from, w * 7 + d)
      row.append(h('button', { class: 'cell' + (Core.monthOf(day) === month ? '' : ' rest') + (day === today() ? ' now' : ''), 'aria-label': Core.heading(day, today()),
        onclick: () => openForm({ day }) },
        h('span', { onclick: event => { event.stopPropagation(); show({ view: 'day', day }) } }, +day.slice(8) === 1 ? `1 ${Core.monthName(day).slice(0, 3)}` : String(+day.slice(8)))))
    }
    grid.append(row)
  }
  return [names, grid]
}

/** The chips, once the rows have their height. */
function fillMonth() {
  const items = entries(...range())
  for (const row of document.querySelectorAll('#month .week')) {
    row.querySelectorAll('.chip, .more').forEach(e => e.remove())
    const start = row.dataset.day, rows = Math.max(1, Math.floor((row.clientHeight - 30) / 22))
    const { chips, over } = Core.fit(Core.lanes(items, start, 7), rows)
    for (const c of chips) row.append(chip(c.item, { style: { left: `calc(${c.from / 7 * 100}% + 3px)`, width: `calc(${(c.to - c.from + 1) / 7 * 100}% - 7px)`, top: 30 + c.lane * 22 + 'px' } },
      (c.before ? ' before' : '') + (c.after ? ' after' : '')))
    over.forEach((n, d) => {
      if (n) row.append(h('button', { class: 'more', style: { left: `calc(${d / 7 * 100}% + 3px)`, width: `calc(${100 / 7}% - 7px)`, top: 30 + (rows - 1) * 22 + 'px' },
        onclick: event => openDay(Core.add(start, d), event.currentTarget) }, `${n} more`))
    })
  }
}
new ResizeObserver(() => { if (S.view === 'month' && !S.found) fillMonth() }).observe($('view'))

function openDay(day, anchor) {
  place(h('div', { class: 'pop daylist' }, h('h2', {}, Core.heading(day, today())), entries(day, day).map(item => chip(item))), anchor)
}

// ---- Week and day

function drawHours(days) {
  const [from] = range(), to = Core.add(from, days - 1), items = entries(from, to)
  const long = i => Core.allDay(i) || (i.end && Core.length(i.start, i.end) >= 1440)
  const heads = h('div', { class: 'dayheads', style: { '--days': days } }, h('span'))
  const lanes = Core.lanes(items.filter(long), from, days)
  const whole = h('div', { class: 'whole', style: { height: Math.max(0, ...lanes.map(c => c.lane + 1)) * 22 + 6 + 'px' } },
    lanes.map(c => chip(c.item, { style: { left: `calc(${c.from / days * 100}% + 2px)`, width: `calc(${(c.to - c.from + 1) / days * 100}% - 6px)`, top: 2 + c.lane * 22 + 'px' } }, (c.before ? ' before' : '') + (c.after ? ' after' : ''))))
  const sheet = h('div', { class: 'sheet', style: { '--days': days } },
    h('div', { class: 'marks' }, Array.from({ length: 23 }, (_, i) => h('span', { style: { top: (i + 1) * 52 + 'px' } }, `${String(i + 1).padStart(2, '0')}:00`))))
  for (let d = 0; d < days; d++) {
    const day = Core.add(from, d)
    heads.append(h('button', { class: day === today() ? 'now' : '', onclick: () => show({ view: 'day', day }) }, Core.WEEKDAYS[Core.weekday(day)].slice(0, 3), h('b', {}, String(+day.slice(8)))))
    const lane = h('div', { class: 'lane' + (Core.weekday(day) > 4 ? ' weekend' : ''), 'data-day': day })
    for (const p of Core.columns(items, day)) {
      const height = Math.max(22, (p.end - p.top) * 52 / 60 - 1), tiny = height < 36
      lane.append(h('button', { class: 'block' + look(p.item) + (tiny ? ' tiny' : ''), title: p.item.title, ...opens(p.item),
        style: { ...colors(p.item), '--lines': Math.max(1, Math.floor((height - 22) / 15)), top: p.top * 52 / 60 + 'px', height: height + 'px', left: `calc(${p.column / p.columns * 100}% + 1px)`, width: `calc(${p.span / p.columns * 100}% - 4px)` } },
        h('b', {}, p.item.title), h('small', {}, tiny ? p.item.start.slice(11) : Core.timeOn(p.item, day)), !tiny && height > 54 && p.item.location && h('small', {}, p.item.location)))
    }
    if (day === today()) lane.append(h('div', { class: 'nowline', style: { top: Core.minutes(now()) * 52 / 60 - 1 + 'px' } }))
    lane.addEventListener('mousedown', sweep)
    sheet.append(lane)
  }
  return [heads, whole, h('div', { id: 'hours' }, sheet)]
}

/** Drag over free hours: a new entry from there to there; a click is one hour. */
function sweep(event) {
  if (event.button || event.target !== event.currentTarget) return
  event.preventDefault()
  const lane = event.currentTarget, top = lane.getBoundingClientRect().top
  const at = y => Math.max(0, Math.min(1440, Math.round((y - top) * 60 / 52 / 15) * 15))
  const down = Math.floor((event.clientY - top) * 60 / 52 / 30) * 30
  let from = down, to = down + 60
  const draft = h('div', { class: 'block draft' })
  const paint = () => { draft.style.cssText = `top:${from * 52 / 60}px;height:${(to - from) * 52 / 60}px;left:1px;right:4px`; draft.textContent = `${Core.at(lane.dataset.day, from).slice(11)} – ${Core.at(lane.dataset.day, to).slice(11)}` }
  paint()
  lane.append(draft)
  const move = e => {
    if (Math.abs(e.clientY - event.clientY) < 5) return
    const y = at(e.clientY)
    from = Math.min(down, y); to = Math.max(down + 15, y); paint()
  }
  const up = () => {
    removeEventListener('mousemove', move)
    openForm({ start: Core.at(lane.dataset.day, from), end: Core.at(lane.dataset.day, to), draft })
  }
  addEventListener('mousemove', move)
  addEventListener('mouseup', up, { once: true })
}

// ---- Schedule, search and reminders

function card(item, day) {
  return h('button', { class: 'card' + look(item), ...opens(item), style: colors(item) }, h('b', {}, item.title),
    h('small', {}, [Core.timeOn(item, day), item.location].filter(Boolean).join('  ·  ')))
}
function dayRow(day, items) {
  return h('div', { class: 'dayrow' + (day === today() ? ' now' : '') }, h('div', { class: 'date' }, Core.WEEKDAYS[Core.weekday(day)].slice(0, 3), h('b', {}, String(+day.slice(8)))),
    h('div', { class: 'cards' }, items.length ? items.map(i => card(i, day)) : h('div', { class: 'free' }, 'Nothing planned')))
}
function dayRows(items, from, to, always) {
  const out = []
  let month = ''
  for (let day = from; day <= to; day = Core.add(day, 1)) {
    const list = items.filter(i => Core.first(i) <= day && Core.lastShown(i) >= day)
    if (!list.length && day !== always) continue
    if (month !== Core.monthOf(day)) { month = Core.monthOf(day); out.push(h('h2', {}, Core.span(day, day))) }
    out.push(dayRow(day, list))
  }
  return out
}
const empty = (title, text) => h('div', { class: 'empty' }, h('b', {}, title), text)

function drawSchedule() {
  const [from, to] = range()
  const rows = dayRows(entries(from, to), from, to, today())
  return [rows.length || known(from, to) ? h('div', { class: 'list' }, rows.length ? rows : empty('Nothing planned', 'These six weeks are free.')) : waiting()]
}
const waiting = () => S.away ? empty('Not kept on this Mac', 'The phone can’t be reached, and this part was not opened here before.') : empty('Loading…', '')

function drawFound() {
  const { items, loading } = S.found
  if (loading) return [empty('Searching…', '')]
  if (!items.length) return [empty('Nothing found', 'Searched the last and the next 12 months: titles, places, notes and guests.')]
  const seen = new Set(), day = today()
  // A series once, at its next time.
  const once = items.filter(i => { const s = i.id.split(':')[0]; if (!i.rrule) return true; if (seen.has(s) || Core.last(i) < day) return false; seen.add(s); return true })
  const by = list => { const days = new Map(); for (const i of list) { const d = Core.first(i); days.set(d, [...days.get(d) || [], i]) } return [...days] }
  const months = list => { let m = ''; return list.flatMap(([d, l]) => [Core.monthOf(d) !== m && (m = Core.monthOf(d), h('h2', {}, Core.span(d, d))), dayRow(d, l)]) }
  const next = by(once.filter(i => Core.last(i) >= day)), before = by(once.filter(i => Core.last(i) < day)).reverse()
  return [h('div', { class: 'list' }, next.length ? h('h3', {}, 'Coming') : '', months(next), before.length ? h('h3', {}, 'Past') : '', months(before))]
}

function drawReminders() {
  if (!S.lists) return [waiting()]
  const groups = Core.agenda(S.lists.items.filter(visible), now(), S.showDone), later = S.lists.waiting.filter(visible)
  const line = (item, late) => h('div', { class: 'line' + (item.done ? ' done' : ''), style: colors(item) },
    item.kind === 'todo' ? h('span', { class: 'tick box', title: 'A to-do from Thoughts: tick it there' }) : ticker(item),
    h('button', { class: 'text', ...opens(item) }, h('b', {}, item.title), h('small', { class: late ? 'late' : '' },
      [item.waits || (late ? Core.short(Core.first(item)) + (Core.allDay(item) ? '' : ', ' + item.start.slice(11)) : Core.timeOn(item, Core.first(item))), item.rrule && 'repeats', item.location].filter(Boolean).join('  ·  ')), !item.done && item.subgoals && h('small', { class: 'goal' }, Core.goals(item.subgoals))))
  const list = h('div', { class: 'list' }, h('div', { class: 'tools' }, h('button', { class: 'link', onclick: () => { S.showDone = !S.showDone; draw() } }, S.showDone ? 'Hide done' : 'Show done')),
    groups.map(([group, items]) => [h('h3', { class: group === 'Overdue' ? 'late' : '' }, group === 'Overdue' ? group : Core.heading(group, today())), items.map(i => line(i, group === 'Overdue' || (!i.done && !Core.allDay(i) && i.start < now())))]).flat(),
    later.length ? h('h3', {}, 'When it happens') : '', later.map(i => line(i, false)))
  if (!groups.length && !later.length) list.append(empty('No reminders', 'Add one with New.'))
  return [list]
}

function ticker(item) {
  return h('button', { class: 'tick' + (item.done ? ' on' : ''), style: colors(item), disabled: !item.can_change, 'aria-label': item.done ? 'Not done' : 'Done', title: item.done ? 'Not done' : 'Done',
    onclick: event => { event.currentTarget.classList.toggle('on'); setDone(item, !item.done) } }, icon(...ICONS.tick))
}

// ---- Side

function drawMini() {
  const month = S.mini || Core.monthOf(S.day), from = Core.monday(month + '-01'), [a, b] = S.view === 'reminders' || S.found ? ['9', '0'] : S.view === 'month' ? ['9', '0'] : S.view === 'schedule' ? [S.day, S.day] : range()
  const step = n => () => { S.mini = Core.addMonths(month, n); drawMini() }
  $('mini').replaceChildren(
    h('div', { class: 'top' }, h('span', {}, Core.span(month + '-01', month + '-01')), h('div', {}, h('button', { onclick: step(-1), 'aria-label': 'Month before' }, icon('M14.5 6l-6 6 6 6')), h('button', { onclick: step(1), 'aria-label': 'Month after' }, icon('M9.5 6l6 6-6 6')))),
    h('div', { class: 'grid' }, Core.WEEKDAYS.map(d => h('b', {}, d[0])), Array.from({ length: 42 }, (_, i) => {
      const day = Core.add(from, i), inside = day >= a && day <= b
      return h('button', { class: (Core.monthOf(day) === month ? '' : 'off') + (inside ? ' in' : '') + (day === a ? ' l' : '') + (day === b ? ' r' : '') + (day === today() ? ' now' : ''),
        onclick: () => show({ day, view: S.view === 'reminders' ? 'day' : S.view }) }, h('span', {}, String(+day.slice(8))))
    })))
}

function drawCalendars() {
  const row = (name, checked, color, change) => h('label', { title: name, style: color ? { '--c': color, '--k': Core.ink(color) } : {} },
    h('input', { type: 'checkbox', class: 'check', checked, onchange: event => { change(event.target.checked); saveSettings(); draw() } }), h('span', {}, name))
  const group = (title, list) => list.length ? [h('h2', {}, title), list.map(c => row(c.name, S.shown[c.id] ?? c.shown_in_tempo, c.color, on => { S.shown[c.id] = on }))].flat() : []
  $('cals').replaceChildren(...group('My calendars', S.cals.filter(c => c.whose === 'user')), ...group('People', S.cals.filter(c => !['user', 'general'].includes(c.whose))),
    ...group('Other calendars', S.cals.filter(c => c.whose === 'general')), h('h2', {}, 'Also show'), row('Reminders and to-dos', S.reminders, null, on => { S.reminders = on }))
}

function status() {
  const el = $('sync'), at = S.view === 'reminders' ? S.lists?.at : S.months.get(Core.monthOf(S.day))?.at
  el.className = S.away ? 'away' : S.busy ? 'busy' : ''
  el.lastElementChild.textContent = S.away ? (at ? `Phone away · as of ${Core.local(new Date(at)).slice(11)}` : 'Phone away · saved copy')
    : S.synced ? `Up to date · ${Core.local(new Date(S.synced)).slice(11)}` : 'Connecting to the phone…'
}

let toastTimer
function toast(text) {
  $('toast').textContent = text
  $('toast').classList.add('on')
  clearTimeout(toastTimer)
  toastTimer = setTimeout(() => $('toast').classList.remove('on'), Math.max(2600, text.length * 60))
}

// ---- Cards over the page

let onClose = null
function layer(el, dim) {
  close()
  $('layer').replaceChildren(el)
  $('layer').className = 'on' + (dim ? ' dim' : '')
}
function close() {
  $('layer').className = ''
  $('layer').replaceChildren()
  const after = onClose
  onClose = null
  after?.()
}
$('layer').addEventListener('mousedown', event => { if (event.target === $('layer') && !$('layer').querySelector('form')) close() })

/** Beside [anchor], where there is room. */
function place(el, anchor) {
  const at = anchor.getBoundingClientRect()
  layer(el)
  const { offsetWidth: w, offsetHeight: ht } = el, W = innerWidth, H = innerHeight
  let x = at.right + 8
  if (x + w > W - 12) x = at.left - w - 8
  if (x < 12) x = Math.max(12, Math.min(W - w - 12, at.left + at.width / 2 - w / 2))
  el.style.left = x + 'px'
  el.style.top = Math.max(12, Math.min(H - ht - 12, at.top - 10)) + 'px'
}

/** Text with its web addresses as links. */
function linked(text) {
  return text.split(/(https?:\/\/[^\s<>"]+)/).map((part, i) => i % 2 ? h('a', { href: '#', title: part, onclick: event => { event.preventDefault(); native({ op: 'open', url: part }) } }, part) : part)
}
/** Google Calendar writes notes as HTML sometimes. */
function plain(text) {
  if (!/<(br|p|a|b|i|u|ul|li|div|span|html)\b[^>]*>/i.test(text)) return text
  const doc = new DOMParser().parseFromString(text.replace(/<br\s*\/?>|<\/(p|div|li)>/gi, '\n'), 'text/html')
  return doc.body.textContent.replace(/\n{3,}/g, '\n\n').trim()
}

async function openEntry(item, anchor) {
  const cal = calendar(item.calendar_id)
  const facts = h('div', { class: 'facts' })
  const fact = (name, ...body) => facts.append(icon(...ICONS[name]), h('p', {}, ...body))
  const fill = full => {
    facts.replaceChildren()
    if (full.location) fact('place', ...(/^https?:/.test(full.location) ? linked(full.location)
      : [h('a', { href: '#', title: 'Open in Maps', onclick: event => { event.preventDefault(); native({ op: 'open', url: 'https://maps.apple.com/?q=' + encodeURIComponent(full.location) }) } }, full.location)]))
    if (full.rrule) fact('repeat', Object.fromEntries(Core.repeats)[Core.repeatOf(full.rrule)] || 'Repeats')
    if (full.with) fact('people', 'With ' + full.with)
    if (full.guests?.length) fact('people', full.guests.join('\n'))
    if (full.alerts_minutes_before?.length) fact('bell', [...new Set(full.alerts_minutes_before)].map(Core.alertLabel).join(', '))
    fact('calendar', full.calendar + (item.can_change ? '' : item.kind === 'todo' ? ' · to-do from Thoughts, change it there' : ' · read only'))
    if (full.notes) fact('text', ...linked(plain(full.notes)))
  }
  fill(item)
  const goals = item.kind === 'reminder' && (item.can_change || item.subgoals) ? subgoals(item.subgoals || [], item.can_change, list => setGoals(item, list)) : ''
  const acts = h('div', { class: 'acts' })
  if (item.can_change) {
    acts.append(h('button', { class: 'plain bad', onclick: () => remove(item) }, 'Delete'), h('span', { class: 'gap' }))
    if (item.kind === 'reminder') acts.append(h('button', { class: 'plain', onclick: () => { close(); setDone(item, !item.done) } }, item.done ? 'Not done' : 'Done'))
    if (!item.waits) acts.append(h('button', { class: 'primary', onclick: () => edit(item) }, 'Edit'))
  }
  const el = h('div', { class: 'pop info', style: colors(item) },
    h('div', { class: 'head' }, h('i'), h('div', {}, h('h2', {}, item.title), h('div', { class: 'when' }, Core.when(item, today()) + (item.invitation_not_answered ? ' · not answered yet' : '')))), goals, facts, item.can_change && acts)
  place(el, anchor)
  try {
    const full = await phone('get_entry', { id: item.id, look: true }, true)
    if (el.isConnected) { fill(full); const low = el.offsetTop + el.offsetHeight - innerHeight + 12; if (low > 0) el.style.top = Math.max(12, el.offsetTop - low) + 'px' }
  } catch (error) { if (el.isConnected && !S.away) toast(error.message) }
}

/** A question in the middle; [answers] are [text, class, value]. */
function ask(title, text, answers) {
  return new Promise(resolve => {
    let said = null
    layer(h('div', { class: 'pop ask-box' }, h('h2', {}, title), h('p', {}, text),
      h('div', { class: 'stack' }, answers.map(([label, look, value]) => h('button', { class: look, onclick: () => { said = value; close() } }, label)), h('button', { class: 'plain', onclick: close }, 'Cancel'))), true)
    onClose = () => resolve(said)
  })
}

// ---- Changes

/** Everything known of one entry (a whole series with [series]) goes through [edit]: null takes it out. */
function patch(id, edit, series) {
  const its = i => series ? i.id.split(':')[0] === id.split(':')[0] : i.id === id
  const over = list => list.flatMap(i => its(i) ? edit(i) || [] : [i])
  for (const entry of S.months.values()) entry.items = over(entry.items)
  if (S.lists) { S.lists.items = over(S.lists.items); S.lists.waiting = over(S.lists.waiting) }
}
/** A new or moved entry, until the phone has told of it itself. */
function put(item) {
  for (const month of Core.monthsIn(Core.first(item), Core.last(item))) S.months.get(month)?.items.push(item)
  if (S.lists && item.kind !== 'event') S.lists.items.push(item)
}

/** After a change, which is already on screen: what is known is old, so the phone is asked. */
async function changed(text) {
  generation++
  draw()
  for (const entry of S.months.values()) entry.at = 0
  if (S.lists) S.lists.at = 0
  if (text) toast(text)
  await refresh({ force: true })
}

/** Subgoals to tick, add and take away; [change] hears of every new list. The element's [list] is what it holds now. */
function subgoals(list, can, change = () => {}) {
  const el = h('div', { class: 'goals' })
  const set = next => { el.list = next; fill(); change(next) }
  const add = input => { const text = input.value.replace(/\s+/g, ' ').trim(); if (!text) return false; input.value = ''; set([...el.list, { text, done: false }]); el.querySelector('.new').focus(); return true }
  const fill = () => el.replaceChildren(
    h('h4', {}, 'Subgoals' + (el.list.length ? ` · ${el.list.filter(g => g.done).length} of ${el.list.length}` : '')),
    ...el.list.map((goal, n) => h('div', { class: 'goal' + (goal.done ? ' done' : '') },
      h('label', {}, h('input', { type: 'checkbox', class: 'check', checked: goal.done, disabled: !can, onchange: () => set(el.list.map((g, i) => i === n ? { ...g, done: !g.done } : g)) }), h('span', {}, goal.text)),
      can && h('button', { type: 'button', title: 'Remove', 'aria-label': 'Remove ' + goal.text, onclick: () => set(el.list.filter((_, i) => i !== n)) }, icon('M6 6l12 12M18 6L6 18')))),
    can ? h('input', { class: 'new', placeholder: 'Add a subgoal', 'aria-label': 'Add a subgoal', autocomplete: 'off',
      onkeydown: event => { if (event.key === 'Enter' && !event.isComposing && add(event.target)) event.preventDefault() } }) : '')
  /** What is typed but not added yet counts too. */
  el.finish = () => { const input = el.querySelector('.new'); if (input) add(input); return el.list }
  el.list = list
  fill()
  return el
}

/** One after the other, so that quick ticks reach the phone in their order. */
let goalsSent = Promise.resolve()
function setGoals(item, list) {
  patch(item.id, i => ({ ...i, subgoals: list.length ? list : undefined }))
  item.subgoals = list
  draw()
  const mine = goalsSent = goalsSent.then(() => phone('set_subgoals', { id: item.id, subgoals: list }, true)).then(
    () => { if (mine === goalsSent) changed() }, error => { toast('Subgoals not saved: ' + error.message); if (mine === goalsSent) changed() })
}

async function setDone(item, done) {
  try {
    patch(item.id, i => ({ ...i, done }))
    draw()
    await phone('set_done', { id: item.id, done }, true)
    await changed(done ? 'Done' : 'Not done')
  } catch (error) { patch(item.id, i => ({ ...i, done: !done })); draw(); toast(error.message) }
}

async function remove(item) {
  let guests = []
  try { guests = (await phone('get_entry', { id: item.id }, true)).guests || [] } catch (error) { return toast(error.message) }
  const note = guests.length ? ' Others are invited; they may be told.' : ''
  const scope = item.rrule ? await ask(`Delete “${item.title}”?`, 'It repeats.' + note, [['Only this time', 'danger', 'one'], ['Every time', 'danger', 'all']])
    : await ask(`Delete “${item.title}”?`, Core.when(item, today()) + '.' + note, [['Delete', 'danger', 'it']])
  if (!scope) return
  try {
    toast('Deleting…')
    await phone('delete_entry', { id: item.id, ...(item.rrule ? { scope } : {}) }, true)
    patch(item.id, () => null, scope === 'all')
    await changed('Deleted')
  } catch (error) { toast(error.message) }
}

async function edit(item) {
  let scope = null
  if (item.rrule) {
    scope = await ask(`Change “${item.title}”`, 'It repeats.', [['Only this time', 'primary', 'one'], ['Every time', 'primary', 'all']])
    if (!scope) return
  }
  try { openForm({ item: { ...item, ...await phone('get_entry', { id: item.id, look: true }, true) }, scope }) } catch (error) { toast(error.message) }
}

function openForm({ day, start, end, item, scope, draft }) {
  if (!S.cals.length) return toast('Waiting for the phone…')
  const whole = item ? Core.allDay(item) : false
  if (!item && !start) {
    // The next full hour for today, nine in the morning for another day.
    const hour = Math.min(23, Math.floor(Core.minutes(now()) / 60) + 1)
    start = Core.at(day || S.day, (day || S.day) === today() ? hour * 60 : 540)
  }
  if (item) { start = whole ? item.start + 'T09:00' : item.start; end = whole ? (item.last_day || item.start) + 'T' : item.end }
  end ||= start.slice(0, 11) // only a day: no end, and none is made up
  let kind = item?.kind || 'event'
  const longNotes = (item?.notes || '').length >= 6000
  const mine = S.cals.filter(c => c.can_change), repeat = Core.repeatOf(item?.rrule)
  const alert = item ? item.alerts_minutes_before?.[0] ?? -1 : 10
  const input = (props, value) => h('input', { ...props, value })
  const f = {
    title: input({ class: 'title', placeholder: 'Title', 'aria-label': 'Title', spellcheck: 'true', autocomplete: 'off' }, item?.title || ''),
    all: h('input', { type: 'checkbox', class: 'check', checked: whole }),
    day: input({ type: 'date', required: true, 'aria-label': 'Day' }, start.slice(0, 10)), time: input({ type: 'time', required: true, 'aria-label': 'From' }, start.slice(11)),
    endDay: input({ type: 'date', required: true, 'aria-label': 'Last day' }, end.slice(0, 10)), endTime: input({ type: 'time', 'aria-label': 'Until (empty: no end)', title: 'Empty: no end' }, end.slice(11)),
    repeat: h('select', {}, [...Core.repeats, ...(repeat === 'other' ? [['other', 'As it is now']] : [])].map(([v, t]) => h('option', { value: v }, t))),
    alert: h('select', {}, [...new Set([...Core.alerts, alert])].sort((a, b) => a - b).map(m => h('option', { value: String(m) }, Core.alertLabel(m)))),
    calendar: h('select', {}, h('option', { value: '' }, 'The usual one'), mine.map(c => h('option', { value: String(c.id) }, c.name))),
    location: input({ autocomplete: 'off', placeholder: 'Place or link' }, item?.location || ''),
    notes: h('textarea', { value: item?.notes || '', disabled: longNotes }),
  }
  const goals = item ? '' : subgoals([], true)
  f.repeat.value = repeat
  f.alert.value = String(alert)
  const kinds = h('div', { class: 'seg' }, [['event', 'Event'], ['reminder', 'Reminder']].map(([v, t]) => h('button', { type: 'button', 'data-kind': v, onclick: () => { kind = v; if (!item) f.alert.value = v === 'event' ? (f.all.checked ? '-1' : '10') : '0'; arrange() } }, t)))
  const row = (name, body, more = '') => h('label', { class: 'row' + more }, h('span', {}, name), body)
  const from = h('div', { class: 'two' }, f.day, f.time), to = h('div', { class: 'two' }, f.endDay, f.endTime)
  const rows = { all: h('label', { class: 'row' }, h('span'), h('div', { class: 'tick-row' }, f.all, 'All day')), from: row('From', from), to: row('Until', to) }
  const why = h('div', { class: 'why' }), send = h('button', { class: 'primary' }, item ? 'Save' : 'Add')
  const form = h('form', { class: 'pop', novalidate: true, onsubmit: event => { event.preventDefault(); submit() } }, f.title, !item && kinds, rows.all, rows.from, rows.to,
    scope !== 'one' && row('Repeat', f.repeat), row('Alert', f.alert), !item && mine.length > 1 && row('Calendar', f.calendar), row('Where', f.location), row('Notes', f.notes, ' top'), goals, why,
    h('div', { class: 'acts' }, item?.guests?.length ? h('span', { style: { color: 'var(--muted)' } }, 'Others are invited') : '', h('span', { class: 'gap' }), h('button', { type: 'button', class: 'plain', onclick: close }, 'Cancel'), send))

  function arrange() {
    const reminder = kind === 'reminder', all = f.all.checked && !reminder
    for (const b of kinds.children) b.classList.toggle('on', b.dataset.kind === kind)
    rows.all.style.display = reminder ? 'none' : ''
    rows.to.style.display = reminder ? 'none' : ''
    if (goals) goals.style.display = reminder ? '' : 'none'
    rows.from.firstElementChild.textContent = reminder ? 'When' : 'From'
    for (const [box, field] of [[from, f.time], [to, f.endTime]]) { box.classList.toggle('whole', all); field.style.display = all ? 'none' : '' }
  }
  f.all.addEventListener('change', () => { if (!item) f.alert.value = f.all.checked ? '-1' : '10'; arrange() })
  // The end moves along with the start, so it stays as long as it was.
  let begin = start
  const moved = () => {
    if (!f.day.value || !f.time.value) return
    const next = `${f.day.value}T${f.time.value}`
    if (f.endDay.value) { const e = Core.plus(`${f.endDay.value}T${f.endTime.value || begin.slice(11)}`, Core.length(begin, next)); f.endDay.value = e.slice(0, 10); if (f.endTime.value) f.endTime.value = e.slice(11) }
    begin = next
  }
  f.day.addEventListener('change', moved)
  f.time.addEventListener('change', moved)

  function values() {
    const all = f.all.checked && kind === 'event', day = f.day.value
    return {
      title: f.title.value.trim(), location: f.location.value.trim(), notes: f.notes.value.trim(), alert_minutes: +f.alert.value,
      start: all ? day : `${day}T${f.time.value}`, end: kind === 'reminder' ? '' : all ? f.endDay.value : f.endTime.value ? `${f.endDay.value}T${f.endTime.value}` : `${day}T${f.time.value}`,
      rrule: f.repeat.value === 'other' || (item && f.repeat.value === repeat && day === start.slice(0, 10)) ? item.rrule || '' : Core.rrule(f.repeat.value, day),
    }
  }
  const was = item && values()

  async function submit() {
    if (send.disabled) return
    const v = values()
    const wrong = !v.title ? 'Give it a title.' : !f.day.value || (v.start.length > 10 && !f.time.value) ? 'Choose a day and a time.' : v.end && v.end < v.start ? 'It ends before it starts.' : ''
    why.textContent = wrong
    if (wrong) { if (!v.title) f.title.focus(); return }
    send.disabled = true
    try {
      if (item) {
        const change = Core.changes(was, v)
        if (scope === 'one') delete change.rrule
        if (!Object.keys(change).length) return close()
        const { after } = await phone('update_entry', { id: item.id, ...(scope ? { scope } : {}), ...change }, true)
        if (after?.id && !after.rrule) { patch(item.id, () => null); put({ color: item.color, calendar_id: item.calendar_id, can_change: true, ...after }) }
      } else {
        const { rrule, end, ...rest } = v, steps = kind === 'reminder' ? goals.finish() : []
        const made = await phone('create_entry', { kind, ...rest, ...(end ? { end } : {}), ...(rrule ? { rrule } : {}), ...(steps.length ? { subgoals: steps.map(g => g.text) } : {}), ...(f.calendar.value ? { calendar: +f.calendar.value } : {}) }, true)
        const cal = S.cals.find(c => c.name === made.calendar)
        if (!rrule) put({ id: made.id, kind, title: v.title, start: v.start, ...(v.start.length === 10 ? { last_day: v.end }  : v.end > v.start ? { end: v.end } : {}), location: v.location, notes: v.notes, ...(steps.length ? { subgoals: steps } : {}), calendar: made.calendar, calendar_id: cal?.id, color: cal?.color, can_change: true })
      }
      close()
      if (v.start.slice(0, 10) < range()[0] || v.start.slice(0, 10) > range()[1]) { S.day = v.start.slice(0, 10); S.mini = Core.monthOf(S.day); draw(true) }
      await changed(item ? 'Saved' : kind === 'reminder' ? 'Reminder added' : 'Added')
    } catch (error) { why.textContent = error.message; send.disabled = false }
  }

  layer(form, true)
  onClose = () => draft?.remove()
  arrange()
  f.title.focus()
}

// ---- Search

let searchTimer, searching = 0
async function search(query) {
  if (!query) { searching++; S.found = null; return draw(true) }
  const mine = ++searching, day = today()
  S.found = { query, items: [], loading: true }
  draw(true)
  try {
    const ask = (from, to) => phone('list_entries', { from, to, query, limit: 400, look: true }, true)
    const before = await ask(Core.add(day, -366), Core.add(day, -1))
    if (mine !== searching) return
    const after = await ask(day, Core.add(day, 366))
    if (mine !== searching) return
    S.found = { query, items: [...new Map([...before.items, ...after.items].map(i => [i.id, i])).values()].filter(visible) }
  } catch (error) {
    if (mine !== searching) return
    // The phone is away: at least what is kept here.
    const words = query.toLowerCase().split(/\s+/), all = new Map()
    for (const { items } of S.months.values()) for (const i of items) if (visible(i) && words.every(w => `${i.title} ${i.location || ''} ${i.notes || ''}`.toLowerCase().includes(w))) all.set(i.id, i)
    S.found = { query, items: [...all.values()].sort(Core.order) }
    toast(error.message)
  }
  draw(true)
}
const field = $('find').querySelector('input')
field.addEventListener('input', () => { clearTimeout(searchTimer); searchTimer = setTimeout(() => search(field.value.trim()), field.value.trim() ? 350 : 0) })

// ---- Moving about

function step(n) {
  if (S.view === 'reminders' || S.found) return
  if (S.view === 'month') { const m = Core.addMonths(Core.monthOf(S.day), n); show({ day: m === Core.monthOf(today()) ? today() : m + '-01' }) }
  else show({ day: Core.add(S.day, n * { day: 1, week: 7, schedule: 28 }[S.view]) })
}
/** From the menu bar and the keyboard. */
function menu(what) {
  if (what === 'new') return openForm({})
  if (what === 'find') { close(); field.focus(); return field.select() }
  if (what === 'today') return show({ day: today() })
  if (what === 'refresh') return refresh({ force: true, patient: true })
  show({ view: what })
}
/** Back at the window: the user may have come from the phone. */
function wake() { for (const e of [...S.months.values(), S.lists]) if (e && Date.now() - e.at > 30000) e.at = 0; drawAgain(); refresh() }
/** The line at now, and midnight. */
function drawAgain() { if (!$('layer').className && !document.querySelector('.draft')) draw() }

$('new').onclick = () => menu('new')
$('today').onclick = () => menu('today')
$('prev').onclick = () => step(-1)
$('next').onclick = () => step(1)
$('sync').onclick = () => menu('refresh')
$('views').onclick = event => event.target.dataset.view && show({ view: event.target.dataset.view })
addEventListener('keydown', event => {
  if (event.key === 'Escape') { if ($('layer').className) close(); else if (S.found) { field.value = ''; field.blur(); search('') } return }
  if (event.metaKey || event.ctrlKey || event.altKey || $('layer').className || /INPUT|SELECT|TEXTAREA/.test(event.target.tagName)) return
  const run = { ArrowLeft: () => step(-1), ArrowRight: () => step(1), t: () => menu('today'), n: () => menu('new'), d: () => menu('day'), w: () => menu('week'), m: () => menu('month'), s: () => menu('schedule'), r: () => menu('reminders'), '/': () => menu('find') }[event.key]
  if (run) { event.preventDefault(); run() }
})
// The window moves by its empty parts, as there is no title bar.
addEventListener('mousedown', event => {
  if (event.button || event.target.closest('button, input, label, #layer.on, #view, #mini, #cals')) return
  native({ op: event.detail === 2 ? 'zoom' : 'drag' }).catch(() => {})
})
setInterval(() => { if (!document.hidden) { drawAgain(); refresh() } }, 60000)

;(async () => {
  const kept = await load('settings')
  if (kept) Object.assign(S, { view: kept.view || S.view, shown: kept.shown || {}, reminders: !!kept.reminders })
  S.cals = await load('calendars') || []
  drawCalendars()
  await show()
})()
