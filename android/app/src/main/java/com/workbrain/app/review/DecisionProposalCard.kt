package com.workbrain.app.review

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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.workbrain.app.data.InboxRow
import com.workbrain.app.projects.DecisionRules
import com.workbrain.app.ui.Tone
import com.workbrain.app.ui.Wb
import com.workbrain.app.ui.WbCard
import com.workbrain.app.ui.WbChip

/**
 * 검토함 결정·미결 제안 한 줄(FR-18, Design §3.25, 목업 workbrain-decisions-android.html ②⑤ — 웹 components/DecisionProposalRow.tsx와 같게):
 * 종류 이름(회색) · (해결·바꿈·이력) 옛 글 취소선 + 설명 · ↓ · 새 글 진하게 · 근거 한 줄(지난 회의 정리는 'M/D · 회의 제목').
 * 결정 줄은 고칠 칸이 없다(글이 틀리면 반영 뒤 프로젝트 서랍 [고치기]). onChecked가 null이면 처리한 제안(상태 칩만)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DecisionProposalCard(
    row: InboxRow,
    checked: Boolean,
    onChecked: ((Boolean) -> Unit)?,
    /** 상태 칩 뒤에 붙는 칩(예: '미룸 11/05(목)', '11/03 처리') */
    badges: List<Pair<String, Tone>> = emptyList(),
    /** 근거 문장 위 작은 안내(미룬 제안의 근거 보관 기한) */
    footnote: String? = null,
) {
    val kind = DecisionRules.proposalKind(row.after)
    val old = DecisionRules.oldLine(row.after, row.before)
    val body = row.after.str("body").orEmpty()
    val note = if (row.isCatchup) DecisionRules.meetingNote(row.after) else row.quote?.trim()?.takeIf(String::isNotEmpty)?.let { "“$it”" }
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
            Column(Modifier.weight(1f).padding(top = 12.dp)) {
                Text(DecisionRules.kindLabel(kind, row.isCatchup), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Wb.colors.muted)
                if (row.status != "pending" || badges.isNotEmpty()) {
                    FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        when (row.status) {
                            "pending" -> Unit
                            "approved" -> WbChip("반영됨", Tone.Good)
                            "rejected" -> WbChip("버림", Tone.Mute)
                            "conflict" -> WbChip("충돌로 닫힘", Tone.Mute)
                            else -> WbChip("확인 필요", Tone.Crit)
                        }
                        badges.forEach { (text, tone) -> WbChip(text, tone) }
                    }
                }
                old?.let { o ->
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(o.text) }
                            withStyle(SpanStyle(fontSize = 12.sp)) { append(" · ${o.note}") }
                        },
                        fontSize = 14.sp, lineHeight = 20.sp, color = Wb.colors.muted, modifier = Modifier.padding(top = 2.dp),
                    )
                    Text("↓", fontSize = 13.sp, color = Wb.colors.muted, modifier = Modifier.padding(vertical = 2.dp))
                }
                Text(body, fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = Wb.colors.ink, modifier = Modifier.padding(top = if (old == null) 2.dp else 0.dp))
                footnote?.let { Text(it, fontSize = 12.sp, color = Wb.colors.muted, modifier = Modifier.padding(top = 4.dp)) }
                note?.let {
                    Text(
                        it, fontSize = if (row.isCatchup) 12.sp else 13.sp, color = Wb.colors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = if (row.isCatchup) 3.dp else 5.dp),
                    )
                }
            }
        }
    }
}
