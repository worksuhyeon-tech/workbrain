// 프로젝트 결정·미결 비교(FR-18 1단계, DEC-125): 회의 하나의 결정 후보·미결을 프로젝트의 지금 목록과 비교해
// 검토함 제안 줄(새 결정·새 미결·미결 해결·이전 결정 바꿈)을 만든다. 옛 회의 넣기는 같은 비교를 날짜 순서로 이어 돌린다.
// AI에는 글(목록·회의록 항목·근거 문장)만 보낸다 — 전사 전체는 보내지 않는다.

export const DECISIONS_PROMPT_VERSION = "decisions-v2";

/** 프로젝트의 지금 목록 한 줄(D = 결정, O = 미결) */
export type ListItem = { id: string; kind: "decision" | "open"; text: string; at: string; meeting: string };
/** 이번 회의의 회의록 항목(n = 결정 후보, q = 미결) */
export type MeetingItem = { key: string; kind: "decision" | "open"; text: string; quotes: string[] };
export type ProposalKind = "new_decision" | "new_open" | "resolve_open" | "replace_decision";
/** 검증을 거친 제안 한 줄. target = 지금 목록의 id(바꿈·해결만) */
export type Proposal = { kind: ProposalKind; source: string; target: string | null; text: string; reason: string };
type RawItem = { kind: string; source: string; target: string; text: string; reason: string };

export const DECISIONS_SCHEMA = {
  type: "object",
  additionalProperties: false,
  required: ["items"],
  properties: {
    items: {
      type: "array",
      items: {
        type: "object",
        additionalProperties: false,
        required: ["kind", "source", "target", "text", "reason"],
        properties: {
          kind: { type: "string", enum: ["same", "new_decision", "new_open", "resolve_open", "replace_decision"] },
          source: { type: "string" },
          target: { type: "string" },
          text: { type: "string" },
          reason: { type: "string" },
        },
      },
    },
  },
};

export const DECISIONS_PROMPT = `너는 한 프로젝트의 '정한 것(결정)'과 '아직 안 정한 것(미결)' 목록을 관리한다.
입력: 프로젝트 이름, 지금 목록(D번호 = 결정, O번호 = 미결), 이번 회의의 결정 후보(n번호)·미결(q번호)과 근거 문장.

이번 회의의 n·q 항목마다 정확히 한 줄씩 낸다(빠뜨리지 않는다).
- same: 지금 목록에 같은 뜻이 이미 있다(표현만 다르거나, 같은 결정을 다시 확인함). target = 그 D 또는 O 번호.
- new_decision(n만): 지금 목록에 없는 새 결정.
- replace_decision(n만): 지금 결정 D 하나를 바꾸거나 뒤집는다(날짜·범위·대상·방법이 달라짐). target = 그 D 번호. 같은 결정을 더 자세히 말한 것뿐이면 same.
- resolve_open(n만): 지금 미결 O 하나에 답한다(그 미결을 더는 정할 필요가 없어짐). target = 그 O 번호.
- new_open(q만): 지금 목록에 없는 새 미결. 지금 결정 D가 이미 그 답이면 same(target = 그 D).

규칙:
- replace_decision·resolve_open은 같은 일을 가리킨다고 확실할 때만 낸다. 애매하면 new_decision.
- 받아쓰기라 같은 사람 이름이 한두 글자 다르게 적힐 수 있다(예: 민서/민수). 이름 표기만 다르고 나머지가 같으면 same. 담당이 다른 사람으로 바뀌었다고 말한 경우에만 replace_decision.
- '과거 회의'라고 표시되면 지금 목록보다 오래된 회의다. replace_decision을 내지 말고 빠진 것만 new_decision·new_open으로 낸다.
- text: 그 항목을 한 문장으로(120자 이내). 원문의 뜻 그대로 쓰고 새 사실을 더하지 않는다. same이면 빈 글.
- reason: 그렇게 본 까닭 한 문장(40자 이내).
- target이 없으면 빈 글.`;

const QUOTE_MAX = 150;
const TEXT_MAX = 300;
const dateLabel = (iso: string) => {
  const d = new Date(iso);
  const seoul = new Date(d.getTime() + 9 * 3600_000);
  return `${seoul.getUTCMonth() + 1}/${seoul.getUTCDate()}`;
};

