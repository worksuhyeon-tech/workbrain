// 업무 메모 지식 정리(FR-35, DEC-126) 입력·검증 시험. 실행: npx -y deno@2.1.4 test tests/functions/knowledge_test.ts
import { assertEquals, assertStringIncludes } from "jsr:@std/assert@1";
import { buildKnowledgeInput, cleanKnowledge, quoteOf, type Segment } from "../../supabase/functions/process-record/knowledge.ts";

// 합성 대화(실제 대화 아님)
const segments: Segment[] = [
  { idx: 0, text: "안녕하세요" },
  { idx: 1, text: "지급 확정 배치는 매일 밤 11시에 돌아요", speaker: "개발 담당" },
  { idx: 2, text: "알림은 다음 날 아침 9시에 한꺼번에 나가요", speaker: "개발 담당" },
  { idx: 3, text: "토요일 확정 건은요?", speaker: "가명" },
  { idx: 4, text: "월요일 아침 9시에 같이 나가요", speaker: "개발 담당" },
  { idx: 5, text: "   " },
];

Deno.test("입력: 제목·한국 시각·용어집·화자 이름(나는 '나')", () => {
  const input = buildKnowledgeInput({
    title: "지급 알림 개발 협의", occurredAt: new Date("2026-12-15T05:00:00Z"), vocab: ["지급 확정", "알림톡"],
    segments, myNames: new Set(["가명"]),
  });
  assertStringIncludes(input, "기록 제목: 지급 알림 개발 협의");
  assertStringIncludes(input, "녹음 시각: 2026-12-15 (화) 14:00 Asia/Seoul");
  assertStringIncludes(input, "내 용어집(표기 기준): 지급 확정, 알림톡");
  assertStringIncludes(input, "[1] (개발 담당) 지급 확정 배치는 매일 밤 11시에 돌아요");
  assertStringIncludes(input, "[3] (나) 토요일 확정 건은요?");
});

Deno.test("입력: 용어집이 없으면 그 줄을 빼고, 제목이 없으면 (없음)", () => {
  const input = buildKnowledgeInput({ title: null, occurredAt: new Date("2026-12-15T05:00:00Z"), vocab: [], segments, myNames: new Set() });
  assertStringIncludes(input, "기록 제목: (없음)");
  assertEquals(input.includes("용어집"), false);
});

Deno.test("근거 문장: 이어진 구간은 붙이고, 떨어진 묶음은 앞의 둘만 … 로 잇는다", () => {
  assertEquals(quoteOf([1, 2], segments), "지급 확정 배치는 매일 밤 11시에 돌아요 알림은 다음 날 아침 9시에 한꺼번에 나가요");
  assertEquals(quoteOf([1, 3, 4, 0], segments).split(" … ").length, 2);
  const long: Segment[] = [{ idx: 0, text: "가".repeat(400) }];
  assertEquals(quoteOf([0], long).length, 300);
});

Deno.test("검증: 근거 없는·범위 밖·빈 근거 줄은 버리고, 같은 글은 한 번, 빈 주제는 뺀다", () => {
  const out = cleanKnowledge({
    topics: [
      { title: " 발송 시점 ", lines: [
        { text: "지급 확정 배치는 매일 밤 11시에 돈다", segments: [1] },
        { text: "알림은 다음 날 오전 9시에 한꺼번에 나간다", segments: [2, 2, 99] },
        { text: "지급 확정 배치는  매일 밤 11시에 돈다", segments: [1] },   // 띄어쓰기만 다른 같은 줄
        { text: "근거 없는 줄", segments: [] },
        { text: "범위 밖 근거", segments: [42] },
        { text: "빈 근거 구간", segments: [5] },
      ] },
      { title: "인사", lines: [{ text: "", segments: [0] }] },
      { title: "", lines: [{ text: "주제 이름 없음", segments: [4] }] },
    ],
  }, segments);
  assertEquals(out.length, 1);
  assertEquals(out[0].title, "발송 시점");
  assertEquals(out[0].lines.map((l) => [l.text, l.segments]), [
    ["지급 확정 배치는 매일 밤 11시에 돈다", [1]],
    ["알림은 다음 날 오전 9시에 한꺼번에 나간다", [2]],
  ]);
  assertEquals(out[0].lines[1].quote, "알림은 다음 날 아침 9시에 한꺼번에 나가요");
});

Deno.test("검증: 주제 8개·줄 10개·줄 200자·주제 40자에서 자르고, 모양이 틀리면 빈 목록", () => {
  const many = cleanKnowledge({
    topics: Array.from({ length: 10 }, (_, t) => ({
      title: "주".repeat(50) + t,
      lines: Array.from({ length: 12 }, (_, l) => ({ text: `${t}-${l} ` + "글".repeat(250), segments: [1] })),
    })),
  }, segments);
  assertEquals(many.length, 8);
  assertEquals(many[0].lines.length, 10);
  assertEquals(many[0].title.length, 40);
  assertEquals(many[0].lines[0].text.length, 200);
  assertEquals(cleanKnowledge(null, segments), []);
  assertEquals(cleanKnowledge({ topics: "x" }, segments), []);
  assertEquals(cleanKnowledge({ topics: [{ title: "주제", lines: "x" }] }, segments), []);
});

Deno.test("검증: 고객 이름·번호는 주제·줄·근거 문장에서 가린다(DEC-129, 가짜 이름·번호)", () => {
  const talk: Segment[] = [
    { idx: 0, text: "실소유자는 김가명 고객님이고 번호는 010 9 876 543이에요", speaker: "개발 담당" },
    { idx: 1, text: "소유자 연락처는 바꾸지 않고 메모 칸에 넣어 주세요" },
  ];
  const out = cleanKnowledge({
    customers: [["김가명", "010 9 876 543"]],
    topics: [{ title: "김가명 건 연락처", lines: [
      { text: "실소유자 김가명 연락처는 메모 칸에 넣음", segments: [0, 1] },
    ] }],
  }, talk);
  assertEquals(out[0].title, "홍길동 건 연락처");
  assertEquals(out[0].lines[0].text, "실소유자 홍길동 연락처는 메모 칸에 넣음");
  assertEquals(out[0].lines[0].quote, "실소유자는 홍길동 고객님이고 번호는 [전화번호]이에요 소유자 연락처는 바꾸지 않고 메모 칸에 넣어 주세요");
  // 고객 목록이 없어도 휴대폰 번호 모양은 가린다
  assertEquals(cleanKnowledge({ topics: [{ title: "연락처", lines: [{ text: "번호 확인", segments: [0] }] }] }, talk)[0].lines[0].quote,
    "실소유자는 김가명 고객님이고 번호는 [전화번호]이에요");
});
