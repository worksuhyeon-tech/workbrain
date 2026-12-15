// 프로젝트 결정·미결 비교(FR-18, DEC-125) 입력·검증 시험. 실행: npx -y deno@2.1.4 test tests/functions/decisions_test.ts
import { assertEquals, assertStringIncludes } from "jsr:@std/assert@1";
import {
  activeLines, applyProposals, buildDecisionsInput, cleanDecisions, evidenceQuote, finalProposals, isPastMeeting, keysOf, type Line, type ListItem,
  meetingItems, proposalJson, withMissing,
} from "../../supabase/functions/process-record/decisions.ts";

const list: ListItem[] = [
  { id: "a", kind: "decision", text: "11/19 오전에 전체 오픈한다", at: "2026-11-13T01:00:00Z", meeting: "시스템 설명회" },
  { id: "b", kind: "open", text: "응답 지연 알림 방식", at: "2026-11-10T01:00:00Z", meeting: "주간 회의" },
  { id: "c", kind: "decision", text: "교육은 핵심 기능 위주", at: "2026-11-13T01:00:00Z", meeting: "시스템 설명회" },
];
const items = meetingItems([
  { kind: "decision", text: "한 센터만 먼저 연다", quotes: ["한 센터로 먼저 돌려 보죠"] },
  { kind: "decision", text: "5분이면 안내, 10분이면 센터장 알림" },
  { kind: "decision", text: "교육은 21일에 한 번 더" },
  { kind: "open", text: "다른 센터로 넓히는 시점" },
]);

Deno.test("회의 항목: 결정 n·미결 q 번호, 같은 회의 안 같은 글·빈 글은 뺀다", () => {
  const got = meetingItems([
    { kind: "decision", text: "연락처는 한 칸" },
    { kind: "decision", text: " 연락처는  한 칸 " },
    { kind: "open", text: "연락처는 한 칸" },
    { kind: "decision", text: "  " },
    { kind: "decision", text: "검색은 업무 구분으로" },
  ]);
  assertEquals(got.map((x) => `${x.key}:${x.text}`), ["n1:연락처는 한 칸", "q1:연락처는 한 칸", "n2:검색은 업무 구분으로"]);
});

Deno.test("입력 글: 지금 목록은 D·O 번호, 이번 회의는 n·q 번호와 근거, 과거 회의 표시", () => {
  assertEquals([...keysOf(list).listKey.values()], ["D1", "O1", "D2"]);
  const input = buildDecisionsInput("가상 채팅 상담", list, { title: "도입 전략 회의", at: "2026-11-18T01:00:00Z", kind: "회의", past: true }, items);
  assertStringIncludes(input, "D1. 11/19 오전에 전체 오픈한다 (11/13 · 시스템 설명회)");
  assertStringIncludes(input, "O1. 응답 지연 알림 방식 (11/10부터)");
  assertStringIncludes(input, "이번 회의: 도입 전략 회의 (11/18 · 회의) · 과거 회의");
  assertStringIncludes(input, "n1. 한 센터만 먼저 연다\n   근거: \"한 센터로 먼저 돌려 보죠\"");
  assertStringIncludes(input, "q1. 다른 센터로 넓히는 시점");
});

Deno.test("검증: 맞는 바뀜·해결은 그대로, 같음은 제안 없음", () => {
  const got = cleanDecisions({
    items: [
      { kind: "replace_decision", source: "n1", target: "D1", text: "한 센터만 먼저 연다", reason: "범위가 바뀜" },
      { kind: "resolve_open", source: "n2", target: "O1", text: "5분이면 안내, 10분이면 센터장 알림", reason: "알림 방식을 정함" },
      { kind: "same", source: "n3", target: "D2", text: "", reason: "" },
      { kind: "new_open", source: "q1", target: "", text: "다른 센터로 넓히는 시점", reason: "새 미결" },
    ],
  }, list, items, false);
  assertEquals(got.proposals.map((p) => [p.kind, p.source, p.target]), [
    ["replace_decision", "n1", "a"], ["resolve_open", "n2", "b"], ["new_open", "q1", null],
  ]);
  assertEquals([got.same, got.downgraded, got.missing], [1, 0, []]);
});

Deno.test("검증(v3): 세부(minor)는 제안을 만들지 않고 빠진 항목으로도 세지 않는다 — 묶은 번호(target)는 무시", () => {
  const got = cleanDecisions({
    items: [
      { kind: "new_decision", source: "n1", target: "", text: "한 센터만 먼저 열고, 교육도 한 번 더 한다", reason: "범위" },
      { kind: "minor", source: "n2", target: "", text: "", reason: "알림 하나의 동작" },
      { kind: "minor", source: "n3", target: "n1", text: "", reason: "n1에 묶음" },
      { kind: "minor", source: "q1", target: "", text: "", reason: "먼 뒷일" },
    ],
  }, list, items, false);
  assertEquals(got.proposals.map((p) => [p.kind, p.source, p.target]), [["new_decision", "n1", null]]);
  assertEquals([got.same, got.minor, got.downgraded, got.missing], [0, 3, 0, []]);
  assertEquals(withMissing(got, items).length, 1);
});

