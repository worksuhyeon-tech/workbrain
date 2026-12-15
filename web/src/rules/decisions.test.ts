import { describe, expect, it } from 'vitest'
import {
  cardOf,
  catchupMeta,
  conflictText,
  decisionsApprovedText,
  editHead,
  historyRows,
  kindLabel,
  lineMeta,
  meetingNote,
  oldLine,
  pastLines,
  pendingText,
  sheetHead,
  sortGroupRows,
  type DecisionLine,
} from './decisions'
import { groupByRecord } from './review'

const line = (id: string, over: Partial<DecisionLine> = {}): DecisionLine => ({
  id,
  kind: 'decision',
  body: `글 ${id}`,
  status: 'active',
  next_id: null,
  source_record_id: 'r1',
  meeting_title: '도입 전략 회의',
  decided_at: '2026-11-18T01:00:00Z',
  quote: null,
  applied_by: 'ai-approved',
  version: 0,
  created_at: '2026-12-14T01:00:00Z',
  ...over,
})

// 11/13 결정 a → 11/18 b로 바뀜 → 12/2 직접 고침 c, 11/13 미결 o → 11/18 결정 d로 해결, 11/10 결정 e(그대로)
const lines: DecisionLine[] = [
  line('a', { status: 'replaced', next_id: 'b', decided_at: '2026-11-13T01:00:00Z', meeting_title: '시스템 설명회' }),
  line('b', { status: 'replaced', next_id: 'c' }),
  line('c', { applied_by: 'user', created_at: '2026-12-02T01:00:00Z' }),
  line('o', { kind: 'open', status: 'resolved', next_id: 'd', decided_at: '2026-11-13T01:00:00Z', meeting_title: '시스템 설명회' }),
  line('d'),
  line('e', { decided_at: '2026-11-10T01:00:00Z', meeting_title: '주간 회의' }),
  line('q', { kind: 'open', decided_at: '2026-11-18T01:00:00Z' }),
]

describe('카드', () => {
  it('지금 줄만 칸으로 나누고 회의 시각 최신순, 지난 줄 수는 따로', () => {
    const c = cardOf(lines)
    expect(c.decisions.map((l) => l.id)).toEqual(['c', 'd', 'e'])
    expect(c.opens.map((l) => l.id)).toEqual(['q'])
    expect([c.pastDecisions, c.resolvedOpens]).toEqual([2, 1])
    expect(pastLines(lines).map((l) => l.id)).toEqual(['b', 'a', 'o'])
  })

  it('줄 아래 글: 회의 · 바꾼 줄 · 해결로 생긴 줄 · 직접 고친 줄', () => {
    const by = (id: string) => lines.find((l) => l.id === id)!
    expect(lineMeta(lines, by('e'))).toBe('11/10 · 주간 회의')
    expect(lineMeta(lines, by('b'))).toBe('11/18 · 도입 전략 회의 · 11/13 결정을 바꿈')
    expect(lineMeta(lines, by('d'))).toBe('11/18 · 도입 전략 회의 · 미결을 해결함')
    expect(lineMeta(lines, by('c'))).toBe('11/18 · 도입 전략 회의 · 직접 고침')
    expect(lineMeta(lines, line('x', { meeting_title: null }))).toBe('11/18')
    expect(lineMeta(lines, by('q'))).toBe('11/18부터')
    expect(lineMeta(lines, line('y', { kind: 'open', applied_by: 'user' }))).toBe('11/18부터 · 직접 고침')
  })

  it('서랍: 머리와 바뀐 이력(옛 줄 취소선, 마지막은 지금 줄이 생긴 일)', () => {
    const by = (id: string) => lines.find((l) => l.id === id)!
    expect(sheetHead(by('q'))).toBe('미결 · 11/18 도입 전략 회의')
    expect(editHead(by('c'))).toBe('결정 고치기 · 11/18 도입 전략 회의')
    expect(historyRows(lines, by('e'))).toEqual([])
    expect(historyRows(lines, by('c'))).toEqual([
      { date: '11/13', text: '글 a', struck: true, note: '시스템 설명회' },
      { date: '11/18', text: '글 b', struck: true, note: '도입 전략 회의' },
      { date: '12/2', text: '직접 고침', struck: false, note: null },
    ])
    expect(historyRows(lines, by('d'))).toEqual([
      { date: '11/13', text: '글 o', struck: true, note: '시스템 설명회' },
      { date: '11/18', text: '미결을 해결함', struck: false, note: '도입 전략 회의 · 검토함에서 승인' },
    ])
  })

  it('사슬이 돌아도 멈춘다', () => {
    const loop = [line('x', { status: 'replaced', next_id: 'y' }), line('y', { status: 'replaced', next_id: 'x' })]
    expect(historyRows(loop, loop[0]!).length).toBe(2)
  })

  it('대기 제안 줄: 회의 하나면 날짜·제목(굵게 칠할 부분), 여럿이거나 지난 회의 정리면 수만', () => {
    const p = (origin: string, recordId: string | null, recordTitle = '도입 전략 회의') => ({ origin, recordId, recordTitle, recordAt: '2026-11-18T06:00:00Z' })
    expect(pendingText([])).toBeNull()
    expect(pendingText([p('analysis', 'r8'), p('analysis', 'r8')])).toEqual({ meeting: '11/18 도입 전략 회의', rest: '에서 온 제안 2건' })
    expect(pendingText([p('analysis', 'r8'), p('analysis', 'r9', '주간 회의')])).toEqual({ meeting: null, rest: '제안 2건' })
    expect(pendingText([p('catchup', 'r8')])).toEqual({ meeting: null, rest: '제안 1건' })
    expect(pendingText([p('analysis', null)])).toEqual({ meeting: null, rest: '제안 1건' })
  })
})

