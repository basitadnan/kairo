import type { AttendanceStatus, ClassSlot } from './types'
import type { PortalRecord } from './portal'

/**
 * Pure mapping helpers for turning read-only CUOnline portal records into
 * Kairo records. No Dexie / Capacitor access here so they can be unit-tested.
 */

export const PORTAL_ATT_PREFIX = 'portal-att-'

const MONTHS: Record<string, number> = {
  jan: 1, january: 1,
  feb: 2, february: 2,
  mar: 3, march: 3,
  apr: 4, april: 4,
  may: 5,
  jun: 6, june: 6,
  jul: 7, july: 7,
  aug: 8, august: 8,
  sep: 9, sept: 9, september: 9,
  oct: 10, october: 10,
  nov: 11, november: 11,
  dec: 12, december: 12,
}

function monthOf(token: string): number | undefined {
  return MONTHS[token.trim().toLowerCase().replace(/\.$/, '')]
}

function isoFromParts(y: number, m: number, d: number): string | undefined {
  if (!Number.isFinite(y) || !Number.isFinite(m) || !Number.isFinite(d)) return undefined
  if (y < 2000 || y > 2100 || m < 1 || m > 12 || d < 1 || d > 31) return undefined
  const probe = new Date(y, m - 1, d)
  if (probe.getFullYear() !== y || probe.getMonth() !== m - 1 || probe.getDate() !== d) return undefined
  return `${y}-${String(m).padStart(2, '0')}-${String(d).padStart(2, '0')}`
}

/**
 * Parse the date out of portal text. Handles:
 *  - attendance start: "Dec 07, 2026 · 12:30 PM"
 *  - marks date:       "Friday, 30 October 2026"
 *  - day-first:        "07 Dec 2026"
 *  - ISO:              "2026-12-07" / "2026-12-07T09:00:00"
 * Returns a local yyyy-MM-dd string, or undefined when nothing matches.
 */
export function parsePortalDate(text: string): string | undefined {
  const s = (text || '').replace(/\u00a0/g, ' ').replace(/\s+/g, ' ').trim()
  if (!s) return undefined

  const iso = /^(\d{4})-(\d{2})-(\d{2})/.exec(s)
  if (iso) return isoFromParts(Number(iso[1]), Number(iso[2]), Number(iso[3]))

  // Month day, year — "Dec 07, 2026 · 12:30 PM"
  const mdy = /^([A-Za-z]{3,9})\.?\s+(\d{1,2}),?\s+(\d{4})/.exec(s)
  if (mdy) {
    const m = monthOf(mdy[1])
    if (m) return isoFromParts(Number(mdy[3]), m, Number(mdy[2]))
  }

  // Weekday, day Month year — "Friday, 30 October 2026"
  const wdmy = /^(?:[A-Za-z]+),?\s+(\d{1,2})\s+([A-Za-z]{3,9})\.?,?\s+(\d{4})/.exec(s)
  if (wdmy) {
    const m = monthOf(wdmy[2])
    if (m) return isoFromParts(Number(wdmy[3]), m, Number(wdmy[1]))
  }

  // Day Month year — "07 Dec 2026"
  const dmy = /^(\d{1,2})\s+([A-Za-z]{3,9})\.?,?\s+(\d{4})/.exec(s)
  if (dmy) {
    const m = monthOf(dmy[2])
    if (m) return isoFromParts(Number(dmy[3]), m, Number(dmy[1]))
  }

  return undefined
}

/** Minutes from midnight for the first "h:mm AM/PM" in portal text, else undefined. */
export function parsePortalTimeMin(text: string): number | undefined {
  const m = /(\d{1,2}):(\d{2})\s*([AaPp])\.?[Mm]\.?/.exec(text || '')
  if (!m) return undefined
  const h12 = Number(m[1])
  const min = Number(m[2])
  if (h12 < 1 || h12 > 12 || min < 0 || min > 59) return undefined
  const pm = m[3].toLowerCase() === 'p'
  return (h12 % 12) * 60 + (pm ? 12 * 60 : 0) + min
}

