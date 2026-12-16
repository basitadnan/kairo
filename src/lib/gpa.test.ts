import test from 'node:test'
import assert from 'node:assert/strict'
import { courseGrades, currentGpa, DEFAULT_BANDS, bandFor } from './gpa.ts'
import type { Course } from './types'

const course = (name: string, markPct: number | undefined, credits?: number): Course => ({
  id: name.toLowerCase().replace(/\s+/g, '-'),
  createdAt: 0,
  updatedAt: 0,
  deleted: 0,
  name,
  color: 'blue',
  credits,
  markPct,
})

test('DEFAULT_BANDS follow the COMSATS scale thresholds', () => {
  const points = (pct: number) => bandFor(pct, DEFAULT_BANDS)?.points
  const letter = (pct: number) => bandFor(pct, DEFAULT_BANDS)?.letter
  assert.deepEqual([letter(85), points(85)], ['A', 4.0])
  assert.deepEqual([letter(84.9), points(84.9)], ['A-', 3.66])
  assert.deepEqual([letter(80), points(80)], ['A-', 3.66])
  assert.deepEqual([letter(79.9), points(79.9)], ['B+', 3.33])
  assert.deepEqual([letter(75), points(75)], ['B+', 3.33])
  assert.deepEqual([letter(74.9), points(74.9)], ['B', 3.0])
  assert.deepEqual([letter(71), points(71)], ['B', 3.0])
  assert.deepEqual([letter(70.9), points(70.9)], ['B-', 2.66])
  assert.deepEqual([letter(68), points(68)], ['B-', 2.66])
  assert.deepEqual([letter(67.9), points(67.9)], ['C+', 2.33])
  assert.deepEqual([letter(64), points(64)], ['C+', 2.33])
  assert.deepEqual([letter(63.9), points(63.9)], ['C', 2.0])
  assert.deepEqual([letter(61), points(61)], ['C', 2.0])
  assert.deepEqual([letter(60.9), points(60.9)], ['C-', 1.66])
  assert.deepEqual([letter(58), points(58)], ['C-', 1.66])
  assert.deepEqual([letter(57.9), points(57.9)], ['D+', 1.33])
  assert.deepEqual([letter(54), points(54)], ['D+', 1.33])
  assert.deepEqual([letter(53.9), points(53.9)], ['D', 1.0])
  assert.deepEqual([letter(50), points(50)], ['D', 1.0])
  assert.deepEqual([letter(49.9), points(49.9)], ['F', 0])
})

test('courseGrades maps every marked subject to letter and grade points', () => {
  const courses = [course('A', 95), course('B', 84), course('C', 30), course('D', undefined), course('E', 70)]
  const grades = courseGrades(courses, DEFAULT_BANDS)
  assert.deepEqual(
    grades.map((g) => [g.course.name, g.pct, g.letter, g.points]),
    [
      ['A', 95, 'A', 4],
      ['B', 84, 'A-', 3.66],
      ['C', 30, 'F', 0],
      ['E', 70, 'B-', 2.66],
    ],
  )
})

test('courseGrades skips deleted courses and handles missing marks', () => {
  const deleted = { ...course('Gone', 90), deleted: 1 as const }
  assert.deepEqual(courseGrades([deleted], DEFAULT_BANDS), [])
  assert.deepEqual(courseGrades([course('NoMark', undefined)], DEFAULT_BANDS), [])
})

test('currentGpa is a plain average when no subject has credits', () => {
  const courses = [course('A', 95), course('B', 86), course('C', 30)]
  // 4.0 + 4.0 + 0 = 8 / 3 = 2.6666… → 2.67
  assert.deepEqual(currentGpa(courses, DEFAULT_BANDS), { gpa: 2.67, gradedCount: 3, weighted: false, totalCredits: 0 })
})

test('currentGpa is credit-weighted (honor points ÷ credit hours)', () => {
  const courses = [course('A', 95, 3), course('B', 61, 1)]
  // (4.0*3 + 2.0*1) / 4 = 3.5
  assert.deepEqual(currentGpa(courses, DEFAULT_BANDS), { gpa: 3.5, gradedCount: 2, weighted: true, totalCredits: 4 })
  // heavier low grade drags it down more
  const heavier = currentGpa([course('A', 95, 1), course('B', 61, 3)], DEFAULT_BANDS)
  assert.deepEqual(heavier, { gpa: 2.5, gradedCount: 2, weighted: true, totalCredits: 4 })
})

test('currentGpa is null without any marks', () => {
  assert.deepEqual(currentGpa([course('A', undefined), course('B', undefined, 3)], DEFAULT_BANDS), {
    gpa: null,
    gradedCount: 0,
    weighted: false,
    totalCredits: 0,
  })
})

test('currentGpa follows custom bands', () => {
  const bands = [
    { letter: 'HD', minPct: 85, points: 4.0 },
    { letter: 'P', minPct: 50, points: 2.0 },
    { letter: 'F', minPct: 0, points: 0 },
  ]
  assert.equal(currentGpa([course('A', 86), course('B', 55)], bands).gpa, 3)
})
