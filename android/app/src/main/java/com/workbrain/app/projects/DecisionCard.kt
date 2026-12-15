package com.workbrain.app.projects

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.workbrain.app.data.DecisionLine
import com.workbrain.app.data.Decisions
import com.workbrain.app.data.ProjectDecisions
import com.workbrain.app.data.ProjectRow
import com.workbrain.app.ui.ControlShape
import com.workbrain.app.ui.MockCard
import com.workbrain.app.ui.Note
import com.workbrain.app.ui.PrimaryButton
import com.workbrain.app.ui.SecondaryButton
import com.workbrain.app.ui.Wb
import com.workbrain.app.ui.WbIcons
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/*
 * 프로젝트 상세 '결정·미결' 카드(FR-18 1단계, DEC-125, Design §3.25, 목업 workbrain-decisions-android.html ①③④⑥ — 웹 components/DecisionCard.tsx와 같게).
 * '현재 상태' 카드 아래: 정한 것(✓)·아직 안 정한 것(○), 칸마다 5줄 + '더 보기 (N)', 대기 제안 → 검토함, 지난 줄 → 아래 서랍.
 * 줄을 누르면 서랍: 근거 문장·바뀐 이력·[회의록 보기]·[고치기]. 줄도 대기 제안도 없으면 카드를 숨긴다. 아카이브한 프로젝트는 읽기만
 */

private const val BODY_MAX = 300
private val QuoteShape = RoundedCornerShape(10.dp)

@Composable
fun DecisionCard(project: ProjectRow, onOpenRecord: (recordId: String, title: String) -> Unit, onOpenReview: () -> Unit) {
    val scope = rememberCoroutineScope()
    // null = 읽는 중(카드를 그리지 않음 — 빈 카드가 깜빡이지 않게)
    var data by remember(project.id) { mutableStateOf<ProjectDecisions?>(null) }
    var failed by remember(project.id) { mutableStateOf(false) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var expanded by remember(project.id) { mutableStateOf(setOf<String>()) }
    var openedId by remember(project.id) { mutableStateOf<String?>(null) }
    var editing by remember(project.id) { mutableStateOf<DecisionLine?>(null) }
    var showPast by remember(project.id) { mutableStateOf(false) }
    var message by remember(project.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(project.id, reloadKey) {
        runCatching { Decisions.load(project.id) }.onSuccess { data = it; failed = false }.onFailure { failed = true }
    }

    if (failed && data == null) {
        MockCard { Note("결정·미결을 불러오지 못했어요. 인터넷 연결을 확인해 주세요.", Modifier.padding(20.dp)) }
        return
    }
    val d = data ?: return
    val card = DecisionRules.card(d.lines)
    val pending = DecisionRules.pendingText(d.pending)
    if (card.decisions.isEmpty() && card.opens.isEmpty() && pending == null) return

    MockCard {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
            // 머리 '결정 N 미결 N'(목업 .ch)
            Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("결정", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Wb.colors.muted)
                Text("  ${card.decisions.size}", fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = Wb.colors.ink)
                Text("     미결", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Wb.colors.muted)
                Text("  ${card.opens.size}", fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = Wb.colors.ink)
            }
            listOf("decision" to card.decisions, "open" to card.opens).forEachIndexed { i, (which, rows) ->
                Text(
                    if (which == "open") "아직 안 정한 것" else "정한 것",
                    fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Wb.colors.muted,
                    modifier = Modifier.padding(top = if (i == 0) 0.dp else 10.dp, bottom = 2.dp),
                )
                if (rows.isEmpty()) Note("없어요", Modifier.padding(vertical = 8.dp))
                val shown = if (which in expanded) rows else rows.take(DECISION_CARD_ROWS)
                shown.forEachIndexed { j, l ->
                    if (j > 0) HorizontalDivider(color = Wb.colors.border)
                    DecisionRowLine(l, DecisionRules.lineMeta(d.lines, l)) { openedId = l.id }
                }
                if (rows.size > DECISION_CARD_ROWS && which !in expanded) {
                    LinkLine("더 보기 (${rows.size - DECISION_CARD_ROWS})") { expanded = expanded + which }
                }
            }
            // 대기 제안 → 검토함(목업 .pend)
            pending?.let { p ->
                FootRow(onClick = onOpenReview, link = "검토함 ›") {
                    Text(
                        buildAnnotatedString {
                            p.meeting?.let { withStyle(SpanStyle(color = Wb.colors.ink, fontWeight = FontWeight.Bold)) { append(it) } }
                            append(p.rest)
                        },
                        fontSize = 13.sp, color = Wb.colors.body, modifier = Modifier.weight(1f),
                    )
                }
            }
            DecisionRules.pastText(card)?.let { text ->
                FootRow(onClick = { showPast = true }, link = "보기 ›") {
                    Text(text, fontSize = 13.sp, color = Wb.colors.muted, modifier = Modifier.weight(1f))
                }
            }
            message?.let { Text(it, fontSize = 13.sp, color = Wb.colors.muted, modifier = Modifier.padding(top = 8.dp)) }
        }
    }

    d.lines.firstOrNull { it.id == openedId }?.let { line ->
        DecisionSheet(
            line, d.lines, archived = project.archived,
            onDismiss = { openedId = null },
            onOpenRecord = { id -> openedId = null; onOpenRecord(id, line.meetingTitle ?: "회의록") },
            onEdit = { openedId = null; editing = line },
        )
    }
    editing?.let { line ->
        DecisionEditSheet(
            line,
            onDismiss = { editing = null },
            onDone = { result -> editing = null; message = DecisionRules.editResultText(result); reloadKey++ },
            save = { body -> Decisions.edit(line.id, body, line.version) },
            scope = scope,
        )
    }
    if (showPast) PastSheet(DecisionRules.pastLines(d.lines)) { showPast = false }
}

