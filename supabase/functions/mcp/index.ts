// Claude MCP 커넥터(FR-21, DEC-116·DEC-120·DEC-121, Design §4.8). Claude(웹·폰 앱·Claude Code)가 할 일을 넣고 읽는다.
// 곳을 짐작한 새 할 일과 있는 할 일 고치기는 검토함 제안으로만 넣는다(wb_mcp_suggest, 사용자가 앱에서 승인).
// 업무 메모(FR-35, DEC-126)는 Claude가 정리한 지식 줄을 검토 없이 바로 저장하고(wb_mcp_save_work_memo), 글자로 찾는다.
// - GET  /mcp/.well-known/oauth-protected-resource : 열쇠를 어디서 받는지 알려 준다(열쇠 없이)
// - POST /mcp : MCP Streamable HTTP(상태 없음, JSON 응답). 열쇠가 없거나 틀리면 401 + 안내 머리
// 열쇠 검사: getUser로 세션이 살아 있는지(끊은 연결은 바로 막힘) + 열쇠의 client_id가 등록한 Claude 앱인지.
// 서버 키를 쓰지 않고 받은 열쇠로 읽고 쓴다 → 앱·웹과 같은 RLS·열 권한·트리거.
// 로그에는 열쇠·할 일 제목·검색어·근거를 남기지 않는다(도구 이름·결과 코드만, G4).
// 배포: npx -y supabase@2.122.0 functions deploy mcp --project-ref xupzzlpmysnljxlmygjy --no-verify-jwt --use-api
import { createClient, type SupabaseClient } from "jsr:@supabase/supabase-js@2";
import { McpServer } from "npm:@modelcontextprotocol/sdk@1.25.3/server/mcp.js";
import { WebStandardStreamableHTTPServerTransport } from "npm:@modelcontextprotocol/sdk@1.25.3/server/webStandardStreamableHttp.js";
import { z } from "npm:zod@4.1.13";
import {
  addDays,
  addedText,
  bearerOf,
  byDue,
  challengeHeader,
  changeLines,
  checkAddTask,
  checkReason,
  checkSuggestChange,
  FIND_LIMIT,
  findText,
  groupToday,
  jwtClaims,
  matchPlace,
  type Place,
  placeMissText,
  placesText,
  protectedResource,
  refusedText,
  seoulToday,
  serverErrorOf,
  sortPlaces,
  suggestedChangeText,
  suggestedTaskText,
  type TaskRow,
  todayText,
  type ToolName,
  UNSORTED,
} from "../_shared/mcp.ts";
import { checkWorkMemo, MEMO_FIND_LIMIT, MEMO_QUERY_MAX, memoFindText, type MemoLine, memoRefusedText, memoSavedText } from "../_shared/work-memo.ts";

const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const ANON_KEY = Deno.env.get("SUPABASE_ANON_KEY")!;
/** Supabase 대시보드에 등록한 'Claude' OAuth 앱 ID. 비어 있으면 아직 준비 안 됨(503) */
const CLIENT_ID = Deno.env.get("MCP_CLIENT_ID");

const TASK_COLUMNS =
  "id,title,status,priority,owner_kind,assignee,due_date,due_time,due_ambiguous,due_text,done_at,held_at,parent_id,parent:parent_id(title),project(name,archived_at),area(name,archived_at)";

const json = (status: number, body: unknown, headers: Record<string, string> = {}) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json", ...headers } });

const unauthorized = (why: string) => {
  console.warn("mcp unauthorized", why);
  return json(401, { error: "invalid_token" }, { "WWW-Authenticate": challengeHeader(SUPABASE_URL) });
};

type ToolResult = { content: { type: "text"; text: string }[]; isError?: boolean };
const text = (t: string): ToolResult => ({ content: [{ type: "text", text: t }] });
const fail = (t: string): ToolResult => ({ content: [{ type: "text", text: t }], isError: true });

class ToolError extends Error {
  constructor(readonly code: string, readonly userText: string) {
    super(code);
  }
}

/** 서버 답에서 값을 꺼낸다. 고른 칸 문자열로는 형을 알 수 없어(가져온 곳이 배열로 추론됨) 부르는 쪽이 형을 정한다 */
function must<T>(r: { data: unknown; error: { message: string } | null }): T {
  if (r.error) {
    const e = serverErrorOf(r.error.message);
    // 서버 오류 글에는 값이 섞일 수 있어 코드만 남긴다
    console.error("mcp db error", e.code);
    throw new ToolError(e.code, e.text);
  }
  return r.data as T;
}

