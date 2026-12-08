import type { Tone } from '../rules/records'

/** 목업 .card: 흰 바탕·옅은 테두리·작은 그림자(화면 공용) */
export const CARD = 'rounded-xl border border-border bg-card shadow-sm'

/** 상태 칩 색(목업 .chip.good·warn·crit·info, 회색은 테두리만) */
export const TONE_CHIP: Record<Tone, string> = {
  good: 'bg-good-soft text-good',
  warn: 'bg-warn-soft text-warn',
  crit: 'bg-crit-soft text-crit',
  info: 'bg-info-soft text-info',
  mute: 'border border-border bg-surface text-muted',
}

/** 설정 화면 상태 알약·단추(목업 .pill·.btn.primary·.btn.ghost) — 구글 캘린더·Claude 연결 칸이 같이 쓴다 */
export const PILL = 'rounded-full px-2.5 py-[3px] text-xs font-bold whitespace-nowrap'
export const BTN_PRIMARY = 'h-9 rounded-full bg-primary px-5 text-sm font-semibold text-on-primary hover:bg-primary-hover disabled:opacity-60'
export const BTN_GHOST = 'h-9 rounded-full px-4 text-sm font-semibold text-muted hover:bg-surface hover:text-ink disabled:opacity-60'
