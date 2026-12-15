// 업무 메모 먼저 시험(FR-35, DEC-126 · Plan work-memo.plan.md 5절): 실제 업무 대화 txt를 앱 가져오기와 같은 방식으로 나눠
// 지식 정리 지시문(knowledge.ts)을 모델마다 돌리고, --tasks면 지금 할 일·결정 뽑기(prompt.ts)도 회의 담당 규칙으로 돌린다.
//   npx -y deno@2.1.4 run --allow-read --allow-write --allow-net eval/llm/run-knowledge.ts <모델> [--tasks]
//   예: ... run-knowledge.ts gpt-6-luna   /   ... run-knowledge.ts claude-sonnet-5-5 --tasks
// 입력·결과는 data-private/work-memo-test/(git 제외 — 실제 업무 대화). 공간 정보는 q-ctx.sql로 읽기 전용 조회해 ctx.raw.json에 둔다.
// 받아쓴 글은 용어 교정 단계를 거치지 않은 원문 그대로다(운영은 교정 뒤 글을 쓴다 — 결과 해석 때 감안).
import { decodeText, parseTranscriptText } from "../../web/src/rules/transcriptText.ts";
import { buildExtractInput, normName, resolveOwner } from "../../supabase/functions/process-record/extract.ts";
import { OUTPUT_SCHEMA, SYSTEM_PROMPT } from "../../supabase/functions/process-record/prompt.ts";
import {
  buildKnowledgeInput, cleanKnowledge, KNOWLEDGE_PROMPT, KNOWLEDGE_PROMPT_VERSION, KNOWLEDGE_SCHEMA, type Segment,
} from "../../supabase/functions/process-record/knowledge.ts";

const ROOT = new URL("../../", import.meta.url);
const DIR = new URL("data-private/work-memo-test/", ROOT);
const KRW = 1400;

const [model, ...flags] = Deno.args;
if (!model) throw new Error("사용법: run-knowledge.ts <모델> [--tasks]");
const withTasks = flags.includes("--tasks");
const isClaude = model.startsWith("claude");
const PRICE = JSON.parse(Deno.readTextFileSync(new URL("prices.json", import.meta.url)))[model];
if (!PRICE) throw new Error(`${model} 단가가 prices.json에 없어요`);

