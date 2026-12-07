-- 0047 회의 때 다시(보류)(DEC-115, 2026-12-07 사용자 결정 '전부 추천대로', Design §3.23)
-- 회의가 다시 잡혀야 정할 수 있는 일(예: 무기한 연기된 팔로업)은 새 날짜가 아니라 '그 프로젝트 회의 때 다시 꺼내기'로 정한다.
-- ① task.held_at·hold_note: 보류한 때와 그때 적은 것(무엇이 정해졌나, 200자). 앱 비서 결정 카드에서만 쓴다 — 기한·시각·알림을 함께 지운다.
--    오늘 탭·다음 7일은 기한으로 고르므로 보류한 일은 저절로 빠지고, 브리핑 '정할 것'·모든 할 일 '보류 N'에 나온다.
-- ② task_decision.kind에 'hold'. wb_task_decide가 받는다(곳이 있고, 하위·반복이 아닌 할 일만 — 앱의 칩이 보이는 조건과 같다).
-- ③ 트리거: 기한(날짜·시각)이 생기거나 끝내면 보류를 비운다. 앱·웹 어디서 고쳐도 같게 — 따로 [보류 풀기] 버튼이 없다.
--    상위 보류가 풀려도 하위는 그대로 둔다(하위는 따로 기한을 정할 때 풀림). 보류가 없으면 메모도 없다.
-- 보류는 미룬 횟수에 세지 않는다: wb_task_defer_counts는 앞뒤 이력에 기한이 둘 다 있을 때만 세는데, 보류는 기한을 지우므로 그대로 맞다.

-- ① 칸
ALTER TABLE public.task ADD COLUMN IF NOT EXISTS held_at timestamptz;
ALTER TABLE public.task ADD COLUMN IF NOT EXISTS hold_note text;
DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'task_hold_note_len' AND conrelid = 'public.task'::regclass) THEN
    ALTER TABLE public.task ADD CONSTRAINT task_hold_note_len CHECK (hold_note IS NULL OR char_length(hold_note) <= 200);
  END IF;
END;
$$;
-- 앱·웹은 고치기만(새 할 일은 보류로 만들지 않는다)
GRANT UPDATE (held_at, hold_note) ON public.task TO authenticated;

-- ② 결정 종류에 보류
ALTER TABLE public.task_decision DROP CONSTRAINT IF EXISTS task_decision_kind_check;
ALTER TABLE public.task_decision ADD CONSTRAINT task_decision_kind_check
  CHECK (kind IN ('start', 'split', 'later', 'wait', 'drop', 'done', 'hold'));

-- 0045 본문에 'hold'와 그 조건만 더함
CREATE OR REPLACE FUNCTION public.wb_task_decide(p_task_id uuid, p_kind text)
RETURNS uuid
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
  v_uid uuid := auth.uid();
  v_t   public.task%ROWTYPE;
  v_id  uuid;
BEGIN
  IF v_uid IS NULL THEN
    RAISE EXCEPTION 'WB401: 로그인이 필요해요' USING ERRCODE = '42501';
  END IF;
  IF p_kind IS NULL OR p_kind NOT IN ('start', 'split', 'later', 'wait', 'done', 'hold') THEN
    RAISE EXCEPTION 'WB400: 결정 종류가 올바르지 않아요' USING ERRCODE = '22023';
  END IF;
  SELECT * INTO v_t FROM public.task t WHERE t.id = p_task_id AND t.owner_id = v_uid;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'WB404: 할 일을 찾을 수 없어요' USING ERRCODE = 'P0002';
  END IF;
  -- 보류는 그 곳의 회의 브리핑에 다시 나오므로 곳이 있어야 하고, 하위(상위 서랍에서 봄)·반복(기한이 있어야 함)은 받지 않는다
  IF p_kind = 'hold' AND (v_t.parent_id IS NOT NULL OR v_t.repeat_rule IS NOT NULL OR (v_t.project_id IS NULL AND v_t.area_id IS NULL)) THEN
    RAISE EXCEPTION 'WB400: 회의 때 다시는 프로젝트·반복실행에 속한 할 일만 정할 수 있어요' USING ERRCODE = '22023';
  END IF;
  INSERT INTO public.task_decision (owner_id, task_id, kind, defer_count, days_late)
  VALUES (v_uid, v_t.id, p_kind,
          coalesce((SELECT d.defers FROM public.wb_task_defer_counts(ARRAY[v_t.id]) d), 0),
          public.wb_task_days_late(v_t.due_date, v_t.due_time))
  RETURNING id INTO v_id;
  RETURN v_id;
END;
$$;
REVOKE ALL ON FUNCTION public.wb_task_decide(uuid, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.wb_task_decide(uuid, text) TO authenticated;

-- ③ 기한이 생기거나 끝내면 보류를 비운다
CREATE OR REPLACE FUNCTION public.wb_task_hold_clear()
RETURNS TRIGGER
LANGUAGE plpgsql
SET search_path = ''
AS $$
BEGIN
  IF NEW.held_at IS NOT NULL AND (NEW.status = 'done' OR NEW.due_date IS NOT NULL OR NEW.due_time IS NOT NULL) THEN
    NEW.held_at := NULL;
  END IF;
  IF NEW.held_at IS NULL THEN
    NEW.hold_note := NULL;
  END IF;
  RETURN NEW;
END;
$$;

CREATE OR REPLACE TRIGGER wb_task_hold_clear BEFORE INSERT OR UPDATE ON public.task
  FOR EACH ROW EXECUTE FUNCTION public.wb_task_hold_clear();
-- 트리거 전용: RPC로 직접 부르지 못하게(다른 트리거 함수와 같게)
REVOKE ALL ON FUNCTION public.wb_task_hold_clear() FROM PUBLIC, anon, authenticated;
