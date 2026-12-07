package com.workbrain.app.record

import com.workbrain.app.tasks.CalEvent
import com.workbrain.app.tasks.eventTimes
import com.workbrain.app.tasks.isMeeting
import com.workbrain.app.ui.MAX_TITLE
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime

/*
 * 녹음↔회의 일정 잇기 규칙(FR-24b, DEC-105, Design §3.17) — 화면 없이 시험한다(MeetingMatchTest).
 * 회의를 녹음하면 그 시각의 구글 캘린더 일정으로 제목·참석자·프로젝트를 미리 채우고, [빼기]는 일정에서 채운 것만 되돌린다.
 * 회의로 보는 일정은 브리핑과 같다(종일·WB 할 일 일정 빼기, 12/7 결정)
 */

/** 진행 중인 일정이 없을 때, 녹음 시작 앞뒤로 이만큼 안에 시작하는 일정도 그 회의로 본다(경계 포함) */
const val MEETING_WINDOW_MIN = 15L

/** 서버가 제목 없는 일정에 붙이는 이름 — 이것으로는 녹음 제목을 바꾸지 않는다(처음 이름이 더 알아보기 쉬움) */
private const val UNTITLED_EVENT = "(제목 없음)"

private fun instantOf(iso: String): Instant? = runCatching { OffsetDateTime.parse(iso).toInstant() }.getOrNull()

/**
 * 시각 at에 녹음하는 회의 후보: ① 진행 중(시작 ≤ at < 끝)인 일정들 → 없으면 ② at 앞뒤 15분 안에 시작하는 일정들. 시작 시각순.
 * 하나면 그 일정, 둘 이상이면 사용자가 고른다
 */
fun meetingCandidates(events: List<CalEvent>, at: Instant): List<CalEvent> {
    val meetings = events.filter(::isMeeting).sortedBy { instantOf(it.start) }
    val live = meetings.filter { !instantOf(it.start)!!.isAfter(at) && instantOf(it.end)!!.isAfter(at) }
    if (live.isNotEmpty()) return live
    return meetings.filter { Duration.between(at, instantOf(it.start)!!).abs() <= Duration.ofMinutes(MEETING_WINDOW_MIN) }
}

/** 녹음 화면에서 일정으로 채우는 셋(기기 메타의 제목·참석자·프로젝트) */
data class RecDraft(val title: String, val attendees: List<String>, val project: ChosenProject?)

/** 일정에서 채운 것 — [빼기]가 이것만 되돌린다. title = 일정 제목(채운 값 그대로) */
data class MeetingUse(
    val eventId: String,
    val title: String,
    val start: String,
    val end: String,
    val titleSet: Boolean,
    val added: List<String>,
    val project: ChosenProject?,
)

/** 녹음 하나의 일정 상태(기기 메타 meeting): 아직 안 정함(고르는 중·맞는 일정 없음) · 안 씀 · 씀 */
sealed interface MeetingState {
    data object None : MeetingState
    data object Off : MeetingState
    data class Used(val use: MeetingUse) : MeetingState
}

/**
 * 일정 e로 채운다. 제목은 아직 처음 이름(defaultTitle)일 때만, 참석자는 명단에 없는 이름만 더하고(명단 상한까지),
 * 프로젝트는 아직 안 골랐을 때만 project(브리핑 짐작)로. 사용자가 이미 정한 것은 건드리지 않는다
 */
fun fillMeeting(draft: RecDraft, e: CalEvent, defaultTitle: String, project: ChosenProject?): Pair<RecDraft, MeetingUse> {
    val eventTitle = e.title.trim().take(MAX_TITLE)
    val titleSet = draft.title == defaultTitle && eventTitle.isNotEmpty() && eventTitle != UNTITLED_EVENT
    val room = (MAX_ATTENDEES - draft.attendees.size).coerceAtLeast(0)
    val added = e.attendees.map { it.trim() }.filter { it.isNotEmpty() && it !in draft.attendees }.distinct().take(room)
    val chosen = project?.takeIf { draft.project == null }
    val filled = RecDraft(
        title = if (titleSet) eventTitle else draft.title,
        attendees = draft.attendees + added,
        project = draft.project ?: chosen,
    )
    return filled to MeetingUse(e.id, eventTitle, e.start, e.end, titleSet, added, chosen)
}

/** [빼기]: 일정에서 채운 것만 되돌린다. 그 뒤 사용자가 고친 제목·다른 프로젝트는 그대로, 일정에서 더한 이름만 뺀다 */
fun undoMeeting(draft: RecDraft, use: MeetingUse, defaultTitle: String): RecDraft = RecDraft(
    title = if (use.titleSet && draft.title == use.title) defaultTitle else draft.title,
    attendees = draft.attendees.filterNot { it in use.added },
    project = if (use.project != null && draft.project?.id == use.project.id) null else draft.project,
)

/** '10:00–11:00' */
fun meetingRange(start: String, end: String): String {
    val (s, e) = eventTimes(CalEvent(id = "", title = "", start = start, end = end, allDay = false))
    return if (e != null) "$s–$e" else s
}

/** 채운 것 한 줄: '제목·참석자 2명·프로젝트'. 채운 것이 없으면 '바꾼 것 없음' */
fun meetingFilled(use: MeetingUse): String =
    listOfNotNull(
        "제목".takeIf { use.titleSet },
        "참석자 ${use.added.size}명".takeIf { use.added.isNotEmpty() },
        "프로젝트".takeIf { use.project != null },
    ).joinToString("·").ifEmpty { "바꾼 것 없음" }
