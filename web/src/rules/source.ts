import type { TaskSource } from '../data/types'
import { mdOf } from './records'

/*
 * 할 일 줄 아래 출처 한 줄(앱 data/Para.kt taskSources와 같은 규칙, DEC-123).
 * 검토함에서 승인한 제안 > Claude가 바로 넣음 > 직접 추가(빠른 입력·서랍) 순서로 정한다
 */

/** 승인 이력(task_revision, actor=ai-approved) → 승인 → 제안. 녹음 제안이면 분석 → 전사 → 기록까지 */
export interface SrcRevision {
  task_id: string
  approval_event: {
    change_proposal: {
      origin: string
      source_title: string | null
      created_at: string
      analysis_run: { transcript_version: { source_record: { id: string; title: string | null; occurred_at: string | null; ingested_at: string | null } | null } | null } | null
    } | null
  } | null
}

/** Claude가 바로 넣은 할 일(접근 기록 mcp_call의 add_task 성공 줄, 하위 할 일은 상위만 남음) */
export interface ClaudeAdd {
  task_id: string
  called_at: string
}

export const DIRECT_SOURCE = '직접 추가'
const CLAUDE_DEFAULT_TITLE = 'Claude 대화'

export function taskSources(revisions: SrcRevision[], claudeAdds: ClaudeAdd[]): Map<string, TaskSource> {
  const out = new Map<string, TaskSource>()
  for (const a of claudeAdds) {
    const md = mdOf(a.called_at)
    out.set(a.task_id, { label: md ? `Claude로 추가 · ${md}` : 'Claude로 추가', recordId: null })
  }
  // 승인 출처가 더 자세하므로 덮어쓴다(나중 승인이 이긴다 — 이력은 쌓인 순서로 온다)
  for (const x of revisions) {
    const p = x.approval_event?.change_proposal
    if (p?.origin === 'claude') {
      // 녹음 기록이 없어 눌러 열 기록도 없다. 날짜는 Claude가 제안한 날
      out.set(x.task_id, { label: withDay(`Claude 제안 승인 · ${p.source_title || CLAUDE_DEFAULT_TITLE}`, mdOf(p.created_at)), recordId: null })
      continue
    }
    const rec = p?.analysis_run?.transcript_version?.source_record
    if (!rec) continue
    // 목업 표기: 'AI 제안 승인 · IT 개발팀 통화 10/14'
    out.set(x.task_id, { label: withDay(`AI 제안 승인 · ${rec.title ?? '기록'}`, mdOf(rec.occurred_at ?? rec.ingested_at)), recordId: rec.id })
  }
  return out
}

const withDay = (label: string, md: string | null) => (md ? `${label} ${md}` : label)
