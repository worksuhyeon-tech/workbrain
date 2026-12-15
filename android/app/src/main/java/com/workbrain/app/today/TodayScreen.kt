package com.workbrain.app.today

import com.workbrain.app.reminders.ReminderSync
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.workbrain.app.data.Budget
import com.workbrain.app.data.InboxRow
import com.workbrain.app.data.Para
import com.workbrain.app.data.ParaData
import com.workbrain.app.data.Place
import com.workbrain.app.data.PlaceType
import com.workbrain.app.data.Server
import com.workbrain.app.data.TaskEdit
import com.workbrain.app.data.toEdit
import com.workbrain.app.data.TaskRow
import com.workbrain.app.data.PlanKind
import com.workbrain.app.data.TaskSource
import com.workbrain.app.data.usedNamesOf
import com.workbrain.app.projects.DragAutoScroll
import com.workbrain.app.projects.DragGhost
import com.workbrain.app.projects.DragItem
import com.workbrain.app.projects.DropAction
import com.workbrain.app.projects.MoveTargetsPanel
import com.workbrain.app.projects.OriginRef
import com.workbrain.app.projects.ParaDragState
import com.workbrain.app.projects.dragSource
import com.workbrain.app.record.RecordingSession
import com.workbrain.app.record.RecordingStore
import com.workbrain.app.record.UploadManager
import com.workbrain.app.record.UploadProgress
import com.workbrain.app.review.Snooze
import com.workbrain.app.tasks.CalendarDeleteAskHost
import com.workbrain.app.tasks.CalendarIntent
import com.workbrain.app.tasks.CalendarStore
import com.workbrain.app.tasks.DELETE_EVENTS_TAIL
import com.workbrain.app.tasks.TodayEventsCard
import com.workbrain.app.tasks.BriefPickRow
import com.workbrain.app.tasks.BriefPickSheet
import com.workbrain.app.tasks.BriefSheet
import com.workbrain.app.tasks.BriefStore
import com.workbrain.app.tasks.CalEvent
import com.workbrain.app.tasks.MeetingBriefCard
import com.workbrain.app.tasks.place
import com.workbrain.app.tasks.rememberMeetingBrief
import com.workbrain.app.tasks.rememberNow
import com.workbrain.app.tasks.rememberTodayEvents
import com.workbrain.app.tasks.calendarFieldOf
import com.workbrain.app.tasks.deleteTaskWithEvents
import com.workbrain.app.tasks.rememberCalendarDeleteAsk
import com.workbrain.app.tasks.QUICK_DOCK_SPACE
import com.workbrain.app.tasks.QuickAddDock
import com.workbrain.app.tasks.QuickAddMemory
import com.workbrain.app.tasks.RecipientsSheet
import com.workbrain.app.tasks.MoveTargetSheet
import com.workbrain.app.tasks.SelectionBar
import com.workbrain.app.tasks.SelectionHeader
import com.workbrain.app.tasks.TaskDeletes
import com.workbrain.app.search.SearchButton
import com.workbrain.app.tasks.TaskListMenu
import com.workbrain.app.tasks.TaskSelection
import com.workbrain.app.tasks.deletedText
import com.workbrain.app.tasks.moveTasks
import com.workbrain.app.tasks.moveTasksBack
import com.workbrain.app.tasks.movedManyText
import com.workbrain.app.tasks.rememberTaskComparator
import com.workbrain.app.tasks.rememberTaskSelection
import com.workbrain.app.tasks.TaskEditSheet
import com.workbrain.app.tasks.quickAddedText
import com.workbrain.app.tasks.quickDueLabel
import com.workbrain.app.tasks.SubtaskRows
import com.workbrain.app.tasks.TaskLine
import com.workbrain.app.tasks.parseSubtask
import com.workbrain.app.tasks.rememberOpenSubtasks
import com.workbrain.app.tasks.subCountOf
import com.workbrain.app.tasks.UNSAVED_TEXT
import com.workbrain.app.tasks.doneInstant
import com.workbrain.app.tasks.dueDay
import com.workbrain.app.tasks.isLate
import com.workbrain.app.tasks.movedText
import com.workbrain.app.tasks.repeatDoneNote
import com.workbrain.app.ui.ControlShape
import com.workbrain.app.ui.AnnounceHost
import com.workbrain.app.ui.Banner
import com.workbrain.app.ui.CONFLICT_TEXT
import com.workbrain.app.ui.HandAccent
import com.workbrain.app.ui.MockCard
import com.workbrain.app.ui.Note
import com.workbrain.app.ui.PageHeader
import com.workbrain.app.ui.SEOUL
import com.workbrain.app.ui.SmallButton
import com.workbrain.app.ui.Tone
import com.workbrain.app.ui.Wb
import com.workbrain.app.ui.WbChip
import com.workbrain.app.ui.WbIcons
import com.workbrain.app.ui.isWideWindow
import com.workbrain.app.ui.rememberAnnouncer
import com.workbrain.app.ui.saveFailText
import com.workbrain.app.decide.DECIDE_BATCH
import com.workbrain.app.decide.DecideSheet
import com.workbrain.app.decide.FocusController
import com.workbrain.app.decide.SecretaryBanner
import com.workbrain.app.decide.afterMeetingText
import com.workbrain.app.decide.decideBannerText
import com.workbrain.app.decide.decideQueue
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 오늘 화면에서 다른 탭으로 가는 길(목업 링크: 모든 할 일 · 기록 · 검토함 · 프로젝트 · 설정) */
class TodayNav(
    val openRecord: (recordId: String, title: String) -> Unit,
    val openReview: () -> Unit,
    val openRecords: () -> Unit,
    /** 프로젝트 탭에서 이 열쇠를 연다('all' = 모든 할 일, 'p:ID' = 프로젝트) */
    val openProjects: (String?) -> Unit,
    val openMore: () -> Unit,
    /** 더보기의 업무계획을 그 종류로 바로 연다(화요일 카드, FR-33) */
    val openWorkPlan: (PlanKind) -> Unit,
    /** 검색 화면(FR-13, 오른쪽 위 🔍) */
    val openSearch: () -> Unit,
)

