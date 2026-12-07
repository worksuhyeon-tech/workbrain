package com.workbrain.app.tasks

import com.workbrain.app.data.Place
import com.workbrain.app.data.TaskRow
import com.workbrain.app.ui.SEOUL
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit

/*
 * 회의 때 다시(보류) 규칙(DEC-115, Design §3.23) — 화면 없이 시험한다(HoldRulesTest).
 * 회의가 다시 잡혀야 정할 수 있는 일은 날짜 대신 '그 곳 회의 때 다시 꺼내기'로 정한다. 보류하면 기한이 없어
 * 오늘 탭·다음 7일에서 저절로 빠지고, 그 곳 회의 브리핑의 '정할 것'·회의가 끝난 뒤 비서·30일 지남에서 다시 나온다.
 */

/** 회의가 없어도 이만큼 지나면 '다시 정할 일'에 한 번 다시 넣는다(안전망, 12/7 결정 ①) */
const val HOLD_RECHECK_DAYS = 30L

/** 비서 [회의 때 다시] 칩이 보이는 때: 그 할 일에 곳(프로젝트·반복실행)이 있고 하위·반복이 아닐 때(서버 0047도 같은 조건) */
fun canHold(t: TaskRow): Boolean = !t.isSubtask && t.repeatRule == null && (t.projectId != null || t.areaId != null)

fun heldInstant(t: TaskRow): Instant? = t.heldAt?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }

fun heldDay(t: TaskRow): LocalDate? = heldInstant(t)?.atZone(SEOUL)?.toLocalDate()

/** '12/7부터' */
fun holdSince(t: TaskRow): String? = heldDay(t)?.let { "${it.monthValue}/${it.dayOfMonth}부터" }

/** 보류한 지 며칠(보류가 아니면 null) */
fun heldDays(t: TaskRow, today: LocalDate): Long? = heldDay(t)?.let { ChronoUnit.DAYS.between(it, today) }

/** 30일 동안 회의에서 다루지 못한 보류(상위만 — 하위는 상위 카드에서) */
fun holdStale(t: TaskRow, today: LocalDate): Boolean =
    !t.done && !t.isSubtask && (heldDays(t, today) ?: -1) >= HOLD_RECHECK_DAYS

/** 그 곳에 보류한 열린 상위 할 일, 오래 보류한 것부터 */
fun heldIn(tasks: List<TaskRow>, place: Place): List<TaskRow> =
    tasks.filter { it.held && !it.done && !it.isSubtask && (it.projectId == place.id || it.areaId == place.id) }
        .sortedBy { heldInstant(it) ?: Instant.MAX }

/** 회의가 끝난 뒤 비서가 물을 것: 그 회의와 회의 시작 전에 보류한 일 */
data class AfterMeeting(val event: CalEvent, val place: Place, val tasks: List<TaskRow>)

private fun at(iso: String): Instant? = runCatching { OffsetDateTime.parse(iso).toInstant() }.getOrNull()

/**
 * 회의 뒤 묻기(12/7 결정 ③): 오늘 끝난 회의 가운데 이어진 곳(기억·짐작)에 그 회의 시작 전에 보류한 일이 있는 것 — 가장 최근에 끝난 회의 하나.
 * placeOf = 브리핑 잇기 결과(못 찾음·브리핑 안 함이면 null). asked = 이미 물은 회의(이 기기, 날짜 + 일정 번호 — 닫아도 다시 안 물음)
 */
fun afterMeeting(events: List<CalEvent>, placeOf: (CalEvent) -> Place?, tasks: List<TaskRow>, now: Instant, asked: (CalEvent) -> Boolean): AfterMeeting? =
    events.filter { isMeeting(it) && at(it.end)?.isAfter(now) == false && !asked(it) }
        .sortedByDescending { at(it.end) }
        .firstNotNullOfOrNull { e ->
            val place = placeOf(e) ?: return@firstNotNullOfOrNull null
            val start = at(e.start) ?: return@firstNotNullOfOrNull null
            heldIn(tasks, place).filter { heldInstant(it)?.isBefore(start) == true }
                .takeIf { it.isNotEmpty() }?.let { AfterMeeting(e, place, it) }
        }
