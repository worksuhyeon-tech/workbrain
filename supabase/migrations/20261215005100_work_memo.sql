-- 0051 업무 메모(FR-35 1단계, DEC-126·127, 2026-12-15 사용자 결정, Design v0.1.73 §3.26)
-- 회의가 아닌 업무 대화(개발자·업체·동료와 나눈 대화, 업무 통화)를 업무 지식 줄로 바로 쌓고 글자로 찾는다.
-- ① source_record: 기록 종류 work(화면 이름 '업무 메모'), 들어온 곳 claude(Claude 커넥터로 저장 — 음성·전사 없음).
-- ② knowledge_line: 지식 한 줄 = 행 하나. 앱 길은 처리 함수(서버 키)가, Claude 길은 ④가 넣는다. 검토 없이 바로 저장(DEC-126 ②).
--    근거 문장(quote)을 줄에 따로 남겨, 전사가 6개월 뒤 지워져도 3년 동안 근거가 보인다(DEC-126 ③·⑤).
-- ③ wb_edit_knowledge: 기록 상세 줄 서랍 [고치기]·[지우기]. 지운 줄은 남기지 않는다(결정 목록과 달리 이력이 필요 없음).
-- ④ wb_mcp_save_work_memo: Claude 연결 열쇠로만 업무 메모를 저장한다(0049와 같은 까닭 — 앱·웹 열쇠로 Claude 기록을 흉내 내지 못하게).
--    같은 날짜·같은 제목의 업무 메모가 이미 있으면 저장하지 않고 duplicate. 곳은 사용자가 말했거나 확인한 곳만(DEC-121) 기록 전체로 확정 연결.
-- ⑤ wb_search: 종류 knowledge(지식 줄 글·주제)·work(제목이 맞은 업무 메모 기록)를 더하고, record 갈래에서는 업무 메모 기록을 뺀다
--    (같은 내용이 두 번 나오지 않게). 돌려주는 칸은 그대로라 같은 이름으로 고친다(0039 본문 + 두 갈래).
--    함께 고침: 0039 record 갈래의 결정·미결 조각 찾기가 ESCAPE ''(이스케이프 없음)여서 검색어에 % _ \ 가 있으면 못 찾던 것을 ESCAPE '\'로.
-- ⑥ mcp_call 도구 이름에 save_work_memo·find_work_memo. ⑦ 백업 표 목록에 knowledge_line(사용자 업무 지식, project_decision과 같은 까닭).
-- 다시 실행해도 같은 결과로 쓴다(표·색인·정책은 없을 때만, 제약은 이름으로 지우고 다시, 함수는 CREATE OR REPLACE).

-- ── ① 기록 종류·들어온 곳 ──
ALTER TABLE public.source_record DROP CONSTRAINT IF EXISTS source_record_record_kind_check;
ALTER TABLE public.source_record ADD CONSTRAINT source_record_record_kind_check
  CHECK (record_kind IN ('meeting', 'call', 'memo', 'work'));
ALTER TABLE public.source_record DROP CONSTRAINT IF EXISTS source_record_channel_check;
ALTER TABLE public.source_record ADD CONSTRAINT source_record_channel_check
  CHECK (channel IN ('recording', 'upload', 'call-share', 'text-import', 'claude'));