private val HEAD_DATE = DateTimeFormatter.ofPattern("yyyy년 M월 d일 EEEE", Locale.KOREA)

/** 기록별로 묶은 검토 대기(목업 '검토 대기': 새 할 일 후보는 기록 화면에서, 변경은 검토함에서) */
private data class Pending(val recordId: String, val title: String, val day: String?, val newCount: Int, val changes: Map<String, Int>, val expired: Boolean)

/**
 * S02 오늘 — 목업 workbrain-dashboard.html 모양(DEC-67).
 * 왼쪽(접힌 화면은 위) '오늘 할 일': 모든 프로젝트·반복실행에서 오늘 마감 + 지연, 남이 맡은 일은 '챙길 팔로업'으로 나눈다.
 *   오늘 끝낸 일은 맨 아래 '오늘 완료'에 취소선으로 남긴다(DEC-64, 목업에 더한 것). 그 밖의 할 일은 '모든 할 일'에서 본다.
 * 오른쪽(접힌 화면은 아래) '검토 대기'(기록별, 승인 버튼 없음)와 '처리 중인 기록'.
 * 한 줄 빠른 입력은 화면 아래 떠 있는 띠(기한을 안 적으면 오늘 마감, DEC-70·73). 비용이 경고선을 넘을 때만 위에 띠.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayScreen(nav: TodayNav) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val wide = isWideWindow()
    val uploads by UploadManager.progress.collectAsStateWithLifecycle()

    var tasks by remember { mutableStateOf<List<TaskRow>?>(null) }
    var sources by remember { mutableStateOf<Map<String, TaskSource>>(emptyMap()) }
    var pending by remember { mutableStateOf<List<InboxRow>>(emptyList()) }
    var budget by remember { mutableStateOf<Budget?>(null) }
    var cost by remember { mutableStateOf<Int?>(null) }
    var places by remember { mutableStateOf<List<Place>>(emptyList()) }
    // 끌어 놓기 규칙(DropRules)이 보는 데이터. 출처·옮길 곳도 여기서 꺼낸다
    var para by remember { mutableStateOf<ParaData?>(null) }
    var sessions by remember { mutableStateOf<List<RecordingSession>>(emptyList()) }
    var message by remember { mutableStateOf<Pair<String, Tone>?>(null) }
    var editing by remember { mutableStateOf<TaskRow?>(null) }
    var recipientsEditing by remember { mutableStateOf<TaskRow?>(null) }
    var editError by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    // 선택해서 옮기기·지우기 뒤 '되돌리기'(기록 탭과 같은 알림, DEC-92). 그 밖의 결과는 위 띠(message)로 알린다
    val announcer = rememberAnnouncer()
    // ⋮ › 선택(DEC-92): 고른 할 일을 한꺼번에 옮기거나 지운다
    val selection = rememberTaskSelection()
    var moving by remember { mutableStateOf(false) }
    // 구글 캘린더(FR-24a): 연결 상태·넣은 할 일, 지울 때 '캘린더 일정도 지울까요?'
    val calendar by CalendarStore.state.collectAsStateWithLifecycle()
    val calendarAsk = rememberCalendarDeleteAsk()

    // 할 일이 핵심이라 그것만 실패를 알리고, 나머지(출처·검토 대기·비용·옮길 곳)는 못 읽으면 비워 둔다.
    // force = 끌어 새로고침: 회의 전 브리핑의 회의록 기억도 버린다
    suspend fun load(force: Boolean = false) = coroutineScope {
        // 캘린더 연결 상태·넣은 할 일도 함께 다시 읽는다(고친 할 일이 있으면 그때 캘린더에 반영, Design §3.16). 할 일을 기다리게 하지 않는다
        CalendarStore.refreshLater()
        // 회의 전 브리핑: 같은 제목 회의 → 프로젝트 기억(DEC-114)
        BriefStore.refreshLater(force)
        // 미리 알림 예약도 서버 값에 맞춘다(DEC-108)
        ReminderSync.refreshLater(context)
        val t = async { runCatching { Server.todayTasks() } }
        val pd = async { runCatching { Para.load() }.getOrNull() }
        val pend = async { runCatching { Server.pendingProposals() }.getOrNull() }
        val b = async { runCatching { Server.budget() }.getOrNull() }
        val c = async { runCatching { Server.monthCostKrw() }.getOrNull() }
        t.await().onSuccess { tasks = it }.onFailure { message = "불러오지 못했어요. 인터넷 연결을 확인해 주세요." to Tone.Crit }
        pd.await()?.let { d -> para = d; sources = d.sources; places = d.places }
        // 기록별 검토 대기는 할 일 후보만 센다. 프로젝트 현재 상태(FR-09)·결정·미결(FR-18) 제안은 프로젝트 상세·검토함에서 본다
        pend.await()?.let { pending = it.filterNot { r -> r.isState || r.isDecision } }
        budget = b.await()
        cost = c.await()
        sessions = RecordingStore.list(context, null)
        // 서랍이 열려 있으면 새로 읽은 줄로 바꾼다(하위를 넣으면 서버가 끝난 상위를 다시 열어 버전이 바뀜). 지워졌으면 닫는다
        editing = editing?.let { e -> (tasks.orEmpty() + para?.tasks.orEmpty()).firstOrNull { it.id == e.id } }
    }
    LaunchedEffect(Unit) { load() }
    // 화면을 아래로 끌어 새로고침(11/12 사용자, ⋮의 '새로고침' 항목을 대신함). 다시 읽는 동안만 위에 빙글 표시
    var refreshing by remember { mutableStateOf(false) }
    // 끌어 새로고침하면 오늘 일정도 5분 기억을 버리고 바로 다시 읽는다
    var eventsRefresh by remember { mutableIntStateOf(0) }
    val refresh: () -> Unit = {
        scope.launch {
            refreshing = true
            message = null
            eventsRefresh++
            try { load(force = true) } finally { refreshing = false }
        }
    }

    fun setDone(t: TaskRow, done: Boolean) = scope.launch {
        // 반복 할 일(DEC-109): 서버가 만드는 다음 회차 날짜를 같은 규칙으로 미리 센다
        val next = if (done) repeatDoneNote(t, LocalDate.now(SEOUL)) else null
        val ok = runCatching { Server.setTaskDone(t, done) }.getOrNull()
        message = when (ok) {
            true -> (if (done) "완료했어요 · " + (next ?: "아래 ‘오늘 완료’에 남겨 둘게요") else "다시 열었어요 · ${t.title}") to Tone.Good
            false -> CONFLICT_TEXT to Tone.Warn
            null -> "저장하지 못했어요. 인터넷 연결을 확인해 주세요" to Tone.Crit
        }
        load()
    }

    /** 하위 할 일 한 줄 넣기(FR-23a). 끝낸 상위에 넣으면 서버가 상위를 다시 연다(DEC-101 ③) */
    fun addSubtask(parent: TaskRow, text: String) = scope.launch {
        val e = parseSubtask(text, LocalDate.now(SEOUL)) ?: return@launch
        message = runCatching { Server.createSubtask(parent.id, e) }.fold(
            onSuccess = { (if (parent.done) "하위 할 일을 넣었어요 · 끝낸 상위 할 일을 다시 열었어요" else "하위 할 일을 넣었어요") to Tone.Good },
            onFailure = { saveFailText(it) to Tone.Crit },
        )
        load()
    }

    /**
     * 서랍 저장. 실패하면 서랍을 닫지 않고 입력을 그대로 둔 채 띠를 보여 준다(목업 '미저장 표시').
     * 저장이 된 뒤에만 캘린더를 처리한다(넣기·연결 끊기·일정 지우기, FR-24a)
     */
    fun save(t: TaskRow, e: TaskEdit, cal: CalendarIntent = CalendarIntent.NONE) = scope.launch {
        saving = true
        val moved = e.projectId != t.projectId || e.areaId != t.areaId
        val result = runCatching { Server.updateTask(t, e) }
        saving = false
        result.onSuccess { row ->
            editing = null
            recipientsEditing = null
            val to = places.firstOrNull { it.id == (e.projectId ?: e.areaId) }
            // 옮긴 곳을 다음 빠른 입력의 넣을 곳으로 기억한다(DEC-91)
            if (row != null && moved) QuickAddMemory.save(context, to)
            val calText = if (row != null) CalendarStore.apply(t.id, cal) else ""
            message = when {
                row == null -> CONFLICT_TEXT to Tone.Warn
                moved -> movedText(to) + calText to Tone.Good
                else -> "수정했어요 · 변경 이력에 남아요$calText" to Tone.Good
            }
            load()
        }.onFailure {
            editError = if (it.message.orEmpty().contains("아카이브")) saveFailText(it) else UNSAVED_TEXT
        }
    }

    val deleteFailed by TaskDeletes.failed.collectAsStateWithLifecycle()
    LaunchedEffect(deleteFailed) {
        val text = deleteFailed ?: return@LaunchedEffect
        TaskDeletes.consumeFailure()
        message = text to Tone.Warn
        load()
    }

    val today = LocalDate.now(SEOUL)
    val hidden by TaskDeletes.hidden.collectAsStateWithLifecycle()
    // 지우는 중인 상위의 하위('상위 › 하위' 줄)도 함께 숨긴다
    val all = tasks.orEmpty().filter { it.id !in hidden && it.parentId !in hidden }
    // 칩 숫자·펼친 하위 줄·서랍의 하위 칸도 지우는 중인 하위를 바로 뺀다(DEC-101 ⑦)
    val shownPara = para?.without(hidden)
    // 오늘 할 일 = 오늘 마감 + 지연(목업 dueToday). 기한 없는·모호한·다음 날 이후 할 일은 '모든 할 일'에서
    val due = all.filter { !it.done && dueDay(it)?.let { d -> !d.isAfter(today) } == true }
    val mine = due.filter { it.ownerKind != "other" }
    // 정렬은 ⋮ › 정렬 방식(우선순위순·기한순, DEC-92)
    val order = rememberTaskComparator()
    val late = mine.filter { isLate(it, today) }.sortedWith(order)
    val todays = mine.filter { !isLate(it, today) }.sortedWith(order)
    val follow = due.filter { it.ownerKind == "other" }.sortedWith(order)
    val doneToday = all.filter { it.done }.sortedByDescending { doneInstant(it)?.toInstant() }
    // 전체 선택 대상 = 이 화면에 보이는 할 일
    val shownTasks = late + todays + follow + doneToday
    // 하위 줄은 고르지 않는다(선택·이동·삭제는 상위만, 하위는 따라감)
    SideEffect { selection.visible = shownTasks.filterNot { it.isSubtask }.map { it.id } }
    BackHandler(enabled = selection.active) { selection.stop() }

    /** 할 일을 한 곳으로 옮기고 알린다. 되돌리기는 원래 곳으로(선택 › 이동·끌어 놓기 공용) */
    fun moveAndAnnounce(picked: List<TaskRow>, to: Place?) = scope.launch {
        val r = moveTasks(context, picked, to)
        load()
        val undo: (() -> Unit)? = if (r.moved.isEmpty()) null else {
            { scope.launch { moveTasksBack(r.moved); load(); announcer.show("되돌렸어요") } }
        }
        announcer.show(movedManyText(r, to), undo)
    }

    fun moveSelected(to: Place?) {
        val picked = shownTasks.filter { it.id in selection.ids }
        moving = false
        selection.stop()
        moveAndAnnounce(picked, to)
    }

    // 길게 눌러 끌어 옮기기(DEC-93). 오늘 탭엔 트리가 없어 접은 프로젝트 화면처럼 아래 '옮길 곳' 띠에 놓는다
    val currentMove by rememberUpdatedState(::moveAndAnnounce)
    val drag = remember {
        ParaDragState(onDrop = { a -> (a as? DropAction.MoveTask)?.let { currentMove(listOf(it.task), it.to) } }, onBlocked = { announcer.show(it) })
    }
    SideEffect { drag.data = para }
    DragAutoScroll(drag)
    // 따라오는 이름 칩은 화면 상자 안 좌표로 그린다
    val boxOrigin = remember { OriginRef() }

    /**
     * 고른 할 일을 지운다: 줄은 바로 빠지고, 3초 '되돌리기'가 지나면 서버에서 지운다(DEC-90).
     * 지우는 것(하위 포함) 가운데 캘린더에 넣은 할 일이 있으면 먼저 '캘린더 일정도 지울까요?'(닫으면 지우지 않음)
     */
    fun deleteSelected() {
        val picked = shownTasks.filter { it.id in selection.ids }
        if (picked.isEmpty()) return
        val kidsOf = { p: TaskRow -> shownPara?.subtasksOf(p.id).orEmpty() }
        calendarAsk.confirm(picked + picked.flatMap(kidsOf)) { deleteEvents ->
            selection.stop()
            picked.forEach { deleteTaskWithEvents(it, kidsOf(it), deleteEvents) }
            val subs = picked.sumOf { kidsOf(it).size }
            announcer.show(deletedText(picked, subs) + if (deleteEvents) DELETE_EVENTS_TAIL else "") { picked.forEach { TaskDeletes.undo(it.id) } }
        }
    }

    /** 하위 서랍의 [하위 할 일 삭제](DEC-101 ⑦): 서랍을 닫아 '되돌리기' 알림이 보이게 하고, 3초 뒤 서버에서 지운다 */
    fun deleteSubtask(t: TaskRow) {
        editing = null
        calendarAsk.confirm(listOf(t)) { deleteEvents ->
            deleteTaskWithEvents(t, emptyList(), deleteEvents)
            announcer.show(deletedText(listOf(t)) + if (deleteEvents) DELETE_EVENTS_TAIL else "") { TaskDeletes.undo(t.id) }
        }
    }

    // 회의 전 브리핑(DEC-114): 오늘 일정은 '오늘 일정' 카드와 같이 한 번만 읽는다
    val todayEvents = rememberTodayEvents(eventsRefresh)
    val brief = rememberMeetingBrief(shownPara, todayEvents.events)
    val now = rememberNow()
    // 일정 줄을 눌러 연 브리핑 서랍 / 프로젝트 고르기 서랍(reopen = 고른 뒤 브리핑 서랍을 연다)
    var briefSheet by remember { mutableStateOf<CalEvent?>(null) }
    var briefPick by remember { mutableStateOf<Pair<CalEvent, Boolean>?>(null) }

    /** 같은 제목 회의에 기억하고 알린다(place null = 브리핑 안 보기) */
    fun keepBrief(e: CalEvent, place: Place?, done: String, reopen: Boolean = false) = scope.launch {
        if (BriefStore.remember(e.title, place)) {
            announcer.show(done)
            if (reopen && place != null) briefSheet = e
        } else {
            announcer.show("기억하지 못했어요. 인터넷 연결을 확인해 주세요")
        }
    }
    fun briefOff(e: CalEvent) = keepBrief(e, null, "이 제목 회의는 브리핑을 보여 주지 않아요 · 일정 줄을 누르면 다시 고를 수 있어요")

    // 비서와 결정(DEC-111): 다시 정할 일(지연 + 30일 지난 보류)을 5장씩. 열려 있는 동안 묶음은 그대로 둔다
    val decideAll = decideQueue(all, today)
    var deciding by remember { mutableStateOf<DecideBatch?>(null) }
    // 회의 뒤 묻기(DEC-115 ③): 오늘 끝난 회의에 이어진 곳에 회의 전에 보류한 일이 있으면 그날 비서가 먼저 묻는다
    val after = brief.afterMeetingOf(todayEvents.events, now)
    // 집중이 끝나면(앱을 다시 열어 끝낸 것 포함) 다시 읽는다. 서랍이 닫혀 있으면 결과는 위 띠로
    LaunchedEffect(Unit) {
        FocusController.finished.collect { r ->
            if (deciding == null) message = r.message to Tone.Good
            load()
        }
    }

    val pendingGroups = groupPending(pending.filter { !Snooze.isActive(it.snoozedUntil) })
    val processing = sessions.filter { it.recordId != null && it.serverState != "ready" }

    val todayCard: @Composable () -> Unit = {
        TodayCard(
            late, todays, follow, doneToday, loaded = tasks != null, sources,
            onToggle = { t -> setDone(t, !t.done) },
            onOpen = { t -> editError = null; editing = t },
            onRecipients = { t -> editError = null; recipientsEditing = t },
            selection = selection,
            drag = drag,
            onPlace = { p -> nav.openProjects(if (p.type == PlaceType.PROJECT) "p:${p.id}" else "a:${p.id}") },
            onAll = { nav.openProjects("all") },
            childrenOf = { id -> shownPara?.subtasksOf(id).orEmpty() },
            parentTitleOf = { id -> shownPara?.tasks?.firstOrNull { it.id == id }?.title ?: "상위 할 일" },
            onAddSub = ::addSubtask,
        )
    }
    val reviewCard: @Composable () -> Unit = { ReviewCard(pendingGroups, nav) }
    val processingCard: @Composable () -> Unit = {
        ProcessingCard(processing, uploads, onResume = { s -> UploadManager.resume(context, s) }, onOpenAll = nav.openRecords)
    }

    Box(Modifier.fillMaxSize().onGloballyPositioned { boxOrigin.value = it.positionInRoot() }) {
        PullToRefreshBox(isRefreshing = refreshing, onRefresh = refresh, modifier = Modifier.fillMaxSize()) {
        Column(
            // 맨 아래 내용이 떠 있는 입력 띠에 가리지 않게 띠 높이만큼 더 비운다(DEC-73)
            Modifier.fillMaxSize().background(Wb.colors.surface).verticalScroll(rememberScrollState())
                .padding(horizontal = if (wide) 24.dp else 16.dp).padding(bottom = 24.dp + QUICK_DOCK_SPACE),
        ) {
            // 오른쪽 위 ⋮(갤럭시 '내 파일'처럼, DEC-92). 선택 중에는 제목 줄 자리에 '전체 · N개 선택 · 취소'
            if (selection.active) {
                SelectionHeader(selection)
            } else {
                PageHeader("오늘", "오늘 챙길 것만 모았어요") {
                    SearchButton(nav.openSearch)
                    TaskListMenu(onSelect = selection::start, more = listOf("업무계획" to { nav.openWorkPlan(PlanKind.WEEKLY) }))
                }
            }
            // 목업 .page-head .sub
            Text("${today.format(HEAD_DATE)} · 모든 프로젝트 · 확정 상태 기준", fontSize = 14.sp, color = Wb.colors.muted, modifier = Modifier.padding(bottom = 12.dp))
            // 매주 화요일 업무계획 카드(FR-33, DEC-87: 날짜 줄 바로 아래 맨 위)
            PlanDayCard(today, nav.openWorkPlan, Modifier.padding(bottom = 12.dp))
            CostWarn(budget, cost, nav.openMore)
            message?.let { (text, tone) -> Banner(text, tone, Modifier.padding(bottom = 12.dp)) }
            // 비서가 먼저 말 걸기(목업 ① · ⑬): 한 줄만. 회의가 끝난 뒤 보류했던 일을 물을 게 있으면 그것, 열고 나면 '다시 정할 일'
            if (!selection.active) {
                val a = after
                if (a != null) {
                    SecretaryBanner(afterMeetingText(a.event.title, a.tasks.size), Modifier.padding(bottom = 16.dp)) {
                        // 열었으면 그 회의는 다시 묻지 않는다(닫아도 — 다음 회의나 30일 때 다시)
                        BriefStore.markAsked(context, a.event.id, today)
                        // 브리핑 쪽 할 일에는 곳 이름이 안 붙어 있어 오늘 탭 목록의 같은 할 일로(카드 머리 곳 이름·'회의 때 다시' 글)
                        val rows = all.associateBy { it.id }
                        deciding = DecideBatch(a.tasks.map { rows[it.id] ?: it }, meeting = a.event.title)
                    }
                } else if (decideAll.isNotEmpty()) {
                    SecretaryBanner(decideBannerText(decideAll.size), Modifier.padding(bottom = 16.dp)) { deciding = DecideBatch(decideAll.take(DECIDE_BATCH)) }
                }
            }

            // 회의 전 브리핑(DEC-114): 시작 1시간 전 ~ 끝날 때까지 오늘 일정 카드 위. 못 찾은 회의는 한 줄 [고르기]·[안 보기]
            val briefCard: @Composable () -> Unit = {
                brief.auto(todayEvents.events, now)?.let { (e, link) ->
                    val place = link.place
                    if (place == null) {
                        BriefPickRow(e, onPick = { briefPick = e to false }, onOff = { briefOff(e) })
                    } else {
                        brief.contentOf(place)?.let { c ->
                            MeetingBriefCard(
                                e, link, c, today, now,
                                onClose = {
                                    BriefStore.close(context, e.id, today)
                                    announcer.show("이 회의 브리핑을 닫았어요 · 일정 줄을 누르면 다시 볼 수 있어요")
                                },
                                onPick = { briefPick = e to false },
                                onAll = { briefSheet = e },
                            )
                        }
                    }
                }
            }
            // 오늘 일정(FR-24a): 오늘 할 일 바로 위, 지연보다 위(11/14 결정 ①). 구글 캘린더를 연결했을 때만 보인다.
            // 회의 줄을 누르면 브리핑 서랍, 어느 프로젝트인지 모르거나 브리핑 안 함이면 고르기 서랍
            val eventsCard: @Composable () -> Unit = {
                TodayEventsCard(
                    todayEvents, onReconnect = nav.openMore,
                    onMeeting = { e -> if (brief.linkOf(e).place != null) briefSheet = e else briefPick = e to true },
                    tagOf = brief::tagOf,
                )
            }
            if (wide) {
                // 목업 .dash: 왼쪽 1.25 : 오른쪽 1
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1.25f), verticalArrangement = Arrangement.spacedBy(16.dp)) { briefCard(); eventsCard(); todayCard() }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) { reviewCard(); processingCard() }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { briefCard(); eventsCard(); todayCard(); reviewCard(); processingCard() }
            }

            // 목업 .page-foot
            HorizontalDivider(color = Wb.colors.border, modifier = Modifier.padding(top = 24.dp, bottom = 12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Note("프로젝트별 상태·요약은 ")
                FootLink("프로젝트") { nav.openProjects(null) }
                Note(", 비용 상세는 ")
                FootLink("더보기") { nav.openMore() }
                Note("에서 봐요.")
            }
        }
        }
        // 한 줄 빠른 입력은 '오늘 할 일' 카드 머리 대신 화면 아래 떠 있는 띠(DEC-73). 기한을 안 적으면 오늘 마감(목업 S02).
        // 오늘 화면에 안 보이는 것(내일 이후·모호)은 알림에 기한을 함께 쓴다
        // 선택 중에는 같은 자리에 [이동][삭제]
        if (selection.active) {
            SelectionBar(selection.ids.size, onMove = { moving = true }, onDelete = ::deleteSelected, modifier = Modifier.align(Alignment.BottomCenter))
        } else {
            QuickAddDock(places, draftKey = "today", Modifier.align(Alignment.BottomCenter), noDueMeansToday = true) { r, calText ->
                val shownHere = r.dueDate?.let { !it.isAfter(today) } == true
                val due = quickDueLabel(r, today) ?: "${r.vague} · 확인 필요"
                message = (quickAddedText(r) + if (shownHere) "" else " · $due · ‘모든 할 일’에서 보여요") + calText to Tone.Good
                scope.launch { load() }
            }
        }
        // 할 일을 끄는 동안만 아래 '옮길 곳' 띠가 입력 띠를 덮고 올라온다(DEC-93)
        MoveTargetsPanel(drag, Modifier.align(Alignment.BottomCenter))
        // 입력 띠에 가리지 않게 띠 위에 띄운다
        AnnounceHost(announcer, Modifier.align(Alignment.BottomCenter).padding(bottom = QUICK_DOCK_SPACE))
        DragGhost(drag) { boxOrigin.value }
    }

    editing?.let { t ->
        // 하위 서랍으로 넘어가면 입력 칸을 새로 채우도록 할 일마다 따로 그린다
        key(t.id) {
            TaskEditSheet(
                t.toEdit(), places, currentPlaceName = t.placeName, error = editError, saving = saving, onDismiss = { editing = null },
                recordId = sources[t.id]?.recordId, usedNames = usedNamesOf(all),
                parentTitle = t.parentId?.let { pid -> shownPara?.tasks?.firstOrNull { it.id == pid }?.title ?: "상위 할 일" },
                subtasks = if (t.isSubtask) null else shownPara?.subtasksOf(t.id).orEmpty(),
                onToggleSub = { c -> setDone(c, !c.done) },
                onOpenSub = { c -> editError = null; editing = c },
                onAddSub = { text -> addSubtask(t, text) },
                onDelete = if (t.isSubtask) { { deleteSubtask(t) } } else null,
                calendar = calendarFieldOf(calendar, t.id),
            ) { e, cal -> save(t, e, cal) }
        }
    }
    deciding?.let { batch ->
        key(batch.tasks.map { it.id }) {
            DecideSheet(
                queue = batch.tasks, allTasks = all,
                childrenOf = { id -> shownPara?.subtasksOf(id).orEmpty() },
                placeOf = { t -> placeOf(t)?.name },
                parentTitleOf = { id -> shownPara?.tasks?.firstOrNull { it.id == id }?.title ?: "상위 할 일" },
                usedNames = usedNamesOf(all), calendarAsk = calendarAsk, remaining = decideAll.size,
                onMore = { deciding = DecideBatch(decideAll.take(DECIDE_BATCH)) },
                onChanged = { scope.launch { load() } },
                onDismiss = { deciding = null },
                meeting = batch.meeting,
            )
        }
    }
    CalendarDeleteAskHost(calendarAsk)
    briefSheet?.let { e ->
        val link = brief.linkOf(e)
        // 서랍을 연 사이 다른 기기에서 '브리핑 안 보기'로 바뀌었으면 그리지 않는다(줄을 다시 누르면 고르기)
        val place = link.place ?: return@let
        BriefSheet(
            e, link, brief.contentOf(place), today, now,
            onPick = { briefSheet = null; briefPick = e to true },
            onToggle = { t -> setDone(t, !t.done) },
            onOpenTask = { t -> briefSheet = null; editError = null; editing = t },
            onOpenRecord = { id, title -> briefSheet = null; nav.openRecord(id, title) },
            onDismiss = { briefSheet = null },
        )
    }
    briefPick?.let { (e, reopen) ->
        BriefPickSheet(
            e, brief.linkOf(e), brief.recent, brief.places,
            onPick = { p ->
                briefPick = null
                if (p == null) briefOff(e) else keepBrief(e, p, "‘${p.name}’(으)로 기억했어요", reopen)
            },
            onDismiss = { briefPick = null },
        )
    }
    recipientsEditing?.let { t ->
        RecipientsSheet(t.recipients, sources[t.id]?.recordId, usedNamesOf(all), saving, editError, onDismiss = { recipientsEditing = null }) { names ->
            save(t, t.toEdit().copy(recipients = names))
        }
    }
    if (moving) MoveTargetSheet(selection.ids.size, places, onDismiss = { moving = false }, onPick = ::moveSelected)
}

