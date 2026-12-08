import type { OAuthAuthorizationDetails } from '@supabase/supabase-js'
import { supabase } from '../lib/supabase'
import { CLAUDE_CLIENT_ID } from '../rules/claude'

/*
 * Claude 커넥터 연결(FR-21, DEC-116·DEC-120, Design §4.8). 허락·끊기는 Supabase Auth OAuth 서버가 맡고,
 * 마지막 사용은 함수 `mcp`가 남기는 접근 기록(0048 mcp_call, 본인 것만)에서 읽는다
 */

export interface ClaudeConnection {
  /** 허락한 때. null = 연결 안 됨 */
  grantedAt: string | null
  lastCall: { called_at: string; tool: string } | null
}

export async function loadClaudeConnection(): Promise<ClaudeConnection> {
  const [grants, calls] = await Promise.all([
    supabase.auth.oauth.listGrants(),
    supabase.from('mcp_call').select('called_at,tool').order('called_at', { ascending: false }).limit(1),
  ])
  if (grants.error) {
    console.error('list oauth grants failed', grants.error)
    throw grants.error
  }
  // 마지막 사용은 덧붙는 정보라 못 읽어도 연결 상태는 보여 준다
  if (calls.error) console.warn('load mcp_call failed', calls.error)
  const grant = grants.data.find((g) => g.client.id === CLAUDE_CLIENT_ID) ?? null
  return { grantedAt: grant?.granted_at ?? null, lastCall: calls.data?.[0] ?? null }
}

/** 연결 끊기: 그 앱의 허락·세션·새로 고침 열쇠를 지운다 → 함수가 다음 호출부터 401 */
export async function disconnectClaude(): Promise<void> {
  const { error } = await supabase.auth.oauth.revokeGrant({ clientId: CLAUDE_CLIENT_ID })
  if (error) {
    console.error('revoke oauth grant failed', error)
    throw error
  }
}

export type ConsentRequest = { kind: 'ask'; details: OAuthAuthorizationDetails } | { kind: 'redirect'; url: string }

/** 허락 요청 읽기. 이미 허락한 적이 있으면 서버가 돌아갈 주소를 바로 준다 */
export async function loadConsentRequest(authorizationId: string): Promise<ConsentRequest> {
  const { data, error } = await supabase.auth.oauth.getAuthorizationDetails(authorizationId)
  if (error || !data) {
    console.warn('load oauth authorization failed', error)
    throw error ?? new Error('no authorization details')
  }
  return 'authorization_id' in data ? { kind: 'ask', details: data } : { kind: 'redirect', url: data.redirect_url }
}

/** 허락·거절 → Claude로 돌아갈 주소(돌아가기는 화면이 한다 — '연결했어요'를 잠깐 보여 주려고) */
export async function decideConsent(authorizationId: string, allow: boolean): Promise<string> {
  const opts = { skipBrowserRedirect: true }
  const { data, error } = allow
    ? await supabase.auth.oauth.approveAuthorization(authorizationId, opts)
    : await supabase.auth.oauth.denyAuthorization(authorizationId, opts)
  if (error || !data) {
    console.error('oauth consent decision failed', error)
    throw error ?? new Error('no redirect url')
  }
  return data.redirect_url
}
