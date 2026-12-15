import { describe, expect, it } from 'vitest'
import { checkKnowledgeEdit, groupKnowledge, knowledgeCounts, splitMarks, type KnowledgeLine } from './knowledge'

// 합성 지식 줄
const line = (topic_order: number, line_order: number, topic = `주제${topic_order}`, body = '줄'): KnowledgeLine => ({
  id: `${topic_order}-${line_order}`,
  topic,
  topic_order,
  line_order,
  body,
  quote: '근거',
  edited_at: null,
})

describe('업무 지식 묶기', () => {
  it('주제 순서·줄 순서로 묶는다', () => {
    const g = groupKnowledge([line(1, 0, '실패 처리'), line(0, 1, '발송 시점'), line(0, 0, '발송 시점')])
    expect(g.map((t) => [t.topic, t.lines.map((l) => l.id)])).toEqual([
      ['발송 시점', ['0-0', '0-1']],
      ['실패 처리', ['1-0']],
    ])
  })
  it('주제 수·줄 수', () => {
    expect(knowledgeCounts([line(0, 0), line(0, 1), line(2, 0)])).toEqual({ topics: 2, lines: 3 })
    expect(knowledgeCounts([])).toEqual({ topics: 0, lines: 0 })
  })
})

describe('확인 표시', () => {
  it("'(확인 필요)'·'(확인 전)'을 따로 떼어 낸다", () => {
    expect(splitMarks('개발 완료는 12/19 또는 12/23 (확인 필요)')).toEqual([
      { text: '개발 완료는 12/19 또는 12/23', mark: false },
      { text: '(확인 필요)', mark: true },
    ])
    expect(splitMarks('토요일 확정 건도 같음(확인 전) 문의는 운영팀')).toEqual([
      { text: '토요일 확정 건도 같음', mark: false },
      { text: '(확인 전)', mark: true },
      { text: '문의는 운영팀', mark: false },
    ])
    expect(splitMarks('표시 없음')).toEqual([{ text: '표시 없음', mark: false }])
  })
})

describe('고치기 검사', () => {
  it('빈 글·300자 넘음·같은 글은 저장하지 않는다', () => {
    expect(checkKnowledgeEdit('글', '  ')).toEqual({ ok: false, reason: 'empty' })
    expect(checkKnowledgeEdit('글', '가'.repeat(301))).toEqual({ ok: false, reason: 'long' })
    expect(checkKnowledgeEdit('글', ' 글 ')).toEqual({ ok: false, reason: 'same' })
    expect(checkKnowledgeEdit('글', ' 새 글 ')).toEqual({ ok: true, body: '새 글' })
  })
})
