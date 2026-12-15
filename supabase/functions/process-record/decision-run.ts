// 프로젝트 결정·미결 이어 돌리기(FR-18 1단계, DEC-125, Design §3.25). 확정 연결한 회의 중 이 프로젝트 목록과 아직 비교하지 않은 것을
// 회의 시각 순으로 하나씩 비교하며 메모리 목록에 쌓고(모두 승인했다고 침), 끝 목록에서 검토함 제안을 만든다.
// 회의가 하나면 그 회의의 제안(origin analysis), 여럿이면 프로젝트마다 '지난 회의 정리' 묶음(origin catchup, 이력 포함).
// 비교할 회의는 decision_source에 먼저 넣어 잡는다 — 같은 회의를 두 번 비교하지 않고, 겹친 호출이 같은 회의를 함께 잡지 않게.
// AI가 실패하거나 예산 대기선이면 잡은 것을 풀고 제안을 하나도 넣지 않는다(다음에 처음부터).
import type { SupabaseClient } from "jsr:@supabase/supabase-js@2";
import { addCost, LLM_MODEL, llmUsd, overBudget } from "../_shared/ai-cost.ts";
import { openAiError } from "./ai-error.ts";
import {
  activeLines, applyProposals, buildDecisionsInput, cleanDecisions, DECISIONS_PROMPT, DECISIONS_PROMPT_VERSION, DECISIONS_SCHEMA,
  finalProposals, isPastMeeting, type Line, type MeetingItem, meetingItems, proposalJson, withMissing,
} from "./decisions.ts";

const OPENAI_KEY = Deno.env.get("OPENAI_API_KEY");
const MEETINGS_PER_RUN = 8;      // 한 프로젝트를 한 번 부를 때 비교하는 회의 수(함수 실행 시간 안, 회의 하나 약 3~5초)
const PROJECTS_PER_SWEEP = 3;    // 앱을 열 때 한 번에 정리하는 프로젝트 수(동시에)
const SAFE_MS = 15_000;          // 남은 시간이 이보다 적으면 다음 회의를 부르지 않고 다음 호출로 넘긴다
const CALL_TIMEOUT_MS = 40_000;  // 한 회의 비교 호출이 이보다 길면 실패로 보고 잡은 것을 푼다
const SOURCE_TITLE_MAX = 100;    // change_proposal_source_title_check
const KIND_LABEL: Record<string, string> = { meeting: "회의", call: "통화", memo: "메모", work: "업무 대화" };

export type DecisionRun = { state: string; made: number; left: number };
/** 비교 안 한 회의 하나(무거운 회의록 글은 고른 뒤에 읽는다) */
type Candidate = { recordId: string; mvId: string; tv: string; at: string };
type Meeting = Candidate & { title: string; kind: string; segments: { text: string }[]; items: MeetingItem[] };

/**
 * 비교 안 한 회의: 확정 연결 · 보관 안 한 프로젝트와 기록 · 최신 회의록 버전이 있음 − decision_source.
 * 프로젝트 id → 회의 시각 순 후보. projectId를 주면 그 프로젝트만
 */
