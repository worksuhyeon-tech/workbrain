// FR-34 시험 ②: 할 일 후보 결정(추가·버림·고침)으로 '내 정리 규칙' 후보를 만들어 본다(서버·앱은 바꾸지 않음, DEC-118 12/8 '먼저 시험만').
//   npx -y deno@2.1.4 run --allow-read --allow-write --allow-net eval/llm/learn-rules.ts fr34/decisions.raw.json
// 결정 파일은 data-private/eval/(git 제외)에 CLI 읽기 전용 조회(fr34/q-decisions.sql)로 받아 둔다. 결과도 같은 폴더에 둔다.
// 만든 규칙은 run-record.ts 다섯째 인자로 넣어, 같은 입력을 규칙 없이·있이 정리한 결과를 비교한다.
const ROOT = new URL("../../", import.meta.url);
const PRIVATE = new URL("data-private/eval/", ROOT);
const MODEL = "claude-sonnet-5-5";
const PRICE = JSON.parse(Deno.readTextFileSync(new URL("prices.json", import.meta.url)))[MODEL];
const KRW = 1400;
/** 규칙 하나를 받으려면 있어야 하는 근거 결정 수 */
const MIN_EVIDENCE = 3;
const MAX_RULES = 3;
const MAX_BODY = 120;

const [decisionsFile] = Deno.args;
if (!decisionsFile) throw new Error("사용법: learn-rules.ts <결정 파일>");

