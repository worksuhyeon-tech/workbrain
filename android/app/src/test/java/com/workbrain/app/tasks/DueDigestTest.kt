package com.workbrain.app.tasks

import com.workbrain.app.data.PlaceRef
import com.workbrain.app.data.TaskRow
import com.workbrain.app.ui.SEOUL
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** 오늘 마감 알림 규칙(DEC-119, Design §3.24) — 오늘 = 2026-12-08(화) 서울, 가짜 할 일 */
class DueDigestTest {
    private val today = LocalDate.of(2026, 12, 8)

    private fun row(
        id: String,
        due: String? = "2026-12-08",
        time: String? = null,
        remind: Int? = null,
        status: String = "open",
        owner: String = "me",
        archived: Boolean = false,
        parent: String? = null,
    ) = TaskRow(
        id = id, title = "할 일 $id", status = status, version = 0, ownerKind = owner, dueDate = due, dueTime = time,
        projectId = "p1", project = PlaceRef("곳", if (archived) "2026-12-01T00:00:00+00:00" else null),
        remindBeforeMin = remind, parentId = parent,
    )

    private fun at(h: Int, m: Int = 0, day: Int = 8) = ZonedDateTime.of(2026, 12, day, h, m, 0, 0, SEOUL)

    @Test fun `다음 알림 - 9시 전이면 9시, 9시~1시 사이면 1시, 1시 뒤면 내일 9시`() {
        assertEquals(at(9), nextDigestAt(at(7, 30)))
        // 9시 정각에 울린 뒤 다시 걸면 1시(같은 시각을 또 걸지 않음)
        assertEquals(at(13), nextDigestAt(at(9)))
        assertEquals(at(13), nextDigestAt(at(12, 59)))
        assertEquals(at(9, day = 9), nextDigestAt(at(13)))
        assertEquals(at(9, day = 9), nextDigestAt(at(23, 59)))
        // 휴대폰 시간대가 달라도 서울 기준(서울 08:00 = UTC 전날 23:00)
        assertEquals(at(9), nextDigestAt(at(8).withZoneSameInstant(ZoneOffset.UTC)))
    }

    @Test fun `넣을 할 일 - 오늘 마감·안 끝남·내 할 일·미리 알림 없음만`() {
        val rows = listOf(
            row("a"),
            row("done", status = "done"),
            row("other", owner = "other"), // 팔로업은 빼기
            row("unknown", owner = "unknown"), // 담당 모름은 오늘 탭처럼 넣기
            row("remind", remind = 30), // 미리 알림이 따로 울림
            row("late", due = "2026-12-07"),
            row("tomorrow", due = "2026-12-09"),
            row("none", due = null),
            row("archived", archived = true),
            row("sub", parent = "a"), // 하위 할 일도 오늘 마감이면
        )
        assertEquals(listOf("a", "unknown", "sub"), dueDigestTasks(rows, today).map { it.id })
    }

    @Test fun `순서 - 시각 있는 것을 이른 순으로 먼저, 날짜만은 뒤에 원래 순서대로`() {
        val rows = listOf(
            row("dateOnly1"),
            row("pm3", time = "2026-12-08T06:00:00+00:00"),
            row("dateOnly2"),
            row("am11", time = "2026-12-08T02:00:00+00:00"),
        )
        assertEquals(listOf("am11", "pm3", "dateOnly1", "dateOnly2"), dueDigestTasks(rows, today).map { it.id })
    }

    @Test fun `글자 - 제목과 한 줄`() {
        assertEquals("오늘 마감 3개 남았어요", digestTitle(3))
        assertEquals("할 일 x · 오후 3:00", digestLine(row("x", time = "2026-12-08T06:00:00+00:00")))
        assertEquals("할 일 y", digestLine(row("y")))
    }
}
