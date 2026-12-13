package com.workbrain.app.review

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.clip
import com.workbrain.app.ui.PillShape
import com.workbrain.app.ui.Tone
import com.workbrain.app.ui.WbIcons
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.size
import com.workbrain.app.ui.Wb
import com.workbrain.app.ui.WbCard
import com.workbrain.app.ui.WbChip
import com.workbrain.app.ui.dueLabel
import com.workbrain.app.ui.dueTone
import com.workbrain.app.ui.ownerLabel
import com.workbrain.app.ui.ownerTone
import com.workbrain.app.tasks.RecipientsChip
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

fun JsonObject.str(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull

/** 후보의 받는 사람(DEC-77). 배열이 아니면 빈 목록 */
fun JsonObject.recipients(): List<String> =
    (this["recipients"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }

/** 담당을 말한 사람 기준으로 정했는지(DEC-76, 처리 함수가 남김). 사용자가 담당을 고치면 지운다 */
fun JsonObject.ownerBySpeaker(): Boolean = str("owner_basis") == "speaker"

/** 후보 담당 옆 작은 표시 + '→ 받는 사람' 칩. 받는 사람 칩은 onRecipients가 있을 때만 눌린다 */
@Composable
fun CandidateExtraChips(after: JsonObject, onRecipients: (() -> Unit)?) {
    if (after.ownerBySpeaker()) WbChip("말한 사람 기준", Tone.Mute)
    RecipientsChip(after.recipients(), onRecipients)
}

/**
 * 할 일 후보 카드(기록 상세·검토함 공용). 체크한 것만 추가된다.
 * onChecked가 null이면 이미 처리된 후보(추가됨·버림)라 상태 칩만 보인다.
 * after는 사용자가 고친 값이 있으면 그것을 덮은 값이다(edited=true면 '고침' 칩).
 * onEdit이 있으면 제목·담당 뱃지·기한 뱃지를 눌러 그 칸만 바로 고친다(Q3, 메모 v1.2 8번).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CandidateCard(
    after: JsonObject,
    rationale: String,
    status: String,
    checked: Boolean,
    onChecked: ((Boolean) -> Unit)?,
    source: String? = null,
    onOpenSource: (() -> Unit)? = null,
    edited: Boolean = false,
    onEdit: ((CandidateField) -> Unit)? = null,
    /** 기존 할 일 변경 제안이면 바뀌기 전 값(DEC-38). after에는 바뀌는 칸만 있다 */
    before: JsonObject? = null,
    /** 상태 칩 뒤에 붙는 칩(예: '미룸 11/05(목)', '11/03 처리', FR-28) */
    badges: List<Pair<String, Tone>> = emptyList(),
    /** 근거 문장 위 작은 안내(예: 미룬 후보의 근거·음성 보관 기한, Design §3.7) */
    footnote: String? = null,
    /** Claude가 짐작한 곳(DEC-121): 점선 칩 '{곳} · 제안'. 누르지 않는다(곳은 아래 '추가할 곳'으로 바꿈) */
    suggestedPlace: String? = null,
    /** 곳 칸 → 이름(Claude 고치기 제안의 '곳' 줄) */
    placeName: (JsonObject) -> String = { "" },
) {
    val ambiguous = after["due_ambiguous"]?.jsonPrimitive?.booleanOrNull == true
    val due = dueLabel(after.str("due_date"), after.str("due_time"), ambiguous, after.str("due_text"))
    val changes = before?.let { changeLines(it, after, placeName) }
    // 누를 수 있는 뱃지는 끝에 ▾를 붙여 고칠 수 있음을 보인다
    @Composable
    fun EditableChip(text: String, tone: Tone, field: CandidateField) {
        if (onEdit == null) WbChip(text, tone)
        else WbChip("$text ▾", tone, Modifier.clip(PillShape).clickable { onEdit(field) })
    }
    WbCard(padding = PaddingValues(start = 4.dp, end = 14.dp, top = 6.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            if (onChecked != null) {
                Checkbox(
                    checked = checked,
                    onCheckedChange = onChecked,
                    colors = CheckboxDefaults.colors(checkedColor = Wb.colors.primary, uncheckedColor = Wb.colors.borderStrong),
                )
            } else {
                Spacer(Modifier.width(14.dp))
            }
            Column(Modifier.weight(1f).padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val title = (before ?: after).str("title").orEmpty()
                if (onEdit == null) {
                    Text(title, style = MaterialTheme.typography.titleSmall, color = Wb.colors.ink)
                } else {
                    Row(Modifier.clickable { onEdit(CandidateField.Title) }, verticalAlignment = Alignment.CenterVertically) {
                        Text(title, style = MaterialTheme.typography.titleSmall, color = Wb.colors.ink, modifier = Modifier.weight(1f, fill = false))
                        Icon(WbIcons.Pencil, contentDescription = "제목 고치기", tint = Wb.colors.muted, modifier = Modifier.padding(start = 4.dp).size(14.dp))
                    }
                }
                // 고치기 제안은 '기존 할 일 변경' 칩 없이 아래 전 → 후 줄로 알아본다(DEC-124 ①). 칩 줄이 비면 빈 줄 간격이 생기지 않게 그리지 않는다
                if (changes == null || edited || status != "pending" || badges.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (changes == null) {
                            EditableChip(ownerLabel(after.str("owner_kind"), after.str("assignee")), ownerTone(after.str("owner_kind")), CandidateField.Owner)
                            when {
                                due != null -> EditableChip(due, dueTone(ambiguous), CandidateField.Due)
                                // 기한이 없으면 고칠 수 있을 때만 '+ 기한'으로 넣을 자리를 보인다
                                onEdit != null -> WbChip("+ 기한", Tone.Mute, Modifier.clip(PillShape).clickable { onEdit(CandidateField.Due) })
                            }
                            suggestedPlace?.let { SuggestedPlaceChip(it) }
                            // 검토함에서는 보기만 한다. 받는 사람은 기록 상세나 추가한 뒤 할 일 줄에서 고친다
                            CandidateExtraChips(after, null)
                        }
                        if (edited) WbChip("고침", Tone.Info)
                        when (status) {
                            "pending" -> Unit
                            "approved" -> WbChip("추가됨", Tone.Good)
                            "rejected" -> WbChip("버림", Tone.Mute)
                            else -> WbChip("확인 필요", Tone.Crit)
                        }
                        badges.forEach { (text, tone) -> WbChip(text, tone) }
                    }
                }
                changes?.forEach { ChangeLineRow(it) }
                footnote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Wb.colors.muted) }
                Text(
                    "“$rationale”",
                    style = MaterialTheme.typography.bodySmall,
                    color = Wb.colors.muted,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                source?.let { LinkText(it, WbIcons.Document, onOpenSource) }
            }
        }
    }
}

