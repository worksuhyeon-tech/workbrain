package com.workbrain.app.record

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 기기 안 녹음 보관: files/recordings/<세션ID>/seg-*.m4a + session.json (앱 전용 저장소, 다른 앱이 못 읽음) */
data class RecordingSession(
    val id: String,
    val title: String,
    val startedAt: Long,
    /** recording · stopped · interrupted(앱이 강제 종료돼 정지 버튼 없이 끝남) · failed */
    val status: String,
    val durationMs: Long,
    val segments: Int,
    val bytes: Long,
    /** 서버에 만든 기록 ID(올리기 시작 뒤) */
    val recordId: String? = null,
    /** 서버 진행: uploaded(올림 완료) · ready(회의록·할 일 후보 나옴) · failed(서버가 더 시도하지 않음) · 그 밖은 null */
    val serverState: String? = null,
    /** failed일 때 서버가 알려 준 까닭('세 번 실패해 멈췄어요 · 전사 실패: …'). 앱을 다시 열어도 목록에 그대로 보인다 */
    val serverError: String? = null,
    /** 처리 완료 시각. 이때부터 7일 뒤 기기 음성을 자동으로 지운다 */
    val readyAt: Long? = null,
    /** 기기 음성을 지웠는지(목록 줄과 서버 기록 연결은 남긴다) */
    val audioDeleted: Boolean = false,
    /** 참석자(DEC-39). 올릴 때 기록과 함께 올라간다 */
    val attendees: List<String> = emptyList(),
    /** 어디서 왔나: recording(앱 녹음) · upload(파일 가져오기) · call-share(통화 녹음 공유), DEC-40 */
    val channel: String = "recording",
    /** 휴지통에 넣은 시각(DEC-51). 있으면 녹음 목록에서 빠지고 휴지통에만 보인다 */
    val trashedAt: Long? = null,
    /** 목록에 들어온 시각. 가져온 파일은 startedAt이 파일 날짜(몇 달 전일 수 있음)라, 방금 가져온 것이 맨 위에 오도록 이 값으로 줄 세운다 */
    val addedAt: Long = startedAt,
    /** 녹음 중 '현재 지점 표시'로 남긴 시각(녹음 시작부터 ms, DEC-68). 지금은 기기에만 있고 서버로 올리지 않는다 */
    val bookmarks: List<Long> = emptyList(),
    /** 캘린더 회의 일정으로 채운 녹음(FR-24b) — 올리기 창 종류를 '회의'로 시작한다 */
    val meetingUsed: Boolean = false,
    /** 올릴 때 고른 종류: meeting · call · memo · work(업무 메모 — 목록 덧말에 '업무 메모', FR-35). 올리기 전·예전에 올린 녹음은 null */
    val kind: String? = null,
) {
    /** 서버에 음성이 다 올라가 있어 기기 사본이 없어도 되는 상태 */
    val serverHasAudio get() = serverState == "uploaded" || serverState == "ready"
}

/** 녹음에 미리 고른 프로젝트(DEC-69, 목업 S04 '📁 프로젝트는 나중에'). 올릴 때 서버 기록에 연결한다 */
data class ChosenProject(val id: String, val name: String)

/**
 * 다음 녹음의 프로젝트: 녹음 전에 고르면 여기 두고, 녹음을 시작하면 그 녹음으로 옮겨 붙인 뒤 비운다(참석자와 같은 방식).
 * 회의마다 프로젝트가 달라 지난 녹음의 프로젝트가 다음 녹음에 잘못 붙지 않게 한다. 기기에만 둔다
 */
object NextProject {
    private const val PREFS = "next_recording"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun get(context: Context): ChosenProject? {
        val p = prefs(context)
        val id = p.getString("project_id", null)?.takeIf { it.isNotEmpty() } ?: return null
        return ChosenProject(id, p.getString("project_name", null).orEmpty())
    }

    fun set(context: Context, project: ChosenProject?) {
        prefs(context).edit().putString("project_id", project?.id).putString("project_name", project?.name).apply()
    }

    fun take(context: Context): ChosenProject? = get(context).also { set(context, null) }
}

