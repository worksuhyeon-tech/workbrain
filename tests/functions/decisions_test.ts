// 프로젝트 결정·미결 비교(FR-18, DEC-125) 입력·검증 시험. 실행: npx -y deno@2.1.4 test tests/functions/decisions_test.ts
import { assertEquals, assertStringIncludes } from "jsr:@std/assert@1";
import { buildDecisionsInput, cleanDecisions, keysOf, type ListItem, meetingItems } from "../../supabase/functions/process-record/decisions.ts";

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