async function uncompared(db: SupabaseClient, uid: string, projectId: string | null): Promise<Map<string, Candidate[]>> {
  let links = db.from("source_project_link").select("project_id,source_record_id").eq("owner_id", uid).eq("status", "confirmed");
  let done = db.from("decision_source").select("project_id,source_record_id").eq("owner_id", uid);
  let projects = db.from("project").select("id").eq("owner_id", uid).is("archived_at", null);
  if (projectId) {
    links = links.eq("project_id", projectId);
    done = done.eq("project_id", projectId);
    projects = projects.eq("id", projectId);
  }
  const [l, d, p] = await Promise.all([links, done, projects]);
  const readErr = l.error ?? d.error ?? p.error;
  if (readErr) throw new Error("결정 비교 대상 읽기 실패: " + readErr.message);
  const live = new Set((p.data ?? []).map((x) => x.id as string));
  const seen = new Set((d.data ?? []).map((x) => `${x.project_id}:${x.source_record_id}`));
  const pairs = new Map<string, { project: string; record: string }>();
  for (const x of l.data ?? []) {
    const key = `${x.project_id}:${x.source_record_id}`;
    if (live.has(x.project_id) && !seen.has(key)) pairs.set(key, { project: x.project_id, record: x.source_record_id });
  }
  if (!pairs.size) return new Map();

  const recordIds = [...new Set([...pairs.values()].map((x) => x.record))];
  const [recs, tvs] = await Promise.all([
    db.from("source_record").select("id,occurred_at,ingested_at").eq("owner_id", uid).is("archived_at", null).in("id", recordIds),
    db.from("transcript_version").select("id,source_record_id").eq("owner_id", uid).in("source_record_id", recordIds),
  ]);
  if (recs.error || tvs.error) throw new Error("결정 비교 대상 읽기 실패: " + (recs.error ?? tvs.error)!.message);
  const recordOfTv = new Map((tvs.data ?? []).map((t) => [t.id as string, t.source_record_id as string]));
  const mvs = recordOfTv.size
    ? await db.from("meeting_version").select("id,transcript_version_id,created_at").eq("owner_id", uid).is("superseded_at", null)
      .in("transcript_version_id", [...recordOfTv.keys()]).order("created_at", { ascending: false })
    : { data: [], error: null };
  if (mvs.error) throw new Error("결정 비교 대상 읽기 실패: " + mvs.error.message);
  // 기록마다 최신 회의록(아직 회의록이 없으면 잡지 않는다 — 정리가 끝난 뒤 다시)
  const minutes = new Map<string, { mvId: string; tv: string }>();
  for (const m of mvs.data ?? []) {
    const rid = recordOfTv.get(m.transcript_version_id);
    if (rid && !minutes.has(rid)) minutes.set(rid, { mvId: m.id, tv: m.transcript_version_id });
  }
  const atOf = new Map((recs.data ?? []).map((r) => [r.id as string, (r.occurred_at ?? r.ingested_at) as string]));

  const out = new Map<string, Candidate[]>();
  for (const { project, record } of pairs.values()) {
    const mv = minutes.get(record), at = atOf.get(record);
    if (!mv || !at) continue;
    out.set(project, [...(out.get(project) ?? []), { recordId: record, mvId: mv.mvId, tv: mv.tv, at }]);
  }
  for (const list of out.values()) list.sort((a, b) => a.at.localeCompare(b.at));
  return out;
}

/** 고른 회의의 제목·종류·회의록 항목(결정 후보·미결)·근거 구간 */
async function loadMeetings(db: SupabaseClient, uid: string, cands: Candidate[]): Promise<Meeting[]> {
  const [recs, mvs, tvs] = await Promise.all([
    db.from("source_record").select("id,title,record_kind").eq("owner_id", uid).in("id", cands.map((c) => c.recordId)),
    db.from("meeting_version").select("id,fields").eq("owner_id", uid).in("id", cands.map((c) => c.mvId)),
    db.from("transcript_version").select("id,segments").eq("owner_id", uid).in("id", cands.map((c) => c.tv)),
  ]);
  if (recs.error || mvs.error || tvs.error) throw new Error("회의록 읽기 실패: " + (recs.error ?? mvs.error ?? tvs.error)!.message);
  const rec = new Map((recs.data ?? []).map((r) => [r.id as string, r]));
  const fields = new Map((mvs.data ?? []).map((m) => [m.id as string, (m.fields ?? {}) as Record<string, unknown>]));
  const segs = new Map((tvs.data ?? []).map((t) => [t.id as string, (Array.isArray(t.segments) ? t.segments : []) as { text: string }[]]));
  return cands.map((c) => {
    const f = fields.get(c.mvId) ?? {};
    const segments = segs.get(c.tv) ?? [];
    const raw = (kind: "decision" | "open", list: unknown) => (Array.isArray(list) ? list : []).map((x: { text?: unknown; segments?: unknown }) => {
      const idx = (Array.isArray(x.segments) ? x.segments : []).filter((i): i is number => Number.isInteger(i) && i >= 0);
      return { kind, text: String(x.text ?? ""), idx, quotes: idx.map((i) => segments[i]?.text ?? "").filter((t) => t.trim()) };
    });
    const r = rec.get(c.recordId);
    return {
      ...c, title: (r?.title as string | null) ?? "제목 없음", kind: KIND_LABEL[r?.record_kind as string] ?? "회의", segments,
      items: meetingItems([...raw("decision", f.decisions), ...raw("open", f.open_questions)]),
    };
  });
}

