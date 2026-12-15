package com.workbrain.app.data

import com.workbrain.app.Supa
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import io.ktor.client.statement.bodyAsText

/*
 * 프로젝트 결정·미결(FR-18 1단계, DEC-125, 서버 0050 — 웹 data/decisions.ts와 같은 표·함수).
 * 줄은 서버 함수로만 바뀐다: 검토함 승인(approve_proposal) · 서랍 [고치기](wb_edit_decision)
 */

/** project_decision 한 줄(바뀌면 새 줄, 옛 줄은 nextId로 새 줄을 가리킴). kind: decision · open, status: active · replaced · resolved · deleted */
@Serializable data class DecisionLine(
    val id: String,
    val kind: String,
    val body: String,
    val status: String,
    @SerialName("next_id") val nextId: String? = null,
    @SerialName("source_record_id") val sourceRecordId: String? = null,
    @SerialName("meeting_title") val meetingTitle: String? = null,
    /** 회의 시각(직접 고쳐도 그대로) */
    @SerialName("decided_at") val decidedAt: String,
    val quote: String? = null,
    /** ai-approved(검토함에서 승인) · user(직접 고침) */
    @SerialName("applied_by") val appliedBy: String,
    val version: Int,
    /** 이 줄을 넣은 때(직접 고친 줄은 고친 때) */
    @SerialName("created_at") val createdAt: String,
) {
    val isOpen: Boolean get() = kind == "open"
}

/** 검토함에서 기다리는 이 프로젝트의 결정 제안(카드 아래 '…에서 온 제안 N건') */
data class PendingDecision(val origin: String, val recordId: String?, val recordTitle: String?, val recordAt: String?)

/** 지운 줄을 뺀 모든 줄(지금 줄 + 옛 줄 — 이력을 잇는 데 쓴다)과 대기 제안 */
data class ProjectDecisions(val lines: List<DecisionLine>, val pending: List<PendingDecision>)

@Serializable private data class PendingDecisionRow(val origin: String = "analysis", @SerialName("after_json") val after: JsonObject? = null)

/** 지난 회의 정리 결과(sweep_decisions): 이번에 만든 제안 수 · 남은 프로젝트 수 */
data class DecisionSweep(val made: Int, val done: Int, val remaining: Int)

object Decisions {
    private val db get() = Supa.client
    private const val LINE_COLUMNS = "id,kind,body,status,next_id,source_record_id,meeting_title,decided_at,quote,applied_by,version,created_at"

    suspend fun load(projectId: String): ProjectDecisions {
        val lines = db.from("project_decision").select(Columns.raw(LINE_COLUMNS)) {
            filter { eq("project_id", projectId); neq("status", "deleted") }
        }.decodeList<DecisionLine>()
        // 대기 제안은 보조 정보라 못 읽어도 목록은 보여 준다
        val pending = runCatching {
            db.from("change_proposal").select(Columns.list("origin", "after_json")) {
                filter { eq("target_type", "decision"); eq("target_id", projectId); eq("status", "pending") }
            }.decodeList<PendingDecisionRow>()
        }.getOrDefault(emptyList()).map { p ->
            fun text(key: String) = (p.after?.get(key) as? JsonPrimitive)?.contentOrNull
            PendingDecision(p.origin, text("record_id"), text("record_title"), text("record_at"))
        }
        return ProjectDecisions(lines, pending)
    }

    /**
     * 서랍 [고치기](서버 wb_edit_decision): body를 주면 새 줄로 고치고(옛 줄은 이력), null이면 지운다.
     * 결과: saved · deleted · unchanged · conflict(그사이 바뀜) · archived(보관한 프로젝트, WB409)
     */
    suspend fun edit(id: String, body: String?, baseVersion: Int): String =
        runCatching {
            db.postgrest.rpc("wb_edit_decision", buildJsonObject {
                put("p_id", id)
                put("p_body", body?.let { JsonPrimitive(it) } ?: JsonNull)
                put("p_base_version", baseVersion)
            }).decodeAs<JsonObject>()["result"]?.jsonPrimitive?.content ?: ""
        }.getOrElse { e -> if (e.message.orEmpty().contains("WB409")) "archived" else throw e }

    /**
     * 지난 회의 정리(Design §3.25 '처음 한 번'): 확정 연결했지만 아직 견주지 않은 회의를 프로젝트마다 이어 견줘 검토함에 넣는다.
     * 처리 함수가 한 번에 프로젝트 몇 개씩 하고 남은 수를 알려 준다. 남은 게 없거나, 이번에 하나도 못 했거나(실패·예산 대기선), 5번을 부르면 멈춘다
     */
    suspend fun sweep(): DecisionSweep {
        var made = 0
        var done = 0
        var remaining = 0
        repeat(5) {
            val res = Server.invokeFunction("process-record", buildJsonObject { put("action", "sweep_decisions") })
            val json = Json.parseToJsonElement(res.bodyAsText()) as JsonObject
            val doneNow = json["done"]?.jsonPrimitive?.intOrNull ?: 0
            made += json["made"]?.jsonPrimitive?.intOrNull ?: 0
            done += doneNow
            remaining = json["remaining"]?.jsonPrimitive?.intOrNull ?: 0
            if (remaining == 0 || doneNow == 0) return DecisionSweep(made, done, remaining)
        }
        return DecisionSweep(made, done, remaining)
    }
}
