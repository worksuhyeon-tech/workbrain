package com.workbrain.app.projects

import com.workbrain.app.data.DecisionLine
import com.workbrain.app.data.PendingDecision
import com.workbrain.app.ui.monthDayLabel
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/*
 * 프로젝트 결정·미결 규칙(FR-18 1단계, DEC-125, Design §3.25 — 웹 rules/decisions.ts와 같게, 고치면 두 곳을 같이).
 * 카드: 정한 것(✓)·아직 안 정한 것(○) 두 칸, 회의 시각 최신순, 칸마다 5줄. 검토함: 결정 줄 글·순서·반영 알림
 */

/** 카드에서 칸마다 처음 보이는 줄 수('더 보기 (N)'로 펼침) */
const val DECISION_CARD_ROWS = 5

/** 카드 칸: 지금 결정·미결(최신순)과 지난 줄 수(바뀐 결정·해결된 미결) */
data class DecisionCardRows(val decisions: List<DecisionLine>, val opens: List<DecisionLine>, val pastDecisions: Int, val resolvedOpens: Int)

/** 서랍 '바뀐 이력' 한 행: 날짜 · 글(옛 줄은 취소선) · 설명 */
data class DecisionHistoryRow(val date: String, val text: String, val struck: Boolean, val note: String?)

/** 카드 아래 대기 제안 줄: meeting(굵게) + rest. 회의가 여럿이거나 지난 회의 정리면 meeting = null */
data class PendingLine(val meeting: String?, val rest: String)

/** 검토함 결정 줄의 옛 글(취소선)과 그 옆 설명 */
data class OldLine(val text: String, val note: String)

/** 이 줄이 생긴 까닭 */
enum class DecisionOrigin { EDITED, REPLACED, RESOLVED }

object DecisionRules {
    private val newestFirst = compareByDescending<DecisionLine> { it.decidedAt }
    private fun md(iso: String?) = monthDayLabel(iso)
    private fun meeting(l: DecisionLine) = l.meetingTitle?.trim()?.takeIf(String::isNotEmpty)
    private fun meetingOf(l: DecisionLine) = listOfNotNull(md(l.decidedAt), meeting(l)).joinToString(" ")

    fun card(lines: List<DecisionLine>): DecisionCardRows {
        val active = lines.filter { it.status == "active" }
        return DecisionCardRows(
            decisions = active.filterNot { it.isOpen }.sortedWith(newestFirst),
            opens = active.filter { it.isOpen }.sortedWith(newestFirst),
            pastDecisions = lines.count { it.status == "replaced" && !it.isOpen },
            resolvedOpens = lines.count { it.status == "resolved" && it.isOpen },
        )
    }

    /** 지난 줄 목록(창): 바뀐 결정·해결된 미결, 최신순 */
    fun pastLines(lines: List<DecisionLine>): List<DecisionLine> =
        lines.filter { it.status == "replaced" || it.status == "resolved" }.sortedWith(newestFirst)

    /** 이 줄 바로 앞 줄(이 줄로 바뀌거나 해결된 줄). 없으면 null */
    fun previousOf(lines: List<DecisionLine>, id: String): DecisionLine? = lines.firstOrNull { it.nextId == id }

    /** 이 줄까지 온 옛 줄들(오래된 것부터). 사슬이 돌면 거기서 멈춘다 */
    fun historyOf(lines: List<DecisionLine>, id: String): List<DecisionLine> {
        val out = ArrayDeque<DecisionLine>()
        val seen = mutableSetOf(id)
        var p = previousOf(lines, id)
        while (p != null && seen.add(p.id)) {
            out.addFirst(p)
            p = previousOf(lines, p.id)
        }
        return out.toList()
    }

    fun originOf(lines: List<DecisionLine>, l: DecisionLine): DecisionOrigin? {
        if (l.appliedBy == "user") return DecisionOrigin.EDITED
        val prev = previousOf(lines, l.id) ?: return null
        return if (prev.isOpen) DecisionOrigin.RESOLVED else DecisionOrigin.REPLACED
    }