export function portalAttendanceStatus(statusKind: string): AttendanceStatus | undefined {
  const k = (statusKind || '').trim().toLowerCase()
  if (k === 'present' || k === 'late' || k === 'absent') return k
  return undefined
}

/** FNV-1a 32-bit, base36 — short, stable, dependency-free. */
export function shortHash(input: string): string {
  let h = 0x811c9dc5
  for (let i = 0; i < input.length; i++) {
    h ^= input.charCodeAt(i)
    h = Math.imul(h, 0x01000193)
  }
  return (h >>> 0).toString(36)
}

/** Deterministic id for an imported portal attendance row (one per portal row). */
export function portalAttendanceId(courseId: string, dateISO: string, section: string, start: string): string {
  return `${PORTAL_ATT_PREFIX}${courseId}-${dateISO}-${shortHash(`${section}|${start}`)}`
}

export function isPortalAttendanceId(id: string): boolean {
  return id.startsWith(PORTAL_ATT_PREFIX)
}

/** Course-name key for matching portal courses to local courses. */
export function normalizeCourseName(name: string): string {
  return (name || '').replace(/\u00a0/g, ' ').replace(/\s+/g, ' ').trim().toLowerCase()
}

/**
 * Old local course names (normalized) that belong to a differently-named
 * CUOnline course (also normalized). Used once when the main app switches from
 * manual timetable data to portal-owned attendance, so timetable slots move
 * onto the portal course instead of being orphaned by the old course.
 */
export const PORTAL_COURSE_ALIASES: Record<string, string> = {
  'introduction to management': 'fundamentals of management',
  marketing: 'fundamentals of marketing',
  'fehm ul quran- i': 'understanding of holy quran\u2013i (fehm-e-quran\u2013i)',
  'fehm ul quran-i': 'understanding of holy quran\u2013i (fehm-e-quran\u2013i)',
}

/**
 * Best local timetable slot for a portal attendance row: same course, same
 * weekday, same start minute, and the slot is valid on that date.
 */
export function matchSlotFor(
  slots: ClassSlot[],
  courseId: string,
  dateISO: string,
  startMin: number | undefined,
): ClassSlot | undefined {
  if (startMin == null) return undefined
  const d = new Date(`${dateISO}T00:00:00`)
  if (Number.isNaN(d.getTime())) return undefined
  const dow = d.getDay()
  return slots.find(
    (s) =>
      !s.deleted &&
      s.courseId === courseId &&
      s.dayOfWeek === dow &&
      s.startMin === startMin &&
      s.validFrom <= dateISO &&
      (!s.validTo || s.validTo >= dateISO),
  )
}

type TheoryComponent = 'quizzes' | 'assignments' | 'midterm' | 'final'
type LabComponent = 'labAssignments' | 'labMidterm' | 'labFinal'
export type MarkComponent = TheoryComponent | LabComponent

/** COMSATS PLUS internal-marks weights (comsatsplus.com/calculator/internal-marks). */
export const THEORY_WEIGHTS: Record<TheoryComponent, number> = {
  quizzes: 0.15,
  assignments: 0.1,
  midterm: 0.25,
  final: 0.5,
}
export const LAB_WEIGHTS: Record<LabComponent, number> = {
  labAssignments: 0.25,
  labMidterm: 0.25,
  labFinal: 0.5,
}

/** Map a portal marks section head to its COMSATS component, or undefined if unknown. */
export function markComponent(section: string): MarkComponent | undefined {
  const s = (section || '').trim().toLowerCase()
  if (!s) return undefined
  const isLab = s.startsWith('lab')
  if (isLab) {
    if (s.includes('assign')) return 'labAssignments'
    if (s.includes('mid')) return 'labMidterm'
    if (s.includes('final')) return 'labFinal'
    return undefined
  }
  if (s.includes('quiz')) return 'quizzes'
  if (s.includes('assign')) return 'assignments'
  if (s.includes('mid')) return 'midterm'
  if (s.includes('final')) return 'final'
  return undefined
}