describe('검토함 결정 줄', () => {
  const replace = {
    target_type: 'decision',
    after_json: { kind: 'replace_decision', body: '한 센터만 먼저', record_at: '2026-11-18T01:00:00Z', record_title: '도입 전략 회의' },
    before_json: { kind: 'decision', body: '전체 오픈', at: '2026-11-13T01:00:00Z', record_title: '시스템 설명회' },
  }
  const resolve = { target_type: 'decision', after_json: { kind: 'resolve_open', body: '10분이면 알림' }, before_json: { kind: 'open', body: '알림 방식', at: '2026-11-13T01:00:00Z' } }
  const newDec = { target_type: 'decision', after_json: { kind: 'new_decision', body: '교육 한 번 더', record_at: '2026-11-10T01:00:00Z' }, before_json: null }
  const newOpen = { target_type: 'decision', after_json: { kind: 'new_open', body: '넓히는 시점', record_at: '2026-11-18T01:00:00Z' }, before_json: null }
  const task = { target_type: 'task', after_json: { title: '할 일' }, before_json: null }

  it('종류 이름: 지난 회의 정리의 새 줄은 결정·미결', () => {
    expect(['replace_decision', 'resolve_open', 'new_decision', 'new_open'].map((k) => kindLabel(k as never, false))).toEqual(['이전 결정 바꿈', '미결 해결', '새 결정', '새 미결'])
    expect([kindLabel('new_decision', true), kindLabel('new_open', true), kindLabel('resolve_open', true)]).toEqual(['결정', '미결', '미결 해결'])
  })

  it('옛 글: 바꿈·해결은 대상 줄, 지난 회의 정리는 바로 앞 이력', () => {
    expect(oldLine(replace.after_json, replace.before_json)).toEqual({ text: '전체 오픈', note: '11/13 결정' })
    expect(oldLine(resolve.after_json, resolve.before_json)).toEqual({ text: '알림 방식', note: '11/13부터 미결' })
    expect(oldLine(newDec.after_json, null)).toBeNull()
    const catchup = {
      kind: 'new_decision',
      body: '10분이면 알림',
      record_at: '2026-11-18T01:00:00Z',
      history: [
        { kind: 'open', body: '알림 방식', at: '2026-11-10T01:00:00Z' },
        { kind: 'decision', body: '5분이면 알림', at: '2026-11-13T01:00:00Z' },
      ],
    }
    expect(oldLine(catchup, null)).toEqual({ text: '5분이면 알림', note: '11/13 결정 → 11/18에 바뀜' })
    expect(oldLine({ ...catchup, history: [catchup.history[0]] }, null)).toEqual({ text: '알림 방식', note: '11/10 미결 → 11/18에 해결' })
    expect(meetingNote({ record_at: '2026-11-18T01:00:00Z', record_title: '도입 전략 회의' })).toBe('11/18 · 도입 전략 회의')
  })

  it('묶음 안 순서: 할 일 후보 → 바꿈 → 해결 → 새 결정 → 새 미결, 같은 종류는 최신 회의부터', () => {
    const newDec2 = { ...newDec, after_json: { ...newDec.after_json, body: '나중 결정', record_at: '2026-11-18T01:00:00Z' } }
    expect(sortGroupRows([newOpen, newDec, resolve, task, newDec2, replace]).map((r) => (r.after_json as { body?: string; title?: string }).body ?? 'task')).toEqual([
      'task',
      '한 센터만 먼저',
      '10분이면 알림',
      '나중 결정',
      '교육 한 번 더',
      '넓히는 시점',
    ])
  })

  it('지난 회의 정리 묶음: 프로젝트 이름으로 한 묶음, 머리는 회의 수 · 건수', () => {
    const rows = [
      { id: null, title: '가상 채팅 상담 도입', catchup: true, after_json: { meetings: 3 } },
      { id: 'r9', title: '주간 회의', after_json: {} },
      { id: null, title: '가상 채팅 상담 도입', catchup: true, after_json: { meetings: 2 } },
    ]
    const groups = groupByRecord(rows, (r) => r)
    expect(groups.map((g) => [g.title, g.catchup, g.id, g.rows.length])).toEqual([
      ['가상 채팅 상담 도입', true, null, 2],
      ['주간 회의', false, 'r9', 1],
    ])
    expect(catchupMeta(groups[0]!.rows)).toBe('지난 회의 3개 정리 · 2건')
  })

  it('반영 알림: 결정만이면 종류별 수, 할 일과 섞이면 한 줄로, 충돌은 그 뜻을', () => {
    expect(decisionsApprovedText(['replace_decision', 'resolve_open', 'new_decision', 'new_open'], 0, 0)).toBe('4건을 반영했어요 · 결정 바꿈 1 · 미결 해결 1 · 새 결정 1 · 새 미결 1')
    expect(decisionsApprovedText(['new_decision', 'new_decision'], 0, 0)).toBe('2건을 반영했어요 · 새 결정 2')
    expect(decisionsApprovedText(['new_open'], 3, 0)).toBe('할 일 3개를 추가하고 결정·미결 1건을 반영했어요')
    expect(decisionsApprovedText(['new_open'], 0, 2)).toBe('할 일 2개를 바꾸고 결정·미결 1건을 반영했어요')
    expect(conflictText(0, 1)).toBe('그사이 목록이 바뀌어 이 제안은 반영하지 못했어요')
    expect(conflictText(3, 1)).toBe('3건을 반영했어요 · 1건은 그사이 목록이 바뀌어 반영하지 못했어요')
  })
})
