// Claude MCP 커넥터 규칙(FR-21, DEC-116·DEC-120·DEC-121, Design §4.8) 시험. 실행: npx -y deno@2.9.4 test tests/functions/mcp_test.ts
// 오늘 = 2026-12-08(화) 서울, 가짜 할 일·곳
import { assertEquals } from "jsr:@std/assert@1";
import {
  addedText,
  bearerOf,
  byDue,
  challengeHeader,
  changeLines,
  checkAddTask,
  checkReason,
  checkSuggestChange,
  dueText,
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
  taskLine,
  todayText,
} from "../../supabase/functions/_shared/mcp.ts";

const TODAY = "2026-12-08";

const places: Place[] = sortPlaces([
  { type: "AREA", id: "a1", name: "주간 보고" },
  { type: "PROJECT", id: "p2", name: "02. 보상 화면 개선" },
  { type: "PROJECT", id: "p1", name: "01. 보상시스템 개선" },
  { type: "PROJECT", id: "p3", name: "개인 공부" },
]);

function row(id: string, over: Partial<TaskRow> = {}): TaskRow {
  return {
    id, title: `할 일 ${id}`, status: "open", priority: 2, owner_kind: "me", assignee: null,
    due_date: TODAY, due_time: null, due_ambiguous: false, due_text: null, done_at: null, held_at: null,
    parent_id: null, parent: null, project: { name: "01. 보상시스템 개선", archived_at: null }, area: null, ...over,
  };
}

Deno.test("곳 목록 - 프로젝트 이름순 먼저, 반복실행 뒤", () => {
  assertEquals(places.map((p) => p.id), ["p1", "p2", "p3", "a1"]);
  assertEquals(
    placesText(places),
    "프로젝트 3개: 01. 보상시스템 개선 · 02. 보상 화면 개선 · 개인 공부\n반복실행 1개: 주간 보고\n곳을 말하지 않으면 '정리 안 됨'에 넣어요.",
  );
  assertEquals(placesText([]).split("\n").slice(0, 2), ["프로젝트 없음", "반복실행 없음"]);
});

Deno.test("곳 찾기 - 똑같은 이름, 들어간 이름 하나, 여럿, 없음", () => {
  assertEquals(matchPlace(places, "개인 공부"), { kind: "found", place: places[2] });
  // 띄어쓰기·대소문자 무시하고 들어간 것
  assertEquals(matchPlace(places, "보상시스템"), { kind: "found", place: places[0] });
  assertEquals(matchPlace(places, "주간보고"), { kind: "found", place: places[3] });
  assertEquals(matchPlace(places, "보상"), { kind: "ambiguous", names: ["01. 보상시스템 개선(프로젝트)", "02. 보상 화면 개선(프로젝트)"] });
  assertEquals(matchPlace(places, "회계"), { kind: "none" });
  assertEquals(matchPlace(places, "   "), { kind: "none" });
  // 똑같은 이름이 있으면 들어간 것보다 먼저
  const dup: Place[] = [{ type: "PROJECT", id: "x", name: "보상" }, ...places];
  assertEquals(matchPlace(dup, "보상"), { kind: "found", place: dup[0] });
  assertEquals(placeMissText("보상", matchPlace(places, "보상")).startsWith("'보상'에 맞는 곳이 여럿이에요"), true);
  assertEquals(placeMissText("회계", { kind: "none" }).includes("list_places"), true);
});

Deno.test("할 일 칸 - 빠른 입력과 같은 저장 값", () => {
  assertEquals(checkAddTask({ title: "  보고서 정리 ", due_date: "2026-12-09", due_time: "15:00" }), {
    ok: true,
    fields: { title: "보고서 정리", owner_kind: "me", priority: 2, due_date: "2026-12-09", due_time: "2026-12-09T15:00:00+09:00" },
    subtasks: [],
  });
  assertEquals(checkAddTask({ title: "자료 받기", person: "김대리", due_text: "다음 주", priority: 1, subtasks: [" 메일 ", "", "전화"] }), {
    ok: true,
    fields: { title: "자료 받기", owner_kind: "other", priority: 1, assignee: "김대리", due_ambiguous: true, due_text: "다음 주" },
    subtasks: ["메일", "전화"],
  });
});

