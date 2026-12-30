'use strict'
/* The parts of Tempo for the Mac that only compute: days, lanes, repeats, words. No page, no phone. Tested by tests/core.test.js.
 * Times are the phone's local ones, as text ("2026-12-28T19:00"); a day is "2026-12-28". */
const Core = (() => {
  const DAY = 86400000
  const pad = n => String(n).padStart(2, '0')
  const utc = day => Date.UTC(+day.slice(0, 4), +day.slice(5, 7) - 1, +day.slice(8, 10))
  const dayOf = ms => new Date(ms).toISOString().slice(0, 10)
  const add = (day, n) => dayOf(utc(day) + n * DAY)
  const between = (a, b) => Math.round((utc(b) - utc(a)) / DAY)
  /** 0 is Monday. */
  const weekday = day => (new Date(utc(day)).getUTCDay() + 6) % 7
  const monday = day => add(day, -weekday(day))
  const monthOf = day => day.slice(0, 7)
  const addMonths = (month, n) => {
    const m = +month.slice(0, 4) * 12 + +month.slice(5, 7) - 1 + n
    return `${Math.floor(m / 12)}-${pad(m % 12 + 1)}`
  }
  const lastDay = month => add(addMonths(month, 1) + '-01', -1)
  const monthsIn = (from, to) => {
    const list = []
    for (let m = monthOf(from); m <= monthOf(to); m = addMonths(m, 1)) list.push(m)
    return list
  }
  const local = date => `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`

  const minutes = time => +time.slice(11, 13) * 60 + +time.slice(14, 16)
  const at = (day, mins) => {
    const d = add(day, Math.floor(mins / 1440)), m = ((mins % 1440) + 1440) % 1440
    return `${d}T${pad(Math.floor(m / 60))}:${pad(m % 60)}`
  }
  const plus = (time, mins) => at(time.slice(0, 10), minutes(time) + mins)
  /** Minutes from one time to another. */
  const length = (a, b) => between(a.slice(0, 10), b.slice(0, 10)) * 1440 + minutes(b) - minutes(a)

  const allDay = item => !!item.start && item.start.length === 10
  const first = item => item.start.slice(0, 10)
  /** The last day it is on; one that ends at midnight does not reach into the next day. */
  const last = item => {
    if (allDay(item)) return item.last_day || first(item)
    if (!item.end) return first(item)
    const end = item.end.slice(0, 10)
    return end > first(item) && item.end.endsWith('T00:00') ? add(end, -1) : end
  }
  /** An evening that ends after midnight stays on the day it starts. */
  const lastShown = item => !allDay(item) && item.end && length(item.start, item.end) < 1440 ? first(item) : last(item)
  const order = (a, b) => (allDay(b) - allDay(a)) || a.start.localeCompare(b.start) || a.title.toLowerCase().localeCompare(b.title.toLowerCase())

  /** Chips of the [days] from [start]: each on columns from–to in a lane; bars first and the longer ones on top. */
  function lanes(items, start, days) {
    const end = add(start, days - 1), taken = []
    return items.map(item => ({ item, a: first(item), b: lastShown(item) }))
      .filter(s => s.b >= start && s.a <= end)
      .sort((x, y) => ((x.a === x.b) - (y.a === y.b)) || (x.a === x.b ? 0 : x.a.localeCompare(y.a) || between(y.a, y.b) - between(x.a, x.b)) || order(x.item, y.item))
      .map(s => {
        const from = Math.max(0, between(start, s.a)), to = Math.min(days - 1, between(start, s.b))
        let lane = taken.findIndex(row => !row.slice(from, to + 1).some(Boolean))
        if (lane < 0) lane = taken.push(new Array(days).fill(false)) - 1
        taken[lane].fill(true, from, to + 1)
        return { item: s.item, from, to, lane, before: s.a < start, after: s.b > end }
      })
  }

  /** What fits in [rows] lanes, and per column how many do not (their row says "3 more"). */
  function fit(chips, rows, days = 7) {
    const over = new Array(days).fill(0)
    if (!chips.some(c => c.lane >= rows)) return { chips, over }
    const out = new Set(chips.filter(c => c.lane >= rows))
    const covers = (c, d) => c.from <= d && d <= c.to
    for (let again = true; again;) {
      again = false
      for (const c of chips) if (!out.has(c) && c.lane === rows - 1 && [...out].some(o => { for (let d = c.from; d <= c.to; d++) if (covers(o, d)) return true; return false })) { out.add(c); again = true }
    }
    for (const c of out) for (let d = c.from; d <= c.to; d++) over[d]++
    return { chips: chips.filter(c => !out.has(c)), over }
  }

  /** The timed entries of [day] with their place side by side: top and height in minutes, column and columns. */
  function columns(items, day, least = 25) {
    const list = items.filter(i => !allDay(i) && first(i) <= day && last(i) >= day && !(i.end && length(i.start, i.end) >= 1440))
      .map(item => {
        const top = first(item) < day ? 0 : minutes(item.start)
        const end = !item.end ? top : item.end.slice(0, 10) > day ? 1440 : minutes(item.end)
        return { item, top, end, low: Math.max(end, top + least) }
      })
      .sort((a, b) => a.top - b.top || b.low - a.low)
    let group = [], until = -1
    const close = () => {
      const n = Math.max(0, ...group.map(g => g.column)) + 1
      for (const g of group) {
        g.columns = n
        // It may be as wide as the free columns beside it.
        g.span = 1
        while (g.column + g.span < n && !group.some(o => o.column === g.column + g.span && o.top < g.low && g.top < o.low)) g.span++
      }
      group = []
    }
    for (const e of list) {
      if (e.top >= until) close()
      let column = 0
      while (group.some(g => g.column === column && g.low > e.top)) column++
      e.column = column
      group.push(e)
      until = Math.max(until, e.low)
    }
    close()
    return list
  }

  const DAYS = ['MO', 'TU', 'WE', 'TH', 'FR', 'SA', 'SU']
  const repeats = [['', 'Does not repeat'], ['daily', 'Every day'], ['weekdays', 'Every weekday (Mon–Fri)'], ['weekly', 'Every week'], ['monthly', 'Every month'], ['yearly', 'Every year']]
  function rrule(repeat, day) {
    return { daily: 'FREQ=DAILY', weekdays: 'FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR', weekly: 'FREQ=WEEKLY;BYDAY=' + DAYS[weekday(day)],
      monthly: 'FREQ=MONTHLY;BYMONTHDAY=' + +day.slice(8), yearly: 'FREQ=YEARLY' }[repeat] || ''
  }
  /** The choice a rule is; "other" for one Tempo can't write (an end date, every two weeks…): it is kept as it is. */
  function repeatOf(rule) {
    if (!rule) return ''
    const part = Object.fromEntries(rule.toUpperCase().split(';').map(p => p.split('=')))
    if (Object.keys(part).some(k => !['FREQ', 'BYDAY', 'BYMONTHDAY', 'WKST', 'INTERVAL'].includes(k)) || (part.INTERVAL || '1') !== '1') return 'other'
    const days = part.BYDAY ? part.BYDAY.split(',').sort().join() : ''
    if (part.FREQ === 'WEEKLY') return days === 'FR,MO,TH,TU,WE' ? 'weekdays' : days.includes(',') ? 'other' : 'weekly'
    return days ? 'other' : { DAILY: 'daily', MONTHLY: 'monthly', YEARLY: 'yearly' }[part.FREQ] || 'other'
  }

  const alerts = [-1, 0, 5, 10, 30, 60, 120, 1440, 2880, 10080]
  function alertLabel(m) {
    if (m < 0) return 'No alert'
    if (m === 0) return 'At the time'
    const [n, unit] = m % 10080 === 0 ? [m / 10080, 'week'] : m % 1440 === 0 ? [m / 1440, 'day'] : m % 60 === 0 ? [m / 60, 'hour'] : [m, 'minute']
    return `${n} ${unit}${n === 1 ? '' : 's'} before`
  }

  const WEEKDAYS = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday']
  const MONTHS = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December']
  const monthName = month => MONTHS[+month.slice(5, 7) - 1]
  const short = day => `${WEEKDAYS[weekday(day)].slice(0, 3)} ${+day.slice(8)} ${monthName(day).slice(0, 3)}`
  function heading(day, today) {
    const text = short(day) + (day.slice(0, 4) === today.slice(0, 4) ? '' : ' ' + day.slice(0, 4))
    return (['Yesterday · ', 'Today · ', 'Tomorrow · '][between(today, day) + 1] || '') + text
  }
  /** The title of what is on screen: "December 2026", or "Dec 2026 – Jan 2027". */
  function span(a, b) {
    if (monthOf(a) === monthOf(b)) return `${monthName(a)} ${a.slice(0, 4)}`
    const s = m => monthName(m).slice(0, 3)
    return a.slice(0, 4) === b.slice(0, 4) ? `${s(a)} – ${s(b)} ${b.slice(0, 4)}` : `${s(a)} ${a.slice(0, 4)} – ${s(b)} ${b.slice(0, 4)}`
  }
  /** When an entry is, in words, for its card. */
  function when(item, today) {
    if (!item.start) return item.waits || ''
    const day = d => `${WEEKDAYS[weekday(d)]}, ${+d.slice(8)} ${monthName(d)}` + (d.slice(0, 4) === today.slice(0, 4) ? '' : ' ' + d.slice(0, 4))
    const a = first(item)
    if (allDay(item)) return item.last_day && item.last_day > a ? `${short(a)} – ${day(item.last_day)}` : day(a) + ' · All day'
    if (!item.end) return `${day(a)} · ${item.start.slice(11)}`
    return item.end.slice(0, 10) === a ? `${day(a)} · ${item.start.slice(11)} – ${item.end.slice(11)}`
      : `${short(a)}, ${item.start.slice(11)} – ${short(item.end.slice(0, 10))}, ${item.end.slice(11)}`
  }
  /** The time in a list on [day]. */
  function timeOn(item, day) {
    if (allDay(item)) return 'All day'
    if (!item.end) return item.start.slice(11)
    const a = first(item), b = last(item)
    if (a === b || lastShown(item) === a) return `${item.start.slice(11)} – ${item.end.slice(11)}`
    return day === a ? 'From ' + item.start.slice(11) : day === b ? 'Until ' + item.end.slice(11) : 'All day'
  }

  /** Dark or light letters on a colour. */
  function ink(color) {
    const part = i => { const v = parseInt(color.slice(i, i + 2), 16) / 255; return v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4 }
    return 0.2126 * part(1) + 0.7152 * part(3) + 0.0722 * part(5) > 0.42 ? '#1b2422' : '#ffffff'
  }

  /** The Reminders list: overdue, then by day; a series once, at its next time; done ones left out unless asked. */
  function agenda(items, now, showDone) {
    const seen = new Set(), today = now.slice(0, 10), groups = new Map()
    const late = i => !i.done && (allDay(i) ? last(i) < today : i.start < now)
    for (const item of [...items].sort(order).sort((a, b) => first(a).localeCompare(first(b)))) {
      if (item.done && !(showDone && first(item) >= add(today, -14))) continue
      if (item.rrule) {
        const series = item.id.split(':')[0]
        if (first(item) < today || seen.has(series)) continue
        seen.add(series)
      }
      const group = late(item) && first(item) < today ? 'Overdue' : first(item)
      if (!groups.has(group)) groups.set(group, [])
      groups.get(group).push(item)
    }
    return [...groups].sort(([a], [b]) => (b === 'Overdue') - (a === 'Overdue') || a.localeCompare(b))
  }

  /** Only what changed between two forms, as update_entry wants it. */
  function changes(was, now) {
    const out = {}
    for (const key of ['title', 'location', 'notes', 'alert_minutes']) if (now[key] !== was[key]) out[key] = now[key]
    if (now.start !== was.start || now.end !== was.end) { out.start = now.start; if (now.end) out.end = now.end }
    if (now.rrule !== was.rrule) { out.rrule = now.rrule; out.start = now.start; if (now.end) out.end = now.end }
    return out
  }

  /** "1 of 3 · next: Buy glue", under a reminder. */
  function goals(list) {
    const next = list.find(g => !g.done)
    return next ? `${list.filter(g => g.done).length} of ${list.length} · next: ${next.text}` : list.length === 1 ? 'Subgoal done' : `All ${list.length} subgoals done`
  }

  return { goals, DAY, WEEKDAYS, add, between, weekday, monday, monthOf, addMonths, lastDay, monthsIn, local, minutes, at, plus, length, allDay, first, last,
    lastShown, order, lanes, fit, columns, repeats, rrule, repeatOf, alerts, alertLabel, monthName, short, heading, span, when, timeOn, ink, agenda, changes }
})()
if (typeof module !== 'undefined') module.exports = Core
