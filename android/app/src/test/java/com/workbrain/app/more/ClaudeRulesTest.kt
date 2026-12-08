package com.workbrain.app.more

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/** 웹 rules/claude.test.ts와 같은 예(오늘 = 2026-12-08 서울) */
class ClaudeRulesTest {
    private val today = LocalDate.of(2026, 12, 8)

    @Test
    fun `연결한 날`() {
        assertEquals("12/8 연결", claudeSinceText("2026-12-07T23:30:00Z"))
        assertEquals("연결됨", claudeSinceText("이상한 값"))
    }

    @Test
    fun `마지막 사용`() {
        assertEquals("마지막 사용 오늘 오후 3:10 (할 일 넣기)", claudeLastUseText(McpCall("2026-12-08T06:10:00Z", "add_task"), today))
        assertEquals("마지막 사용 12/7 오전 8:05 (오늘 할 일)", claudeLastUseText(McpCall("2026-12-06T23:05:00Z", "today_tasks"), today))
        assertEquals("마지막 사용 오늘 오후 12:00 (할 일 찾기)", claudeLastUseText(McpCall("2026-12-08T03:00:00Z", "find_tasks"), today))
        assertEquals("마지막 사용 오늘 오전 12:30", claudeLastUseText(McpCall("2026-12-07T15:30:00+00:00", "unknown"), today))
        assertEquals("아직 쓰지 않았어요", claudeLastUseText(null, today))
        assertEquals("아직 쓰지 않았어요", claudeLastUseText(McpCall("x", "add_task"), today))
    }
}
