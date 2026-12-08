package com.workbrain.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** 할 일 출처 한 줄(DEC-123, 웹 rules/source.test.ts와 같은 경우). 이름·제목은 가상 */
class TaskSourcesTest {
    private fun analysis(taskId: String, title: String?, at: String) = SrcRevision(
        taskId, SrcEvent(SrcProposal(run = SrcRun(SrcTranscript(SrcRecord("r-$taskId", title, at, at))))),
    )

    private fun claude(taskId: String, title: String?, at: String) =
        SrcRevision(taskId, SrcEvent(SrcProposal(origin = "claude", sourceTitle = title, createdAt = at)))

    @Test fun `녹음 제안 승인은 기록 이름과 날짜, 기록을 연다`() {
        val s = taskSources(listOf(analysis("t1", "IT 개발팀 통화", "2026-10-14T01:00:00Z")), emptyList())
        assertEquals(TaskSource("AI 제안 승인 · IT 개발팀 통화 10/14", "r-t1"), s["t1"])
    }

    @Test fun `Claude 제안 승인은 출처 제목과 제안한 날(서울), 열 기록 없음`() {
        val s = taskSources(listOf(claude("t2", "가상 상담 도입 회의 메모", "2026-12-08T15:30:00+00:00")), emptyList())
        assertEquals(TaskSource("Claude 제안 승인 · 가상 상담 도입 회의 메모 12/9", null), s["t2"])
        assertEquals("Claude 제안 승인 · Claude 대화 12/8", taskSources(listOf(claude("t3", null, "2026-12-08T01:00:00Z")), emptyList())["t3"]?.label)
    }

    @Test fun `Claude가 바로 넣은 할 일은 넣은 날, 승인 출처가 있으면 그쪽`() {
        val adds = listOf(ClaudeAdd("t4", "2026-12-08T12:46:53.123456+00:00"), ClaudeAdd("t5", "2026-12-08T12:47:00Z"))
        val s = taskSources(listOf(claude("t5", "주간 회의", "2026-12-09T01:00:00Z")), adds)
        assertEquals(TaskSource("Claude로 추가 · 12/8", null), s["t4"])
        assertEquals("Claude 제안 승인 · 주간 회의 12/9", s["t5"]?.label)
    }

    @Test fun `출처를 못 찾는 이력은 건너뛴다(직접 추가로 보임)`() {
        assertFalse(taskSources(listOf(SrcRevision("t6", null)), emptyList()).containsKey("t6"))
    }
}
