package com.workbrain.app.review

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.workbrain.app.record.KnowledgeEdit
import com.workbrain.app.record.KnowledgeLine
import com.workbrain.app.record.KnowledgeRules
import com.workbrain.app.record.KnowledgeTopic
import com.workbrain.app.tasks.focusFlash
import com.workbrain.app.ui.ControlShape
import com.workbrain.app.ui.LineBottomSheet
import com.workbrain.app.ui.LineSheetLabel
import com.workbrain.app.ui.Note
import com.workbrain.app.ui.PrimaryButton
import com.workbrain.app.ui.QuoteBox
import com.workbrain.app.ui.SecondaryButton
import com.workbrain.app.ui.Wb
import com.workbrain.app.ui.WbCard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/*
 * 업무 메모의 '업무 지식'(FR-35, DEC-126, Design §3.26, 목업 workbrain-work-memo-android.html ②~④ — 웹 components/KnowledgeView.tsx와 같게):
 * 주제별 카드에 한 줄씩, 검토 없이 저장된 상태. 줄을 누르면 근거 문장 서랍 → [고치기] 서랍(글 고치기·지우기)
 */

/**
 * 검색에서 누른 지식 줄(목업 ⑦): 기록 상세가 '업무 지식'에서 그 줄이 든 카드까지 내려 칠한 뒤 비운다.
 * 화면마다 인자로 내려보내지 않으려고 화면 밖 신호로 둔다(TaskFocus와 같은 방식)
 */
object KnowledgeFocus {
    private val _pending = MutableStateFlow<String?>(null)
    val pending: StateFlow<String?> = _pending

    fun request(lineId: String) { _pending.value = lineId }

    fun consume(lineId: String) { if (_pending.value == lineId) _pending.value = null }
}

/** 목록 안 차례: 요약 줄(0) 다음 주제 카드가 1부터. 검색에서 누른 줄은 '주제 차례 + 이 값'으로 내린다 */
const val KNOWLEDGE_FIRST_TOPIC_INDEX = 1

/**
 * 기록 상세 목록에 넣는 '업무 지식' 칸. ready = 정리가 끝났는지(끝나기 전에는 '찾지 못했어요' 대신 기다림 글),
 * note = 맨 아래 작은 글(앱으로 올린 기록만 전사·보관 안내), flashId = 검색에서 와서 칠할 줄
 */
fun LazyListScope.knowledgeItems(
    lines: List<KnowledgeLine>,
    ready: Boolean,
    note: String?,
    flashId: String?,
    onOpen: (KnowledgeLine) -> Unit,
) {
    if (lines.isEmpty()) {
        item(key = "k-empty") {
            Text(
                if (ready) "이 대화에서 업무 지식을 찾지 못했어요" else "정리가 끝나면 업무 지식이 여기에 보여요",
                fontSize = 15.sp, color = Wb.colors.muted, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
            )
        }
        return
    }
    val topics = KnowledgeRules.group(lines)
    item(key = "k-sum") { KnowledgeSummary(topics.size, lines.size) }
    items(topics, key = { "k-topic-${it.order}" }) { t -> TopicCard(t, flashId, onOpen) }
    note?.let { item(key = "k-note") { Note(it, Modifier.padding(horizontal = 4.dp)) } }
}

/** '바로 저장했어요 · 주제 N · 줄 N'(숫자만 진하게) · 오른쪽 '줄을 누르면 근거 문장' */
@Composable
private fun KnowledgeSummary(topics: Int, lines: Int) {
    val strong = SpanStyle(fontWeight = FontWeight.Bold, color = Wb.colors.ink)
    Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            buildAnnotatedString {
                append("바로 저장했어요 · 주제 ")
                withStyle(strong) { append("$topics") }
                append(" · 줄 ")
                withStyle(strong) { append("$lines") }
            },
            fontSize = 13.sp, color = Wb.colors.muted, modifier = Modifier.weight(1f),
        )
        Text("줄을 누르면 근거 문장", fontSize = 13.sp, color = Wb.colors.muted, maxLines = 1)
    }
}

