package com.workbrain.app.more

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.workbrain.app.data.Server
import com.workbrain.app.ui.Banner
import com.workbrain.app.ui.SEOUL
import com.workbrain.app.ui.SecondaryButton
import com.workbrain.app.ui.Tone
import com.workbrain.app.ui.Wb
import com.workbrain.app.ui.WbCard
import com.workbrain.app.ui.WbChip
import kotlinx.coroutines.launch
import java.time.LocalDate

private sealed interface ClaudeState {
    data object Loading : ClaudeState
    data object Failed : ClaudeState
    data class Ready(val conn: ClaudeConnection) : ClaudeState
}

/**
 * 더보기 'Claude 연결'(FR-21, DEC-120 ④, Design §4.8.4, 목업 workbrain-settings.html #claude — 앱은 더보기, 웹은 설정).
 * 연결은 Claude 쪽에서 시작하므로 여기는 상태·마지막 사용·[연결 끊기]와, 연결 안 됐을 때 넣을 값 안내만 둔다. 웹 ClaudeSection.tsx와 같은 내용
 */
@Composable
fun ClaudeSection() {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var state by remember { mutableStateOf<ClaudeState>(ClaudeState.Loading) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Pair<String, Tone>?>(null) }

    suspend fun refresh() {
        state = runCatching { Server.claudeConnection() }.fold({ ClaudeState.Ready(it) }, { ClaudeState.Failed })
    }

    // 처음 볼 때와, Claude 앱에서 연결하고 돌아왔을 때 다시 읽는다
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { scope.launch { refresh() } }

    fun disconnect() {
        busy = true
        message = null
        scope.launch {
            message = runCatching { Server.claudeDisconnect() }.fold(
                onSuccess = { "Claude 연결을 끊었어요 · Claude에서 다시 쓰려면 [연결]부터 다시 해요" to Tone.Good },
                onFailure = { "연결을 끊지 못했어요. 잠시 뒤 다시 해 주세요" to Tone.Crit },
            )
            refresh()
            busy = false
        }
    }

    fun copy(value: String) {
        clipboard.setText(AnnotatedString(value))
        message = "복사했어요" to Tone.Good
    }

    WbCard {
        Text(
            buildAnnotatedString {
                append("Claude 대화에서 ")
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = Wb.colors.ink)) { append("할 일을 넣고") }
                append(", 오늘 할 일·할 일을 ")
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = Wb.colors.ink)) { append("물어볼 수 있어요") }
                append(". Claude 웹·폰 앱·Claude Code가 이 연결 하나를 같이 써요.")
            },
            style = MaterialTheme.typography.bodySmall, color = Wb.colors.muted,
        )
        message?.let { (text, tone) -> Banner(text, tone, Modifier.padding(top = 10.dp)) }

        // 목업 .status-row: 상태 알약 · 설명 · 버튼
        Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
            when (val s = state) {
                ClaudeState.Loading -> Text("연결 상태를 불러오는 중…", style = MaterialTheme.typography.bodySmall, color = Wb.colors.muted)
                ClaudeState.Failed -> StatusLine(pill = null, text = "연결 상태를 불러오지 못했어요.") {
                    SecondaryButton("다시 시도", onClick = { scope.launch { refresh() } })
                }
                is ClaudeState.Ready -> {
                    val grantedAt = s.conn.grantedAt
                    if (grantedAt != null) {
                        StatusLine(
                            pill = { WbChip("연결됨", Tone.Good) },
                            text = "${claudeSinceText(grantedAt)} · ${claudeLastUseText(s.conn.lastCall, LocalDate.now(SEOUL))}",
                        ) { SecondaryButton("연결 끊기", onClick = ::disconnect, enabled = !busy) }
                    } else {
                        StatusLine(pill = { WbChip("연결 안 됨", Tone.Mute) }, text = "Claude 쪽에서 연결을 시작해요. 아래 순서대로 한 번만 하면 돼요.", button = null)
                        Setup(onCopy = ::copy)
                    }
                }
            }
        }

        HorizontalDivider(color = Wb.colors.border, modifier = Modifier.padding(vertical = 12.dp))
        listOf(
            "Claude가 넣은 할 일은 바로 들어가요(곳을 말하지 않으면 '정리 안 됨'). 곳을 짐작한 할 일과 고치기는 검토함에 제안으로 와서, 승인해야 반영돼요.",
            "Claude가 읽거나 넣은 내용(할 일 제목·곳·기한·담당자 이름)은 Anthropic(Claude)으로 가서 대화에 남아요. 회의록·녹음·전사는 열지 않아요.",
            "[연결 끊기]를 누르면 바로 막혀요. Claude에서 커넥터를 지워도 이 연결은 남으니 여기서도 끊어 주세요.",
        ).forEach { Text("· $it", style = MaterialTheme.typography.bodySmall, color = Wb.colors.muted, modifier = Modifier.padding(vertical = 2.dp)) }
    }
}

@Composable
private fun StatusLine(pill: (@Composable () -> Unit)?, text: String, button: (@Composable () -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            pill?.invoke()
            Text(text, style = MaterialTheme.typography.bodySmall, color = Wb.colors.body, modifier = Modifier.padding(top = if (pill != null) 4.dp else 0.dp))
        }
        button?.invoke()
    }
}

/** 연결 안 됐을 때: 순서 셋 + 주소·Client ID 복사 줄(목업 .setup · .copy-row) */
@Composable
private fun Setup(onCopy: (String) -> Unit) {
    Column(Modifier.padding(top = 12.dp)) {
        listOf(
            "claude.ai › 사용자 지정(Customize) › 커넥터 › [+] › 사용자 지정 커넥터 추가",
            "주소를 넣고 [계속] → OAuth › 'Your own OAuth client'에 아래 Client ID를 넣어요(비밀은 비워 둠)",
            "[추가] → WorkBrain 허락 화면에서 [허락]",
        ).forEachIndexed { i, step ->
            Text("${i + 1}. $step", style = MaterialTheme.typography.bodySmall, color = Wb.colors.body, modifier = Modifier.padding(vertical = 2.dp))
        }
        listOf("주소" to ClaudeLink.MCP_URL, "Client ID" to ClaudeLink.CLIENT_ID).forEach { (label, value) ->
            val shape = RoundedCornerShape(10.dp)
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp)
                    .background(Wb.colors.surface, shape).border(1.dp, Wb.colors.border, shape)
                    .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = Wb.colors.muted, fontWeight = FontWeight.Bold, modifier = Modifier.width(68.dp))
                Text(
                    value, style = MaterialTheme.typography.bodySmall, color = Wb.colors.ink, fontFamily = FontFamily.Monospace,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 6.dp),
                )
                SecondaryButton("복사", onClick = { onCopy(value) })
            }
        }
    }
}
