// Claude MCP 커넥터 규칙(FR-21, DEC-116·DEC-120, Design §4.8). 함수 `mcp`가 쓰고, 서버를 부르지 않는 것만 여기 둔다(시험하려고).
// 칸·묶음 규칙은 웹 rules/tasks.ts·quickParse.ts와 같게 맞춘다(빠른 입력·오늘 탭과 같은 결과).

export const TOOL_NAMES = ["list_places", "add_task", "today_tasks", "find_tasks"] as const;
export type ToolName = typeof TOOL_NAMES[number];

export const MAX_TITLE = 200;
export const MAX_SUBTASKS = 20;
/** 찾기 결과 한 번에 보여 줄 줄 수(넘치면 '외 N개') */
export const FIND_LIMIT = 30;
export const UNSORTED = "정리 안 됨";

export interface Place {
  type: "PROJECT" | "AREA";
  id: string;
  name: string;
}

export interface TaskRow {
  id: string;
  title: string;
  status: string;
  priority: number | null;
  owner_kind: string;
  assignee: string | null;
  due_date: string | null;
  due_time: string | null;
  due_ambiguous: boolean;
  due_text: string | null;
  done_at: string | null;
  held_at: string | null;
  parent_id: string | null;
  parent?: { title: string } | null;
  project: { name: string; archived_at: string | null } | null;
  area: { name: string; archived_at: string | null } | null;
}

const byName = new Intl.Collator("ko").compare;

/** 보관 안 된 프로젝트 먼저, 그다음 반복실행(각각 이름순) — 웹 loadPlaces와 같음 */
export function sortPlaces(places: Place[]): Place[] {
  const of = (t: Place["type"]) => places.filter((p) => p.type === t).sort((a, b) => byName(a.name, b.name));
  return [...of("PROJECT"), ...of("AREA")];
}

export function placesText(places: Place[]): string {
  const projects = places.filter((p) => p.type === "PROJECT").map((p) => p.name);
  const areas = places.filter((p) => p.type === "AREA").map((p) => p.name);
  return [
    projects.length ? `프로젝트 ${projects.length}개: ${projects.join(" · ")}` : "프로젝트 없음",
    areas.length ? `반복실행 ${areas.length}개: ${areas.join(" · ")}` : "반복실행 없음",
    `곳을 말하지 않으면 '${UNSORTED}'에 넣어요.`,
  ].join("\n");
}

// ── 곳 찾기(DEC-120): 똑같은 이름 → 이름에 들어간 것이 하나면 그곳. 여럿·없음이면 넣지 않고 되묻게 ──

export type PlaceMatch =
  | { kind: "found"; place: Place }
  | { kind: "ambiguous"; names: string[] }
  | { kind: "none" };

const squash = (s: string) => s.toLowerCase().replace(/\s+/g, "");

export function matchPlace(places: Place[], asked: string): PlaceMatch {
  const want = asked.trim();
  const exact = places.filter((p) => p.name.trim() === want);
  if (exact.length === 1) return { kind: "found", place: exact[0] };
  if (exact.length > 1) return { kind: "ambiguous", names: exact.map(placeLabel) };
  const key = squash(want);
  if (!key) return { kind: "none" };
  const partial = places.filter((p) => squash(p.name).includes(key));
  if (partial.length === 1) return { kind: "found", place: partial[0] };
  if (partial.length > 1) return { kind: "ambiguous", names: partial.map(placeLabel) };
  return { kind: "none" };
}

const placeLabel = (p: Place) => `${p.name}(${p.type === "PROJECT" ? "프로젝트" : "반복실행"})`;

export function placeMissText(asked: string, m: PlaceMatch): string {
  if (m.kind === "ambiguous") return `'${asked}'에 맞는 곳이 여럿이에요: ${m.names.join(" · ")}. 어느 곳인지 정해서 다시 넣어 주세요. 할 일은 넣지 않았어요.`;
  return `'${asked}'라는 프로젝트·반복실행을 못 찾았어요. list_places로 이름을 확인해 주세요. 할 일은 넣지 않았어요.`;
}

// ── 할 일 넣기 칸 검사 ──

export interface AddTaskInput {
  title: string;
  due_date?: string;
  due_time?: string;
  due_text?: string;
  place?: string;
  person?: string;
  priority?: number;
  subtasks?: string[];
}

export type Checked =
  | { ok: true; fields: Record<string, unknown>; subtasks: string[] }
  | { ok: false; message: string };

const DATE = /^\d{4}-\d{2}-\d{2}$/;
const TIME = /^([01]\d|2[0-3]):[0-5]\d$/;

