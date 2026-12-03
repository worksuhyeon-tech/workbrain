package com.workbrain.app.tasks

import com.workbrain.app.data.LinkedRecord
import com.workbrain.app.data.Place
import com.workbrain.app.data.PlaceType
import com.workbrain.app.data.RecordBrief
import com.workbrain.app.data.TaskRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

/**
 * 회의 전 브리핑 규칙(DEC-114, Design §3.22). 가짜 일정·프로젝트(실제 이름 없음), 지금 = 2026-12-03(목) 09:40 서울
 */
class BriefRulesTest {
    private val now = Instant.parse("2026-12-03T00:40:00Z")
    private val today = LocalDate.of(2026, 12, 3)

    private fun at(hm: String) = "2026-12-03T$hm:00+09:00"
    private fun ev(id: String, title: String, s: String, e: String, loc: String? = null) = CalEvent(id, title, at(s), at(e), allDay = false, location = loc)

    private val car = Place(PlaceType.PROJECT, "p-car", "사고접수 개편")
    private val judge = Place(PlaceType.PROJECT, "p-judge", "지급심사 자동화")
    private val weekly = Place(PlaceType.AREA, "a-weekly", "주간 보고")
    private val places = listOf(car, judge, weekly)

    private fun rec(id: String, project: String, title: String, at: String) = LinkedRecord(project, RecordBrief(id, title, at, "upload", null))

    @Test fun `제목 열쇠 - 공백·대소문자가 달라도 같은 해시, 해시는 16진수 64자`() {
        assertEquals(briefTitleHash("  IT 개발팀   주간 점검 "), briefTitleHash("it 개발팀 주간 점검"))
        assertTrue(briefTitleHash("주간 점검").matches(Regex("^[0-9a-f]{64}$")))
        assertFalse(briefTitleHash("주간 점검") == briefTitleHash("주간 점검 2"))
    }

    @Test fun `잇기 - 기억이 먼저, 브리핑 안 함, 보관된 곳은 다시 짐작`() {
        val title = "사고접수 개편 주간 점검"
        val kept = mapOf(briefTitleHash(title) to BriefMemory(judge.id, null))
        assertEquals(BriefLink.Kept(judge), briefLink(title, kept, places, emptyList()))
        val off = mapOf(briefTitleHash(title) to BriefMemory(null, null))
        assertEquals(BriefLink.Off, briefLink(title, off, places, emptyList()))
        // 기억한 곳이 목록에 없으면(보관·삭제) 제목 이름으로 짐작
        val gone = mapOf(briefTitleHash(title) to BriefMemory("p-old", null))
        assertEquals(car, (briefLink(title, gone, places, emptyList()) as BriefLink.Guess).place)
    }

    @Test fun `잇기 - 같은 제목 지난 기록이 이어진 프로젝트(최근 기록)`() {
        val records = listOf(
            rec("r1", car.id, "심사 규칙 리뷰", "2026-11-10T05:00:00Z"),
            rec("r2", judge.id, "심사 규칙  리뷰", "2026-11-25T05:00:00Z"),
        )
        assertEquals(BriefLink.Guess(judge), briefLink("심사 규칙 리뷰", emptyMap(), places, records))
    }

    @Test fun `잇기 - 제목에 이름이 통째로, 가장 긴 이름, 같은 길이 둘이면 못 찾음`() {
        assertEquals(BriefLink.Guess(weekly), briefLink("주간 보고 준비", emptyMap(), places, emptyList()))
        val longer = places + Place(PlaceType.PROJECT, "p-x", "주간 보고 개선")
        assertEquals("p-x", (briefLink("주간 보고 개선 회의", emptyMap(), longer, emptyList()) as BriefLink.Guess).place.id)
        val tie = listOf(Place(PlaceType.PROJECT, "x1", "가나"), Place(PlaceType.PROJECT, "x2", "다라"))
        assertEquals(BriefLink.Unknown, briefLink("가나 다라 회의", emptyMap(), tie, emptyList()))
        assertEquals(BriefLink.Unknown, briefLink("판독 업체 통화", emptyMap(), places, emptyList()))
    }

    @Test fun `후보 - 진행 중 먼저, 60분 안만, 종일·끝난 것·먼 것은 빼기`() {
        val events = listOf(
            CalEvent("all", "워크숍", "2026-12-03", "2026-12-04", allDay = true),
            ev("past", "데일리", "09:00", "09:30"),
            ev("soon", "주간 점검", "10:00", "11:00"),
            ev("live", "고객 통화", "09:30", "10:10"),
            ev("far", "리뷰", "13:30", "14:30"),
        )
        assertEquals(listOf("live", "soon"), briefCandidates(events, now).map { it.id })
    }

