package com.workbrain.app.more

import com.workbrain.app.ui.SEOUL
import java.time.LocalDate
import java.time.OffsetDateTime

/*
 * Claude 커넥터(FR-21, DEC-116·DEC-120, Design §4.8.4) 더보기 글 규칙 — 웹 rules/claude.ts와 같게(고치면 두 곳을 같이)
 */

object ClaudeLink {
    /** Supabase 대시보드에 등록한 'Claude' OAuth 앱 ID. 비밀이 아니라 화면에 보여 주고 복사하게 한다 */
    const val CLIENT_ID = "907ff149-adb3-4a92-9e22-f9711e19d081"
    /** Claude 커넥터에 넣을 주소(함수 `mcp`) */
    const val MCP_URL = "https://xupzzlpmysnljxlmygjy.supabase.co/functions/v1/mcp"
}

/** 허락한 때(null = 연결 안 됨)와 마지막 도구 호출 */
data class ClaudeConnection(val grantedAt: String?, val lastCall: McpCall?)

data class McpCall(val calledAt: String, val tool: String)

private val TOOL_LABEL = mapOf(
    "list_places" to "곳 목록",
    "add_task" to "할 일 넣기",
    "today_tasks" to "오늘 할 일",
    "find_tasks" to "할 일 찾기",
    "suggest_task" to "검토함 제안",
    "suggest_change" to "검토함 제안",
    "save_work_memo" to "업무 메모 저장",
    "find_work_memo" to "업무 메모 찾기",
)

private fun seoul(iso: String) = runCatching { OffsetDateTime.parse(iso).atZoneSameInstant(SEOUL) }.getOrNull()

/** '12/8 연결' */
fun claudeSinceText(grantedAt: String): String = seoul(grantedAt)?.let { "${it.monthValue}/${it.dayOfMonth} 연결" } ?: "연결됨"

/** '마지막 사용 오늘 오후 3:10 (할 일 넣기)' · 기록이 없으면 '아직 쓰지 않았어요' */
fun claudeLastUseText(call: McpCall?, today: LocalDate): String {
    val t = call?.let { seoul(it.calledAt) } ?: return "아직 쓰지 않았어요"
    val day = if (t.toLocalDate() == today) "오늘" else "${t.monthValue}/${t.dayOfMonth}"
    val h12 = if (t.hour % 12 == 0) 12 else t.hour % 12
    val clock = "${if (t.hour < 12) "오전" else "오후"} $h12:${"%02d".format(t.minute)}"
    val what = TOOL_LABEL[call.tool]?.let { " ($it)" }.orEmpty()
    return "마지막 사용 $day $clock$what"
}