/** AI 입력 글. 지금 목록은 D1·O1…, 이번 회의는 n1·q1… 번호를 붙인다(번호 ↔ id 대응은 keysOf로) */
export function buildDecisionsInput(
  project: string,
  list: ListItem[],
  meeting: { title: string; at: string; kind: string; past: boolean },
  items: MeetingItem[],
): string {
  const { listKey } = keysOf(list);
  const decisions = list.filter((x) => x.kind === "decision");
  const opens = list.filter((x) => x.kind === "open");
  const line = (x: ListItem) => `${listKey.get(x.id)}. ${x.text} (${x.kind === "decision" ? `${dateLabel(x.at)} · ${x.meeting}` : `${dateLabel(x.at)}부터`})`;
  const quote = (q: string[]) => q.slice(0, 2).map((s) => `"${s.slice(0, QUOTE_MAX)}"`).join(" / ");
  const mine = (kind: "decision" | "open") =>
    items.filter((x) => x.kind === kind).map((x) => `${x.key}. ${x.text}${x.quotes.length ? `\n   근거: ${quote(x.quotes)}` : ""}`);
  return [
    `프로젝트: ${project}`,
    "지금 정한 것:", ...(decisions.length ? decisions.map(line) : ["(없음)"]),
    "지금 안 정한 것:", ...(opens.length ? opens.map(line) : ["(없음)"]),
    `이번 회의: ${meeting.title} (${dateLabel(meeting.at)} · ${meeting.kind})${meeting.past ? " · 과거 회의" : ""}`,
    "결정 후보:", ...(mine("decision").length ? mine("decision") : ["(없음)"]),
    "미결:", ...(mine("open").length ? mine("open") : ["(없음)"]),
  ].join("\n");
}

/**
 * 회의록 항목 번호 붙이기(결정 후보 n1…, 미결 q1…). 같은 회의 안에 글이 똑같은 항목이 또 있으면 뺀다 —
 * 12/13 시험에서 한 회의록에 같은 줄이 두 번씩 든 기록이 있었고, AI가 둘 다 새 결정으로 낸 일이 있어 AI에 맡기지 않는다.
 */
export function meetingItems(raw: { kind: "decision" | "open"; text: string; quotes?: string[] }[]): MeetingItem[] {
  const seen = new Set<string>();
  let d = 0, q = 0;
  const out: MeetingItem[] = [];
  for (const x of raw) {
    const norm = `${x.kind}:${x.text.replace(/\s+/g, " ").trim()}`;
    if (!x.text.trim() || seen.has(norm)) continue;
    seen.add(norm);
    out.push({ key: x.kind === "decision" ? `n${++d}` : `q${++q}`, kind: x.kind, text: x.text.trim(), quotes: x.quotes ?? [] });
  }
  return out;
}

/** 지금 목록 id → D1·O1 번호 */
export function keysOf(list: ListItem[]) {
  const listKey = new Map<string, string>();
  let d = 0, o = 0;
  for (const x of list) listKey.set(x.id, x.kind === "decision" ? `D${++d}` : `O${++o}`);
  const idOfKey = new Map([...listKey].map(([id, k]) => [k, id]));
  return { listKey, idOfKey };
}

/**
 * AI 답 검증(NFR-08). 이번 회의 항목마다 한 줄만 남기고, 종류·가리키는 줄이 맞지 않으면 안전한 쪽(새 결정·새 미결)으로 낮춘다.
 * same은 제안을 만들지 않는다. AI가 빠뜨린 항목은 missing으로 돌려준다(새 항목으로 넣을지는 부르는 쪽이 정함).
 */
export function cleanDecisions(raw: { items?: RawItem[] }, list: ListItem[], items: MeetingItem[], past: boolean) {
  const { idOfKey } = keysOf(list);
  const kindOf = new Map(list.map((x) => [x.id, x.kind]));
  const byKey = new Map(items.map((x) => [x.key, x]));
  const seen = new Set<string>();
  const usedTarget = new Set<string>();
  const proposals: Proposal[] = [];
  let same = 0, downgraded = 0;
  for (const r of raw.items ?? []) {
    const src = byKey.get(r.source?.trim());
    if (!src || seen.has(src.key)) continue;
    seen.add(src.key);
    if (r.kind === "same") { same++; continue; }
    const text = (r.text ?? "").replace(/\s+/g, " ").trim().slice(0, TEXT_MAX) || src.text;
    const reason = (r.reason ?? "").replace(/\s+/g, " ").trim().slice(0, 80);
    const target = idOfKey.get((r.target ?? "").trim()) ?? null;
    let kind: ProposalKind = src.kind === "open" ? "new_open" : "new_decision";
    if (src.kind === "decision" && target && !usedTarget.has(target)) {
      if (r.kind === "replace_decision" && kindOf.get(target) === "decision" && !past) kind = "replace_decision";
      if (r.kind === "resolve_open" && kindOf.get(target) === "open") kind = "resolve_open";
    }
    if (kind !== r.kind) downgraded++;
    const keepsTarget = kind === "replace_decision" || kind === "resolve_open";
    if (keepsTarget) usedTarget.add(target!);
    proposals.push({ kind, source: src.key, target: keepsTarget ? target : null, text, reason });
  }
  const missing = items.filter((x) => !seen.has(x.key)).map((x) => x.key);
  return { proposals, same, downgraded, missing };
}