/** 이 프로젝트의 지금 목록 = 서버의 지금 줄 + 검토 대기 결정 제안(대상은 못 됨), 회의 시각 순 */
async function loadList(db: SupabaseClient, uid: string, projectId: string): Promise<Line[]> {
  const [rows, props] = await Promise.all([
    db.from("project_decision").select("id,kind,body,meeting_title,decided_at,version")
      .eq("owner_id", uid).eq("project_id", projectId).eq("status", "active"),
    db.from("change_proposal").select("id,after_json,created_at")
      .eq("owner_id", uid).eq("target_type", "decision").eq("target_id", projectId).eq("status", "pending"),
  ]);
  if (rows.error || props.error) throw new Error("결정 목록 읽기 실패: " + (rows.error ?? props.error)!.message);
  const base = { status: "active" as const, prev: null, recordId: null, evidence: null, reason: "" };
  const lines: Line[] = [
    ...(rows.data ?? []).map((r): Line => ({
      ...base, id: r.id, kind: r.kind, text: r.body, at: r.decided_at, meeting: r.meeting_title ?? "", origin: "db", version: r.version,
    })),
    ...(props.data ?? []).map((p): Line => {
      const a = (p.after_json ?? {}) as Record<string, unknown>;
      return {
        ...base, id: `pending:${p.id}`, kind: a.kind === "new_open" ? "open" : "decision", text: String(a.body ?? ""),
        at: String(a.record_at ?? p.created_at), meeting: String(a.record_title ?? ""), origin: "pending", version: 0, locked: true,
      };
    }),
  ];
  return lines.filter((x) => x.text.trim()).sort((a, b) => a.at.localeCompare(b.at));
}

/** 회의 하나를 지금 목록과 비교한다. 실패해도 실행은 남긴다(비용·원인 추적) */
async function askDecisions(db: SupabaseClient, uid: string, cycle: string, tv: string, input: string): Promise<{ parsed: unknown; runId: string }> {
  let parsed: unknown = null, usage = { input_tokens: 0, output_tokens: 0 }, requestId: string | null = null, status = "failed";
  let callError: unknown = null;
  try {
    const r = await fetch("https://api.openai.com/v1/responses", {
      method: "POST",
      headers: { "content-type": "application/json", Authorization: `Bearer ${OPENAI_KEY}` },
      body: JSON.stringify({
        model: LLM_MODEL, instructions: DECISIONS_PROMPT, input,
        text: { format: { type: "json_schema", name: "project_decisions", schema: DECISIONS_SCHEMA, strict: true } },
      }),
      signal: AbortSignal.timeout(CALL_TIMEOUT_MS),
    });
    const d = await r.json();
    if (!r.ok) throw openAiError("결정 비교 실패", r.status, d);
    usage = { input_tokens: d.usage?.input_tokens ?? 0, output_tokens: d.usage?.output_tokens ?? 0 };
    requestId = d.id ?? null;
    await addCost(db, uid, cycle, llmUsd(usage));
    const raw = d.output_text ?? d.output?.flatMap((o: { content?: unknown[] }) => o.content ?? [])
      .find((c: { type?: string }) => c.type === "output_text")?.text;
    parsed = JSON.parse(raw);
    status = "done";
  } catch (e) {
    callError = e;
  }
  const { data: saved } = await db.from("analysis_run").insert({
    owner_id: uid, input_transcript_version_id: tv, model_id: LLM_MODEL, prompt_version: DECISIONS_PROMPT_VERSION,
    config_hash: `${LLM_MODEL}:${DECISIONS_PROMPT_VERSION}`, status, provider_request_id: requestId, usage,
  }).select("id").single();
  if (callError) throw callError;
  if (!saved) throw new Error("결정 비교 실행 저장 실패");
  return { parsed, runId: saved.id };
}

