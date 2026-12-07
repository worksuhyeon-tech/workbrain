package com.workbrain.app.record

import android.content.Context
import android.util.Log
import com.workbrain.app.data.Para
import com.workbrain.app.data.PlaceType
import com.workbrain.app.data.Server
import com.workbrain.app.tasks.BriefStore
import com.workbrain.app.tasks.CalEvent
import com.workbrain.app.tasks.CalendarStatus
import com.workbrain.app.tasks.CalendarStore
import com.workbrain.app.tasks.briefLink
import com.workbrain.app.tasks.place
import com.workbrain.app.ui.SEOUL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * 녹음↔회의 일정 잇기 실행(FR-24b, Design §3.17): 일정 읽기 · 프로젝트 짐작(브리핑과 같게) · 기기 메타에 채우기.
 * 녹음 서비스가 시작할 때 부르고(화면을 바로 닫아도 끝나게 앱 범위에서 돈다), 녹음 화면이 고르기·[빼기]·[다시 쓰기]를 부른다.
 * 캘린더가 연결 안 됨·끊김·못 읽음이면 조용히 아무것도 하지 않는다(녹음은 그대로, 알림·오류 문구 없음)
 */
object RecordingMeeting {
    /** 대기 중 화면에서 다음 녹음에 정한 것: 여럿 가운데 고른 일정, 또는 [빼기]·[안 쓰기]. 앱이 떠 있는 동안만 기억한다 */
    sealed interface Next {
        data class Pick(val eventId: String) : Next
        data object Off : Next
    }

    private val _next = MutableStateFlow<Next?>(null)
    val next: StateFlow<Next?> = _next

    fun setNext(choice: Next?) {
        _next.value = choice
    }

    /** 기기 메타를 바꿀 때마다 올라간다 — 녹음 화면이 참석자·프로젝트·일정 칸을 다시 읽는다 */
    private val _changed = MutableStateFlow(0)
    val changed: StateFlow<Int> = _changed

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** 시각 at 무렵 일정(녹음용 — 참석자 이름 포함, 5분 기억). 연결 안 됨·못 읽음이면 빈 목록 */
    suspend fun eventsAround(at: Instant): List<CalEvent> {
        if (CalendarStore.state.value.status == null) CalendarStore.refresh()
        if (CalendarStore.state.value.status != CalendarStatus.ON) return emptyList()
        // 앞뒤 15분이 자정을 넘으면 이틀을 읽는다(진행 중인 일정은 Google이 시작이 범위 앞이어도 준다)
        val window = Duration.ofMinutes(MEETING_WINDOW_MIN)
        val from = at.minus(window).atZone(SEOUL).toLocalDate()
        val to = at.plus(window).atZone(SEOUL).toLocalDate()
        return quietly("events") { CalendarStore.events(from, ChronoUnit.DAYS.between(from, to).toInt() + 1, force = false, forRecord = true) }
            .orEmpty()
    }

    /**
     * 녹음을 시작했을 때(서비스): 시작 시각으로 다시 골라 채운다. 대기 중에 정한 것을 이 녹음에 쓰고 비운다.
     * 대기 중에 [빼기]했으면 '안 씀'을 바로 적는다 — 일정을 읽는 사이 녹음 화면이 하나뿐인 일정으로 먼저 채우지 않게
     */
    fun onStarted(context: Context, sessionId: String) {
        val choice = _next.value
        _next.value = null
        val app = context.applicationContext
        if (choice == Next.Off) {
            RecordingStore.changeMeeting(RecordingStore.dir(app, sessionId)) { draft, state -> if (state == MeetingState.None) draft to MeetingState.Off else null }
        } else {
            scope.launch { match(app, sessionId, choice as? Next.Pick) }
        }
        _changed.update { it + 1 }
    }