/** 도구를 부를 때마다 접근 기록 한 줄(0048). 실패해도 도구 결과는 그대로 돌려준다 */
async function logCall(db: SupabaseClient, tool: ToolName, ok: boolean, taskId: string | null, code: string | null) {
  const { error } = await db.from("mcp_call").insert({ tool, ok, task_id: taskId, error_code: code });
  if (error) console.warn("mcp_call insert failed", tool, error.code);
}

/** 도구 본체를 감싸 기록·오류 문구를 한곳에서 */
function run(db: SupabaseClient, tool: ToolName, body: () => Promise<{ result: ToolResult; taskId?: string | null; code?: string | null }>) {
  return async (): Promise<ToolResult> => {
    try {
      const r = await body();
      await logCall(db, tool, !r.result.isError, r.taskId ?? null, r.code ?? null);
      return r.result;
    } catch (e) {
      const te = e instanceof ToolError ? e : new ToolError("server_error", "WorkBrain 서버에서 처리하지 못했어요. 잠시 뒤 다시 해 주세요.");
      if (!(e instanceof ToolError)) console.error("mcp tool failed", tool, (e as Error)?.name);
      await logCall(db, tool, false, null, te.code);
      return fail(te.userText);
    }
  };
}

/** 곳 이름 → 하나로 찾기. 못 찾거나 여럿이면 Claude에게 돌려줄 실패 결과 */
async function findPlace(db: SupabaseClient, asked: string, suffix: string): Promise<{ place: Place } | { result: ToolResult; code: string }> {
  const m = matchPlace(await loadPlaces(db), asked);
  if (m.kind === "found") return { place: m.place };
  return { result: fail(placeMissText(asked, m).replace(" 할 일은 넣지 않았어요.", suffix)), code: m.kind === "ambiguous" ? "place_ambiguous" : "place_not_found" };
}

const placeFields = (place: Place) => ({ project_id: place.type === "PROJECT" ? place.id : null, area_id: place.type === "AREA" ? place.id : null });

/** 검토함 제안 넣기(서버 0049). 거절은 오류가 아니라 결과 코드로 온다 */
async function suggest(db: SupabaseClient, taskId: string | null, after: Record<string, unknown>, reason: string, source: string | null) {
  const r = must<{ result: string; id?: string }>(await db.rpc("wb_mcp_suggest", { p_task_id: taskId, p_after: after, p_reason: reason, p_source: source }));
  return r.result === "suggested" && r.id ? { id: r.id } : refusedText(r.result);
}

async function loadPlaces(db: SupabaseClient): Promise<Place[]> {
  const [projects, areas] = await Promise.all([
    db.from("project").select("id,name").is("archived_at", null),
    db.from("area").select("id,name").is("archived_at", null),
  ]);
  const p = must<{ id: string; name: string }[]>(projects);
  const a = must<{ id: string; name: string }[]>(areas);
  return sortPlaces([
    ...p.map((x) => ({ type: "PROJECT" as const, id: x.id, name: x.name })),
    ...a.map((x) => ({ type: "AREA" as const, id: x.id, name: x.name })),
  ]);
}