-- ── ② 지식 줄 ──
CREATE TABLE IF NOT EXISTS public.knowledge_line (
  id                    uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  owner_id              uuid NOT NULL REFERENCES public.app_user(id) ON DELETE CASCADE,
  source_record_id      uuid NOT NULL REFERENCES public.source_record(id) ON DELETE CASCADE,
  transcript_version_id uuid REFERENCES public.transcript_version(id) ON DELETE SET NULL,  -- 앱 길만(Claude 길은 전사가 없음)
  analysis_run_id       uuid REFERENCES public.analysis_run(id) ON DELETE SET NULL,          -- 앱 길만
  topic                 text NOT NULL CHECK (char_length(btrim(topic)) BETWEEN 1 AND 40),
  topic_order           int NOT NULL CHECK (topic_order BETWEEN 0 AND 99),
  line_order            int NOT NULL CHECK (line_order BETWEEN 0 AND 99),
  body                  text NOT NULL CHECK (char_length(btrim(body)) BETWEEN 1 AND 300),
  quote                 text NOT NULL CHECK (char_length(btrim(quote)) BETWEEN 1 AND 300),  -- 근거 문장(DEC-45와 같은 크기)
  segment_ref           jsonb,                                                               -- 앱 길 {"idx":[…]}
  edited_at             timestamptz,                                                         -- 직접 고친 때('직접 고침' 표시)
  retention_expires_at  timestamptz NOT NULL,                                                -- 저장 때 + retention_knowledge_years
  created_at            timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS knowledge_line_record_idx ON public.knowledge_line (source_record_id, topic_order, line_order);
-- 처리 함수가 '이 전사 버전의 지식 줄이 이미 있나'를 본다(뽑기만 다시 돌 때 지식 비용을 두 번 내지 않게)
CREATE INDEX IF NOT EXISTS knowledge_line_transcript_idx ON public.knowledge_line (transcript_version_id) WHERE transcript_version_id IS NOT NULL;

ALTER TABLE public.knowledge_line ENABLE ROW LEVEL SECURITY;
DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_policies WHERE schemaname = 'public' AND tablename = 'knowledge_line' AND policyname = 'own_select') THEN
    CREATE POLICY own_select ON public.knowledge_line FOR SELECT TO authenticated
      USING (owner_id = (SELECT auth.uid()));
  END IF;
END
$$;
-- 앱·웹은 읽기만, 쓰기는 처리 함수(서버 키)와 아래 두 함수로만
REVOKE ALL ON public.knowledge_line FROM anon, authenticated;
GRANT SELECT ON public.knowledge_line TO authenticated;
GRANT SELECT, INSERT, UPDATE, DELETE ON public.knowledge_line TO service_role;

-- ── ③ 줄 고치기·지우기 ──
-- p_body가 있으면 고친다(edited_at), null이면 지운다. 글이 같으면 unchanged. 결과: edited · deleted · unchanged
CREATE OR REPLACE FUNCTION public.wb_edit_knowledge(p_id uuid, p_body text)
RETURNS text
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
  v_uid uuid := auth.uid();
  v_body text := btrim(p_body);
BEGIN
  IF v_uid IS NULL THEN
    RAISE EXCEPTION 'WB401: 로그인이 필요합니다' USING ERRCODE = '28000';
  END IF;
  IF p_body IS NULL THEN
    DELETE FROM public.knowledge_line WHERE id = p_id AND owner_id = v_uid;
    IF NOT FOUND THEN
      RAISE EXCEPTION 'WB404: 지식 줄을 찾을 수 없습니다' USING ERRCODE = 'P0002';
    END IF;
    RETURN 'deleted';
  END IF;
  IF char_length(v_body) NOT BETWEEN 1 AND 300 THEN
    RAISE EXCEPTION 'WB400: 글은 1~300자입니다' USING ERRCODE = '22023';
  END IF;
  UPDATE public.knowledge_line SET body = v_body, edited_at = now()
   WHERE id = p_id AND owner_id = v_uid AND body <> v_body;
  IF FOUND THEN
    RETURN 'edited';
  END IF;
  IF EXISTS (SELECT 1 FROM public.knowledge_line WHERE id = p_id AND owner_id = v_uid) THEN
    RETURN 'unchanged';
  END IF;
  RAISE EXCEPTION 'WB404: 지식 줄을 찾을 수 없습니다' USING ERRCODE = 'P0002';
