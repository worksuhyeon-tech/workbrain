// 업무 메모 고객 개인정보 가리기(DEC-129) 시험. 실행: npx -y deno@2.1.4 test tests/functions/customer_mask_test.ts
// 이름·번호는 모두 가짜
import { assertEquals } from "jsr:@std/assert@1";
import { customerMasker } from "../../supabase/functions/_shared/customer-mask.ts";

Deno.test("고객 이름 → 처음 나온 순서대로 가명, 호칭은 그대로", () => {
  const mask = customerMasker([["김가명", "김가멍"], ["이가상"]]);
  assertEquals(mask("김가명 고객님 맞으세요"), "홍길동 고객님 맞으세요");
  assertEquals(mask("소유자는 김가멍인가요"), "소유자는 홍길동인가요");
  assertEquals(mask("고객 김가명의 연락처"), "고객 홍길동의 연락처");
  assertEquals(mask("이가상님이 김가명 차를 받았어요"), "김삼성님이 홍길동 차를 받았어요");
});

Deno.test("넷째 고객부터 김00·이00 …, 예전 형식(글 목록)도 받음, 긴 이름부터 바꿈, 목록의 가명은 건너뜀", () => {
  // 가돌·까돌·나돌 … 짜돌(14명, 서로 겹치지 않는 가짜 이름)
  const names = Array.from({ length: 14 }, (_, i) => String.fromCharCode(0xAC00 + i * 588) + "돌");
  assertEquals(customerMasker(names.map((n) => [n]))(names.join("·")),
    "홍길동·김삼성·나화재·김00·이00·박00·최00·정00·강00·조00·윤00·장00·임00·김01");
  assertEquals(customerMasker([["가돌"], ["나돌"], ["다돌"], ["김00", "라돌"]])("라돌 김00"), "김00 김00");
  assertEquals(customerMasker(["김가명", "010 9 876 543"])("김가명 010-9876-543"), "홍길동 [전화번호]");
  assertEquals(customerMasker([["가명", "김가명"]])("김가명 씨, 가명 씨"), "홍길동 씨, 홍길동 씨");
  assertEquals(customerMasker([["홍길동"], ["김가명"]])("홍길동과 김가명"), "홍길동과 김삼성");
});

Deno.test("목록의 번호: 받아쓰기 띄어쓰기가 달라도 가림", () => {
  const mask = customerMasker([["010 9 876 543", "02-123-4567", "12가3456"]]);
  assertEquals(mask("실소유자 010-9876-543 확인"), "실소유자 [전화번호] 확인");
  assertEquals(mask("집 전화 02 123 4567"), "집 전화 [전화번호]");
  assertEquals(mask("차량 12가 3456 입고"), "차량 [차량번호] 입고");
});

Deno.test("목록이 없어도 휴대폰·주민번호·차량번호 모양은 가림", () => {
  const mask = customerMasker(undefined);
  assertEquals(mask("번호는 010 9 876 543이에요"), "번호는 [전화번호]이에요");
  assertEquals(mask("주민번호 900101-1234567 받음"), "주민번호 [주민번호] 받음");
  assertEquals(mask("123나 4567 차량"), "[차량번호] 차량");
});

Deno.test("가리지 않는 것: 업체 대표 번호·금액·건수·코드·직원 이름(목록에 없음)", () => {
  const mask = customerMasker([["김가명"]]);
  const keep = [
    "문의는 1588-0000으로",
    "예외 처리 110여 건, 오늘 84건",
    "20분 1000원",
    "결과 코드 02로 찍힘",
    "담당 이가상 프로가 화요일까지 수정",
    "접수 연락처 0000",
    "고객 안내 멘트는 그대로",
  ];
  for (const s of keep) assertEquals(mask(s), s);
});

Deno.test("1자 이름·숫자 섞인 짧은 항목·글자가 아닌 값은 무시", () => {
  const mask = customerMasker([["김", "A1", 3, null, "  "], 5, null]);
  assertEquals(mask("김 프로 A1 코드"), "김 프로 A1 코드");
});
