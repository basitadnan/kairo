import { Capacitor, registerPlugin } from '@capacitor/core'
import { db, getSetting, putNew, putUpdate, setSetting } from './db'
import { emitLocalChange } from './bus'
import {
  computeMarksPct,
  isPortalAttendanceId,
  matchSlotFor,
  normalizeCourseName,
  parsePortalDate,
  parsePortalTimeMin,
  planMarkImport,
  portalAttendanceId,
  portalAttendanceStatus,
  PORTAL_COURSE_ALIASES,
  shortHash,
} from './portalImport'
import { COURSE_COLORS, type Course } from './types'

export type PortalPage = 'ATTENDANCE' | 'MARKS' | 'ASSIGNMENTS' | 'QUIZZES'
export type PortalHealth =
  | 'CONNECTED'
  | 'CHECKING'
  | 'EXPIRED'
  | 'NETWORK_DOWN'
  | 'SERVER_ERROR'
  | 'CLOUDFLARE'
  | 'PAUSED'

export interface PortalRecord {
  key: string
  kind: 'attendance' | 'attendance_summary' | 'mark' | 'assignment' | string
  fields: Record<string, string>
}

export interface PortalCheck {
  at: number
  state: 'HAS_DATA' | 'EMPTY' | 'BROKEN'
  detail: string
}

export interface PortalCourseStatus {
  id: string
  name: string
  checks: Partial<Record<PortalPage, PortalCheck>>
  data: Partial<Record<PortalPage, PortalRecord[]>>
}

export interface PortalChange {
  at: number
  text: string
}

export interface PortalSample {
  name: string
  path: string
  size: number
  at: number
}

export interface PortalStatus {
  enabled: boolean
  keepAliveMin: number
  sweepMin: number
  quietStartMin: number
  quietEndMin: number
  keepAliveInQuiet: boolean
  onlyThisDevice: boolean
  dryRun: boolean
  setupDone: boolean
  hasSession: boolean
  notificationsEnabled: boolean
  health: PortalHealth
  healthLabel: string
  pauseReason: string
  lastError: string
  backoffMs: number
  consecutiveUnexpectedSweeps: number
  lastKeepAliveAt: number
  lastSweepAt: number
  lastSweepAttemptAt: number
  courses: PortalCourseStatus[]
  changes: PortalChange[]
  samples: PortalSample[]
  samplesDir: string
}

export interface PortalSettingsPatch {
  enabled?: boolean
  keepAliveMin?: number
  sweepMin?: number
  quietStartMin?: number
  quietEndMin?: number
  keepAliveInQuiet?: boolean
  onlyThisDevice?: boolean
  dryRun?: boolean
  setupDone?: boolean
}

interface PortalMonitorPlugin {
  getStatus(): Promise<PortalStatus>
  updateSettings(patch: PortalSettingsPatch): Promise<PortalStatus>
  refreshNow(): Promise<{ started: boolean }>
  openLogin(): Promise<{ loggedIn: boolean }>
  forgetSession(): Promise<PortalStatus>
  requestNotificationPermission(): Promise<{ granted: boolean }>
  sendTestNotification(): Promise<{ posted: boolean; reason?: string }>
  consumeLoginRequest(): Promise<{ requested: boolean }>
  openBatterySettings(): Promise<{ opened: boolean }>
  openAppInfo(): Promise<{ opened: boolean }>
  openAutoStartSettings(): Promise<{ opened: boolean }>
}

export const PortalMonitor = registerPlugin<PortalMonitorPlugin>('PortalMonitor')

export const isNativePortal = () => Capacitor.isNativePlatform()

export function formatPortalHour(min: number): string {
  const h = Math.floor(min / 60)
  const m = min % 60
  return `${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}`
}

export const PORTAL_PAGES: { page: PortalPage; label: string }[] = [
  { page: 'ATTENDANCE', label: 'Attendance' },
  { page: 'MARKS', label: 'Marks' },
  { page: 'ASSIGNMENTS', label: 'Assignments' },
  { page: 'QUIZZES', label: 'Quizzes' },
]

const IMPORTED_ASSIGNMENTS_KEY = 'portal-imported-assignments'
const IMPORTED_TASKS_KEY = 'portal-imported-tasks'
const IMPORTED_MARKS_KEY = 'portal-imported-marks'
const IMPORTED_COURSES_KEY = 'portal-imported-courses'
const IMPORTED_CREDITS_KEY = 'portal-credits-defaulted'

export interface PortalImportResult {
  courses: number
  assignments: number
  attendance: number
  marks: number
}

const NO_IMPORTS: PortalImportResult = { courses: 0, assignments: 0, attendance: 0, marks: 0 }

let syncing = false

function readJson(key: string, fallback: unknown): unknown {
  try {
    const raw = localStorage.getItem(key)
    return raw ? (JSON.parse(raw) as unknown) : fallback
  } catch {
    return fallback
  }
}