    /**
     * 카드 줄 아래 글. 결정 = 'M/D · 회의 제목' + 바꾼 줄 ' · M/D 결정을 바꿈' · 해결로 생긴 줄 ' · 미결을 해결함' · 직접 고친 줄 ' · 직접 고침'.
     * 미결 = 'M/D부터'(얼마나 오래 안 정했는지 보이게, 12/14 사용자 — 목업 ①) + 직접 고친 줄 ' · 직접 고침'
     */
    fun lineMeta(lines: List<DecisionLine>, l: DecisionLine): String {
        val why = originOf(lines, l)
        if (l.isOpen) return listOfNotNull(md(l.decidedAt)?.let { "${it}부터" }, "직접 고침".takeIf { why == DecisionOrigin.EDITED }).joinToString(" · ")
        val tail = when (why) {
            DecisionOrigin.EDITED -> "직접 고침"
            DecisionOrigin.RESOLVED -> "미결을 해결함"
            DecisionOrigin.REPLACED -> listOfNotNull(previousOf(lines, l.id)?.let { md(it.decidedAt) }, "결정을 바꿈").joinToString(" ")
            null -> null
        }
        return listOfNotNull(md(l.decidedAt), meeting(l), tail).joinToString(" · ")
    }

    /** 서랍 머리: '결정 · M/D 회의 제목' */
    fun sheetHead(l: DecisionLine): String = listOf(if (l.isOpen) "미결" else "결정", meetingOf(l)).filter(String::isNotEmpty).joinToString(" · ")

    /** 고치기 서랍 머리: '결정 고치기 · M/D 회의 제목'(목업 ⑥) */
    fun editHead(l: DecisionLine): String = listOf("${if (l.isOpen) "미결" else "결정"} 고치기", meetingOf(l)).filter(String::isNotEmpty).joinToString(" · ")

    /**
     * 서랍 '바뀐 이력'(목업 ④): 옛 줄(오래된 것부터, 취소선 · 회의 · 직접 고친 줄이면 '직접 고침') + 마지막에 지금 줄이 생긴 일
     * ('결정을 바꿈'·'미결을 해결함' · 회의 · 검토함에서 승인, 직접 고친 줄은 고친 날 '직접 고침'). 옛 줄이 없으면 빈 목록
     */
    fun historyRows(lines: List<DecisionLine>, l: DecisionLine): List<DecisionHistoryRow> {
        val past = historyOf(lines, l.id)
        if (past.isEmpty()) return emptyList()
        val rows = past.map { h ->
            DecisionHistoryRow(
                md(h.decidedAt).orEmpty(), h.body, struck = true,
                note = listOfNotNull(meeting(h), "직접 고침".takeIf { h.appliedBy == "user" }).joinToString(" · ").ifEmpty { null },
            )
        }
        val last = when (originOf(lines, l)) {
            DecisionOrigin.EDITED -> DecisionHistoryRow(md(l.createdAt).orEmpty(), "직접 고침", struck = false, note = null)
            DecisionOrigin.RESOLVED -> DecisionHistoryRow(md(l.decidedAt).orEmpty(), "미결을 해결함", false, listOfNotNull(meeting(l), "검토함에서 승인").joinToString(" · "))
            else -> DecisionHistoryRow(md(l.decidedAt).orEmpty(), "결정을 바꿈", false, listOfNotNull(meeting(l), "검토함에서 승인").joinToString(" · "))
        }
        return rows + last
    }

    /** 지난 줄 창의 줄 아래 글: 'M/D · 회의 · 바뀜/해결됨' */
    fun pastMeta(l: DecisionLine): String =
        listOfNotNull(md(l.decidedAt), meeting(l), if (l.status == "resolved") "해결됨" else "바뀜").joinToString(" · ")

