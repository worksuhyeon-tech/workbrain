// FR-18 먼저 시험(DEC-125, Plan 4-5): 실제 프로젝트의 회의를 날짜 순서로 이어, 회의마다 지금 목록과 비교한 제안을 만든다.
// 제안은 모두 승인했다고 치고 목록을 쌓는다(운영의 이어 돌리기 decision-run.ts와 같은 입력·검증·쌓기).
//   npx -y deno@2.1.4 run --allow-read --allow-write --allow-net eval/llm/run-decisions.ts fr18/fr18.raw.json
// 입력은 data-private/eval/(git 제외)에 CLI 읽기 전용 조회(fr18/q-fr18.sql)로 받아 둔다. 결과도 같은 폴더에 둔다(실제 업무 글이라 저장소에 넣지 않음).
import {
  activeLines, applyProposals, buildDecisionsInput, cleanDecisions, DECISIONS_PROMPT, DECISIONS_PROMPT_VERSION, DECISIONS_SCHEMA,
  finalProposals, isPastMeeting, type Line, meetingItems, withMissing,
} from "../../supabase/functions/process-record/decisions.ts";

const ROOT = new URL("../../", import.meta.url);
const PRIVATE = new URL("data-private/eval/", ROOT);
const MODEL = "gpt-6-luna";
const PRICE = JSON.parse(Deno.readTextFileSync(new URL("prices.json", import.meta.url)))[MODEL];
const KRW = 1400;
/** 이 비슷함(글자 2개 묶음 겹침) 이상인데 '새 것'으로 나온 줄은 놓친 같음·바뀜 후보로 따로 보여 준다 */
const SIMILAR = 0.3;

const [inputFile] = Deno.args;
if (!inputFile) throw new Error("사용법: run-decisions.ts <입력 파일>");

