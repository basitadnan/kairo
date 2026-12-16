import { Capacitor, registerPlugin } from '@capacitor/core'
import { db, putNew } from './db'

export type PortalPage = 'ATTENDANCE' | 'MARKS' | 'ASSIGNMENTS'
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
]

const IMPORTED_KEY = 'portal-imported-assignments'

let syncing = false

/**
 * Copy new portal assignments into Kairo's local Tasks.
 * Marks each (course, record) key once in localStorage so removals from the
 * portal never delete the task and repeat poll cycles never duplicate it.
 */
export async function syncPortalAssignments(): Promise<number> {
  if (!isNativePortal() || syncing) return 0
  syncing = true
  try {
    const status = await PortalMonitor.getStatus()
    if (status.dryRun) return 0
    let imported: string[] = []
    try {
      imported = JSON.parse(localStorage.getItem(IMPORTED_KEY) || '[]') as string[]
    } catch {
      imported = []
    }
    const seen = new Set(Array.isArray(imported) ? imported : [])
    const courses = await db.courses.toArray()
    let added = 0
    for (const c of status.courses) {
      const local = courses.find(
        (x) => !x.deleted && x.name.trim().toLowerCase() === c.name.trim().toLowerCase(),
      )
      for (const rec of c.data.ASSIGNMENTS ?? []) {
        if (rec.kind !== 'assignment') continue
        const id = `${c.id}|${rec.key}`
        if (seen.has(id)) continue
        const title = (rec.fields.title || '').trim() || 'CUOnline assignment'
        const due = (rec.fields.due || '').trim()
        const parsed = due ? Date.parse(due) : NaN
        await putNew(db.assignments, {
          title,
          courseId: local?.id,
          dueAt: Number.isFinite(parsed) ? parsed : undefined,
          priority: 'med',
          status: 'todo',
          notes: `Added from CUOnline${due ? ` — due ${due}` : ''}`,
        })
        seen.add(id)
        added++
      }
    }
    if (added > 0) localStorage.setItem(IMPORTED_KEY, JSON.stringify([...seen]))
    return added
  } catch {
    return 0
  } finally {
    syncing = false
  }
}