    /** 카드 맨 아래 지난 줄 링크 글: '지난 결정 N · 해결된 미결 N'. 둘 다 0이면 null */
    fun pastText(c: DecisionCardRows): String? =
        listOfNotNull(
            c.pastDecisions.takeIf { it > 0 }?.let { "지난 결정 $it" },
            c.resolvedOpens.takeIf { it > 0 }?.let { "해결된 미결 $it" },
        ).joinToString(" · ").ifEmpty { null }

    /**
     * 카드 아래 대기 제안 줄(목업 ①): 회의가 하나면 '**M/D 회의 제목**에서 온 제안 N건'(meeting을 굵게, 12/14 사용자),
     * 회의가 여럿이거나 지난 회의 정리면 '제안 N건'. 대기 제안이 없으면 null
     */
    fun pendingText(pending: List<PendingDecision>): PendingLine? {
        val first = pending.firstOrNull() ?: return null
        val count = "제안 ${pending.size}건"
        val one = pending.all { it.origin != "catchup" && it.recordId != null && it.recordId == first.recordId }
        val meeting = if (one) listOfNotNull(md(first.recordAt), first.recordTitle?.trim()?.takeIf(String::isNotEmpty)).joinToString(" ") else ""
        return if (meeting.isNotEmpty()) PendingLine(meeting, "에서 온 $count") else PendingLine(null, count)
    }

    /** 서랍 [고치기] 결과 알림(서버 wb_edit_decision). unchanged면 알리지 않는다(null) */
    fun editResultText(result: String?): String? = when (result) {
        "saved" -> "고쳤어요 · 바뀐 이력에 남았어요"
        "deleted" -> "지웠어요"
        "unchanged" -> null
        "conflict" -> "그사이 목록이 바뀌어 고치지 못했어요 · 다시 열어 주세요"
        "archived" -> "아카이브한 프로젝트는 고칠 수 없어요"
        else -> "고치지 못했어요. 인터넷 연결을 확인해 주세요"
    }

    // ── 검토함 결정 줄(Design §3.25 '검토함 줄') ──

