import type { OAuthAuthorizationDetails } from '@supabase/supabase-js'
import { useEffect, useState } from 'react'
import { AUTH_PRIMARY, AUTH_SECONDARY, AUTH_TITLE, AuthLayout } from '../components/AuthLayout'
import { decideConsent, loadConsentRequest } from '../data/claude'
import { signInWithGoogle } from '../lib/session'
import { hostOf, rememberConsentReturn } from '../rules/claude'

type Step =
  | { kind: 'loading' }
  | { kind: 'ask'; details: OAuthAuthorizationDetails }
  | { kind: 'leaving'; done: boolean; host: string }
  | { kind: 'gone' }

const CHECK = (
  <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth={2.4} aria-hidden="true" className="mt-0.5 flex-none text-good">
    <path d="M20 6 9 17l-5-5" />
  </svg>
)

const CAN: [string, string][] = [
  ['할 일 넣기', '기한·프로젝트·담당·우선순위·하위 할 일까지. 곳을 짐작할 때는 바로 넣지 않고 검토함에 제안해요'],
  ['검토함에 고치기 제안', '있는 할 일의 곳·제목·기한·담당·중요도. 앱에서 승인해야 바뀌어요'],
  ['오늘 할 일·할 일 찾기', '제목·곳·기한·담당자 이름을 읽어요'],
  ['업무 메모 저장·찾기', 'Claude가 정리한 업무 대화를 주제별 지식 줄과 근거 문장으로 바로 저장하고, 글자로 찾아요'],
  ['프로젝트·반복실행 목록', '넣을 곳을 고를 때'],
]

/**
 * Claude 연결 허락 화면(FR-21, DEC-116·DEC-120·DEC-121, Design §4.8.3, 목업 workbrain-oauth-consent.html).
 * Supabase가 /oauth/consent?authorization_id=… 로 보낸다. 로그인 전이면 로그인부터(돌아올 주소를 적어 둠)
 */
export function ConsentScreen({ signedIn }: { signedIn: boolean }) {
  const authorizationId = new URLSearchParams(window.location.search).get('authorization_id')
  const [step, setStep] = useState<Step>({ kind: 'loading' })
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    if (!signedIn) return
    if (!authorizationId) {
      setStep({ kind: 'gone' })
      return
    }
    let alive = true
    loadConsentRequest(authorizationId)
      .then((r) => {
        if (!alive) return
        // 이미 허락한 적이 있으면 묻지 않고 Claude로 바로 돌아간다
        if (r.kind === 'redirect') {
          setStep({ kind: 'leaving', done: true, host: hostOf(r.url) })
          window.location.assign(r.url)
        } else setStep({ kind: 'ask', details: r.details })
      })
      .catch(() => alive && setStep({ kind: 'gone' }))
    return () => {
      alive = false
    }
  }, [signedIn, authorizationId])

  const login = async () => {
    setBusy(true)
    setError(null)
    rememberConsentReturn(window.sessionStorage, window.location.href)
    try {
      await signInWithGoogle()
    } catch (e) {
      console.error('Google sign-in failed', e)
      setError('로그인 창을 열지 못했어요. 잠시 뒤 다시 눌러 주세요.')
      setBusy(false)
    }
  }

  const decide = async (allow: boolean) => {
    if (!authorizationId) return
    setBusy(true)
    setError(null)
    try {
      const url = await decideConsent(authorizationId, allow)
      setStep({ kind: 'leaving', done: allow, host: hostOf(url) })
      window.location.assign(url)
    } catch {
      setError('처리하지 못했어요. 요청이 끝났을 수 있으니 Claude에서 [연결]을 다시 눌러 주세요.')
      setBusy(false)
    }
  }

  return (
    <AuthLayout
      title={
        <>
          Claude에게 말하면,
          <br />
          할 일로 바로.
        </>
      }
      sub={<>Claude 대화에서 "내일 3시까지 보고서 정리 넣어줘"라고 하면 WorkBrain 할 일로 바로 들어가요. 오늘 할 일도 Claude에게 물어볼 수 있어요.</>}
    >
      {!signedIn ? (
        <>
          <Head title="먼저 로그인해 주세요" />
          <button type="button" onClick={login} disabled={busy} className={AUTH_PRIMARY}>
            {busy ? '로그인 창으로 가는 중…' : 'Google로 로그인'}
          </button>
          <ErrorLine text={error} />
          <p className="mt-3 text-[13px] leading-relaxed text-muted">
            로그인하면 이 화면으로 돌아와 연결을 이어서 해요. <b className="text-body">등록된 본인 Google 계정만</b> 로그인됩니다.
          </p>
        </>
      ) : step.kind === 'loading' ? (
        <p className="text-sm text-muted">연결 요청을 읽는 중…</p>
      ) : step.kind === 'gone' ? (
        <>
          <Head title="연결 요청이 끝났어요" />
          <p className="text-[13px] leading-relaxed text-muted">시간이 지났거나 이미 처리한 요청이에요. claude.ai › 사용자 지정 › 커넥터에서 [연결]을 다시 눌러 주세요.</p>
        </>
      ) : step.kind === 'leaving' ? (
        <div className="text-center">
          <div className="mb-4 text-[40px] leading-none text-good">{step.done ? '✓' : ''}</div>
          <h2 className={`mb-3 ${AUTH_TITLE}`}>{step.done ? '연결했어요' : '연결하지 않았어요'}</h2>
          <p className="text-[13px] text-muted">{step.host}로 돌아가는 중… 이 창은 닫아도 돼요.</p>
        </div>
      ) : (
        <Ask details={step.details} busy={busy} error={error} onDecide={decide} />
      )}
    </AuthLayout>
  )
}

