-- 0052 검색 띄어쓰기 무시(2026-12-17 사용자: 업무 메모 찾기를 시험하다 띄어쓰기 때문에 못 찾는 걸 발견 → '띄어쓰기 관계없이 찾게').
-- wb_search(앱·웹 검색 화면, Claude find_tasks·find_work_memo가 같이 쓰는 함수)의 모든 비교를 '공백을 뺀 글 ILIKE 공백을 뺀 검색어'로 바꾼다.
-- '사고유형'으로 '사고 유형'이, '사고 유형'으로 '사고유형'이 찾힌다. 예전에 찾히던 것은 그대로 찾힌다(공백을 양쪽에서 빼도 포함 관계는 남음).
-- 공백 글자: 띄어쓰기·탭·줄바꿈·줄 안 바뀌는 공백(U+00A0)·전각 공백(U+3000) — 앱·웹 강조(SearchQuery.kt·rules/search.ts)와 같은 목록.
-- 공백을 뺀 검색어가 두 글자 미만이면 빈 결과(예전: 다듬은 검색어 두 글자 미만). 돌려주는 칸·권한·종류별 30건은 그대로.
-- 조각(wb_search_snippet)도 맞은 곳을 띄어쓰기와 관계없이 찾는다(못 찾으면 예전처럼 앞 60자).
-- 색인은 여전히 없다(0039와 같은 까닭, 줄 수가 적음). 다시 실행해도 같은 결과(CREATE OR REPLACE만).

-- ① 공백 빼기
CREATE OR REPLACE FUNCTION public.wb_search_squash(p_text text)
RETURNS text
LANGUAGE sql
IMMUTABLE
SET search_path = ''
AS $$
  SELECT translate(p_text, E' \t\r\n\u00a0\u3000', '');
