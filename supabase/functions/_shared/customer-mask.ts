// 업무 메모(FR-35) 고객 개인정보 가리기(DEC-129): 지식 줄·주제 이름·근거 문장에 고객 실명·전화번호·주민번호·차량번호를 남기지 않는다.
// 지식 줄은 3년 보관이라, 지시문으로 가명을 쓰게 해도 근거 문장(앱 길은 전사 원문 그대로)에는 실명이 남으므로 저장 직전에 코드로 한 번 더 가린다.
// 고객 이름은 글만 보고 알 수 없어 AI가 알려 준 목록(customers)으로 가리고, 번호는 모양으로도 찾는다.
// 이름은 '고객'이 아니라 가명으로 바꾼다: 업무 대화에는 '고객 안내'처럼 원래 '고객'이란 말이 많아 가린 자리와 섞이고, 고객이 여럿이면 누가 누군지 갈리지 않아서.
// 휴대폰 번호는 고객 것인지 글만 보고 가릴 수 없어 누구 것이든 가린다(업체 문의처는 보통 지역·대표 번호라 남는다).

const RRN = /(?<!\d)\d{6}\s*-\s*[1-8]\d{6}(?!\d)/g;
// 받아쓰기는 "010 6 707 325"처럼 숫자를 띄어 쓰기도 해서 숫자 사이 빈칸·점·붙임표를 허용한다
const MOBILE = /(?<!\d)01[016789](?:[\s.-]*\d){7,8}(?!\d)/g;
// 번호판 가운데 글자만 받아 '20분 1234' 같은 말을 차량번호로 잘못 가리지 않는다
const PLATE = /(?<!\d)\d{2,3}\s?[가나다라마거너더러머버서어저고노도로모보소오조구누두루무부수우주아바사자배하허호]\s?\d{4}(?!\d)/g;

/** 고객 가명: 대화에 처음 나온 고객부터 차례로(사용자 결정 12/17). 넷째부터는 아래 성씨 + '00' */
export const CUSTOMER_ALIASES = ["홍길동", "김삼성", "나화재"] as const;
const SURNAMES = ["김", "이", "박", "최", "정", "강", "조", "윤", "장", "임"] as const;
export const MASK = { phone: "[전화번호]", rrn: "[주민번호]", plate: "[차량번호]" } as const;

/** n번째(0부터) 고객의 가명: 홍길동·김삼성·나화재 → 김00·이00 … 임00 → 김01·이01 …(고객이 많아도 겹치지 않게) */
function aliasOf(index: number): string {
  if (index < CUSTOMER_ALIASES.length) return CUSTOMER_ALIASES[index];
  const k = index - CUSTOMER_ALIASES.length;
  return SURNAMES[k % SURNAMES.length] + String(Math.floor(k / SURNAMES.length)).padStart(2, "0");
}
// '김00' 같은 가명은 숫자가 섞여 listedRule이 이름으로 보지 않으므로, 여기서는 글자 가명만 건너뛰면 된다
const isAlias = (s: string) => (CUSTOMER_ALIASES as readonly string[]).includes(s);
const escape = (s: string) => s.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");

type Rule = { re: RegExp; to: string; size: number };

/**
 * 한 고객 묶음의 항목 하나 → 가릴 규칙. 숫자가 7개 이상이면 전화번호(띄어쓰기가 달라도 찾음), 숫자 없는 2자 이상은 이름.
 * 이름은 그 글자만 가명으로 바꾸고 호칭은 그대로 둔다('김가명 고객님' → '홍길동 고객님').
 * 차량번호·주민번호는 모양으로 늘 가리므로 목록에서 따로 다루지 않는다
 */
function listedRule(item: string, alias: string): Rule | null {
  const s = item.trim();
  const digits = s.replace(/\D/g, "");
  if (digits.length >= 7) {
    return { re: new RegExp(`(?<!\\d)${digits.split("").join("[\\s.-]*")}(?!\\d)`, "g"), to: MASK.phone, size: digits.length };
  }
  // AI가 가명을 목록에 넣어도 다른 가명으로 바뀌지 않게 건너뛴다
  if (s.length < 2 || /\d/.test(s) || isAlias(s)) return null;
  return { re: new RegExp(escape(s), "g"), to: alias, size: s.length };
}

/**
 * customers: 고객마다 한 묶음(이름·잘못 들린 표기·번호, 받아쓴 그대로), 처음 나온 순서. n번째 묶음 = n번째 가명.
 * 묶음 대신 글 하나만 와도(예전 도구 형식) 고객 하나로 본다. 목록이 비어도 번호 모양은 가린다
 */
export function customerMasker(customers: unknown): (text: string) => string {
  const groups = Array.isArray(customers) ? customers : [];
  const rules = groups
    .flatMap((group, index) =>
      (typeof group === "string" ? [group] : Array.isArray(group) ? group : [])
        .filter((item): item is string => typeof item === "string")
        .map((item) => listedRule(item, aliasOf(index)))
    )
    .filter((r): r is Rule => r !== null)
    // 긴 것부터: '가명'을 먼저 바꾸면 '김가명'이 '김홍길동'이 된다
    .sort((a, b) => b.size - a.size);
  return (text: string) => {
    let out = text.replace(RRN, MASK.rrn);
    for (const r of rules) out = out.replace(r.re, r.to);
    return out.replace(MOBILE, MASK.phone).replace(PLATE, MASK.plate);
  };
}
