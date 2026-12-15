import { mdOf } from './records'

/*
 * 프로젝트 결정·미결 규칙(FR-18 1단계, DEC-125, Design §3.25 — 앱 projects/Decisions.kt와 같게, 고치면 두 곳을 같이).
 * 카드: 정한 것(✓)·아직 안 정한 것(○) 두 칸, 회의 시각 최신순, 칸마다 5줄. 검토함: 결정 줄 글·순서·반영 알림
 */

export type DecisionKind = 'decision' | 'open'
export type DecisionStatus = 'active' | 'replaced' | 'resolved' | 'deleted'

/** 서버 project_decision 한 줄(바뀌면 새 줄, 옛 줄은 next_id로 새 줄을 가리킴) */
export interface DecisionLine {
  id: string
  kind: DecisionKind
  body: string
  status: DecisionStatus
  next_id: string | null
  source_record_id: string | null
  meeting_title: string | null
  decided_at: string
  quote: string | null
  applied_by: 'ai-approved' | 'user'
  version: number
  /** 이 줄을 넣은 때(직접 고친 줄은 고친 때 — decided_at은 회의 시각 그대로) */
  created_at: string
}

/** 카드에서 칸마다 처음 보이는 줄 수('더 보기 (N)'로 펼침) */
export const CARD_ROWS = 5

const newestFirst = (a: DecisionLine, b: DecisionLine) => b.decided_at.localeCompare(a.decided_at)

/** 카드 칸: 지금 결정·미결(최신순)과 지난 줄 수(바뀐 결정·해결된 미결) */
export function cardOf(lines: DecisionLine[]) {
  const active = lines.filter((l) => l.status === 'active')
  return {
    decisions: active.filter((l) => l.kind === 'decision').sort(newestFirst),
    opens: active.filter((l) => l.kind === 'open').sort(newestFirst),
    pastDecisions: lines.filter((l) => l.status === 'replaced' && l.kind === 'decision').length,
    resolvedOpens: lines.filter((l) => l.status === 'resolved' && l.kind === 'open').length,
  }
}

/** 지난 줄 목록(서랍): 바뀐 결정·해결된 미결, 최신순 */
export function pastLines(lines: DecisionLine[]): DecisionLine[] {
  return lines.filter((l) => l.status === 'replaced' || l.status === 'resolved').sort(newestFirst)
}

/** 이 줄 바로 앞 줄(이 줄로 바뀌거나 해결된 줄). 없으면 null */
export function previousOf(lines: DecisionLine[], id: string): DecisionLine | null {
  return lines.find((l) => l.next_id === id) ?? null
}

/** 이 줄까지 온 옛 줄들(오래된 것부터). 사슬이 끊기거나 돌면 거기서 멈춘다 */
export function historyOf(lines: DecisionLine[], id: string): DecisionLine[] {
  const out: DecisionLine[] = []
  const seen = new Set([id])
  let p = previousOf(lines, id)
  while (p && !seen.has(p.id)) {
    seen.add(p.id)
    out.unshift(p)
    p = previousOf(lines, p.id)
  }
  return out
}

/** 이 줄이 생긴 까닭: 직접 고침 · 결정을 바꿈 · 미결을 해결함 · 새로(null) */
export function originOf(lines: DecisionLine[], l: DecisionLine): 'edited' | 'replaced' | 'resolved' | null {
  if (l.applied_by === 'user') return 'edited'
  const prev = previousOf(lines, l.id)
  if (!prev) return null
  return prev.kind === 'open' ? 'resolved' : 'replaced'
}

/**
 * 카드 줄 아래 글. 결정 = 'M/D · 회의 제목' + 바꾼 줄 ' · M/D 결정을 바꿈' · 해결로 생긴 줄 ' · 미결을 해결함' · 직접 고친 줄 ' · 직접 고침'.
 * 미결 = 'M/D부터'(얼마나 오래 안 정했는지 보이게, 12/14 사용자 — 목업 ①) + 직접 고친 줄 ' · 직접 고침'
 */
export function lineMeta(lines: DecisionLine[], l: DecisionLine): string {
  const why = originOf(lines, l)
  if (l.kind === 'open') return [mdOf(l.decided_at) ? `${mdOf(l.decided_at)}부터` : null, why === 'edited' ? '직접 고침' : null].filter(Boolean).join(' · ')
  const head = [mdOf(l.decided_at), l.meeting_title?.trim() || null].filter(Boolean).join(' · ')
  const prev = previousOf(lines, l.id)
  const tail =
    why === 'edited' ? '직접 고침' : why === 'resolved' ? '미결을 해결함' : why === 'replaced' ? `${mdOf(prev!.decided_at) ?? ''} 결정을 바꿈`.trim() : null
  return [head, tail].filter(Boolean).join(' · ')
}

const meetingOf = (l: DecisionLine) => [mdOf(l.decided_at), l.meeting_title?.trim() || null].filter(Boolean).join(' ')