/** 카드 아래 작은 파란 링크(아이콘 + 글자) */
@Composable
private fun LinkText(text: String, icon: ImageVector, onClick: (() -> Unit)?) {
    Row(
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick).padding(vertical = 4.dp) else Modifier.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Wb.colors.link, modifier = Modifier.size(16.dp))
        Text(
            " $text",
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = Wb.colors.link,
        )
    }
}

/** Claude가 짐작한 곳 점선 칩 '📁 {곳} · 제안'(목업 workbrain-review-claude-android.html) */
@Composable
private fun SuggestedPlaceChip(name: String) {
    Row(
        Modifier.border(1.dp, Wb.colors.borderStrong, PillShape).padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(WbIcons.Folder, contentDescription = null, tint = Wb.colors.body, modifier = Modifier.size(13.dp))
        Text(" $name · 제안", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = Wb.colors.body)
    }
}

private val PRIORITY_NAME = mapOf(1 to "높음", 2 to "보통", 3 to "낮음")

/** 변경 제안의 바뀐 칸 하나: 칸 이름 · 전 값 · 후 값 */
internal data class ChangeLine(val label: String, val from: String, val to: String)

/**
 * 바뀐 칸 한 줄(DEC-124 ②): 회색 칸 이름 + 취소선 그은 회색 전 값 → 진한 후 값. 초록 알약은 쓰지 않는다
 * (화면에 초록 알약이 많아져서, 12/13 사용자). 긴 제목 변경도 줄바꿈되게 전·후를 한 글 덩어리로 그린다
 */
@Composable
private fun ChangeLineRow(line: ChangeLine) {
    Row(verticalAlignment = Alignment.Top) {
        Text(line.label, style = MaterialTheme.typography.bodyMedium, color = Wb.colors.muted, modifier = Modifier.width(44.dp))
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = Wb.colors.muted, textDecoration = TextDecoration.LineThrough)) { append(line.from) }
                withStyle(SpanStyle(color = Wb.colors.muted)) { append("  →  ") }
                withStyle(SpanStyle(color = Wb.colors.ink, fontWeight = FontWeight.SemiBold)) { append(line.to) }
            },
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * 변경 제안의 바뀐 칸만 전후로: 곳 '정리 안 됨 → AI 상담', 담당 '팔로업 · 박지연 → 팔로업 · 박지훈', 기한 '10/23(금) → 10/27(화)'.
 * 녹음 변경 제안은 after에 바뀌는 칸만 있고, Claude 고치기 제안(DEC-121)은 전후 모두 칸 묶음 전체라 값을 견줘 같은 칸은 뺀다
 */
internal fun changeLines(before: JsonObject, after: JsonObject, placeName: (JsonObject) -> String): List<ChangeLine> = buildList {
    fun line(label: String, has: Boolean, read: (JsonObject) -> String) {
        if (!has) return
        val from = read(before)
        val to = read(after)
        if (from != to) add(ChangeLine(label, from, to))
    }
    line("곳", "project_id" in after || "area_id" in after, placeName)
    line("제목", "title" in after) { it.str("title").orEmpty() }
    line("담당", "owner_kind" in after) { ownerLabel(it.str("owner_kind"), it.str("assignee")) }
    line("기한", "due_date" in after) {
        dueLabel(it.str("due_date"), it.str("due_time"), it["due_ambiguous"]?.jsonPrimitive?.booleanOrNull == true, it.str("due_text")) ?: "없음"
    }
    line("중요도", "priority" in after) { PRIORITY_NAME[it.str("priority")?.toIntOrNull() ?: 2] ?: "보통" }
}