Deno.test("검증: 종류·가리킨 줄이 맞지 않으면 새 항목으로 낮추고, 빠진 항목·없는 번호·겹친 답을 거른다", () => {
  const got = cleanDecisions({
    items: [
      { kind: "replace_decision", source: "n1", target: "O1", text: "한 센터만 먼저 연다", reason: "" }, // 미결을 바꿈 → 새 결정
      { kind: "resolve_open", source: "n2", target: "D9", text: "", reason: "" }, // 없는 번호, 빈 글 → 새 결정·원문
      { kind: "resolve_open", source: "q1", target: "O1", text: "다른 센터로 넓히는 시점", reason: "" }, // 미결이 해결할 수 없음 → 새 미결
      { kind: "new_decision", source: "n1", target: "", text: "겹친 답", reason: "" }, // 같은 항목 두 번째 답 → 버림
      { kind: "new_decision", source: "n7", target: "", text: "없는 항목", reason: "" }, // 없는 항목 → 버림
    ],
  }, list, items, false);
  assertEquals(got.proposals.map((p) => [p.kind, p.source, p.target, p.text]), [
    ["new_decision", "n1", null, "한 센터만 먼저 연다"],
    ["new_decision", "n2", null, "5분이면 안내, 10분이면 센터장 알림"],
    ["new_open", "q1", null, "다른 센터로 넓히는 시점"],
  ]);
  assertEquals([got.downgraded, got.missing], [3, ["n3"]]);
});

Deno.test("검증: 과거 회의는 바꿈을 못 하고, 같은 줄을 두 번 바꾸거나 해결하지 않는다", () => {
  const past = cleanDecisions({
    items: [{ kind: "replace_decision", source: "n1", target: "D1", text: "한 센터만 먼저 연다", reason: "" }],
  }, list, items, true);
  assertEquals(past.proposals.map((p) => p.kind), ["new_decision"]);
  const twice = cleanDecisions({
    items: [
      { kind: "resolve_open", source: "n1", target: "O1", text: "가", reason: "" },
      { kind: "resolve_open", source: "n2", target: "O1", text: "나", reason: "" },
    ],
  }, list, items, false);
  assertEquals(twice.proposals.map((p) => [p.kind, p.target]), [["resolve_open", "b"], ["new_decision", null]]);
});

// ── 이어 돌리기(Design §3.25): 메모리 목록에 쌓고 끝 목록에서 제안 고르기 ──
const dbLine = (id: string, kind: "decision" | "open", text: string, at: string, version = 0): Line => ({
  id, kind, text, at, meeting: "주간 회의", origin: "db", status: "active", version, prev: null, recordId: null, evidence: null, reason: "",
});
const segs = [{ text: "한 센터로 먼저 돌려 보죠" }, { text: "10분이면 센터장 알림" }, { text: "교육은 한 번 더" }];
const m1 = { recordId: "r1", title: "도입 회의", at: "2026-11-18T01:00:00Z", tv: "t1" };
const m2 = { recordId: "r2", title: "점검 회의", at: "2026-11-25T01:00:00Z", tv: "t2" };

Deno.test("근거 문장: 작은 번호부터 구간 2개(배열 위치)를 이어 300자, 없으면 null", () => {
  assertEquals(evidenceQuote(segs, [2, 0, 1]), "한 센터로 먼저 돌려 보죠 10분이면 센터장 알림");
  assertEquals(evidenceQuote(segs, [9]), null);
  assertEquals(evidenceQuote(segs, []), null);
  assertEquals(evidenceQuote([{ text: "가".repeat(400) }], [0])?.length, 300);
});

Deno.test("과거 회의: 목록(대기 제안 포함)의 가장 늦은 회의보다 먼저면 과거", () => {
  assertEquals(isPastMeeting("2026-11-12T01:00:00Z", list), true);
  assertEquals(isPastMeeting("2026-11-13T01:00:00Z", list), false);
  assertEquals(isPastMeeting("2026-11-01T01:00:00Z", []), false);
});

Deno.test("대기 제안 줄은 같은 번호로 보이지만 해결·바꿈의 대상이 못 된다", () => {
  const withPending: ListItem[] = [...list, { id: "pending:p1", kind: "decision", text: "교육은 21일", at: "2026-11-15T01:00:00Z", meeting: "점검", locked: true }];
  assertEquals(keysOf(withPending).listKey.get("pending:p1"), "D3");
  const got = cleanDecisions({ items: [{ kind: "replace_decision", source: "n3", target: "D3", text: "교육은 22일", reason: "" }] }, withPending, items, false);
  assertEquals(got.proposals.map((p) => [p.kind, p.target]), [["new_decision", null]]);
});

