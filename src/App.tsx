import { useEffect } from 'react'
import { Route, Routes, useNavigate } from 'react-router-dom'
import { MotionConfig } from 'motion/react'
import { AppShell } from './components/AppShell'
import { DashboardScreen } from './screens/DashboardScreen'
import { ScheduleScreen } from './screens/ScheduleScreen'
import { ExamsScreen } from './screens/ExamsScreen'
import { TasksScreen } from './screens/TasksScreen'
import { PersonalScreen } from './screens/PersonalScreen'
import { CoursesScreen } from './screens/CoursesScreen'
import { AttendanceScreen } from './screens/AttendanceScreen'
import { AssistantScreen } from './screens/AssistantScreen'
import { ImportScreen } from './screens/ImportScreen'
import { SettingsScreen } from './screens/SettingsScreen'
import { MoreScreen } from './screens/MoreScreen'
import { PortalScreen } from './screens/PortalScreen'
import { PortalSettingsScreen } from './screens/PortalSettingsScreen'
import { PortalMonitor, isNativePortal, syncPortalAssignments } from './lib/portal'

export default function App() {
  const navigate = useNavigate()

  useEffect(() => {
    if (!isNativePortal()) return
    const handleLoginRequest = async () => {
      try {
        const { requested } = await PortalMonitor.consumeLoginRequest()
        if (requested) navigate('/portal?login=1')
      } catch {
        // Native plugin not ready; nothing to open.
      }
    }
    const sync = () => void syncPortalAssignments()
    const onVis = () => {
      if (document.visibilityState !== 'visible') return
      sync()
      void handleLoginRequest()
    }
    sync()
    void handleLoginRequest()
    const timer = window.setInterval(() => {
      if (document.visibilityState === 'visible') sync()
    }, 15000)
    document.addEventListener('visibilitychange', onVis)
    return () => {
      window.clearInterval(timer)
      document.removeEventListener('visibilitychange', onVis)
    }
  }, [navigate])

  return (
    <MotionConfig reducedMotion="user">
      <Routes>
        <Route element={<AppShell />}>
          <Route index element={<DashboardScreen />} />
          <Route path="/schedule" element={<ScheduleScreen />} />
          <Route path="/exams" element={<ExamsScreen />} />
          <Route path="/tasks" element={<TasksScreen />} />
          <Route path="/personal" element={<PersonalScreen />} />
          <Route path="/courses" element={<CoursesScreen />} />
          <Route path="/attendance" element={<AttendanceScreen />} />
          <Route path="/assistant" element={<AssistantScreen />} />
          <Route path="/import" element={<ImportScreen />} />
          <Route path="/settings" element={<SettingsScreen />} />
          <Route path="/more" element={<MoreScreen />} />
          <Route path="/portal" element={<PortalScreen />} />
          <Route path="/portal/settings" element={<PortalSettingsScreen />} />
        </Route>
      </Routes>
    </MotionConfig>
  )
}
