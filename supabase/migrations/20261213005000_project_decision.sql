-- 0050 프로젝트 결정·미결(FR-18 1단계, DEC-125, 2026-12-13 사용자 결정, Design v0.1.72 §3.25)
-- 회의마다 AI가 뽑는 결정·미결을 프로젝트마다 한 목록으로 모은다. 처리 함수가 새 회의를 지금 목록과 비교해
-- 검토함에 제안하고(change_proposal, target_type decision), 사용자가 승인해야 목록이 바뀐다.
-- ① project_decision: 줄 하나 = 행 하나. 바뀌거나 해결되면 옛 행은 남기고(replaced·resolved) next_id로 새 행을 가리킨다 — 이력은 이 사슬.
-- ② decision_source: 이 회의를 이 프로젝트 목록과 비교했다는 표시(같은 회의를 두 번 비교하지 않게, 겹친 호출이 함께 잡지 않게).
-- ③ change_proposal: target_type에 decision, origin에 catchup(여러 회의를 한 번에 모은 '지난 회의 정리' 묶음, 출처 제목 = 프로젝트 이름).
-- ④ approve_proposal(0049 그대로 + decision 갈래, 근거 검사는 Claude 제안만 건너뜀).
-- ⑤ wb_edit_decision: 서랍 [고치기] — 글 고치기(새 행 + 옛 행 replaced)·지우기(deleted). 직접 추가는 1단계에 없다.
-- ⑥ 백업 표 목록에 project_decision을 더한다(사용자가 승인한 업무 지식이라). decision_source는 다시 만들 수 있는 표시라 넣지 않는다.
-- 다시 실행해도 같은 결과로 쓴다(표·색인·정책은 없을 때만, 제약은 이름으로 지우고 다시, 함수는 CREATE OR REPLACE, Postgres 17).

-- ── ① 결정·미결 줄 ──
CREATE TABLE IF NOT EXISTS public.project_decision (
  id                   uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  owner_id             uuid NOT NULL REFERENCES public.app_user(id) ON DELETE CASCADE,
  project_id           uuid NOT NULL REFERENCES public.project(id) ON DELETE CASCADE,
  kind                 text NOT NULL CHECK (kind IN ('decision', 'open')),
  body                 text NOT NULL CHECK (char_length(btrim(body)) BETWEEN 1 AND 300),
  status               text NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'replaced', 'resolved', 'deleted')),
  -- 바꾸거나 해결한 다음 줄(이력 사슬)
  next_id              uuid REFERENCES public.project_decision(id) ON DELETE SET NULL,
  -- 나온 회의. 기록을 지우면 비우고, 그때 회의 제목은 남긴다(DEC-125 확인 ③, 12/13)
  source_record_id     uuid REFERENCES public.source_record(id) ON DELETE SET NULL,
  meeting_title        text CHECK (meeting_title IS NULL OR char_length(meeting_title) <= 200),
  -- 회의 시각(직접 고쳐도 그대로 — 고친 때는 created_at)
  decided_at           timestamptz NOT NULL,
  -- 근거 문장(2구간·300자, DEC-45 A안). 전사가 지워져도 남는다. 직접 고친 줄은 옛 줄 것을 이어받는다
  quote                text CHECK (quote IS NULL OR char_length(quote) <= 300),
  applied_by           text NOT NULL CHECK (applied_by IN ('ai-approved', 'user')),
  proposal_id          uuid REFERENCES public.change_proposal(id) ON DELETE SET NULL,
  -- 보관 기한(승인 때 + 설정 retention_knowledge_years, 기본 3년 — DEC-45와 같게). 지우는 작업은 회의록 3년 정리와 함께 만든다
  retention_expires_at timestamptz NOT NULL,
  version              int NOT NULL DEFAULT 0,
  created_at           timestamptz NOT NULL DEFAULT now(),
  -- 다음 줄은 바뀜·해결 줄에만(다음 줄이 지워지면 비워질 수 있어 '꼭 있음'은 걸지 않는다)
  CONSTRAINT project_decision_next_ok CHECK (next_id IS NULL OR status IN ('replaced', 'resolved')),
  CONSTRAINT project_decision_next_not_self CHECK (next_id IS NULL OR next_id <> id)
);
-- 카드: 프로젝트의 지금 줄·지난 줄
CREATE INDEX IF NOT EXISTS project_decision_project_status_idx ON public.project_decision (project_id, status, decided_at DESC);
-- 이력: 이 줄을 가리키는 옛 줄 찾기
CREATE INDEX IF NOT EXISTS project_decision_next_idx ON public.project_decision (next_id) WHERE next_id IS NOT NULL;
-- 기록을 지울 때 비우는 쪽 찾기
CREATE INDEX IF NOT EXISTS project_decision_record_idx ON public.project_decision (source_record_id) WHERE source_record_id IS NOT NULL;