Deno.test("빠진 항목은 새 결정·새 미결로 넣는다", () => {
  const got = withMissing({ proposals: [], missing: ["n1", "q1"] }, items);
  assertEquals(got.map((p) => [p.kind, p.source, p.text]), [["new_decision", "n1", "한 센터만 먼저 연다"], ["new_open", "q1", "다른 센터로 넓히는 시점"]]);
});

Deno.test("이어 쌓기: 회의 둘 — 새 미결이 다음 회의에 풀리면 이력 붙은 새 결정, 있던 결정을 두 번 바꾸면 바꿈 하나 + 이력", () => {
  const lines: Line[] = [dbLine("a", "decision", "11/19 전체 오픈", "2026-11-13T01:00:00Z", 2)];
  let seq = 0;
  const id = () => `new:${++seq}`;
  const its1 = meetingItems([
    { kind: "decision", text: "한 센터만 먼저 연다", idx: [0] },
    { kind: "open", text: "알림 방식", idx: [1] },
  ]);
  applyProposals(lines, [
    { kind: "replace_decision", source: "n1", target: "a", text: "한 센터만 먼저 연다", reason: "범위" },
    { kind: "new_open", source: "q1", target: null, text: "알림 방식", reason: "" },
  ], its1, m1, segs, id);
  assertEquals(activeLines(lines).map((x) => x.text), ["한 센터만 먼저 연다", "알림 방식"]);
  const its2 = meetingItems([{ kind: "decision", text: "10분이면 센터장 알림", idx: [1] }, { kind: "decision", text: "두 센터로 넓힌다", idx: [] }]);
  applyProposals(lines, [
    { kind: "resolve_open", source: "n1", target: "new:2", text: "10분이면 센터장 알림", reason: "" },
    { kind: "replace_decision", source: "n2", target: "new:1", text: "두 센터로 넓힌다", reason: "넓힘" },
  ], its2, m2, segs, id);

  const finals = finalProposals(lines);
  assertEquals(finals.map((f) => [f.kind, f.line.text, f.target?.id ?? null, f.history.map((h) => h.text)]), [
    ["new_decision", "10분이면 센터장 알림", null, ["알림 방식"]],
    ["replace_decision", "두 센터로 넓힌다", "a", ["한 센터만 먼저 연다"]],
  ]);
  const j = proposalJson(finals[1], 2);
  assertEquals(j.after, {
    kind: "replace_decision", body: "두 센터로 넓힌다", record_id: "r2", record_title: "점검 회의", record_at: m2.at, line_id: "a",
    history: [{ kind: "decision", body: "한 센터만 먼저 연다", at: m1.at, record_title: "도입 회의", record_id: "r1" }], meetings: 2,
  });
  assertEquals([j.before, j.baseVersion], [{ kind: "decision", body: "11/19 전체 오픈", at: "2026-11-13T01:00:00Z", record_title: "주간 회의" }, 2]);
  assertEquals(finals[0].line.evidence, { tv: "t2", idx: [1], quote: "10분이면 센터장 알림" });
  assertEquals(finals[1].line.evidence, { tv: "t2", idx: [], quote: null });
});

Deno.test("이어 쌓기: 있던 미결을 해결한 결정을 다시 바꾸면 그 미결의 해결 + 이력, 회의 하나면 이력·회의 수를 넣지 않는다", () => {
  const lines: Line[] = [dbLine("o", "open", "교육을 더 할지", "2026-11-10T01:00:00Z", 1)];
  let seq = 0;
  const id = () => `new:${++seq}`;
  const its = meetingItems([{ kind: "decision", text: "교육은 11/21", idx: [2] }]);
  applyProposals(lines, [{ kind: "resolve_open", source: "n1", target: "o", text: "교육은 11/21", reason: "" }], its, m1, segs, id);
  const single = finalProposals(lines);
  assertEquals(single.map((f) => [f.kind, f.target?.id, f.history.length]), [["resolve_open", "o", 0]]);
  assertEquals(Object.keys(proposalJson(single[0], 1).after).sort(), ["body", "kind", "line_id", "record_at", "record_id", "record_title"]);

  applyProposals(lines, [{ kind: "replace_decision", source: "n1", target: "new:1", text: "교육은 11/22", reason: "" }], its, m2, segs, id);
  const two = finalProposals(lines);
  assertEquals(two.map((f) => [f.kind, f.target?.id, f.history.map((h) => h.text), f.line.text]), [["resolve_open", "o", ["교육은 11/21"], "교육은 11/22"]]);
  assertEquals(lines.map((x) => x.status), ["resolved", "replaced", "active"]);
});
