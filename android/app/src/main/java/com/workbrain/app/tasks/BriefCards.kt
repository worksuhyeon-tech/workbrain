package com.workbrain.app.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.workbrain.app.data.ParaData
import com.workbrain.app.data.Place
import com.workbrain.app.data.PlaceType
import com.workbrain.app.data.TaskRow
import com.workbrain.app.ui.CardShape
import com.workbrain.app.ui.GlassIcon
import com.workbrain.app.ui.GlassTint
import com.workbrain.app.ui.PillShape
import com.workbrain.app.ui.SEOUL
import com.workbrain.app.ui.Wb
import com.workbrain.app.ui.WbIcons
import java.time.Instant
import java.time.LocalDate

/*
 * 회의 전 브리핑 화면(DEC-114, Design §3.22, 목업 workbrain-meeting-brief-android.html):
 * 오늘 탭 맨 위 자동 카드(칸마다 한 줄) · 못 찾았을 때 한 줄 [고르기]·[안 보기] · 일정 줄을 누르면 여는 서랍(전부) · 프로젝트 고르기 서랍.
 */

/** 오늘 일정 줄 오른쪽 작은 표시: 브리핑 있음 · 어느 프로젝트인지 모름 */
enum class EventTag { BRIEF, ASK }

/** 한 번 그릴 때의 브리핑 계산: 일정마다 잇기 결과와 모은 내용. para = 지우는 중인 할 일을 뺀 데이터 */
class MeetingBrief(
    val today: LocalDate,
    private val para: ParaData?,
    private val state: BriefStore.State,
) {
    /** 고를 수 있는 곳: 보관되지 않은 프로젝트, 그다음 반복실행 */
    val places: List<Place> = para?.places.orEmpty()

    fun linkOf(e: CalEvent): BriefLink = briefLink(e.title, state.memory.orEmpty(), places, para?.recordLinks.orEmpty())

    /** 모은 내용. null = 회의록을 읽는 중(할 일은 바로 있음). 회의록을 못 읽으면 할 일만 */
    fun contentOf(place: Place): BriefContent? {
        val (mine, ask, held) = briefTasks(para?.tasks.orEmpty(), place)
        val records = if (place.type == PlaceType.PROJECT) para?.recordsOf(place.id).orEmpty() else emptyList()
        if (records.isEmpty()) return BriefContent(mine, ask, emptyList(), emptyList(), held)
        return when (val n = state.notes[place.id]) {
            is BriefStore.Notes.Ok -> briefNotes(records, n.list).let { (open, dec) -> BriefContent(mine, ask, open, dec, held) }
            BriefStore.Notes.Fail -> BriefContent(mine, ask, emptyList(), emptyList(), held)
            else -> null
        }
    }

    fun closed(e: CalEvent): Boolean = briefClosedKey(e.id, today) in state.closed

    /** 회의 뒤 비서가 물을 회의(DEC-115 ③): 오늘 끝났고 이어진 곳에 회의 전에 보류한 일이 있는 것, 이 기기에서 아직 안 물은 것 */
    fun afterMeetingOf(events: List<CalEvent>, now: Instant): AfterMeeting? =
        afterMeeting(events, { linkOf(it).place }, para?.tasks.orEmpty(), now) { briefClosedKey(it.id, today) in state.asked }

    fun tagOf(e: CalEvent): EventTag? {
        if (!isMeeting(e)) return null
        return when (val link = linkOf(e)) {
            BriefLink.Off -> null
            BriefLink.Unknown -> EventTag.ASK
            else -> if (link.place?.let(::contentOf)?.empty == false) EventTag.BRIEF else null
        }
    }

    /**
     * 자동 카드에 올릴 회의 하나: 후보 순서(진행 중 → 60분 안)에서 닫지 않았고·브리핑 안 함이 아니고·보여 줄 게 있는 첫 회의.
     * 못 찾은 회의면 한 줄 고르기로. 회의록을 읽는 중이면 아직 아무것도 올리지 않는다(아래 회의가 먼저 떴다가 바뀌지 않게)
     */
    fun auto(events: List<CalEvent>, now: Instant): Pair<CalEvent, BriefLink>? {
        for (e in briefCandidates(events, now)) {
            if (closed(e)) continue
            val link = linkOf(e)
            val place = link.place
            if (link == BriefLink.Off) continue
            if (place == null) return e to link
            val content = contentOf(place) ?: return null
            if (!content.empty) return e to link
        }
        return null
    }

    /** 오늘 회의에 이어진 프로젝트(회의록을 미리 읽어 둘 것) */
    fun projectsOf(events: List<CalEvent>): List<Place> =
        events.filter(::isMeeting).mapNotNull { linkOf(it).place }.filter { it.type == PlaceType.PROJECT }.distinctBy { it.id }

    /** 고르기 서랍 '최근': 최근 회의 기록이 이어진 프로젝트 3개 */
    val recent: List<Place>
        get() = para?.recordLinks.orEmpty().sortedByDescending { it.at.orEmpty() }.map { it.projectId }.distinct()
            .mapNotNull { id -> places.firstOrNull { it.id == id } }.take(3)

    fun recordIdsOf(projectId: String): List<String> = para?.recordsOf(projectId).orEmpty().map { it.recordId }
}