ALTER TABLE public.project_decision ENABLE ROW LEVEL SECURITY;
DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_policies WHERE schemaname = 'public' AND tablename = 'project_decision' AND policyname = 'own_select') THEN
    CREATE POLICY own_select ON public.project_decision FOR SELECT TO authenticated
      USING (owner_id = (SELECT auth.uid()));
  END IF;
END
$$;
-- 쓰기는 승인 함수·고치기 함수로만(둘 다 SECURITY DEFINER)
REVOKE ALL ON public.project_decision FROM anon, authenticated;
GRANT SELECT ON public.project_decision TO authenticated;
-- 처리 함수(process-record)가 지금 목록을 읽어 새 회의와 비교한다
GRANT SELECT ON public.project_decision TO service_role;

-- ── ② 비교한 회의 표시 ──
CREATE TABLE IF NOT EXISTS public.decision_source (
  project_id       uuid NOT NULL REFERENCES public.project(id) ON DELETE CASCADE,
  source_record_id uuid NOT NULL REFERENCES public.source_record(id) ON DELETE CASCADE,
  owner_id         uuid NOT NULL REFERENCES public.app_user(id) ON DELETE CASCADE,
  analysis_run_id  uuid REFERENCES public.analysis_run(id) ON DELETE SET NULL,
  items            int NOT NULL DEFAULT 0 CHECK (items >= 0),
  created_at       timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (project_id, source_record_id)
);
CREATE INDEX IF NOT EXISTS decision_source_record_idx ON public.decision_source (source_record_id);

ALTER TABLE public.decision_source ENABLE ROW LEVEL SECURITY;
DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_policies WHERE schemaname = 'public' AND tablename = 'decision_source' AND policyname = 'own_select') THEN
    CREATE POLICY own_select ON public.decision_source FOR SELECT TO authenticated
      USING (owner_id = (SELECT auth.uid()));
  END IF;
END
$$;
REVOKE ALL ON public.decision_source FROM anon, authenticated;
GRANT SELECT ON public.decision_source TO authenticated;
-- 처리 함수가 회의를 잡고(넣기), AI가 실패하면 놓는다(지우기)
GRANT SELECT, INSERT, UPDATE, DELETE ON public.decision_source TO service_role;

-- ── ③ 제안 종류·출처 ──
ALTER TABLE public.change_proposal DROP CONSTRAINT IF EXISTS change_proposal_target_type_check;
ALTER TABLE public.change_proposal ADD CONSTRAINT change_proposal_target_type_check
  CHECK (target_type IN ('project_state', 'task', 'source_link', 'decision'));
ALTER TABLE public.change_proposal DROP CONSTRAINT IF EXISTS change_proposal_origin_check;
ALTER TABLE public.change_proposal ADD CONSTRAINT change_proposal_origin_check
  CHECK (origin IN ('analysis', 'claude', 'catchup'));
-- 출처 제목은 Claude 제안(대화 제목)과 지난 회의 정리(프로젝트 이름)에만, 1~100자
ALTER TABLE public.change_proposal DROP CONSTRAINT IF EXISTS change_proposal_source_title_check;
ALTER TABLE public.change_proposal ADD CONSTRAINT change_proposal_source_title_check
  CHECK ((origin IN ('claude', 'catchup')) = (source_title IS NOT NULL)
         AND (source_title IS NULL OR char_length(source_title) BETWEEN 1 AND 100));