/** 서랍 머리: '결정 · M/D 회의 제목' */
export function sheetHead(l: DecisionLine): string {
  return [l.kind === 'open' ? '미결' : '결정', meetingOf(l)].filter(Boolean).join(' · ')
}

/** 고치기 창 머리: '결정 고치기 · M/D 회의 제목'(목업 ⑥) */
export function editHead(l: DecisionLine): string {
  return [`${l.kind === 'open' ? '미결' : '결정'} 고치기`, meetingOf(l)].filter(Boolean).join(' · ')
}

/** 서랍 '바뀐 이력' 한 행: 날짜 · 글(옛 줄은 취소선) · 설명 */
export interface HistoryRow {
  date: string
  text: string
  struck: boolean
  note: string | null
}

/**
 * 서랍 '바뀐 이력'(목업 ④): 옛 줄(오래된 것부터, 취소선 · 회의 · 직접 고친 줄이면 '직접 고침') + 마지막에 지금 줄이 생긴 일
 * ('결정을 바꿈'·'미결을 해결함' · 회의 · 검토함에서 승인, 직접 고친 줄은 고친 날 '직접 고침'). 옛 줄이 없으면 빈 목록
 */
export function historyRows(lines: DecisionLine[], l: DecisionLine): HistoryRow[] {
  const past = historyOf(lines, l.id)
  if (past.length === 0) return []
  const meeting = (x: DecisionLine) => x.meeting_title?.trim() || null
  const rows: HistoryRow[] = past.map((h) => ({
    date: mdOf(h.decided_at) ?? '',
    text: h.body,
    struck: true,
    note: [meeting(h), h.applied_by === 'user' ? '직접 고침' : null].filter(Boolean).join(' · ') || null,
  }))
  const why = originOf(lines, l)
  rows.push(
    why === 'edited'
      ? { date: mdOf(l.created_at) ?? '', text: '직접 고침', struck: false, note: null }
      : { date: mdOf(l.decided_at) ?? '', text: why === 'resolved' ? '미결을 해결함' : '결정을 바꿈', struck: false, note: [meeting(l), '검토함에서 승인'].filter(Boolean).join(' · ') },
  )
  return rows
}

/**
 * 카드 아래 대기 제안 줄(목업 ①): 회의가 하나면 '**M/D 회의 제목**에서 온 제안 N건'(meeting을 굵게, 12/14 사용자),
 * 회의가 여럿이거나 지난 회의 정리면 '제안 N건'(meeting null). 대기 제안이 없으면 null
 */
export function pendingText(
  pending: { origin: string; recordId: string | null; recordTitle: string | null; recordAt: string | null }[],
): { meeting: string | null; rest: string } | null {
  if (pending.length === 0) return null
  const count = `제안 ${pending.length}건`
  const first = pending[0]!
  const one = pending.every((p) => p.origin !== 'catchup' && p.recordId !== null && p.recordId === first.recordId)
  const meeting = one ? [mdOf(first.recordAt), first.recordTitle?.trim() || null].filter(Boolean).join(' ') : ''
  return meeting ? { meeting, rest: `에서 온 ${count}` } : { meeting: null, rest: count }
}

/** 서랍 [고치기] 결과 알림(서버 wb_edit_decision) */
export function editResultText(result: string | null): string | null {
  switch (result) {
    case 'saved':
      return '고쳤어요 · 바뀐 이력에 남았어요'
    case 'deleted':
      return '지웠어요'
    case 'unchanged':
      return null
    case 'conflict':
      return '그사이 목록이 바뀌어 고치지 못했어요 · 다시 열어 주세요'
    case 'archived':
      return '아카이브한 프로젝트는 고칠 수 없어요'
    default:
      return '고치지 못했어요. 인터넷 연결을 확인해 주세요'
  }
}

// ── 검토함 결정 줄(Design §3.25 '검토함 줄') ──

export type DecisionProposalKind = 'new_decision' | 'new_open' | 'resolve_open' | 'replace_decision'
type Json = Record<string, unknown>
const str = (v: unknown) => (typeof v === 'string' ? v : '')

/** 결정 제안의 종류(after_json.kind). 모르는 값이면 null */
export function proposalKind(after: Json): DecisionProposalKind | null {
  const k = after.kind
  return k === 'new_decision' || k === 'new_open' || k === 'resolve_open' || k === 'replace_decision' ? k : null
}

/** 줄 맨 위 종류 이름(회색). 지난 회의 정리 묶음의 새 줄은 '결정'·'미결'(목업 ⑤) */
export function kindLabel(kind: DecisionProposalKind | null, catchup: boolean): string {
  switch (kind) {
    case 'replace_decision':
      return '이전 결정 바꿈'
    case 'resolve_open':
      return '미결 해결'
    case 'new_open':
      return catchup ? '미결' : '새 미결'
    default:
      return catchup ? '결정' : '새 결정'
  }
}