END
$$;
REVOKE ALL ON FUNCTION public.wb_edit_knowledge(uuid, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.wb_edit_knowledge(uuid, text) TO authenticated;

-- ── ④ Claude로 업무 메모 저장 ──
-- p_topics: [{"title": 주제(1~40자), "lines": [{"text": 줄(1~300자), "quote": 근거 문장(1~300자)}, …(1~10)]}, …(1~8)]
-- p_date: 대화한 날(한국 날짜, null이면 오늘). 오늘보다 뒤면 WB400. p_project: 곳(선택) — MCP 함수가 이름을 찾아 id로 넘긴다.
-- 결과: {result: 'saved', record_id, topics, lines} · 'duplicate'(같은 날짜·제목, record_id) · 'not-found'(곳) · 'place-archived'
-- 모양이 틀린 입력은 WB400(도구가 먼저 거르므로 드묾). 기록 시각은 그 날짜 한국 0시(화면은 날짜만 보인다)
CREATE OR REPLACE FUNCTION public.wb_mcp_save_work_memo(
  p_title text,
  p_date date,
  p_project uuid,
  p_topics jsonb
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
  v_uid uuid := auth.uid();
  v_title text := btrim(coalesce(p_title, ''));
  v_today date := (now() AT TIME ZONE 'Asia/Seoul')::date;
  v_date date := coalesce(p_date, (now() AT TIME ZONE 'Asia/Seoul')::date);
  v_ws uuid;
  v_archived timestamptz;
  v_years int;
  v_keep timestamptz;
  v_record uuid;
  v_topic jsonb;
  v_line jsonb;
  v_ti int;
  v_li int;
  v_name text;
  v_text text;
  v_quote text;
  v_lines int := 0;
BEGIN
  IF v_uid IS NULL THEN
    RAISE EXCEPTION 'WB401: 로그인이 필요합니다' USING ERRCODE = '28000';
  END IF;
  -- Claude 연결 열쇠만(OAuth 열쇠에는 client_id가 있음)
  IF coalesce(auth.jwt() ->> 'client_id', '') = '' THEN
    RAISE EXCEPTION 'WB403: Claude 연결로만 저장할 수 있습니다' USING ERRCODE = '42501';
  END IF;
  IF char_length(v_title) NOT BETWEEN 1 AND 100 THEN
    RAISE EXCEPTION 'WB400: 제목은 1~100자입니다' USING ERRCODE = '22023';
  END IF;
  IF v_date > v_today THEN
    RAISE EXCEPTION 'WB400: 오늘 뒤 날짜로는 저장할 수 없습니다' USING ERRCODE = '22023';
  END IF;
  IF p_topics IS NULL OR jsonb_typeof(p_topics) <> 'array' OR jsonb_array_length(p_topics) NOT BETWEEN 1 AND 8 THEN
    RAISE EXCEPTION 'WB400: 주제는 1~8개입니다' USING ERRCODE = '22023';
  END IF;
  -- 모양 검사를 먼저 다 하고 나서 쓴다(반쯤 저장된 기록이 남지 않게)
  FOR v_topic IN SELECT t FROM jsonb_array_elements(p_topics) AS t LOOP
    IF jsonb_typeof(v_topic) <> 'object' OR char_length(btrim(coalesce(v_topic ->> 'title', ''))) NOT BETWEEN 1 AND 40
       OR jsonb_typeof(v_topic -> 'lines') IS DISTINCT FROM 'array' OR jsonb_array_length(v_topic -> 'lines') NOT BETWEEN 1 AND 10 THEN
      RAISE EXCEPTION 'WB400: 주제마다 이름(1~40자)과 줄 1~10개가 있어야 합니다' USING ERRCODE = '22023';
    END IF;
    FOR v_line IN SELECT l FROM jsonb_array_elements(v_topic -> 'lines') AS l LOOP
      IF jsonb_typeof(v_line) <> 'object'
         OR char_length(btrim(coalesce(v_line ->> 'text', ''))) NOT BETWEEN 1 AND 300
         OR char_length(btrim(coalesce(v_line ->> 'quote', ''))) NOT BETWEEN 1 AND 300 THEN
        RAISE EXCEPTION 'WB400: 줄마다 글과 근거 문장(각 1~300자)이 있어야 합니다' USING ERRCODE = '22023';
      END IF;
    END LOOP;
  END LOOP;

  -- 같은 사람의 저장이 겹쳐 같은 메모가 둘 생기지 않게(이 거래가 끝나면 풀림)
  PERFORM pg_advisory_xact_lock(hashtext('wb-work-memo:' || v_uid::text));
  SELECT r.id INTO v_record
    FROM public.source_record r
   WHERE r.owner_id = v_uid AND r.record_kind = 'work' AND r.archived_at IS NULL
     AND btrim(coalesce(r.title, '')) = v_title
     AND (coalesce(r.occurred_at, r.ingested_at) AT TIME ZONE 'Asia/Seoul')::date = v_date
   LIMIT 1;
  IF FOUND THEN
    RETURN jsonb_build_object('result', 'duplicate', 'record_id', v_record);
  END IF;

  IF p_project IS NOT NULL THEN
    SELECT p.workspace_id, p.archived_at INTO v_ws, v_archived
      FROM public.project p WHERE p.id = p_project AND p.owner_id = v_uid;
    IF NOT FOUND THEN
      RETURN jsonb_build_object('result', 'not-found');
    END IF;
    IF v_archived IS NOT NULL THEN
      RETURN jsonb_build_object('result', 'place-archived');
    END IF;
  ELSE
    -- 곳이 없으면 가장 먼저 만든 공간(앱 Server.workspaceId()와 같은 규칙)
    SELECT w.id INTO v_ws FROM public.workspace w WHERE w.owner_id = v_uid ORDER BY w.created_at LIMIT 1;
    IF v_ws IS NULL THEN
      RAISE EXCEPTION 'WB404: 기본 공간이 없습니다' USING ERRCODE = 'P0002';
    END IF;
  END IF;

  SELECT s.retention_knowledge_years INTO v_years FROM public.settings s WHERE s.user_id = v_uid;
  v_keep := now() + make_interval(years => coalesce(v_years, 3));

  INSERT INTO public.source_record (owner_id, workspace_id, channel, title, record_kind, occurred_at, classification, retention_expires_at)
  VALUES (v_uid, v_ws, 'claude', v_title, 'work', v_date::timestamp AT TIME ZONE 'Asia/Seoul', 'work', v_keep)
  RETURNING id INTO v_record;

  FOR v_topic, v_ti IN SELECT t, o::int - 1 FROM jsonb_array_elements(p_topics) WITH ORDINALITY AS x(t, o) LOOP
    v_name := btrim(v_topic ->> 'title');
    FOR v_line, v_li IN SELECT l, o::int - 1 FROM jsonb_array_elements(v_topic -> 'lines') WITH ORDINALITY AS y(l, o) LOOP
      v_text := btrim(v_line ->> 'text');
      v_quote := btrim(v_line ->> 'quote');
      INSERT INTO public.knowledge_line (owner_id, source_record_id, topic, topic_order, line_order, body, quote, retention_expires_at)
      VALUES (v_uid, v_record, v_name, v_ti, v_li, v_text, v_quote, v_keep);
      v_lines := v_lines + 1;
    END LOOP;
  END LOOP;

  IF p_project IS NOT NULL THEN
    INSERT INTO public.source_project_link (owner_id, source_record_id, transcript_version_id, item_ref, project_id, status, created_by)
    VALUES (v_uid, v_record, NULL, '{"scope":"record"}'::jsonb, p_project, 'confirmed', 'user');
  END IF;

  RETURN jsonb_build_object('result', 'saved', 'record_id', v_record, 'topics', jsonb_array_length(p_topics), 'lines', v_lines);
END
$$;
REVOKE ALL ON FUNCTION public.wb_mcp_save_work_memo(text, date, uuid, jsonb) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.wb_mcp_save_work_memo(text, date, uuid, jsonb) TO authenticated;

-- ── ⑤ 검색(0039 + knowledge·work) ──
-- p_kinds: task · record · resource · proposal · knowledge · work 중 고른 것(비면 전부). 종류마다 최신순 최대 30건.
-- knowledge = 지식 줄 글·주제에서 맞은 줄(제목 칸 = 줄 글, 주제에서만 맞으면 조각 '주제 · …', 같은 기록 안은 순서대로).
-- work = 제목이 맞은 업무 메모 기록. record 갈래는 업무 메모 기록을 뺀다
CREATE OR REPLACE FUNCTION public.wb_search(
  p_q text,
  p_project uuid DEFAULT NULL,
  p_area uuid DEFAULT NULL,
  p_since timestamptz DEFAULT NULL,
  p_kinds text[] DEFAULT NULL
)
RETURNS TABLE (
  kind text,            -- task · record · resource · proposal · knowledge · work
  id uuid,              -- 할 일·기록·자료·후보·지식 줄 ID
  title text,           -- 제목(기록은 제목이 없을 수 있음, 지식 줄은 줄 글)
  snippet text,         -- 제목이 아닌 곳에서 맞았을 때 그 앞뒤 조각, 제목에서 맞으면 null
  record_id uuid,       -- 누르면 열 기록(기록·후보·기록 참조 자료·지식 줄·업무 메모)
  record_title text,    -- 그 기록 제목(후보·지식 줄의 출처 표시·기록 상세 머리)
  project_id uuid,      -- 속한(연결된) 프로젝트 하나
  area_id uuid,         -- 속한(연결된) 반복실행 하나
  place_name text,      -- 표시용 곳 이름(여럿이면 쉼표로)
  at timestamptz,       -- 기록·후보·지식 줄 = 회의 시각(모르면 올린 시각), 할 일·자료 = 만든 시각
  draft boolean,        -- 검토 전 초안: 승인 전 회의록 글·결정·미결에서만 맞은 기록 · 검토 대기 할 일 후보
  done boolean,         -- 끝낸 할 일
  archived boolean,     -- 보관한 곳의 할 일 · 보관한 자료
  audio_expired boolean -- 원본 음성 보관 기간이 지났거나 지운 기록
)
LANGUAGE plpgsql
STABLE
SECURITY INVOKER
SET search_path = ''
AS $$
#variable_conflict use_column
DECLARE
  v_q text := btrim(coalesce(p_q, ''), E' \t\r\n');
  v_pat text;
  v_all boolean := p_kinds IS NULL OR cardinality(p_kinds) = 0;
BEGIN
  IF char_length(v_q) < 2 THEN
    RETURN;
  END IF;
  IF char_length(v_q) > 100 THEN
    RAISE EXCEPTION 'WB400 search query too long' USING ERRCODE = '22023';
  END IF;
  IF p_project IS NOT NULL AND p_area IS NOT NULL THEN
    RAISE EXCEPTION 'WB400 project and area filter together' USING ERRCODE = '22023';
  END IF;
  IF NOT v_all AND NOT (p_kinds <@ ARRAY['task', 'record', 'resource', 'proposal', 'knowledge', 'work']) THEN
    RAISE EXCEPTION 'WB400 unknown search kind' USING ERRCODE = '22023';
  END IF;
  -- %·_·\ 를 적어도 글자 그대로 찾게 이스케이프한다(LIKE 와일드카드로 쓰이지 않게)
  v_pat := '%' || replace(replace(replace(v_q, '\', '\\'), '%', '\%'), '_', '\_') || '%';

  -- 할 일: 제목·담당·모호 기한 글
  IF v_all OR 'task' = ANY (p_kinds) THEN
    RETURN QUERY
    SELECT 'task'::text, t.id, t.title,
           CASE WHEN t.title ILIKE v_pat ESCAPE '\' THEN NULL
                WHEN t.assignee ILIKE v_pat ESCAPE '\' THEN public.wb_search_snippet('담당 ' || t.assignee, v_q)
                ELSE public.wb_search_snippet('기한 ' || t.due_text, v_q) END,
           NULL::uuid, NULL::text, t.project_id, t.area_id, coalesce(pj.name, ar.name), t.created_at,
           false, t.status = 'done', coalesce(pj.archived_at, ar.archived_at) IS NOT NULL, false
      FROM public.task t
      LEFT JOIN public.project pj ON pj.id = t.project_id
      LEFT JOIN public.area ar ON ar.id = t.area_id
     WHERE (t.title ILIKE v_pat ESCAPE '\' OR t.assignee ILIKE v_pat ESCAPE '\' OR t.due_text ILIKE v_pat ESCAPE '\')
       AND (p_project IS NULL OR t.project_id = p_project)
       AND (p_area IS NULL OR t.area_id = p_area)
       AND (p_since IS NULL OR t.created_at >= p_since)
     ORDER BY t.created_at DESC
     LIMIT 30;
  END IF;

  -- 기록: 제목 + 그 기록의 가장 새 회의록 문서(기록 상세가 보여 주는 것, Server.meeting과 같은 규칙)의 문자열 값만.
  -- 키 이름(sections·heading 등)이 걸리지 않게 jsonb 값 가운데 문자열만 본다.
  -- 회의록 문서를 아직 안 만든 기록은 AI가 뽑은 결정·미결 사항 글(fields.decisions·open_questions의 text)을 찾는다(2026-11-11 사용자 결정).
  -- 이미 있는 할 일(already_tracked)·참석자·분류는 찾지 않는다. 조각 앞에 '결정 · '·'미결 · '을 붙여 어디서 맞았는지 보인다.
  -- 업무 메모 기록은 아래 knowledge·work 갈래에서 찾는다
  IF v_all OR 'record' = ANY (p_kinds) THEN
    RETURN QUERY
    WITH latest AS (
      SELECT DISTINCT ON (tv.source_record_id) tv.source_record_id AS rid, mv.state AS mstate, mv.document AS doc, mv.fields AS flds
        FROM public.meeting_version mv
        JOIN public.transcript_version tv ON tv.id = mv.transcript_version_id
       ORDER BY tv.source_record_id, mv.created_at DESC
    ), hits AS (
      SELECT r.id AS rid, r.title AS rtitle, coalesce(r.occurred_at, r.ingested_at) AS rat,
             coalesce(r.title ILIKE v_pat ESCAPE '\', false) AS in_title,
             l.mstate,
             (SELECT j.v #>> '{}'
                FROM jsonb_path_query(l.doc, 'strict $.** ? (@.type() == "string")') AS j(v)
               WHERE (j.v #>> '{}') ILIKE v_pat ESCAPE '\'
               LIMIT 1) AS doc_hit,
             CASE WHEN l.doc IS NULL THEN (
               SELECT f.label || ' · ' || public.wb_search_snippet(f.v #>> '{}', v_q)
                 FROM (SELECT '결정'::text AS label, x.v FROM jsonb_path_query(l.flds, 'lax $.decisions[*].text ? (@.type() == "string")') AS x(v)
                       UNION ALL
                       SELECT '미결'::text, y.v FROM jsonb_path_query(l.flds, 'lax $.open_questions[*].text ? (@.type() == "string")') AS y(v)) AS f
                WHERE (f.v #>> '{}') ILIKE v_pat ESCAPE '\'
                LIMIT 1)
             END AS field_snip
        FROM public.source_record r
        LEFT JOIN latest l ON l.rid = r.id
       WHERE r.archived_at IS NULL
         AND r.record_kind <> 'work'
         AND p_area IS NULL
         AND (p_since IS NULL OR coalesce(r.occurred_at, r.ingested_at) >= p_since)
         AND (p_project IS NULL OR EXISTS (
               SELECT 1 FROM public.source_project_link s
                WHERE s.source_record_id = r.id AND s.project_id = p_project
                  AND s.status = 'confirmed' AND s.item_ref->>'scope' = 'record'))
    )
    SELECT 'record'::text, h.rid, h.rtitle,
           CASE WHEN h.in_title THEN NULL
                WHEN h.doc_hit IS NOT NULL THEN public.wb_search_snippet(h.doc_hit, v_q)
                ELSE h.field_snip END,
           h.rid, h.rtitle, pl.pid, NULL::uuid, pl.names, h.rat,
           NOT h.in_title AND coalesce(h.mstate, '') <> 'approved',
           false, false,
           EXISTS (SELECT 1 FROM public.audio_asset a
                    WHERE a.source_record_id = h.rid AND (a.purged_at IS NOT NULL OR a.retention_expires_at < now()))
      FROM hits h
      LEFT JOIN LATERAL (
        SELECT (array_agg(p.id ORDER BY p.name, p.id))[1] AS pid,
               string_agg(DISTINCT p.name, ', ' ORDER BY p.name) AS names
          FROM public.source_project_link s
          JOIN public.project p ON p.id = s.project_id
         WHERE s.source_record_id = h.rid AND s.status = 'confirmed' AND s.item_ref->>'scope' = 'record'
      ) pl ON true
     WHERE h.in_title OR h.doc_hit IS NOT NULL OR h.field_snip IS NOT NULL
     ORDER BY h.rat DESC
     LIMIT 30;
  END IF;

  -- 업무 메모 지식 줄: 줄 글·주제. 곳은 그 기록의 확정 연결 프로젝트
  IF v_all OR 'knowledge' = ANY (p_kinds) THEN
    RETURN QUERY
    SELECT 'knowledge'::text, k.id, k.body,
           CASE WHEN k.body ILIKE v_pat ESCAPE '\' THEN NULL
                ELSE public.wb_search_snippet('주제 · ' || k.topic, v_q) END,
           r.id, r.title, pl.pid, NULL::uuid, pl.names, coalesce(r.occurred_at, r.ingested_at),
           false, false, false, false
      FROM public.knowledge_line k
      JOIN public.source_record r ON r.id = k.source_record_id
      LEFT JOIN LATERAL (
        SELECT (array_agg(p.id ORDER BY p.name, p.id))[1] AS pid,
               string_agg(DISTINCT p.name, ', ' ORDER BY p.name) AS names
          FROM public.source_project_link s
          JOIN public.project p ON p.id = s.project_id
         WHERE s.source_record_id = r.id AND s.status = 'confirmed' AND s.item_ref->>'scope' = 'record'
      ) pl ON true
     WHERE (k.body ILIKE v_pat ESCAPE '\' OR k.topic ILIKE v_pat ESCAPE '\')
       AND r.archived_at IS NULL
       AND p_area IS NULL
       AND (p_since IS NULL OR coalesce(r.occurred_at, r.ingested_at) >= p_since)
       AND (p_project IS NULL OR EXISTS (
             SELECT 1 FROM public.source_project_link s
              WHERE s.source_record_id = r.id AND s.project_id = p_project
                AND s.status = 'confirmed' AND s.item_ref->>'scope' = 'record'))
     ORDER BY coalesce(r.occurred_at, r.ingested_at) DESC, r.id, k.topic_order, k.line_order
     LIMIT 30;
  END IF;

  -- 업무 메모 기록: 제목만(내용은 지식 줄 갈래에서)
  IF v_all OR 'work' = ANY (p_kinds) THEN
    RETURN QUERY
    SELECT 'work'::text, r.id, r.title, NULL::text,
           r.id, r.title, pl.pid, NULL::uuid, pl.names, coalesce(r.occurred_at, r.ingested_at),
           false, false, false, false
      FROM public.source_record r
      LEFT JOIN LATERAL (
        SELECT (array_agg(p.id ORDER BY p.name, p.id))[1] AS pid,
               string_agg(DISTINCT p.name, ', ' ORDER BY p.name) AS names
          FROM public.source_project_link s
          JOIN public.project p ON p.id = s.project_id
         WHERE s.source_record_id = r.id AND s.status = 'confirmed' AND s.item_ref->>'scope' = 'record'
      ) pl ON true
     WHERE r.record_kind = 'work'
       AND r.archived_at IS NULL
       AND r.title ILIKE v_pat ESCAPE '\'
       AND p_area IS NULL
       AND (p_since IS NULL OR coalesce(r.occurred_at, r.ingested_at) >= p_since)
       AND (p_project IS NULL OR EXISTS (
             SELECT 1 FROM public.source_project_link s
              WHERE s.source_record_id = r.id AND s.project_id = p_project
                AND s.status = 'confirmed' AND s.item_ref->>'scope' = 'record'))
     ORDER BY coalesce(r.occurred_at, r.ingested_at) DESC
     LIMIT 30;
  END IF;

  -- 자료: 제목·메모·링크 주소. 곳은 연결(resource_link)에서, 프로젝트 먼저
  IF v_all OR 'resource' = ANY (p_kinds) THEN
    RETURN QUERY
    SELECT 'resource'::text, rs.id, rs.title,
           CASE WHEN rs.title ILIKE v_pat ESCAPE '\' THEN NULL
                WHEN rs.note ILIKE v_pat ESCAPE '\' THEN public.wb_search_snippet(rs.note, v_q)
                ELSE public.wb_search_snippet(rs.url, v_q) END,
           rs.source_record_id, sr.title, lk.pid, lk.aid, lk.names, rs.created_at,
           false, false, rs.archived_at IS NOT NULL, false
      FROM public.resource rs
      LEFT JOIN public.source_record sr ON sr.id = rs.source_record_id
      LEFT JOIN LATERAL (
        SELECT (array_agg(rl.target_id ORDER BY rl.target_id) FILTER (WHERE rl.target_type = 'project'))[1] AS pid,
               (array_agg(rl.target_id ORDER BY rl.target_id) FILTER (WHERE rl.target_type = 'area'))[1] AS aid,
               string_agg(coalesce(p.name, a.name), ', ' ORDER BY rl.target_type DESC, coalesce(p.name, a.name)) AS names
          FROM public.resource_link rl
          LEFT JOIN public.project p ON rl.target_type = 'project' AND p.id = rl.target_id
          LEFT JOIN public.area a ON rl.target_type = 'area' AND a.id = rl.target_id
         WHERE rl.resource_id = rs.id
      ) lk ON true
     WHERE (rs.title ILIKE v_pat ESCAPE '\' OR rs.note ILIKE v_pat ESCAPE '\' OR rs.url ILIKE v_pat ESCAPE '\')
       AND (p_project IS NULL OR EXISTS (SELECT 1 FROM public.resource_link x
                                          WHERE x.resource_id = rs.id AND x.target_type = 'project' AND x.target_id = p_project))
       AND (p_area IS NULL OR EXISTS (SELECT 1 FROM public.resource_link x
                                       WHERE x.resource_id = rs.id AND x.target_type = 'area' AND x.target_id = p_area))
       AND (p_since IS NULL OR rs.created_at >= p_since)
     ORDER BY rs.created_at DESC
     LIMIT 30;
  END IF;

  -- 검토 대기 할 일 후보(늘 초안): 새 후보는 after_json, 기존 할 일 변경은 바뀌기 전 제목(before_json)으로.
  -- 곳 = '추가할 곳'(after_json.project_id), 없으면 변경 대상 할 일의 프로젝트. 보관한 기록에서 나온 후보는 뺀다
  IF v_all OR 'proposal' = ANY (p_kinds) THEN
    RETURN QUERY
    WITH c AS (
      SELECT cp.id, coalesce(cp.after_json->>'title', cp.before_json->>'title') AS ctitle,
             cp.after_json->>'assignee' AS cassignee, cp.after_json->>'due_text' AS cdue,
             coalesce(cp.after_json->>'project_id', tt.project_id::text) AS cproject,
             r.id AS rid, r.title AS rtitle, coalesce(r.occurred_at, r.ingested_at) AS rat, cp.created_at AS made
        FROM public.change_proposal cp
        JOIN public.analysis_run ru ON ru.id = cp.analysis_run_id
        JOIN public.transcript_version tv ON tv.id = ru.input_transcript_version_id
        JOIN public.source_record r ON r.id = tv.source_record_id
        LEFT JOIN public.task tt ON tt.id = cp.target_id
       WHERE cp.status = 'pending' AND cp.target_type = 'task' AND r.archived_at IS NULL
    )
    SELECT 'proposal'::text, c.id, c.ctitle,
           CASE WHEN c.ctitle ILIKE v_pat ESCAPE '\' THEN NULL
                WHEN c.cassignee ILIKE v_pat ESCAPE '\' THEN public.wb_search_snippet('담당 ' || c.cassignee, v_q)
                ELSE public.wb_search_snippet('기한 ' || c.cdue, v_q) END,
           c.rid, c.rtitle, pj.id, NULL::uuid, pj.name, c.rat,
           true, false, false,
           EXISTS (SELECT 1 FROM public.audio_asset a
                    WHERE a.source_record_id = c.rid AND (a.purged_at IS NOT NULL OR a.retention_expires_at < now()))
      FROM c
      LEFT JOIN public.project pj ON pj.id::text = c.cproject
     WHERE (c.ctitle ILIKE v_pat ESCAPE '\' OR c.cassignee ILIKE v_pat ESCAPE '\' OR c.cdue ILIKE v_pat ESCAPE '\')
       AND p_area IS NULL
       AND (p_project IS NULL OR c.cproject = p_project::text)
       AND (p_since IS NULL OR c.rat >= p_since)
     ORDER BY c.rat DESC, c.made
     LIMIT 30;
  END IF;
END
$$;
REVOKE ALL ON FUNCTION public.wb_search(text, uuid, uuid, timestamptz, text[]) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.wb_search(text, uuid, uuid, timestamptz, text[]) TO authenticated;

-- ── ⑥ Claude 접근 기록 도구 이름 ──
ALTER TABLE public.mcp_call DROP CONSTRAINT IF EXISTS mcp_call_tool_check;
ALTER TABLE public.mcp_call ADD CONSTRAINT mcp_call_tool_check
  CHECK (tool IN ('list_places', 'add_task', 'today_tasks', 'find_tasks', 'suggest_task', 'suggest_change', 'save_work_memo', 'find_work_memo'));

-- ── ⑦ 백업 표 목록(맨 뒤에 — 되살릴 때 기록·전사·분석 실행 다음) ──
CREATE OR REPLACE FUNCTION public.wb_backup_tables()
RETURNS text[]
LANGUAGE sql
IMMUTABLE
SET search_path = ''
AS $$
  SELECT ARRAY['app_user','consent_grant','settings','vocab_term','workspace','area','project','project_state_version',
    'source_record','audio_asset','transcript_version','meeting_version','mail_dispatch','analysis_run',
    'source_project_link','resource','resource_link','task','change_proposal','evidence_link',
    'approval_event','task_revision','activity_log','processing_job','cost_ledger','budget_reservation',
    'deletion_request','tombstone','project_decision','knowledge_line'];
$$;
REVOKE ALL ON FUNCTION public.wb_backup_tables() FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.wb_backup_tables() TO service_role;
