package com.workbrain.app.record

/**
 * 기록이 어디서 왔나 이름 — 웹 rules/records.ts sourceLabel과 같게(고치면 두 곳을 같이).
 * 기록 상세 머리 알약은 긴 이름, 프로젝트 기록 줄은 short.
 * 다른 앱 '공유'(call-share)는 처음엔 통화 녹음용이었지만 음성 녹음 앱 공유도 같은 길로 들어온다.
 * 그래서 종류가 통화일 때만 '통화'라 하고, 나머지는 가져온 파일로 본다(12/17 사용자 지적).
 * 프로젝트 기록 줄의 Claude 업무 메모는 지금처럼 날짜만 둔다.
 */
object RecordSource {
    fun label(channel: String?, kind: String?, short: Boolean = false): String? = when (channel) {
        "recording" -> "녹음"
        "upload" -> if (short) "파일" else "가져온 파일"
        "call-share" -> if (kind == "call") "통화" else if (short) "파일" else "가져온 파일"
        "text-import" -> "받아쓴 글"
        "claude" -> if (short) null else "Claude"
        else -> null
    }
}
