-- 0049 Claude 제안 → 검토함(DEC-121, 2026-12-08 사용자 결정, Design v0.1.67 §4.8.7)
-- Claude는 할 일을 직접 고치지 않고 검토함에 제안만 넣는다. 사용자가 앱·웹에서 승인해야 반영된다.
-- ① change_proposal에 출처(origin: analysis 녹음 분석 · claude)와 출처 제목(source_title, Claude가 붙인 회의록 제목 등)을 더한다.
--    Claude 제안은 전사·분석 실행이 없으므로 analysis_run_id를 비울 수 있게 하되, 녹음 제안은 지금처럼 꼭 있어야 한다.
-- ② wb_mcp_suggest: Claude 연결 열쇠(OAuth, client_id 있음)로만 제안을 만든다 — 앱·웹 로그인 열쇠로 'Claude' 출처를 흉내 내지 못하게.
--    새 할 일 제안(곳을 짐작한 것)과 있는 할 일 고치기 제안(곳·제목·기한·담당·중요도). 끝내기·지우기·하위 구조는 받지 않는다.
--    거절할 일(겹침·바뀌는 것 없음·끝난 할 일 등)은 오류가 아니라 결과 코드로 돌려줘 Claude가 사용자에게 바로 설명하게 한다.
-- ③ approve_proposal: Claude 제안은 전사 근거 검사를 건너뛰고(근거는 rationale 한 줄), 할 일 고치기에 곳 옮기기를 반영한다.
-- ④ mcp_call(0048) 도구 이름에 suggest_task·suggest_change를 더한다.
-- 다시 실행해도 같은 결과로 쓴다.

-- ── ① 출처 칸 ──
ALTER TABLE public.change_proposal ADD COLUMN IF NOT EXISTS origin text NOT NULL DEFAULT 'analysis';
ALTER TABLE public.change_proposal ADD COLUMN IF NOT EXISTS source_title text;
ALTER TABLE public.change_proposal ALTER COLUMN analysis_run_id DROP NOT NULL;
DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'change_proposal_origin_check') THEN
    ALTER TABLE public.change_proposal ADD CONSTRAINT change_proposal_origin_check CHECK (origin IN ('analysis', 'claude'));
  END IF;
  -- 녹음 분석 제안은 분석 실행이 꼭 있어야 한다(지금과 같음)
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'change_proposal_analysis_run_check') THEN
    ALTER TABLE public.change_proposal ADD CONSTRAINT change_proposal_analysis_run_check CHECK (origin = 'claude' OR analysis_run_id IS NOT NULL);
  END IF;
  -- 출처 제목은 Claude 제안에만, 1~100자
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'change_proposal_source_title_check') THEN
    ALTER TABLE public.change_proposal ADD CONSTRAINT change_proposal_source_title_check
      CHECK ((origin = 'claude') = (source_title IS NOT NULL) AND (source_title IS NULL OR char_length(source_title) BETWEEN 1 AND 100));
  END IF;
END
$$;
-- 같은 할 일에 기다리는 제안이 있는지 찾기용
CREATE INDEX IF NOT EXISTS change_proposal_pending_target_idx
  ON public.change_proposal (target_id) WHERE status = 'pending' AND target_id IS NOT NULL;

