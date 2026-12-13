package com.workbrain.app.review

import com.workbrain.app.data.Place
import com.workbrain.app.data.PlaceType
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/** 검토함 Claude 제안(DEC-121): 곳 이름·바뀐 칸 줄·승인 알림. 이름은 가상 */
class ClaudeSuggestTest {
    private val places = listOf(Place(PlaceType.PROJECT, "p1", "가상 상담 도입"), Place(PlaceType.AREA, "a1", "팀 운영"))

    private fun json(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { (k, v) ->
        k to when (v) {
            null -> JsonNull
            is String -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v)
            is Boolean -> JsonPrimitive(v)
            else -> error("형")
        }
    })

    private val before = json(
        "title" to "개인정보 검토 요청", "due_date" to "2026-12-10", "due_time" to null, "due_ambiguous" to false, "due_text" to null,
        "owner_kind" to "me", "assignee" to null, "priority" to 2, "project_id" to null, "area_id" to null,
    )

    @Test fun `곳 이름 - 정리 안 됨, 목록의 곳, 보관된 곳`() {
        assertEquals("정리 안 됨", placeNameOf(before, places))
        assertEquals("팀 운영", placeNameOf(json("project_id" to null, "area_id" to "a1"), places))
        assertEquals("보관된 곳", placeNameOf(json("project_id" to "old"), places))
        assertEquals(places[0], placeOf(json("project_id" to "p1"), places))
    }

    @Test fun `고치기 제안 - 달라진 칸만 전후로, 전부 같으면 없음`() {
        val after = JsonObject(before + mapOf("project_id" to JsonPrimitive("p1"), "due_date" to JsonPrimitive("2026-12-14"), "priority" to JsonPrimitive(1)))
        val name = { o: JsonObject -> placeNameOf(o, places) }
        val lines = changeLines(before, after, name)
        assertEquals(3, lines.size)
        assertEquals(ChangeLine("곳", "정리 안 됨", "가상 상담 도입"), lines[0])
        assertEquals(ChangeLine("중요도", "보통", "높음"), lines[2])
        assertEquals(emptyList<ChangeLine>(), changeLines(before, before, name))
    }

    @Test fun `녹음 변경 제안 - 바뀌는 칸만 들어 있어도 그대로`() {
        val lines = changeLines(before, json("due_date" to "2026-12-14"), { "" })
        assertEquals(1, lines.size)
        assertEquals("기한", lines[0].label)
        assertEquals("12/10(목)", lines[0].from)
    }

    @Test fun `아래 줄 - 고치기만 고르면 추가할 곳 숨김, 새 할 일이 섞이면 그대로`() {
        assertEquals(true, changesOnly(selectedNewCount = 0, selectedCount = 1, listHasNew = true))
        assertEquals(false, changesOnly(selectedNewCount = 1, selectedCount = 2, listHasNew = true))
        // 아무것도 안 골랐으면 목록에 새 할 일 후보가 있을 때만 곳을 미리 고를 수 있게 둔다
        assertEquals(false, changesOnly(selectedNewCount = 0, selectedCount = 0, listHasNew = true))
        assertEquals(true, changesOnly(selectedNewCount = 0, selectedCount = 0, listHasNew = false))
        assertEquals("선택한 항목 반영 (1)", approveButtonText(true, 1))
        assertEquals("선택한 할 일 추가 (3)", approveButtonText(false, 3))
    }

    @Test fun `승인 알림 - 한 곳, 제안한 곳대로, 고치기만, 섞임`() {
        assertEquals("할 일 2개를 ‘가상 상담 도입’에 추가했어요", approvedText(2, 0, listOf("가상 상담 도입")))
        assertEquals("할 일 3개를 제안한 곳대로 추가했어요", approvedText(3, 0, listOf("가상 상담 도입", "정리 안 됨")))
        assertEquals("후보 1개를 반영했어요", approvedText(0, 1, emptyList()))
        assertEquals("할 일 2개를 추가하고 1개를 바꿨어요", approvedText(2, 1, listOf("가상 상담 도입")))
    }
}
