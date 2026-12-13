import { cn } from '../lib/cn'
import { changeLines } from '../rules/records'
import type { ProposalRow } from '../data/records'
import { TONE_CHIP } from './ui'

const CHIP = 'rounded-full px-2.5 py-[3px] text-xs font-bold whitespace-nowrap'

/**
 * 기존 할 일 변경 한 줄: 대상 제목 + 바뀐 칸 '전 → 후' + 근거(앱 CandidateCard before).
 * placeName: 곳 칸 → 이름(Claude 고치기 제안의 '곳' 줄, DEC-121)
 */
export function ChangeRow({ p, placeName }: { p: Pick<ProposalRow, 'before_json' | 'after_json' | 'status' | 'rationale'>; placeName?: (o: Record<string, unknown>) => string }) {
  const lines = changeLines(p.before_json, p.after_json, placeName)
  const title = (typeof p.before_json?.title === 'string' && p.before_json.title) || (typeof p.after_json.title === 'string' ? p.after_json.title : '')
  return (
    <div className="border-b border-border px-4 py-3 last:border-b-0">
      <div className="flex flex-wrap items-center gap-2">
        <span className="text-[15px] font-semibold text-ink">{title}</span>
        {p.status === 'approved' && <span className={cn(CHIP, TONE_CHIP.good)}>반영됨</span>}
        {p.status === 'rejected' && <span className={cn(CHIP, TONE_CHIP.mute)}>버림</span>}
      </div>
      {/* 바뀐 칸: 취소선 그은 전 값 → 진한 후 값(DEC-124 ②). 초록 알약은 화면에 많아져서 쓰지 않는다(12/13 사용자) */}
      {lines.map((l) => (
        <div key={l.label} className="mt-1 flex flex-wrap items-center gap-2 text-[13px]">
          <span className="w-11 text-muted">{l.label}</span>
          {l.from != null && <s className="text-muted">{l.from}</s>}
          {l.from != null && <span className="text-muted">→</span>}
          <span className="font-semibold text-ink">{l.to}</span>
        </div>
      ))}
      {p.rationale.trim() && <p className="mt-1 truncate text-[13px] text-muted">“{p.rationale}”</p>}
    </div>
  )
}