/** 오늘 탭이 쓰는 브리핑 계산. 오늘 회의에 이어진 프로젝트의 승인 회의록을 미리 읽어 둔다 */
@Composable
fun rememberMeetingBrief(para: ParaData?, events: List<CalEvent>): MeetingBrief {
    val context = LocalContext.current
    val state by BriefStore.state.collectAsStateWithLifecycle()
    val today = LocalDate.now(SEOUL)
    LaunchedEffect(today) { BriefStore.loadClosed(context, today) }
    val brief = MeetingBrief(today, para, state)
    val load = brief.projectsOf(events).map { it.id }
    LaunchedEffect(load, state.notes.keys) {
        load.forEach { id -> BriefStore.loadNotes(id, brief.recordIdsOf(id)) }
    }
    return brief
}

// ── 작은 조각 ──

/** 점선 둥근 사각 테두리(한 줄 고르기) */
private fun Modifier.dashedBorder(color: Color, radius: Dp): Modifier = drawBehind {
    val stroke = Stroke(width = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
    drawRoundRect(color = color, cornerRadius = CornerRadius(radius.toPx(), radius.toPx()), style = stroke)
}

/** 알약 버튼(한 줄 고르기의 [고르기]) */
@Composable
private fun Pill(text: String, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 34.dp).clip(PillShape).background(Wb.colors.card).border(1.dp, Wb.colors.borderStrong, PillShape)
            .clickable(onClick = onClick).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Wb.colors.ink)
    }
}

/** 기한 칩(목업 .dchip): 지남 빨강 · 오늘 주황 · 그 밖 회색 */
@Composable
private fun DueChip(text: String, kind: BriefDueKind) {
    val fg = when (kind) { BriefDueKind.LATE -> Wb.colors.crit; BriefDueKind.TODAY -> Wb.colors.warn; else -> Wb.colors.body }
    val strong = kind == BriefDueKind.LATE || kind == BriefDueKind.TODAY
    Text(
        text, fontSize = 12.sp, fontWeight = if (strong) FontWeight.Bold else FontWeight.SemiBold, color = fg, maxLines = 1,
        modifier = Modifier.clip(PillShape)
            .background(if (strong) fg.copy(alpha = 0.08f) else Wb.colors.surface)
            .border(1.dp, if (strong) fg.copy(alpha = 0.35f) else Wb.colors.border, PillShape)
            .padding(horizontal = 8.dp),
    )
}

/** 남이 맡은 사람 칩(목업 .who) */
@Composable
private fun WhoChip(name: String) {
    Text(
        name, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Wb.colors.info, maxLines = 1,
        modifier = Modifier.clip(PillShape).background(Wb.colors.info.copy(alpha = 0.12f)).padding(horizontal = 8.dp),
    )
}

private fun whoOf(t: TaskRow): String = t.assignee?.takeIf { it.isNotBlank() } ?: "담당 확인 필요"