-- 지난 회의 정리는 결정 제안만
ALTER TABLE public.change_proposal DROP CONSTRAINT IF EXISTS change_proposal_catchup_decision_check;
ALTER TABLE public.change_proposal ADD CONSTRAINT change_proposal_catchup_decision_check
  CHECK (origin <> 'catchup' OR target_type = 'decision');

-- ── ④ 승인 ──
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
  v_line public.project_decision%ROWTYPE;
  v_cur int;
  v_after jsonb;
  v_event uuid;
  v_applied int;
  v_is_new_task boolean;
  v_kind text;
  v_line_kind text;
  v_body text;
  v_archived timestamptz;
  v_record uuid;
  v_title text;
  v_at timestamptz;
  v_quote text;
  v_expires timestamptz;
  v_next uuid;
  v_h jsonb;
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
  -- 기록 상세에서는 새 할 일만 바로 추가한다. 상태·기한 변경·결정은 검토함에서 전후 비교(DEC-23·DEC-125)
  IF p_context = 'record' AND NOT v_is_new_task THEN
    RAISE EXCEPTION 'WB403: 이 제안은 검토함에서 승인해 주세요' USING ERRCODE = '42501';
  END IF;
  IF p_edits IS NOT NULL AND NOT v_is_new_task THEN
    RAISE EXCEPTION 'WB400: 수정값은 새 할 일 제안에만 쓸 수 있습니다' USING ERRCODE = '22023';
  END IF;

  -- 녹음 분석·지난 회의 정리 제안은 본문이 남은 전사 근거가 하나도 없으면 승인할 수 없다(음성만 만료는 허용, DEC-21).
  -- Claude 제안(DEC-121)은 전사가 없고 근거가 rationale 한 줄이라 검사하지 않는다
  IF v_p.origin <> 'claude' AND NOT EXISTS (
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

  ELSIF v_p.target_type = 'decision' THEN
    -- 결정·미결(FR-18, DEC-125). after_json = {kind, body, line_id?, record_id, record_title, record_at, history[]?}
    v_kind := v_p.after_json->>'kind';
    v_body := btrim(coalesce(v_p.after_json->>'body', ''));
    IF v_kind IS NULL OR v_kind NOT IN ('new_decision', 'new_open', 'resolve_open', 'replace_decision')
       OR char_length(v_body) NOT BETWEEN 1 AND 300 THEN
      RAISE EXCEPTION 'WB400: 결정 제안 모양이 올바르지 않습니다' USING ERRCODE = '22023';
    END IF;
    SELECT archived_at INTO v_archived FROM public.project WHERE id = v_p.target_id AND owner_id = v_uid FOR UPDATE;
    IF NOT FOUND THEN
      RAISE EXCEPTION 'WB404: 대상 프로젝트를 찾을 수 없습니다' USING ERRCODE = 'P0002';
    END IF;
    IF v_archived IS NOT NULL THEN
      RAISE EXCEPTION 'WB409: 아카이브한 프로젝트는 고칠 수 없습니다' USING ERRCODE = '40001';
    END IF;

    -- 해결·바꿈: 대상 줄이 그대로 지금 줄일 때만(그사이 고치거나 다른 제안으로 바뀌었으면 충돌)
    IF v_kind IN ('resolve_open', 'replace_decision') THEN
      -- IF 조건 안에 CASE … THEN을 쓰면 PL/pgSQL이 IF의 THEN으로 잘못 읽어 미리 구해 둔다
      v_line_kind := CASE v_kind WHEN 'resolve_open' THEN 'open' ELSE 'decision' END;
      SELECT * INTO v_line FROM public.project_decision
       WHERE id = (v_p.after_json->>'line_id')::uuid AND owner_id = v_uid AND project_id = v_p.target_id
       FOR UPDATE;
      IF NOT FOUND OR v_line.status <> 'active' OR v_line.version IS DISTINCT FROM v_p.base_version
         OR v_line.kind <> v_line_kind THEN
        DELETE FROM public.approval_event WHERE id = v_event;
        UPDATE public.change_proposal SET status = 'conflict' WHERE id = v_p.id;
        RETURN jsonb_build_object('result', 'conflict', 'current_version', v_line.version);
      END IF;
    END IF;

    -- 나온 회의(기록이 지워졌으면 제목만), 근거 문장, 보관 기한
    SELECT r.id INTO v_record FROM public.source_record r
     WHERE r.id = (v_p.after_json->>'record_id')::uuid AND r.owner_id = v_uid;
    v_title := left(nullif(btrim(coalesce(v_p.after_json->>'record_title', '')), ''), 200);
    v_at := coalesce((v_p.after_json->>'record_at')::timestamptz, now());
    SELECT coalesce(e.quote, public.wb_evidence_quote(e.transcript_version_id, e.segment_ref -> 'idx')) INTO v_quote
      FROM public.evidence_link e
     WHERE e.proposal_id = v_p.id AND e.owner_id = v_uid
     ORDER BY e.created_at
     LIMIT 1;
    SELECT now() + make_interval(years => coalesce(s.retention_knowledge_years, 3)) INTO v_expires
      FROM public.settings s WHERE s.user_id = v_uid;
    v_expires := coalesce(v_expires, now() + interval '3 years');

    -- 새 줄(해결·바꿈이면 결정, 새 미결이면 미결)
    INSERT INTO public.project_decision (owner_id, project_id, kind, body, source_record_id, meeting_title, decided_at,
                                         quote, applied_by, proposal_id, retention_expires_at)
    VALUES (v_uid, v_p.target_id, CASE WHEN v_kind = 'new_open' THEN 'open' ELSE 'decision' END, v_body,
            v_record, v_title, v_at, left(v_quote, 300), 'ai-approved', v_p.id, v_expires)
    RETURNING id INTO v_next;

    -- 지난 회의 정리(catchup)의 이력: 새 줄 앞에 옛 줄을 최신부터 거꾸로 이어 붙인다(오래된 것 → … → 새 줄)
    FOR v_h IN
      SELECT h.value FROM jsonb_array_elements(
        CASE WHEN jsonb_typeof(v_p.after_json->'history') = 'array' THEN v_p.after_json->'history' ELSE '[]'::jsonb END
      ) WITH ORDINALITY AS h(value, n)
      ORDER BY h.n DESC
    LOOP
      IF coalesce(v_h->>'kind', '') NOT IN ('decision', 'open') OR char_length(btrim(coalesce(v_h->>'body', ''))) NOT BETWEEN 1 AND 300 THEN
        RAISE EXCEPTION 'WB400: 결정 이력 모양이 올바르지 않습니다' USING ERRCODE = '22023';
      END IF;
      INSERT INTO public.project_decision (owner_id, project_id, kind, body, status, next_id, source_record_id, meeting_title,
                                           decided_at, applied_by, proposal_id, retention_expires_at)
      VALUES (v_uid, v_p.target_id, v_h->>'kind', btrim(v_h->>'body'),
              CASE WHEN v_h->>'kind' = 'open' THEN 'resolved' ELSE 'replaced' END, v_next,
              (SELECT r.id FROM public.source_record r WHERE r.id = (v_h->>'record_id')::uuid AND r.owner_id = v_uid),
              left(nullif(btrim(coalesce(v_h->>'record_title', '')), ''), 200),
              coalesce((v_h->>'at')::timestamptz, v_at), 'ai-approved', v_p.id, v_expires)
      RETURNING id INTO v_next;
    END LOOP;

    -- 대상 줄은 가장 오래된 새 줄(이력이 없으면 새 줄)을 가리키며 물러난다
    IF v_kind IN ('resolve_open', 'replace_decision') THEN
      UPDATE public.project_decision
         SET status = CASE v_kind WHEN 'resolve_open' THEN 'resolved' ELSE 'replaced' END,
             next_id = v_next, version = version + 1
       WHERE id = v_line.id;
    END IF;
    -- 결정은 버전 칸이 없어 applied_version은 비운다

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

-- ── ⑤ 서랍 [고치기] ──
-- 글을 주면 새 줄(직접 고침)을 넣고 옛 줄은 바뀜으로, null이면 지움. 본 버전(p_base_version)이 지금 버전과 다르거나
-- 이미 지금 줄이 아니면(다른 기기에서 먼저 고치거나 제안을 승인함) 쓰지 않고 conflict를 돌려준다
CREATE OR REPLACE FUNCTION public.wb_edit_decision(p_id uuid, p_body text, p_base_version int)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
  v_uid uuid := auth.uid();
  v_line public.project_decision%ROWTYPE;
  v_archived timestamptz;
  v_body text := btrim(p_body);
  v_new uuid;
BEGIN
  IF v_uid IS NULL THEN
    RAISE EXCEPTION 'WB401: 로그인이 필요합니다' USING ERRCODE = '28000';
  END IF;
  IF p_body IS NOT NULL AND char_length(v_body) NOT BETWEEN 1 AND 300 THEN
    RAISE EXCEPTION 'WB400: 글은 1~300자로 적어 주세요' USING ERRCODE = '22023';
  END IF;

  SELECT * INTO v_line FROM public.project_decision WHERE id = p_id AND owner_id = v_uid FOR UPDATE;
  -- 남의 줄은 '없음'과 똑같이 답한다
  IF NOT FOUND THEN
    RAISE EXCEPTION 'WB404: 결정을 찾을 수 없습니다' USING ERRCODE = 'P0002';
  END IF;
  SELECT archived_at INTO v_archived FROM public.project WHERE id = v_line.project_id;
  IF v_archived IS NOT NULL THEN
    RAISE EXCEPTION 'WB409: 아카이브한 프로젝트는 고칠 수 없습니다' USING ERRCODE = '40001';
  END IF;
  IF v_line.status <> 'active' OR v_line.version <> p_base_version THEN
    RETURN jsonb_build_object('result', 'conflict', 'current_version', v_line.version, 'status', v_line.status);
  END IF;

  IF p_body IS NULL THEN
    UPDATE public.project_decision SET status = 'deleted', version = version + 1 WHERE id = v_line.id;
    INSERT INTO public.activity_log (owner_id, entity_type, entity_id, action, actor)
    VALUES (v_uid, 'project_decision', v_line.id, 'deleted', 'user');
    RETURN jsonb_build_object('result', 'deleted');
  END IF;
  IF v_body = v_line.body THEN
    RETURN jsonb_build_object('result', 'unchanged', 'id', v_line.id);
  END IF;

  -- 회의·근거·보관 기한은 이어받는다(무엇을 고쳤든 그 회의에서 나온 줄이라)
  INSERT INTO public.project_decision (owner_id, project_id, kind, body, source_record_id, meeting_title, decided_at,
                                       quote, applied_by, retention_expires_at)
  VALUES (v_uid, v_line.project_id, v_line.kind, v_body, v_line.source_record_id, v_line.meeting_title, v_line.decided_at,
          v_line.quote, 'user', v_line.retention_expires_at)
  RETURNING id INTO v_new;
  UPDATE public.project_decision SET status = 'replaced', next_id = v_new, version = version + 1 WHERE id = v_line.id;
  INSERT INTO public.activity_log (owner_id, entity_type, entity_id, action, actor)
  VALUES (v_uid, 'project_decision', v_new, 'edited', 'user');
  RETURN jsonb_build_object('result', 'saved', 'id', v_new);
END;
$$;
REVOKE ALL ON FUNCTION public.wb_edit_decision(uuid, text, int) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.wb_edit_decision(uuid, text, int) TO authenticated;

-- ── ⑥ 백업 표 목록(0013 그대로 + project_decision. 복원은 제약 없이 옮겨 담으므로 순서는 읽기 편하게) ──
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
    'deletion_request','tombstone','project_decision'];
$$;
REVOKE ALL ON FUNCTION public.wb_backup_tables() FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.wb_backup_tables() TO service_role;
