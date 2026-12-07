package com.workbrain.app.tasks

import com.workbrain.app.data.LinkedRecord
import com.workbrain.app.data.Place
import com.workbrain.app.data.TaskRow
import com.workbrain.app.ui.SEOUL
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale

/*
 * 회의 전 브리핑 규칙(DEC-114, Design §3.22, 목업 workbrain-meeting-brief-android.html). AI를 쓰지 않는다(0원).
 * 오늘 캘린더 일정이 어느 프로젝트 회의인지 짐작하고, 그 프로젝트의 내 할 일·물어볼 것·정할 것·지난 결정을 모은다.
 * 일정은 지금처럼 함수 calendar가 읽어 주고 저장하지 않는다. 고른 프로젝트 기억은 제목의 해시만 서버에 둔다(0046)
 */

/** 자동 카드가 뜨는 때: 시작 60분 전부터 끝날 때까지 */
const val BRIEF_LEAD_MIN = 60L

/** 지난 결정을 모으는 회의록 수(그 프로젝트에 이어진 기록의 승인한 회의록, 최근 것부터) */
const val BRIEF_DECISION_MEETINGS = 3

/** 제목 다듬기: 앞뒤 공백 없애기 · 여러 칸 공백을 한 칸으로 · 소문자. 같은 제목 회의를 알아보는 열쇠 */
fun briefTitleKey(title: String): String = title.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)