function buildServer(db: SupabaseClient): McpServer {
  const server = new McpServer({ name: "workbrain", version: "0.1.0" });

  server.registerTool("list_places", {
    title: "프로젝트·반복실행 목록",
    description: "WorkBrain에서 할 일을 넣을 수 있는 곳(보관 안 된 프로젝트·반복실행) 이름 목록. add_task·suggest_task·suggest_change의 place에 이 이름을 쓴다.",
    inputSchema: {},
    annotations: { readOnlyHint: true },
  }, run(db, "list_places", async () => ({ result: text(placesText(await loadPlaces(db))) })));

  server.registerTool("add_task", {
    title: "할 일 넣기",
    description: "WorkBrain에 할 일 하나를 바로 넣는다(검토함을 거치지 않음). 날짜·시각은 한국 시간 기준으로 계산해서 넣는다. " +
      "기한이 '다음 주'처럼 날짜로 정할 수 없으면 due_text에 그 말을 그대로. " +
      // DEC-121: Claude가 짐작한 곳으로 바로 넣지 않는다(곳 정리는 사용자가 앱에서 승인)
      "place에는 사용자가 말했거나 대화에서 확인한 곳만 넣는다. 곳을 짐작만 했으면 이 도구 대신 suggest_task(검토함 제안), 짐작도 못 하면 place를 비워 '정리 안 됨'에. " +
      "이미 있는 할 일인지 먼저 find_tasks로 보고, 있으면 새로 넣지 말고 바꿀 것만 suggest_change로. " +
      "다른 사람이 할 일(팔로업)이면 person에 그 사람 이름. " +
      // 12/8 사용자 결정: 회의록에서 뽑은 할 일이 검토함 없이 한꺼번에 들어가지 않게, 여러 개면 먼저 보여 주고 고르게 한다
      "여러 개를 한꺼번에 넣을 때(회의록·메모·대화에서 할 일을 뽑을 때 등)는 넣기 전에 넣을 목록(제목·곳·기한·담당)을 먼저 보여 주고, " +
      "사용자가 고르거나 고친 뒤에 넣는다. 사용자가 할 일 하나를 콕 집어 넣으라고 하면 바로 넣는다.",
    inputSchema: {
      title: z.string().describe("할 일 제목(1~200자)"),
      due_date: z.string().optional().describe("기한 날짜 YYYY-MM-DD(한국 날짜)"),
      due_time: z.string().optional().describe("기한 시각 HH:MM(24시간, 한국 시각). due_date와 같이"),
      due_text: z.string().optional().describe("날짜로 정할 수 없는 기한 원문(예: 다음 주, 이번 달 안). due_date와 같이 쓰지 않음"),
      place: z.string().optional().describe("사용자가 말했거나 확인한 프로젝트·반복실행 이름(list_places). 비우면 '정리 안 됨'"),
      person: z.string().optional().describe("다른 사람이 할 일이면 그 사람 이름(팔로업). 내 할 일이면 비움"),
      priority: z.number().int().optional().describe("1 높음 · 2 보통(기본) · 3 낮음"),
      subtasks: z.array(z.string()).optional().describe("하위 할 일 제목 목록(최대 20개). 실제로 할 행동만 넣는다 — 메일에 쓸 내용·규칙 같은 메모는 넣지 않는다"),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: false },
  }, (input) =>
    run(db, "add_task", async () => {
      const checked = checkAddTask(input);
      if (!checked.ok) return { result: fail(checked.message), code: "invalid_input" };
      let place: Place | null = null;
      if (input.place?.trim()) {
        const found = await findPlace(db, input.place.trim(), " 할 일은 넣지 않았어요.");
        if (!("place" in found)) return found;
        place = found.place;
      }
      const fields = { ...checked.fields };
      if (place?.type === "PROJECT") fields.project_id = place.id;
      if (place?.type === "AREA") fields.area_id = place.id;
      const created = must<{ id: string }>(await db.from("task").insert(fields).select("id").single());
      let failed = 0;
      if (checked.subtasks.length > 0) {
        // 하위 곳은 서버가 상위 것을 넣는다(FR-23a). 하위만 실패하면 상위는 그대로 두고 알린다
        const { error } = await db.from("task").insert(checked.subtasks.map((title) => ({ title, owner_kind: "me", parent_id: created.id })));
        if (error) {
          console.warn("mcp subtask insert failed", serverErrorOf(error.message).code);
          failed = checked.subtasks.length;
        }
      }
      const today = seoulToday(new Date());
      const added = checked.subtasks.length - failed;
      return { result: text(addedText({ fields, place, subtasksAdded: added, subtasksFailed: failed }, today)), taskId: created.id, code: failed ? "subtasks_failed" : null };
    })());

  server.registerTool("suggest_task", {
    title: "새 할 일 제안(검토함)",
    description: "곳(프로젝트·반복실행)을 사용자가 말하지 않았는데 Claude가 짐작한 새 할 일을 WorkBrain 검토함에 제안한다. " +
      "바로 할 일이 되지 않고, 사용자가 앱 검토함에서 곳을 확인·승인해야 할 일이 된다. 사용자가 곳을 말했거나 확인했으면 이 도구 대신 add_task. " +
      "넣기 전에 find_tasks로 이미 있는 할 일인지 보고, 있으면 suggest_change. 여러 개를 한꺼번에 제안할 때는 넣기 전에 목록(제목·짐작한 곳·기한·담당)을 먼저 보여 준다. " +
      "reason에는 근거 한 줄(원문 위치·문장), source에는 회의록 제목 같은 출처를 넣는다 — 검토함에 그대로 보인다.",
    inputSchema: {
      title: z.string().describe("할 일 제목(1~200자)"),
      place: z.string().describe("짐작한 프로젝트·반복실행 이름(list_places). 검토함에서 처음 값이 되고 사용자가 바꿀 수 있다"),
      reason: z.string().describe("근거 한 줄(1~200자). 원문 위치·문장, 예: 32:10 '시나리오 초안은 금요일까지'"),
      source: z.string().optional().describe("출처 제목(1~100자, 회의록 제목 등). 비우면 'Claude 대화'"),
      due_date: z.string().optional().describe("기한 날짜 YYYY-MM-DD(한국 날짜)"),
      due_time: z.string().optional().describe("기한 시각 HH:MM(24시간, 한국 시각). due_date와 같이"),
      due_text: z.string().optional().describe("날짜로 정할 수 없는 기한 원문(예: 다음 주). due_date와 같이 쓰지 않음"),
      person: z.string().optional().describe("다른 사람이 할 일이면 그 사람 이름(팔로업). 내 할 일이면 비움"),
      priority: z.number().int().optional().describe("1 높음 · 2 보통(기본) · 3 낮음"),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: false },
  }, (input) =>
    run(db, "suggest_task", async () => {
      const checked = checkAddTask(input);
      if (!checked.ok) return { result: fail(checked.message), code: "invalid_input" };
      const why = checkReason(input.reason, input.source);
      if (!why.ok) return { result: fail(why.message), code: "invalid_input" };
      if (!input.place?.trim()) return { result: fail("place(짐작한 곳)를 주세요. 곳을 짐작할 수 없으면 add_task로 '정리 안 됨'에 넣어요."), code: "invalid_input" };
      const found = await findPlace(db, input.place.trim(), " 제안은 넣지 않았어요.");
      if (!("place" in found)) return found;
      const after = { ...checked.fields, ...placeFields(found.place) };
      const r = await suggest(db, null, after, why.reason, why.source);
      if (!("id" in r)) return { result: fail(r.text), code: r.code };
      return { result: text(suggestedTaskText(after, found.place, seoulToday(new Date()))) };
    })());

  server.registerTool("suggest_change", {
    title: "할 일 고치기 제안(검토함)",
    description: "이미 있는 WorkBrain 할 일의 곳·제목·기한·담당·중요도를 바꾸자고 검토함에 제안한다. 바로 바뀌지 않고 사용자가 앱에서 승인해야 바뀐다. " +
      "task_id는 find_tasks·today_tasks 줄 끝 [id:…] 번호(사용자에게 보여 주지 않는다). 바꿀 칸만 준다. person에 '나'를 주면 내 할 일로. " +
      "끝내기·지우기·하위 할 일 바꾸기는 할 수 없다 — 사용자에게 앱에서 해 달라고 안내한다. " +
      "reason에는 근거 한 줄(원문 위치·문장), source에는 회의록 제목 같은 출처를 넣는다.",
    inputSchema: {
      task_id: z.string().describe("바꿀 할 일 번호(find_tasks·today_tasks 줄 끝 [id:…])"),
      reason: z.string().describe("근거 한 줄(1~200자). 원문 위치·문장"),
      source: z.string().optional().describe("출처 제목(1~100자, 회의록 제목 등). 비우면 'Claude 대화'"),
      place: z.string().optional().describe("옮길 프로젝트·반복실행 이름(list_places)"),
      title: z.string().optional().describe("새 제목(1~200자)"),
      due_date: z.string().optional().describe("새 기한 날짜 YYYY-MM-DD(한국 날짜)"),
      due_time: z.string().optional().describe("새 기한 시각 HH:MM(24시간). due_date와 같이"),
      due_text: z.string().optional().describe("날짜로 정할 수 없는 새 기한 원문(예: 다음 주). due_date와 같이 쓰지 않음"),
      person: z.string().optional().describe("새 담당: 다른 사람 이름(팔로업) 또는 '나'"),
      priority: z.number().int().optional().describe("새 중요도 1 높음 · 2 보통 · 3 낮음"),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: false },
  }, (input) =>
    run(db, "suggest_change", async () => {
      const checked = checkSuggestChange(input);
      if (!checked.ok) return { result: fail(checked.message), code: "invalid_input" };
      const why = checkReason(input.reason, input.source);
      if (!why.ok) return { result: fail(why.message), code: "invalid_input" };
      const taskId = input.task_id.trim();
      const after = { ...checked.after };
      let newPlace: Place | null = null;
      if (input.place?.trim()) {
        const found = await findPlace(db, input.place.trim(), " 제안은 넣지 않았어요.");
        if (!("place" in found)) return found;
        newPlace = found.place;
        Object.assign(after, placeFields(newPlace));
      }
      // 제목·지금 곳 이름은 돌려줄 글에만 쓴다(남의 할 일·없는 번호는 서버가 not-found로 같게 답함)
      const task = must<TaskRow | null>(await db.from("task").select(TASK_COLUMNS).eq("id", taskId).maybeSingle());
      const r = await suggest(db, taskId, after, why.reason, why.source);
      if (!("id" in r)) return { result: fail(r.text), code: r.code, taskId: task ? taskId : null };
      const saved = must<{ before_json: Record<string, unknown>; after_json: Record<string, unknown> }>(
        await db.from("change_proposal").select("before_json,after_json").eq("id", r.id).single(),
      );
      const nowPlace = task?.project?.name ?? task?.area?.name ?? UNSORTED;
      const lines = changeLines(saved.before_json, saved.after_json, { before: nowPlace, after: newPlace?.name ?? nowPlace }, seoulToday(new Date()));
      return { result: text(suggestedChangeText(task?.title ?? "", lines)), taskId };
    })());

  server.registerTool("today_tasks", {
    title: "오늘 할 일",
    description: "WorkBrain 앱 오늘 탭과 같은 목록: 지연 · 오늘 마감 · 챙길 팔로업, 오늘 끝낸 개수. 줄 끝 [id:…]는 suggest_change에 쓰는 번호로, 사용자에게 보여 줄 때는 뺀다.",
    inputSchema: {},
    annotations: { readOnlyHint: true },
  }, run(db, "today_tasks", async () => {
    const today = seoulToday(new Date());
    const tomorrow = addDays(today, 1);
    // 기한이 오늘까지인 것 + 오늘 끝낸 것만 서버에서 고른다(나머지 규칙은 groupToday).
    // 시각 값에는 ':'가 있어 PostgREST or 안에서는 따옴표로 감싼다
    const rows = must<TaskRow[]>(
      await db.from("task").select(TASK_COLUMNS)
        .or(`due_date.lte.${today},due_time.lt."${tomorrow}T00:00:00+09:00",done_at.gte."${today}T00:00:00+09:00"`),
    );
    return { result: text(todayText(groupToday(rows, today), today)) };
  }));

  server.registerTool("find_tasks", {
    title: "할 일 찾기",
    description: "WorkBrain 할 일 찾기. query가 있으면 제목·내용 글자로 찾고(2자 이상), 없으면 place의 안 끝난 할 일 목록. query·place 중 하나는 꼭 준다. " +
      "줄 끝 [id:…]는 suggest_change에 쓰는 번호로, 사용자에게 보여 줄 때는 뺀다.",
    inputSchema: {
      query: z.string().optional().describe("찾을 글자(2자 이상)"),
      place: z.string().optional().describe("프로젝트·반복실행 이름(list_places)으로 좁히기"),
      include_done: z.boolean().optional().describe("끝낸 할 일도 볼지(기본 아니오)"),
    },
    annotations: { readOnlyHint: true },
  }, (input) =>
    run(db, "find_tasks", async () => {
      const q = input.query?.trim() ?? "";
      const askedPlace = input.place?.trim() ?? "";
      if (!q && !askedPlace) return { result: fail("query(찾을 글자)나 place(곳 이름) 중 하나는 주세요."), code: "invalid_input" };
      if (q && q.length < 2) return { result: fail("찾을 글자는 2자 이상이어야 해요."), code: "invalid_input" };
      let place: Place | null = null;
      if (askedPlace) {
        const found = await findPlace(db, askedPlace, "");
        if (!("place" in found)) return found;
        place = found.place;
      }
      const today = seoulToday(new Date());
      const includeDone = input.include_done === true;
      let rows: TaskRow[];
      if (q) {
        // 검색 화면과 같은 서버 검색(할 일만, 최신 30건). 줄에 쓸 칸은 찾은 할 일을 한 번 더 읽어 채운다
        const found = must<{ id: string; done: boolean }[]>(await db.rpc("wb_search", {
          p_q: q,
          p_project: place?.type === "PROJECT" ? place.id : null,
          p_area: place?.type === "AREA" ? place.id : null,
          p_since: null,
          p_kinds: ["task"],
        }));
        const ids = found.filter((x) => includeDone || !x.done).map((x) => x.id);
        if (ids.length === 0) return { result: text(findText([], today, 0, `'${q}'`)) };
        const full = must<TaskRow[]>(await db.from("task").select(TASK_COLUMNS).in("id", ids));
        const byId = new Map(full.map((t) => [t.id, t]));
        rows = ids.map((id) => byId.get(id)).filter((t): t is TaskRow => t !== undefined);
      } else {
        let query = db.from("task").select(TASK_COLUMNS).eq(place!.type === "PROJECT" ? "project_id" : "area_id", place!.id);
        if (!includeDone) query = query.neq("status", "done");
        rows = must<TaskRow[]>(await query.order("due_date", { ascending: true, nullsFirst: false }).limit(200)).sort(byDue);
      }
      const what = q ? `'${q}'${place ? ` · ${place.name}` : ""}` : `${place!.name}${includeDone ? "" : "의 안 끝난 할 일"}`;
      return { result: text(findText(rows.slice(0, FIND_LIMIT), today, rows.length, what)) };
    })());

  server.registerTool("save_work_memo", {
    title: "업무 메모 저장",
    description: "회의가 아닌 업무 대화(개발자·업체·동료와 나눈 대화, 업무 통화)를 WorkBrain 업무 메모로 저장한다. 사용자가 저장해 달라고 할 때만 쓴다. " +
      "검토 없이 바로 저장되고 앱 기록·검색에 보인다. " +
      // 지시문 knowledge-v5(앱 길)와 같은 규칙: 근거 없는 사실을 만들지 않고, 가장 많이 찾는 숫자·날짜·담당을 빼지 않되 고객 개인정보는 남기지 않는다(DEC-129)
      "대화에서 나중에 다시 찾아볼 업무 지식(동작 방식·설정의 뜻·규칙·조건·절차·정해진 것과 이유·못 하는 것과 까닭·숫자·기한·담당·문의처)을 주제 2~8개로 묶어 줄로 쓴다. " +
      "줄은 혼자 읽어도 뜻이 통하는 개조식 한 문장(가리킴말 대신 무엇인지, 주어를 넣어). 원문에 없는 말·짐작·의견은 쓰지 않고, 확신 없이 한 말은 '(확인 전)'을 남긴다. " +
      "숫자·날짜·담당자·문의처는 빼지 않고, 서로 다르게 말했으면 둘 다 쓰고 '(확인 필요)'. 대화 중 정정된 말은 바로잡힌 것만. " +
      "줄마다 quote에 그 내용이 나온 대화의 실제 문장을 그대로 넣는다. 인사·잡담·화면 조작 말·할 일은 줄로 쓰지 않는다. " +
      "고객(보험 계약자·피보험자·피해자·차주·운전자 등 회사가 응대하는 사람, 직원·업체 사람은 아님)의 실명·전화번호·주민번호·차량번호는 제목·주제·줄·quote 어디에도 쓰지 않는다. " +
      "실명은 가명으로 바꾼다: 대화에 처음 나온 고객부터 '홍길동', '김삼성', '나화재', 넷째부터 '김00', '이00', '박00', '최00', '정00', '강00', '조00', '윤00', '장00', '임00', 그다음 '김01', '이01' …(quote는 그 부분만 바꾸고 나머지는 원문 그대로). " +
      "customers에 고객마다 이름(잘못 들린 표기까지)·번호를 한 묶음으로, 가명과 같은 순서로 넣는다 — 서버가 한 번 더 가리고 저장하지 않는다. " +
      "place는 사용자가 말했거나 확인한 프로젝트만(반복실행은 안 됨). " +
      "저장한 뒤 대화에 할 일이 보이면 한 번 '할 일도 N개 보이는데 검토함에 넣을까요?'라고 묻고, 그렇다 하면 suggest_task로 넣는다.",
    inputSchema: {
      title: z.string().describe("기록 제목(1~100자), 예: 지급 알림 개발 협의"),
      date: z.string().optional().describe("대화한 날짜 YYYY-MM-DD(한국 날짜). 비우면 오늘"),
      place: z.string().optional().describe("사용자가 말했거나 확인한 프로젝트 이름(list_places). 비우면 곳 없이 저장"),
      topics: z.array(z.object({
        title: z.string().describe("주제 이름(1~40자), 예: 알림 발송 대상"),
        lines: z.array(z.object({
          text: z.string().describe("지식 한 줄(1~300자, 개조식)"),
          quote: z.string().describe("그 줄의 근거 — 대화에 실제로 나온 문장 그대로(1~300자)"),
        })).describe("줄 1~10개"),
      })).describe("주제 1~8개"),
      // 글 하나만 와도 받는다: 이 대화를 시작할 때 받은 예전 도구 형식(글 목록)으로 불러도 실패하지 않게
      customers: z.array(z.union([z.array(z.string()), z.string()])).optional()
        .describe("고객마다 한 묶음, 처음 나온 순서(첫 묶음 = 홍길동, 둘째 = 김삼성, 셋째 = 나화재, 넷째부터 김00·이00 …): 그 고객의 이름(잘못 들린 표기까지)·전화번호·주민번호·차량번호를 대화에 적힌 그대로. 저장하지 않고 가리는 데만 쓴다. 없으면 비움"),
    },
    // 같은 날짜·제목은 서버가 duplicate로 막아 다시 불러도 두 번 저장되지 않는다
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: true },
  }, (input) =>
    run(db, "save_work_memo", async () => {
      const checked = checkWorkMemo(input, seoulToday(new Date()));
      if (!checked.ok) return { result: fail(`${checked.message} 저장하지 않았어요.`), code: "invalid_input" };
      let project: Place | null = null;
      if (input.place?.trim()) {
        const found = await findPlace(db, input.place.trim(), " 저장하지 않았어요.");
        if (!("place" in found)) return found;
        // 기록은 프로젝트에만 연결한다(source_project_link)
        if (found.place.type !== "PROJECT") {
          return { result: fail(`'${found.place.name}'은 반복실행이라 업무 메모를 묶을 수 없어요(프로젝트만). place를 비우거나 프로젝트 이름을 주세요. 저장하지 않았어요.`), code: "place_not_project" };
        }
        project = found.place;
      }
      const r = must<{ result: string; topics?: number; lines?: number }>(await db.rpc("wb_mcp_save_work_memo", {
        p_title: checked.title, p_date: checked.date, p_project: project?.id ?? null, p_topics: checked.topics,
      }));
      if (r.result !== "saved") {
        const refused = memoRefusedText(r.result);
        return { result: fail(refused.text), code: refused.code };
      }
      return {
        result: text(memoSavedText({ title: checked.title, date: checked.date, place: project?.name ?? null, topics: r.topics ?? 0, lines: r.lines ?? 0 })),
      };
    })());

  server.registerTool("find_work_memo", {
    title: "업무 메모 찾기",
    description: "WorkBrain 업무 메모(업무 대화에서 정리한 지식 줄)를 글자로 찾는다. 줄 글·주제·기록 제목에서 찾고, 줄마다 근거 문장(대화의 실제 문장)을 붙여 30줄까지 돌려준다. " +
      "회의록·결정·할 일은 찾지 않는다(할 일은 find_tasks). 근거 문장을 함께 보여 주면 사용자가 바로 확인할 수 있다. " +
      "찾은 줄이 없으면 '업무 메모에 없음'이라고 먼저 말하고 짐작으로 채우지 않는다. 같은 일에 날짜가 다른 말이 있으면 최신 줄을 앞에 두고, 옛 줄은 '전에는 …(날짜)'로 알린다.",
    inputSchema: {
      query: z.string().describe("찾을 글자(2~100자)"),
      place: z.string().optional().describe("프로젝트 이름(list_places)으로 좁히기"),
      days: z.number().int().optional().describe("최근 며칠 안의 대화만(1~3650). 비우면 전체"),
    },
    annotations: { readOnlyHint: true },
  }, (input) =>
    run(db, "find_work_memo", async () => {
      const q = input.query?.trim() ?? "";
      if (q.length < 2 || q.length > MEMO_QUERY_MAX) return { result: fail(`찾을 글자는 2~${MEMO_QUERY_MAX}자여야 해요.`), code: "invalid_input" };
      if (input.days !== undefined && (input.days < 1 || input.days > 3650)) return { result: fail("days는 1~3650이어야 해요."), code: "invalid_input" };
      let project: Place | null = null;
      if (input.place?.trim()) {
        const found = await findPlace(db, input.place.trim(), "");
        if (!("place" in found)) return found;
        if (found.place.type !== "PROJECT") return { result: fail(`업무 메모는 프로젝트로만 좁힐 수 있어요('${found.place.name}'은 반복실행).`), code: "place_not_project" };
        project = found.place;
      }
      const since = input.days ? new Date(Date.now() - input.days * 24 * 3600 * 1000).toISOString() : null;
      const rows = must<{ kind: string; id: string; record_id: string; record_title: string | null; at: string }[]>(await db.rpc("wb_search", {
        p_q: q, p_project: project?.id ?? null, p_area: null, p_since: since, p_kinds: ["knowledge", "work"],
      }));
      // 줄에서 맞은 것 먼저(검색 순서 그대로), 제목이 맞은 업무 메모는 그 기록의 줄을 차례로 붙인다
      const lineIds = rows.filter((x) => x.kind === "knowledge").map((x) => x.id);
      const workIds = rows.filter((x) => x.kind === "work").map((x) => x.record_id);
      type KRow = { id: string; source_record_id: string; topic: string; body: string; quote: string; topic_order: number; line_order: number };
      const cols = "id,source_record_id,topic,body,quote,topic_order,line_order";
      const [matched, ofWork] = await Promise.all([
        lineIds.length ? db.from("knowledge_line").select(cols).in("id", lineIds) : Promise.resolve({ data: [], error: null }),
        workIds.length
          ? db.from("knowledge_line").select(cols).in("source_record_id", workIds).order("topic_order").order("line_order").limit(200)
          : Promise.resolve({ data: [], error: null }),
      ]);
      const byId = new Map(must<KRow[]>(matched).map((k) => [k.id, k]));
      const workOrder = new Map(workIds.map((id, i) => [id, i]));
      const fromWork = must<KRow[]>(ofWork).filter((k) => !byId.has(k.id))
        .sort((a, b) => workOrder.get(a.source_record_id)! - workOrder.get(b.source_record_id)! || a.topic_order - b.topic_order || a.line_order - b.line_order);
      const recordOf = new Map(rows.map((x) => [x.record_id, x]));
      const lines: MemoLine[] = [...lineIds.map((id) => byId.get(id)).filter((k): k is KRow => k !== undefined), ...fromWork]
        .slice(0, MEMO_FIND_LIMIT)
        .map((k) => {
          const rec = recordOf.get(k.source_record_id);
          return { date: seoulToday(new Date(rec?.at ?? Date.now())), recordTitle: rec?.record_title ?? null, topic: k.topic, body: k.body, quote: k.quote };
        });
      return { result: text(memoFindText(lines, `'${q}'${project ? ` · ${project.name}` : ""}`)) };
    })());

  return server;
}