function componentPct(records: PortalRecord[], comp: MarkComponent): number | undefined {
  let obtained = 0
  let total = 0
  for (const r of records) {
    if (r.kind !== 'mark' || markComponent(r.fields.section || '') !== comp) continue
    const o = Number((r.fields.obtained || '').trim())
    const t = Number((r.fields.total || '').trim())
    if (!Number.isFinite(o) || !Number.isFinite(t) || t <= 0 || o < 0) continue
    obtained += o
    total += t
  }
  return total > 0 ? (obtained / total) * 100 : undefined
}

function weightedAvg(parts: { pct: number | undefined; weight: number }[]): number | undefined {
  let sum = 0
  let weightSum = 0
  for (const p of parts) {
    if (p.pct == null) continue
    sum += p.pct * p.weight
    weightSum += p.weight
  }
  return weightSum > 0 ? sum / weightSum : undefined
}

/**
 * Current subject percentage from portal mark rows using COMSATS PLUS criteria:
 * theory = quizzes 15% + assignments 10% + midterm 25% + final 50%;
 * lab = lab assignments 25% + lab midterm 25% + lab final 50%;
 * theory+lab blended by credit hours (4 cr → 75/25, 3 cr → 67/33, else 50/50;
 * missing credits count as 3). Components with no posted marks yet are left
 * out and the remaining weights are renormalised, so a mid-semester percentage
 * reflects what has been marked so far; with every component posted this equals
 * the site's formula exactly.
 */
export function computeMarksPct(records: PortalRecord[], credits?: number): number | undefined {
  const theory = weightedAvg([
    { pct: componentPct(records, 'quizzes'), weight: THEORY_WEIGHTS.quizzes },
    { pct: componentPct(records, 'assignments'), weight: THEORY_WEIGHTS.assignments },
    { pct: componentPct(records, 'midterm'), weight: THEORY_WEIGHTS.midterm },
    { pct: componentPct(records, 'final'), weight: THEORY_WEIGHTS.final },
  ])
  const lab = weightedAvg([
    { pct: componentPct(records, 'labAssignments'), weight: LAB_WEIGHTS.labAssignments },
    { pct: componentPct(records, 'labMidterm'), weight: LAB_WEIGHTS.labMidterm },
    { pct: componentPct(records, 'labFinal'), weight: LAB_WEIGHTS.labFinal },
  ])
  let pct: number | undefined
  if (theory != null && lab != null) {
    const cr = credits != null && credits > 0 ? credits : 3
    const theoryWeight = cr === 4 ? 0.75 : cr === 3 ? 0.67 : 0.5
    pct = theoryWeight * theory + (1 - theoryWeight) * lab
  } else {
    pct = theory ?? lab
  }
  if (pct == null) return undefined
  return Math.min(100, Math.max(0, Math.round(pct)))
}

export interface MarkImportPlan {
  /** New Course.markPct to write, when the portal value should replace it. */
  write?: number
  /** Value to remember as "last written by portal import". */
  remember?: number
}

/**
 * Course.markPct is shared with manual edits, so portal marks only manage it:
 *  - empty markPct → fill it and remember the value;
 *  - markPct still equals what the portal last wrote → update it;
 *  - anything else (user typed their own mark) → leave it alone.
 */
export function planMarkImport(
  current: number | undefined,
  lastImported: number | undefined,
  portalPct: number | undefined,
): MarkImportPlan {
  if (portalPct == null) return {}
  if (current == null) return { write: portalPct, remember: portalPct }
  if (lastImported != null && current === lastImported && current !== portalPct) {
    return { write: portalPct, remember: portalPct }
  }
  return {}
}
