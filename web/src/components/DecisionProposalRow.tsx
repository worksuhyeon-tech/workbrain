import { cn } from '../lib/cn'
import { kindLabel, meetingNote, oldLine, proposalKind } from '../rules/decisions'
import { TONE_CHIP } from './ui'

const CHIP = 'rounded-full px-2.5 py-[3px] text-xs font-bold whitespace-nowrap'

/**
 * 검토함 결정·미결 제안 한 줄(FR-18, Design §3.25, 목업 workbrain-decisions-android.html ②⑤ — 앱 review/DecisionProposalRow와 같게):
 * 종류 이름(회색) · (해결·바꿈·이력) 옛 글 취소선 + 설명 · ↓ · 새 글 진하게 · 근거 한 줄(지난 회의 정리는 'M/D · 회의 제목')
 */
export function DecisionProposalRow({
  p,
  catchup,
}: {
  p: { after_json: Record<string, unknown>; before_json: Record<string, unknown> | null; status: string; quote: string | null }
  catchup: boolean
}) {
  const kind = proposalKind(p.after_json)
  const old = oldLine(p.after_json, p.before_json)
  const body = typeof p.after_json.body === 'string' ? p.after_json.body : ''
  const note = catchup ? meetingNote(p.after_json) : p.quote?.trim() ? `“${p.quote.trim()}”` : null
  return (
    <div className="border-b border-border px-4 py-3 last:border-b-0">
      <div className="mb-0.5 flex items-center gap-2">
        <span className="text-xs font-bold text-muted">{kindLabel(kind, catchup)}</span>
        {p.status === 'approved' && <span className={cn(CHIP, TONE_CHIP.good)}>반영됨</span>}
        {p.status === 'rejected' && <span className={cn(CHIP, TONE_CHIP.mute)}>버림</span>}
        {p.status === 'conflict' && <span className={cn(CHIP, TONE_CHIP.mute)}>충돌로 닫힘</span>}
      </div>
      {old && (
        <>
          <p className="text-sm leading-snug text-muted">
            <s>{old.text}</s> <span className="text-xs">· {old.note}</span>
          </p>
          <p className="my-0.5 text-[13px] text-muted">↓</p>
        </>
      )}
      <p className="text-[15px] leading-snug font-semibold text-ink">{body}</p>
      {note && <p className={cn('truncate text-muted', catchup ? 'mt-0.5 text-xs' : 'mt-1 text-[13px]')}>{note}</p>}
    </div>
  )
}
