import { seoulToday } from './dates'
import { seoulDate, seoulTime } from './tasks'

/*
 * Claude 커넥터(FR-21, DEC-116·DEC-120, Design §4.8) 화면 규칙 — 앱 more/ClaudeSection.kt와 같게(고치면 두 곳을 같이)
 */

/** Supabase 대시보드에 등록한 'Claude' OAuth 앱 ID. 비밀이 아니라 화면에 보여 주고 복사하게 한다 */
export const CLAUDE_CLIENT_ID = '907ff149-adb3-4a92-9e22-f9711e19d081'
/** Claude 커넥터에 넣을 주소(함수 `mcp`) */
export const MCP_URL = 'https://xupzzlpmysnljxlmygjy.supabase.co/functions/v1/mcp'
/** Supabase가 허락을 물으러 보내는 웹 주소(대시보드 Authorization Path) */
export const CONSENT_PATH = '/oauth/consent'

const TOOL_LABEL: Record<string, string> = {
  list_places: '곳 목록',
  add_task: '할 일 넣기',
  today_tasks: '오늘 할 일',
  find_tasks: '할 일 찾기',
  suggest_task: '검토함 제안',
  suggest_change: '검토함 제안',
  save_work_memo: '업무 메모 저장',
  find_work_memo: '업무 메모 찾기',
}

const ampm = (hm: string) => {
  const h = Number(hm.slice(0, 2))
  const h12 = h % 12 === 0 ? 12 : h % 12
  return `${h < 12 ? '오전' : '오후'} ${h12}:${hm.slice(3, 5)}`
}

const md = (date: string) => `${Number(date.slice(5, 7))}/${Number(date.slice(8, 10))}`

/** '12/8 연결' */
export function sinceText(grantedAt: string): string {
  const d = seoulDate(grantedAt)
  return d ? `${md(d)} 연결` : '연결됨'
}

/** '마지막 사용 오늘 오후 3:10 (할 일 넣기)' · 기록이 없으면 '아직 쓰지 않았어요' */
export function lastUseText(call: { called_at: string; tool: string } | null, now: Date = new Date()): string {
  if (!call) return '아직 쓰지 않았어요'
  const d = seoulDate(call.called_at)
  const t = seoulTime(call.called_at)
  if (!d || !t) return '아직 쓰지 않았어요'
  const day = d === seoulToday(now) ? '오늘' : md(d)
  const what = TOOL_LABEL[call.tool]
  return `마지막 사용 ${day} ${ampm(t)}${what ? ` (${what})` : ''}`
}

/** 허락 화면에 보여 줄 돌아갈 곳(MCP 규격: redirect_uri의 호스트를 보여 줘야 함). 못 읽으면 주소 그대로 */
export function hostOf(uri: string): string {
  try {
    return new URL(uri).host
  } catch {
    return uri
  }
}

// ── 로그인 뒤 허락 화면으로 돌아오기 ──
// Google 로그인은 웹 첫 주소로 돌아오므로, 허락 화면에서 로그인할 때 주소를 적어 두고 로그인 뒤 그 주소로 보낸다.
// 허락 요청은 곧 끝나므로(Supabase 10분) 10분 지난 것은 버린다

const RETURN_KEY = 'wb.consentReturn'
const RETURN_TTL_MS = 10 * 60 * 1000

export function rememberConsentReturn(storage: Storage, href: string, now: Date = new Date()): void {
  storage.setItem(RETURN_KEY, JSON.stringify({ href, at: now.getTime() }))
}

/** 적어 둔 주소가 이 웹의 허락 화면이고 10분 안이면 돌려준다(지우지 않음 — 화면을 그리는 중에도 불러서) */
export function peekConsentReturn(storage: Storage, origin: string, now: Date = new Date()): string | null {
  try {
    const saved = JSON.parse(storage.getItem(RETURN_KEY) ?? 'null') as { href?: unknown; at?: unknown } | null
    if (!saved || typeof saved.href !== 'string' || typeof saved.at !== 'number') return null
    if (now.getTime() - saved.at > RETURN_TTL_MS) return null
    const u = new URL(saved.href)
    return u.origin === origin && u.pathname === CONSENT_PATH ? u.href : null
  } catch {
    return null
  }
}

export function clearConsentReturn(storage: Storage): void {
  storage.removeItem(RETURN_KEY)
}
