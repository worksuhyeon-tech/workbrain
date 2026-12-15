import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { editDecision, loadDecisions, type ProjectDecisions } from '../data/decisions'
import { cn } from '../lib/cn'
import { CARD_ROWS, cardOf, editHead, editResultText, historyRows, lineMeta, pastLines, pendingText, sheetHead, type DecisionLine } from '../rules/decisions'
import { mdOf } from '../rules/records'
import { ConfirmDialog, Dialog, PRIMARY_BUTTON, SECONDARY_BUTTON, TEXT_BUTTON } from './Dialog'
import { Icons } from './icons'
import { CARD } from './ui'

const BODY_MAX = 300
const SUB = 'mt-3 mb-0.5 text-xs font-bold text-muted first:mt-0'
const FOOT = 'mt-2 flex items-center gap-1.5 border-t border-border pt-2.5 text-[13px] text-body'

/**
 * 프로젝트 상세 '결정·미결' 카드(FR-18 1단계, DEC-125, Design §3.25, 목업 workbrain-decisions-android.html ①③ — 앱 projects/DecisionCard.kt와 같게).
 * '현재 상태' 카드 아래: 정한 것(✓)·아직 안 정한 것(○), 칸마다 5줄 + '더 보기 (N)', 대기 제안 → 검토함, 지난 줄 → 창.
 * 줄을 누르면 근거 문장·바뀐 이력·[고치기]. 줄도 대기 제안도 없으면 카드를 숨긴다. 아카이브한 프로젝트는 읽기만
 */
export function DecisionCard({ projectId, archived, onToast }: { projectId: string; archived: boolean; onToast: (text: string) => void }) {
  // undefined = 읽는 중, null = 못 읽음
  const [data, setData] = useState<ProjectDecisions | null | undefined>(undefined)
  const [expanded, setExpanded] = useState<{ decision: boolean; open: boolean }>({ decision: false, open: false })
  const [opened, setOpened] = useState<string | null>(null)
  const [showPast, setShowPast] = useState(false)

  const load = useCallback(async () => {
    try {
      setData(await loadDecisions(projectId))
    } catch {
      setData(null)
    }
  }, [projectId])
  useEffect(() => {
    setData(undefined)
    setOpened(null)
    void load()
  }, [load])

  if (data === undefined) return null
  if (data === null) {
    return (
      <section aria-label="결정·미결" className={cn(CARD, 'p-5 text-sm text-crit')}>
        결정·미결을 불러오지 못했어요. 인터넷 연결을 확인해 주세요.
      </section>
    )
  }
  const card = cardOf(data.lines)
  const pending = pendingText(data.pending)
  if (card.decisions.length === 0 && card.opens.length === 0 && !pending) return null
  const line = opened ? data.lines.find((l) => l.id === opened) ?? null : null

  const rows = (list: DecisionLine[], which: 'decision' | 'open') => {
    const shown = expanded[which] ? list : list.slice(0, CARD_ROWS)
    return (
      <>
        {list.length === 0 && <p className="py-2 text-[13px] text-muted">없어요</p>}
        {shown.map((l, i) => (
          <button key={l.id} type="button" onClick={() => setOpened(l.id)} className={cn('flex w-full gap-2.5 py-2 text-left hover:bg-surface/60', i > 0 && 'border-t border-border')}>
            <span className={cn('w-4 flex-none pt-1', which === 'open' ? 'text-muted' : 'text-ink')}>{which === 'open' ? <Icons.open /> : <Icons.decision />}</span>
            <span className="min-w-0 flex-1">
              <span className="block text-sm leading-normal text-ink">{l.body}</span>
              <span className="mt-0.5 block text-xs text-muted">{lineMeta(data.lines, l)}</span>
            </span>
          </button>
        ))}
        {list.length > CARD_ROWS && !expanded[which] && (
          <button type="button" onClick={() => setExpanded((e) => ({ ...e, [which]: true }))} className="py-1.5 text-[13px] font-semibold text-link">
            더 보기 ({list.length - CARD_ROWS})
          </button>
        )}
      </>
    )
  }

  return (
    <section aria-label="결정·미결" className={cn(CARD, 'p-5')}>
      <div className="mb-2 flex items-center gap-2 text-[13px]">
        <span className="font-bold text-muted">결정</span>
        <span className="font-extrabold text-ink">{card.decisions.length}</span>
        <span className="ml-1.5 font-bold text-muted">미결</span>
        <span className="font-extrabold text-ink">{card.opens.length}</span>
      </div>
      <div className={SUB}>정한 것</div>
      {rows(card.decisions, 'decision')}
      <div className={SUB}>아직 안 정한 것</div>
      {rows(card.opens, 'open')}
      {pending && (
        <div className={FOOT}>
          <span>
            {pending.meeting && <b className="font-bold text-ink">{pending.meeting}</b>}
            {pending.rest}
          </span>
          <Link to="/review" className="ml-auto font-semibold text-link">
            검토함 ›
          </Link>
        </div>
      )}
      {card.pastDecisions + card.resolvedOpens > 0 && (
        <button type="button" onClick={() => setShowPast(true)} className={cn(FOOT, 'w-full text-muted')}>
          <span>{[card.pastDecisions > 0 && `지난 결정 ${card.pastDecisions}`, card.resolvedOpens > 0 && `해결된 미결 ${card.resolvedOpens}`].filter(Boolean).join(' · ')}</span>
          <span className="ml-auto font-semibold text-link">보기 ›</span>
        </button>
      )}

      {line && (
        <DecisionDialog
          line={line}
          lines={data.lines}
          archived={archived}
          onDismiss={() => setOpened(null)}
          onEdited={async (text) => {
            setOpened(null)
            if (text) onToast(text)
            await load()
          }}
        />
      )}
      {showPast && (
        <Dialog
          title="지난 결정 · 해결된 미결"
          onDismiss={() => setShowPast(false)}
          actions={
            <button type="button" onClick={() => setShowPast(false)} className={SECONDARY_BUTTON}>
              닫기
            </button>
          }
        >
          <ul className="pb-1">
            {pastLines(data.lines).map((l) => (
              <li key={l.id} className="border-b border-border py-2 last:border-b-0">
                <s className="text-sm text-muted">{l.body}</s>
                <p className="mt-0.5 text-xs text-muted">
                  {[mdOf(l.decided_at), l.meeting_title?.trim() || null, l.status === 'resolved' ? '해결됨' : '바뀜'].filter(Boolean).join(' · ')}
                </p>
              </li>
            ))}
          </ul>
        </Dialog>
      )}
    </section>
  )
}