/** 비서 결정 서랍에 한 번에 여는 카드들. meeting = 회의 뒤 묻기로 열었으면 그 회의 제목(DEC-115 ③) */
private data class DecideBatch(val tasks: List<TaskRow>, val meeting: String? = null)

private fun placeOf(t: TaskRow): Place? = when {
    t.projectId != null && t.project != null -> Place(PlaceType.PROJECT, t.projectId, t.project.name)
    t.areaId != null && t.area != null -> Place(PlaceType.AREA, t.areaId, t.area.name)
    else -> null
}

// ── 오늘 할 일 ──

/** 목업 .card-h: 제목 · 건수 · 오른쪽 링크 */
@Composable
private fun CardHead(title: String, count: String?, link: String? = null, onLink: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Wb.colors.ink)
        count?.let { Text(it, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Wb.colors.muted, modifier = Modifier.padding(start = 8.dp)) }
        Spacer(Modifier.weight(1f))
        link?.let {
            Text("$it →", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Wb.colors.link,
                modifier = Modifier.clip(RoundedCornerShape(4.dp)).clickable(onClick = onLink).padding(4.dp))
        }
    }
}

/** 목업 .sub-h: 위 구분선 + 작은 굵은 묶음 이름 */
@Composable
private fun SubHead(text: String, color: Color = Wb.colors.muted) {
    HorizontalDivider(color = Wb.colors.border)
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = color, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 2.dp))
}