@Composable
private fun TopicCard(topic: KnowledgeTopic, flashId: String?, onOpen: (KnowledgeLine) -> Unit) {
    WbCard(padding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 6.dp)) {
        Text(topic.topic, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = Wb.colors.ink, modifier = Modifier.padding(bottom = 2.dp))
        topic.lines.forEachIndexed { i, l ->
            if (i > 0) HorizontalDivider(color = Wb.colors.border)
            Row(
                Modifier.fillMaxWidth()
                    // 검색에서 온 줄: 할 일 검색과 같은 형광펜 깜빡임(TaskFocus, 11/12 사용자)
                    .focusFlash(l.id, l.id == flashId, Wb.colors.highlight)
                    .clickable(onClickLabel = "근거 문장 보기") { onOpen(l) }
                    .padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.padding(top = 9.dp).size(6.dp).background(Wb.colors.borderStrong, CircleShape))
                Text(lineText(l), fontSize = 14.5.sp, lineHeight = 22.sp, color = Wb.colors.ink)
            }
        }
    }
}

/** 줄 글: '(확인 필요)'·'(확인 전)'은 작은 경고 색, 직접 고친 줄은 끝에 작게 '직접 고침' */
@Composable
private fun lineText(line: KnowledgeLine): AnnotatedString {
    val mark = SpanStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Wb.colors.warn)
    val edited = SpanStyle(fontSize = 11.5.sp, color = Wb.colors.muted)
    return buildAnnotatedString {
        KnowledgeRules.splitMarks(line.body).forEachIndexed { i, p ->
            if (i > 0) append(" ")
            if (p.mark) withStyle(mark) { append(p.text) } else append(p.text)
        }
        if (line.editedAt != null) withStyle(edited) { append("  직접 고침") }
    }
}

/** 줄 서랍(목업 ③): '업무 지식 · 주제' · 글(크게) · 대화에서 나온 말 · 'M/D · 기록 제목' · [고치기] */
@Composable
fun KnowledgeLineSheet(line: KnowledgeLine, source: String, onDismiss: () -> Unit, onEdit: () -> Unit) {
    LineBottomSheet(onDismiss) {
        Text("업무 지식 · ${line.topic}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Wb.colors.muted)
        Text(line.body, fontSize = 17.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold, color = Wb.colors.ink, modifier = Modifier.padding(top = 4.dp))
        LineSheetLabel("대화에서 나온 말")
        QuoteBox(line.quote)
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(source, fontSize = 13.sp, color = Wb.colors.muted, modifier = Modifier.weight(1f))
            TextButton(onClick = onEdit) { Text("고치기", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Wb.colors.body) }
        }
    }
}

/**
 * 고치기 서랍(목업 ④): 머리 · 글 칸(300자) · 안내 · [지우기](한 번 묻기) · [취소] · [저장].
 * onSave(null) = 지우기. 저장 중(busy)에는 버튼을 막고, 끝나면 부른 쪽이 서랍을 닫는다
 */
@Composable
fun KnowledgeEditSheet(line: KnowledgeLine, busy: Boolean, onDismiss: () -> Unit, onSave: (body: String?) -> Unit) {
    var text by remember(line.id) { mutableStateOf(line.body) }
    var askDelete by remember { mutableStateOf(false) }
    val checked = KnowledgeRules.checkEdit(line.body, text)
    LineBottomSheet(onDismiss) {
        Text("업무 지식 고치기 · ${line.topic}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Wb.colors.muted, modifier = Modifier.padding(bottom = 8.dp))
        OutlinedTextField(
            text, { text = it.take(KnowledgeRules.BODY_MAX) }, minLines = 3,
            shape = ControlShape, modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
        )
        Note("고친 줄에는 작게 ‘직접 고침’이 붙고, 근거 문장은 그대로 남아요.", Modifier.padding(top = 6.dp))
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { askDelete = true }, enabled = !busy) { Text("지우기", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Wb.colors.crit) }
            Spacer(Modifier.weight(1f))
            SecondaryButton("취소", enabled = !busy, onClick = onDismiss, modifier = Modifier.height(44.dp))
            PrimaryButton(
                if (busy) "저장 중…" else "저장",
                enabled = !busy && checked is KnowledgeEdit.Ok,
                onClick = { (checked as? KnowledgeEdit.Ok)?.let { onSave(it.body) } },
            )
        }
    }
    if (askDelete) {
        AlertDialog(
            onDismissRequest = { askDelete = false },
            title = { Text("이 줄 지우기") },
            text = { Text("업무 지식에서 이 줄을 지워요. 되돌릴 수 없어요.") },
            confirmButton = { TextButton(onClick = { askDelete = false; onSave(null) }) { Text("지우기", color = Wb.colors.crit) } },
            dismissButton = { TextButton(onClick = { askDelete = false }) { Text("취소") } },
        )
    }
}