/** 줄을 누르면 여는 창(목업 ④): 근거 문장 · 바뀐 이력 · [회의록 보기] · [고치기] → 글 칸 · [지우기](한 번 묻기) · [취소] · [저장](목업 ⑥) */
function DecisionDialog({
  line,
  lines,
  archived,
  onDismiss,
  onEdited,
}: {
  line: DecisionLine
  lines: DecisionLine[]
  archived: boolean
  onDismiss: () => void
  onEdited: (toast: string | null) => Promise<void>
}) {
  const [editing, setEditing] = useState(false)
  const [text, setText] = useState(line.body)
  const [busy, setBusy] = useState(false)
  const [askDelete, setAskDelete] = useState(false)
  const history = historyRows(lines, line)
  const trimmed = text.replace(/\s+/g, ' ').trim()

  const save = async (body: string | null) => {
    setBusy(true)
    const result = await editDecision(line.id, body, line.version)
    setBusy(false)
    await onEdited(editResultText(result))
  }

  if (editing) {
    return (
      <Dialog
        title={editHead(line)}
        onDismiss={onDismiss}
        actions={
          <>
            <button type="button" disabled={busy} onClick={() => setAskDelete(true)} className={cn(TEXT_BUTTON, 'mr-auto text-crit')}>
              지우기
            </button>
            <button type="button" disabled={busy} onClick={() => setEditing(false)} className={SECONDARY_BUTTON}>
              취소
            </button>
            <button type="button" disabled={busy || trimmed.length === 0} onClick={() => void save(trimmed)} className={PRIMARY_BUTTON}>
              {busy ? '저장하는 중…' : '저장'}
            </button>
          </>
        }
      >
        <textarea
          value={text}
          maxLength={BODY_MAX}
          onChange={(e) => setText(e.target.value)}
          aria-label="글"
          autoFocus
          className="min-h-24 w-full resize-none rounded-md border border-border-strong bg-card px-3 py-2.5 text-[15px] leading-normal text-ink"
        />
        <p className="mt-1.5 text-xs text-muted">고친 글은 바뀐 이력에 ‘직접 고침’으로 남아요.</p>
        {askDelete && (
          <ConfirmDialog
            title="이 줄 지우기"
            text="지우면 목록에서 빠져요."
            confirmLabel="지우기"
            danger
            onDismiss={() => setAskDelete(false)}
            onConfirm={() => {
              setAskDelete(false)
              void save(null)
            }}
          />
        )}
      </Dialog>
    )
  }

  return (
    <Dialog
      title={sheetHead(line)}
      onDismiss={onDismiss}
      actions={
        <>
          {line.source_record_id && (
            <Link to={`/records/${line.source_record_id}`} className={cn(TEXT_BUTTON, 'mr-auto')}>
              회의록 보기 ›
            </Link>
          )}
          {!archived && (
            <button type="button" onClick={() => setEditing(true)} className={cn(TEXT_BUTTON, 'text-muted')}>
              고치기
            </button>
          )}
          <button type="button" onClick={onDismiss} className={SECONDARY_BUTTON}>
            닫기
          </button>
        </>
      }
    >
      <p className="text-[17px] leading-snug font-bold text-ink">{line.body}</p>
      {line.quote?.trim() && (
        <>
          <p className="mt-3 mb-1 text-xs font-bold text-muted">회의에서 나온 말</p>
          <p className="rounded-md bg-surface px-2.5 py-2 text-[13px] text-body">‘{line.quote}’</p>
        </>
      )}
      {history.length > 0 && (
        <>
          <p className="mt-3 mb-1 text-xs font-bold text-muted">바뀐 이력</p>
          {history.map((h, i) => (
            <div key={i} className="flex gap-2 py-1 text-[13px] text-body">
              <span className="w-10 flex-none text-muted">{h.date}</span>
              <span>
                {h.struck ? <s className="text-muted">{h.text}</s> : h.text}
                {h.note && ` · ${h.note}`}
              </span>
            </div>
          ))}
        </>
      )}
    </Dialog>
  )
}
