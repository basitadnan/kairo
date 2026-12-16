import { getSetting, setSetting } from './db'
import type { Course } from './types'

/**
 * GPA tracker — percentage marks converted to grade points via an editable
 * band table. Bands live in settings as JSON so users can match their own
 * institution's scale; `computeGpa` is the only math the UI needs.
 */

export interface GradeBand {
  letter: string
  minPct: number // lowest percentage that earns this band
  points: number // grade points on a 4.0 scale
}

export const GPA_BANDS_KEY = 'gpa.bands'
const GPA_BANDS_VERSION_KEY = 'gpa.bandsVersion'
const GPA_BANDS_VERSION = '2'

/** COMSATS grading scale (comsatsplus.com/calculator): A ≥85 4.00 … D ≥50 1.00, F 0.00. */
export const DEFAULT_BANDS: GradeBand[] = [
  { letter: 'A', minPct: 85, points: 4.0 },
  { letter: 'A-', minPct: 80, points: 3.66 },
  { letter: 'B+', minPct: 75, points: 3.33 },
  { letter: 'B', minPct: 71, points: 3.0 },
  { letter: 'B-', minPct: 68, points: 2.66 },
  { letter: 'C+', minPct: 64, points: 2.33 },
  { letter: 'C', minPct: 61, points: 2.0 },
  { letter: 'C-', minPct: 58, points: 1.66 },
  { letter: 'D+', minPct: 54, points: 1.33 },
  { letter: 'D', minPct: 50, points: 1.0 },
  { letter: 'F', minPct: 0, points: 0 },
]

export async function loadBands(): Promise<GradeBand[]> {
  const version = await getSetting(GPA_BANDS_VERSION_KEY)
  if (version !== GPA_BANDS_VERSION) {
    // One-time switch to the COMSATS scale: older saved bands (old defaults or hand-entered) are replaced.
    await setSetting(GPA_BANDS_KEY, JSON.stringify(DEFAULT_BANDS))
    await setSetting(GPA_BANDS_VERSION_KEY, GPA_BANDS_VERSION)
    return DEFAULT_BANDS
  }
  const raw = await getSetting(GPA_BANDS_KEY)
  if (!raw) return DEFAULT_BANDS
  try {
    const parsed = JSON.parse(raw) as GradeBand[]
    if (!Array.isArray(parsed) || parsed.length === 0) return DEFAULT_BANDS
    return parsed.filter((b) => typeof b?.letter === 'string' && isFinite(b?.minPct) && isFinite(b?.points))
  } catch {
    return DEFAULT_BANDS
  }
}

export async function saveBands(bands: GradeBand[]): Promise<void> {
  const clean = [...bands]
    .sort((a, b) => b.minPct - a.minPct)
    .map((b) => ({ letter: b.letter.trim() || '?', minPct: clampNum(b.minPct, 0, 100), points: clampNum(b.points, 0, 10) }))
  await setSetting(GPA_BANDS_KEY, JSON.stringify(clean))
  await setSetting(GPA_BANDS_VERSION_KEY, GPA_BANDS_VERSION)
}

/** Band for a mark; bands must be sorted descending by minPct. */
export function bandFor(pct: number, bands: GradeBand[]): GradeBand | undefined {
  return [...bands].sort((a, b) => b.minPct - a.minPct).find((b) => pct >= b.minPct)
}

export interface GpaResult {
  gpa: number | null
  gradedCount: number
  totalCredits: number
}

export function computeGpa(courses: Course[], bands: GradeBand[]): GpaResult {
  let pointsSum = 0
  let creditSum = 0
  let gradedCount = 0
  for (const c of courses) {
    if (c.deleted || c.markPct == null || !c.credits || c.credits <= 0) continue
    const band = bandFor(c.markPct, bands)
    if (!band) continue
    pointsSum += band.points * c.credits
    creditSum += c.credits
    gradedCount++
  }
  return { gpa: creditSum > 0 ? Math.round((pointsSum / creditSum) * 100) / 100 : null, gradedCount, totalCredits: creditSum }
}

export interface CourseGrade {
  course: Course
  pct: number
  letter: string
  points: number
}

/** Letter + grade points for every active course that has a mark. */
export function courseGrades(courses: Course[], bands: GradeBand[]): CourseGrade[] {
  const out: CourseGrade[] = []
  for (const c of courses) {
    if (c.deleted || c.markPct == null) continue
    const band = bandFor(c.markPct, bands)
    if (!band) continue
    out.push({ course: c, pct: c.markPct, letter: band.letter, points: band.points })
  }
  return out
}

export interface CurrentGpa {
  gpa: number | null
  gradedCount: number
  /** True when credits weighted the average (same maths as {@link computeGpa}). */
  weighted: boolean
  totalCredits: number
}

/**
 * Current GPA across every graded subject. Credit-weighted when any graded
 * subject has credits; otherwise a plain average of the subject grade points,
 * so subjects with marks but no credits (e.g. portal imports) still get a GPA.
 */
export function currentGpa(courses: Course[], bands: GradeBand[]): CurrentGpa {
  const graded = courseGrades(courses, bands)
  if (graded.length === 0) return { gpa: null, gradedCount: 0, weighted: false, totalCredits: 0 }
  const weighted = computeGpa(courses, bands)
  if (weighted.gpa != null) {
    return { gpa: weighted.gpa, gradedCount: weighted.gradedCount, weighted: true, totalCredits: weighted.totalCredits }
  }
  const avg = graded.reduce((sum, g) => sum + g.points, 0) / graded.length
  return { gpa: Math.round(avg * 100) / 100, gradedCount: graded.length, weighted: false, totalCredits: 0 }
}

function clampNum(v: number, lo: number, hi: number): number {
  if (!isFinite(v)) return lo
  return Math.min(hi, Math.max(lo, v))
}
