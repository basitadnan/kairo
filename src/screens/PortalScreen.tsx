import { useCallback, useEffect, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { format } from 'date-fns'
import {
  ArrowClockwise,
  ArrowRight,
  BatteryCharging,
  GearSix,
  GlobeHemisphereWest,
  PlugsConnected,
} from '@phosphor-icons/react'
import { PageHeader } from '../components/PageHeader'
import { Card } from '../components/ui/Card'
import { Button } from '../components/ui/Button'
import { Chip } from '../components/ui/Chip'
import { Switch } from '../components/ui/Switch'
import { SectionHeader } from '../components/ui/SectionHeader'
import { EmptyState } from '../components/ui/EmptyState'
import {
  PortalMonitor,
  formatPortalHour,
  isNativePortal,
  PORTAL_PAGES,
  type PortalCheck,
  type PortalCourseStatus,
  type PortalHealth,
  type PortalPage,
  type PortalRecord,
  type PortalStatus,
} from '../lib/portal'
import type { ChipColor } from '../lib/types'

type Tone = ChipColor | 'neutral'

const HEALTH_TONE: Record<PortalHealth, Tone> = {
  CONNECTED: 'green',
  CHECKING: 'blue',
  EXPIRED: 'red',
  NETWORK_DOWN: 'yellow',
  SERVER_ERROR: 'red',
  CLOUDFLARE: 'red',
  PAUSED: 'yellow',
}

const CHECK_TONE: Record<PortalCheck['state'], Tone> = {
  HAS_DATA: 'green',
  EMPTY: 'neutral',
  BROKEN: 'red',
}

const CHECK_LABEL: Record<PortalCheck['state'], string> = {
  HAS_DATA: 'Data',
  EMPTY: 'Empty',
  BROKEN: 'Broken',
}

const TASK_STATUS: Record<string, { label: string; tone: Tone }> = {
  submitted: { label: 'Submitted', tone: 'green' },
  pending: { label: 'Pending', tone: 'yellow' },
  attempted: { label: 'Done', tone: 'green' },
  available: { label: 'Open', tone: 'yellow' },
}

const STATUS_TONE: Record<string, Tone> = {
  present: 'green',
  absent: 'red',
  late: 'yellow',
  leave: 'blue',
}

const errText = (e: unknown) => (e instanceof Error ? e.message : String(e))

const when = (ms: number) => (ms > 0 ? format(ms, 'd MMM, HH:mm') : '—')

function StatusDot({ health }: { health: PortalHealth }) {
  const color =
    health === 'CONNECTED'
      ? 'bg-chip-green-text'
      : health === 'CHECKING'
        ? 'bg-chip-blue-text animate-pulse'
        : health === 'EXPIRED' || health === 'SERVER_ERROR' || health === 'CLOUDFLARE'
          ? 'bg-chip-red-text'
          : health === 'NETWORK_DOWN' || health === 'PAUSED'
            ? 'bg-chip-yellow-text'
            : 'bg-ink-3'
  return <span className={`h-2.5 w-2.5 shrink-0 rounded-full ${color}`} aria-hidden />
}

function attendanceSummaryText(r: PortalRecord): string {
  const f = r.fields
  const bits = [`${f.section || 'Attendance'}: ${f.percentage || '—'}%`]
  if (f.recorded) bits.push(`${f.recorded} classes recorded`)
  if (f.present) bits.push(`${f.present} present`)
  if (f.absent) bits.push(`${f.absent} absent`)
  return bits.join(' · ')
}

function PageBlock({ course, page, label }: { course: PortalCourseStatus; page: PortalPage; label: string }) {
  const check = course.checks[page]
  const records = course.data[page]
  const summaries = (records ?? []).filter((r) => r.kind === 'attendance_summary')
  const hasList = (records ?? []).some((r) => r.kind !== 'attendance_summary')
  const markSections: { section: string; rows: PortalRecord[] }[] = []
  for (const r of (records ?? []).filter((x) => x.kind === 'mark')) {
    const section = r.fields.section || 'Marks'
    const group = markSections.find((g) => g.section === section)
    if (group) group.rows.push(r)
    else markSections.push({ section, rows: [r] })
  }
  const assignments = (records ?? []).filter((r) => r.kind === 'assignment')
  const quizzes = (records ?? []).filter((r) => r.kind === 'quiz')
  const attendanceRows = (records ?? []).filter((r) => r.kind === 'attendance')

  return (
    <div className="border-t border-line px-5 py-3.5 first:border-t-0">
      <div className="flex items-center justify-between gap-3">
        <h4 className="text-[13px] font-semibold text-ink">{label}</h4>
        <div className="flex items-center gap-2">
          {check ? (
            <>
              <span className="font-mono text-[11px] text-ink-3">{when(check.at)}</span>
              <Chip color={CHECK_TONE[check.state]}>{CHECK_LABEL[check.state]}</Chip>
            </>
          ) : (
            <span className="text-xs text-ink-3">Not checked yet</span>
          )}
        </div>
      </div>

      {check?.state === 'BROKEN' && (
        <p className="mt-1.5 break-words text-xs text-chip-red-text">
          Layout not recognised{check.detail ? ` (${check.detail})` : ''}. A redacted sample is saved for debugging.
        </p>
      )}

      {page === 'ATTENDANCE' && (
        <div className="mt-2 space-y-2">
          {summaries.map((s) => (
            <p key={s.key} className="text-[13px] font-medium text-ink">
              {attendanceSummaryText(s)}
            </p>
          ))}
          {attendanceRows.length > 0 && (
            <ul className="max-h-56 space-y-1.5 overflow-y-auto pr-1">
              {attendanceRows.map((r) => (
                <li key={r.key} className="flex items-start justify-between gap-3 text-xs">
                  <span className="min-w-0 text-ink-2">
                    <span className="text-ink-3">{r.fields.section ? `${r.fields.section} · ` : ''}</span>
                    {r.fields.topic || 'Class'}
                    {r.fields.start ? ` · ${r.fields.start}` : ''}
                  </span>
                  <Chip color={STATUS_TONE[r.fields.statusKind] ?? 'neutral'} className="shrink-0">
                    {r.fields.status || r.fields.statusKind}
                  </Chip>
                </li>
              ))}
            </ul>
          )}
        </div>
      )}

      {page === 'MARKS' && (
        <div className="mt-2 space-y-2">
          {markSections.map((g) => (
            <div key={g.section}>
              <p className="text-[11px] font-semibold uppercase tracking-[0.06em] text-ink-3">{g.section}</p>
              <ul className="mt-1 space-y-1">
                {g.rows.map((r) => (
                  <li key={r.key} className="flex items-start justify-between gap-3 text-xs">
                    <span className="min-w-0 text-ink-2">
                      {r.fields.title || 'Assessment'}
                      {r.fields.date ? ` · ${r.fields.date}` : ''}
                    </span>
                    <span className="shrink-0 font-medium text-ink">
                      {r.fields.obtained || '—'}
                      {r.fields.total ? ` / ${r.fields.total}` : ''}
                    </span>
                  </li>
                ))}
              </ul>
            </div>
          ))}
        </div>
      )}

      {page === 'ASSIGNMENTS' && assignments.length > 0 && (
        <ul className="mt-2 space-y-1.5">
          {assignments.map((r) => (
            <li key={r.key} className="flex items-start justify-between gap-3 text-xs">
              <span className="min-w-0 text-ink-2">{r.fields.title || 'Assignment'}</span>
              <span className="flex shrink-0 items-center gap-2">
                {r.fields.status && (
                  <Chip color={TASK_STATUS[r.fields.status]?.tone ?? 'neutral'}>
                    {TASK_STATUS[r.fields.status]?.label ?? r.fields.status}
                  </Chip>
                )}
                {r.fields.due && <span className="font-mono text-[11px] text-ink-3">{r.fields.due}</span>}
              </span>
            </li>
          ))}
        </ul>
      )}

      {page === 'QUIZZES' && quizzes.length > 0 && (
        <ul className="mt-2 space-y-1.5">
          {quizzes.map((r) => (
            <li key={r.key} className="flex items-start justify-between gap-3 text-xs">
              <span className="min-w-0 text-ink-2">{r.fields.title || 'Quiz'}</span>
              <span className="flex shrink-0 items-center gap-2">
                {r.fields.status && (
                  <Chip color={TASK_STATUS[r.fields.status]?.tone ?? 'neutral'}>
                    {TASK_STATUS[r.fields.status]?.label ?? r.fields.status}
                  </Chip>
                )}
                {r.fields.due && <span className="font-mono text-[11px] text-ink-3">{r.fields.due}</span>}
              </span>
            </li>
          ))}
        </ul>
      )}

      {check?.state === 'EMPTY' && (
        <p className="mt-1.5 text-xs text-ink-3">
          {page === 'ASSIGNMENTS'
            ? 'No assignments posted yet.'
            : page === 'QUIZZES'
              ? 'No quizzes posted yet.'
              : page === 'MARKS'
                ? 'No marks posted yet.'
                : 'No attendance recorded yet.'}
        </p>
      )}
      {check?.state === 'HAS_DATA' &&
        !hasList &&
        summaries.length === 0 &&
        markSections.length === 0 &&
        assignments.length === 0 &&
        quizzes.length === 0 && (
        <p className="mt-1.5 text-xs text-ink-3">Records found but nothing to show.</p>
      )}
    </div>
  )
}

export function PortalScreen() {
  const native = isNativePortal()
  const [status, setStatus] = useState<PortalStatus | null>(null)
  const [loadError, setLoadError] = useState('')
  const [notice, setNotice] = useState<{ error: boolean; text: string } | null>(null)
  const [searchParams, setSearchParams] = useSearchParams()

  const load = useCallback(async () => {
    try {
      setStatus(await PortalMonitor.getStatus())
      setLoadError('')
    } catch (e) {
      setLoadError(errText(e))
    }
  }, [])

  useEffect(() => {
    if (!native) return
    void load()
    const timer = window.setInterval(() => {
      if (document.visibilityState === 'visible') void load()
    }, 4000)
    const onVis = () => {
      if (document.visibilityState === 'visible') void load()
    }
    document.addEventListener('visibilitychange', onVis)
    return () => {
      window.clearInterval(timer)
      document.removeEventListener('visibilitychange', onVis)
    }
  }, [native, load])

  const openLogin = useCallback(async () => {
    try {
      setNotice(null)
      const r = await PortalMonitor.openLogin()
      await load()
      if (r.loggedIn) {
        setNotice({ error: false, text: 'Logged in. Turn on background sync to start checking automatically.' })
      }
    } catch (e) {
      setNotice({ error: true, text: errText(e) })
    }
  }, [load])

  useEffect(() => {
    if (!native || searchParams.get('login') !== '1') return
    const next = new URLSearchParams(searchParams)
    next.delete('login')
    setSearchParams(next, { replace: true })
    void openLogin()
  }, [native, searchParams, setSearchParams, openLogin])

  const patch = async (p: Parameters<typeof PortalMonitor.updateSettings>[0]) => {
    try {
      setStatus(await PortalMonitor.updateSettings(p))
      setNotice(null)
    } catch (e) {
      setNotice({ error: true, text: errText(e) })
    }
  }

  const refreshNow = async () => {
    try {
      await PortalMonitor.refreshNow()
      setNotice({ error: false, text: 'Refresh started — results appear below when the check finishes.' })
      window.setTimeout(() => void load(), 1500)
    } catch (e) {
      setNotice({ error: true, text: errText(e) })
    }
  }

  const openSystem = async (fn: () => Promise<{ opened: boolean }>) => {
    try {
      const r = await fn()
      if (!r.opened) {
        setNotice({ error: true, text: 'Could not open that settings screen — open Android Settings manually.' })
      }
    } catch (e) {
      setNotice({ error: true, text: errText(e) })
    }
  }

  if (!native) {
    return (
      <div>
        <PageHeader title="Portal" sub="Read-only CUOnline monitor" />
        <EmptyState
          icon={GlobeHemisphereWest}
          title="Available in the Android app"
          body="Portal checks run in the background on your phone, using a read-only login you enter in the app. Nothing is sent to the cloud."
        />
      </div>
    )
  }

  if (!status) {
    return (
      <div>
        <PageHeader title="Portal" sub="Read-only CUOnline monitor" />
        {loadError ? (
          <Card className="mt-6 px-5 py-6 text-center">
            <p className="text-sm text-chip-red-text">{loadError}</p>
            <Button className="mt-4" size="sm" variant="soft" onClick={() => void load()}>
              Try again
            </Button>
          </Card>
        ) : (
          <Card className="mt-6 px-5 py-6 text-center text-sm text-ink-2">Loading portal status…</Card>
        )}
      </div>
    )
  }

  const needsLogin = !status.hasSession || status.health === 'EXPIRED'
  const refreshDisabled = !status.enabled || !status.hasSession || !status.onlyThisDevice
  const retryMin = status.backoffMs > 0 ? Math.max(1, Math.round(status.backoffMs / 60000)) : 0
  const recentChanges = [...status.changes].reverse().slice(0, 25)

  return (
    <div>
      <PageHeader
        title="Portal"
        sub="Read-only CUOnline monitor"
        action={
          <Link to="/portal/settings" aria-label="Portal settings">
            <Button size="sm" variant="soft">
              <GearSix size={15} aria-hidden /> Settings
            </Button>
          </Link>
        }
      />

      {notice && (
        <Card
          className={`mt-4 border px-4 py-3 text-[13px] ${
            notice.error
              ? 'border-chip-red-text/30 bg-chip-red-bg/40 text-chip-red-text'
              : 'border-line bg-surface-2 text-ink-2'
          }`}
        >
          {notice.text}
        </Card>
      )}

      <Card className="mt-6 px-5 py-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2.5">
            <StatusDot health={status.health} />
            <span className="text-sm font-semibold text-ink">{status.healthLabel}</span>
            {status.dryRun && <Chip color="yellow">Dry run</Chip>}
            {!status.enabled && <Chip color="neutral">Sync off</Chip>}
            {!status.onlyThisDevice && <Chip color="neutral">Not polling this device</Chip>}
          </div>
          <div className="flex flex-wrap items-center gap-2">
            {needsLogin && (
              <Button size="sm" variant="accent" onClick={() => void openLogin()}>
                {status.hasSession ? 'Log in again' : 'Log in'}
              </Button>
            )}
            <Button size="sm" variant="soft" disabled={refreshDisabled} onClick={() => void refreshNow()}>
              <ArrowClockwise size={14} aria-hidden /> Refresh now
            </Button>
          </div>
        </div>

        <div className="mt-3 space-y-1 text-xs text-ink-2">
          {status.lastError && <p className="text-chip-red-text">{status.lastError}</p>}
          {status.pauseReason && <p>{status.pauseReason}</p>}
          {status.backoffMs > 0 && status.health !== 'CONNECTED' && (
            <p>Next automatic retry in about {retryMin} min. Saved data is kept.</p>
          )}
          {status.consecutiveUnexpectedSweeps > 0 && (
            <p>
              {status.consecutiveUnexpectedSweeps} unexpected result{status.consecutiveUnexpectedSweeps === 1 ? '' : 's'} in a row
              — polling stops after 3 until you refresh or log in.
            </p>
          )}
          <p>
            {status.hasSession ? 'CUOnline session saved on this device.' : 'No CUOnline session saved yet.'} Last sweep{' '}
            {when(status.lastSweepAt)} · last keep-alive {when(status.lastKeepAliveAt)}.
          </p>
        </div>

        <div className="mt-4 flex items-center justify-between gap-4 border-t border-line pt-3">
          <div>
            <p className="text-[13px] font-medium text-ink">Background sync</p>
            <p className="mt-0.5 text-xs text-ink-2">
              Keep-alive every {status.keepAliveMin} min, full check every {status.sweepMin} min. Quiet hours{' '}
              {formatPortalHour(status.quietStartMin)}–{formatPortalHour(status.quietEndMin)}.
            </p>
          </div>
          <Switch checked={status.enabled} onChange={(v) => void patch({ enabled: v })} label="Background sync" />
        </div>

        {status.dryRun && (
          <p className="mt-3 rounded-[10px] bg-chip-yellow-bg/50 px-3 py-2 text-xs text-chip-yellow-text">
            Dry run is on: changes are logged here only — no notifications and nothing is imported into Tasks, Attendance or
            Courses.
          </p>
        )}
        {refreshDisabled && status.hasSession && status.enabled && !status.onlyThisDevice && (
          <p className="mt-3 text-xs text-ink-2">
            This device is set not to poll. Enable "Only this device polls" in Portal settings to refresh from here.
          </p>
        )}
        {!status.enabled && (
          <p className="mt-3 text-xs text-ink-2">
            Background sync is off. Turn it on to enable Refresh now and automatic checks.
          </p>
        )}
      </Card>

      {!status.hasSession && (
        <Card className="mt-4 flex items-start gap-3 px-5 py-4">
          <PlugsConnected size={20} className="mt-0.5 shrink-0 text-accent" aria-hidden />
          <div>
            <p className="text-sm font-medium text-ink">Connect CUOnline</p>
            <p className="mt-1 text-[13px] leading-relaxed text-ink-2">
              Tap Log in to open the CUOnline login page inside Kairo. Sign in and solve the CAPTCHA yourself; Kairo
              only reads attendance, marks and assignments. It never submits forms or changes portal data.
            </p>
          </div>
        </Card>
      )}

      {status.hasSession && !status.setupDone && (
        <Card className="mt-4 px-5 py-4">
          <div className="flex items-start gap-3">
            <BatteryCharging size={20} className="mt-0.5 shrink-0 text-accent" aria-hidden />
            <div className="min-w-0 flex-1">
              <p className="text-sm font-semibold text-ink">Keep checks running on Infinix / HiOS</p>
              <p className="mt-1 text-[13px] leading-relaxed text-ink-2">
                Android may stop background checks unless Kairo is exempted. In order:
              </p>
              <ol className="mt-2 list-decimal space-y-1 pl-4 text-[13px] text-ink-2">
                <li>Battery settings → set Kairo to Unrestricted (don't optimise).</li>
                <li>Auto-start settings → allow Kairo to start in the background.</li>
                <li>Recent apps → open Kairo's menu and lock it.</li>
                <li>Phone Master / cleaner apps → whitelist Kairo or turn off automatic cleaning.</li>
              </ol>
              <div className="mt-3 flex flex-wrap gap-2">
                <Button size="sm" variant="soft" onClick={() => void openSystem(() => PortalMonitor.openBatterySettings())}>
                  Battery settings
                </Button>
                <Button size="sm" variant="soft" onClick={() => void openSystem(() => PortalMonitor.openAutoStartSettings())}>
                  Auto-start
                </Button>
                <Button size="sm" variant="soft" onClick={() => void openSystem(() => PortalMonitor.openAppInfo())}>
                  App info
                </Button>
                <Button size="sm" variant="ghost" onClick={() => void patch({ setupDone: true })}>
                  Done
                </Button>
              </div>
            </div>
          </div>
        </Card>
      )}

      <SectionHeader
        title="Courses"
        hint="Latest read-only data per course. Each page keeps its last check time."
        className="mt-8"
      />

      {status.courses.length === 0 ? (
        <Card className="mt-3 px-5 py-6 text-center text-[13px] text-ink-2">
          No courses read yet. {status.hasSession ? 'Tap Refresh now to run the first check.' : 'Log in first, then refresh.'}{' '}
          The first check saves a silent baseline.
        </Card>
      ) : (
        <div className="mt-3 space-y-4">
          {status.courses.map((c) => (
            <Card key={c.id} className="overflow-hidden">
              <div className="px-5 py-4">
                <h3 className="text-sm font-semibold text-ink">{c.name}</h3>
                <p className="mt-0.5 font-mono text-[11px] text-ink-3">#{c.id}</p>
              </div>
              {PORTAL_PAGES.map((p) => (
                <PageBlock key={p.page} course={c} page={p.page} label={p.label} />
              ))}
            </Card>
          ))}
        </div>
      )}

      <SectionHeader
        title="Recent changes"
        hint="New absences, marks or assignments found by background checks."
        className="mt-8"
      />
      <Card className="mt-3 px-5 py-1">
        {recentChanges.length === 0 ? (
          <p className="py-4 text-[13px] text-ink-3">
            Nothing recorded yet. The first check just saves a baseline without notifying.
          </p>
        ) : (
          <ul className="divide-y divide-line">
            {recentChanges.map((ch, i) => (
              <li key={`${ch.at}-${i}`} className="flex gap-3 py-2.5 text-xs">
                <span className="shrink-0 font-mono text-[11px] text-ink-3">{format(ch.at, 'd MMM HH:mm')}</span>
                <span className="min-w-0 break-words text-ink-2">{ch.text}</span>
              </li>
            ))}
          </ul>
        )}
      </Card>

      {status.samples.length > 0 && (
        <>
          <SectionHeader
            title="Saved samples"
            hint="A page layout wasn't recognised. Redacted HTML is stored on this device so the parser can be fixed."
            className="mt-8"
          />
          <Card className="mt-3 px-5 py-4">
            <ul className="space-y-2">
              {status.samples.map((s) => (
                <li key={s.path} className="text-xs">
                  <span className="font-medium text-ink">{s.name}</span>{' '}
                  <span className="text-ink-3">({Math.max(1, Math.round(s.size / 1024))} KB)</span>
                  <p className="mt-0.5 break-all font-mono text-[11px] text-ink-2">{s.path}</p>
                </li>
              ))}
            </ul>
            <p className="mt-3 text-xs leading-relaxed text-ink-2">
              Pull them with: <span className="font-mono">adb pull {status.samplesDir}/</span>
            </p>
          </Card>
        </>
      )}

      <div className="mt-8">
        <Link to="/portal/settings" className="inline-flex items-center gap-1.5 text-[13px] font-medium text-accent">
          Portal settings <ArrowRight size={14} aria-hidden />
        </Link>
      </div>
    </div>
  )
}
