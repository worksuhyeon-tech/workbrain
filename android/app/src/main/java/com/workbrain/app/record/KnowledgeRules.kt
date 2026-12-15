package com.workbrain.app.record

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.OffsetDateTime
import java.time.ZoneId

/*
 * 업무 메모 지식 줄(FR-35, DEC-126, Design §3.26) 화면 밖 규칙 — 웹 rules/knowledge.ts와 같게(고치면 두 곳을 같이).
 * 화면(KnowledgePane·RecordsScreen)과 PC 시험(KnowledgeRulesTest)이 같이 쓴다
 */

/** 지식 줄 한 행(서버 knowledge_line) */
@Serializable data class KnowledgeLine(
    val id: String,
    val topic: String,
    @SerialName("topic_order") val topicOrder: Int,
    @SerialName("line_order") val lineOrder: Int,
    val body: String,
    /** 근거 문장(대화에서 나온 말). 시각·말한 사람은 붙이지 않는다(12/15 사용자) */
    val quote: String,
    /** 직접 고친 때. 있으면 줄 끝에 작게 '직접 고침' */
    @SerialName("edited_at") val editedAt: String? = null,
)

data class KnowledgeTopic(val topic: String, val order: Int, val lines: List<KnowledgeLine>)

/** 줄 글 조각: mark = 지시문 v2가 붙인 '(확인 필요)'·'(확인 전)'(경고 색으로 따로) */
data class KnowledgePart(val text: String, val mark: Boolean)

/** 고친 글 검사 결과: 저장할 글, 또는 저장하지 않는 까닭 */
sealed interface KnowledgeEdit {
    data class Ok(val body: String) : KnowledgeEdit
    data class No(val reason: Reason) : KnowledgeEdit
    enum class Reason { EMPTY, LONG, SAME }
}

object KnowledgeRules {
    /** 글 한도(서버 knowledge_line.body 1~300자) */
    const val BODY_MAX = 300

    /** 기록 탭 'Claude에서 넣은 업무 메모': 처음 5개, '더 보기 ›'마다 20개씩 더(Design §3.26) */
    const val CLAUDE_FIRST = 5
    const val CLAUDE_MORE = 20

    private val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    private val MARK = Regex("""\((확인 필요|확인 전)\)""")

    /** 주제 순서·줄 순서대로 묶는다(서버가 정렬해 줘도 다시 — 고치기 뒤 섞이지 않게) */
    fun group(lines: List<KnowledgeLine>): List<KnowledgeTopic> {
        val out = mutableListOf<KnowledgeTopic>()
        lines.sortedWith(compareBy({ it.topicOrder }, { it.lineOrder })).forEach { l ->
            val last = out.lastOrNull()
            if (last != null && last.order == l.topicOrder) out[out.lastIndex] = last.copy(lines = last.lines + l)
            else out += KnowledgeTopic(l.topic, l.topicOrder, listOf(l))
        }
        return out
    }

    /** '주제 N'의 N: 주제 순서 번호가 다른 것의 수 */
    fun topicCount(topicOrders: List<Int>): Int = topicOrders.toSet().size

    fun splitMarks(body: String): List<KnowledgePart> {
        val out = mutableListOf<KnowledgePart>()
        var at = 0
        MARK.findAll(body).forEach { m ->
            body.substring(at, m.range.first).trim().takeIf(String::isNotEmpty)?.let { out += KnowledgePart(it, false) }
            out += KnowledgePart(m.value, true)
            at = m.range.last + 1
        }
        body.substring(at).trim().takeIf(String::isNotEmpty)?.let { out += KnowledgePart(it, false) }
        return out
    }

    /** 앞뒤 빈칸을 뺀 1~300자. 고치기 전과 같으면 저장하지 않는다 */
    fun checkEdit(before: String, after: String): KnowledgeEdit {
        val body = after.trim()
        return when {
            body.isEmpty() -> KnowledgeEdit.No(KnowledgeEdit.Reason.EMPTY)
            body.length > BODY_MAX -> KnowledgeEdit.No(KnowledgeEdit.Reason.LONG)
            body == before.trim() -> KnowledgeEdit.No(KnowledgeEdit.Reason.SAME)
            else -> KnowledgeEdit.Ok(body)
        }
    }

    /** 검색에서 누른 줄이 든 주제 카드의 차례(없으면 null) — 그 카드까지 먼저 내린다 */
    fun topicIndexOf(topics: List<KnowledgeTopic>, lineId: String): Int? =
        topics.indexOfFirst { t -> t.lines.any { it.id == lineId } }.takeIf { it >= 0 }

    private fun seoulDate(iso: String?) = iso?.let { runCatching { OffsetDateTime.parse(it).atZoneSameInstant(SEOUL) }.getOrNull() }

    /** 서랍 아래 'M/D · 기록 제목'(시각이 없으면 제목만) */
    fun sourceLine(at: String?, title: String): String =
        listOfNotNull(seoulDate(at)?.let { "${it.monthValue}/${it.dayOfMonth}" }, title.trim().ifEmpty { null }).joinToString(" · ")

    /** 기록 상세 머리 알약 'Claude · M/D'(Claude로 넣은 기록은 대화한 날만 있고 시각이 없다) */
    fun claudePill(at: String?): String =
        listOfNotNull("Claude", seoulDate(at)?.let { "${it.monthValue}/${it.dayOfMonth}" }).joinToString(" · ")

    /** 기록 탭 Claude 묶음 줄 덧말 'M월 D일 · Claude · 주제 N · 줄 N' */
    fun claudeMeta(at: String?, topics: Int, lines: Int): String =
        listOfNotNull(seoulDate(at)?.let { "${it.monthValue}월 ${it.dayOfMonth}일" }, "Claude", "주제 $topics", "줄 $lines").joinToString(" · ")

    /**
     * 더 보기: 보여 줄 수보다 하나 더 읽어 더 있는지 안다. read = 서버에서 읽은 줄(want + 1개까지),
     * 돌려주는 것 = (보여 줄 줄, 더 있는지)
     */
    fun <T> page(read: List<T>, want: Int): Pair<List<T>, Boolean> = read.take(want) to (read.size > want)
}