/** '회의 전 브리핑 · 40분 뒤 시작'(회의 중이면 앞에 빨간 점) */
@Composable
private fun BriefWhenLabel(e: CalEvent, now: Instant) {
    val w = briefWhen(e, now)
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (w.live) Box(Modifier.padding(end = 6.dp).size(7.dp).clip(CircleShape).background(Wb.colors.crit))
        Text(w.label, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = Wb.colors.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 서랍 머리(목업 ②): 아이콘 · '회의 전 브리핑 · 40분 뒤 시작' · 제목 · 시각·장소. 서랍은 화면을 덮으니 제목·시간을 그대로 둔다 */
@Composable
private fun BriefHead(e: CalEvent, now: Instant) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 10.dp), verticalAlignment = Alignment.Top) {
        GlassIcon(WbIcons.Document, GlassTint.Purple, size = 34.dp)
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            BriefWhenLabel(e, now)
            Text(e.title, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.ExtraBold, color = Wb.colors.ink, modifier = Modifier.padding(top = 1.dp))
            Text(briefRange(e), fontSize = 13.sp, color = Wb.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

/**
 * 오늘 탭 카드 머리 한 줄(12/5 A안, DEC-115): '회의 전 브리핑 · 32분 뒤 시작' · 프로젝트 칩 · [닫기].
 * 제목·시간·장소는 바로 아래 오늘 일정 줄에 있어 뺀다. 프로젝트 이름이 길면 칩 안에서 말줄임
 */
@Composable
private fun BriefHeadLine(e: CalEvent, link: BriefLink, now: Instant, onPick: () -> Unit, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        BriefWhenLabel(e, now)
        Box(Modifier.weight(1f).padding(start = 8.dp)) { link.place?.let { PlaceChip(it, 28.dp, onPick) } }
        Text(
            "닫기", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Wb.colors.muted,
            modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClickLabel = "이 회의 브리핑 닫기", onClick = onClose).padding(horizontal = 6.dp, vertical = 4.dp),
        )
    }
}

/**
 * 프로젝트 칩(누르면 고르기). 짐작도 확인 상자 없이 바로 쓴다(12/4 결정 — 짐작은 다음에도 같게 나오니 [맞아요]가 필요 없음).
 * 틀렸을 때만 칩을 눌러 고르면 같은 제목 회의에 기억한다
 */
@Composable
private fun PlaceChip(place: Place, height: Dp, onPick: () -> Unit) {
    Row(
        Modifier.heightIn(min = height).clip(PillShape).background(Wb.colors.card).border(1.dp, Wb.colors.borderStrong, PillShape)
            .clickable(onClickLabel = "프로젝트 바꾸기", onClick = onPick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(place.name, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Wb.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Text(" ⌄", fontSize = 11.sp, color = Wb.colors.muted)
    }
}

/** 서랍의 프로젝트 칩 줄 */
@Composable
private fun BriefPlace(link: BriefLink, onPick: () -> Unit) {
    val place = link.place ?: return
    Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp)) { PlaceChip(place, 30.dp, onPick) }
}

/** '정할 것' 한 줄 끝 '보류' 표시(목업 .hchip) */
@Composable
private fun HoldChip() {
    Text(
        "보류", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Wb.colors.muted, maxLines = 1,
        modifier = Modifier.clip(PillShape).background(Wb.colors.surface).border(1.dp, Wb.colors.border, PillShape).padding(horizontal = 8.dp),
    )
}

private val sectionLine: Color @Composable get() = Wb.colors.primary.copy(alpha = 0.14f)

/** 카드 한 줄(목업 .sl): 칸 이름 + 개수 · 가장 급한 것 하나 · 칩 */
@Composable
private fun SumLine(label: String, count: Int, title: String, onClick: () -> Unit, trailing: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 40.dp).clickable(onClickLabel = "전체 보기", onClick = onClick).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.width(86.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = Wb.colors.muted, maxLines = 1)
            Text(" $count", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = Wb.colors.ink)
        }
        Text(title, fontSize = 14.sp, color = Wb.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        trailing()
    }
}