function readImportedAssignments(): string[] {
  const parsed = readJson(IMPORTED_ASSIGNMENTS_KEY, [])
  return Array.isArray(parsed) ? parsed.filter((x): x is string => typeof x === 'string') : []
}

function readImportedTasks(): Record<string, string> {
  const parsed = readJson(IMPORTED_TASKS_KEY, {})
  const out: Record<string, string> = {}
  if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
    for (const [k, v] of Object.entries(parsed as Record<string, unknown>)) {
      if (typeof v === 'string' && v) out[k] = v
    }
  }
  return out
}

function readManagedMarks(): Record<string, number> {
  const parsed = readJson(IMPORTED_MARKS_KEY, {})
  const out: Record<string, number> = {}
  if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
    for (const [k, v] of Object.entries(parsed as Record<string, unknown>)) {
      if (typeof v === 'number' && Number.isFinite(v)) out[k] = v
    }
  }
  return out
}

function readManagedCourses(): Record<string, string> {
  const parsed = readJson(IMPORTED_COURSES_KEY, {})
  const out: Record<string, string> = {}
  if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
    for (const [k, v] of Object.entries(parsed as Record<string, unknown>)) {
      if (typeof v === 'string' && v) out[k] = v
    }
  }
  return out
}

function localCoursesByName(courses: Course[]): Map<string, Course> {
  const byName = new Map<string, Course>()
  for (const c of courses) {
    if (c.deleted) continue
    const key = normalizeCourseName(c.name)
    if (key && !byName.has(key)) byName.set(key, c)
  }
  return byName
}

/**
 * Copy portal data into Kairo's own tables: assignments → Tasks, attendance →
 * Attendance, marks/quizzes → Course.markPct (managed value, never overrides a
 * manual mark). Runs in JS when the app is open/visible; dry run imports nothing.
 * Imported rows are ordinary local records, so existing sync mirrors them when
 * signed in; portal snapshots and cookies never leave the device.
 */
const PORTAL_WINS_CLEANUP_KEY = 'portal-cleanup-portal-wins-v1'

/**
 * One-time reconciliation for devices that already had manual Kairo data
 * (old course names, slot-level attendance marks, no credits) when the portal
 * importer first ran. Portal is the source of truth from here on:
 *  - timetable slots on deleted alias courses move to the matching portal course
 *  - every non-portal attendance row is soft-deleted so the importer re-adds
 *    the full portal set (soft delete keeps sync tombstones intact)
 *  - live portal courses missing credits get COMSATS' default 3 (2/1 for the
 *    two one-off courses are already set by hand and left alone)
 *  - attendance target restored to the user's 85%
 * Idempotent and gated by a localStorage flag.
 */
async function reconcilePortalWins(status: PortalStatus): Promise<void> {
  if (localStorage.getItem(PORTAL_WINS_CLEANUP_KEY) === '1') return
  const allCourses = await db.courses.toArray()
  const live = localCoursesByName(allCourses)
  const portalTargets = new Map<string, Course>()
  for (const c of status.courses) {
    const local = live.get(normalizeCourseName(c.name))
    if (local) portalTargets.set(normalizeCourseName(c.name), local)
  }
  if (portalTargets.size === 0) return // no portal course matched locally yet; try again next sync
  const now = Date.now()
  let changed = false

  // 1. Move timetable slots off deleted old courses onto the portal course.
  for (const old of allCourses) {
    if (!old.deleted) continue
    const targetKey = PORTAL_COURSE_ALIASES[normalizeCourseName(old.name)]
    const target = targetKey ? portalTargets.get(targetKey) : undefined
    if (!target) continue
    const slots = await db.classSlots.where('courseId').equals(old.id).toArray()
    for (const s of slots) {
      if (s.deleted) continue
      await db.classSlots.update(s.id, { courseId: target.id, updatedAt: now })
      changed = true
    }
  }

  // 2. Portal wins for attendance: retire every manual row.
  for (const r of await db.attendance.toArray()) {
    if (r.deleted || isPortalAttendanceId(r.id)) continue
    await db.attendance.update(r.id, { deleted: 1 as const, updatedAt: now })
    changed = true
  }

  // 3. Credit hours on portal courses that never had them.
  for (const target of portalTargets.values()) {
    if (target.credits != null) continue
    await db.courses.update(target.id, { credits: 3, updatedAt: now })
    changed = true
  }

  // 4. Restore the attendance target the backup didn't carry.
  if ((await getSetting('attendance.target')) !== '85') {
    await setSetting('attendance.target', '85')
    changed = true
  }

  localStorage.setItem(PORTAL_WINS_CLEANUP_KEY, '1')
  if (changed) emitLocalChange()
}