/**
 * 한 프로젝트의 비교 안 한 회의를 이어 돌린다(한 번에 회의 8개까지, 남으면 left). 부르는 쪽이 키·예산을 먼저 확인한다.
 * cands를 주면(앱을 열 때 정리) 다시 찾지 않는다
 */
export async function catchUpDecisions(
  db: SupabaseClient, uid: string, projectId: string, cycle: string, deadline: number, cands?: Candidate[],
): Promise<DecisionRun> {
  const { data: project } = await db.from("project").select("name,archived_at").eq("id", projectId).eq("owner_id", uid).maybeSingle();
  if (!project || project.archived_at) return { state: "NO_PROJECT", made: 0, left: 0 };
  const all = cands ?? (await uncompared(db, uid, projectId)).get(projectId) ?? [];
  if (!all.length) return { state: "NONE", made: 0, left: 0 };

  // 잡기: 다른 호출이 먼저 잡은 회의는 빠진다
  const { data: claimedRows, error: claimErr } = await db.from("decision_source").upsert(
    all.slice(0, MEETINGS_PER_RUN).map((c) => ({ project_id: projectId, source_record_id: c.recordId, owner_id: uid })),
    { onConflict: "project_id,source_record_id", ignoreDuplicates: true },
  ).select("source_record_id");
  if (claimErr) throw new Error("결정 비교 잡기 실패: " + claimErr.message);
  const claimedIds = new Set((claimedRows ?? []).map((r) => r.source_record_id as string));
  const picked = all.slice(0, MEETINGS_PER_RUN).filter((c) => claimedIds.has(c.recordId));
  const left = all.length - Math.min(all.length, MEETINGS_PER_RUN);
  if (!picked.length) return { state: "NONE", made: 0, left };
  let held = picked.map((c) => c.recordId);
  const release = async (ids: string[]) => {
    if (!ids.length) return;
    const { error } = await db.from("decision_source").delete().eq("owner_id", uid).eq("project_id", projectId).in("source_record_id", ids);
    if (error) console.error("decision release failed", error.message);
  };

  try {
    const meetings = await loadMeetings(db, uid, picked);
    const lines = await loadList(db, uid, projectId);
    const runs = new Map<string, string>();
    let seq = 0, compared = 0, deferred = 0;
    for (let i = 0; i < meetings.length; i++) {
      const m = meetings[i];
      if (!m.items.length) continue;   // 회의록 항목이 없는 회의는 잡기만 한다
      if (deadline - Date.now() < SAFE_MS) {
        // 시간이 모자라면 남은 회의는 풀어 다음 호출로(앞의 회의까지의 제안은 넣는다 — 다음 호출이 대기 제안으로 이어 본다)
        const rest = meetings.slice(i).map((x) => x.recordId);
        await release(rest);
        held = held.filter((id) => !rest.includes(id));
        deferred = rest.length;
        meetings.length = i;
        break;
      }
      if (await overBudget(db, uid, cycle)) {
        await release(held);
        return { state: "BUDGET_WAIT", made: 0, left: all.length };
      }
      const list = activeLines(lines);
      const past = isPastMeeting(m.at, list);
      const input = buildDecisionsInput(project.name, list, { title: m.title, at: m.at, kind: m.kind, past }, m.items);
      const { parsed, runId } = await askDecisions(db, uid, cycle, m.tv, input);
      runs.set(m.recordId, runId);
      compared++;
      const clean = cleanDecisions(parsed as Parameters<typeof cleanDecisions>[0], list, m.items, past);
      applyProposals(lines, withMissing(clean, m.items), m.items, m, m.segments, () => `new:${++seq}`);
    }

    const catchup = compared > 1;
    const rows = finalProposals(lines).map((f) => {
      const j = proposalJson(f, compared);
      return {
        proposal: {
          id: crypto.randomUUID(), owner_id: uid, analysis_run_id: runs.get(f.line.recordId!), target_type: "decision", target_id: projectId,
          base_version: j.baseVersion, before_json: j.before, after_json: j.after, rationale: f.line.reason || "회의 결정·미결 비교",
          origin: catchup ? "catchup" : "analysis",
          source_title: catchup ? Array.from(project.name as string).slice(0, SOURCE_TITLE_MAX).join("") : null,
        },
        evidence: f.line.evidence,
      };
    });
    if (rows.length) {
      // id를 미리 정해 넣어 근거를 한 번에 잇는다(여러 줄 넣기의 돌려받는 순서에 기대지 않음)
      const { error } = await db.from("change_proposal").insert(rows.map((r) => r.proposal));
      if (error) throw new Error("결정 제안 저장 실패: " + error.message);
      const evidence = rows.filter((r) => r.evidence).map((r) => ({
        owner_id: uid, proposal_id: r.proposal.id, transcript_version_id: r.evidence!.tv, segment_ref: { idx: r.evidence!.idx }, quote: r.evidence!.quote,
      }));
      // 근거가 없으면 승인 때 격리된다(사용자는 버리면 됨). 제안은 이미 들어가 되돌리지 않는다
      const { error: evErr } = evidence.length ? await db.from("evidence_link").insert(evidence) : { error: null };
      if (evErr) console.error("decision evidence failed", evErr.message);
    }
    // 비교 표시에 실행·항목 수를 적는다(다시 비교하지 않는 근거 — 실패해도 잡은 표시는 남는다)
    await Promise.all(meetings.map((m) => db.from("decision_source").update({ analysis_run_id: runs.get(m.recordId) ?? null, items: m.items.length })
      .eq("owner_id", uid).eq("project_id", projectId).eq("source_record_id", m.recordId)));
    return { state: rows.length ? "PROPOSED" : "NO_CHANGE", made: rows.length, left: left + deferred };
  } catch (e) {
    await release(held);
    throw e;
  }
}