@Composable
private fun SummaryLines(c: BriefContent, today: LocalDate, onAll: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(Wb.colors.card)) {
        HorizontalDivider(color = sectionLine)
        Column(Modifier.padding(top = 4.dp, bottom = 8.dp)) {
            c.mine.firstOrNull()?.let { t ->
                SumLine("내가 할 일", c.mine.size, t.title, onAll) { briefDue(t, today).let { d -> d.short?.let { DueChip(it, d.kind) } } }
            }
            c.ask.firstOrNull()?.let { t ->
                SumLine("물어볼 것", c.ask.size, t.title, onAll) {
                    WhoChip(whoOf(t))
                    briefDue(t, today).let { d -> d.short?.let { DueChip(it, d.kind) } }
                }
            }
            // 보류한 일(DEC-115)이 있으면 그것부터, 없으면 회의록의 안 정한 것
            c.held.firstOrNull()?.let { SumLine("정할 것", c.decideCount, it.title, onAll) { HoldChip() } }
                ?: c.open.firstOrNull()?.let { SumLine("정할 것", c.decideCount, it.text, onAll) }
            c.dec.firstOrNull()?.let { SumLine("지난 결정", c.dec.size, it.text, onAll) }
        }
    }
}

private const val NOTHING_TEXT = "이 프로젝트에는 열린 할 일·결정이 없어요. 준비할 것 없이 들어가도 돼요."

/** 브리핑 테두리 상자(목업 .brief): 옅은 파랑 바탕 + 파랑 테두리 */
@Composable
private fun BriefBox(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(CardShape)
            .background(Wb.colors.primary.copy(alpha = 0.05f).compositeOverCard())
            .border(1.dp, Wb.colors.primary.copy(alpha = 0.28f), CardShape),
        content = content,
    )
}

@Composable
private fun Color.compositeOverCard(): Color {
    val base = Wb.colors.card
    val a = alpha
    return Color(red * a + base.red * (1 - a), green * a + base.green * (1 - a), blue * a + base.blue * (1 - a), 1f)
}

// ── 오늘 탭 ──

/**
 * 오늘 탭 맨 위 자동 카드(목업 ①③): 칸마다 한 줄(개수 + 가장 급한 것) — 오늘 일정이 밀려 내려가지 않게.
 * 줄을 누르면 서랍에 전부(12/4 결정 — 아래 '누르면 전부 보여요' [전체 보기] 줄은 같은 일을 해서 뺌)
 */
@Composable
fun MeetingBriefCard(
    e: CalEvent, link: BriefLink, content: BriefContent, today: LocalDate, now: Instant,
    onClose: () -> Unit, onPick: () -> Unit, onAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BriefBox(modifier) {
        BriefHeadLine(e, link, now, onPick, onClose)
        if (content.empty) NothingToPrepare() else SummaryLines(content, today, onAll)
    }
}

@Composable
private fun NothingToPrepare() {
    HorizontalDivider(color = Wb.colors.border)
    Text(NOTHING_TEXT, fontSize = 14.sp, color = Wb.colors.muted, modifier = Modifier.fillMaxWidth().background(Wb.colors.card).padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 14.dp))
}

/** 어느 프로젝트 회의인지 못 찾았을 때 한 줄(목업 ④): [고르기] · [안 보기] */
@Composable
fun BriefPickRow(e: CalEvent, onPick: () -> Unit, onOff: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().clip(CardShape).background(Wb.colors.card).dashedBorder(Wb.colors.borderStrong, 24.dp)
            .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = Wb.colors.ink)) { append(e.title) }
                    append(" · ${briefStart(e)}")
                },
                fontSize = 14.sp, color = Wb.colors.body, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text("어느 프로젝트 회의인지 고르면 할 일·결정을 모아 드려요", fontSize = 12.sp, lineHeight = 17.sp, color = Wb.colors.muted)
        }
        Pill("고르기", onClick = onPick)
        Text(
            "안 보기", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Wb.colors.muted,
            modifier = Modifier.clip(PillShape).clickable(onClickLabel = "이 제목 회의 브리핑 안 보기", onClick = onOff).padding(horizontal = 4.dp, vertical = 8.dp),
        )
    }
}

// ── 서랍 ──

/** 칸 머리(목업 .sec h4) */
@Composable
private fun Section(title: String, count: Int, content: @Composable ColumnScope.() -> Unit) {
    HorizontalDivider(color = sectionLine)
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 6.dp)) {
        Row(Modifier.padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = Wb.colors.muted)
            Text(" $count", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = Wb.colors.muted)
        }
        content()
    }
}