function realDate(d: string): boolean {
  if (!DATE.test(d)) return false;
  const t = new Date(`${d}T00:00:00Z`);
  return !Number.isNaN(t.getTime()) && t.toISOString().slice(0, 10) === d;
}

/** 칸을 검사해 새 할 일 행으로(웹 quickToEdit + newTaskFields와 같음). 곳은 부르는 쪽이 찾아서 넣는다 */
export function checkAddTask(input: AddTaskInput): Checked {
  const title = input.title?.trim() ?? "";
  if (!title) return { ok: false, message: "할 일 제목이 비었어요." };
  if (title.length > MAX_TITLE) return { ok: false, message: `할 일 제목은 ${MAX_TITLE}자까지예요(지금 ${title.length}자).` };

  const dueDate = input.due_date?.trim() || null;
  const dueTime = input.due_time?.trim() || null;
  const dueText = input.due_text?.trim() || null;
  if (dueDate && !realDate(dueDate)) return { ok: false, message: `기한 날짜는 YYYY-MM-DD로 주세요(받은 값 '${dueDate}').` };
  if (dueTime && !TIME.test(dueTime)) return { ok: false, message: `기한 시각은 24시간 HH:MM으로 주세요(받은 값 '${dueTime}').` };
  if (dueTime && !dueDate) return { ok: false, message: "기한 시각은 날짜와 같이 주세요." };
  if (dueText && dueDate) return { ok: false, message: "기한은 날짜(due_date)와 모호한 말(due_text) 중 하나만 주세요." };

  const priority = input.priority ?? 2;
  if (![1, 2, 3].includes(priority)) return { ok: false, message: "우선순위는 1(높음)·2(보통)·3(낮음) 중 하나예요." };

  const person = input.person?.trim() || null;
  if (person && person.length > MAX_TITLE) return { ok: false, message: "담당자 이름이 너무 길어요." };

  const subtasks = (input.subtasks ?? []).map((s) => s.trim()).filter((s) => s.length > 0);
  if (subtasks.length > MAX_SUBTASKS) return { ok: false, message: `하위 할 일은 한 번에 ${MAX_SUBTASKS}개까지예요.` };
  const longSub = subtasks.find((s) => s.length > MAX_TITLE);
  if (longSub) return { ok: false, message: `하위 할 일 제목은 ${MAX_TITLE}자까지예요.` };

  const fields: Record<string, unknown> = { title, owner_kind: person ? "other" : "me", priority };
  if (person) fields.assignee = person;
  if (dueDate) fields.due_date = dueDate;
  // 시각이 있는 기한은 서울 시각으로 저장(웹 quickToEdit와 같음)
  if (dueDate && dueTime) fields.due_time = `${dueDate}T${dueTime}:00+09:00`;
  if (dueText) {
    fields.due_ambiguous = true;
    fields.due_text = dueText;
  }
  return { ok: true, fields, subtasks };
}

// ── 날짜·시각(서울) ──

const SEOUL_PARTS = new Intl.DateTimeFormat("en-CA", {
  timeZone: "Asia/Seoul",
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
  hourCycle: "h23",
});

function seoulParts(iso: string | Date): { date: string; hour: number; minute: number } | null {
  const d = typeof iso === "string" ? new Date(iso) : iso;
  if (Number.isNaN(d.getTime())) return null;
  const p = Object.fromEntries(SEOUL_PARTS.formatToParts(d).map((x) => [x.type, x.value]));
  return { date: `${p.year}-${p.month}-${p.day}`, hour: Number(p.hour), minute: Number(p.minute) };
}

export const seoulToday = (now: Date): string => seoulParts(now)!.date;

export function addDays(date: string, n: number): string {
  const t = new Date(`${date}T00:00:00Z`);
  t.setUTCDate(t.getUTCDate() + n);
  return t.toISOString().slice(0, 10);
}

/** 기한 날짜: 날짜만 있으면 그대로, 시각 있는 기한이면 서울 날짜 */
export function dueDay(t: Pick<TaskRow, "due_date" | "due_time">): string | null {
  if (t.due_date) return t.due_date;
  return t.due_time ? seoulParts(t.due_time)?.date ?? null : null;
}

/** '오후 3:00'(앱·웹 표기) */
export function clockText(iso: string): string | null {
  const p = seoulParts(iso);
  if (!p) return null;
  const h12 = p.hour % 12 === 0 ? 12 : p.hour % 12;
  return `${p.hour < 12 ? "오전" : "오후"} ${h12}:${String(p.minute).padStart(2, "0")}`;
}

