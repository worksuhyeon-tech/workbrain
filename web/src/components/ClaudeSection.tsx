import { useCallback, useEffect, useState } from 'react'
import { type ClaudeConnection, disconnectClaude, loadClaudeConnection } from '../data/claude'
import { cn } from '../lib/cn'
import { CLAUDE_CLIENT_ID, lastUseText, MCP_URL, sinceText } from '../rules/claude'
import { BTN_GHOST, CARD, PILL } from './ui'

type State = { kind: 'loading' } | { kind: 'failed' } | { kind: 'ready'; conn: ClaudeConnection }

const COPY_ROW = 'flex items-center gap-3 rounded-lg border border-border bg-surface px-4 py-2 text-[13px]'

/**
 * 설정 › Claude 연결(FR-21, DEC-120 ④, Design §4.8.4, 목업 workbrain-settings.html #claude). 앱 더보기 ClaudeSection.kt와 같은 내용.
 * 연결은 Claude 쪽에서 시작하므로 여기는 상태·마지막 사용·[연결 끊기]와, 연결 안 됐을 때 넣을 값 안내만 둔다
 */
export function ClaudeSection({ onToast }: { onToast: (text: string) => void }) {
  const [state, setState] = useState<State>({ kind: 'loading' })
  const [busy, setBusy] = useState(false)

  const refresh = useCallback(async () => {
    try {
      setState({ kind: 'ready', conn: await loadClaudeConnection() })
    } catch {
      setState({ kind: 'failed' })
    }
  }, [])

  useEffect(() => {
    void refresh()
    // claude.ai 탭에서 연결하고 돌아오면 바로 '연결됨'이 보이게
    const onVisible = () => document.visibilityState === 'visible' && void refresh()
    document.addEventListener('visibilitychange', onVisible)
    return () => document.removeEventListener('visibilitychange', onVisible)
  }, [refresh])

  const disconnect = async () => {
    setBusy(true)
    try {
      await disconnectClaude()
      await refresh()
      onToast('Claude 연결을 끊었어요 · Claude에서 다시 쓰려면 [연결]부터 다시 해요')
    } catch {
      onToast('연결을 끊지 못했어요. 잠시 뒤 다시 해 주세요')
    } finally {
      setBusy(false)
    }
  }

  const copy = async (value: string) => {
    try {
      await navigator.clipboard.writeText(value)
      onToast('복사했어요')
    } catch {
      onToast('복사하지 못했어요. 글자를 직접 골라 복사해 주세요')
    }
  }

  const connected = state.kind === 'ready' && state.conn.grantedAt !== null

  return (
    <section aria-labelledby="claude-title" className={cn(CARD, 'mb-4 p-6')}>
      <h2 id="claude-title" className="text-xl font-bold">
        Claude 연결
      </h2>
      <p className="mt-1 mb-4 text-sm leading-relaxed text-muted">
        Claude 대화에서 <b className="text-ink">할 일을 넣고</b>, 오늘 할 일·할 일을 <b className="text-ink">물어볼 수 있어요</b>. Claude 웹·폰 앱·Claude Code가 이 연결 하나를 같이 써요.
      </p>

      <div className={cn('mb-6 flex flex-wrap items-center gap-3 rounded-lg border p-3 text-sm', connected ? 'border-good/30 bg-good-soft/60' : 'border-border bg-surface')}>
        {state.kind === 'loading' && <span className="text-muted">연결 상태를 불러오는 중…</span>}
        {state.kind === 'failed' && (
          <>
            <span className="min-w-[200px] flex-1 text-body">연결 상태를 불러오지 못했어요.</span>
            <button type="button" onClick={() => void refresh()} className={BTN_GHOST}>
              다시 시도
            </button>
          </>
        )}
        {state.kind === 'ready' && state.conn.grantedAt !== null && (
          <>
            <span className={cn(PILL, 'bg-good-soft text-good')}>연결됨</span>
            <span className="min-w-[200px] flex-1 text-body">
              {sinceText(state.conn.grantedAt)} · {lastUseText(state.conn.lastCall)}
            </span>
            <button type="button" disabled={busy} onClick={() => void disconnect()} className={BTN_GHOST}>
              연결 끊기
            </button>
          </>
        )}
        {state.kind === 'ready' && state.conn.grantedAt === null && (
          <>
            <span className={cn(PILL, 'border border-border bg-card text-muted')}>연결 안 됨</span>
            <span className="min-w-[200px] flex-1 text-body">Claude 쪽에서 연결을 시작해요. 아래 순서대로 한 번만 하면 돼요.</span>
          </>
        )}
      </div>

      {state.kind === 'ready' && !connected && (
        <div className="mb-6 grid gap-2">
          <ol className="mb-1 list-decimal pl-5 text-sm leading-relaxed text-body">
            <li>
              claude.ai › 사용자 지정(Customize) › 커넥터 › [+] › <b>사용자 지정 커넥터 추가</b>
            </li>
            <li>주소를 넣고 [계속] → OAuth › 'Your own OAuth client'에 아래 Client ID를 넣어요(비밀은 비워 둠)</li>
            <li>[추가] → WorkBrain 허락 화면에서 [허락]</li>
          </ol>
          {(
            [
              ['주소', MCP_URL],
              ['Client ID', CLAUDE_CLIENT_ID],
            ] as const
          ).map(([label, value]) => (
            <div key={label} className={COPY_ROW}>
              <span className="w-[72px] flex-none font-bold text-muted">{label}</span>
              <code className="min-w-0 flex-1 truncate font-mono text-ink">{value}</code>
              <button type="button" onClick={() => void copy(value)} className={BTN_GHOST}>
                복사
              </button>
            </div>
          ))}
        </div>
      )}

      <ul className="list-disc border-t border-border pt-4 pl-5 text-[13px] leading-relaxed text-muted">
        <li>Claude가 넣은 할 일은 바로 들어가요(곳을 말하지 않으면 '정리 안 됨'). 곳을 짐작한 할 일과 고치기는 검토함에 제안으로 와서, 승인해야 반영돼요.</li>
        <li>Claude가 읽거나 넣은 내용(할 일 제목·곳·기한·담당자 이름)은 Anthropic(Claude)으로 가서 대화에 남아요. 회의록·녹음·전사는 열지 않아요.</li>
        <li>[연결 끊기]를 누르면 바로 막혀요. Claude에서 커넥터를 지워도 이 연결은 남으니 여기서도 끊어 주세요.</li>
      </ul>
    </section>
  )
}