Deno.test("할 일 칸 - 넣지 않고 돌려보내는 경우", () => {
  const no = (input: Parameters<typeof checkAddTask>[0]) => {
    const r = checkAddTask(input);
    return r.ok ? "통과" : r.message;
  };
  assertEquals(no({ title: "  " }), "할 일 제목이 비었어요.");
  assertEquals(no({ title: "가".repeat(201) }).startsWith("할 일 제목은 200자까지"), true);
  assertEquals(no({ title: "x", due_date: "2026-02-30" }).startsWith("기한 날짜는 YYYY-MM-DD"), true);
  assertEquals(no({ title: "x", due_date: "12/9" }).startsWith("기한 날짜는 YYYY-MM-DD"), true);
  assertEquals(no({ title: "x", due_date: "2026-12-09", due_time: "3pm" }).startsWith("기한 시각은 24시간"), true);
  assertEquals(no({ title: "x", due_date: "2026-12-09", due_time: "24:00" }).startsWith("기한 시각은 24시간"), true);
  assertEquals(no({ title: "x", due_time: "15:00" }), "기한 시각은 날짜와 같이 주세요.");
  assertEquals(no({ title: "x", due_date: "2026-12-09", due_text: "다음 주" }).startsWith("기한은 날짜"), true);
  assertEquals(no({ title: "x", priority: 4 }).startsWith("우선순위는"), true);
  assertEquals(no({ title: "x", subtasks: Array.from({ length: 21 }, (_, i) => `하위 ${i}`) }), "하위 할 일은 한 번에 20개까지예요.");
  assertEquals(no({ title: "x", subtasks: ["가".repeat(201)] }), "하위 할 일 제목은 200자까지예요.");
});

Deno.test("기한 글 - 오늘·내일·날짜·시각·모호", () => {
  assertEquals(dueText(row("a"), TODAY), "오늘");
  assertEquals(dueText(row("a", { due_date: "2026-12-09", due_time: "2026-12-09T06:00:00+00:00" }), TODAY), "내일 오후 3:00");
  assertEquals(dueText(row("a", { due_date: "2026-12-07" }), TODAY), "어제");
  assertEquals(dueText(row("a", { due_date: "2026-12-15", due_time: "2026-12-15T00:30:00+09:00" }), TODAY), "12/15(화) 오전 12:30");
  assertEquals(dueText(row("a", { due_date: null, due_ambiguous: true, due_text: "다음 주" }), TODAY), "'다음 주'");
  assertEquals(dueText(row("a", { due_date: null }), TODAY), null);
});

Deno.test("오늘 할 일 - 앱 오늘 탭 묶음(지연·오늘·팔로업·오늘 끝냄), 보관된 곳 빼기", () => {
  const rows = [
    row("today2"),
    row("today1", { priority: 1 }),
    row("late", { due_date: "2026-12-06" }),
    row("follow", { owner_kind: "other", assignee: "김대리" }),
    row("doneToday", { status: "done", done_at: "2026-12-08T01:00:00+00:00" }),
    row("doneYesterday", { status: "done", done_at: "2026-12-07T10:00:00+00:00" }),
    row("archived", { project: { name: "옛 프로젝트", archived_at: "2026-12-01T00:00:00+00:00" } }),
    row("tomorrow", { due_date: "2026-12-09" }),
    row("sub", { parent_id: "today2", parent: { title: "할 일 today2" } }),
  ];
  const g = groupToday(rows, TODAY);
  assertEquals(g.late.map((t) => t.id), ["late"]);
  assertEquals(g.todays.map((t) => t.id), ["today1", "sub", "today2"]);
  assertEquals(g.follow.map((t) => t.id), ["follow"]);
  assertEquals(g.doneToday, 1);
  assertEquals(
    todayText(g, TODAY),
    [
      "오늘 12/8(화)",
      "", "지연 1개", "- 할 일 late · 12/6(일) · 01. 보상시스템 개선 [id:late]",
      "", "오늘 마감 3개", "- 할 일 today1 · 오늘 · 01. 보상시스템 개선 · 높음 [id:today1]", "- 할 일 today2 › 할 일 sub · 오늘 · 01. 보상시스템 개선 [id:sub]", "- 할 일 today2 · 오늘 · 01. 보상시스템 개선 [id:today2]",
      "", "챙길 팔로업 1개", "- 할 일 follow · 오늘 · 01. 보상시스템 개선 · 팔로업 김대리 [id:follow]",
      "", "오늘 끝낸 할 일 1개",
    ].join("\n"),
  );
  assertEquals(todayText(groupToday([], TODAY), TODAY), "오늘 12/8(화)\n오늘 마감인 할 일이 없어요.");
});

Deno.test("할 일 줄 - 정리 안 됨·완료·보류", () => {
  assertEquals(taskLine(row("a", { project: null, due_date: null }), TODAY), "- 할 일 a · 정리 안 됨 [id:a]");
  assertEquals(taskLine(row("a", { status: "done" }), TODAY), "- 할 일 a · 오늘 · 01. 보상시스템 개선 · 완료 [id:a]");
  assertEquals(taskLine(row("a", { due_date: null, held_at: "2026-12-07T00:00:00Z" }), TODAY), "- 할 일 a · 01. 보상시스템 개선 · 회의 때 다시(보류) [id:a]");
});