/** 서랍 한 줄(목업 .it): 왼쪽 표시 · 제목 · 아래 작은 줄 */
@Composable
private fun ItemRow(lead: @Composable () -> Unit, title: String, onClick: (() -> Unit)?, meta: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(vertical = 7.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.padding(top = 2.dp).size(18.dp), contentAlignment = Alignment.Center) { lead() }
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(title, fontSize = 15.sp, lineHeight = 21.sp, color = Wb.colors.ink)
            Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { meta() }
        }
    }
}

@Composable
private fun CheckBoxMark(onClick: () -> Unit) {
    Box(
        Modifier.size(18.dp).clip(RoundedCornerShape(5.dp)).border(1.5.dp, Wb.colors.borderStrong, RoundedCornerShape(5.dp))
            .clickable(onClickLabel = "완료", onClick = onClick),
    )
}

@Composable
private fun CircleMark(text: String, color: Color) {
    Box(Modifier.size(18.dp).clip(CircleShape).background(color.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
        Text(text, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = color)
    }
}

@Composable
private fun SourceLink(n: BriefNote, onOpenRecord: (String, String) -> Unit) {
    Text(
        "${n.source} 회의록 ›", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Wb.colors.link, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.clip(RoundedCornerShape(4.dp)).clickable(onClickLabel = "기록 열기") { onOpenRecord(n.recordId, n.recordTitle) },
    )
}

/** 서랍 칸 전부(목업 ②): 내가 할 일 → 받을 것·물어볼 것 → 이번에 정할 것 → 지난 결정. 빈 칸은 그리지 않는다 */
@Composable
private fun Sections(c: BriefContent, today: LocalDate, onToggle: (TaskRow) -> Unit, onOpenTask: (TaskRow) -> Unit, onOpenRecord: (String, String) -> Unit) {
    if (c.mine.isNotEmpty()) Section("내가 할 일", c.mine.size) {
        c.mine.forEach { t ->
            ItemRow({ CheckBoxMark { onToggle(t) } }, t.title, { onOpenTask(t) }) { briefDue(t, today).let { DueChip(it.text, it.kind) } }
        }
    }
    if (c.ask.isNotEmpty()) Section("받을 것 · 물어볼 것", c.ask.size) {
        c.ask.forEach { t ->
            ItemRow({ CircleMark("?", Wb.colors.info) }, t.title, { onOpenTask(t) }) {
                WhoChip(whoOf(t))
                briefDue(t, today).let { DueChip(it.text, it.kind) }
            }
        }
    }
    // 보류한 일(DEC-115)이 먼저: 보류할 때 적은 것 · '12/7부터'(남이 맡은 일이면 맡은 사람 칩). 줄을 누르면 할 일 서랍
    if (c.decideCount > 0) Section("이번에 정할 것", c.decideCount) {
        c.held.forEach { t ->
            ItemRow({ Icon(WbIcons.Pause, contentDescription = "보류", tint = Wb.colors.muted, modifier = Modifier.size(14.dp)) }, t.title, { onOpenTask(t) }) {
                if (t.ownerKind == "other") WhoChip(whoOf(t))
                Text(
                    listOfNotNull("보류", t.holdNote?.takeIf { it.isNotBlank() }).joinToString(" · "),
                    fontSize = 12.sp, color = Wb.colors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                holdSince(t)?.let { DueChip(it, BriefDueKind.NORMAL) }
            }
        }
        c.open.forEach { n -> ItemRow({ CircleMark("?", Wb.colors.warn) }, n.text, null) { SourceLink(n, onOpenRecord) } }
    }
    if (c.dec.isNotEmpty()) Section("지난 결정", c.dec.size) {
        c.dec.forEach { n ->
            ItemRow({ Icon(WbIcons.Check, contentDescription = null, tint = Wb.colors.good, modifier = Modifier.size(16.dp)) }, n.text, null) { SourceLink(n, onOpenRecord) }
        }
    }
}

/** 서랍 아래 '캘린더에서 보기 ↗'(일정 줄을 누르면 캘린더 앱 대신 서랍이 열리므로 여기서 연다) */
@Composable
private fun CalendarOut(e: CalEvent) {
    val context = LocalContext.current
    Box(
        Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp).fillMaxWidth().heightIn(min = 44.dp).clip(PillShape)
            .background(Wb.colors.surface).border(1.dp, Wb.colors.border, PillShape)
            .clickable { openCalendarAt(context, eventStart(e)) },
        contentAlignment = Alignment.Center,
    ) {
        Text("캘린더에서 보기 ↗", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Wb.colors.ink)
    }
}

/** 일정 줄을 누르면 여는 브리핑 서랍(목업 ②): 칸마다 전부 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BriefSheet(
    e: CalEvent, link: BriefLink, content: BriefContent?, today: LocalDate, now: Instant,
    onPick: () -> Unit, onToggle: (TaskRow) -> Unit, onOpenTask: (TaskRow) -> Unit, onOpenRecord: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Wb.colors.card,
        scrimColor = Color(0x6609141E),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 18.dp)) {
            BriefHead(e, now)
            BriefPlace(link, onPick)
            when {
                content == null -> Text("회의록을 불러오는 중…", fontSize = 14.sp, color = Wb.colors.muted, modifier = Modifier.padding(16.dp))
                content.empty -> NothingToPrepare()
                else -> Sections(content, today, onToggle, onOpenTask, onOpenRecord)
            }
            CalendarOut(e)
        }
    }
}

/** 프로젝트 고르기 서랍(목업 ⑤): 최근 · 프로젝트 · 반복실행 · 그 밖(브리핑 안 보기). 고르면 같은 제목 회의에 기억 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BriefPickSheet(e: CalEvent, current: BriefLink, recent: List<Place>, places: List<Place>, onPick: (Place?) -> Unit, onDismiss: () -> Unit) {
    // 지금 칩에 보이는 곳(고른 것·짐작한 것)에 '✓ 지금'
    val chosen = current.place?.id
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Wb.colors.card,
        scrimColor = Color(0x6609141E),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 18.dp)) {
            Text("어느 프로젝트 회의인가요?", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Wb.colors.ink, modifier = Modifier.padding(top = 4.dp, bottom = 2.dp))
            Text("‘${e.title}’ · 고르면 같은 제목 회의에 기억해요", fontSize = 13.sp, color = Wb.colors.muted, modifier = Modifier.padding(bottom = 8.dp))
            val projects = places.filter { it.type == PlaceType.PROJECT }
            val areas = places.filter { it.type == PlaceType.AREA }
            if (recent.isNotEmpty()) PickGroup("최근", recent, null, onPick)
            if (projects.isNotEmpty()) PickGroup("프로젝트", projects, chosen, onPick)
            if (areas.isNotEmpty()) PickGroup("반복실행", areas, chosen, onPick)
            PickSecTitle("그 밖")
            PickLine("프로젝트 회의가 아니에요 · 브리핑 안 보기", on = current == BriefLink.Off, muted = true) { onPick(null) }
            CalendarOut(e)
        }
    }
}

@Composable
private fun PickSecTitle(text: String) {
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Wb.colors.muted, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
}

@Composable
private fun PickGroup(title: String, list: List<Place>, chosen: String?, onPick: (Place?) -> Unit) {
    PickSecTitle(title)
    list.forEach { p -> PickLine(p.name, on = p.id == chosen) { onPick(p) } }
}

@Composable
private fun PickLine(text: String, on: Boolean, muted: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp))
            .background(if (on) Wb.colors.primary.copy(alpha = 0.10f) else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text, fontSize = 15.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
            color = if (muted) Wb.colors.muted else Wb.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        if (on) {
            Spacer(Modifier.width(8.dp))
            Text("✓ 지금", fontSize = 12.sp, color = Wb.colors.muted)
        }
    }
}

/** 오늘 일정 줄 오른쪽 표시(목업 .bf): 브리핑 = 파랑 알약, 프로젝트? = 회색 테두리 알약 */
@Composable
internal fun EventTagPill(tag: EventTag) {
    val ask = tag == EventTag.ASK
    Text(
        if (ask) "프로젝트?" else "브리핑", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
        color = if (ask) Wb.colors.muted else Wb.colors.primary,
        modifier = Modifier.padding(start = 8.dp).clip(PillShape)
            .background(if (ask) Wb.colors.surface else Wb.colors.primary.copy(alpha = 0.10f))
            .let { if (ask) it.border(1.dp, Wb.colors.border, PillShape) else it }
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}