/** 카드 줄 하나(목업 .dr): ✓/○ + 글 + 회색 '날짜 · 회의 · …' */
@Composable
private fun DecisionRowLine(l: DecisionLine, meta: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(
            if (l.isOpen) WbIcons.Open else WbIcons.Check,
            contentDescription = if (l.isOpen) "미결" else "결정",
            tint = if (l.isOpen) Wb.colors.muted else Wb.colors.ink,
            modifier = Modifier.padding(top = 3.dp).size(16.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(l.body, fontSize = 14.sp, lineHeight = 21.sp, color = Wb.colors.ink)
            Text(meta, fontSize = 12.sp, color = Wb.colors.muted, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
private fun LinkLine(text: String, onClick: () -> Unit) {
    Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Wb.colors.link, modifier = Modifier.clickable(onClick = onClick).padding(vertical = 6.dp))
}

/** 카드 맨 아래 줄(목업 .pend): 위 선 + 글 + 오른쪽 파란 링크. 줄 전체가 눌린다 */
@Composable
private fun FootRow(onClick: () -> Unit, link: String, content: @Composable RowScope.() -> Unit) {
    HorizontalDivider(color = Wb.colors.border, modifier = Modifier.padding(top = 8.dp))
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(top = 10.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        content()
        Text(link, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Wb.colors.link)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DecisionBottomSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Wb.colors.card,
        scrimColor = Color(0x6609141E),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 16.dp), content = content)
    }
}

@Composable
private fun SheetLabel(text: String) {
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Wb.colors.muted, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
}

/** 줄을 누른 서랍(목업 ④): 머리 · 글(크게) · 회의에서 나온 말 · 바뀐 이력 · [회의록 보기 ›] · [고치기] */
@Composable
private fun DecisionSheet(
    line: DecisionLine,
    lines: List<DecisionLine>,
    archived: Boolean,
    onDismiss: () -> Unit,
    onOpenRecord: (String) -> Unit,
    onEdit: () -> Unit,
) {
    DecisionBottomSheet(onDismiss) {
        Text(DecisionRules.sheetHead(line), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Wb.colors.muted)
        Text(line.body, fontSize = 17.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold, color = Wb.colors.ink, modifier = Modifier.padding(top = 4.dp))
        line.quote?.trim()?.takeIf(String::isNotEmpty)?.let { q ->
            SheetLabel("회의에서 나온 말")
            Text("‘$q’", fontSize = 13.sp, color = Wb.colors.body, modifier = Modifier.fillMaxWidth().clip(QuoteShape).background(Wb.colors.surface).padding(horizontal = 10.dp, vertical = 8.dp))
        }
        val history = DecisionRules.historyRows(lines, line)
        if (history.isNotEmpty()) {
            SheetLabel("바뀐 이력")
            history.forEach { h ->
                Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(h.date, fontSize = 13.sp, color = Wb.colors.muted, modifier = Modifier.width(42.dp))
                    Text(
                        buildAnnotatedString {
                            if (h.struck) withStyle(SpanStyle(color = Wb.colors.muted, textDecoration = TextDecoration.LineThrough)) { append(h.text) }
                            else append(h.text)
                            h.note?.let { append(" · $it") }
                        },
                        fontSize = 13.sp, color = Wb.colors.body, modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            line.sourceRecordId?.let { id ->
                TextButton(onClick = { onOpenRecord(id) }) { Text("회의록 보기 ›", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Wb.colors.link) }
            }
            Spacer(Modifier.weight(1f))
            if (!archived) TextButton(onClick = onEdit) { Text("고치기", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Wb.colors.body) }
        }
    }
}

/** 고치기 서랍(목업 ⑥): 머리 · 글 칸(300자) · 안내 · [지우기](한 번 묻기) · [취소] · [저장] */
@Composable
private fun DecisionEditSheet(
    line: DecisionLine,
    onDismiss: () -> Unit,
    onDone: (result: String?) -> Unit,
    save: suspend (body: String?) -> String,
    scope: CoroutineScope,
) {
    var text by remember(line.id) { mutableStateOf(line.body) }
    var busy by remember { mutableStateOf(false) }
    var askDelete by remember { mutableStateOf(false) }
    val trimmed = text.replace(Regex("\\s+"), " ").trim()
    fun send(body: String?) {
        busy = true
        // 통신 실패는 null(카드에 '고치지 못했어요…')
        scope.launch { val result = runCatching { save(body) }.getOrNull(); busy = false; onDone(result) }
    }
    DecisionBottomSheet(onDismiss) {
        Text(DecisionRules.editHead(line), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Wb.colors.muted, modifier = Modifier.padding(bottom = 8.dp))
        OutlinedTextField(
            text, { text = it.take(BODY_MAX) }, minLines = 3,
            shape = ControlShape, modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
        )
        Note("고친 글은 바뀐 이력에 ‘직접 고침’으로 남아요.", Modifier.padding(top = 6.dp))
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { askDelete = true }, enabled = !busy) { Text("지우기", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Wb.colors.crit) }
            Spacer(Modifier.weight(1f))
            SecondaryButton("취소", enabled = !busy, onClick = onDismiss, modifier = Modifier.height(44.dp))
            PrimaryButton(if (busy) "저장 중…" else "저장", enabled = !busy && trimmed.isNotEmpty(), onClick = { send(trimmed) })
        }
    }
    if (askDelete) {
        AlertDialog(
            onDismissRequest = { askDelete = false },
            title = { Text("이 줄 지우기") },
            text = { Text("지우면 목록에서 빠져요.") },
            confirmButton = { TextButton(onClick = { askDelete = false; send(null) }) { Text("지우기", color = Wb.colors.crit) } },
            dismissButton = { TextButton(onClick = { askDelete = false }) { Text("취소") } },
        )
    }
}

/** 지난 결정 · 해결된 미결 목록(카드 맨 아래 '보기 ›') */
@Composable
private fun PastSheet(rows: List<DecisionLine>, onDismiss: () -> Unit) {
    DecisionBottomSheet(onDismiss) {
        Text("지난 결정 · 해결된 미결", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Wb.colors.ink, modifier = Modifier.padding(bottom = 6.dp))
        rows.forEachIndexed { i, l ->
            if (i > 0) HorizontalDivider(color = Wb.colors.border)
            Column(Modifier.padding(vertical = 8.dp)) {
                Text(l.body, fontSize = 14.sp, color = Wb.colors.muted, textDecoration = TextDecoration.LineThrough)
                Note(DecisionRules.pastMeta(l), Modifier.padding(top = 2.dp))
            }
        }
    }
}
