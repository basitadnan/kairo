import test from 'node:test'
import assert from 'node:assert/strict'
import {
  computeMarksPct,
  isPortalAttendanceId,
  markComponent,
  matchSlotFor,
  normalizeCourseName,
  parsePortalDate,
  parsePortalTimeMin,
  planMarkImport,
  portalAttendanceId,
  portalAttendanceStatus,
  PORTAL_COURSE_ALIASES,
} from './portalImport.ts'
import type { ClassSlot } from './types'
import type { PortalRecord } from './portal'

const slot = (over: Partial<ClassSlot>): ClassSlot => ({
  id: 'slot-1',
  createdAt: 0,
  updatedAt: 0,
  deleted: 0,
  courseId: 'c1',
  dayOfWeek: 1, // Monday
  startMin: 750,
  endMin: 900,
  kind: 'lecture',
  validFrom: '2026-09-01',
  ...over,
})

const mark = (section: string, obtained: string, total: string, title = 'Item'): PortalRecord => ({
  key: `mark:${section}|${title}`,
  kind: 'mark',
  fields: { section, title, obtained, total, date: 'Monday, 21 September 2026' },
})

test('parsePortalDate reads portal attendance and marks date formats', () => {
  assert.equal(parsePortalDate('Dec 07, 2026 · 12:30 PM'), '2026-12-07')
  assert.equal(parsePortalDate('Friday, 30 October 2026'), '2026-10-30')
  assert.equal(parsePortalDate('07 Dec 2026'), '2026-12-07')
  assert.equal(parsePortalDate('2026-12-07T09:00:00'), '2026-12-07')
  assert.equal(parsePortalDate('Dec 07, 2026\u00a0·\u00a012:30 PM'), '2026-12-07')
  assert.equal(parsePortalDate('Feb 30, 2026'), undefined)
  assert.equal(parsePortalDate('Mon 01, 2026 09:00 AM'), undefined)
  assert.equal(parsePortalDate(''), undefined)
})

test('parsePortalTimeMin reads 12h clock times', () => {
  assert.equal(parsePortalTimeMin('Dec 07, 2026 · 12:30 PM'), 750)
  assert.equal(parsePortalTimeMin('Dec 07, 2026 · 2:00 PM'), 840)
  assert.equal(parsePortalTimeMin('12:00 AM'), 0)
  assert.equal(parsePortalTimeMin('12:00 PM'), 720)
  assert.equal(parsePortalTimeMin('09:05 AM'), 545)
  assert.equal(parsePortalTimeMin('Dec 07, 2026'), undefined)
  assert.equal(parsePortalTimeMin('13:00 PM'), undefined)
})

test('portalAttendanceStatus maps only known status kinds', () => {
  assert.equal(portalAttendanceStatus('present'), 'present')
  assert.equal(portalAttendanceStatus('Absent'), 'absent')
  assert.equal(portalAttendanceStatus('late'), 'late')
  assert.equal(portalAttendanceStatus('leave'), undefined)
  assert.equal(portalAttendanceStatus(''), undefined)
})

test('portalAttendanceId is deterministic and distinct per row', () => {
  const a = portalAttendanceId('c1', '2026-12-07', 'Class', 'Dec 07, 2026 · 12:30 PM')
  const b = portalAttendanceId('c1', '2026-12-07', 'Class', 'Dec 07, 2026 · 12:30 PM')
  const c = portalAttendanceId('c1', '2026-12-07', 'Lab', 'Dec 07, 2026 · 12:30 PM')
  const d = portalAttendanceId('c1', '2026-12-07', 'Class', 'Dec 07, 2026 · 2:00 PM')
  assert.equal(a, b)
  assert.notEqual(a, c)
  assert.notEqual(a, d)
  assert.ok(isPortalAttendanceId(a))
  assert.ok(!isPortalAttendanceId('att-slot-1-2026-12-07'))
})

test('matchSlotFor matches course, weekday, start minute and validity window', () => {
  const slots = [
    slot({ id: 'mon-1230' }),
    slot({ id: 'mon-1400', startMin: 840 }),
    slot({ id: 'tue-1230', dayOfWeek: 2 }),
    slot({ id: 'other-course', courseId: 'c2' }),
    slot({ id: 'deleted', deleted: 1 }),
    slot({ id: 'ended', validTo: '2026-11-30' }),
  ]
  // 2026-12-07 is a Monday
  assert.equal(matchSlotFor(slots, 'c1', '2026-12-07', 750)?.id, 'mon-1230')
  assert.equal(matchSlotFor(slots, 'c1', '2026-12-07', 840)?.id, 'mon-1400')
  assert.equal(matchSlotFor(slots, 'c1', '2026-12-07', 751), undefined)
  assert.equal(matchSlotFor(slots, 'c1', '2026-12-07', undefined), undefined)
  assert.equal(matchSlotFor(slots, 'c2', '2026-12-07', 750)?.id, 'other-course')
  // slot ended before this date
  assert.equal(matchSlotFor([slot({ validTo: '2026-11-30' })], 'c1', '2026-12-07', 750), undefined)
  // slot not yet valid
  assert.equal(matchSlotFor([slot({ validFrom: '2027-01-01' })], 'c1', '2026-12-07', 750), undefined)
})