export async function syncPortalImports(): Promise<PortalImportResult> {
  if (!isNativePortal() || syncing) return NO_IMPORTS
  syncing = true
  try {
    const status = await PortalMonitor.getStatus()
    if (status.dryRun) return NO_IMPORTS
    try {
      await reconcilePortalWins(status)
    } catch {
      // Cleanup is best-effort; the regular import below still runs.
    }
    const byName = localCoursesByName(await db.courses.toArray())
    const result: PortalImportResult = { ...NO_IMPORTS }
    try {
      result.courses = await ensurePortalCourses(status, byName)
    } catch {
      // Without local courses attendance/marks can't import, but assignments still can.
    }
    try {
      result.assignments = await importAssignments(status, byName)
    } catch {
      // One import failing must not block the others.
    }
    try {
      result.attendance = await importAttendance(status, byName)
    } catch {
      // ignore
    }
    try {
      result.marks = await importMarks(status, byName)
    } catch {
      // ignore
    }
    return result
  } catch {
    return NO_IMPORTS
  } finally {
    syncing = false
  }
}

/** True when a portal course carries at least one record that can be imported. */
function hasImportableRecords(c: PortalCourseStatus): boolean {
  const attendance = (c.data.ATTENDANCE ?? []).some(
    (r) => r.kind === 'attendance' && parsePortalDate(r.fields.start || '') && portalAttendanceStatus(r.fields.statusKind || ''),
  )
  const marks = computeMarksPct(c.data.MARKS ?? []) != null
  const assignments = (c.data.ASSIGNMENTS ?? []).some((r) => r.kind === 'assignment')
  return attendance || marks || assignments
}

/**
 * Create a local Kairo course for portal courses that have importable data and
 * no name match yet, so attendance and marks have somewhere to land.
 * Colour is derived from the name so every device picks the same one. A course
 * this import created that the user later deleted is not re-created.
 * New portal courses default to 3 credit hours (COMSATS standard, editable) so
 * the credit-weighted GPA works; existing ones get that default once.
 */
async function ensurePortalCourses(status: PortalStatus, byName: Map<string, Course>): Promise<number> {
  const managed = readManagedCourses()
  const managedIds = new Set(Object.values(managed))
  const creditsDefaulted = localStorage.getItem(IMPORTED_CREDITS_KEY) === '1'
  let created = 0
  let dirty = false
  let creditsChanged = false
  for (const c of status.courses) {
    const name = (c.name || '').replace(/\u00a0/g, ' ').replace(/\s+/g, ' ').trim()
    if (!name) continue
    const key = normalizeCourseName(name)
    let local = byName.get(key)
    if (!local && managed[key]) {
      const known = await db.courses.get(managed[key])
      // User deleted a course this import created: respect that, don't resurrect it.
      if (known?.deleted) continue
      if (known) {
        local = known
        byName.set(key, known)
      }
    }
    if (local) {
      if (local.credits == null && !creditsDefaulted && managedIds.has(local.id)) {
        await putUpdate(db.courses, local.id, { credits: 3 })
        byName.set(key, { ...local, credits: 3 })
        creditsChanged = true
      }
      continue
    }
    if (!hasImportableRecords(c)) continue
    const color = COURSE_COLORS[parseInt(shortHash(key), 36) % COURSE_COLORS.length]
    const rec = await putNew(db.courses, { name, color, credits: 3 })
    byName.set(key, rec)
    managed[key] = rec.id
    dirty = true
    created++
  }
  if (dirty) localStorage.setItem(IMPORTED_COURSES_KEY, JSON.stringify(managed))
  if (creditsChanged) localStorage.setItem(IMPORTED_CREDITS_KEY, '1')
  return created
}

/**
 * Copy new portal assignments and quizzes into Kairo's local Tasks.
 * Each (course, record) key maps to the task it created in localStorage, so
 * removals from the portal never delete the task and repeat poll cycles never
 * duplicate it. When the portal later shows an assignment submitted or a quiz
 * attempted, the imported task is ticked done automatically.
 */