@Composable
private fun TodayCard(
    late: List<TaskRow>,
    todays: List<TaskRow>,
    follow: List<TaskRow>,
    doneToday: List<TaskRow>,
    loaded: Boolean,
    sources: Map<String, TaskSource>,
    onToggle: (TaskRow) -> Unit,
    onOpen: (TaskRow) -> Unit,
    onRecipients: (TaskRow) -> Unit,
    selection: TaskSelection,
    drag: ParaDragState,
    onPlace: (Place) -> Unit,
    onAll: () -> Unit,
    childrenOf: (String) -> List<TaskRow>,
    parentTitleOf: (String) -> String,
    onAddSub: (TaskRow, String) -> Unit,
) {
    // 펼친 상위 할 일(FR-23a)
    val open = rememberOpenSubtasks()
    MockCard {
        Column {
            CardHead("오늘 할 일", "${late.size + todays.size}건", "다음 7일 · 전체", onAll)
            val rows: @Composable ColumnScope.(List<TaskRow>) -> Unit = { list ->
                list.forEachIndexed { i, t ->
                    if (i > 0) HorizontalDivider(color = Wb.colors.border)
                    // 오늘 기한·지연인 하위는 '상위 › 하위' 한 줄로 따로(DEC-101 ⑤). 고르기·끌기는 상위만(하위는 따라감)
                    val kids = if (t.isSubtask) emptyList() else childrenOf(t.id)
                    TaskLine(t, sources[t.id]?.label, readOnly = t.isSubtask && selection.active, onToggle = { onToggle(t) }, onOpen = { onOpen(t) }, place = placeOf(t), onPlace = onPlace, onRecipients = { onRecipients(t) },
                        selected = if (selection.active && !t.isSubtask) t.id in selection.ids else null, onSelect = { selection.toggle(t.id) },
                        parentTitle = t.parentId?.let(parentTitleOf),
                        subtasks = subCountOf(kids), subtasksOpen = t.id in open, onSubtasks = { open.toggle(t.id) },
                        // 다시 정할 일은 차분한 칩, 남은 첫 하위는 '→ 다음'(DEC-111)
                        calmLate = true, nextStep = kids.firstOrNull { !it.done }?.title?.takeIf { !t.done && t.id !in open },
                        // 길게 눌러 다른 프로젝트·반복실행으로 끈다(DEC-93). 고르는 중에는 끌지 않는다
                        modifier = Modifier.dragSource(drag, if (selection.active || t.isSubtask) null else DragItem.Task(t.id, t.title)),
                    )
                    if (t.id in open && kids.isNotEmpty() && !selection.active) {
                        SubtaskRows(kids, readOnly = false, onToggle = onToggle, onOpen = onOpen, onAdd = { text -> onAddSub(t, text) })
                    }
                }
            }
            // 빨간 '지연' 대신 '다시 정할 일'(DEC-111: 실패로 표시하지 않음, 메모 v1.2 §3)
            if (late.isNotEmpty()) { SubHead("다시 정할 일 ${late.size}"); rows(late) }
            if (todays.isNotEmpty()) { SubHead("오늘 ${todays.size}"); rows(todays) }
            if (follow.isNotEmpty()) { SubHead("챙길 팔로업 ${follow.size} · 남이 맡은 일"); rows(follow) }
            if (loaded && late.isEmpty() && todays.isEmpty()) {
                // 목업 .done-all
                HorizontalDivider(color = Wb.colors.border)
                Column(Modifier.fillMaxWidth().padding(vertical = 24.dp, horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("오늘 할 일 끝!", fontFamily = HandAccent, fontSize = 26.sp, color = Wb.colors.good)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("다음 7일 일정은 ", fontSize = 14.sp, color = Wb.colors.muted)
                        Text("모든 할 일", fontSize = 14.sp, color = Wb.colors.link, modifier = Modifier.clickable(onClick = onAll))
                        Text("에서 봐요.", fontSize = 14.sp, color = Wb.colors.muted)
                    }
                }
            }
            if (doneToday.isNotEmpty()) { SubHead("오늘 완료 ${doneToday.size}"); rows(doneToday) }
        }
    }
}