object RecordingStore {
    private const val META = "session.json"
    /** 처리 완료 후 기기 음성 보관 기간(사용자 결정 2026-10-18: 7일 뒤 자동 삭제 + 바로 지우기) */
    const val KEEP_AFTER_READY_MS = 7L * 24 * 60 * 60 * 1000
    /** 휴지통 보관 기간(DEC-51: 서버 음성 보관 30일과 맞춤). 지나면 목록 줄만 없앤다 */
    const val KEEP_IN_TRASH_MS = 30L * 24 * 60 * 60 * 1000

    private fun root(context: Context) = File(context.filesDir, "recordings").apply { mkdirs() }

    /** 앱 녹음의 처음 이름 '녹음 12/7 10:00'. 일정으로 채운 제목을 [빼기]하면 이 이름으로 돌아간다(FR-24b) */
    fun defaultTitle(startedAt: Long): String = "녹음 " + SimpleDateFormat("M/d HH:mm", Locale.KOREA).format(Date(startedAt))

    fun create(context: Context): File {
        val now = Date()
        val id = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now)
        val dir = File(root(context), id).apply { mkdirs() }
        write(dir, JSONObject()
            .put("id", id)
            .put("title", defaultTitle(now.time))
            .put("startedAt", now.time)
            .put("status", "recording")
            .put("durationMs", 0L)
            .put("confirmedMs", 0L))
        return dir
    }

    /**
     * 가져온 파일(DEC-40): 세션 폴더에 import.<확장자>로 복사해 두고, 앱 녹음처럼 목록·올리기·지우기를 함께 쓴다.
     * 시작 시각은 파일의 수정 시각(통화 시각에 가까움)을 쓰고, 녹음 조각과 달리 합치지 않고 그대로 올린다.
     */
    fun createImported(context: Context, title: String, startedAt: Long, durationMs: Long, channel: String): File {
        val base = "import-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        var dir = File(root(context), base)
        var n = 1
        while (dir.exists()) dir = File(root(context), "$base-${n++}")
        dir.mkdirs()
        write(dir, JSONObject()
            .put("id", dir.name)
            .put("title", title)
            .put("startedAt", startedAt)
            .put("addedAt", System.currentTimeMillis())
            .put("status", "imported")
            .put("durationMs", durationMs)
            .put("channel", channel))
        return dir
    }

    fun importedFile(dir: File): File? = dir.listFiles { f -> f.name.startsWith("import.") }.orEmpty().firstOrNull()

    /** 기기에 남은 음성 파일: 녹음 조각 또는 가져온 파일 */
    private fun audioFiles(dir: File): List<File> = segmentFiles(dir) + listOfNotNull(importedFile(dir))

    fun title(dir: File): String = read(dir)?.optString("title").orEmpty()

    fun startedAt(dir: File): Long? = read(dir)?.optLong("startedAt")?.takeIf { it > 0 }

    fun setTitle(dir: File, title: String) = update(dir) { it.put("title", title) }

    fun setAttendees(dir: File, names: List<String>) = update(dir) { it.put("attendees", JSONArray(names)) }

    fun setKind(dir: File, kind: String) = update(dir) { it.put("kind", kind) }

    private fun attendees(m: JSONObject): List<String> =
        m.optJSONArray("attendees")?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty()

    fun readAttendees(dir: File): List<String> = read(dir)?.let(::attendees).orEmpty()

    fun setProject(dir: File, project: ChosenProject?) = update(dir) { putProject(it, project) }

    private fun putProject(m: JSONObject, project: ChosenProject?) {
        if (project == null) {
            m.remove("projectId"); m.remove("projectName")
        } else {
            m.put("projectId", project.id).put("projectName", project.name)
        }
    }

    private fun project(m: JSONObject): ChosenProject? {
        val id = m.optString("projectId").ifEmpty { return null }
        return ChosenProject(id, m.optString("projectName"))
    }

    fun readProject(dir: File): ChosenProject? = read(dir)?.let(::project)

    // ── 캘린더 회의 일정(FR-24b, Design §3.17): meeting = {off:true} 또는 일정·채운 것. 없으면 아직 안 정함 ──

    fun readMeeting(dir: File): MeetingState = read(dir)?.let(::meeting) ?: MeetingState.None

    private fun meeting(m: JSONObject): MeetingState {
        val j = m.optJSONObject("meeting") ?: return MeetingState.None
        if (j.optBoolean("off")) return MeetingState.Off
        val added = j.optJSONArray("added")?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty()
        val project = j.optString("projectId").ifEmpty { null }?.let { ChosenProject(it, j.optString("projectName")) }
        return MeetingState.Used(
            MeetingUse(j.optString("eventId"), j.optString("title"), j.optString("start"), j.optString("end"), j.optBoolean("titleSet"), added, project),
        )
    }

    private fun putMeeting(m: JSONObject, state: MeetingState) {
        when (state) {
            MeetingState.None -> m.remove("meeting")
            MeetingState.Off -> m.put("meeting", JSONObject().put("off", true))
            is MeetingState.Used -> m.put("meeting", JSONObject()
                .put("eventId", state.use.eventId).put("title", state.use.title)
                .put("start", state.use.start).put("end", state.use.end)
                .put("titleSet", state.use.titleSet).put("added", JSONArray(state.use.added))
                .apply { state.use.project?.let { put("projectId", it.id).put("projectName", it.name) } })
        }
    }

    /**
     * 일정 상태와 제목·참석자·프로젝트를 한 번에 바꾼다(읽고 고쳐 쓰는 사이에 화면·서비스가 끼어들지 않게).
     * change가 null을 돌려주면 그대로 둔다
     */
    fun changeMeeting(dir: File, change: (RecDraft, MeetingState) -> Pair<RecDraft, MeetingState>?) = update(dir) { m ->
        val draft = RecDraft(m.optString("title"), attendees(m), project(m))
        val (next, state) = change(draft, meeting(m)) ?: return@update
        m.put("title", next.title).put("attendees", JSONArray(next.attendees))
        putProject(m, next.project)
        putMeeting(m, state)
    }

    fun addBookmark(dir: File, atMs: Long) = update(dir) { m ->
        m.put("bookmarks", (m.optJSONArray("bookmarks") ?: JSONArray()).put(atMs))
    }

    private fun bookmarks(m: JSONObject): List<Long> =
        m.optJSONArray("bookmarks")?.let { a -> List(a.length()) { a.optLong(it) } }.orEmpty()

    /** 조각이 확정될 때마다 기록해 두면, 강제 종료 뒤에도 어디까지 남았는지 안다 */
    fun updateProgress(dir: File, confirmedMs: Long) = update(dir) { it.put("confirmedMs", confirmedMs) }

    fun finish(dir: File, durationMs: Long, status: String = "stopped") = update(dir) { it.put("status", status).put("durationMs", durationMs) }

    fun dir(context: Context, id: String) = File(root(context), id)

    fun segmentFiles(dir: File): List<File> =
        dir.listFiles { f -> f.name.startsWith("seg-") && f.name.endsWith(".m4a") }.orEmpty().sortedBy { it.name }

    /** 올리기 진행 상태를 기록해 두어 앱을 다시 열어도 이어서 처리할 수 있게 한다 */
    fun setServer(dir: File, recordId: String, serverState: String?, serverError: String? = null) = update(dir) { m ->
        m.put("recordId", recordId).put("serverState", serverState ?: "")
        if (serverError != null) m.put("serverError", serverError) else m.remove("serverError")
        if (serverState == "ready" && !m.has("readyAt")) m.put("readyAt", System.currentTimeMillis())
    }

    /** 기기 음성 조각만 지운다. 서버 기록 연결(회의록 보기)은 남긴다 */
    fun deleteAudio(dir: File) {
        audioFiles(dir).forEach { it.delete() }
        File(dir, "upload.m4a").delete()
        update(dir) { it.put("audioDeletedAt", System.currentTimeMillis()) }
    }

    /** 올리지 않은 녹음을 버리거나 휴지통에서 영구 삭제할 때: 세션 통째로 지운다(서버 기록은 그대로) */
    fun deleteSession(dir: File) {
        dir.deleteRecursively()
    }

    /**
     * 휴지통으로(DEC-51): 서버에 올라간 녹음만 온다. 기기 음성은 바로 지우고 목록 줄(서버 기록 연결)만 30일 둔다.
     * 서버의 음성·전사·회의록·할 일 후보는 건드리지 않으므로 되살리면 그대로 다시 열린다.
     */
    fun trash(dir: File) {
        deleteAudio(dir)
        update(dir) { it.put("trashedAt", System.currentTimeMillis()) }
    }

    fun restore(dir: File) = update(dir) { it.remove("trashedAt") }

    /**
     * 처리 완료 후 7일 지난 기기 음성과, 휴지통에서 30일 지난 줄을 지운다. 앱을 열 때마다 부른다.
     * 이 기능 전에 처리된 녹음은 완료 시각이 없으므로 지금부터 7일을 센다(바로 지우지 않음).
     */
    fun purgeExpired(context: Context, now: Long = System.currentTimeMillis()): Int {
        var purged = 0
        root(context).listFiles().orEmpty().filter { it.isDirectory }.forEach { dir ->
            val m = read(dir) ?: return@forEach
            if (m.has("trashedAt")) {
                if (now - m.optLong("trashedAt") >= KEEP_IN_TRASH_MS) { deleteSession(dir); purged++ }
                return@forEach
            }
            if (m.optString("serverState") != "ready") return@forEach
            if (!m.has("readyAt")) { write(dir, m.put("readyAt", now)); return@forEach }
            if (now - m.optLong("readyAt") >= KEEP_AFTER_READY_MS && audioFiles(dir).isNotEmpty()) {
                deleteAudio(dir)
                purged++
            }
        }
        return purged
    }

    /** 녹음 목록(휴지통 제외) */
    fun list(context: Context, activeId: String?): List<RecordingSession> = sessions(context, activeId, trashed = false)

    /** 휴지통(최근에 버린 것부터) */
    fun listTrash(context: Context): List<RecordingSession> =
        sessions(context, activeId = null, trashed = true).sortedByDescending { it.trashedAt }

    private fun sessions(context: Context, activeId: String?, trashed: Boolean): List<RecordingSession> =
        root(context).listFiles().orEmpty().filter { it.isDirectory }.mapNotNull { dir ->
            val m = read(dir) ?: return@mapNotNull null
            if (m.has("trashedAt") != trashed) return@mapNotNull null
            val segs = audioFiles(dir)
            var status = m.optString("status")
            var duration = m.optLong("durationMs")
            // '녹음 중'으로 남았는데 지금 녹음하고 있지 않으면, 앱이 강제 종료된 것이다. 확정 저장된 시간까지만 남는다
            if (status == "recording" && dir.name != activeId) {
                status = "interrupted"
                duration = m.optLong("confirmedMs")
            }
            RecordingSession(
                id = dir.name,
                title = m.optString("title"),
                startedAt = m.optLong("startedAt"),
                status = status,
                durationMs = duration,
                segments = segs.size,
                bytes = segs.sumOf { it.length() },
                recordId = m.optString("recordId").ifEmpty { null },
                serverState = m.optString("serverState").ifEmpty { null },
                serverError = m.optString("serverError").ifEmpty { null },
                readyAt = m.optLong("readyAt").takeIf { m.has("readyAt") },
                audioDeleted = m.has("audioDeletedAt"),
                attendees = attendees(m),
                channel = m.optString("channel").ifEmpty { "recording" },
                trashedAt = m.optLong("trashedAt").takeIf { m.has("trashedAt") },
                addedAt = m.optLong("addedAt", m.optLong("startedAt")),
                bookmarks = bookmarks(m),
                meetingUsed = meeting(m) is MeetingState.Used,
                kind = m.optString("kind").ifEmpty { null },
            )
        }.sortedByDescending { it.addedAt }

    private fun read(dir: File): JSONObject? =
        runCatching { JSONObject(File(dir, META).readText()) }.getOrNull()

    /**
     * 메타를 읽고 고쳐 쓰는 것은 한 번에 하나만: 녹음 서비스(10초마다 확정 시각)·녹음 화면(참석자·프로젝트)·
     * 일정 채우기(FR-24b)가 같은 파일을 고쳐, 동시에 쓰면 한쪽 변경이 사라질 수 있다
     */
    private val lock = Any()

    private fun update(dir: File, change: (JSONObject) -> Unit) = synchronized(lock) {
        val m = read(dir) ?: return@synchronized
        change(m)
        write(dir, m)
    }

    // 쓰는 도중 종료돼도 메타 파일이 깨지지 않게 임시 파일에 쓰고 바꿔 끼운다
    private fun write(dir: File, json: JSONObject) {
        val tmp = File(dir, "$META.tmp")
        tmp.writeText(json.toString())
        tmp.renameTo(File(dir, META))
    }
}
