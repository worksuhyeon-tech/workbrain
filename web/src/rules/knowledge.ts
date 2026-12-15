/*
 * 업무 메모 지식 줄(FR-35, DEC-126, Design §3.26) 화면 규칙 — 앱 record/KnowledgeRules.kt와 같게(고치면 두 곳을 같이)
 */

export interface KnowledgeLine {
  id: string
  topic: string
  topic_order: number
  line_order: number
  body: string
  quote: string
  edited_at: string | null
}

export interface KnowledgeTopic {
  topic: string
  order: number
  lines: KnowledgeLine[]
}

/** 글 한도(서버 knowledge_line.body 1~300자) */
export const KNOWLEDGE_BODY_MAX = 300

/** 주제 순서·줄 순서대로 묶는다(서버가 이미 정렬해 줘도 다시 정렬 — 고치기 뒤 섞이지 않게) */
export function groupKnowledge(lines: KnowledgeLine[]): KnowledgeTopic[] {
  const sorted = [...lines].sort((a, b) => a.topic_order - b.topic_order || a.line_order - b.line_order)
  const out: KnowledgeTopic[] = []
  for (const l of sorted) {
    const last = out[out.length - 1]
    if (last && last.order === l.topic_order) last.lines.push(l)
    else out.push({ topic: l.topic, order: l.topic_order, lines: [l] })
  }
  return out
}

/** '바로 저장했어요 · 주제 N · 줄 N'의 숫자 */
export function knowledgeCounts(lines: KnowledgeLine[]): { topics: number; lines: number } {
  return { topics: new Set(lines.map((l) => l.topic_order)).size, lines: lines.length }
}

/** 지시문 v2가 붙이는 '(확인 필요)'·'(확인 전)'은 경고 색으로 따로 보인다 */
const MARK = /\((확인 필요|확인 전)\)/g

export function splitMarks(body: string): { text: string; mark: boolean }[] {
  const out: { text: string; mark: boolean }[] = []
  let at = 0
  for (const m of body.matchAll(MARK)) {
    const before = body.slice(at, m.index).trim()
    if (before) out.push({ text: before, mark: false })
    out.push({ text: m[0], mark: true })
    at = m.index! + m[0].length
  }
  const rest = body.slice(at).trim()
  if (rest) out.push({ text: rest, mark: false })
  return out
}

/** 고친 글 검사: 앞뒤 빈칸을 뺀 1~300자. 같으면 저장하지 않는다 */
export function checkKnowledgeEdit(before: string, after: string): { ok: true; body: string } | { ok: false; reason: 'empty' | 'long' | 'same' } {
  const body = after.trim()
  if (!body) return { ok: false, reason: 'empty' }
  if (body.length > KNOWLEDGE_BODY_MAX) return { ok: false, reason: 'long' }
  if (body === before.trim()) return { ok: false, reason: 'same' }
  return { ok: true, body }
}