    @Test fun `머리 줄 - N분 뒤 시작, 회의 중 N분 남음, 오늘 시각, 끝난 회의`() {
        assertEquals(BriefWhen("회의 전 브리핑 · 20분 뒤 시작", false), briefWhen(ev("a", "x", "10:00", "11:00"), now))
        assertEquals(BriefWhen("회의 전 브리핑 · 지금 회의 중 · 30분 남음", true), briefWhen(ev("b", "x", "09:30", "10:10"), now))
        assertEquals(BriefWhen("회의 전 브리핑 · 오늘 오후 3:00", false), briefWhen(ev("c", "x", "15:00", "15:30"), now))
        assertEquals(BriefWhen("회의 브리핑 · 끝난 회의", false), briefWhen(ev("d", "x", "09:00", "09:30"), now))
        assertEquals("10:00–11:00 · 7층 소회의실", briefRange(ev("e", "x", "10:00", "11:00", "7층 소회의실")))
        assertEquals("오후 3:00", briefStart(ev("f", "x", "15:00", "15:30")))
    }

    private fun task(id: String, place: String?, owner: String = "me", due: String? = null, status: String = "open", parent: String? = null, who: String? = null) =
        TaskRow(id, "할 일 $id", status = status, version = 0, ownerKind = owner, assignee = who, dueDate = due, projectId = place, parentId = parent)

    @Test fun `할 일 - 내 것과 물어볼 것, 기한 지남·오늘·가까운·없음 순, 끝낸 것·하위·다른 곳 빼기`() {
        val tasks = listOf(
            task("none", car.id),
            task("late", car.id, due = "2026-11-28"),
            task("next", car.id, due = "2026-12-05"),
            task("today", car.id, due = "2026-12-03"),
            task("done", car.id, due = "2026-12-01", status = "done"),
            task("sub", car.id, due = "2026-12-01", parent = "late"),
            task("other-place", judge.id, due = "2026-12-01"),
            task("ask", car.id, owner = "other", due = "2026-11-27", who = "개발 담당"),
        )
        val (mine, ask) = briefTasks(tasks, car)
        assertEquals(listOf("late", "today", "next", "none"), mine.map { it.id })
        assertEquals(listOf("ask"), ask.map { it.id })
        assertEquals(BriefDue(BriefDueKind.LATE, "11/28 · 5일 지남", "5일 지남"), briefDue(mine[0], today))
        assertEquals(BriefDue(BriefDueKind.TODAY, "오늘", "오늘"), briefDue(mine[1], today))
        assertEquals(BriefDue(BriefDueKind.NORMAL, "12/5", null), briefDue(mine[2], today))
        assertEquals(BriefDue(BriefDueKind.NONE, "기한 없음", null), briefDue(mine[3], today))
    }

    @Test fun `회의록 - 정할 것은 최근 승인 회의록만, 결정은 최근 3개 회의록, 출처는 날짜와 제목`() {
        val records = listOf(
            rec("r1", car.id, "주간 점검", "2026-11-04T01:00:00Z"),
            rec("r2", car.id, "주간 점검", "2026-11-11T01:00:00Z"),
            rec("r3", car.id, "주간 점검", "2026-11-18T01:00:00Z"),
            rec("r4", car.id, "주간 점검", "2026-11-25T01:00:00Z"),
            rec("r5", car.id, "승인 안 한 회의", "2026-12-01T01:00:00Z"),
        )
        val approved = listOf(
            ApprovedNotes("r1", listOf("가장 오래된 결정"), listOf("오래된 질문")),
            ApprovedNotes("r2", listOf("결정 2"), emptyList()),
            ApprovedNotes("r3", listOf("결정 3"), listOf("지난 질문")),
            ApprovedNotes("r4", listOf("결정 4a", "결정 4b"), listOf("이번 질문")),
        )
        val (open, dec) = briefNotes(records, approved)
        assertEquals(listOf("이번 질문"), open.map { it.text })
        assertEquals(listOf("결정 4a", "결정 4b", "결정 3", "결정 2"), dec.map { it.text })
        assertEquals("11/25 주간 점검", dec[0].source)
        assertEquals("r4", dec[0].recordId)
    }

    @Test fun `회의록 - 승인 회의록이 없으면 빈 칸`() {
        val (open, dec) = briefNotes(listOf(rec("r1", car.id, "주간 점검", "2026-11-04T01:00:00Z")), emptyList())
        assertTrue(open.isEmpty() && dec.isEmpty())
        assertTrue(BriefContent(emptyList(), emptyList(), open, dec).empty)
    }
}
