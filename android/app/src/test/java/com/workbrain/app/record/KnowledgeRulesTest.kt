package com.workbrain.app.record

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 업무 메모 지식 줄(FR-35) 화면 밖 규칙 — 웹 rules/knowledge.test.ts와 같은 경우. 예시 글은 모두 지어낸 것 */
class KnowledgeRulesTest {
    private fun line(id: String, topic: String, t: Int, l: Int, body: String = "줄 $id", edited: String? = null) =
        KnowledgeLine(id = id, topic = topic, topicOrder = t, lineOrder = l, body = body, quote = "근거 $id", editedAt = edited)

    @Test
    fun `주제 순서·줄 순서대로 묶는다 - 섞여 와도`() {
        val topics = KnowledgeRules.group(
            listOf(line("b2", "실패 처리", 2, 2), line("a1", "발송 시점", 1, 1), line("b1", "실패 처리", 2, 1), line("a2", "발송 시점", 1, 2)),
        )
        assertEquals(listOf("발송 시점", "실패 처리"), topics.map { it.topic })
        assertEquals(listOf("a1", "a2"), topics[0].lines.map { it.id })
        assertEquals(listOf("b1", "b2"), topics[1].lines.map { it.id })
        assertTrue(KnowledgeRules.group(emptyList()).isEmpty())
    }

    @Test
    fun `주제 수는 주제 순서 번호가 다른 것의 수`() {
        assertEquals(2, KnowledgeRules.topicCount(listOf(1, 1, 2, 2, 2)))
        assertEquals(0, KnowledgeRules.topicCount(emptyList()))
    }

    @Test
    fun `확인 필요·확인 전 표시는 따로 떼어 경고 색으로`() {
        assertEquals(
            listOf(KnowledgePart("완료는 12/19라고 했다가 12/23으로도 말함", false), KnowledgePart("(확인 필요)", true)),
            KnowledgeRules.splitMarks("완료는 12/19라고 했다가 12/23으로도 말함 (확인 필요)"),
        )
        assertEquals(
            listOf(KnowledgePart("(확인 전)", true), KnowledgePart("반영은 다음 날", false)),
            KnowledgeRules.splitMarks("(확인 전) 반영은 다음 날"),
        )
        assertEquals(listOf(KnowledgePart("표시 없는 줄", false)), KnowledgeRules.splitMarks("표시 없는 줄"))
    }

    @Test
    fun `고친 글은 앞뒤 빈칸을 빼고 1~300자, 같으면 저장하지 않는다`() {
        assertEquals(KnowledgeEdit.Ok("새 글"), KnowledgeRules.checkEdit("옛 글", "  새 글 "))
        assertEquals(KnowledgeEdit.No(KnowledgeEdit.Reason.EMPTY), KnowledgeRules.checkEdit("옛 글", "   "))
        assertEquals(KnowledgeEdit.No(KnowledgeEdit.Reason.SAME), KnowledgeRules.checkEdit("옛 글", " 옛 글"))
        assertEquals(KnowledgeEdit.No(KnowledgeEdit.Reason.LONG), KnowledgeRules.checkEdit("옛 글", "가".repeat(301)))
        assertTrue(KnowledgeRules.checkEdit("옛 글", "가".repeat(300)) is KnowledgeEdit.Ok)
    }

    @Test
    fun `검색에서 누른 줄이 든 주제 카드 차례`() {
        val topics = KnowledgeRules.group(listOf(line("a1", "가", 1, 1), line("b1", "나", 2, 1), line("b2", "나", 2, 2)))
        assertEquals(1, KnowledgeRules.topicIndexOf(topics, "b2"))
        assertEquals(0, KnowledgeRules.topicIndexOf(topics, "a1"))
        assertNull(KnowledgeRules.topicIndexOf(topics, "지운 줄"))
    }

    @Test
    fun `날짜 글은 서울 날짜 - 서랍 아래, Claude 알약, Claude 묶음 덧말`() {
        // UTC 12/14 15시 = 서울 12/15 0시(Claude 기록은 대화한 날 한국 0시로 저장된다)
        val at = "2026-12-14T15:00:00+00:00"
        assertEquals("12/15 · 합성 개발 협의", KnowledgeRules.sourceLine(at, "합성 개발 협의"))
        assertEquals("합성 개발 협의", KnowledgeRules.sourceLine(null, "합성 개발 협의"))
        assertEquals("Claude · 12/15", KnowledgeRules.claudePill(at))
        assertEquals("Claude", KnowledgeRules.claudePill(null))
        assertEquals("12월 15일 · Claude · 주제 3 · 줄 7", KnowledgeRules.claudeMeta(at, 3, 7))
    }

    @Test
    fun `Claude 묶음은 처음 5개, 하나 더 읽어 더 보기를 정한다`() {
        val (first, more) = KnowledgeRules.page((1..6).toList(), KnowledgeRules.CLAUDE_FIRST)
        assertEquals(listOf(1, 2, 3, 4, 5), first)
        assertTrue(more)
        val (exact, noMore) = KnowledgeRules.page((1..5).toList(), KnowledgeRules.CLAUDE_FIRST)
        assertEquals(5, exact.size)
        assertFalse(noMore)
        assertEquals(20, KnowledgeRules.CLAUDE_MORE)
    }

    @Test
    fun `올리기 종류 '업무 메모'를 고르면 안내 한 줄이 바뀐다`() {
        assertTrue(kindHint("work").startsWith("업무 메모는 회의록 대신"))
        assertTrue(kindHint("meeting").startsWith("메모는 '제가 할게요'"))
        assertEquals(kindHint("memo"), kindHint("call"))
    }
}
