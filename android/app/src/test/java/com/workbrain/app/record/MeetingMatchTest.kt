package com.workbrain.app.record

import com.workbrain.app.tasks.CalEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.OffsetDateTime

/** 녹음↔회의 일정 잇기 규칙(FR-24b, Design §3.17) — 가짜 일정, 서울 2026-12-08 */
class MeetingMatchTest {
    private fun ev(id: String, start: String, end: String, title: String = "회의 $id", attendees: List<String> = emptyList(), allDay: Boolean = false) =
        CalEvent(id, title, start, end, allDay = allDay, attendees = attendees)

    private fun at(hhmm: String): Instant = OffsetDateTime.parse("2026-12-08T$hhmm:00+09:00").toInstant()

    private val weekly = ev("w", "2026-12-08T10:00:00+09:00", "2026-12-08T11:00:00+09:00", "IT 개발팀 주간 점검", listOf("김하늘", "박지훈"))
    private val standup = ev("s", "2026-12-08T10:15:00+09:00", "2026-12-08T10:30:00+09:00", "보상팀 스탠드업", listOf("이도윤"))
    private val allDay = ev("d", "2026-12-08", "2026-12-09", "연차", allDay = true)
    private val afternoon = ev("p", "2026-12-08T14:00:00+09:00", "2026-12-08T15:00:00+09:00")

    @Test fun `진행 중인 일정 먼저, 여럿이면 시작순 · 종일은 빼기`() {
        assertEquals(listOf("w"), meetingCandidates(listOf(allDay, weekly, afternoon), at("10:24")).map { it.id })
        assertEquals(listOf("w", "s"), meetingCandidates(listOf(standup, weekly, allDay), at("10:20")).map { it.id })
        // 끝나는 시각은 포함하지 않는다(11:00 정각이면 끝난 회의)
        assertEquals(emptyList<String>(), meetingCandidates(listOf(weekly), at("11:20")).map { it.id })
    }

    @Test fun `진행 중이 없으면 앞뒤 15분 안에 시작하는 일정(경계 포함)`() {
        assertEquals(listOf("p"), meetingCandidates(listOf(weekly, afternoon), at("13:45")).map { it.id })
        assertEquals(listOf("w"), meetingCandidates(listOf(weekly), at("09:45")).map { it.id })
        assertEquals(emptyList<String>(), meetingCandidates(listOf(weekly), at("09:44")).map { it.id })
        // 진행 중인 것이 있으면 곧 시작하는 일정은 후보가 아니다
        assertEquals(listOf("w"), meetingCandidates(listOf(weekly, ev("n", "2026-12-08T11:05:00+09:00", "2026-12-08T12:00:00+09:00")), at("10:55")).map { it.id })
    }

    private val default = "녹음 12/8 10:02"
    private val car = ChosenProject("p-car", "자동차 사고접수 개편")

    @Test fun `채우기 - 처음 이름일 때만 제목, 없는 이름만 더하기, 프로젝트는 비었을 때만`() {
        val (filled, use) = fillMeeting(RecDraft(default, listOf("나", "박지훈"), null), weekly, default, car)
        assertEquals("IT 개발팀 주간 점검", filled.title)
        assertEquals(listOf("나", "박지훈", "김하늘"), filled.attendees)
        assertEquals(car, filled.project)
        assertEquals(listOf("김하늘"), use.added)
        assertTrue(use.titleSet)
        assertEquals("제목·참석자 1명·프로젝트", meetingFilled(use))
        assertEquals("10:00–11:00", meetingRange(use.start, use.end))

        // 이미 고친 제목·고른 프로젝트는 그대로
        val bot = ChosenProject("p-bot", "보상 안내 챗봇")
        val (kept, use2) = fillMeeting(RecDraft("2차 범위 회의", emptyList(), bot), weekly, default, car)
        assertEquals("2차 범위 회의", kept.title)
        assertEquals(bot, kept.project)
        assertNull(use2.project)
        assertEquals("참석자 2명", meetingFilled(use2))
    }

    @Test fun `제목 없는 일정·참석자 없는 일정 · 명단 상한`() {
        val untitled = ev("u", "2026-12-08T10:00:00+09:00", "2026-12-08T11:00:00+09:00", "(제목 없음)")
        val (filled, use) = fillMeeting(RecDraft(default, listOf("나"), null), untitled, default, null)
        assertEquals(default, filled.title)
        assertEquals(listOf("나"), filled.attendees)
        assertEquals("바꾼 것 없음", meetingFilled(use))

        val full = List(MAX_ATTENDEES - 1) { "사람$it" }
        val (capped, use2) = fillMeeting(RecDraft(default, full, null), weekly, default, null)
        assertEquals(MAX_ATTENDEES, capped.attendees.size)
        assertEquals(listOf("김하늘"), use2.added)
    }

    @Test fun `일정 칸 - 대기 중은 미리 보기·고르기·안 쓰기, 녹음 중은 메타대로`() {
        val one = listOf(weekly)
        val two = listOf(weekly, standup)
        // 대기 중(녹음 메타 없음)
        assertNull(meetingView(emptyList(), null, null))
        assertEquals(MeetingView.Preview(weekly), meetingView(one, null, null))
        assertEquals(MeetingView.Choose(two), meetingView(two, null, null))
        assertEquals(MeetingView.Preview(standup), meetingView(two, null, RecordingMeeting.Next.Pick("s")))
        assertEquals(MeetingView.Choose(two), meetingView(two, null, RecordingMeeting.Next.Pick("지난 일정")))
        assertEquals(MeetingView.Off, meetingView(one, null, RecordingMeeting.Next.Off))
        // 녹음 중
        val use = fillMeeting(RecDraft(default, emptyList(), null), weekly, default, null).second
        assertEquals(MeetingView.Used(use), meetingView(emptyList(), MeetingState.Used(use), null))
        assertNull(meetingView(one, MeetingState.None, null))          // 하나면 곧 채워짐 — 칸 없음
        assertEquals(MeetingView.Choose(two), meetingView(two, MeetingState.None, null))
        assertEquals(MeetingView.Off, meetingView(one, MeetingState.Off, null))
        assertNull(meetingView(emptyList(), MeetingState.Off, null))   // 다시 쓸 일정이 없으면 버튼도 없음
    }

    @Test fun `빼기 - 채운 것만 되돌림(고친 제목·바꾼 프로젝트·직접 넣은 이름은 그대로)`() {
        val (filled, use) = fillMeeting(RecDraft(default, listOf("나"), null), weekly, default, car)
        assertEquals(RecDraft(default, listOf("나"), null), undoMeeting(filled, use, default))

        val bot = ChosenProject("p-bot", "보상 안내 챗봇")
        val edited = filled.copy(title = "주간 점검 — 장애 건", attendees = filled.attendees + "최서연", project = bot)
        assertEquals(RecDraft("주간 점검 — 장애 건", listOf("나", "최서연"), bot), undoMeeting(edited, use, default))
    }
}