Deno.test("찾기 글 - 넘치면 외 N개, 곳 목록은 기한순", () => {
  const rows = [row("b", { due_date: null }), row("c", { due_date: "2026-12-10" }), row("a", { due_date: "2026-12-09" })].sort(byDue);
  assertEquals(rows.map((t) => t.id), ["a", "c", "b"]);
  assertEquals(findText(rows.slice(0, 2), TODAY, 3, "'보고'"), "'보고' — 3개\n- 할 일 a · 내일 · 01. 보상시스템 개선 [id:a]\n- 할 일 c · 12/10(목) · 01. 보상시스템 개선 [id:c]\n외 1개 — 더 좁혀 주세요.");
  assertEquals(findText([], TODAY, 0, "'없는말'"), "'없는말'에 맞는 할 일이 없어요.");
});

Deno.test("넣은 뒤 글 - 곳·기한·팔로업·하위, 정리 안 됨 안내", () => {
  const a = checkAddTask({ title: "보고서", due_date: "2026-12-09", due_time: "15:00", subtasks: ["표", "그림"] });
  if (!a.ok) throw new Error("칸 검사 실패");
  assertEquals(addedText({ fields: a.fields, place: places[0], subtasksAdded: 2, subtasksFailed: 0 }, TODAY), "추가했어요 · 01. 보상시스템 개선 · 내일 오후 3:00 · 하위 2개");
  const b = checkAddTask({ title: "자료", person: "김대리", due_text: "다음 주", priority: 3 });
  if (!b.ok) throw new Error("칸 검사 실패");
  assertEquals(
    addedText({ fields: b.fields, place: null, subtasksAdded: 0, subtasksFailed: 0 }, TODAY),
    "추가했어요 · 정리 안 됨 · '다음 주' · 팔로업 김대리 · 낮음\n곳을 말하지 않아 '정리 안 됨'에 넣었어요. 앱에서 옮길 수 있어요.",
  );
  assertEquals(
    addedText({ fields: a.fields, place: places[0], subtasksAdded: 0, subtasksFailed: 2 }, TODAY).split("\n")[1],
    "하위 2개는 넣지 못했어요. 상위 할 일은 들어갔어요.",
  );
});

Deno.test("서버 오류 → 코드와 문구(내용은 담지 않음)", () => {
  assertEquals(serverErrorOf('WB409: archived project').code, "archived_place");
  assertEquals(serverErrorOf('new row violates row-level security policy for table "task"').code, "forbidden");
  assertEquals(serverErrorOf("timeout").code, "server_error");
  assertEquals(serverErrorOf("WB400: 값 형식이 맞지 않습니다").code, "invalid_input");
  assertEquals(serverErrorOf("WB403: Claude 연결로만 제안할 수 있습니다").code, "forbidden");
});

Deno.test("열쇠 - Bearer 꺼내기, 가운데 부분 읽기, 안내 주소", () => {
  assertEquals(bearerOf("Bearer abc.def.ghi"), "abc.def.ghi");
  assertEquals(bearerOf("bearer   x"), "x");
  assertEquals(bearerOf("Basic abc"), null);
  assertEquals(bearerOf(null), null);
  const payload = btoa(JSON.stringify({ sub: "u1", client_id: "c-1", name: "한글" }).replace(/[\u0080-￿]/g, (c) => String.fromCharCode(...new TextEncoder().encode(c))))
    .replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
  assertEquals(jwtClaims(`h.${payload}.s`), { sub: "u1", client_id: "c-1", name: "한글" });
  assertEquals(jwtClaims("not-a-jwt"), null);
  assertEquals(jwtClaims("h.!!!.s"), null);
  const url = "https://ref.supabase.co/";
  assertEquals(protectedResource(url), {
    resource: "https://ref.supabase.co/functions/v1/mcp",
    authorization_servers: ["https://ref.supabase.co/auth/v1"],
    bearer_methods_supported: ["header"],
  });
  assertEquals(challengeHeader(url), 'Bearer resource_metadata="https://ref.supabase.co/functions/v1/mcp/.well-known/oauth-protected-resource"');
});

Deno.test("서울 오늘 - 자정 넘으면 다음 날", () => {
  assertEquals(seoulToday(new Date("2026-12-07T14:59:00Z")), "2026-12-07");
  assertEquals(seoulToday(new Date("2026-12-07T15:00:00Z")), "2026-12-08");
});

// ── 검토함 제안(DEC-121) ──

const TASK = "0b8c3d0e-1f2a-4b3c-8d4e-5f6a7b8c9d0e";

