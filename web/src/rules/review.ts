import { dayOfWeek, plusDays, type LocalDate } from './dates'
import { seoulDate } from './tasks'
import { snoozeLabel } from './records'

/*
 * 검토함 규칙(FR-28, DEC-63, 앱 review/ReviewScreen.kt·Snooze.kt·SnoozeSheet.kt를 옮김 — 고치면 두 곳을 같이, DEC-102)
 */

/** 한 주는 월요일 시작(DEC-31): 오늘이 월요일이어도 다음 주 월요일 */
export function nextMonday(today: LocalDate): LocalDate {
  return plusDays(today, 8 - dayOfWeek(today))
}

/**
 * 미룰 수 있는 마지막 날: 1년 뒤와, 고른 후보들의 근거 전사 보관이 끝나는 날의 전날 중 이른 날.
 * 보관이 끝나면 승인할 수 없으므로(DEC-15·21) 그 뒤로 미루지 않고, 다시 나온 뒤 하루는 검토할 수 있게 한다
 */
export function lastAllowed(transcriptExpiries: (string | null)[], today: LocalDate): LocalDate {
  const yearLater = `${Number(today.slice(0, 4)) + 1}${today.slice(4)}`
  const days = transcriptExpiries.flatMap((iso) => (iso ? (seoulDate(iso) ?? []) : []))
  if (days.length === 0) return yearLater
  const evidenceLast = plusDays(days.sort()[0]!, -1)
  return evidenceLast < yearLater ? evidenceLast : yearLater
}

/** 고른 후보 중 가장 이른 근거 보관 마지막 날(안내 줄). 없으면 null */
export function evidenceUntil(transcriptExpiries: (string | null)[]): LocalDate | null {
  const days = transcriptExpiries.flatMap((iso) => (iso ? (seoulDate(iso) ?? []) : []))
  return days.length ? days.sort()[0]! : null
}

/**
 * 미룬 후보의 두 보관 기한(Design §3.7): 근거 전사(지나면 승인 불가)와 원본 음성(지나도 전사로 검토 가능).
 * 음성이 없는 기록(가져온 글)은 근거만
 */
export function retentionNote(transcriptExpiresAt: string | null, audio: { retention_expires_at: string | null; purged_at: string | null } | null, now: Date = new Date()): string | null {
  const evidence = snoozeLabel(transcriptExpiresAt)
  const parts = [evidence ? `근거 보관 ${evidence}까지` : null]
  if (audio) {
    const expired = audio.purged_at != null || (audio.retention_expires_at != null && new Date(audio.retention_expires_at) < now)
    const until = snoozeLabel(audio.retention_expires_at)
    parts.push(expired ? '음성 보관 끝남' : until ? `음성 ${until}까지` : null)
  }
  const text = parts.filter(Boolean).join(' · ')
  return text || null
}

export interface RecordGroup<T> {
  id: string | null
  title: string
  /** Claude 제안 묶음(DEC-121): 기록이 없어 출처 제목으로 묶고, 머리에 'Claude' 칩 */
  claude: boolean
  /** 지난 회의 정리 묶음(FR-18): 프로젝트 이름으로 묶고, 머리에 '지난 회의 N개 정리' */
  catchup: boolean
  rows: T[]
}

/** 기록별 묶음(기록 순서는 처음 나온 후보 순 — 오래된 것부터). Claude 제안·지난 회의 정리는 출처 제목이 같은 것끼리 한 묶음 */
export function groupByRecord<T>(rows: T[], recordOf: (r: T) => { id: string | null; title: string; claude?: boolean; catchup?: boolean }): RecordGroup<T>[] {
  const groups = new Map<string, RecordGroup<T>>()
  for (const r of rows) {
    const rec = recordOf(r)
    const claude = rec.claude === true
    const catchup = rec.catchup === true
    const key = claude ? `claude:${rec.title}` : catchup ? `catchup:${rec.title}` : (rec.id ?? '(없음)')
    const g = groups.get(key)
    if (g) g.rows.push(r)
    else groups.set(key, { id: claude || catchup ? null : rec.id, title: rec.title, claude, catchup, rows: [r] })
  }
  return [...groups.values()]
}

/** 추가할 곳 고르기의 '제안한 곳대로' 값(DEC-121): 새 할 일마다 제안한 곳(Claude)·연결된 프로젝트(녹음)로 */
export const PER_ROW = '__per_row'
export const PER_ROW_LABEL = '제안한 곳대로'