test('markComponent maps portal section heads to COMSATS components', () => {
  assert.equal(markComponent('Quizzes'), 'quizzes')
  assert.equal(markComponent('Assignments'), 'assignments')
  assert.equal(markComponent('Midterm Marks'), 'midterm')
  assert.equal(markComponent('Final Marks'), 'final')
  assert.equal(markComponent('Lab Assignments'), 'labAssignments')
  assert.equal(markComponent('Lab Midterm Marks'), 'labMidterm')
  assert.equal(markComponent('Lab Final Marks'), 'labFinal')
  assert.equal(markComponent('Sessional'), undefined)
  assert.equal(markComponent(''), undefined)
})

test('computeMarksPct uses COMSATS theory weights when every component is posted', () => {
  const records = [
    mark('Quizzes', '8.0', '10.0', 'Quiz 1'),
    mark('Quizzes', '9.5', '10.0', 'Quiz 2'), // 87.5%
    mark('Assignments', '9.0', '10.0'), // 90%
    mark('Midterm Marks', '28.0', '30.0'), // 93.33%
    mark('Final Marks', '40.0', '50.0'), // 80%
  ]
  // .15*87.5 + .10*90 + .25*93.333 + .50*80 = 85.458 → 85
  assert.equal(computeMarksPct(records), 85)
})

test('computeMarksPct renormalises over posted components (no final yet)', () => {
  const records = [
    mark('Quizzes', '8.0', '10.0', 'Quiz 1'),
    mark('Quizzes', '9.5', '10.0', 'Quiz 2'), // 87.5%, weight .15
    mark('Assignments', '9.0', '10.0'), // 90%, weight .10
    mark('Midterm Marks', '28.0', '30.0'), // 93.33%, weight .25
  ]
  // (13.125 + 9 + 23.333) / 0.5 = 90.917 → 91
  assert.equal(computeMarksPct(records), 91)
})

test('computeMarksPct blends theory and lab by credit hours', () => {
  const records = [
    mark('Quizzes', '7', '10'),
    mark('Assignments', '7', '10'),
    mark('Midterm Marks', '7', '10'), // theory 70%
    mark('Lab Assignments', '9', '10'),
    mark('Lab Midterm Marks', '9', '10'),
    mark('Lab Final Marks', '9', '10'), // lab 90%
  ]
  assert.equal(computeMarksPct(records, 4), 75) // .75*70 + .25*90
  assert.equal(computeMarksPct(records, 3), 77) // .67*70 + .33*90 = 76.6 → 77
  assert.equal(computeMarksPct(records, 2), 80) // 50/50
  assert.equal(computeMarksPct(records), 77) // missing credits count as 3
})

test('computeMarksPct ignores unknown sections and junk rows, clamps 0–100', () => {
  const records = [
    mark('Sessional', '10', '10'),
    mark('Quizzes', '', ''),
    mark('Quizzes', 'abc', '10'),
    mark('Quizzes', '5', '0'),
    mark('Quizzes', '5', '10'), // 50%
    { key: 'attendance_summary:Class', kind: 'attendance_summary', fields: { percentage: '50' } },
  ]
  assert.equal(computeMarksPct(records), 50)
  assert.equal(computeMarksPct([]), undefined)
  assert.equal(computeMarksPct([mark('Sessional', '10', '10')]), undefined)
  assert.equal(computeMarksPct([mark('Quizzes', '12', '10')]), 100)
})

test('planMarkImport fills empty marks, updates its own, never overrides manual marks', () => {
  assert.deepEqual(planMarkImport(undefined, undefined, 88), { write: 88, remember: 88 })
  assert.deepEqual(planMarkImport(80, 80, 88), { write: 88, remember: 88 })
  assert.deepEqual(planMarkImport(80, 80, 80), {})
  // user typed their own mark after the import wrote 80
  assert.deepEqual(planMarkImport(72, 80, 88), {})
  // never touched by portal: existing manual mark stays
  assert.deepEqual(planMarkImport(72, undefined, 88), {})
  assert.deepEqual(planMarkImport(undefined, undefined, undefined), {})
})

test('normalizeCourseName matches portal names case- and space-insensitively', () => {
  assert.equal(normalizeCourseName('  Islamic  Studies '), 'islamic studies')
  assert.equal(normalizeCourseName('Fehm ul Quran\u00a0'), 'fehm ul quran')
  assert.equal(normalizeCourseName('A') === normalizeCourseName('a'), true)
})

test('PORTAL_COURSE_ALIASES keys and targets are normalized course names', () => {
  for (const [from, to] of Object.entries(PORTAL_COURSE_ALIASES)) {
    assert.equal(from, normalizeCourseName(from))
    assert.equal(to, normalizeCourseName(to))
    assert.notEqual(from, to)
  }
  assert.equal(PORTAL_COURSE_ALIASES[normalizeCourseName('Fehm ul Quran- I')], normalizeCourseName('Understanding of Holy Quran\u2013I (Fehm-e-Quran\u2013I)'))
  assert.equal(PORTAL_COURSE_ALIASES[normalizeCourseName('Fehm ul Quran-I')], normalizeCourseName('Understanding of Holy Quran\u2013I (Fehm-e-Quran\u2013I)'))
  assert.equal(PORTAL_COURSE_ALIASES[normalizeCourseName('Introduction to Management')], 'fundamentals of management')
  assert.equal(PORTAL_COURSE_ALIASES[normalizeCourseName('Marketing')], 'fundamentals of marketing')
})