function Head({ title }: { title: string }) {
  return (
    <>
      <div className="mb-1.5 font-hand text-2xl leading-none text-primary">Claude 연결</div>
      <h2 className={`mb-6 ${AUTH_TITLE}`}>{title}</h2>
    </>
  )
}

function ErrorLine({ text }: { text: string | null }) {
  if (!text) return null
  return (
    <p role="alert" className="mt-3 text-sm text-crit">
      {text}
    </p>
  )
}

function Ask({ details, busy, error, onDecide }: { details: OAuthAuthorizationDetails; busy: boolean; error: string | null; onDecide: (allow: boolean) => void }) {
  const name = details.client.name || 'Claude'
  return (
    <>
      <Head title={`${name}가 WorkBrain을 쓰려고 해요`} />

      <div className="mb-6 flex items-center gap-3 rounded-3xl border border-border bg-card px-4 py-3">
        <div className="grid size-10 flex-none place-items-center rounded-lg bg-[#d97757] text-lg font-extrabold text-white">{name.slice(0, 1)}</div>
        <div className="min-w-0 flex-1">
          <div className="text-[15px] font-bold text-ink">{name}</div>
          <div className="text-[13px] text-muted">허락하면 {hostOf(details.redirect_uri)}로 돌아가요</div>
        </div>
      </div>

      <ul className="mb-4 grid gap-2">
        {CAN.map(([head, desc]) => (
          <li key={head} className="flex gap-3 text-[15px] leading-snug text-body">
            {CHECK}
            <span>
              <b>{head}</b> — {desc}
            </span>
          </li>
        ))}
      </ul>
      <p className="mb-4 text-[13px] leading-relaxed text-muted">할 일을 직접 고치거나 끝내거나 지우지 않아요. 회의록·녹음·전사는 열지 않아요.</p>

      <p className="rounded-lg border border-border bg-surface p-3 text-[13px] leading-relaxed text-muted">
        {name}가 읽거나 넣은 내용은 <b className="text-body">Anthropic(Claude)으로 가서 대화에 남아요</b>. 연결은 설정 › Claude 연결에서 언제든 끊을 수 있어요.
      </p>

      <div className="mt-6 flex gap-2">
        <button type="button" disabled={busy} onClick={() => onDecide(false)} className={AUTH_SECONDARY}>
          거절
        </button>
        <button type="button" disabled={busy} onClick={() => onDecide(true)} className={AUTH_PRIMARY}>
          허락
        </button>
      </div>
      <ErrorLine text={error} />
      <p className="mt-4 text-center text-[13px] text-muted">
        <b className="text-body">{details.user.email}</b>(으)로 로그인됨
      </p>
    </>
  )
}