/** 앱을 열 때 부르는 결정 정리(Design §3.25 ②): 비교 안 한 회의가 있는 프로젝트를 3개까지 동시에. remaining이 0이 될 때까지 앱이 다시 부른다 */
export async function sweepDecisions(db: SupabaseClient, uid: string, deadline: number): Promise<{ made: number; done: number; failed: number; remaining: number; error?: string }> {
  const none = { made: 0, done: 0, failed: 0, remaining: 0 };
  if (!OPENAI_KEY) return { ...none, error: "AI 키가 아직 설정되지 않았어요" };
  const cycle = new Date().toISOString().slice(0, 7);
  if (await overBudget(db, uid, cycle)) return { ...none, error: "이번 달 AI 예산 대기선을 넘어 지금은 만들 수 없어요" };
  let todo: Map<string, Candidate[]>;
  try {
    todo = await uncompared(db, uid, null);
  } catch (e) {
    console.error("decision sweep failed", String(e));
    return { ...none, failed: 1, error: "결정·미결 정리를 하지 못했어요" };
  }
  const batch = [...todo.keys()].slice(0, PROJECTS_PER_SWEEP);
  const results = await Promise.allSettled(batch.map((p) => catchUpDecisions(db, uid, p, cycle, deadline, todo.get(p))));
  let made = 0, failed = 0, unfinished = 0;
  for (const r of results) {
    if (r.status === "rejected") { failed++; console.error("decision sweep failed", String(r.reason)); continue; }
    made += r.value.made;
    if (r.value.state === "BUDGET_WAIT") return { made, done: batch.length - failed, failed, remaining: 0, error: "이번 달 AI 예산 대기선을 넘어 지금은 만들 수 없어요" };
    if (r.value.left > 0) unfinished++;
  }
  // 실패한 프로젝트는 남은 수에 넣지 않는다(이번에 앱이 다시 불러도 같은 실패라 — 다음에 앱을 열 때 다시)
  return { made, done: batch.length - failed, failed, remaining: todo.size - batch.length + unfinished };
}