const env = Object.fromEntries(Deno.readTextFileSync(new URL(".env", ROOT)).split(/\r?\n/)
  .map((l) => l.match(/^\s*([A-Z0-9_]+)\s*=\s*(.*)\s*$/)).filter((m): m is RegExpMatchArray => !!m)
  .map((m) => [m[1], m[2].replace(/^["']|["']$/g, "")]));
const keyName = isClaude ? "ANTHROPIC_API_KEY" : "OPENAI_API_KEY";
if (!env[keyName]) throw new Error(`${keyName}가 .env에 없어요`);

const ctxRaw = JSON.parse(Deno.readTextFileSync(new URL("ctx.raw.json", DIR)));
const ctxOut = (ctxRaw.rows ?? ctxRaw)[0].out;
const ctx = typeof ctxOut === "string" ? JSON.parse(ctxOut) : ctxOut;
const vocab: string[] = ctx.vocab ?? [];
const myNames = new Set<string>((ctx.my_names ?? []).map(normName).filter(Boolean));
const places = [
  ...(ctx.projects ?? []).map((p: { id: string; name: string; purpose?: string }) => ({ line: `- ${p.id}: ${p.name} (프로젝트)${p.purpose ? " — " + p.purpose : ""}` })),
  ...(ctx.areas ?? []).map((a: { id: string; name: string }) => ({ line: `- ${a.id}: ${a.name} (반복실행)` })),
];

/** 앱 가져오기와 같게: 화자 차례의 글 줄 하나 = 구간 하나(서버 wb_record_text_ready 0023과 같은 나눔) */
function segmentsOf(raw: string): { title: string | null; at: Date; segments: Segment[] } {
  const p = parseTranscriptText(raw);
  const lines = p.turns.length
    ? p.turns.flatMap((t) => t.text.split("\n").map((text) => ({ text, speaker: t.speaker ?? undefined })))
    : p.body.split("\n").map((text) => ({ text, speaker: undefined }));
  return { title: p.title, at: p.startedAt ?? new Date(), segments: lines.filter((l) => l.text.trim()).map((l, idx) => ({ idx, ...l })) };
}

type Usage = { inTok: number; outTok: number };
async function ask(system: string, input: string, schema: unknown, name: string): Promise<{ out: unknown } & Usage> {
  const res = isClaude
    ? await fetch("https://api.anthropic.com/v1/messages", {
      method: "POST",
      headers: { "content-type": "application/json", "x-api-key": env.ANTHROPIC_API_KEY, "anthropic-version": "2023-06-01" },
      body: JSON.stringify({ model, max_tokens: 16000, system, messages: [{ role: "user", content: input }], output_config: { format: { type: "json_schema", schema } } }),
    })
    : await fetch("https://api.openai.com/v1/responses", {
      method: "POST",
      headers: { "content-type": "application/json", Authorization: `Bearer ${env.OPENAI_API_KEY}` },
      body: JSON.stringify({ model, instructions: system, input, text: { format: { type: "json_schema", name, schema, strict: true } } }),
    });
  const d = await res.json();
  if (!res.ok) throw new Error(d?.error?.message ?? `HTTP ${res.status}`);
  if (isClaude) {
    if (d.stop_reason !== "end_turn") throw new Error(`stop_reason ${d.stop_reason}`);
    const text = d.content?.find((c: { type?: string }) => c.type === "text")?.text;
    return { out: JSON.parse(text), inTok: d.usage?.input_tokens ?? 0, outTok: d.usage?.output_tokens ?? 0 };
  }
  const text = d.output_text ?? d.output?.flatMap((o: { content?: unknown[] }) => o.content ?? [])
    .find((c: { type?: string }) => c.type === "output_text")?.text;
  return { out: JSON.parse(text), inTok: d.usage?.input_tokens ?? 0, outTok: d.usage?.output_tokens ?? 0 };
}
const usdOf = (u: Usage) => (u.inTok * PRICE.input + u.outTok * PRICE.output) / 1e6;
const won = (usd: number) => Math.round(usd * KRW * 10) / 10;

const files = [...Deno.readDirSync(DIR)].filter((e) => e.isFile && /^conversation-.*\.txt$/.test(e.name)).map((e) => e.name).sort();
const results = [];
const md: string[] = [`# ${model} · ${KNOWLEDGE_PROMPT_VERSION}${withTasks ? " · 할 일 prompt-v6(회의 규칙)" : ""}`, ""];
let total = 0;
for (const name of files) {
  const { title, at, segments } = segmentsOf(decodeText(Deno.readFileSync(new URL(name, DIR))));
  const k = await ask(KNOWLEDGE_PROMPT, buildKnowledgeInput({ title, occurredAt: at, vocab, segments, myNames }), KNOWLEDGE_SCHEMA, "work_knowledge");
  const topics = cleanKnowledge(k.out, segments);
  const raw = ((k.out as { topics?: { lines?: unknown[] }[] }).topics ?? []).reduce((n, t) => n + (t.lines?.length ?? 0), 0);
  const kept = topics.reduce((n, t) => n + t.lines.length, 0);
  let usd = usdOf(k);
  md.push(`## ${name} — ${title ?? "(제목 없음)"} · 구간 ${segments.length}`, "", `지식: 주제 ${topics.length} · 줄 ${kept}(모델 ${raw}) · ${won(usdOf(k))}원 · 입력 ${k.inTok} · 출력 ${k.outTok} 토큰`, "");
  topics.forEach((t, ti) => {
    md.push(`### ${ti + 1}. ${t.title}`);
    t.lines.forEach((l, li) => md.push(`- K${ti + 1}.${li + 1} ${l.text}  \n  ↳ [${l.segments.join(",")}] ${l.quote}`));
    md.push("");
  });

  let tasks = null;
  if (withTasks) {
    const x = await ask(SYSTEM_PROMPT, buildExtractInput({ recordKind: "meeting", occurredAt: at, places, attendees: [], vocab, segments, myNames }), OUTPUT_SCHEMA, "record_extraction");
    usd += usdOf(x);
    const out = x.out as { decisions?: { text: string; segments: number[] }[]; open_questions?: { text: string; segments: number[] }[]; actions?: Record<string, unknown>[] };
    tasks = (out.actions ?? []).map((a) => {
      const segs = ((a.segments as number[]) ?? []).filter((n) => n >= 0 && n < segments.length);
      const owner = resolveOwner(a, "meeting", segs.map((n) => segments[n]), myNames);
      return { title: a.title, owner: owner.owner_kind === "other" ? `other:${owner.assignee}` : owner.owner_kind, due: a.due_kind === "none" ? "" : `${a.due_kind} ${a.due_date ?? a.due_text ?? ""}`, segments: segs };
    });
    md.push(`할 일·결정(prompt-v6, ${won(usdOf(x))}원)`, "");
    for (const d of out.decisions ?? []) md.push(`- 결정 [${d.segments.join(",")}] ${d.text}`);
    for (const d of out.open_questions ?? []) md.push(`- 미결 [${d.segments.join(",")}] ${d.text}`);
    for (const t of tasks) md.push(`- 할 일 [${t.segments.join(",")}] (${t.owner}${t.due ? " · " + t.due : ""}) ${t.title}`);
    md.push("");
    results.push({ name, title, segments: segments.length, topics, extraction: out, tasks, usd });
  } else results.push({ name, title, segments: segments.length, topics, usd });
  total += usd;
  console.log(`${name}: 주제 ${topics.length} · 줄 ${kept}(모델 ${raw})${tasks ? ` · 할 일 ${tasks.length}` : ""} · ${won(usd)}원`);
}
md.push(`합계 ${won(total)}원`);
Deno.mkdirSync(new URL("runs/", DIR), { recursive: true });
const stamp = new Date().toISOString().replace(/[:.]/g, "-");
const base = `runs/${model}-${KNOWLEDGE_PROMPT_VERSION}${withTasks ? "-tasks" : ""}-${stamp}`;
Deno.writeTextFileSync(new URL(`${base}.json`, DIR), JSON.stringify({ model, prompt: KNOWLEDGE_PROMPT_VERSION, total, results }, null, 1));
Deno.writeTextFileSync(new URL(`${base}.md`, DIR), md.join("\n"));
console.log(`합계 ${won(total)}원 · 결과 ${decodeURIComponent(new URL(`${base}.md`, DIR).pathname)}`);