const WEEKDAY = ["일", "월", "화", "수", "목", "금", "토"];

/** '12/9(화)' */
export function mdText(date: string): string {
  const d = new Date(`${date}T00:00:00Z`);
  return `${d.getUTCMonth() + 1}/${d.getUTCDate()}(${WEEKDAY[d.getUTCDay()]})`;
}

/** '오늘'·'내일'·'어제'·'12/9(화)' */
export function dayText(date: string, today: string): string {
  if (date === today) return "오늘";
  if (date === addDays(today, 1)) return "내일";
  if (date === addDays(today, -1)) return "어제";
  return mdText(date);
}

/** 기한 글: '내일 오후 3:00' · '12/9(화)' · "'다음 주'" · null(기한 없음) */
export function dueText(t: Pick<TaskRow, "due_date" | "due_time" | "due_ambiguous" | "due_text">, today: string): string | null {
  const day = dueDay(t);
  if (day) {
    const clock = t.due_time ? clockText(t.due_time) : null;
    return clock ? `${dayText(day, today)} ${clock}` : dayText(day, today);
  }
  if (t.due_ambiguous && t.due_text) return `'${t.due_text}'`;
  return null;
}

// ── 오늘 할 일(웹 groupToday·TodayScreen todayPool과 같음, 순서는 앱 기본 '우선순위순') ──

const FAR = "9999-12-31";
const timeKey = (t: TaskRow) => (t.due_time ? new Date(t.due_time).getTime() : Number.MAX_SAFE_INTEGER);
const cmp = <T>(a: T, b: T) => (a < b ? -1 : a > b ? 1 : 0);

export function byPriority(a: TaskRow, b: TaskRow): number {
  const keys: ((t: TaskRow) => number | string)[] = [(t) => t.priority ?? 2, (t) => dueDay(t) ?? FAR, timeKey, (t) => t.title];
  for (const k of keys) {
    const c = cmp(k(a), k(b));
    if (c !== 0) return c;
  }
  return 0;
}

const archived = (t: TaskRow) => Boolean(t.project?.archived_at || t.area?.archived_at);
const isDone = (t: TaskRow) => t.status === "done";

export interface TodayGroups {
  late: TaskRow[];
  todays: TaskRow[];
  follow: TaskRow[];
  doneToday: number;
}

export function groupToday(rows: TaskRow[], today: string): TodayGroups {
  const pool = rows.filter((t) => !archived(t));
  const due = pool.filter((t) => {
    const d = dueDay(t);
    return !isDone(t) && d !== null && d <= today;
  });
  const mine = due.filter((t) => t.owner_kind !== "other");
  const late = (t: TaskRow) => (dueDay(t) ?? FAR) < today;
  return {
    late: mine.filter(late).sort(byPriority),
    todays: mine.filter((t) => !late(t)).sort(byPriority),
    follow: due.filter((t) => t.owner_kind === "other").sort(byPriority),
    doneToday: pool.filter((t) => isDone(t) && t.done_at !== null && seoulParts(t.done_at)?.date === today).length,
  };
}

const placeName = (t: TaskRow) => t.project?.name ?? t.area?.name ?? null;

/** '- 상위 › 제목 · 기한 · 곳 · 팔로업 ○○ · 완료' */
export function taskLine(t: TaskRow, today: string, opts: { place?: boolean } = {}): string {
  const head = t.parent?.title ? `${t.parent.title} › ${t.title}` : t.title;
  const bits = [head];
  const due = dueText(t, today);
  if (due) bits.push(due);
  if (opts.place !== false) bits.push(placeName(t) ?? UNSORTED);
  if (t.owner_kind === "other") bits.push(t.assignee ? `팔로업 ${t.assignee}` : "팔로업");
  if (t.priority === 1) bits.push("높음");
  if (isDone(t)) bits.push("완료");
  else if (t.held_at) bits.push("회의 때 다시(보류)");
  return `- ${bits.join(" · ")}`;
}

export function todayText(g: TodayGroups, today: string): string {
  const out: string[] = [`오늘 ${mdText(today)}`];
  const section = (name: string, rows: TaskRow[]) => {
    if (rows.length === 0) return;
    out.push("", `${name} ${rows.length}개`, ...rows.map((t) => taskLine(t, today)));
  };
  section("지연", g.late);
  section("오늘 마감", g.todays);
  section("챙길 팔로업", g.follow);
  if (g.late.length + g.todays.length + g.follow.length === 0) out.push("오늘 마감인 할 일이 없어요.");
  if (g.doneToday > 0) out.push("", `오늘 끝낸 할 일 ${g.doneToday}개`);
  return out.join("\n");
}

