// Claude 커넥터 업무 메모 도구(FR-35, DEC-126, Design §4.8.2) 규칙 시험. 실행: npx -y deno@2.1.4 test tests/functions/work_memo_mcp_test.ts
// 오늘 = 2026-12-15(화) 서울, 합성 데이터
import { assertEquals, assertStringIncludes } from "jsr:@std/assert@1";
import { checkWorkMemo, memoFindText, memoRefusedText, memoSavedText } from "../../supabase/functions/_shared/work-memo.ts";

const TODAY = "2026-12-15";
const line = (text = "합성 배치는 밤 11시에 돈다", quote = "배치는 밤 11시에 돌아요") => ({ text, quote });

Deno.test("저장 검사: 앞뒤 빈칸을 다듬고, 날짜를 비우면 오늘", () => {
  const r = checkWorkMemo({ title: "  지급 알림 개발 협의 ", topics: [{ title: " 발송 시점 ", lines: [line(" 줄 ", " 근거 ")] }] }, TODAY);
  assertEquals(r, { ok: true, title: "지급 알림 개발 협의", date: TODAY, topics: [{ title: "발송 시점", lines: [{ text: "줄", quote: "근거" }] }] });
});

Deno.test("저장 검사: 제목·날짜·주제·줄·근거 한도", () => {
  const ok = { title: "제목", topics: [{ title: "주제", lines: [line()] }] };
  const bad = (x: Parameters<typeof checkWorkMemo>[0]) => {
    const r = checkWorkMemo(x, TODAY);
    return r.ok ? "ok" : r.message;
  };
  assertStringIncludes(bad({ ...ok, title: " " }), "title(제목)은 1~100자");
  assertStringIncludes(bad({ ...ok, title: "가".repeat(101) }), "지금 101자");
  assertStringIncludes(bad({ ...ok, date: "2026-12-16" }), "오늘 뒤 날짜");
  assertStringIncludes(bad({ ...ok, date: "2026-02-30" }), "YYYY-MM-DD");
  assertStringIncludes(bad({ ...ok, date: "12/14" }), "YYYY-MM-DD");
  assertEquals(bad({ ...ok, date: "2026-12-14" }), "ok");
  assertStringIncludes(bad({ ...ok, topics: [] }), "주제는 1~8개");
  assertStringIncludes(bad({ ...ok, topics: Array.from({ length: 9 }, () => ok.topics[0]) }), "지금 9개");
  assertStringIncludes(bad({ ...ok, topics: [{ title: "주".repeat(41), lines: [line()] }] }), "1번째 주제 이름");
  assertStringIncludes(bad({ ...ok, topics: [{ title: "주제", lines: Array.from({ length: 11 }, () => line()) }] }), "줄은 1~10개");
  assertStringIncludes(bad({ ...ok, topics: [{ title: "주제", lines: [line(), line("글", " ")] }] }), "2번째 줄에 근거 문장");
  assertStringIncludes(bad({ ...ok, topics: [{ title: "주제", lines: [line("가".repeat(301))] }] }), "1번째 줄 글은 1~300자");
});

Deno.test("저장 결과 글: 곳은 있을 때만, 할 일 묻기 안내", () => {
  const t = memoSavedText({ title: "지급 알림 개발 협의", date: TODAY, place: "가상 지급 알림 개편", topics: 2, lines: 5 });
  assertStringIncludes(t, "저장했어요 — 지급 알림 개발 협의(12/15(화)) · 📁 가상 지급 알림 개편 · 주제 2 · 줄 5.");
  assertStringIncludes(t, "할 일도 N개 보이는데 검토함에 넣을까요?");
  assertEquals(memoSavedText({ title: "제목", date: TODAY, place: null, topics: 1, lines: 1 }).includes("📁"), false);
});

Deno.test("저장 거절 글: 저장하지 않았다는 것을 밝힌다", () => {
  assertEquals(memoRefusedText("duplicate").code, "duplicate");
  assertStringIncludes(memoRefusedText("duplicate").text, "같은 날짜·제목의 업무 메모가 이미 있어요");
  assertEquals(memoRefusedText("place-archived").code, "place_archived");
  assertStringIncludes(memoRefusedText("not-found").text, "저장하지 않았어요");
  assertStringIncludes(memoRefusedText("???").text, "처리하지 못했어요");
});

Deno.test("찾기 글: 날짜·기록 제목·주제·줄·근거, 없으면 못 찾음, 30줄이면 더 있을 수 있음", () => {
  const one = { date: "2026-12-15", recordTitle: "지급 알림 개발 협의", topic: "발송 시점", body: "알림은 오전 9시에 나간다", quote: "아침 9시에 나가요" };
  assertEquals(memoFindText([one, { ...one, recordTitle: null }], "'알림'"), [
    "'알림' 업무 메모 2줄:",
    "- 12/15(화) 지급 알림 개발 협의 · 발송 시점: 알림은 오전 9시에 나간다 — “아침 9시에 나가요”",
    "- 12/15(화) 제목 없음 · 발송 시점: 알림은 오전 9시에 나간다 — “아침 9시에 나가요”",
  ].join("\n"));
  assertEquals(memoFindText([], "'없는 말'"), "'없는 말' 업무 메모를 찾지 못했어요.");
  assertStringIncludes(memoFindText(Array.from({ length: 30 }, () => one), "'알림'"), "30줄(더 있을 수 있어요");
});

Deno.test("저장 검사: 고객 이름·번호는 제목·주제·줄·근거에서 가린다(DEC-129, 가짜 이름·번호)", () => {
  const r = checkWorkMemo({
    title: "김가명 고객 건 협의",
    customers: [["김가명"]],
    topics: [{ title: "김가명 연락처", lines: [line("고객 김가명 번호는 메모 칸에", "김가명 고객님 번호 010-9876-5432요")] }],
  }, TODAY);
  assertEquals(r, { ok: true, title: "홍길동 고객 건 협의", date: TODAY, topics: [{ title: "홍길동 연락처", lines: [{ text: "고객 홍길동 번호는 메모 칸에", quote: "홍길동 고객님 번호 [전화번호]요" }] }] });
});