/** 서버에 보내는 것은 다듬은 제목의 SHA-256(16진수 64자)뿐 — 일정 제목은 서버에 남기지 않는다(Design §3.16) */
fun briefTitleHash(title: String): String =
    MessageDigest.getInstance("SHA-256").digest(briefTitleKey(title).toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

/** 같은 제목 회의에 기억한 것. 둘 다 null = '프로젝트 회의가 아니에요 · 브리핑 안 보기' */
data class BriefMemory(val projectId: String?, val areaId: String?) {
    val none: Boolean get() = projectId == null && areaId == null
}

/** 일정 ↔ 프로젝트 잇기 결과 */
sealed interface BriefLink {
    /** 사용자가 고른(기억한) 곳 */
    data class Kept(val place: Place) : BriefLink
    /** 짐작한 곳. 확인 상자 없이 바로 쓰고, 틀리면 프로젝트 칩을 눌러 고른다(→ Kept) */
    data class Guess(val place: Place) : BriefLink
    /** 브리핑 안 보기로 기억함 */
    data object Off : BriefLink
    /** 못 찾음 — 한 줄로 [고르기]·[안 보기] */
    data object Unknown : BriefLink
}

val BriefLink.place: Place? get() = when (this) {
    is BriefLink.Kept -> place
    is BriefLink.Guess -> place
    else -> null
}

private fun monthDay(iso: String?): String? = iso?.let {
    runCatching { OffsetDateTime.parse(it).atZoneSameInstant(SEOUL).toLocalDate() }.getOrNull()
        ?: runCatching { LocalDate.parse(it.take(10)) }.getOrNull()
}?.let { "${it.monthValue}/${it.dayOfMonth}" }

/**
 * 짐작 순서: ① 기억한 것(같은 제목에 고른 곳·브리핑 안 함) → ② 같은 제목 지난 기록이 이어진 프로젝트(가장 최근 기록)
 * → ③ 일정 제목에 프로젝트·반복실행 이름이 통째로 들어 있음(가장 긴 이름, 같은 길이가 둘 이상이면 못 정함) → 못 찾음.
 * places = 보관되지 않은 프로젝트·반복실행. 기억한 곳이 보관·삭제됐으면 기억이 없는 것처럼 다시 짐작한다
 */
fun briefLink(title: String, memory: Map<String, BriefMemory>, places: List<Place>, records: List<LinkedRecord>): BriefLink {
    memory[briefTitleHash(title)]?.let { m ->
        if (m.none) return BriefLink.Off
        places.firstOrNull { it.id == (m.projectId ?: m.areaId) }?.let { return BriefLink.Kept(it) }
    }
    val key = briefTitleKey(title)
    records.filter { briefTitleKey(it.title) == key }.sortedByDescending { it.at.orEmpty() }.forEach { r ->
        places.firstOrNull { it.id == r.projectId }?.let { return BriefLink.Guess(it) }
    }
    val named = places.filter { p -> briefTitleKey(p.name).let { it.length >= 2 && key.contains(it) } }
    val longest = named.maxOfOrNull { briefTitleKey(it.name).length } ?: return BriefLink.Unknown
    val top = named.filter { briefTitleKey(it.name).length == longest }
    return if (top.size == 1) BriefLink.Guess(top[0]) else BriefLink.Unknown
}

private fun instantOf(iso: String): Instant? = runCatching { OffsetDateTime.parse(iso).toInstant() }.getOrNull()

/** 회의로 보는 일정: 시각이 있는 일정(종일 빼기). WB가 넣은 일정(할 일)은 서버가 이미 뺀다 */
fun isMeeting(e: CalEvent): Boolean = !e.allDay && instantOf(e.start) != null && instantOf(e.end) != null

/**
 * 자동 카드 후보 순서: 진행 중인 회의(먼저 시작한 것부터) → 60분 안에 시작하는 회의(가까운 것부터).
 * 끝난 회의·60분보다 뒤에 시작하는 회의는 뺀다. 화면은 이 순서에서 닫지 않았고·브리핑 안 함이 아니고·보여 줄 게 있는 첫 회의 하나만 올린다
 */
fun briefCandidates(events: List<CalEvent>, now: Instant): List<CalEvent> {
    val meetings = events.filter(::isMeeting)
    val live = meetings.filter { !instantOf(it.start)!!.isAfter(now) && instantOf(it.end)!!.isAfter(now) }.sortedBy { instantOf(it.start) }
    val soon = meetings.filter { instantOf(it.start)!!.isAfter(now) && Duration.between(now, instantOf(it.start)).toMinutes() < BRIEF_LEAD_MIN }
        .sortedBy { instantOf(it.start) }
    return live + soon
}

/** 카드 머리 위 작은 줄. live = 빨간 점 */
data class BriefWhen(val label: String, val live: Boolean)

/**
 * '회의 전 브리핑 · 40분 뒤 시작' · '회의 전 브리핑 · 지금 회의 중 · 35분 남음' · '회의 전 브리핑 · 오늘 오후 3:00'.
 * 끝난 회의(일정 줄을 눌러 연 서랍)는 '회의 브리핑 · 끝난 회의'
 */
fun briefWhen(e: CalEvent, now: Instant): BriefWhen {
    val start = instantOf(e.start) ?: return BriefWhen("회의 전 브리핑", false)
    val end = instantOf(e.end) ?: start
    return when {
        !end.isAfter(now) -> BriefWhen("회의 브리핑 · 끝난 회의", false)
        !start.isAfter(now) -> BriefWhen("회의 전 브리핑 · 지금 회의 중 · ${minutesCeil(now, end)}분 남음", true)
        Duration.between(now, start).toMinutes() < BRIEF_LEAD_MIN -> BriefWhen("회의 전 브리핑 · ${minutesCeil(now, start)}분 뒤 시작", false)
        else -> BriefWhen("회의 전 브리핑 · 오늘 ${ampmOf(e.start)}", false)
    }
}

/** 시작 시각 '오후 3:00'(못 찾은 회의 한 줄) */
fun briefStart(e: CalEvent): String = ampmOf(e.start)

private fun minutesCeil(from: Instant, to: Instant): Long = (ChronoUnit.SECONDS.between(from, to) + 59) / 60

private fun ampmOf(iso: String): String = runCatching {
    val t = OffsetDateTime.parse(iso).atZoneSameInstant(SEOUL)
    "${if (t.hour < 12) "오전" else "오후"} ${(t.hour % 12).let { if (it == 0) 12 else it }}:%02d".format(t.minute)
}.getOrDefault("")

/** 제목 아래 줄: '10:00–11:00 · 7층 소회의실' */
fun briefRange(e: CalEvent): String {
    val (start, end) = eventTimes(e)
    val range = if (end != null) "$start–$end" else start
    return e.location?.let { "$range · $it" } ?: range
}

// ── 내용 ──

enum class BriefDueKind { LATE, TODAY, NORMAL, NONE }

/** 기한 칩. text = 서랍('11/28 · 4일 지남'), short = 카드 한 줄 끝('4일 지남'·'오늘', 그 밖엔 없음) */
data class BriefDue(val kind: BriefDueKind, val text: String, val short: String?)

fun briefDue(t: TaskRow, today: LocalDate): BriefDue {
    val d = dueDay(t) ?: return BriefDue(BriefDueKind.NONE, "기한 없음", null)
    val md = "${d.monthValue}/${d.dayOfMonth}"
    return when {
        d.isBefore(today) -> ChronoUnit.DAYS.between(d, today).let { BriefDue(BriefDueKind.LATE, "$md · ${it}일 지남", "${it}일 지남") }
        d == today -> BriefDue(BriefDueKind.TODAY, "오늘", "오늘")
        else -> BriefDue(BriefDueKind.NORMAL, md, null)
    }
}

/** 회의록 한 줄(정할 것·지난 결정)과 그 출처 기록 */
data class BriefNote(val text: String, val recordId: String, val recordTitle: String, val source: String)

/** 승인한 회의록 하나에서 꺼낸 것(서버 meeting_version 승인본) */
data class ApprovedNotes(val recordId: String, val decisions: List<String>, val openQuestions: List<String>)

/**
 * 모은 내용. held = 회의 때 다시로 보류한 일(DEC-115) — '정할 것'에 회의록의 안 정한 것(open)보다 먼저.
 * 보류한 일은 내가 할 일·물어볼 것에서 빠져 겹치지 않는다
 */
data class BriefContent(val mine: List<TaskRow>, val ask: List<TaskRow>, val open: List<BriefNote>, val dec: List<BriefNote>, val held: List<TaskRow> = emptyList()) {
    val empty: Boolean get() = mine.isEmpty() && ask.isEmpty() && held.isEmpty() && open.isEmpty() && dec.isEmpty()
    /** '정할 것' 칸 개수 = 보류 + 안 정한 것 */
    val decideCount: Int get() = held.size + open.size
}

/** 기한 지남(오래된 것부터) → 오늘 → 가까운 기한 → 기한 없음. 같은 날이면 우선순위(높음 먼저) */
private val byDue = compareBy<TaskRow>({ dueDay(it) == null }, { dueDay(it) }, { it.priority ?: 2 })

/** 그곳 할 일 나누기: 내가 할 일 · 물어볼 것 · 보류(정할 것) */
data class BriefTasks(val mine: List<TaskRow>, val ask: List<TaskRow>, val held: List<TaskRow>)

/**
 * 그곳의 열린 상위 할 일: 내가 할 일(남이 맡은 것 빼고)과 물어볼 것(남이 맡은 일 = 팔로업), 보류한 일(오래 보류한 것부터, DEC-115).
 * 하위 할 일은 상위 줄 아래에서 보므로 빼고, 끝낸 것도 뺀다. 보류한 일은 앞 두 칸에 넣지 않는다
 */
fun briefTasks(tasks: List<TaskRow>, place: Place): BriefTasks {
    val open = tasks.filter { !it.done && !it.isSubtask && !it.held && (it.projectId == place.id || it.areaId == place.id) }
    return BriefTasks(open.filter { it.ownerKind != "other" }.sortedWith(byDue), open.filter { it.ownerKind == "other" }.sortedWith(byDue), heldIn(tasks, place))
}

/**
 * 회의록에서: 이번에 정할 것 = 가장 최근 승인 회의록의 '안 정한 것'(더 오래된 것은 그 뒤 회의에서 정했을 수 있어 뺀다),
 * 지난 결정 = 최근 승인 회의록 BRIEF_DECISION_MEETINGS개의 결정, 최근 회의부터. records = 그 프로젝트에 이어진 기록(최근 회의부터)
 */
fun briefNotes(records: List<LinkedRecord>, approved: List<ApprovedNotes>): Pair<List<BriefNote>, List<BriefNote>> {
    val byRecord = approved.associateBy { it.recordId }
    val meetings = records.sortedByDescending { it.at.orEmpty() }.mapNotNull { r -> byRecord[r.recordId]?.let { r to it } }
    fun note(r: LinkedRecord, text: String) =
        BriefNote(text, r.recordId, r.title, listOfNotNull(monthDay(r.at), r.title).joinToString(" "))
    val open = meetings.firstOrNull()?.let { (r, n) -> n.openQuestions.map { note(r, it) } }.orEmpty()
    val dec = meetings.take(BRIEF_DECISION_MEETINGS).flatMap { (r, n) -> n.decisions.map { note(r, it) } }
    return open to dec
}
