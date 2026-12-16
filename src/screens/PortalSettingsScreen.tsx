import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import {
  ArrowClockwise,
  ArrowLeft,
  Bell,
  BatteryCharging,
  Bug,
  GlobeHemisphereWest,
  SignOut,
} from '@phosphor-icons/react'
import { PageHeader } from '../components/PageHeader'
import { Card } from '../components/ui/Card'
import { Button } from '../components/ui/Button'
import { Chip } from '../components/ui/Chip'
import { Switch } from '../components/ui/Switch'
import { SectionHeader } from '../components/ui/SectionHeader'
import { EmptyState } from '../components/ui/EmptyState'
import { Select } from '../components/ui/inputs'
import {
  PortalMonitor,
  formatPortalHour,
  isNativePortal,
  type PortalSettingsPatch,
  type PortalStatus,
} from '../lib/portal'

const errText = (e: unknown) => (e instanceof Error ? e.message : String(e))

const HOURS = Array.from({ length: 24 }, (_, h) => h)

function Row({
  label,
  hint,
  children,
}: {
  label: string
  hint?: string
  children: React.ReactNode
}) {
  return (
    <div className="flex items-center justify-between gap-4 px-5 py-3.5">
      <div className="min-w-0">
        <p className="text-[13px] font-medium text-ink">{label}</p>
        {hint && <p className="mt-0.5 text-xs leading-relaxed text-ink-2">{hint}</p>}
      </div>
      <div className="flex shrink-0 items-center gap-2">{children}</div>
    </div>
  )
}

