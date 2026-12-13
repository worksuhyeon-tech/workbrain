package com.workbrain.app.review

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.workbrain.app.data.Place
import com.workbrain.app.data.PlaceType
import com.workbrain.app.tasks.PlaceField
import com.workbrain.app.tasks.UNSORTED
import com.workbrain.app.ui.Wb
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// '추가할 곳'(DEC-68·69): 승인하는 할 일 후보가 들어갈 프로젝트·반복실행. 기록 상세와 검토함이 같이 쓴다

/** 추가할 곳 '제안한 곳대로'(DEC-121): 새 할 일마다 Claude가 제안한 곳·녹음 후보 규칙대로 */
const val PER_ROW_LABEL = "제안한 곳대로"

/**
 * 아래 버튼 줄 바로 위 한 줄: '추가할 곳' [고르기 ▾] (목업 S05 xt-bar).
 * perRow: 고른 새 할 일들이 들어갈 곳이 섞여 값 이름이 '제안한 곳대로'인지. onPerRow가 있으면 고르기 맨 위에 '제안한 곳대로'(직접 고른 곳 풀기)
 */
@Composable
fun AddPlaceRow(place: Place?, places: List<Place>, perRow: Boolean = false, onPerRow: (() -> Unit)? = null, onPick: (Place?) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("추가할 곳", style = MaterialTheme.typography.labelLarge, color = Wb.colors.muted)
        PlaceField(
            label = if (perRow) PER_ROW_LABEL else place?.name ?: UNSORTED,
            type = if (perRow) PlaceType.PROJECT else place?.type,
            places = places,
            modifier = Modifier.weight(1f).padding(start = 12.dp).height(40.dp),
            first = onPerRow?.let { PER_ROW_LABEL to it },
            onPick = onPick,
        )
    }
}

/** 제안·할 일 값의 곳 칸(project_id·area_id) → 고를 수 있는 곳. 정리 안 됨이거나 보관돼 목록에 없으면 null */
fun placeOf(json: JsonObject, places: List<Place>): Place? {
    val projectId = json.str("project_id")
    val areaId = json.str("area_id")
    return places.firstOrNull { (it.type == PlaceType.PROJECT && it.id == projectId) || (it.type == PlaceType.AREA && it.id == areaId) }
}

/** 곳 이름: 정리 안 됨 · 곳 이름 · 목록에 없으면 '보관된 곳'(검토함 Claude 제안의 곳 칩·'곳' 줄) */
fun placeNameOf(json: JsonObject, places: List<Place>): String =
    if (json.str("project_id") == null && json.str("area_id") == null) UNSORTED else placeOf(json, places)?.name ?: "보관된 곳"

/**
 * 검토함 승인 알림(모두 반영됐을 때, 웹 rules/review.approvedText와 같음). placeNames = 새 할 일들이 들어간 곳 이름(겹침 없이).
 * 새 할 일과 고치기가 섞이면 '할 일 N개를 추가하고 M개를 바꿨어요'(DEC-121)
 */
fun approvedText(newCount: Int, changeCount: Int, placeNames: List<String>): String = when {
    newCount > 0 && changeCount > 0 -> "할 일 ${newCount}개를 추가하고 ${changeCount}개를 바꿨어요"
    newCount == 0 -> "후보 ${changeCount}개를 반영했어요"
    placeNames.size == 1 -> "할 일 ${newCount}개를 ‘${placeNames[0]}’에 추가했어요"
    else -> "할 일 ${newCount}개를 $PER_ROW_LABEL 추가했어요"
}

/**
 * 아래 줄을 '고치기만' 모양으로 둘지(DEC-124 ④): '추가할 곳'은 새 할 일 후보에만 쓰이므로,
 * 고른 것이 모두 기존 할 일 고치기 제안이거나 · 아무것도 안 골랐는데 목록에 새 할 일 후보가 없으면 숨긴다.
 * 새 할 일 후보가 하나라도 섞이면 지금처럼(추가할 곳 + '선택한 할 일 추가')
 */
fun changesOnly(selectedNewCount: Int, selectedCount: Int, listHasNew: Boolean): Boolean =
    if (selectedCount > 0) selectedNewCount == 0 else !listHasNew

/** 승인 버튼 글: 고치기만이면 '선택한 항목 반영', 아니면 '선택한 할 일 추가' */
fun approveButtonText(changesOnly: Boolean, count: Int): String =
    if (changesOnly) "선택한 항목 반영 ($count)" else "선택한 할 일 추가 ($count)"

/** 프로젝트 ID → 고를 수 있는 곳(보관된 프로젝트는 목록에 없어서 null) */
fun projectPlace(projectId: String?, places: List<Place>): Place? =
    projectId?.let { id -> places.firstOrNull { it.type == PlaceType.PROJECT && it.id == id } }

/** 할 일이 들어갈 곳의 키(task 표·approve_proposal 공통): 프로젝트면 project_id, 반복실행이면 area_id, 정리 안 됨이면 없음 */
fun placeKeys(place: Place?): Map<String, JsonPrimitive> {
    if (place == null) return emptyMap()
    val key = if (place.type == PlaceType.PROJECT) "project_id" else "area_id"
    return mapOf(key to JsonPrimitive(place.id))
}

/** 결정 → 새 할 일에 넣는 task 표 칸(고치기 창 값 중). owner_basis 같은 후보 전용 칸은 task 표에 없다 */
private val TASK_COLUMNS = setOf("title", "owner_kind", "assignee", "due_date", "due_time", "due_ambiguous", "due_text")

/**
 * 결정 카드 '할 일로 만들기'(DEC-48)의 task 행: 고치기 창 값에서 task 표에 있는 칸만 남기고 들어갈 곳 키를 더한다.
 * 고치기 창은 후보 승인용 값(owner_basis, DEC-76)까지 돌려주는데, 그 칸을 task 표에 넣으면 서버가 거부해 만들기가 실패했다(11/13 사용자 제보)
 */
fun decisionTaskFields(fields: JsonObject, place: Place?): JsonObject =
    JsonObject(fields.filterKeys { it in TASK_COLUMNS } + placeKeys(place))

/**
 * 새 할 일 후보를 승인할 때 '추가할 곳'을 승인 함수가 읽는 위치 키로 고친 값에 더한다(approve_proposal이 project_id·area_id를 읽음).
 * 화면에 보이는 '추가할 곳'이 곧 들어갈 곳이다: '정리 안 됨'이면 두 키를 비워 보내, AI가 후보에 적어 둔 프로젝트로
 * 몰래 들어가지 않게 한다(DEC-75, 기록 단위 연결 제안만 쓰기로 함)
 */
fun withPlace(edits: JsonObject?, place: Place?): JsonObject =
    JsonObject(edits.orEmpty() + mapOf("project_id" to JsonNull, "area_id" to JsonNull) + placeKeys(place))
