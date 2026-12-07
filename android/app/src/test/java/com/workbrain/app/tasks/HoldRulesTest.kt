package com.workbrain.app.tasks

import com.workbrain.app.data.Place
import com.workbrain.app.data.PlaceType
import com.workbrain.app.data.TaskRow
import com.workbrain.app.decide.decideQueue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

/** 회의 때 다시(보류) 규칙(DEC-115, Design §3.23) — 오늘 = 2026-12-07(월), 가짜 할 일·일정 */
class HoldRulesTest {
    private val today = LocalDate.of(2026, 12, 7)
    private val car = Place(PlaceType.PROJECT, "p-car", "자동차 사고접수 개편")
    private val bot = Place(PlaceType.PROJECT, "p-bot", "보상 안내 챗봇 오픈")

    private fun task(
        id: String, place: String? = car.id, due: String? = null, held: String? = null, note: String? = null,
        owner: String = "me", status: String = "open", parent: String? = null, repeat: String? = null, area: String? = null,
    ) = TaskRow(
        id = id, title = "할 일 $id", status = status, version = 0, ownerKind = owner, dueDate = due, projectId = place, areaId = area,
        parentId = parent, repeatRule = repeat, heldAt = held, holdNote = note, createdAt = "2026-11-01T00:00:00Z",
    )

    private fun event(id: String, title: String, start: String, end: String) = CalEvent(id, title, start, end, allDay = false)

    @Test fun `회의 때 다시 칩 - 곳이 있고 하위·반복이 아닐 때만`() {
        assertTrue(canHold(task("a")))
        assertTrue(canHold(task("b", place = null, area = "a-1")))
        assertFalse(canHold(task("c", place = null)))
        assertFalse(canHold(task("d", parent = "a")))
        assertFalse(canHold(task("e", repeat = "FREQ=WEEKLY")))
    }

    @Test fun `보류한 때 글자와 날수 - 서울 날짜`() {
        // 12/6 16:00 UTC = 12/7 01:00 서울
        val t = task("a", held = "2026-12-06T16:00:00+00:00")
        assertEquals("12/7부터", holdSince(t))
        assertEquals(0L, heldDays(t, today))
        assertNull(holdSince(task("b")))
    }

    @Test fun `30일 지난 보류만 다시 정할 일에, 지연 다음 · 오래 보류한 것부터`() {
        val tasks = listOf(
            task("late", due = "2026-12-01"),
            task("follow", due = "2026-11-30", owner = "other"),
            task("h40", held = "2026-10-28T01:00:00+00:00"),
            task("h31", held = "2026-11-06T01:00:00+00:00"),
            task("h29", held = "2026-11-08T01:00:00+00:00"),
            task("hDone", held = "2026-10-01T01:00:00+00:00", status = "done"),
            task("hKid", held = "2026-10-01T01:00:00+00:00", parent = "h40"),
        )
        assertEquals(listOf("late", "follow", "h40", "h31"), decideQueue(tasks, today).map { it.id })
    }

    @Test fun `브리핑 - 보류는 정할 것으로, 내가 할 일·물어볼 것에서는 빠짐`() {
        val tasks = listOf(
            task("mine", due = "2026-12-05"),
            task("ask", due = "2026-12-04", owner = "other"),
            task("hNew", held = "2026-12-05T01:00:00+00:00", owner = "other", note = "전세버스 쪽 무기한 연기"),
            task("hOld", held = "2026-11-20T01:00:00+00:00"),
            task("hBot", place = bot.id, held = "2026-11-01T01:00:00+00:00"),
        )
        val (mine, ask, held) = briefTasks(tasks, car)
        assertEquals(listOf("mine"), mine.map { it.id })
        assertEquals(listOf("ask"), ask.map { it.id })
        assertEquals(listOf("hOld", "hNew"), held.map { it.id })
        val onlyHeld = BriefContent(emptyList(), emptyList(), emptyList(), emptyList(), held)
        assertFalse(onlyHeld.empty)
        assertEquals(2, onlyHeld.decideCount)
    }

    @Test fun `회의 뒤 묻기 - 이어진 곳 · 끝난 회의 · 시작 전에 보류한 일 · 한 번만`() {
        val tasks = listOf(
            task("before", held = "2026-12-01T01:00:00+00:00"),
            task("after", held = "2026-12-07T02:30:00+00:00"),   // 회의 중(11:30 서울)에 보류 → 이번 회의에서 안 다룸
            task("other", place = bot.id, held = "2026-12-01T01:00:00+00:00"),
        )
        val weekly = event("e1", "개발팀 주간 점검", "2026-12-07T10:00:00+09:00", "2026-12-07T11:00:00+09:00")
        val later = event("e2", "개발팀 오후 점검", "2026-12-07T15:00:00+09:00", "2026-12-07T16:00:00+09:00")
        val placeOf = { e: CalEvent -> if (e.title.contains("개발팀")) car else null }
        val noon = Instant.parse("2026-12-07T03:00:00Z")   // 12:00 서울

        val a = afterMeeting(listOf(weekly, later), placeOf, tasks, noon) { false }
        assertEquals("e1", a?.event?.id)
        assertEquals(listOf("before"), a?.tasks?.map { it.id })
        // 이미 물은 회의 · 아직 안 끝난 회의 · 이어진 곳이 없는 회의는 묻지 않는다
        assertNull(afterMeeting(listOf(weekly, later), placeOf, tasks, noon) { it.id == "e1" })
        assertNull(afterMeeting(listOf(later), placeOf, tasks, noon) { false })
        assertNull(afterMeeting(listOf(weekly), { null }, tasks, noon) { false })
        // 둘 다 끝났으면 가장 최근에 끝난 회의(그 회의 전에 보류한 것 — 회의 중 보류도 다음 회의엔 들어감)
        val evening = Instant.parse("2026-12-07T08:00:00Z")
        val b = afterMeeting(listOf(weekly, later), placeOf, tasks, evening) { false }
        assertEquals("e2", b?.event?.id)
        assertEquals(listOf("before", "after"), b?.tasks?.map { it.id })
    }
}