// ── 검토 대기 ──

private fun changeKind(p: InboxRow): String {
    val keys = p.after.keys
    return when {
        "status" in keys -> "상태 변경"
        keys.any { it.startsWith("due_") } -> "기한 변경"
        keys.any { it == "owner_kind" || it == "assignee" } -> "담당 변경"
        else -> "내용 변경"
    }
}

private fun groupPending(rows: List<InboxRow>): List<Pending> = rows.groupBy { it.recordId ?: "" }.map { (id, list) ->
    val first = list.first()
    val day = first.recordAt?.let { runCatching { OffsetDateTime.parse(it).atZoneSameInstant(SEOUL).let { z -> "${z.monthValue}/${z.dayOfMonth}" } }.getOrNull() }
    val expired = list.any { p -> p.transcriptExpiresAt?.let { runCatching { OffsetDateTime.parse(it).toInstant().isBefore(java.time.Instant.now()) }.getOrNull() } == true }
    Pending(
        recordId = id,
        title = first.recordTitle,
        day = day,
        newCount = list.count { it.targetId == null },
        changes = list.filter { it.targetId != null }.groupingBy(::changeKind).eachCount(),
        expired = expired,
    )
}.sortedByDescending { it.newCount + it.changes.values.sum() }

@Composable
private fun ReviewCard(groups: List<Pending>, nav: TodayNav) {
    MockCard {
        CardHead("검토 대기", "${groups.sumOf { it.newCount + it.changes.values.sum() }}건")
        if (groups.isEmpty()) {
            HorizontalDivider(color = Wb.colors.border)
            Note("검토할 것이 없어요. 녹음을 올리면 할 일 후보가 여기에 기록별로 모여요.", Modifier.padding(16.dp))
        }
        groups.forEach { g ->
            HorizontalDivider(color = Wb.colors.border)
            // 목업 .rv: 아이콘 · 제목·설명 · 버튼. 목업의 칩('할 일 후보 7')은 설명과 같은 내용이라 뺀다(11/06 사용자, 설명이 변경 종류까지 보여 줌)
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.Top) {
                Icon(if (g.expired) WbIcons.Trash else WbIcons.Mic, contentDescription = null, tint = Wb.colors.muted, modifier = Modifier.padding(top = 2.dp).size(18.dp))
                Column(Modifier.weight(1f).padding(start = 10.dp, end = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(listOfNotNull(if (g.expired) "근거가 지워진 제안" else g.title, g.day.takeIf { !g.expired }).joinToString(" · "),
                        fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Wb.colors.ink)
                    val parts = buildList {
                        if (g.newCount > 0) add("할 일 후보 ${g.newCount}건")
                        g.changes.forEach { (k, n) -> add("$k $n") }
                    }
                    Text(
                        if (g.expired) "${g.title} — 근거 보관 기간이 지나 새 근거 없이는 승인할 수 없어요" else parts.joinToString(" · "),
                        fontSize = 12.sp, color = Wb.colors.muted,
                    )
                }
                // 새 할 일 후보는 기록 화면에서 고르고, 변경·재검토는 검토함에서 본다(목업, DEC-23)
                if (g.newCount > 0 && !g.expired) SmallButton("할 일 고르기", primary = true) { nav.openRecord(g.recordId, g.title) }
                else SmallButton("검토함") { nav.openReview() }
            }
        }
        // 목업 .card-f
        HorizontalDivider(color = Wb.colors.border)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Note("AI 제안은 승인해야 반영돼요. 승인 버튼은 기록 화면과 검토함에만 있어요.", Modifier.weight(1f).padding(end = 8.dp))
            SmallButton("검토함 열기", primary = true) { nav.openReview() }
        }
    }
}