async function handleMcp(req: Request): Promise<Response> {
  const token = bearerOf(req.headers.get("Authorization"));
  if (!token) return unauthorized("no token");
  if (!CLIENT_ID) {
    console.error("mcp not configured: MCP_CLIENT_ID missing");
    return json(503, { error: "not_configured" });
  }
  const db = createClient(SUPABASE_URL, ANON_KEY, {
    global: { headers: { Authorization: `Bearer ${token}` } },
    auth: { persistSession: false, autoRefreshToken: false, detectSessionInUrl: false },
  });
  // 서명만 보지 않고 세션이 살아 있는지까지 서버에 묻는다([연결 끊기] 뒤 남은 열쇠도 여기서 막힘)
  const { data, error } = await db.auth.getUser(token);
  if (error || !data.user) return unauthorized(`getUser ${error?.status ?? "no user"}`);
  // 앱·웹 로그인 열쇠나 다른 OAuth 앱 열쇠로는 쓰지 못한다
  if (jwtClaims(token)?.client_id !== CLIENT_ID) return unauthorized("client mismatch");

  const transport = new WebStandardStreamableHTTPServerTransport({ sessionIdGenerator: undefined, enableJsonResponse: true });
  await buildServer(db).connect(transport);
  return transport.handleRequest(req);
}

Deno.serve(async (req) => {
  const path = new URL(req.url).pathname;
  if (path.endsWith("/.well-known/oauth-protected-resource")) {
    if (req.method !== "GET") return json(405, { error: "method_not_allowed" });
    return json(200, protectedResource(SUPABASE_URL), { "Cache-Control": "public, max-age=3600" });
  }
  try {
    return await handleMcp(req);
  } catch (e) {
    console.error("mcp request failed", (e as Error)?.name);
    return json(500, { error: "server_error" });
  }
});
