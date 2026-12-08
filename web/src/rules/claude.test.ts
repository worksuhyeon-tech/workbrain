import { describe, expect, it } from 'vitest'
import { clearConsentReturn, CONSENT_PATH, hostOf, lastUseText, peekConsentReturn, rememberConsentReturn, sinceText } from './claude'

// 오늘 = 2026-12-08(화) 서울 오후
const NOW = new Date('2026-12-08T06:00:00Z')

class MemoryStorage implements Storage {
  private m = new Map<string, string>()
  get length() {
    return this.m.size
  }
  clear() {
    this.m.clear()
  }
  getItem(k: string) {
    return this.m.get(k) ?? null
  }
  key(i: number) {
    return [...this.m.keys()][i] ?? null
  }
  removeItem(k: string) {
    this.m.delete(k)
  }
  setItem(k: string, v: string) {
    this.m.set(k, v)
  }
}

describe('Claude 연결 칸 글', () => {
  it('연결한 날·마지막 사용', () => {
    expect(sinceText('2026-12-07T23:30:00Z')).toBe('12/8 연결')
    expect(lastUseText({ called_at: '2026-12-08T06:10:00Z', tool: 'add_task' }, NOW)).toBe('마지막 사용 오늘 오후 3:10 (할 일 넣기)')
    expect(lastUseText({ called_at: '2026-12-06T23:05:00Z', tool: 'today_tasks' }, NOW)).toBe('마지막 사용 12/7 오전 8:05 (오늘 할 일)')
    expect(lastUseText({ called_at: '2026-12-08T03:00:00Z', tool: 'find_tasks' }, NOW)).toBe('마지막 사용 오늘 오후 12:00 (할 일 찾기)')
    expect(lastUseText(null, NOW)).toBe('아직 쓰지 않았어요')
  })

  it('허락 화면의 돌아갈 곳', () => {
    expect(hostOf('https://claude.ai/api/mcp/auth_callback')).toBe('claude.ai')
    expect(hostOf('이상한 주소')).toBe('이상한 주소')
  })
})

describe('로그인 뒤 허락 화면으로 돌아오기', () => {
  const origin = 'https://workbrain-web.vercel.app'
  const consent = `${origin}${CONSENT_PATH}?authorization_id=abc`

  it('적어 둔 허락 화면 주소, 지우면 끝', () => {
    const s = new MemoryStorage()
    rememberConsentReturn(s, consent, NOW)
    expect(peekConsentReturn(s, origin, NOW)).toBe(consent)
    expect(peekConsentReturn(s, origin, NOW)).toBe(consent)
    clearConsentReturn(s)
    expect(peekConsentReturn(s, origin, NOW)).toBeNull()
  })

  it('10분 지난 것·다른 사이트·다른 화면·망가진 값은 버린다', () => {
    const s = new MemoryStorage()
    rememberConsentReturn(s, consent, NOW)
    expect(peekConsentReturn(s, origin, new Date(NOW.getTime() + 10 * 60 * 1000 + 1))).toBeNull()
    rememberConsentReturn(s, `https://evil.example${CONSENT_PATH}?authorization_id=abc`, NOW)
    expect(peekConsentReturn(s, origin, NOW)).toBeNull()
    rememberConsentReturn(s, `${origin}/settings`, NOW)
    expect(peekConsentReturn(s, origin, NOW)).toBeNull()
    s.setItem('wb.consentReturn', 'not json')
    expect(peekConsentReturn(s, origin, NOW)).toBeNull()
  })
})