    private fun JsonObject.text(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private val KINDS = listOf("replace_decision", "resolve_open", "new_decision", "new_open")

    /** 결정 제안의 종류(after_json.kind). 모르는 값이면 null */
    fun proposalKind(after: JsonObject): String? = after.text("kind").takeIf { it in KINDS }

    /** 줄 맨 위 종류 이름(회색). 지난 회의 정리 묶음의 새 줄은 '결정'·'미결'(목업 ⑤) */
    fun kindLabel(kind: String?, catchup: Boolean): String = when (kind) {
        "replace_decision" -> "이전 결정 바꿈"
        "resolve_open" -> "미결 해결"
        "new_open" -> if (catchup) "미결" else "새 미결"
        else -> if (catchup) "결정" else "새 결정"
    }

    /**
     * 취소선으로 보일 옛 글과 그 옆 설명. 해결·바꿈 = 대상 줄('M/D 결정'·'M/D부터 미결'),
     * 지난 회의 정리의 새 줄 = 바로 앞 이력('M/D 결정 → M/D에 바뀜'·'M/D 미결 → M/D에 해결'). 없으면 null
     */
    fun oldLine(after: JsonObject, before: JsonObject?): OldLine? {
        val kind = proposalKind(after)
        if ((kind == "replace_decision" || kind == "resolve_open") && before != null && before.text("body").isNotEmpty()) {
            val at = md(before.text("at").ifEmpty { null }).orEmpty()
            return OldLine(before.text("body"), (if (kind == "resolve_open") "${at}부터 미결" else "$at 결정").trim())
        }
        val last = (after["history"] as? JsonArray)?.lastOrNull() as? JsonObject ?: return null
        if (last.text("body").isEmpty()) return null
        val from = md(last.text("at").ifEmpty { null }).orEmpty()
        val to = md(after.text("record_at").ifEmpty { null }).orEmpty()
        return if (last.text("kind") == "open") OldLine(last.text("body"), "$from 미결 → ${to}에 해결")
        else OldLine(last.text("body"), "$from 결정 → ${to}에 바뀜")
    }

    /** 지난 회의 정리 줄 아래 'M/D · 회의 제목'(근거 문장 대신, 목업 ⑤) */
    fun meetingNote(after: JsonObject): String? =
        listOfNotNull(md(after.text("record_at").ifEmpty { null }), after.text("record_title").trim().ifEmpty { null }).joinToString(" · ").ifEmpty { null }

    /** 묶음 안 순서: 할 일 후보(0) → 바꿈 → 해결 → 새 결정 → 새 미결 */
    fun inboxRank(targetType: String, after: JsonObject): Int =
        if (targetType != "decision") 0 else KINDS.indexOf(proposalKind(after) ?: "new_decision") + 1

    /** 묶음 안 줄 순서(할 일 후보는 원래 순서 그대로, 결정 줄은 종류 순 → 같은 종류는 회의 시각 최신순) */
    fun <T> sortGroupRows(rows: List<T>, targetType: (T) -> String, after: (T) -> JsonObject): List<T> =
        rows.sortedWith(
            compareBy<T> { inboxRank(targetType(it), after(it)) }
                .thenByDescending { if (targetType(it) == "decision") after(it).text("record_at") else "" },
        )

    /** 지난 회의 정리 묶음 머리: '지난 회의 N개 정리 · M건'(같은 프로젝트 묶음이 여럿이면 회의 수가 가장 큰 것) */
    fun catchupMeta(afters: List<JsonObject>): String {
        val meetings = afters.maxOfOrNull { (it["meetings"] as? JsonPrimitive)?.intOrNull ?: 0 } ?: 0
        return listOf(if (meetings > 0) "지난 회의 ${meetings}개 정리" else "지난 회의 정리", "${afters.size}건").joinToString(" · ")
    }

    /**
     * 반영 알림(모두 반영됐을 때). 결정만이면 'N건을 반영했어요 · 결정 바꿈 1 · 미결 해결 1 · 새 결정 1 · 새 미결 1'(0인 것은 뺌),
     * 할 일과 섞이면 '할 일 N개를 추가하고 결정·미결 M건을 반영했어요'(Design §3.25)
     */
    fun approvedText(kinds: List<String?>, taskNew: Int, taskChange: Int): String {
        val n = kinds.size
        if (taskNew > 0) return "할 일 ${taskNew}개를 추가하고 ${if (taskChange > 0) "${taskChange}개를 바꾸고 " else ""}결정·미결 ${n}건을 반영했어요"
        if (taskChange > 0) return "할 일 ${taskChange}개를 바꾸고 결정·미결 ${n}건을 반영했어요"
        val labels = listOf("replace_decision" to "결정 바꿈", "resolve_open" to "미결 해결", "new_decision" to "새 결정", "new_open" to "새 미결")
        val parts = labels.mapNotNull { (k, label) -> kinds.count { (it ?: "new_decision") == k }.takeIf { it > 0 }?.let { "$label $it" } }
        return (listOf("${n}건을 반영했어요") + parts).joinToString(" · ")
    }

    /** 결정 제안이 그사이 목록이 바뀌어 닫혔을 때(나머지는 반영됨) */
    fun conflictText(approved: Int, conflicts: Int): String = when {
        approved == 0 && conflicts == 1 -> "그사이 목록이 바뀌어 이 제안은 반영하지 못했어요"
        approved == 0 -> "${conflicts}건은 그사이 목록이 바뀌어 반영하지 못했어요"
        else -> "${approved}건을 반영했어요 · ${conflicts}건은 그사이 목록이 바뀌어 반영하지 못했어요"
    }
}