// ── 처리 중인 기록 ──

@Composable
private fun ProcessingCard(
    rows: List<RecordingSession>,
    uploads: Map<String, UploadProgress>,
    onResume: (RecordingSession) -> Unit,
    onOpenAll: () -> Unit,
) {
    MockCard {
        CardHead("처리 중인 기록", "${rows.size}건", "기록 전체", onOpenAll)
        if (rows.isEmpty()) {
            HorizontalDivider(color = Wb.colors.border)
            Note("처리 중인 기록이 없어요.", Modifier.padding(16.dp))
        }
        rows.forEach { s ->
            HorizontalDivider(color = Wb.colors.border)
            val live = uploads[s.id]
            val failed = s.serverState == "failed"
            // 목업 .pr: 아이콘 · 제목/작은 설명/진행 막대 · 오른쪽 상태
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onOpenAll).padding(horizontal = 16.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(if (s.channel == "recording") WbIcons.Mic else WbIcons.Document, contentDescription = null, tint = Wb.colors.muted, modifier = Modifier.size(18.dp))
                Column(Modifier.weight(1f).padding(start = 10.dp, end = 8.dp)) {
                    Text(s.title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Wb.colors.ink)
                    Text(
                        listOf(sessionWhen(s), live?.message ?: if (failed) s.serverError ?: "처리하지 못했어요" else "백그라운드에서 처리 중").joinToString(" · "),
                        fontSize = 12.sp, color = if (failed || live?.isError == true) Wb.colors.crit else Wb.colors.muted,
                    )
                    if (!failed) {
                        // 단계별 퍼센트는 서버가 주지 않아 진행 중임만 보인다(목업 .bar)
                        LinearProgressIndicator(
                            Modifier.padding(top = 5.dp).widthIn(max = 220.dp).fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                            color = Wb.colors.primary, trackColor = Wb.colors.surface,
                        )
                    }
                }
                when {
                    failed -> WbChip("처리 실패", Tone.Crit)
                    // 이 화면에서 돌고 있지 않으면(앱을 다시 연 뒤) 바로 다시 돌릴 수 있게 둔다 — 기록 탭 '이어서 처리'와 같음
                    live == null -> SmallButton("이어서 처리") { onResume(s) }
                    else -> WbChip("진행 중", Tone.Info)
                }
            }
        }
    }
}

