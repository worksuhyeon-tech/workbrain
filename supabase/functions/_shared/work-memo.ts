// Claude 커넥터 업무 메모 도구(FR-35, DEC-126, Design §3.26·§4.8.2) — 입력 검사·돌려줄 글. 서버 검사(0051)와 같은 한도로 먼저 걸러 Claude에게 무엇이 틀렸는지 알린다
import { customerMasker } from "./customer-mask.ts";
import { mdText } from "./mcp.ts";

export const MEMO_TITLE_MAX = 100;
export const MEMO_TOPICS_MAX = 8;
export const MEMO_TOPIC_MAX = 40;
export const MEMO_LINES_MAX = 10;
export const MEMO_TEXT_MAX = 300;
export const MEMO_QUERY_MAX = 100;
export const MEMO_FIND_LIMIT = 30;

const DATE = /^\d{4}-\d{2}-\d{2}$/;

export interface WorkMemoInput {
  title: string;
  date?: string;
  topics: { title: string; lines: { text: string; quote: string }[] }[];
  /** 고객마다 이름·번호 한 묶음(받아쓴 그대로), 처음 나온 순서 = 가명 순서 — 저장하지 않고 가리는 데만 쓴다(DEC-129) */
  customers?: (string[] | string)[];
}

export type CheckedMemo =
  | { ok: true; title: string; date: string; topics: { title: string; lines: { text: string; quote: string }[] }[] }
  | { ok: false; message: string };

/**
 * 저장 전 검사. 날짜를 비우면 오늘(한국), 오늘 뒤 날짜는 받지 않는다(서버와 같음).
 * 제목·주제 이름·줄·근거 문장의 고객 개인정보는 가린 뒤 검사한다(DEC-129, 가리면 글이 줄기만 한다)
 */
export function checkWorkMemo(input: WorkMemoInput, today: string): CheckedMemo {
  const mask = customerMasker(input.customers);
  const title = mask(input.title?.trim() ?? "");
  if (!title || title.length > MEMO_TITLE_MAX) return { ok: false, message: `title(제목)은 1~${MEMO_TITLE_MAX}자예요(지금 ${title.length}자).` };
  const date = input.date?.trim() || today;
  if (!DATE.test(date) || Number.isNaN(Date.parse(`${date}T00:00:00Z`)) || new Date(`${date}T00:00:00Z`).toISOString().slice(0, 10) !== date) {
    return { ok: false, message: "date는 YYYY-MM-DD(한국 날짜)로 주세요." };
  }
  if (date > today) return { ok: false, message: "오늘 뒤 날짜로는 저장할 수 없어요. 대화한 날짜를 주세요." };
  const topics = Array.isArray(input.topics) ? input.topics : [];
  if (topics.length < 1 || topics.length > MEMO_TOPICS_MAX) return { ok: false, message: `주제는 1~${MEMO_TOPICS_MAX}개예요(지금 ${topics.length}개).` };
  const out: { title: string; lines: { text: string; quote: string }[] }[] = [];
  for (const [i, t] of topics.entries()) {
    const name = mask(t?.title?.trim() ?? "");
    if (!name || name.length > MEMO_TOPIC_MAX) return { ok: false, message: `${i + 1}번째 주제 이름은 1~${MEMO_TOPIC_MAX}자예요.` };
    const lines = Array.isArray(t.lines) ? t.lines : [];
    if (lines.length < 1 || lines.length > MEMO_LINES_MAX) return { ok: false, message: `주제 '${name}'의 줄은 1~${MEMO_LINES_MAX}개예요(지금 ${lines.length}개).` };
    const kept: { text: string; quote: string }[] = [];
    for (const [j, l] of lines.entries()) {
      const text = mask(l?.text?.trim() ?? "");
      const quote = mask(l?.quote?.trim() ?? "");
      if (!text || text.length > MEMO_TEXT_MAX) return { ok: false, message: `주제 '${name}' ${j + 1}번째 줄 글은 1~${MEMO_TEXT_MAX}자예요.` };
      // 근거 없는 줄은 만들지 않는다(앱 길 cleanKnowledge와 같은 원칙)
      if (!quote || quote.length > MEMO_TEXT_MAX) return { ok: false, message: `주제 '${name}' ${j + 1}번째 줄에 근거 문장(대화의 실제 문장, 1~${MEMO_TEXT_MAX}자)을 주세요.` };
      kept.push({ text, quote });
    }
    out.push({ title: name, lines: kept });
  }
  return { ok: true, title, date, topics: out };
}

/** 서버가 저장하지 않은 결과 코드 → 돌려줄 글. 저장하지 않았다는 것을 꼭 밝힌다 */
const SAVE_REFUSED: Record<string, string> = {
  "duplicate": "같은 날짜·제목의 업무 메모가 이미 있어요. 새로 저장하지 않았어요. 다른 대화면 제목을 바꿔 다시 저장해 주세요.",
  "not-found": "그 프로젝트를 찾지 못했어요. list_places로 이름을 다시 확인해 주세요. 저장하지 않았어요.",
  "place-archived": "보관된 프로젝트라 저장하지 않았어요. place를 비우거나 다른 프로젝트를 주세요.",
};

export function memoRefusedText(result: string): { code: string; text: string } {
  return { code: result.replace(/-/g, "_"), text: SAVE_REFUSED[result] ?? "WorkBrain 서버에서 처리하지 못했어요. 잠시 뒤 다시 해 주세요." };
}

/** '저장했어요 — 제목(12/15(월)) · 📁 곳 · 주제 2 · 줄 5' + 할 일 묻기 안내(목업 ⑧) */
export function memoSavedText(x: { title: string; date: string; place: string | null; topics: number; lines: number }): string {
  const bits = [`저장했어요 — ${x.title}(${mdText(x.date)})`];
  if (x.place) bits.push(`📁 ${x.place}`);
  bits.push(`주제 ${x.topics}`, `줄 ${x.lines}`);
  return `${bits.join(" · ")}. 앱 기록 화면에서 볼 수 있어요. ` +
    "대화에 할 일이 보였다면 사용자에게 한 번 '할 일도 N개 보이는데 검토함에 넣을까요?'라고 묻고, 그렇다 하면 suggest_task로 넣어요.";
}

export interface MemoLine { date: string; recordTitle: string | null; topic: string; body: string; quote: string }

/** '- 12/15(월) 기록 제목 · 주제: 줄 — “근거”' 줄 목록. 30줄에서 자르는 것은 부르는 쪽(검색 한도와 같이) */
export function memoFindText(lines: MemoLine[], what: string): string {
  if (lines.length === 0) return `${what} 업무 메모를 찾지 못했어요.`;
  return [
    `${what} 업무 메모 ${lines.length}줄${lines.length === MEMO_FIND_LIMIT ? "(더 있을 수 있어요 — 글자를 좁혀 다시 찾아 주세요)" : ""}:`,
    ...lines.map((l) => `- ${mdText(l.date)} ${l.recordTitle ?? "제목 없음"} · ${l.topic}: ${l.body} — “${l.quote}”`),
  ].join("\n");
}
