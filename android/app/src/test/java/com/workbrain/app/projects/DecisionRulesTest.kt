package com.workbrain.app.projects

import com.workbrain.app.data.DecisionLine
import com.workbrain.app.data.PendingDecision
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 프로젝트 결정·미결 규칙(FR-18, Design §3.25) — 웹 rules/decisions.test.ts와 같은 경우, 가짜 글 */
class DecisionRulesTest {
    private fun line(
        id: String, kind: String = "decision", status: String = "active", next: String? = null,
        at: String = "2026-11-18T01:00:00Z", meeting: String? = "도입 전략 회의", by: String = "ai-approved",
        created: String = "2026-12-14T01:00:00Z",
    ) = DecisionLine(id, kind, "글 $id", status, next, "r1", meeting, at, null, by, 0, created)

    // 11/13 결정 a → 11/18 b로 바뀜 → 12/2 직접 고침 c, 11/13 미결 o → 11/18 결정 d로 해결, 11/10 결정 e(그대로), 11/18 미결 q
    private val lines = listOf(
        line("a", status = "replaced", next = "b", at = "2026-11-13T01:00:00Z", meeting = "시스템 설명회"),
        line("b", status = "replaced", next = "c"),
        line("c", by = "user", created = "2026-12-02T01:00:00Z"),
        line("o", kind = "open", status = "resolved", next = "d", at = "2026-11-13T01:00:00Z", meeting = "시스템 설명회"),
        line("d"),
        line("e", at = "2026-11-10T01:00:00Z", meeting = "주간 회의"),
        line("q", kind = "open"),
    )
    private fun by(id: String) = lines.first { it.id == id }
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    @Test fun `카드 - 지금 줄만 칸으로 나누고 회의 시각 최신순, 지난 줄 수는 따로`() {
        val c = DecisionRules.card(lines)
        assertEquals(listOf("c", "d", "e"), c.decisions.map { it.id })
        assertEquals(listOf("q"), c.opens.map { it.id })
        assertEquals(2 to 1, c.pastDecisions to c.resolvedOpens)
        assertEquals(listOf("b", "a", "o"), DecisionRules.pastLines(lines).map { it.id })
        assertEquals("지난 결정 2 · 해결된 미결 1", DecisionRules.pastText(c))
    }

    @Test fun `줄 아래 글 - 결정은 회의·바꿈·해결·직접 고침, 미결은 M_D부터`() {
        assertEquals("11/10 · 주간 회의", DecisionRules.lineMeta(lines, by("e")))
        assertEquals("11/18 · 도입 전략 회의 · 11/13 결정을 바꿈", DecisionRules.lineMeta(lines, by("b")))
        assertEquals("11/18 · 도입 전략 회의 · 미결을 해결함", DecisionRules.lineMeta(lines, by("d")))
        assertEquals("11/18 · 도입 전략 회의 · 직접 고침", DecisionRules.lineMeta(lines, by("c")))
        assertEquals("11/18", DecisionRules.lineMeta(lines, line("x", meeting = null)))
        assertEquals("11/18부터", DecisionRules.lineMeta(lines, by("q")))
        assertEquals("11/18부터 · 직접 고침", DecisionRules.lineMeta(lines, line("y", kind = "open", by = "user")))
    }

    @Test fun `서랍 - 머리와 바뀐 이력(옛 줄 취소선, 마지막은 지금 줄이 생긴 일)`() {
        assertEquals("미결 · 11/18 도입 전략 회의", DecisionRules.sheetHead(by("q")))
        assertEquals("결정 고치기 · 11/18 도입 전략 회의", DecisionRules.editHead(by("c")))
        assertEquals(emptyList<DecisionHistoryRow>(), DecisionRules.historyRows(lines, by("e")))
        assertEquals(
            listOf(
                DecisionHistoryRow("11/13", "글 a", true, "시스템 설명회"),
                DecisionHistoryRow("11/18", "글 b", true, "도입 전략 회의"),
                DecisionHistoryRow("12/2", "직접 고침", false, null),
            ),
            DecisionRules.historyRows(lines, by("c")),
        )
        assertEquals(
            listOf(
                DecisionHistoryRow("11/13", "글 o", true, "시스템 설명회"),
                DecisionHistoryRow("11/18", "미결을 해결함", false, "도입 전략 회의 · 검토함에서 승인"),
            ),
            DecisionRules.historyRows(lines, by("d")),
        )
    }

    @Test fun `서랍 - 사슬이 돌아도 멈춘다`() {
        val loop = listOf(line("x", status = "replaced", next = "y"), line("y", status = "replaced", next = "x"))
        assertEquals(2, DecisionRules.historyRows(loop, loop[0]).size)
    }

    @Test fun `대기 제안 줄 - 회의 하나면 날짜·제목(굵게), 여럿이거나 지난 회의 정리면 수만`() {
        fun p(origin: String, recordId: String?, title: String = "도입 전략 회의") = PendingDecision(origin, recordId, title, "2026-11-18T06:00:00Z")
        assertNull(DecisionRules.pendingText(emptyList()))
        assertEquals(PendingLine("11/18 도입 전략 회의", "에서 온 제안 2건"), DecisionRules.pendingText(listOf(p("analysis", "r8"), p("analysis", "r8"))))
        assertEquals(PendingLine(null, "제안 2건"), DecisionRules.pendingText(listOf(p("analysis", "r8"), p("analysis", "r9", "주간 회의"))))
        assertEquals(PendingLine(null, "제안 1건"), DecisionRules.pendingText(listOf(p("catchup", "r8"))))
        assertEquals(PendingLine(null, "제안 1건"), DecisionRules.pendingText(listOf(p("analysis", null))))
    }