    /** 여럿 가운데 고르기(녹음 중) — 그때 채운다. 이미 채웠거나 안 쓰기로 했으면 그대로 */
    fun pick(context: Context, sessionId: String, e: CalEvent) {
        val app = context.applicationContext
        scope.launch { fill(RecordingStore.dir(app, sessionId), e) }
    }

    /** [빼기]·[안 쓰기]: 일정에서 채운 것만 되돌리고 이 녹음에는 일정을 쓰지 않는다 */
    fun off(context: Context, sessionId: String) {
        val dir = RecordingStore.dir(context, sessionId)
        val default = RecordingStore.startedAt(dir)?.let(RecordingStore::defaultTitle) ?: return
        RecordingStore.changeMeeting(dir) { draft, state ->
            val back = (state as? MeetingState.Used)?.let { undoMeeting(draft, it.use, default) } ?: draft
            back to MeetingState.Off
        }
        _changed.update { it + 1 }
    }

    /** [캘린더 일정 다시 쓰기]: 안 쓰기를 풀고 다시 고른다(하나면 채우고, 여럿이면 화면이 고르기를 띄움) */
    fun reuse(context: Context, sessionId: String) {
        val app = context.applicationContext
        RecordingStore.changeMeeting(RecordingStore.dir(app, sessionId)) { draft, state ->
            if (state == MeetingState.Off) draft to MeetingState.None else null
        }
        _changed.update { it + 1 }
        scope.launch { match(app, sessionId, null) }
    }

    /** 시작 시각 후보로 채운다: 대기 중에 고른 일정이 후보에 있으면 그것, 하나뿐이면 그것, 여럿이면 화면에서 고른다 */
    private suspend fun match(context: Context, sessionId: String, choice: Next.Pick?) {
        val dir = RecordingStore.dir(context, sessionId)
        val started = RecordingStore.startedAt(dir)?.let(Instant::ofEpochMilli) ?: return
        val candidates = meetingCandidates(eventsAround(started), started)
        val picked = choice?.let { p -> candidates.firstOrNull { it.id == p.eventId } }
        when {
            picked != null -> fill(dir, picked)
            candidates.size == 1 -> fill(dir, candidates.single())
            else -> Unit // 없으면 그대로, 여럿이면 녹음 화면에서 고른다
        }
    }

    /** 일정 e로 채운다. 아직 안 정한 녹음만(먼저 채웠거나 안 쓰기로 했으면 그대로 — 서비스와 화면이 같이 불러도 한 번) */
    private suspend fun fill(dir: File, e: CalEvent) {
        val default = RecordingStore.startedAt(dir)?.let(RecordingStore::defaultTitle) ?: return
        val project = projectOf(e)
        RecordingStore.changeMeeting(dir) { draft, state ->
            if (state != MeetingState.None) null
            else fillMeeting(draft, e, default, project).let { (filled, use) -> filled to MeetingState.Used(use) }
        }
        _changed.update { it + 1 }
    }

    /**
     * 브리핑과 같은 짐작(같은 제목에 고른 기억 → 같은 제목 지난 기록의 프로젝트 → 제목에 프로젝트 이름, 12/7 결정)으로 고른 프로젝트.
     * 녹음은 프로젝트에만 이어지므로 반복실행·브리핑 안 보기·못 찾음·못 읽음이면 null
     */
    private suspend fun projectOf(e: CalEvent): ChosenProject? = quietly("project") {
        coroutineScope {
            val memory = async { BriefStore.state.value.memory ?: Server.briefMemory() }
            val places = async { Para.places() }
            val records = async { Para.recordLinks() }
            briefLink(e.title, memory.await(), places.await(), records.await()).place
                ?.takeIf { it.type == PlaceType.PROJECT }
                ?.let { ChosenProject(it.id, it.name) }
        }
    }

    /** 보조 기능이라 실패하면 로그만 남기고 null(취소는 그대로 넘긴다) */
    private suspend fun <T> quietly(what: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "recording meeting $what failed", e)
        null
    }

    private const val TAG = "WbRecMeeting"
}
