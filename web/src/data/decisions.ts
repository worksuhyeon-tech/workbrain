import { supabase } from '../lib/supabase'
import type { DecisionLine } from '../rules/decisions'

/*
 * 프로젝트 결정·미결 읽기·고치기(FR-18 1단계, DEC-125, 앱 data/Decisions.kt와 같은 표·함수).
 * 줄은 서버 함수로만 바뀐다: 검토함 승인(approve_proposal) · 서랍 [고치기](wb_edit_decision)
 */

const LINE_COLUMNS = 'id,kind,body,status,next_id,source_record_id,meeting_title,decided_at,quote,applied_by,version,created_at'

export interface PendingDecision {
  origin: string
  recordId: string | null
  recordTitle: string | null
  recordAt: string | null
}

export interface ProjectDecisions {
  /** 지운 줄을 뺀 모든 줄(지금 줄 + 바뀐·해결된 옛 줄 — 이력을 잇는 데 쓴다) */
  lines: DecisionLine[]
  /** 검토함에서 기다리는 이 프로젝트의 결정 제안 */
  pending: PendingDecision[]
}

export async function loadDecisions(projectId: string): Promise<ProjectDecisions> {
  const [lines, pending] = await Promise.all([
    supabase.from('project_decision').select(LINE_COLUMNS).eq('project_id', projectId).neq('status', 'deleted'),
    supabase.from('change_proposal').select('origin,after_json').eq('target_type', 'decision').eq('target_id', projectId).eq('status', 'pending'),
  ])
  if (lines.error) {
    console.error('load decisions failed', lines.error)
    throw new Error(lines.error.message)
  }
  return {
    lines: lines.data as DecisionLine[],
    // 대기 제안은 보조 정보라 못 읽어도 목록은 보여 준다
    pending: pending.error
      ? []
      : (pending.data as { origin: string; after_json: Record<string, unknown> | null }[]).map((p) => {
          const text = (k: string) => (typeof p.after_json?.[k] === 'string' ? (p.after_json[k] as string) : null)
          return { origin: p.origin, recordId: text('record_id'), recordTitle: text('record_title'), recordAt: text('record_at') }
        }),
  }
}

/**
 * 서랍 [고치기](서버 wb_edit_decision): body를 주면 새 줄로 고치고(옛 줄은 이력), null이면 지운다.
 * 결과: saved · deleted · unchanged · conflict(그사이 바뀜) · archived(보관한 프로젝트) · null(통신 실패)
 */
export async function editDecision(id: string, body: string | null, baseVersion: number): Promise<string | null> {
  const { data, error } = await supabase.rpc('wb_edit_decision', { p_id: id, p_body: body, p_base_version: baseVersion })
  if (error) {
    console.error('edit decision failed', error)
    return error.message.includes('WB409') ? 'archived' : null
  }
  return (data as { result?: string } | null)?.result ?? null
}