const env = Object.fromEntries(Deno.readTextFileSync(new URL(".env", ROOT)).split(/\r?\n/)
  .map((l) => l.match(/^\s*([A-Z0-9_]+)\s*=\s*(.*)\s*$/)).filter((m): m is RegExpMatchArray => !!m)
  .map((m) => [m[1], m[2].replace(/^["']|["']$/g, "")]));
if (!env.ANTHROPIC_API_KEY) throw new Error("ANTHROPIC_API_KEY가 .env에 없어요");

type Task = { title?: string; owner_kind?: string; assignee?: string | null; due_date?: string | null; due_text?: string | null };
type Decision = {
  result: "approved" | "rejected"; is_change: boolean; after_json: Task; before_json: Task | null; rationale: string;
  record_title: string; occurred_at: string | null; record_kind: string; approved_snap: Task | null; edited_snap: Task | null;
};
const parse = (v: unknown) => (typeof v === "string" ? JSON.parse(v) : v);
const rows: Decision[] = parse(JSON.parse(Deno.readTextFileSync(new URL(decisionsFile, PRIVATE))).rows[0].out);

const OWNER: Record<string, string> = { me: "나", other: "다른 사람", unknown: "미정" };
const owner = (t: Task) => `${OWNER[t.owner_kind ?? ""] ?? "미정"}${t.assignee ? `(${t.assignee})` : ""}`;
const due = (t: Task) => t.due_date ?? t.due_text ?? "없음";
const KIND: Record<string, string> = { meeting: "회의", call: "통화", memo: "메모" };

/** 후보가 승인 때·추가 뒤 7일 안에 어떻게 바뀌었나(제목·담당·기한) */
function changes(from: Task, to: Task | null): string[] {
  if (!to) return [];
  const out: string[] = [];
  if (to.title && from.title && to.title !== from.title) out.push(`제목 '${from.title}'→'${to.title}'`);
  if (owner(from) !== owner(to)) out.push(`담당 ${owner(from)}→${owner(to)}`);
  if (due(from) !== due(to)) out.push(`기한 ${due(from)}→${due(to)}`);
  return out;
}

// 결정 한 줄씩: [d번호] 결과 | 기록 | 후보 | 근거 | 고침
const lines = rows.map((r, i) => {
  const t = { ...(r.before_json ?? {}), ...r.after_json };
  const fixed = [...changes(t, r.approved_snap), ...changes(r.approved_snap ?? t, r.edited_snap)];
  const result = r.result === "rejected" ? "버림" : fixed.length ? "고쳐 추가" : "추가";
  const rec = `${(r.occurred_at ?? "").slice(5, 10).replace("-", "/")} ${r.record_title}(${KIND[r.record_kind] ?? r.record_kind})`;
  return `[d${i + 1}] ${result}${r.is_change ? "(기존 할 일 변경 제안)" : ""} | 기록: ${rec} | 후보: ${t.title} · 담당 ${owner(t)} · 기한 ${due(t)}` +
    ` | 근거: "${(r.rationale ?? "").slice(0, 160)}"${fixed.length ? ` | 고침: ${fixed.join(", ")}` : ""}`;
});
const ids = new Set(rows.map((_, i) => `d${i + 1}`));
const resultOf = new Map(rows.map((r, i) => [`d${i + 1}`, r.result]));
// 규칙 글에 들어가면 안 되는 사람 이름(담당에 적힌 이름)
const names = [...new Set(rows.flatMap((r) => [r.after_json.assignee, r.approved_snap?.assignee, r.edited_snap?.assignee])
  .filter((n): n is string => !!n && n.trim().length >= 2).map((n) => n.trim()))];

const SYSTEM = `너는 보험 보상시스템 기획자가 쓰는 회의 정리 앱의 '내 정리 규칙' 도우미다.
앱은 녹음을 정리할 때 AI가 할 일 후보를 뽑고, 사용자가 후보마다 추가·버림을 고르거나 고쳐서 추가한다.
아래 결정 기록에서 사용자가 일관되게 따르는 기준을 찾아, 다음 정리 때 AI에게 줄 규칙 후보를 만든다.

규칙 조건:
- 규칙 하나는 기준 한 문장(${MAX_BODY}자 이내). '~는 할 일로 뽑지 않는다', '~는 담당을 …로 둔다'처럼 AI가 후보를 고르거나 적는 방법만 말한다.
- 근거 결정이 ${MIN_EVIDENCE}건 이상이어야 한다. 근거는 결정 번호(d1 같은)로 적는다.
- 그 규칙을 따랐다면 빠지거나 바뀌었을 텐데 사용자가 그대로 추가한 결정(반대 사례)을 반드시 찾아 conflicts에 적는다. 반대 사례가 근거보다 많거나 같으면 그 규칙은 내지 않는다. 반대 사례가 있으면 그것까지 맞게 범위를 좁힌다.
- 사람 이름·회사 이름·프로젝트 이름·회의 제목·날짜·숫자를 넣지 않는다. 특정 회의 하나에만 맞는 규칙은 내지 않는다.
- 말에 없는 담당·기한·사실을 만들게 하는 규칙은 내지 않는다.
- 같은 회의를 두 번 정리해서 생긴 중복은 규칙으로 고칠 일이 아니다(무시한다).
- 최대 ${MAX_RULES}개. 확실한 기준이 없으면 빈 목록을 낸다. 억지로 만들지 않는다.
kind: skip(뽑지 않기) · owner(담당) · due(기한) · title(제목 다듬기).
why에는 근거와 반대 사례를 어떻게 가렸는지 한두 문장으로 적는다.`;

const SCHEMA = {
  type: "object", additionalProperties: false, required: ["rules"],
  properties: {
    rules: {
      type: "array",
      items: {
        type: "object", additionalProperties: false, required: ["kind", "body", "evidence", "conflicts", "why"],
        properties: {
          kind: { type: "string", enum: ["skip", "owner", "due", "title"] },
          body: { type: "string" },
          evidence: { type: "array", items: { type: "string" } },
          conflicts: { type: "array", items: { type: "string" } },
          why: { type: "string" },
        },
      },
    },
  },
};

const user = `결정 기록(${rows.length}건, 2026-11-12 이후):\n${lines.join("\n")}`;
const res = await fetch("https://api.anthropic.com/v1/messages", {
  method: "POST",
  headers: { "content-type": "application/json", "x-api-key": env.ANTHROPIC_API_KEY, "anthropic-version": "2023-06-01" },
  body: JSON.stringify({
    model: MODEL, max_tokens: 8000, system: SYSTEM, messages: [{ role: "user", content: user }],
    output_config: { format: { type: "json_schema", schema: SCHEMA } },
  }),
});
const d = await res.json();
if (!res.ok) throw new Error(d?.error?.message ?? `HTTP ${res.status}`);
if (d.stop_reason !== "end_turn") throw new Error(`stop_reason ${d.stop_reason}`);
const out = JSON.parse(d.content.find((c: { type?: string }) => c.type === "text").text) as {
  rules: { kind: string; body: string; evidence: string[]; conflicts: string[]; why: string }[];
};
const usd = ((d.usage?.input_tokens ?? 0) * PRICE.input + (d.usage?.output_tokens ?? 0) * PRICE.output) / 1e6;

// 서버가 할 거르기(설계안 §3-2)를 똑같이: 근거 수·근거가 정말 그 결과인지·이름·숫자·글 길이·개수
function rejectReason(r: { kind: string; body: string; evidence: string[]; conflicts: string[] }): string | null {
  const ev = [...new Set(r.evidence)].filter((e) => ids.has(e));
  if (ev.length < MIN_EVIDENCE) return `근거 ${ev.length}건`;
  const cf = [...new Set(r.conflicts)].filter((e) => ids.has(e));
  if (cf.length >= ev.length) return `반대 사례 ${cf.length} ≥ 근거 ${ev.length}`;
  // 뽑지 않기 규칙의 근거는 버린 결정이어야 한다
  if (r.kind === "skip" && ev.some((e) => resultOf.get(e) !== "rejected")) return "뽑지 않기 근거에 추가한 결정이 섞임";
  if (r.body.length > MAX_BODY) return `글 ${r.body.length}자`;
  if (/\d/.test(r.body)) return "숫자 포함";
  const name = names.find((n) => r.body.includes(n));
  if (name) return "사람 이름 포함";
  return null;
}
const checked = out.rules.map((r) => ({ ...r, rejected: rejectReason(r) }));
const kept = checked.filter((r) => !r.rejected).slice(0, MAX_RULES);

Deno.mkdirSync(new URL("fr34/", PRIVATE), { recursive: true });
const stamp = new Date().toISOString().replace(/[:.]/g, "-");
const file = new URL(`fr34/rules-${stamp}.json`, PRIVATE);
Deno.writeTextFileSync(file, JSON.stringify({ model: MODEL, usd, decisions: rows.length, all: checked, rules: kept }, null, 1));
for (const r of checked) {
  console.log(`${r.rejected ? "✗ 거름(" + r.rejected + ")" : "✓"} [${r.kind}] ${r.body}\n   근거 ${r.evidence.join(",")} · 반대 ${r.conflicts.join(",") || "없음"}\n   ${r.why}`);
}
console.log(`남긴 규칙 ${kept.length}개 · ${Math.round(usd * KRW * 10) / 10}원 · ${decodeURIComponent(file.pathname)}`);
