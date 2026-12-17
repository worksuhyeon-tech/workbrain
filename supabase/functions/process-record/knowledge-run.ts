// 업무 메모 지식 정리(FR-35, DEC-126, Design §3.26). 뽑기 단계에서 할 일·결정 뽑기와 동시에 돌려 지식 줄을 검토 없이 바로 저장한다.
// 지시문·검증은 knowledge.ts(먼저 시험 eval/llm/run-knowledge.ts와 같은 것), 여기서는 부르기·저장만 한다.
import type { SupabaseClient } from "jsr:@supabase/supabase-js@2";
import { addCost, LLM_MODEL, llmUsd } from "../_shared/ai-cost.ts";
import { AiAccountError, openAiError } from "./ai-error.ts";
import { AFTER_EXTRACT_MS } from "./claude.ts";
import { buildKnowledgeInput, cleanKnowledge, KNOWLEDGE_PROMPT, KNOWLEDGE_PROMPT_VERSION, KNOWLEDGE_SCHEMA, type Segment } from "./knowledge.ts";

const OPENAI_KEY = Deno.env.get("OPENAI_API_KEY");
const RETRY_MIN_MS = 30_000;   // 첫 호출이 실패했을 때 남은 시간이 이보다 많아야 한 번 더 부른다
const DEFAULT_KEEP_YEARS = 3;  // 설정 retention_knowledge_years가 없을 때(DEC-61과 같음)

export type KnowledgeSource = {
  recordId: string; tvId: string; title: string | null; occurredAt: Date;
  segments: Segment[]; vocab: string[]; myNames: Set<string>;
};

/**
 * 이 전사 버전으로 지식 정리를 이미 마쳤는지(줄이 0개였어도 마친 것). 뽑기만 실패해 단계가 다시 돌 때
 * 지식 정리를 또 부르지 않게 한다. 지시문 판이 바뀌어도(knowledge-v2 → v3) 이미 마친 전사에 줄이 두 번 쌓이지 않게 판은 가리지 않는다
 */
async function alreadyDone(db: SupabaseClient, uid: string, tvId: string): Promise<boolean> {
  const { data } = await db.from("analysis_run").select("id").eq("owner_id", uid).eq("input_transcript_version_id", tvId)
    .like("prompt_version", "knowledge-%").eq("status", "done").limit(1);
  return (data ?? []).length > 0;
}

type Reply = { text: string; usage: { input_tokens: number; output_tokens: number }; requestId: string | null };

async function askKnowledge(input: string, timeoutMs: number): Promise<Reply> {
  const r = await fetch("https://api.openai.com/v1/responses", {
    method: "POST",
    headers: { "content-type": "application/json", Authorization: `Bearer ${OPENAI_KEY}` },
    body: JSON.stringify({
      model: LLM_MODEL, instructions: KNOWLEDGE_PROMPT, input,
      text: { format: { type: "json_schema", name: "work_knowledge", schema: KNOWLEDGE_SCHEMA, strict: true } },
    }),
    signal: AbortSignal.timeout(Math.max(timeoutMs, 1_000)),
  });
  const d = await r.json();
  if (!r.ok) throw openAiError("업무 지식 정리 실패", r.status, d);
  const usage = { input_tokens: d.usage?.input_tokens ?? 0, output_tokens: d.usage?.output_tokens ?? 0 };
  const raw = d.output_text ?? d.output?.flatMap((o: { content?: unknown[] }) => o.content ?? [])
    .find((c: { type?: string }) => c.type === "output_text")?.text;
  return { text: String(raw ?? ""), usage, requestId: d.id ?? null };
}

/**
 * 지식 정리 → 지식 줄 저장. 저장한 줄 수를 돌려준다(이미 마친 전사 버전이면 0, 부르지 않음).
 * 실패하면 한 번 더 부르고(시간이 남을 때, 키·크레딧 문제는 바로), 그래도 안 되면 던져 단계를 다시 돌게 한다
 */
export async function saveKnowledge(db: SupabaseClient, uid: string, cycle: string, src: KnowledgeSource, deadline: number): Promise<number> {
  if (await alreadyDone(db, uid, src.tvId)) return 0;
  const input = buildKnowledgeInput({
    title: src.title, occurredAt: src.occurredAt, vocab: src.vocab, segments: src.segments, myNames: src.myNames,
  });
  let asked: (Reply & { parsed: unknown }) | null = null;
  let lastError: unknown = null;
  for (let attempt = 0; attempt < 2 && !asked; attempt++) {
    const left = deadline - Date.now() - AFTER_EXTRACT_MS;
    if (attempt > 0 && left < RETRY_MIN_MS) break;
    try {
      const a = await askKnowledge(input, left);
      // 답을 못 읽어도 쓴 비용은 남긴다
      await addCost(db, uid, cycle, llmUsd(a.usage));
      asked = { ...a, parsed: JSON.parse(a.text) };
    } catch (e) {
      lastError = e;
      if (e instanceof AiAccountError) break;
      console.warn(JSON.stringify({ knowledge_retry: attempt, error: String((e as Error)?.name ?? e) }));
    }
  }
  if (!asked) throw lastError ?? new Error("업무 지식 정리 실패");

  const topics = cleanKnowledge(asked.parsed, src.segments);
  const { data: run, error: runErr } = await db.from("analysis_run").insert({
    owner_id: uid, input_transcript_version_id: src.tvId, model_id: LLM_MODEL, prompt_version: KNOWLEDGE_PROMPT_VERSION,
    config_hash: `${LLM_MODEL}:${KNOWLEDGE_PROMPT_VERSION}`, status: "done", provider_request_id: asked.requestId, usage: asked.usage,
  }).select("id").single();
  if (runErr || !run) throw new Error("지식 정리 실행 저장 실패");
  if (!topics.length) return 0;

  const { data: settings } = await db.from("settings").select("retention_knowledge_years").eq("user_id", uid).maybeSingle();
  const keep = new Date();
  keep.setFullYear(keep.getFullYear() + (settings?.retention_knowledge_years ?? DEFAULT_KEEP_YEARS));
  const rows = topics.flatMap((t, ti) => t.lines.map((l, li) => ({
    owner_id: uid, source_record_id: src.recordId, transcript_version_id: src.tvId, analysis_run_id: run.id,
    topic: t.title, topic_order: ti, line_order: li, body: l.text, quote: l.quote, segment_ref: { idx: l.segments },
    retention_expires_at: keep.toISOString(),
  })));
  // 한 번에 넣는다(한 문장이라 반쯤 들어가지 않음). 실패하면 실행을 실패로 바꿔 다음에 다시 정리하게 한다
  const { error } = await db.from("knowledge_line").insert(rows);
  if (error) {
    await db.from("analysis_run").update({ status: "failed" }).eq("id", run.id);
    throw new Error("업무 지식 저장 실패");
  }
  return rows.length;
}