// ── 찾기 ──

export function findText(rows: TaskRow[], today: string, total: number, what: string): string {
  if (rows.length === 0) return `${what}에 맞는 할 일이 없어요.`;
  const lines = [`${what} — ${total}개`, ...rows.map((t) => taskLine(t, today))];
  if (total > rows.length) lines.push(`외 ${total - rows.length}개 — 더 좁혀 주세요.`);
  return lines.join("\n");
}

/** 곳의 할 일 순서: 기한 날짜 → 시각 → 우선순위 → 제목(기한 없으면 뒤) */
export function byDue(a: TaskRow, b: TaskRow): number {
  const keys: ((t: TaskRow) => number | string)[] = [(t) => dueDay(t) ?? FAR, timeKey, (t) => t.priority ?? 2, (t) => t.title];
  for (const k of keys) {
    const c = cmp(k(a), k(b));
    if (c !== 0) return c;
  }
  return 0;
}

// ── 넣은 뒤 글 ──

export function addedText(input: { fields: Record<string, unknown>; place: Place | null; subtasksAdded: number; subtasksFailed: number }, today: string): string {
  const f = input.fields;
  const bits = ["추가했어요", input.place?.name ?? UNSORTED];
  const due = dueText({
    due_date: (f.due_date as string) ?? null,
    due_time: (f.due_time as string) ?? null,
    due_ambiguous: Boolean(f.due_ambiguous),
    due_text: (f.due_text as string) ?? null,
  }, today);
  if (due) bits.push(due);
  if (f.owner_kind === "other") bits.push(`팔로업 ${f.assignee}`);
  if (f.priority === 1) bits.push("높음");
  else if (f.priority === 3) bits.push("낮음");
  if (input.subtasksAdded > 0) bits.push(`하위 ${input.subtasksAdded}개`);
  let text = bits.join(" · ");
  if (!input.place) text += `\n곳을 말하지 않아 '${UNSORTED}'에 넣었어요. 앱에서 옮길 수 있어요.`;
  if (input.subtasksFailed > 0) text += `\n하위 ${input.subtasksFailed}개는 넣지 못했어요. 상위 할 일은 들어갔어요.`;
  return text;
}

/** 서버 오류 → Claude에게 돌려줄 사용자 문구와 기록용 코드(제목·내용은 담지 않음) */
export function serverErrorOf(message: string): { code: string; text: string } {
  if (message.includes("WB409")) return { code: "archived_place", text: "보관된 프로젝트·반복실행이라 넣지 못했어요." };
  if (message.includes("row-level security") || message.includes("permission denied")) return { code: "forbidden", text: "권한이 없어 처리하지 못했어요." };
  return { code: "server_error", text: "WorkBrain 서버에서 처리하지 못했어요. 잠시 뒤 다시 해 주세요." };
}

// ── 열쇠 ──

/** JWT 가운데 부분(서명은 getUser로 서버가 이미 확인한 뒤에만 읽는다) */
export function jwtClaims(token: string): Record<string, unknown> | null {
  const part = token.split(".")[1];
  if (!part) return null;
  try {
    const b64 = part.replace(/-/g, "+").replace(/_/g, "/").padEnd(Math.ceil(part.length / 4) * 4, "=");
    const json = new TextDecoder().decode(Uint8Array.from(atob(b64), (c) => c.charCodeAt(0)));
    const v = JSON.parse(json);
    return typeof v === "object" && v !== null ? v as Record<string, unknown> : null;
  } catch {
    return null;
  }
}

export function bearerOf(header: string | null): string | null {
  const m = header?.match(/^Bearer\s+(\S+)$/i);
  return m ? m[1] : null;
}

/** 보호 자원 안내(RFC 9728). resource는 사용자가 Claude에 넣은 주소와 글자까지 같아야 한다 */
export function protectedResource(supabaseUrl: string): { resource: string; authorization_servers: string[]; bearer_methods_supported: string[] } {
  const base = supabaseUrl.replace(/\/$/, "");
  return { resource: `${base}/functions/v1/mcp`, authorization_servers: [`${base}/auth/v1`], bearer_methods_supported: ["header"] };
}

export function challengeHeader(supabaseUrl: string): string {
  const base = supabaseUrl.replace(/\/$/, "");
  return `Bearer resource_metadata="${base}/functions/v1/mcp/.well-known/oauth-protected-resource"`;
}
