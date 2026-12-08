// Claude MCP 커넥터(FR-21, DEC-116·DEC-120, Design §4.8). Claude(웹·폰 앱·Claude Code)가 할 일을 넣고 읽는다.
// - GET  /mcp/.well-known/oauth-protected-resource : 열쇠를 어디서 받는지 알려 준다(열쇠 없이)
// - POST /mcp : MCP Streamable HTTP(상태 없음, JSON 응답). 열쇠가 없거나 틀리면 401 + 안내 머리
// 열쇠 검사: getUser로 세션이 살아 있는지(끊은 연결은 바로 막힘) + 열쇠의 client_id가 등록한 Claude 앱인지.
// 서버 키를 쓰지 않고 받은 열쇠로 읽고 쓴다 → 앱·웹과 같은 RLS·열 권한·트리거.
// 로그에는 열쇠·할 일 제목·검색어를 남기지 않는다(도구 이름·결과 코드만, G4).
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
  checkAddTask,
  FIND_LIMIT,
  findText,
  groupToday,
  jwtClaims,
  matchPlace,
  type Place,
  placeMissText,
  placesText,
  protectedResource,
  seoulToday,
  serverErrorOf,
  sortPlaces,
  type TaskRow,
  todayText,
  type ToolName,
} from "../_shared/mcp.ts";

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
    description: "WorkBrain에서 할 일을 넣을 수 있는 곳(보관 안 된 프로젝트·반복실행) 이름 목록. add_task의 place에 이 이름을 쓴다.",
    inputSchema: {},
    annotations: { readOnlyHint: true },
  }, run(db, "list_places", async () => ({ result: text(placesText(await loadPlaces(db))) })));

  server.registerTool("add_task", {
    title: "할 일 넣기",
    description: "WorkBrain에 할 일 하나를 바로 넣는다(검토함을 거치지 않음). 날짜·시각은 한국 시간 기준으로 계산해서 넣는다. " +
      "기한이 '다음 주'처럼 날짜로 정할 수 없으면 due_text에 그 말을 그대로. 곳(place)을 말하지 않았으면 비워 두면 '정리 안 됨'에 들어간다. " +
      "다른 사람이 할 일(팔로업)이면 person에 그 사람 이름. " +
      // 12/8 사용자 결정: 회의록에서 뽑은 할 일이 검토함 없이 한꺼번에 들어가지 않게, 여러 개면 먼저 보여 주고 고르게 한다
      "여러 개를 한꺼번에 넣을 때(회의록·메모·대화에서 할 일을 뽑을 때 등)는 넣기 전에 넣을 목록(제목·곳·기한·담당)을 먼저 보여 주고, " +
      "사용자가 고르거나 고친 뒤에 넣는다. 사용자가 할 일 하나를 콕 집어 넣으라고 하면 바로 넣는다.",
    inputSchema: {
      title: z.string().describe("할 일 제목(1~200자)"),
      due_date: z.string().optional().describe("기한 날짜 YYYY-MM-DD(한국 날짜)"),
      due_time: z.string().optional().describe("기한 시각 HH:MM(24시간, 한국 시각). due_date와 같이"),
      due_text: z.string().optional().describe("날짜로 정할 수 없는 기한 원문(예: 다음 주, 이번 달 안). due_date와 같이 쓰지 않음"),
      place: z.string().optional().describe("프로젝트·반복실행 이름(list_places). 비우면 '정리 안 됨'"),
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
        const m = matchPlace(await loadPlaces(db), input.place);
        if (m.kind !== "found") return { result: fail(placeMissText(input.place.trim(), m)), code: m.kind === "ambiguous" ? "place_ambiguous" : "place_not_found" };
        place = m.place;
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

  server.registerTool("today_tasks", {
    title: "오늘 할 일",
    description: "WorkBrain 앱 오늘 탭과 같은 목록: 지연 · 오늘 마감 · 챙길 팔로업, 오늘 끝낸 개수.",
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
    description: "WorkBrain 할 일 찾기. query가 있으면 제목·내용 글자로 찾고(2자 이상), 없으면 place의 안 끝난 할 일 목록. query·place 중 하나는 꼭 준다.",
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
        const m = matchPlace(await loadPlaces(db), askedPlace);
        if (m.kind !== "found") return { result: fail(placeMissText(askedPlace, m).replace(" 할 일은 넣지 않았어요.", "")), code: m.kind === "ambiguous" ? "place_ambiguous" : "place_not_found" };
        place = m.place;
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
