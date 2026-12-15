import { useEffect, useRef, useState } from 'react'
import { editKnowledge } from '../data/records'
import { cn } from '../lib/cn'
import { checkKnowledgeEdit, groupKnowledge, KNOWLEDGE_BODY_MAX, knowledgeCounts, splitMarks, type KnowledgeLine } from '../rules/knowledge'
import { ConfirmDialog, Dialog, PRIMARY_BUTTON, SECONDARY_BUTTON } from './Dialog'

const NET_FAILED = '인터넷 연결을 확인해 주세요'

/**
 * 업무 메모의 '업무 지식'(FR-35, DEC-126, 목업 workbrain-work-memo-android.html ②~④): 주제별 카드에 한 줄씩, 검토 없이 저장된 상태.
 * 줄을 누르면 근거 문장(대화에서 나온 말)과 고치기·지우기. focusId(검색에서 누른 줄)는 칠하고 보이게 스크롤한다
 */
export function KnowledgeView({
  lines,
  ready,
  source,
  note,
  focusId,
  onChanged,
  toast,
}: {
  lines: KnowledgeLine[]
  /** 처리가 끝났는지(끝나기 전에는 '찾지 못했어요' 대신 기다림 글) */
  ready: boolean
  /** 서랍 아래 'M/D · 기록 제목' */
  source: string
  /** 맨 아래 작은 글(앱 길: 전사·보관 안내) */
  note: string | null
  focusId: string | null
  onChanged: () => Promise<unknown>
  toast: (text: string) => void
}) {
  const [open, setOpen] = useState<KnowledgeLine | null>(null)
  const focused = useRef<HTMLButtonElement | null>(null)
  useEffect(() => {
    focused.current?.scrollIntoView({ block: 'center', behavior: 'smooth' })
  }, [focusId, lines.length])

  if (lines.length === 0) {
    return (
      <p className="py-8 text-center text-[15px] text-muted">
        {ready ? '이 대화에서 업무 지식을 찾지 못했어요' : '정리가 끝나면 업무 지식이 여기에 보여요'}
      </p>
    )
  }
  const counts = knowledgeCounts(lines)
  return (
    <div className="flex flex-col gap-3">
      <div className="flex items-center gap-2 px-0.5 text-[13px] text-muted">
        <span>
          바로 저장했어요 · 주제 <b className="text-ink">{counts.topics}</b> · 줄 <b className="text-ink">{counts.lines}</b>
        </span>
        <span className="ml-auto">줄을 누르면 근거 문장</span>
      </div>
      {groupKnowledge(lines).map((t) => (
        <section key={t.order} className="rounded-xl border border-border bg-card px-5 pt-3 pb-1.5">
          <h3 className="mb-0.5 text-[13px] font-extrabold text-ink">{t.topic}</h3>
          {t.lines.map((l, i) => {
            const on = l.id === focusId
            return (
              <button
                key={l.id}
                ref={on ? focused : undefined}
                type="button"
                onClick={() => setOpen(l)}
                className={cn(
                  'flex w-full gap-2.5 py-2.5 text-left text-[14.5px] leading-normal text-ink',
                  i > 0 && 'border-t border-border',
                  on && '-mx-2 w-[calc(100%+16px)] rounded-lg bg-primary/8 px-2',
                )}
              >
                <span className="mt-[9px] size-1.5 flex-none rounded-full bg-border-strong" aria-hidden="true" />
                <span>
                  {splitMarks(l.body).map((p, j) =>
                    p.mark ? (
                      <span key={j} className="text-[12.5px] font-bold text-warn">
                        {' '}
                        {p.text}
                      </span>
                    ) : (
                      <span key={j}>{j > 0 ? ` ${p.text}` : p.text}</span>
                    ),
                  )}
                  {l.edited_at && <span className="ml-1 text-[11.5px] text-muted">직접 고침</span>}
                </span>
              </button>
            )
          })}
        </section>
      ))}
      {note && <p className="px-1 text-xs text-muted">{note}</p>}
      {open && <LineDialog line={open} source={source} onDismiss={() => setOpen(null)} onChanged={onChanged} toast={toast} />}
    </div>
  )
}

/** 줄 서랍(목업 ③): 근거 문장 보기 → [고치기](목업 ④) 글 칸 · 지우기(한 번 묻기) · 취소 · 저장 */
function LineDialog({
  line,
  source,
  onDismiss,
  onChanged,
  toast,
}: {
  line: KnowledgeLine
  source: string
  onDismiss: () => void
  onChanged: () => Promise<unknown>
  toast: (text: string) => void
}) {
  const [editing, setEditing] = useState(false)
  const [value, setValue] = useState(line.body)
  const [saving, setSaving] = useState(false)
  const [confirmDelete, setConfirmDelete] = useState(false)

  const save = async (body: string | null) => {
    setSaving(true)
    try {
      await editKnowledge(line.id, body)
      toast(body === null ? '줄을 지웠어요' : '고쳤어요')
      onDismiss()
      await onChanged()
    } catch (e) {
      console.error('edit knowledge failed', e)
      toast(`${body === null ? '지우지' : '고치지'} 못했어요. ${NET_FAILED}`)
      setSaving(false)
    }
  }
  const checked = checkKnowledgeEdit(line.body, value)

  if (confirmDelete) {
    return (
      <ConfirmDialog
        title="이 줄 지우기"
        text="업무 지식에서 이 줄을 지워요. 되돌릴 수 없어요."
        confirmLabel="지우기"
        danger
        onDismiss={() => setConfirmDelete(false)}
        onConfirm={() => void save(null)}
      />
    )
  }
  return (
    <Dialog
      title={editing ? `업무 지식 고치기 · ${line.topic}` : `업무 지식 · ${line.topic}`}
      onDismiss={onDismiss}
      actions={
        editing ? (
          <>
            <button type="button" disabled={saving} onClick={() => setConfirmDelete(true)} className="mr-auto text-sm font-semibold text-crit">
              지우기
            </button>
            <button
              type="button"
              onClick={() => {
                setEditing(false)
                setValue(line.body)
              }}
              className={SECONDARY_BUTTON}
            >
              취소
            </button>
            <button type="button" disabled={saving || !checked.ok} onClick={() => checked.ok && void save(checked.body)} className={PRIMARY_BUTTON}>
              {saving ? '저장하는 중…' : '저장'}
            </button>
          </>
        ) : (
          <>
            <span className="mr-auto text-[13px] text-muted">{source}</span>
            <button type="button" onClick={() => setEditing(true)} className="text-sm font-semibold text-muted hover:text-ink">
              고치기
            </button>
          </>
        )
      }
    >
      {editing ? (
        <>
          <textarea
            value={value}
            maxLength={KNOWLEDGE_BODY_MAX}
            onChange={(e) => setValue(e.target.value)}
            rows={4}
            aria-label="업무 지식 글"
            className="w-full rounded-md border border-border-strong bg-card px-3 py-2 text-[15px] leading-relaxed text-ink"
          />
          <p className="mt-1.5 text-xs text-muted">고친 줄에는 작게 ‘직접 고침’이 붙고, 근거 문장은 그대로 남아요.</p>
        </>
      ) : (
        <>
          <p className="text-[17px] leading-relaxed font-semibold text-ink">{line.body}</p>
          <p className="mt-4 text-xs font-bold text-muted">대화에서 나온 말</p>
          <p className="mt-1.5 rounded-lg bg-surface px-3.5 py-2.5 text-sm leading-relaxed text-body">‘{line.quote}’</p>
        </>
      )}
    </Dialog>
  )
}