    @Test fun `고치기 결과 알림`() {
        assertEquals("고쳤어요 · 바뀐 이력에 남았어요", DecisionRules.editResultText("saved"))
        assertNull(DecisionRules.editResultText("unchanged"))
        assertEquals("아카이브한 프로젝트는 고칠 수 없어요", DecisionRules.editResultText("archived"))
        assertEquals("고치지 못했어요. 인터넷 연결을 확인해 주세요", DecisionRules.editResultText(null))
    }

    @Test fun `검토함 - 종류 이름, 지난 회의 정리의 새 줄은 결정·미결`() {
        assertEquals(
            listOf("이전 결정 바꿈", "미결 해결", "새 결정", "새 미결"),
            listOf("replace_decision", "resolve_open", "new_decision", "new_open").map { DecisionRules.kindLabel(it, false) },
        )
        assertEquals(listOf("결정", "미결", "미결 해결"), listOf("new_decision", "new_open", "resolve_open").map { DecisionRules.kindLabel(it, true) })
    }

    @Test fun `검토함 - 옛 글은 바꿈·해결이면 대상 줄, 지난 회의 정리면 바로 앞 이력`() {
        val replace = json("""{"kind":"replace_decision","body":"한 센터만 먼저","record_at":"2026-11-18T01:00:00Z"}""")
        val replaceBefore = json("""{"kind":"decision","body":"전체 오픈","at":"2026-11-13T01:00:00Z"}""")
        assertEquals(OldLine("전체 오픈", "11/13 결정"), DecisionRules.oldLine(replace, replaceBefore))
        val resolve = json("""{"kind":"resolve_open","body":"10분이면 알림"}""")
        assertEquals(OldLine("알림 방식", "11/13부터 미결"), DecisionRules.oldLine(resolve, json("""{"kind":"open","body":"알림 방식","at":"2026-11-13T01:00:00Z"}""")))
        assertNull(DecisionRules.oldLine(json("""{"kind":"new_decision","body":"교육"}"""), null))
        val catchup = json(
            """{"kind":"new_decision","body":"10분이면 알림","record_at":"2026-11-18T01:00:00Z","history":[""" +
                """{"kind":"open","body":"알림 방식","at":"2026-11-10T01:00:00Z"},{"kind":"decision","body":"5분이면 알림","at":"2026-11-13T01:00:00Z"}]}""",
        )
        assertEquals(OldLine("5분이면 알림", "11/13 결정 → 11/18에 바뀜"), DecisionRules.oldLine(catchup, null))
        val catchupOpen = json("""{"kind":"new_decision","body":"10분이면 알림","record_at":"2026-11-18T01:00:00Z","history":[{"kind":"open","body":"알림 방식","at":"2026-11-10T01:00:00Z"}]}""")
        assertEquals(OldLine("알림 방식", "11/10 미결 → 11/18에 해결"), DecisionRules.oldLine(catchupOpen, null))
        assertEquals("11/18 · 도입 전략 회의", DecisionRules.meetingNote(json("""{"record_at":"2026-11-18T01:00:00Z","record_title":"도입 전략 회의"}""")))
    }

    @Test fun `검토함 - 묶음 안 순서는 할 일 후보 → 바꿈 → 해결 → 새 결정 → 새 미결, 같은 종류는 최신 회의부터`() {
        data class R(val name: String, val type: String, val after: JsonObject)
        fun d(name: String, kind: String, at: String = "2026-11-18T01:00:00Z") = R(name, "decision", json("""{"kind":"$kind","record_at":"$at"}"""))
        val rows = listOf(
            d("새 미결", "new_open"), d("옛 새 결정", "new_decision", "2026-11-10T01:00:00Z"), d("해결", "resolve_open"),
            R("할 일", "task", json("{}")), d("새 결정", "new_decision"), d("바꿈", "replace_decision"),
        )
        assertEquals(
            listOf("할 일", "바꿈", "해결", "새 결정", "옛 새 결정", "새 미결"),
            DecisionRules.sortGroupRows(rows, { it.type }, { it.after }).map { it.name },
        )
    }

    @Test fun `검토함 - 지난 회의 정리 묶음 머리, 반영 알림, 충돌 알림`() {
        assertEquals("지난 회의 3개 정리 · 2건", DecisionRules.catchupMeta(listOf(json("""{"meetings":3}"""), json("""{"meetings":2}"""))))
        assertEquals(
            "4건을 반영했어요 · 결정 바꿈 1 · 미결 해결 1 · 새 결정 1 · 새 미결 1",
            DecisionRules.approvedText(listOf("replace_decision", "resolve_open", "new_decision", "new_open"), 0, 0),
        )
        assertEquals("2건을 반영했어요 · 새 결정 2", DecisionRules.approvedText(listOf("new_decision", "new_decision"), 0, 0))
        assertEquals("할 일 3개를 추가하고 결정·미결 1건을 반영했어요", DecisionRules.approvedText(listOf("new_open"), 3, 0))
        assertEquals("할 일 2개를 바꾸고 결정·미결 1건을 반영했어요", DecisionRules.approvedText(listOf("new_open"), 0, 2))
        assertEquals("그사이 목록이 바뀌어 이 제안은 반영하지 못했어요", DecisionRules.conflictText(0, 1))
        assertEquals("3건을 반영했어요 · 1건은 그사이 목록이 바뀌어 반영하지 못했어요", DecisionRules.conflictText(3, 1))
    }
}