const env = Object.fromEntries(Deno.readTextFileSync(new URL(".env", ROOT)).split(/\r?\n/)
  .map((l) => l.match(/^\s*([A-Z0-9_]+)\s*=\s*(.*)\s*$/)).filter((m): m is RegExpMatchArray => !!m)
  .map((m) => [m[1], m[2].replace(/^["']|["']$/g, "")]));
if (!env.OPENAI_API_KEY) throw new Error("OPENAI_API_KEY가 .env에 없어요");

type Row = {
  project: string; link: string; title: string; occurred_at: string; record_kind: string; state: string;
  items: { kind: "decision" | "open"; n: number; text: string; quotes: string[] }[];
};
const rows: Row[] = JSON.parse(Deno.readTextFileSync(new URL(inputFile, PRIVATE))).rows;
const KIND: Record<string, string> = { meeting: "회의", call: "통화", memo: "메모" };

const bigrams = (s: string) => {
  const t = s.replace(/\s+/g, "");
  return new Set(Array.from({ length: Math.max(t.length - 1, 0) }, (_, i) => t.slice(i, i + 2)));
};
const similarity = (a: string, b: string) => {
  const x = bigrams(a), y = bigrams(b);
  const both = [...x].filter((g) => y.has(g)).length;
  return both / Math.max(x.size + y.size - both, 1);
};

async function ask(input: string) {
  const res = await fetch("https://api.openai.com/v1/responses", {
    method: "POST",
    headers: { "content-type": "application/json", Authorization: `Bearer ${env.OPENAI_API_KEY}` },
    body: JSON.stringify({
      model: MODEL, instructions: DECISIONS_PROMPT, input,
      text: { format: { type: "json_schema", name: "project_decisions", schema: DECISIONS_SCHEMA, strict: true } },
    }),
  });
  const d = await res.json();
  if (!res.ok) throw new Error(d?.error?.message ?? String(res.status));
  const raw = d.output_text ?? d.output?.flatMap((o: { content?: unknown[] }) => o.content ?? [])
    .find((x: { type?: string }) => x.type === "output_text")?.text;
  const usd = ((d.usage?.input_tokens ?? 0) * PRICE.input + (d.usage?.output_tokens ?? 0) * PRICE.output) / 1e6;
  return { parsed: JSON.parse(raw), usd, inputTokens: d.usage?.input_tokens ?? 0 };
}

const byProject = new Map<string, Row[]>();
for (const r of rows) byProject.set(r.project, [...(byProject.get(r.project) ?? []), r]);

const count: Record<string, number> = { same: 0, minor: 0, new_decision: 0, new_open: 0, resolve_open: 0, replace_decision: 0, downgraded: 0, missing: 0 };
let usd = 0, calls = 0, maxInput = 0, seq = 0, review = 0;
const md: string[] = [`# FR-18 먼저 시험 ${new Date().toISOString().slice(0, 16)} · ${DECISIONS_PROMPT_VERSION} · ${MODEL}`, ""];
const out = [];

for (const [project, meetings] of byProject) {
  meetings.sort((a, b) => a.occurred_at.localeCompare(b.occurred_at));
  const list: Line[] = [];
  md.push(`## ${project} — 회의 ${meetings.length}개`, "");
  for (const m of meetings) {
    const items = meetingItems(m.items);
    const active = activeLines(list);
    const past = isPastMeeting(m.occurred_at, active);
    const meeting = { title: m.title, at: m.occurred_at, kind: KIND[m.record_kind] ?? "회의", past };
    const input = buildDecisionsInput(project, active, meeting, items);
    const reply = await ask(input);
    usd += reply.usd; calls++; maxInput = Math.max(maxInput, reply.inputTokens);
    const clean = cleanDecisions(reply.parsed, active, items, past);
    count.same += clean.same; count.minor += clean.minor; count.downgraded += clean.downgraded; count.missing += clean.missing.length;
    const textOf = (id: string | null) => list.find((x) => x.id === id)?.text ?? "";
    md.push(`### ${m.occurred_at.slice(0, 10)} ${m.title} (${m.link}·${m.state}) — 목록 ${active.length}줄과 비교`);
    for (const r of reply.parsed.items ?? []) {
      const src = items.find((x) => x.key === r.source);
      const p = clean.proposals.find((x) => x.source === r.source);
      const final = p ? p.kind : r.kind === "same" || r.kind === "minor" ? r.kind : "(버림)";
      md.push(`- ${r.source} **${final}**${final !== r.kind ? `(AI ${r.kind})` : ""} · ${src?.text ?? "?"}${r.target ? ` ⟶ 가리킨 줄 ${r.target}` : ""}${p?.target ? `: ${textOf(p.target)}` : ""}${r.reason ? ` · 이유: ${r.reason}` : ""}`);
    }
    for (const k of clean.missing) md.push(`- ${k} **빠짐** · ${items.find((x) => x.key === k)?.text}`);
    // 모두 승인했다고 치고 목록에 쌓는다. 빠진 항목은 운영처럼 새 항목으로 넣는다.
    const proposals = withMissing(clean, items);
    for (const p of proposals) {
      count[p.kind]++;
      // 같은 뜻인데 '새 것'으로 나온 줄을 사람이 다시 보도록 표시
      if (p.kind === "new_decision" || p.kind === "new_open") {
        const near = active.map((x) => ({ x, s: similarity(x.text, p.text) })).sort((a, b) => b.s - a.s)[0];
        if (near && near.s >= SIMILAR) md.push(`  - ⚠ 비슷한 줄 ${Math.round(near.s * 100)}%: ${near.x.kind === "open" ? "미결" : "결정"} '${near.x.text}' ← ${p.source} '${p.text}'`);
      }
    }
    applyProposals(list, proposals, items, { recordId: m.link, title: m.title, at: m.occurred_at, tv: "" }, [], () => `L${++seq}`);
    md.push("");
    out.push({ project, meeting: m.title, at: m.occurred_at, link: m.link, input, parsed: reply.parsed, clean });
  }
  const act = list.filter((x) => x.status === "active");
  md.push(`**끝 목록**: 결정 ${act.filter((x) => x.kind === "decision").length} · 미결 ${act.filter((x) => x.kind === "open").length} · 바뀜 ${list.filter((x) => x.status === "replaced").length} · 해결 ${list.filter((x) => x.status === "resolved").length}`, "");
  // 검토함에 올라갈 줄(운영의 이어 돌리기와 같음 — 회의가 하나면 그 회의 제안, 여럿이면 끝 목록에서 새로 생긴 줄)
  const finals = finalProposals(list);
  review += finals.length;
  md.push(`**검토함에 올라갈 줄 ${finals.length}**`, "");
  for (const f of finals) {
    const was = f.history.length ? ` (이력: ${f.history.map((h) => `${h.at.slice(5, 10)} ${h.text}`).join(" ⇒ ")})` : "";
    md.push(`- ${f.kind} · ${f.line.at.slice(5, 10)} · ${f.line.text}${was}`);
  }
  md.push("");
}

const won = Math.round(usd * KRW * 10) / 10;
md.splice(1, 0, `회의 ${calls}번 호출 · 가장 긴 입력 ${maxInput}토큰 · 약 ${won}원 · 검토함에 올라갈 줄 ${review}`, "",
  "| 같음 | 세부(minor) | 새 결정 | 새 미결 | 미결 해결 | 결정 바꿈 | 검증에서 낮춤 | AI가 빠뜨림 |", "|---|---|---|---|---|---|---|---|",
  `| ${count.same} | ${count.minor} | ${count.new_decision} | ${count.new_open} | ${count.resolve_open} | ${count.replace_decision} | ${count.downgraded} | ${count.missing} |`, "");
const stamp = new Date().toISOString().replace(/[:.]/g, "-").slice(0, 19);
Deno.writeTextFileSync(new URL(`fr18/run-${stamp}.md`, PRIVATE), md.join("\n"));
Deno.writeTextFileSync(new URL(`fr18/run-${stamp}.json`, PRIVATE), JSON.stringify({ prompt: DECISIONS_PROMPT_VERSION, model: MODEL, usd, count, out }, null, 1));
console.log(`fr18/run-${stamp}.md · ${calls}번 · 약 ${won}원 · 검토함 ${review}줄`, JSON.stringify(count));
