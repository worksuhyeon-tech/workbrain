package com.workbrain.app.tasks

import android.content.Context
import android.util.Log
import com.workbrain.app.data.Place
import com.workbrain.app.data.PlaceType
import com.workbrain.app.data.Server
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * 회의 전 브리핑 상태(DEC-114, Design §3.22): 같은 제목 회의 → 프로젝트 기억(서버 0046), 프로젝트별 승인 회의록 결정·안 정한 것(5분 기억),
 * 오늘 닫은 브리핑과 회의 뒤 비서가 이미 물은 회의(DEC-115 ③, 이 기기에만 — 그날 그 회의 일이라 다른 기기와 맞출 일이 아님)
 */
object BriefStore {
    /** 프로젝트 하나의 승인 회의록 읽기 */
    sealed interface Notes {
        data object Loading : Notes
        data class Ok(val list: List<ApprovedNotes>, val at: Long) : Notes
        data object Fail : Notes
    }

    /** memory null = 아직 못 읽음(짐작은 기억 없이 한다) */
    data class State(
        val memory: Map<String, BriefMemory>? = null,
        val notes: Map<String, Notes> = emptyMap(),
        val closed: Set<String> = emptySet(),
        val asked: Set<String> = emptySet(),
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** 기억을 다시 읽는다(오늘 탭을 읽을 때 함께). 회의록은 기억을 버려 다음에 다시 읽게 한다. 못 읽으면 그대로 둔다 */
    fun refreshLater(force: Boolean) {
        if (force) _state.update { it.copy(notes = emptyMap()) }
        scope.launch {
            runCatching { Server.briefMemory() }
                .onSuccess { m -> _state.update { it.copy(memory = m) } }
                .onFailure { Log.w(TAG, "brief memory load failed", it) }
        }
    }

    /**
     * 같은 제목 회의에 기억한다(place null = 브리핑 안 보기). 화면은 바로 바뀌고, 저장하지 못하면 되돌린 뒤 false
     */
    suspend fun remember(title: String, place: Place?): Boolean {
        val hash = briefTitleHash(title)
        val memory = BriefMemory(place?.takeIf { it.type == PlaceType.PROJECT }?.id, place?.takeIf { it.type == PlaceType.AREA }?.id)
        val before = _state.value.memory
        _state.update { it.copy(memory = it.memory.orEmpty() + (hash to memory)) }
        return runCatching { Server.saveBriefMemory(hash, memory) }
            .onFailure { e -> Log.w(TAG, "brief memory save failed", e); _state.update { it.copy(memory = before) } }
            .isSuccess
    }

    /** 이 프로젝트의 승인 회의록을 읽는다(5분 안에 읽었으면 그대로). recordIds = 그 프로젝트에 이어진 기록 */
    fun loadNotes(projectId: String, recordIds: List<String>) {
        val now = System.currentTimeMillis()
        when (val cur = _state.value.notes[projectId]) {
            Notes.Loading -> return
            is Notes.Ok -> if (now - cur.at < EVENTS_TTL_MS) return
            else -> Unit
        }
        _state.update { it.copy(notes = it.notes + (projectId to Notes.Loading)) }
        scope.launch {
            val r = runCatching { Server.approvedNotes(recordIds) }
                .onFailure { Log.w(TAG, "brief notes load failed", it) }
            _state.update { s -> s.copy(notes = s.notes + (projectId to r.fold({ Notes.Ok(it, System.currentTimeMillis()) }, { Notes.Fail }))) }
        }
    }

    // ── 오늘 닫은 브리핑·회의 뒤 물은 회의(일정 번호 + 날짜). 다른 날 것은 읽을 때 버린다 ──

    fun loadClosed(context: Context, today: LocalDate) {
        fun todayOnly(key: String) = prefs(context).getStringSet(key, emptySet()).orEmpty().filter { it.startsWith("$today|") }.toSet()
        val closed = todayOnly(CLOSED)
        val asked = todayOnly(ASKED)
        prefs(context).edit().putStringSet(CLOSED, closed).putStringSet(ASKED, asked).apply()
        _state.update { it.copy(closed = closed, asked = asked) }
    }

    fun close(context: Context, eventId: String, today: LocalDate) {
        val next = _state.value.closed + briefClosedKey(eventId, today)
        prefs(context).edit().putStringSet(CLOSED, next).apply()
        _state.update { it.copy(closed = next) }
    }

    /** 회의 뒤 묻기를 열었으면 그 회의는 다시 묻지 않는다(닫아도 — 다음 회의나 30일 때 다시) */
    fun markAsked(context: Context, eventId: String, today: LocalDate) {
        val next = _state.value.asked + briefClosedKey(eventId, today)
        prefs(context).edit().putStringSet(ASKED, next).apply()
        _state.update { it.copy(asked = next) }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private const val PREFS = "meeting_brief"
    private const val CLOSED = "closed"
    private const val ASKED = "after_asked"
    private const val TAG = "WbBrief"
}

/** 닫은 브리핑 열쇠: 날짜 + 일정 번호(반복 회의는 회차마다 번호가 달라 그날 그 회의만 닫힌다) */
fun briefClosedKey(eventId: String, day: LocalDate): String = "$day|$eventId"