Deno.test("제안 근거·출처 - 근거는 꼭, 길이, 출처 비면 서버 기본값", () => {
  assertEquals(checkReason("  32:10 초안은 금요일까지 ", undefined), { ok: true, reason: "32:10 초안은 금요일까지", source: null });
  assertEquals(checkReason("근거", "  AI 상담 도입 회의 메모 "), { ok: true, reason: "근거", source: "AI 상담 도입 회의 메모" });
  assertEquals(checkReason(" ", "출처").ok, false);
  assertEquals(checkReason("가".repeat(201), undefined).ok, false);
  assertEquals(checkReason("근거", "가".repeat(101)).ok, false);
});

Deno.test("고치기 제안 칸 - 바꿀 칸만, 기한·담당은 묶음, 번호·빈 제안 거절", () => {
  assertEquals(checkSuggestChange({ task_id: TASK, due_date: "2026-12-15", priority: 1 }), {
    ok: true, after: { due_date: "2026-12-15", due_time: null, due_text: null, due_ambiguous: false, priority: 1 },
  });
  assertEquals(checkSuggestChange({ task_id: TASK, due_text: "다음 주" }), {
    ok: true, after: { due_date: null, due_time: null, due_text: "다음 주", due_ambiguous: true },
  });
  assertEquals(checkSuggestChange({ task_id: TASK, person: "나" }), { ok: true, after: { owner_kind: "me" } });
  assertEquals(checkSuggestChange({ task_id: TASK, person: " 구매 담당 " }), { ok: true, after: { owner_kind: "other", assignee: "구매 담당" } });
  // 곳만 바꾸는 제안은 칸이 비어도 통과(곳은 부르는 쪽이 찾아서 더함)
  assertEquals(checkSuggestChange({ task_id: TASK, place: "AI 상담" }), { ok: true, after: {} });
  assertEquals(checkSuggestChange({ task_id: TASK }).ok, false);
  assertEquals(checkSuggestChange({ task_id: "할 일 a", title: "x" }).ok, false);
  assertEquals(checkSuggestChange({ task_id: TASK, title: "  " }).ok, false);
  assertEquals(checkSuggestChange({ task_id: TASK, due_time: "15:00" }).ok, false);
  assertEquals(checkSuggestChange({ task_id: TASK, due_date: "2026-12-15", due_text: "다음 주" }).ok, false);
  assertEquals(checkSuggestChange({ task_id: TASK, priority: 5 }).ok, false);
});

Deno.test("제안 결과 글 - 새 할 일·고치기·거절 코드", () => {
  const a = checkAddTask({ title: "상담 시나리오 초안 공유", due_date: "2026-12-11" });
  if (!a.ok) throw new Error("칸 검사 실패");
  assertEquals(suggestedTaskText(a.fields, places[0], TODAY), "검토함에 넣었어요 · '상담 시나리오 초안 공유' · 곳 제안 01. 보상시스템 개선 · 12/11(금) — 앱 검토함에서 승인하면 할 일이 돼요.");
  const before = { title: "개인정보 검토 요청", due_date: "2026-12-10", due_time: null, due_ambiguous: false, due_text: null, owner_kind: "me", assignee: null, priority: 2, project_id: null, area_id: null };
  const after = { ...before, due_date: "2026-12-14", priority: 1, project_id: "p1" };
  const lines = changeLines(before, after, { before: "정리 안 됨", after: "01. 보상시스템 개선" }, TODAY);
  assertEquals(lines, ["곳 정리 안 됨 → 01. 보상시스템 개선", "기한 12/10(목) → 12/14(월)", "중요도 보통 → 높음"]);
  assertEquals(
    suggestedChangeText("개인정보 검토 요청", lines),
    "검토함에 고치기 제안을 넣었어요 · '개인정보 검토 요청' — 곳 정리 안 됨 → 01. 보상시스템 개선 · 기한 12/10(목) → 12/14(월) · 중요도 보통 → 높음. 앱에서 승인해야 바뀌어요.",
  );
  assertEquals(changeLines(before, { ...before, owner_kind: "other", assignee: "구매 담당", due_date: null, due_text: "다음 주", due_ambiguous: true }, { before: "정리 안 됨", after: "정리 안 됨" }, TODAY),
    ["기한 12/10(목) → '다음 주'", "담당 나 → 팔로업 구매 담당"]);
  // 시각 표기가 달라도 같은 순간이면 바뀐 것으로 보지 않음
  assertEquals(changeLines({ ...before, due_time: "2026-12-10T06:00:00+00:00" }, { ...before, due_time: "2026-12-10T15:00:00+09:00" }, { before: "a", after: "a" }, TODAY), []);
  assertEquals(refusedText("pending-exists").code, "pending_exists");
  assertEquals(refusedText("no-change").text.includes("넣지 않았어요"), true);
  assertEquals(refusedText("이상한 값").code, "이상한 값");
});
