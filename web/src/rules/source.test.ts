import { describe, expect, it } from 'vitest'
import { taskSources, type SrcRevision } from './source'

// 이름·제목은 가상
const analysis = (taskId: string, title: string | null, at: string): SrcRevision => ({
  task_id: taskId,
  approval_event: {
    change_proposal: {
      origin: 'analysis', source_title: null, created_at: '2026-12-01T00:00:00Z',
      analysis_run: { transcript_version: { source_record: { id: `r-${taskId}`, title, occurred_at: at, ingested_at: at } } },
    },
  },
})
const claude = (taskId: string, title: string | null, at: string): SrcRevision => ({
  task_id: taskId,
  approval_event: { change_proposal: { origin: 'claude', source_title: title, created_at: at, analysis_run: null } },
})

describe('할 일 출처 한 줄(DEC-123)', () => {
  it('녹음 제안 승인은 기록 이름과 날짜, 기록을 연다', () => {
    const s = taskSources([analysis('t1', 'IT 개발팀 통화', '2026-10-14T01:00:00Z')], [])
    expect(s.get('t1')).toEqual({ label: 'AI 제안 승인 · IT 개발팀 통화 10/14', recordId: 'r-t1' })
  })

  it('Claude 제안 승인은 출처 제목과 제안한 날(서울), 열 기록 없음', () => {
    const s = taskSources([claude('t2', '가상 상담 도입 회의 메모', '2026-12-08T15:30:00Z')], [])
    expect(s.get('t2')).toEqual({ label: 'Claude 제안 승인 · 가상 상담 도입 회의 메모 12/9', recordId: null })
    expect(taskSources([claude('t3', null, '2026-12-08T01:00:00Z')], []).get('t3')?.label).toBe('Claude 제안 승인 · Claude 대화 12/8')
  })

  it('Claude가 바로 넣은 할 일은 넣은 날, 승인 출처가 있으면 그쪽', () => {
    const adds = [{ task_id: 't4', called_at: '2026-12-08T12:46:00Z' }, { task_id: 't5', called_at: '2026-12-08T12:47:00Z' }]
    const s = taskSources([claude('t5', '주간 회의', '2026-12-09T01:00:00Z')], adds)
    expect(s.get('t4')).toEqual({ label: 'Claude로 추가 · 12/8', recordId: null })
    expect(s.get('t5')?.label).toBe('Claude 제안 승인 · 주간 회의 12/9')
  })

  it('출처를 못 찾는 이력은 건너뛴다(직접 추가로 보임)', () => {
    const broken: SrcRevision = { task_id: 't6', approval_event: null }
    expect(taskSources([broken], []).has('t6')).toBe(false)
  })
})
