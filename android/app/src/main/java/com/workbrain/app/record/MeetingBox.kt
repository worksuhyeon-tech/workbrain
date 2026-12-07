package com.workbrain.app.record

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.workbrain.app.tasks.CalEvent
import com.workbrain.app.ui.ControlShape
import com.workbrain.app.ui.Wb
import com.workbrain.app.ui.WbIcons

/** 녹음 화면 일정 칸에 그릴 것(FR-24b, Design §3.17 — 12/7 덜어내기: 두 줄) */
sealed interface MeetingView {
    /** 대기 중: 다음 녹음에 쓸 일정 미리 보기(채우지는 않음) */
    data class Preview(val e: CalEvent) : MeetingView
    /** 녹음 중: 일정에서 채운 것 */
    data class Used(val use: MeetingUse) : MeetingView
    /** 이 시각 일정이 여럿 — 어느 회의인지 고르기 */
    data class Choose(val events: List<CalEvent>) : MeetingView
    /** 안 쓰기로 함 — 다시 쓰기 글자 버튼만 */
    data object Off : MeetingView
}

/**
 * 녹음 화면 상태 → 일정 칸. 대기 중(sessionState null)은 다음 녹음에 정한 것(next)으로, 녹음 중은 그 녹음 메타로.
 * 맞는 일정이 없으면 null(칸을 그리지 않음). 녹음 중 일정 하나가 아직 안 채워졌으면(채우는 중) 그리지 않는다
 */
fun meetingView(candidates: List<CalEvent>, sessionState: MeetingState?, next: RecordingMeeting.Next?): MeetingView? {
    if (sessionState is MeetingState.Used) return MeetingView.Used(sessionState.use)
    if (candidates.isEmpty()) return null
    if (sessionState != null) {
        return when {
            sessionState == MeetingState.Off -> MeetingView.Off
            candidates.size >= 2 -> MeetingView.Choose(candidates)
            else -> null
        }
    }
    if (next == RecordingMeeting.Next.Off) return MeetingView.Off
    if (candidates.size == 1) return MeetingView.Preview(candidates.single())
    val picked = (next as? RecordingMeeting.Next.Pick)?.let { p -> candidates.firstOrNull { it.id == p.eventId } }
    return picked?.let { MeetingView.Preview(it) } ?: MeetingView.Choose(candidates)
}

/**
 * 목업 capture-android .cal-match(연한 파란 칸): 📅 제목 [빼기] / '10:00–11:00 · 제목·참석자 2명'.
 * onPick = 여럿 가운데 고르기, onOff = [빼기]·[안 쓰기], onReuse = [캘린더 일정 다시 쓰기]
 */
@Composable
fun MeetingBox(view: MeetingView, onPick: (CalEvent) -> Unit, onOff: () -> Unit, onReuse: () -> Unit, modifier: Modifier = Modifier) {
    if (view == MeetingView.Off) {
        TextButton(onClick = onReuse, modifier = modifier) {
            Icon(WbIcons.Calendar, contentDescription = null, tint = Wb.colors.link, modifier = Modifier.size(16.dp))
            Text("캘린더 일정 다시 쓰기", color = Wb.colors.link, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp))
        }
        return
    }
    Row(
        modifier.fillMaxWidth().clip(ControlShape).background(Wb.colors.info.copy(alpha = 0.10f)).padding(start = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(WbIcons.Calendar, contentDescription = null, tint = Wb.colors.info, modifier = Modifier.padding(top = 1.dp).size(18.dp))
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            val (title, sub) = when (view) {
                is MeetingView.Preview -> "지금 일정 · ${view.e.title}" to "${meetingRange(view.e.start, view.e.end)} · 녹음하면 이 일정으로 채워요"
                is MeetingView.Used -> view.use.title to "${meetingRange(view.use.start, view.use.end)} · ${meetingFilled(view.use)}"
                is MeetingView.Choose -> "어느 회의를 녹음하나요?" to "이 시각 일정이 ${view.events.size}개예요"
                MeetingView.Off -> "" to ""
            }
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Wb.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, fontSize = 12.sp, color = Wb.colors.muted, modifier = Modifier.padding(top = 2.dp))
            if (view is MeetingView.Choose) {
                Column(Modifier.padding(top = 8.dp, end = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    view.events.forEach { e -> ChoiceRow(e) { onPick(e) } }
                }
            }
        }
        TextButton(onClick = onOff) {
            Text(if (view is MeetingView.Choose) "안 쓰기" else "빼기", color = Wb.colors.link, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** 고르기 한 줄: '10:00–11:00  IT 개발팀 주간 점검' */
@Composable
private fun ChoiceRow(e: CalEvent, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(ControlShape).background(Wb.colors.card).border(1.dp, Wb.colors.border, ControlShape)
            .clickable(onClickLabel = "이 회의로 채우기", onClick = onClick)
            .heightIn(min = 44.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(meetingRange(e.start, e.end), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Wb.colors.muted)
        Text(e.title, fontSize = 14.sp, color = Wb.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 10.dp))
    }
}