async function importAssignments(status: PortalStatus, byName: Map<string, Course>): Promise<number> {
  const legacySeen = new Set(readImportedAssignments())
  const tasks = readImportedTasks()
  let added = 0
  let dirty = false
  for (const c of status.courses) {
    const local = byName.get(normalizeCourseName(c.name))
    for (const [page, kind] of [
      ['ASSIGNMENTS', 'assignment'],
      ['QUIZZES', 'quiz'],
    ] as const) {
      for (const rec of c.data[page] ?? []) {
        if (rec.kind !== kind) continue
        const idKey = `${c.id}|${rec.key}`
        const done = kind === 'quiz' ? rec.fields.status === 'attempted' : rec.fields.status === 'submitted'
        const taskId = tasks[idKey]
        if (taskId) {
          if (!done) continue
          const existing = await db.assignments.get(taskId)
          if (existing && !existing.deleted && existing.status !== 'done') {
            await putUpdate(db.assignments, taskId, { status: 'done' })
          }
          continue
        }
        if (legacySeen.has(idKey)) continue // imported before task ids were tracked; leave it be
        const title =
          (rec.fields.title || '').trim() || (kind === 'quiz' ? 'CUOnline quiz' : 'CUOnline assignment')
        const due = (rec.fields.due || '').trim()
        const dueAtText = (rec.fields.dueAt || due).trim()
        const parsed = dueAtText ? Date.parse(dueAtText) : NaN
        const created = await putNew(db.assignments, {
          title,
          courseId: local?.id,
          dueAt: Number.isFinite(parsed) ? parsed : undefined,
          priority: 'med',
          status: done ? 'done' : 'todo',
          notes: `Added from CUOnline${kind === 'quiz' ? ' (Quiz)' : ''}${due ? ` — due ${due}` : ''}`,
        })
        tasks[idKey] = created.id
        dirty = true
        added++
      }
    }
  }
  if (dirty) localStorage.setItem(IMPORTED_TASKS_KEY, JSON.stringify(tasks))
  return added
}

/**
 * Copy portal attendance rows into Kairo's Attendance table.
 * Deterministic ids keep re-imports idempotent; a row is matched to a local
 * timetable slot when weekday + start time agree. Manual marks always win:
 * no portal row is added on top of a day/class the user already tracks.
 */
async function importAttendance(status: PortalStatus, byName: Map<string, Course>): Promise<number> {
  const existing = await db.attendance.toArray()
  const byId = new Map(existing.map((r) => [r.id, r]))
  const slots = (await db.classSlots.toArray()).filter((s) => !s.deleted)
  let changed = 0
  for (const c of status.courses) {
    const local = byName.get(normalizeCourseName(c.name))
    if (!local) continue
    for (const rec of c.data.ATTENDANCE ?? []) {
      if (rec.kind !== 'attendance') continue
      const start = rec.fields.start || ''
      const dateISO = parsePortalDate(start)
      const attStatus = portalAttendanceStatus(rec.fields.statusKind || '')
      if (!dateISO || !attStatus) continue
      const section = (rec.fields.section || '').trim()
      const id = portalAttendanceId(local.id, dateISO, section, start)
      const rawTopic = (rec.fields.topic || '').trim()
      const topic = /^[\s—–-]*$/.test(rawTopic) ? '' : rawTopic
      const note = ['CUOnline', section, topic].filter(Boolean).join(' · ')
      const have = byId.get(id)
      if (have) {
        // Portal stays the source of truth for rows it created; a row the user deleted stays deleted.
        if (have.deleted) continue
        if (have.status !== attStatus || have.note !== note) {
          await putUpdate(db.attendance, id, { status: attStatus, note })
          byId.set(id, { ...have, status: attStatus, note })
          changed++
        }
        continue
      }
      const slot = matchSlotFor(slots, local.id, dateISO, parsePortalTimeMin(start))
      // Any manual mark on the same course+day blocks the portal row, whatever
      // slot it points at — otherwise two records double-count the same class.
      const manualConflict = existing.some(
        (r) => !r.deleted && !isPortalAttendanceId(r.id) && r.courseId === local.id && r.dateISO === dateISO,
      )
      if (manualConflict) continue
      const now = Date.now()
      const row = {
        id,
        courseId: local.id,
        slotId: slot?.id,
        dateISO,
        status: attStatus,
        note,
        createdAt: now,
        updatedAt: now,
        deleted: 0 as const,
      }
      await db.attendance.put(row)
      emitLocalChange()
      byId.set(id, row)
      changed++
    }
  }
  return changed
}

/**
 * Roll portal marks (all sections, including Quizzes) into Course.markPct as a
 * managed value using COMSATS internal-mark weights (see computeMarksPct):
 * fills an empty mark, follows portal changes while the stored mark is still
 * the one it wrote, and leaves a manually entered mark alone.
 */
async function importMarks(status: PortalStatus, byName: Map<string, Course>): Promise<number> {
  const managed = readManagedMarks()
  let changed = 0
  let dirty = false
  for (const c of status.courses) {
    const local = byName.get(normalizeCourseName(c.name))
    if (!local) continue
    const pct = computeMarksPct(c.data.MARKS ?? [], local.credits)
    const plan = planMarkImport(local.markPct, managed[local.id], pct)
    if (plan.write != null) {
      await putUpdate(db.courses, local.id, { markPct: plan.write })
      changed++
    }
    if (plan.remember != null && managed[local.id] !== plan.remember) {
      managed[local.id] = plan.remember
      dirty = true
    }
  }
  if (dirty) localStorage.setItem(IMPORTED_MARKS_KEY, JSON.stringify(managed))
  return changed
}
