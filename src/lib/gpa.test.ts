import test from 'node:test'
import assert from 'node:assert/strict'
import { courseGrades, currentGpa, DEFAULT_BANDS } from './gpa.ts'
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

test('courseGrades maps every marked subject to letter and grade points', () => {
  const courses = [course('A', 95), course('B', 86), course('C', 30), course('D', undefined), course('E', 70)]
  const grades = courseGrades(courses, DEFAULT_BANDS)
  assert.deepEqual(
    grades.map((g) => [g.course.name, g.pct, g.letter, g.points]),
    [
      ['A', 95, 'A+', 4],
      ['B', 86, 'A', 3.7],
      ['C', 30, 'F', 0],
      ['E', 70, 'B', 2.7],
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
  // 4.0 + 3.7 + 0 = 7.7 / 3 = 2.5666… → 2.57
  assert.deepEqual(currentGpa(courses, DEFAULT_BANDS), { gpa: 2.57, gradedCount: 3, weighted: false, totalCredits: 0 })
})

test('currentGpa stays credit-weighted when credits are set', () => {
  const courses = [course('A', 95, 3), course('B', 70, 1)]
  // (4.0*3 + 2.7*1) / 4 = 3.675 → 3.68
  assert.deepEqual(currentGpa(courses, DEFAULT_BANDS), { gpa: 3.68, gradedCount: 2, weighted: true, totalCredits: 4 })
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