export function PortalSettingsScreen() {
  const native = isNativePortal()
  const [status, setStatus] = useState<PortalStatus | null>(null)
  const [loadError, setLoadError] = useState('')
  const [notice, setNotice] = useState<{ error: boolean; text: string } | null>(null)

  const load = useCallback(async () => {
    try {
      setStatus(await PortalMonitor.getStatus())
      setLoadError('')
    } catch (e) {
      setLoadError(errText(e))
    }
  }, [])

  useEffect(() => {
    if (native) void load()
  }, [native, load])

  const patch = async (p: PortalSettingsPatch) => {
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
      setNotice({ error: false, text: 'Refresh started — results appear on the Portal page when the check finishes.' })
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

  const askNotifications = async () => {
    try {
      const r = await PortalMonitor.requestNotificationPermission()
      await load()
      if (!r.granted) {
        setNotice({ error: true, text: 'Notifications are still blocked. Allow them for Kairo in Android app settings.' })
      }
    } catch (e) {
      setNotice({ error: true, text: errText(e) })
    }
  }

  const sendTestNotification = async () => {
    try {
      const r = await PortalMonitor.sendTestNotification()
      if (r.posted) {
        setNotice({ error: false, text: 'Test notification sent — check your notification shade.' })
      } else {
        setNotice({ error: true, text: r.reason || 'Could not post a notification.' })
      }
    } catch (e) {
      setNotice({ error: true, text: errText(e) })
    }
  }

  const login = async () => {
    try {
      setNotice(null)
      const r = await PortalMonitor.openLogin()
      await load()
      if (r.loggedIn) setNotice({ error: false, text: 'Logged in to CUOnline.' })
    } catch (e) {
      setNotice({ error: true, text: errText(e) })
    }
  }

  const forget = async () => {
    if (!window.confirm('Forget the CUOnline session and delete portal snapshots and samples on this device?')) return
    try {
      setStatus(await PortalMonitor.forgetSession())
      setNotice({ error: false, text: 'Session forgotten and portal data removed from this device.' })
    } catch (e) {
      setNotice({ error: true, text: errText(e) })
    }
  }

  if (!native) {
    return (
      <div>
        <PageHeader title="Portal settings" sub="Controls for CUOnline background checks" />
        <EmptyState
          icon={GlobeHemisphereWest}
          title="Available in the Android app"
          body="Portal monitoring and its settings live on your Android phone. Nothing is sent to the cloud."
        />
      </div>
    )
  }

  if (!status) {
    return (
      <div>
        <PageHeader
          title="Portal settings"
          action={
            <Link to="/portal">
              <Button size="sm" variant="soft">
                <ArrowLeft size={15} aria-hidden /> Portal
              </Button>
            </Link>
          }
        />
        {loadError ? (
          <Card className="mt-6 px-5 py-6 text-center">
            <p className="text-sm text-chip-red-text">{loadError}</p>
            <Button className="mt-4" size="sm" variant="soft" onClick={() => void load()}>
              Try again
            </Button>
          </Card>
        ) : (
          <Card className="mt-6 px-5 py-6 text-center text-sm text-ink-2">Loading portal settings…</Card>
        )}
      </div>
    )
  }

  const refreshDisabled = !status.enabled || !status.hasSession || !status.onlyThisDevice

  return (
    <div>
      <PageHeader
        title="Portal settings"
        sub="Controls for CUOnline background checks"
        action={
          <Link to="/portal">
            <Button size="sm" variant="soft">
              <ArrowLeft size={15} aria-hidden /> Portal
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

      <SectionHeader title="Monitoring" className="mt-6" />
      <Card className="mt-3 divide-y divide-line">
        <Row label="Background sync" hint="Keep sessions alive and check for new attendance, marks and assignments.">
          <Switch checked={status.enabled} onChange={(v) => void patch({ enabled: v })} label="Background sync" />
        </Row>
        <Row label="Keep-alive interval" hint="Small request to the course list so the portal session doesn't lapse.">
          <Select
            aria-label="Keep-alive interval"
            value={String(status.keepAliveMin)}
            onChange={(e) => void patch({ keepAliveMin: Number(e.target.value) })}
            className="h-9 w-[108px] text-[13px]"
          >
            {[5, 10, 12, 15, 20, 30, 60].map((n) => (
              <option key={n} value={n}>
                {n} min
              </option>
            ))}
          </Select>
        </Row>
        <Row label="Full check interval" hint="Reads attendance, marks and assignments for each course.">
          <Select
            aria-label="Full check interval"
            value={String(status.sweepMin)}
            onChange={(e) => void patch({ sweepMin: Number(e.target.value) })}
            className="h-9 w-[108px] text-[13px]"
          >
            {[30, 45, 60].map((n) => (
              <option key={n} value={n}>
                {n} min
              </option>
            ))}
          </Select>
        </Row>
        <Row label="Quiet hours start" hint="No full checks from this hour until the end hour.">
          <Select
            aria-label="Quiet hours start"
            value={String(status.quietStartMin / 60)}
            onChange={(e) => void patch({ quietStartMin: Number(e.target.value) * 60 })}
            className="h-9 w-[96px] text-[13px]"
          >
            {HOURS.map((h) => (
              <option key={h} value={h}>
                {formatPortalHour(h * 60)}
              </option>
            ))}
          </Select>
        </Row>
        <Row label="Quiet hours end" hint="Full checks resume at or after this hour.">
          <Select
            aria-label="Quiet hours end"
            value={String(status.quietEndMin / 60)}
            onChange={(e) => void patch({ quietEndMin: Number(e.target.value) * 60 })}
            className="h-9 w-[96px] text-[13px]"
          >
            {HOURS.map((h) => (
              <option key={h} value={h}>
                {formatPortalHour(h * 60)}
              </option>
            ))}
          </Select>
        </Row>
        <Row label="Keep-alive during quiet hours" hint="Only the light course-list request; never a full check.">
          <Switch
            checked={status.keepAliveInQuiet}
            onChange={(v) => void patch({ keepAliveInQuiet: v })}
            label="Keep-alive during quiet hours"
          />
        </Row>
        <Row
          label="Only this device polls"
          hint="Keep on so two phones don't check the same account. While off, this phone won't poll."
        >
          <Switch
            checked={status.onlyThisDevice}
            onChange={(v) => void patch({ onlyThisDevice: v })}
            label="Only this device polls"
          />
        </Row>
        <Row
          label="Dry run"
          hint="Log what would change, without sending notifications or importing assignments, attendance or marks into Kairo."
        >
          <Switch checked={status.dryRun} onChange={(v) => void patch({ dryRun: v })} label="Dry run" />
        </Row>
      </Card>

      <SectionHeader title="Checks & session" className="mt-8" />
      <Card className="mt-3 divide-y divide-line">
        <Row
          label="CUOnline session"
          hint={status.hasSession ? 'Session cookie is encrypted on this device.' : 'Log in inside Kairo to start checking.'}
        >
          <Chip color={status.hasSession ? 'green' : 'neutral'}>{status.hasSession ? 'Saved' : 'None'}</Chip>
          <Button size="sm" variant="soft" onClick={() => void login()}>
            {status.hasSession ? 'Log in again' : 'Log in'}
          </Button>
        </Row>
        <Row label="Notifications" hint="Alerts for new absences, marks and assignments. Send test posts one through the same path.">
          <Chip color={status.notificationsEnabled ? 'green' : 'yellow'}>
            {status.notificationsEnabled ? 'Allowed' : 'Blocked'}
          </Chip>
          {status.notificationsEnabled ? (
            <Button size="sm" variant="soft" onClick={() => void sendTestNotification()}>
              Send test
            </Button>
          ) : (
            <Button size="sm" variant="soft" onClick={() => void askNotifications()}>
              <Bell size={14} aria-hidden /> Enable
            </Button>
          )}
        </Row>
        <div className="flex flex-wrap items-center justify-between gap-3 px-5 py-3.5">
          <div>
            <p className="text-[13px] font-medium text-ink">Refresh now</p>
            <p className="mt-0.5 text-xs text-ink-2">
              Runs one full check immediately (sequential, about 1–2 s between requests).
            </p>
          </div>
          <Button size="sm" variant="soft" disabled={refreshDisabled} onClick={() => void refreshNow()}>
            <ArrowClockwise size={14} aria-hidden /> Refresh now
          </Button>
        </div>
        <div className="flex flex-wrap items-center justify-between gap-3 px-5 py-3.5">
          <div>
            <p className="text-[13px] font-medium text-ink">Forget session</p>
            <p className="mt-0.5 text-xs text-ink-2">Deletes saved cookies, snapshots and samples on this device.</p>
          </div>
          <Button size="sm" variant="danger" onClick={() => void forget()}>
            <SignOut size={14} aria-hidden /> Forget
          </Button>
        </div>
      </Card>

      <SectionHeader
        title="Infinix / HiOS reliability"
        hint="Keep Android from stopping background checks when the screen is off."
        className="mt-8"
      />
      <Card className="mt-3 px-5 py-4">
        <p className="text-[13px] leading-relaxed text-ink-2">
          Set Battery to Unrestricted, allow Auto-start, lock Kairo in Recent apps, and whitelist it in Phone Master
          or any cleaner app. You can also mark setup done on the Portal page.
        </p>
        <div className="mt-3 flex flex-wrap gap-2">
          <Button size="sm" variant="soft" onClick={() => void openSystem(() => PortalMonitor.openBatterySettings())}>
            <BatteryCharging size={14} aria-hidden /> Battery settings
          </Button>
          <Button size="sm" variant="soft" onClick={() => void openSystem(() => PortalMonitor.openAutoStartSettings())}>
            Auto-start
          </Button>
          <Button size="sm" variant="soft" onClick={() => void openSystem(() => PortalMonitor.openAppInfo())}>
            App info
          </Button>
        </div>
      </Card>

      <SectionHeader
        title="Debug samples"
        hint="Redacted HTML saved when a portal page layout was not recognised. Stored only on this device."
        className="mt-8"
      />
      <Card className="mt-3 px-5 py-4">
        <div className="flex items-center gap-2 text-[13px] font-medium text-ink">
          <Bug size={16} className="text-ink-2" aria-hidden />
          {status.samples.length} saved sample{status.samples.length === 1 ? '' : 's'}
        </div>
        {status.samples.length === 0 ? (
          <p className="mt-2 text-xs text-ink-3">No samples saved. Every checked page layout was recognised.</p>
        ) : (
          <ul className="mt-2 space-y-2">
            {status.samples.map((s) => (
              <li key={s.path} className="text-xs">
                <span className="font-medium text-ink">{s.name}</span>{' '}
                <span className="text-ink-3">({Math.max(1, Math.round(s.size / 1024))} KB)</span>
                <p className="mt-0.5 break-all font-mono text-[11px] text-ink-2">{s.path}</p>
              </li>
            ))}
          </ul>
        )}
        <p className="mt-3 text-xs leading-relaxed text-ink-2">
          Export with:{' '}
          <span className="break-all font-mono text-[11px]">adb pull {status.samplesDir}/</span>
        </p>
        <p className="mt-2 text-xs leading-relaxed text-ink-2">
          Samples have personal text masked before saving; scripts, input values and query strings are stripped.
        </p>
      </Card>
    </div>
  )
}