-- ── ② Claude 제안 만들기 ──
-- p_task_id 없음 = 새 할 일 제안(제목·곳 필수), 있음 = 그 할 일 고치기 제안.
-- p_after 허용 키: title · due_date · due_time · due_ambiguous · due_text · owner_kind · assignee · priority · project_id · area_id (나머지는 버림)
-- 결과: {result: 'suggested', id} · 'duplicate'(같은 제목 새 제안이 기다림) · 'pending-exists'(그 할 일에 기다리는 제안) ·
--       'no-change' · 'task-done' · 'not-found' · 'subtask-place' · 'place-archived' · 'too-many'(기다리는 Claude 제안 50개)
CREATE OR REPLACE FUNCTION public.wb_mcp_suggest(
  p_task_id uuid,
  p_after jsonb,
  p_reason text,
  p_source text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
  v_uid uuid := auth.uid();
  v_in jsonb;
  v_task public.task%ROWTYPE;
  v_before jsonb;
  v_after jsonb;
  v_reason text := btrim(coalesce(p_reason, ''));
  v_source text := btrim(coalesce(p_source, ''));
  v_title text;
  v_key text;
  v_project uuid;
  v_area uuid;
  v_id uuid;
BEGIN
  IF v_uid IS NULL THEN
    RAISE EXCEPTION 'WB401: 로그인이 필요합니다' USING ERRCODE = '28000';
  END IF;
  -- Claude 연결 열쇠만(OAuth 열쇠에는 client_id가 있음). 앱·웹 로그인 열쇠로는 'Claude' 출처 제안을 만들지 못한다
  IF coalesce(auth.jwt() ->> 'client_id', '') = '' THEN
    RAISE EXCEPTION 'WB403: Claude 연결로만 제안할 수 있습니다' USING ERRCODE = '42501';
  END IF;
  IF p_after IS NULL OR jsonb_typeof(p_after) <> 'object' THEN
    RAISE EXCEPTION 'WB400: 제안 내용이 없습니다' USING ERRCODE = '22023';
  END IF;
  IF char_length(v_reason) NOT BETWEEN 1 AND 200 THEN
    RAISE EXCEPTION 'WB400: 근거 한 줄은 1~200자입니다' USING ERRCODE = '22023';
  END IF;
  IF v_source = '' THEN
    v_source := 'Claude 대화';
  ELSIF char_length(v_source) > 100 THEN
    RAISE EXCEPTION 'WB400: 출처 제목은 100자까지입니다' USING ERRCODE = '22023';
  END IF;

  -- 허용 키만 남긴다(상태·하위 구조·주인 같은 칸은 받지 않음)
  SELECT coalesce(jsonb_object_agg(e.key, e.value), '{}'::jsonb) INTO v_in
    FROM jsonb_each(p_after) AS e
   WHERE e.key IN ('title', 'due_date', 'due_time', 'due_ambiguous', 'due_text', 'owner_kind', 'assignee', 'priority', 'project_id', 'area_id');

  -- 값 형식 검사(형이 틀리면 WB400). 칸끼리의 규칙(담당 이름·곳 하나)은 아래에서
  BEGIN
    IF v_in ? 'title' THEN
      v_title := btrim(v_in ->> 'title');
      IF v_title IS NULL OR char_length(v_title) NOT BETWEEN 1 AND 200 THEN
        RAISE EXCEPTION 'WB400: 제목은 1~200자입니다' USING ERRCODE = '22023';
      END IF;
      v_in := v_in || jsonb_build_object('title', v_title);
    END IF;
    PERFORM (v_in ->> 'due_date')::date, (v_in ->> 'due_time')::timestamptz, (v_in ->> 'due_ambiguous')::boolean,
            (v_in ->> 'project_id')::uuid, (v_in ->> 'area_id')::uuid;
    IF v_in ? 'priority' AND (v_in ->> 'priority')::int NOT IN (1, 2, 3) THEN
      RAISE EXCEPTION 'WB400: 중요도는 1·2·3입니다' USING ERRCODE = '22023';
    END IF;
    IF v_in ? 'owner_kind' AND v_in ->> 'owner_kind' NOT IN ('me', 'other') THEN
      RAISE EXCEPTION 'WB400: 담당은 나 또는 다른 사람입니다' USING ERRCODE = '22023';
    END IF;
    IF char_length(coalesce(v_in ->> 'due_text', '')) > 200 OR char_length(coalesce(v_in ->> 'assignee', '')) > 100 THEN
      RAISE EXCEPTION 'WB400: 기한 글·담당 이름이 너무 깁니다' USING ERRCODE = '22023';
    END IF;
  EXCEPTION WHEN invalid_text_representation OR invalid_datetime_format OR datetime_field_overflow OR numeric_value_out_of_range THEN
    RAISE EXCEPTION 'WB400: 값 형식이 맞지 않습니다' USING ERRCODE = '22023';
  END;

  -- 같은 사람의 제안 만들기는 한 번에 하나씩(Claude가 도구를 동시에 불러도 겹침 검사가 어긋나지 않게)
  PERFORM pg_advisory_xact_lock(hashtext('wb_mcp_suggest'), hashtext(v_uid::text));
  -- 검토함이 끝없이 쌓이지 않게(할 일 제목 속 지시문에 속아 되풀이하는 경우 등) 기다리는 Claude 제안은 50개까지
  IF (SELECT count(*) FROM public.change_proposal c WHERE c.owner_id = v_uid AND c.origin = 'claude' AND c.status = 'pending') >= 50 THEN
    RETURN jsonb_build_object('result', 'too-many');
  END IF;

  -- 곳: 키가 있으면 정확히 하나, 내 것이고 보관 안 된 곳
  IF v_in ? 'project_id' OR v_in ? 'area_id' THEN
    v_project := (v_in ->> 'project_id')::uuid;
    v_area := (v_in ->> 'area_id')::uuid;
    IF (v_project IS NULL) = (v_area IS NULL) THEN
      RAISE EXCEPTION 'WB400: 곳은 프로젝트나 반복실행 하나입니다' USING ERRCODE = '22023';
    END IF;
    IF v_project IS NOT NULL AND NOT EXISTS (SELECT 1 FROM public.project p WHERE p.id = v_project AND p.owner_id = v_uid) THEN
      RETURN jsonb_build_object('result', 'not-found');
    END IF;
    IF v_area IS NOT NULL AND NOT EXISTS (SELECT 1 FROM public.area a WHERE a.id = v_area AND a.owner_id = v_uid) THEN
      RETURN jsonb_build_object('result', 'not-found');
    END IF;
    IF EXISTS (SELECT 1 FROM public.project p WHERE p.id = v_project AND p.archived_at IS NOT NULL)
       OR EXISTS (SELECT 1 FROM public.area a WHERE a.id = v_area AND a.archived_at IS NOT NULL) THEN
      RETURN jsonb_build_object('result', 'place-archived');
    END IF;
    v_in := v_in || jsonb_build_object('project_id', v_project, 'area_id', v_area);
  END IF;

  -- 기한·담당은 묶음으로 바꾼다: 날짜를 주면 시각·모호한 말은 비우고, 담당을 '나'로 하면 이름을 비운다
  IF v_in ?| ARRAY['due_date', 'due_time', 'due_ambiguous', 'due_text'] THEN
    v_in := v_in || jsonb_build_object(
      'due_date', v_in -> 'due_date',
      'due_time', v_in -> 'due_time',
      'due_text', CASE WHEN v_in ->> 'due_date' IS NULL THEN v_in -> 'due_text' END,
      'due_ambiguous', v_in ->> 'due_date' IS NULL AND coalesce(v_in ->> 'due_text', '') <> '');
    IF v_in ->> 'due_time' IS NOT NULL AND v_in ->> 'due_date' IS NULL THEN
      RAISE EXCEPTION 'WB400: 기한 시각은 날짜와 같이 줍니다' USING ERRCODE = '22023';
    END IF;
  END IF;
  IF v_in ? 'owner_kind' THEN
    IF v_in ->> 'owner_kind' = 'other' AND coalesce(btrim(v_in ->> 'assignee'), '') = '' THEN
      RAISE EXCEPTION 'WB400: 다른 사람 담당이면 이름이 필요합니다' USING ERRCODE = '22023';
    END IF;
    v_in := v_in || jsonb_build_object('assignee', CASE WHEN v_in ->> 'owner_kind' = 'other' THEN btrim(v_in ->> 'assignee') END);
  ELSE
    v_in := v_in - 'assignee';
  END IF;

  IF p_task_id IS NULL THEN
    -- ── 새 할 일 제안: 제목·곳 필수, 하위 할 일 없음 ──
    IF NOT v_in ? 'title' OR v_project IS NULL AND v_area IS NULL THEN
      RAISE EXCEPTION 'WB400: 새 할 일 제안에는 제목과 곳이 필요합니다' USING ERRCODE = '22023';
    END IF;
    -- 같은 제목(띄어쓰기·대소문자 무시)의 Claude 새 제안이 기다리고 있으면 또 만들지 않는다(회의록을 다시 넣을 때)
    IF EXISTS (SELECT 1 FROM public.change_proposal c
                WHERE c.owner_id = v_uid AND c.origin = 'claude' AND c.status = 'pending' AND c.target_id IS NULL
                  AND c.dedup_key = 'claude:new:' || lower(regexp_replace(v_title, '\s+', '', 'g'))) THEN
      RETURN jsonb_build_object('result', 'duplicate');
    END IF;
    v_after := jsonb_build_object('owner_kind', 'me', 'priority', 2, 'due_ambiguous', false) || v_in;
    INSERT INTO public.change_proposal (owner_id, analysis_run_id, target_type, target_id, base_version, before_json, after_json,
                                        rationale, dedup_key, origin, source_title)
    VALUES (v_uid, NULL, 'task', NULL, NULL, NULL, v_after, v_reason,
            'claude:new:' || lower(regexp_replace(v_title, '\s+', '', 'g')), 'claude', v_source)
    RETURNING id INTO v_id;
    RETURN jsonb_build_object('result', 'suggested', 'id', v_id);
  END IF;

  -- ── 있는 할 일 고치기 제안 ──
  SELECT * INTO v_task FROM public.task t WHERE t.id = p_task_id AND t.owner_id = v_uid;
  -- 남의 할 일은 '없음'과 똑같이 답한다
  IF NOT FOUND THEN
    RETURN jsonb_build_object('result', 'not-found');
  END IF;
  IF v_task.status = 'done' THEN
    RETURN jsonb_build_object('result', 'task-done');
  END IF;
  IF v_task.parent_id IS NOT NULL AND (v_in ? 'project_id') THEN
    RETURN jsonb_build_object('result', 'subtask-place');
  END IF;
  -- 녹음에서 온 제안이든 Claude 제안이든 그 할 일에 기다리는 제안이 있으면 받지 않는다(DEC-121 ⑤)
  IF EXISTS (SELECT 1 FROM public.change_proposal c WHERE c.target_id = p_task_id AND c.owner_id = v_uid AND c.status = 'pending') THEN
    RETURN jsonb_build_object('result', 'pending-exists');
  END IF;

  -- 전·후는 같은 칸 묶음 전체로 남긴다(검토함이 바뀐 칸만 골라 '전 → 후'로 보여 줌, 승인은 버전이 같을 때만 반영)
  v_before := jsonb_build_object(
    'title', v_task.title, 'due_date', v_task.due_date, 'due_time', v_task.due_time, 'due_ambiguous', v_task.due_ambiguous,
    'due_text', v_task.due_text, 'owner_kind', v_task.owner_kind, 'assignee', v_task.assignee, 'priority', v_task.priority,
    'project_id', v_task.project_id, 'area_id', v_task.area_id);
  v_after := v_before || v_in;
  -- 시각은 표기가 달라도 같은 순간이면 같은 값으로 본다
  IF (v_after ->> 'due_time')::timestamptz IS NOT DISTINCT FROM v_task.due_time THEN
    v_after := v_after || jsonb_build_object('due_time', v_before -> 'due_time');
  END IF;
  IF v_after = v_before THEN
    RETURN jsonb_build_object('result', 'no-change');
  END IF;
  INSERT INTO public.change_proposal (owner_id, analysis_run_id, target_type, target_id, base_version, before_json, after_json,
                                      rationale, dedup_key, origin, source_title)
  VALUES (v_uid, NULL, 'task', p_task_id, v_task.version, v_before, v_after, v_reason,
          'claude:task:' || p_task_id, 'claude', v_source)
  RETURNING id INTO v_id;
  RETURN jsonb_build_object('result', 'suggested', 'id', v_id);
END;
$$;
REVOKE ALL ON FUNCTION public.wb_mcp_suggest(uuid, jsonb, text, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.wb_mcp_suggest(uuid, jsonb, text, text) TO authenticated;

-- ── ③ 승인 함수(0037 그대로 + Claude 제안은 전사 근거 검사 건너뜀 + 할 일 고치기에 곳 옮기기) ──
CREATE OR REPLACE FUNCTION public.approve_proposal(
  p_proposal_id uuid,
  p_seen_revision int,
  p_context text DEFAULT 'inbox',
  p_edits jsonb DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
  v_uid uuid := auth.uid();
  v_p public.change_proposal%ROWTYPE;
  v_task public.task%ROWTYPE;
  v_cur int;
  v_after jsonb;
  v_event uuid;
  v_applied int;
  v_is_new_task boolean;
BEGIN
  IF v_uid IS NULL THEN
    RAISE EXCEPTION 'WB401: 로그인이 필요합니다' USING ERRCODE = '28000';
  END IF;
  IF p_context NOT IN ('inbox','record') THEN
    RAISE EXCEPTION 'WB400: 알 수 없는 승인 위치 %', p_context USING ERRCODE = '22023';
  END IF;

  SELECT * INTO v_p FROM public.change_proposal WHERE id = p_proposal_id FOR UPDATE;
  -- 남의 제안은 '없음'과 똑같이 답해 존재 여부도 알리지 않는다
  IF NOT FOUND OR v_p.owner_id <> v_uid THEN
    RAISE EXCEPTION 'WB404: 제안을 찾을 수 없습니다' USING ERRCODE = 'P0002';
  END IF;

  -- 이미 처리된 제안: 다시 반영하지 않고 현재 결과만 알려 준다(멱등)
  IF v_p.status <> 'pending' THEN
    RETURN jsonb_build_object('result', 'already-' || v_p.status);
  END IF;
  -- 사용자가 본 뒤 제안이 바뀌었으면 다시 보게 한다
  IF v_p.revision <> p_seen_revision THEN
    RETURN jsonb_build_object('result', 'stale-revision', 'revision', v_p.revision);
  END IF;

  v_is_new_task := v_p.target_type = 'task' AND v_p.target_id IS NULL;
  -- 기록 상세에서는 새 할 일만 바로 추가한다. 상태·기한 변경은 검토함에서 전후 비교(DEC-23)
  IF p_context = 'record' AND NOT v_is_new_task THEN
    RAISE EXCEPTION 'WB403: 이 제안은 검토함에서 승인해 주세요' USING ERRCODE = '42501';
  END IF;
  IF p_edits IS NOT NULL AND NOT v_is_new_task THEN
    RAISE EXCEPTION 'WB400: 수정값은 새 할 일 제안에만 쓸 수 있습니다' USING ERRCODE = '22023';
  END IF;

  -- 녹음 분석 제안은 본문이 남은 전사 근거가 하나도 없으면 승인할 수 없다(음성만 만료는 허용, DEC-21).
  -- Claude 제안(DEC-121)은 전사가 없고 근거가 rationale 한 줄이라 검사하지 않는다
  IF v_p.origin = 'analysis' AND NOT EXISTS (
    SELECT 1 FROM public.evidence_link e
    JOIN public.transcript_version t ON t.id = e.transcript_version_id
    WHERE e.proposal_id = v_p.id AND e.owner_id = v_uid AND t.content IS NOT NULL
  ) THEN
    UPDATE public.change_proposal SET status = 'quarantined' WHERE id = v_p.id;
    RETURN jsonb_build_object('result', 'evidence-missing');
  END IF;

  INSERT INTO public.approval_event (owner_id, target_type, proposal_id, seen_revision, result, actor, context)
  VALUES (v_uid, 'proposal', v_p.id, p_seen_revision, 'approved', 'user', p_context)
  RETURNING id INTO v_event;

  IF v_is_new_task THEN
    -- 사용자가 고친 값(제목·담당·기한·위치·받는 사람)을 AI 값 위에 덮는다. 허용 키만 읽는다
    v_after := v_p.after_json || coalesce(p_edits, '{}'::jsonb);
    PERFORM public.wb_mark_ai_write(v_event);
    INSERT INTO public.task (owner_id, project_id, area_id, title, priority, owner_kind, assignee,
                             due_date, due_time, due_ambiguous, due_text, recipients)
    VALUES (v_uid,
            (v_after->>'project_id')::uuid, (v_after->>'area_id')::uuid,
            v_after->>'title', (v_after->>'priority')::int,
            coalesce(v_after->>'owner_kind', 'unknown'), v_after->>'assignee',
            (v_after->>'due_date')::date, (v_after->>'due_time')::timestamptz,
            coalesce((v_after->>'due_ambiguous')::boolean, false), v_after->>'due_text',
            -- 받는 사람(DEC-77): 배열일 때만 읽고 빈 이름은 뺀다. 5명·40자 검사는 표 제약이 한다
            CASE WHEN jsonb_typeof(v_after->'recipients') = 'array'
                 THEN ARRAY(SELECT btrim(x) FROM jsonb_array_elements_text(v_after->'recipients') AS x WHERE btrim(x) <> '')
                 ELSE '{}'::text[] END)
    RETURNING version INTO v_applied;
    PERFORM public.wb_mark_ai_write(NULL);

  ELSIF v_p.target_type = 'task' THEN
    SELECT * INTO v_task FROM public.task WHERE id = v_p.target_id AND owner_id = v_uid FOR UPDATE;
    IF NOT FOUND THEN
      RAISE EXCEPTION 'WB404: 대상 할 일을 찾을 수 없습니다' USING ERRCODE = 'P0002';
    END IF;
    IF v_task.version <> v_p.base_version THEN
      -- 승인 기록을 남기지 않고 충돌로 돌린다(새 차이를 다시 보여 줌)
      DELETE FROM public.approval_event WHERE id = v_event;
      UPDATE public.change_proposal SET status = 'conflict' WHERE id = v_p.id;
      RETURN jsonb_build_object('result', 'conflict', 'current_version', v_task.version);
    END IF;
    v_after := v_p.after_json;
    PERFORM public.wb_mark_ai_write(v_event);
    -- 곳(DEC-121): 상위를 옮기면 하위는 트리거가 따라 옮기고, 보관된 곳이면 트리거가 WB409로 막는다
    UPDATE public.task SET
      due_date      = CASE WHEN v_after ? 'due_date' THEN (v_after->>'due_date')::date ELSE due_date END,
      due_time      = CASE WHEN v_after ? 'due_time' THEN (v_after->>'due_time')::timestamptz ELSE due_time END,
      due_ambiguous = CASE WHEN v_after ? 'due_ambiguous' THEN (v_after->>'due_ambiguous')::boolean ELSE due_ambiguous END,
      due_text      = CASE WHEN v_after ? 'due_text' THEN v_after->>'due_text' ELSE due_text END,
      status        = CASE WHEN v_after ? 'status' THEN v_after->>'status' ELSE status END,
      priority      = CASE WHEN v_after ? 'priority' THEN (v_after->>'priority')::int ELSE priority END,
      title         = CASE WHEN v_after ? 'title' THEN v_after->>'title' ELSE title END,
      owner_kind    = CASE WHEN v_after ? 'owner_kind' THEN v_after->>'owner_kind' ELSE owner_kind END,
      assignee      = CASE WHEN v_after ? 'assignee' THEN v_after->>'assignee' ELSE assignee END,
      project_id    = CASE WHEN v_after ? 'project_id' THEN (v_after->>'project_id')::uuid ELSE project_id END,
      area_id       = CASE WHEN v_after ? 'area_id' THEN (v_after->>'area_id')::uuid ELSE area_id END,
      version       = version + 1
    WHERE id = v_task.id
    RETURNING version INTO v_applied;
    PERFORM public.wb_mark_ai_write(NULL);

  ELSIF v_p.target_type = 'project_state' THEN
    SELECT current_state_version INTO v_cur FROM public.project WHERE id = v_p.target_id AND owner_id = v_uid FOR UPDATE;
    IF NOT FOUND THEN
      RAISE EXCEPTION 'WB404: 대상 프로젝트를 찾을 수 없습니다' USING ERRCODE = 'P0002';
    END IF;
    IF v_cur <> v_p.base_version THEN
      DELETE FROM public.approval_event WHERE id = v_event;
      UPDATE public.change_proposal SET status = 'conflict' WHERE id = v_p.id;
      RETURN jsonb_build_object('result', 'conflict', 'current_version', v_cur);
    END IF;
    v_applied := v_cur + 1;
    -- 근거 회의 시각·반영한 기록(DEC-86): 다음 제안이 '과거 회의'인지 가리고 같은 기록을 두 번 반영하지 않게 남긴다
    INSERT INTO public.project_state_version (owner_id, project_id, version, summary, status, applied_by, change_reason,
                                              basis_at, source_record_ids)
    VALUES (v_uid, v_p.target_id, v_applied, v_p.after_json->>'summary', v_p.after_json->>'status', 'ai-approved', v_p.rationale,
            (v_p.after_json->>'basis_at')::timestamptz,
            CASE WHEN jsonb_typeof(v_p.after_json->'records') = 'array'
                 THEN ARRAY(SELECT x::uuid FROM jsonb_array_elements_text(v_p.after_json->'records') AS x)
                 ELSE '{}'::uuid[] END);
    UPDATE public.project SET current_state_version = v_applied WHERE id = v_p.target_id;

  ELSE
    RAISE EXCEPTION 'WB501: % 제안 승인은 아직 지원하지 않습니다', v_p.target_type USING ERRCODE = '0A000';
  END IF;

  -- 승인한 항목의 근거 문장을 남긴다(DEC-45 A안). 전사가 만료돼도 근거를 볼 수 있게
  UPDATE public.evidence_link e
     SET quote = public.wb_evidence_quote(e.transcript_version_id, e.segment_ref -> 'idx')
   WHERE e.proposal_id = v_p.id AND e.owner_id = v_uid AND e.quote IS NULL;

  UPDATE public.approval_event SET applied_version = v_applied WHERE id = v_event;
  UPDATE public.change_proposal SET status = 'approved' WHERE id = v_p.id;
  INSERT INTO public.activity_log (owner_id, entity_type, entity_id, action, actor)
  VALUES (v_uid, 'change_proposal', v_p.id, 'approved:' || p_context, 'user');

  RETURN jsonb_build_object('result', 'approved', 'approval_event_id', v_event, 'applied_version', v_applied);
END;
$$;

-- ── ④ 접근 기록 도구 이름 ──
ALTER TABLE public.mcp_call DROP CONSTRAINT IF EXISTS mcp_call_tool_check;
ALTER TABLE public.mcp_call ADD CONSTRAINT mcp_call_tool_check
  CHECK (tool IN ('list_places', 'add_task', 'today_tasks', 'find_tasks', 'suggest_task', 'suggest_change'));