private fun sessionWhen(s: RecordingSession): String {
    val at = java.time.Instant.ofEpochMilli(s.startedAt).atZone(SEOUL)
    val min = (s.durationMs / 60_000).coerceAtLeast(1)
    return "${if (s.channel == "recording") "녹음" else "파일"} ${min}분 · ${at.monthValue}/${at.dayOfMonth} %02d:%02d".format(at.hour, at.minute)
}

// ── 비용 경고 · 바닥 줄 ──

/** 목업 .cost-warn: 이번 청구 주기 비용이 경고선을 넘었을 때만 */
@Composable
private fun CostWarn(budget: Budget?, cost: Int?, onOpen: () -> Unit) {
    if (budget == null || cost == null || cost < budget.warnKrw) return
    val won = NumberFormat.getNumberInstance(Locale.KOREA)
    Row(
        Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(ControlShape)
            .background(Wb.colors.warn.copy(alpha = 0.10f)).border(1.dp, Wb.colors.warn.copy(alpha = 0.3f), ControlShape)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(WbIcons.Coin, contentDescription = null, tint = Wb.colors.warn, modifier = Modifier.size(18.dp))
        Text(
            buildAnnotatedString {
                append("이번 청구 주기 비용이 ")
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("₩${won.format(budget.warnKrw)} 경고선") }
                append("을 넘었어요(₩${won.format(cost)}). ₩${won.format(budget.waitKrw)}을 넘으면 새 전사·분석은 자동으로 기다려요.")
            },
            fontSize = 14.sp, color = Wb.colors.body, modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
        )
        Text("더보기에서 보기", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Wb.colors.link, modifier = Modifier.clickable(onClick = onOpen))
    }
}

@Composable
private fun FootLink(text: String, onClick: () -> Unit) {
    Text(text, fontSize = 12.sp, color = Wb.colors.link, modifier = Modifier.clickable(onClick = onClick))
}