/**
 * 취소선으로 보일 옛 글과 그 옆 설명. 해결·바꿈 = 대상 줄('· M/D 결정'·'· M/D부터 미결'),
 * 지난 회의 정리의 새 줄 = 바로 앞 이력('· M/D 결정 → M/D에 바뀜'·'· M/D 미결 → M/D에 해결'). 없으면 null
 */
export function oldLine(after: Json, before: Json | null): { text: string; note: string } | null {
  const kind = proposalKind(after)
  if ((kind === 'replace_decision' || kind === 'resolve_open') && before && str(before.body)) {
    const md = mdOf(str(before.at) || null) ?? ''
    return { text: str(before.body), note: kind === 'resolve_open' ? `${md}부터 미결`.trim() : `${md} 결정`.trim() }
  }
  const history = Array.isArray(after.history) ? (after.history as Json[]) : []
  const last = history[history.length - 1]
  if (!last || !str(last.body)) return null
  const from = mdOf(str(last.at) || null) ?? ''
  const to = mdOf(str(after.record_at) || null) ?? ''
  return last.kind === 'open'
    ? { text: str(last.body), note: `${from} 미결 → ${to}에 해결` }
    : { text: str(last.body), note: `${from} 결정 → ${to}에 바뀜` }
}

/** 지난 회의 정리 줄 아래 'M/D · 회의 제목'(근거 문장 대신, 목업 ⑤) */
export function meetingNote(after: Json): string | null {
  const text = [mdOf(str(after.record_at) || null), str(after.record_title).trim() || null].filter(Boolean).join(' · ')
  return text || null
}

/** 묶음 안 순서: 할 일 후보 → 바꿈 → 해결 → 새 결정 → 새 미결, 같은 종류는 회의 시각 최신순(지난 회의 정리) */
export function inboxRank(r: { target_type: string; after_json: Json }): number {
  if (r.target_type !== 'decision') return 0
  const order: Record<DecisionProposalKind, number> = { replace_decision: 1, resolve_open: 2, new_decision: 3, new_open: 4 }
  return order[proposalKind(r.after_json) ?? 'new_decision']
}
export function sortGroupRows<T extends { target_type: string; after_json: Json }>(rows: T[]): T[] {
  return [...rows].sort((a, b) => inboxRank(a) - inboxRank(b) || (a.target_type === 'decision' ? str(b.after_json.record_at).localeCompare(str(a.after_json.record_at)) : 0))
}

/** 지난 회의 정리 묶음 머리: '지난 회의 N개 정리 · M건'(같은 프로젝트 묶음이 여럿이면 회의 수가 가장 큰 것) */
export function catchupMeta(rows: { after_json: Json }[]): string {
  const meetings = Math.max(0, ...rows.map((r) => (typeof r.after_json.meetings === 'number' ? r.after_json.meetings : 0)))
  return [meetings > 0 ? `지난 회의 ${meetings}개 정리` : '지난 회의 정리', `${rows.length}건`].join(' · ')
}

/**
 * 반영 알림(모두 반영됐을 때). 결정만이면 'N건을 반영했어요 · 결정 바꿈 1 · 미결 해결 1 · 새 결정 1 · 새 미결 1'(0인 것은 뺌),
 * 할 일과 섞이면 '할 일 N개를 추가하고 결정·미결 M건을 반영했어요'(Design §3.25)
 */
export function decisionsApprovedText(kinds: (DecisionProposalKind | null)[], taskNew: number, taskChange: number): string {
  const n = kinds.length
  if (taskNew > 0) return `할 일 ${taskNew}개를 추가하고 ${taskChange > 0 ? `${taskChange}개를 바꾸고 ` : ''}결정·미결 ${n}건을 반영했어요`
  if (taskChange > 0) return `할 일 ${taskChange}개를 바꾸고 결정·미결 ${n}건을 반영했어요`
  const count = (k: DecisionProposalKind | null) => kinds.filter((x) => (x ?? 'new_decision') === k).length
  const parts = (
    [
      ['replace_decision', '결정 바꿈'],
      ['resolve_open', '미결 해결'],
      ['new_decision', '새 결정'],
      ['new_open', '새 미결'],
    ] as const
  )
    .map(([k, label]) => [label, count(k)] as const)
    .filter(([, c]) => c > 0)
    .map(([label, c]) => `${label} ${c}`)
  return [`${n}건을 반영했어요`, ...parts].join(' · ')
}

/** 결정 제안이 그사이 목록이 바뀌어 닫혔을 때(나머지는 반영됨) */
export const DECISION_CONFLICT_TEXT = '그사이 목록이 바뀌어 이 제안은 반영하지 못했어요'
export function conflictText(approved: number, conflicts: number): string {
  if (approved === 0) return conflicts === 1 ? DECISION_CONFLICT_TEXT : `${conflicts}건은 그사이 목록이 바뀌어 반영하지 못했어요`
  return `${approved}건을 반영했어요 · ${conflicts}건은 그사이 목록이 바뀌어 반영하지 못했어요`
}
