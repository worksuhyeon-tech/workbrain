import { useEffect, useState } from 'react'
import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom'
import { AppShell } from './components/AppShell'
import { useAuth } from './lib/session'
import { clearConsentReturn, CONSENT_PATH, peekConsentReturn } from './rules/claude'
import { ConsentScreen } from './screens/ConsentScreen'
import { LoginScreen } from './screens/LoginScreen'
import { ProjectsScreen } from './screens/ProjectsScreen'
import { RecordDetailScreen } from './screens/RecordDetailScreen'
import { RecordsScreen } from './screens/RecordsScreen'
import { ReviewScreen } from './screens/ReviewScreen'
import { SearchScreen } from './screens/SearchScreen'
import { SettingsScreen } from './screens/SettingsScreen'
import { TodayScreen } from './screens/TodayScreen'

export function App() {
  const auth = useAuth()
  // Claude 허락 화면에서 로그인하고 첫 주소로 돌아왔으면 허락 화면으로 다시 보낸다(DEC-116). 처음 한 번만 읽는다
  const [consentReturn] = useState(() => peekConsentReturn(window.sessionStorage, window.location.origin))
  useEffect(() => {
    if (auth.kind !== 'signedIn' || !consentReturn) return
    clearConsentReturn(window.sessionStorage)
    window.location.replace(consentReturn)
  }, [auth.kind, consentReturn])

  // 저장된 로그인을 다 읽기 전에는 아무 화면도 서버를 부르지 않는다(lib/session.ts)
  if (auth.kind === 'loading') return <div className="grid min-h-screen place-items-center text-sm text-muted">불러오는 중…</div>
  if (auth.kind === 'signedIn' && consentReturn) return <div className="grid min-h-screen place-items-center text-sm text-muted">Claude 연결로 돌아가는 중…</div>
  // Claude 연결 허락은 앱 틀(메뉴) 없이 로그인 화면과 같은 2패널(목업 workbrain-oauth-consent.html)
  if (window.location.pathname === CONSENT_PATH) return <ConsentScreen signedIn={auth.kind === 'signedIn'} />
  if (auth.kind === 'signedOut') return <LoginScreen />

  return (
    <BrowserRouter>
      <AppShell email={auth.session.user.email ?? ''}>
        <Routes>
          <Route path="/" element={<TodayScreen />} />
          {/* 고른 항목이 바뀌어도 화면을 새로 열지 않게(트리 접힘 유지) 주소 하나로 */}
          <Route path="/projects/:key?" element={<ProjectsScreen />} />
          {/* 모든 할 일은 프로젝트 화면 안(목업 S07·앱과 같음). 예전 주소로 와도 그곳으로 */}
          <Route path="/tasks" element={<Navigate to="/projects" replace />} />
          <Route path="/search" element={<SearchScreen />} />
          <Route path="/records" element={<RecordsScreen />} />
          <Route path="/records/:id" element={<RecordDetailScreen />} />
          <Route path="/review" element={<ReviewScreen />} />
          {/* 허락 뒤 서버가 /settings?calendar=결과 로 돌려보낸다(구글 캘린더 연결) */}
          <Route path="/settings" element={<SettingsScreen email={auth.session.user.email ?? ''} />} />
          <Route path="*" element={<Navigate to="/" replace />} />
        </Routes>
      </AppShell>
    </BrowserRouter>
  )
}