/**
 * 승인 결과 알림(모두 반영됐을 때). placeNames = 새 할 일들이 들어간 곳 이름(겹침 없이).
 * 새 할 일과 고치기가 섞이면 '할 일 N개를 추가하고 M개를 바꿨어요'(DEC-121)
 */
export function approvedText(newCount: number, changeCount: number, placeNames: string[]): string {
  if (newCount > 0 && changeCount > 0) return `할 일 ${newCount}개를 추가하고 ${changeCount}개를 바꿨어요`
  if (newCount === 0) return `후보 ${changeCount}개를 반영했어요`
  return placeNames.length === 1 ? `할 일 ${newCount}개를 ‘${placeNames[0]}’에 추가했어요` : `할 일 ${newCount}개를 ${PER_ROW_LABEL} 추가했어요`
}

/**
 * 아래 줄을 '고치기만' 모양으로 둘지(DEC-124 ④, 앱 AddPlace.changesOnly): '추가할 곳'은 새 할 일 후보에만 쓰이므로,
 * 고른 것이 모두 기존 할 일 고치기 제안이거나 · 아무것도 안 골랐는데 목록에 새 할 일 후보가 없으면 숨긴다
 */
export function changesOnly(selectedNewCount: number, selectedCount: number, listHasNew: boolean): boolean {
  return selectedCount > 0 ? selectedNewCount === 0 : !listHasNew
}

/** 승인 버튼 글: 고치기만이면 '선택한 항목 반영', 아니면 '선택한 할 일 추가' */
export function approveButtonText(onlyChanges: boolean, count: number): string {
  return onlyChanges ? `선택한 항목 반영 (${count})` : `선택한 할 일 추가 (${count})`
}

/** 미루기·지금 검토 결과 알림 */
export function snoozeText(updated: number | null, until: LocalDate | null): string {
  if (updated === null) return '옮기지 못했어요. 인터넷 연결을 확인해 주세요'
  if (until === null) return `후보 ${updated}개를 오늘 검토로 가져왔어요`
  return `후보 ${updated}개를 ${snoozeLabel(`${until}T00:00:00+09:00`)}까지 미뤘어요 · 그날 ‘오늘’에 다시 나와요`
}

/**
 * 프로젝트 현재 상태 제안 [반영]·[아니요] 결과. where: inbox(검토함, 앱 ReviewScreen.decideState) · project(프로젝트 상세 카드, 앱 StateCard.decide)
 */
export function stateDecisionText(result: string | null, where: 'inbox' | 'project' = 'inbox'): string {
  switch (result) {
    case null:
      return '바꾸지 못했어요. 인터넷 연결을 확인해 주세요'
    case 'approved':
    case 'already-approved':
      return where === 'project' ? '현재 상태에 반영했어요' : '프로젝트 현재 상태에 반영했어요'
    case 'rejected':
    case 'already-rejected':
      return where === 'project' ? '제안을 넘겼어요 · 기록을 또 연결하면 새로 제안해요' : '현재 상태 제안을 넘겼어요'
    case 'evidence-missing':
      return '근거 전사가 만료돼 반영할 수 없어요'
    case 'conflict':
      return '그사이 현재 상태가 바뀌어 반영하지 않았어요 · 이 제안은 닫혔어요'
    case 'stale-revision':
      return '제안이 방금 새 회의로 바뀌었어요 · 다시 보고 골라 주세요'
    default:
      return `바꾸지 못했어요(${result})`
  }
}

/** 처리됨 탭의 현재 상태 제안 상태 이름 */
export function stateDoneLabel(status: string): string {
  return status === 'approved' ? '반영함' : status === 'rejected' ? '넘김' : status === 'conflict' ? '충돌로 닫힘' : status
}

/** [연결된 기록으로 정리하기]가 보는 최근 회의 수(비용: 회의 하나에 약 1~3원, 앱 StateWorker.INIT_RECORDS) */
export const INIT_RECORDS = 3

/** 최근 회의 몇 개를 골라 오래된 것부터 줄 세운다(나중 회의가 위에 쌓이게). 시각을 모르는 기록은 가장 오래된 것으로(앱 initRecords) */
export function initRecords(linked: { id: string; at: string | null }[]): string[] {
  return [...linked]
    .sort((a, b) => (b.at ?? '').localeCompare(a.at ?? ''))
    .slice(0, INIT_RECORDS)
    .reverse()
    .map((r) => r.id)
}

/** 제안을 만든 뒤 직접 고쳤거나 다른 제안을 반영해 기준 버전이 달라졌는지(반영하면 충돌로 닫힘) */
export function stateStale(baseVersion: number | null, currentVersion: number): boolean {
  return baseVersion != null && baseVersion !== currentVersion
}