$$;
REVOKE ALL ON FUNCTION public.wb_search_squash(text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.wb_search_squash(text) TO authenticated;

-- ② 맞은 곳 앞뒤 약 30자 조각(0039와 같은 모양). 줄바꿈·연속 공백은 한 칸으로, 잘린 쪽에 '…'.
-- 맞은 곳은 검색어 글자 사이마다 공백 한 칸이 있어도 되는 정규식으로 찾는다(검색어의 정규식 특수 문자는 글자 그대로).
-- 못 찾으면 앞 60자, 글이 비면 null
CREATE OR REPLACE FUNCTION public.wb_search_snippet(p_text text, p_q text)
RETURNS text
LANGUAGE sql
IMMUTABLE
SET search_path = ''
AS $$
  WITH t AS (
    SELECT btrim(regexp_replace(coalesce(p_text, ''), '\s+', ' ', 'g')) AS s
  ), k AS (
    SELECT string_agg(CASE WHEN x.c ~ '[[:alnum:]]' THEN x.c ELSE '\' || x.c END, ' ?' ORDER BY x.n) AS re
      FROM regexp_split_to_table(public.wb_search_squash(lower(coalesce(p_q, ''))), '') WITH ORDINALITY AS x(c, n)
  ), m AS (
    SELECT t.s, CASE WHEN k.re IS NULL THEN NULL ELSE substring(lower(t.s) FROM k.re) END AS hit FROM t, k
  ), p AS (
    SELECT m.s, CASE WHEN coalesce(m.hit, '') = '' THEN 0 ELSE strpos(lower(m.s), m.hit) END AS pos,
           char_length(m.s) AS len, char_length(coalesce(m.hit, '')) AS qlen
      FROM m
  )
  SELECT CASE
    WHEN p.s = '' THEN NULL
    WHEN p.pos = 0 THEN left(p.s, 60) || CASE WHEN p.len > 60 THEN '…' ELSE '' END
    ELSE CASE WHEN p.pos > 31 THEN '…' ELSE '' END
      || substr(p.s, greatest(1, p.pos - 30), (p.pos - greatest(1, p.pos - 30)) + p.qlen + 30)
      || CASE WHEN p.pos + p.qlen + 29 < p.len THEN '…' ELSE '' END
  END
  FROM p
$$;
REVOKE ALL ON FUNCTION public.wb_search_snippet(text, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.wb_search_snippet(text, text) TO authenticated;

-- ③ 검색(0051 본문 그대로, 비교만 공백을 뺀 글로)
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
  v_key text;  -- 검색어에서 공백을 모두 뺀 것(띄어쓰기를 보지 않고 찾는 데 쓴다)
  v_pat text;
  v_all boolean := p_kinds IS NULL OR cardinality(p_kinds) = 0;
BEGIN
  IF char_length(v_q) > 100 THEN
    RAISE EXCEPTION 'WB400 search query too long' USING ERRCODE = '22023';
  END IF;
  v_key := public.wb_search_squash(v_q);
  IF char_length(v_key) < 2 THEN
    RETURN;
  END IF;
  IF p_project IS NOT NULL AND p_area IS NOT NULL THEN
    RAISE EXCEPTION 'WB400 project and area filter together' USING ERRCODE = '22023';
  END IF;
  IF NOT v_all AND NOT (p_kinds <@ ARRAY['task', 'record', 'resource', 'proposal', 'knowledge', 'work']) THEN
    RAISE EXCEPTION 'WB400 unknown search kind' USING ERRCODE = '22023';
  END IF;
  -- %·_·\ 를 적어도 글자 그대로 찾게 이스케이프한다(LIKE 와일드카드로 쓰이지 않게).
  -- 0052: 공백을 뺀 검색어로 만들고, 아래 모든 비교도 공백을 뺀 글(wb_search_squash)과 한다
  v_pat := '%' || replace(replace(replace(v_key, '\', '\\'), '%', '\%'), '_', '\_') || '%';

  -- 할 일: 제목·담당·모호 기한 글
  IF v_all OR 'task' = ANY (p_kinds) THEN
    RETURN QUERY
    SELECT 'task'::text, t.id, t.title,
           CASE WHEN public.wb_search_squash(t.title) ILIKE v_pat ESCAPE '\' THEN NULL
                WHEN public.wb_search_squash(t.assignee) ILIKE v_pat ESCAPE '\' THEN public.wb_search_snippet('담당 ' || t.assignee, v_q)
                ELSE public.wb_search_snippet('기한 ' || t.due_text, v_q) END,
           NULL::uuid, NULL::text, t.project_id, t.area_id, coalesce(pj.name, ar.name), t.created_at,
           false, t.status = 'done', coalesce(pj.archived_at, ar.archived_at) IS NOT NULL, false
      FROM public.task t
      LEFT JOIN public.project pj ON pj.id = t.project_id
      LEFT JOIN public.area ar ON ar.id = t.area_id
     WHERE (public.wb_search_squash(t.title) ILIKE v_pat ESCAPE '\' OR public.wb_search_squash(t.assignee) ILIKE v_pat ESCAPE '\' OR public.wb_search_squash(t.due_text) ILIKE v_pat ESCAPE '\')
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
             coalesce(public.wb_search_squash(r.title) ILIKE v_pat ESCAPE '\', false) AS in_title,
             l.mstate,
             (SELECT j.v #>> '{}'
                FROM jsonb_path_query(l.doc, 'strict $.** ? (@.type() == "string")') AS j(v)
               WHERE public.wb_search_squash((j.v #>> '{}')) ILIKE v_pat ESCAPE '\'
               LIMIT 1) AS doc_hit,
             CASE WHEN l.doc IS NULL THEN (
               SELECT f.label || ' · ' || public.wb_search_snippet(f.v #>> '{}', v_q)
                 FROM (SELECT '결정'::text AS label, x.v FROM jsonb_path_query(l.flds, 'lax $.decisions[*].text ? (@.type() == "string")') AS x(v)
                       UNION ALL
                       SELECT '미결'::text, y.v FROM jsonb_path_query(l.flds, 'lax $.open_questions[*].text ? (@.type() == "string")') AS y(v)) AS f
                WHERE public.wb_search_squash((f.v #>> '{}')) ILIKE v_pat ESCAPE '\'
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
           CASE WHEN public.wb_search_squash(k.body) ILIKE v_pat ESCAPE '\' THEN NULL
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
     WHERE (public.wb_search_squash(k.body) ILIKE v_pat ESCAPE '\' OR public.wb_search_squash(k.topic) ILIKE v_pat ESCAPE '\')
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
       AND public.wb_search_squash(r.title) ILIKE v_pat ESCAPE '\'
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
           CASE WHEN public.wb_search_squash(rs.title) ILIKE v_pat ESCAPE '\' THEN NULL
                WHEN public.wb_search_squash(rs.note) ILIKE v_pat ESCAPE '\' THEN public.wb_search_snippet(rs.note, v_q)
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
     WHERE (public.wb_search_squash(rs.title) ILIKE v_pat ESCAPE '\' OR public.wb_search_squash(rs.note) ILIKE v_pat ESCAPE '\' OR public.wb_search_squash(rs.url) ILIKE v_pat ESCAPE '\')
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
           CASE WHEN public.wb_search_squash(c.ctitle) ILIKE v_pat ESCAPE '\' THEN NULL
                WHEN public.wb_search_squash(c.cassignee) ILIKE v_pat ESCAPE '\' THEN public.wb_search_snippet('담당 ' || c.cassignee, v_q)
                ELSE public.wb_search_snippet('기한 ' || c.cdue, v_q) END,
           c.rid, c.rtitle, pj.id, NULL::uuid, pj.name, c.rat,
           true, false, false,
           EXISTS (SELECT 1 FROM public.audio_asset a
                    WHERE a.source_record_id = c.rid AND (a.purged_at IS NOT NULL OR a.retention_expires_at < now()))
      FROM c
      LEFT JOIN public.project pj ON pj.id::text = c.cproject
     WHERE (public.wb_search_squash(c.ctitle) ILIKE v_pat ESCAPE '\' OR public.wb_search_squash(c.cassignee) ILIKE v_pat ESCAPE '\' OR public.wb_search_squash(c.cdue) ILIKE v_pat ESCAPE '\')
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
