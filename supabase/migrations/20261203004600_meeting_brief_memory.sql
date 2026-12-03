-- 0046 회의 전 브리핑: 같은 제목 회의 → 프로젝트 기억(DEC-114, 2026-12-03 사용자 결정 '짐작 + 한 번 고르면 기억', Design §3.22)
-- 오늘 탭 '회의 전 브리핑'은 오늘 캘린더 일정이 어느 프로젝트 회의인지 짐작해 그 프로젝트의 할 일·결정을 모아 보여 준다.
-- 짐작이 틀렸거나 못 찾았을 때 사용자가 프로젝트를 고르면 같은 제목 회의에 기억한다(다음 회의부터 바로 보여 줌).
-- ① 일정 제목은 서버에 저장하지 않는다(§3.16 '일정은 서버에 저장하지 않음' 유지). 앱·웹이 제목을 다듬은 뒤
--    (앞뒤 공백 없애기·여러 칸 공백을 한 칸으로·소문자) SHA-256(16진수 64자)만 보낸다.
-- ② project_id·area_id 둘 다 비면 '프로젝트 회의가 아니에요 · 브리핑 안 보기'. 둘 다 채울 수는 없다.
-- ③ 사용자 설정 성격이라 앱·웹이 RLS로 직접 쓴다(내 행만, 내 프로젝트·반복실행만 가리킬 수 있음).
--    지우기 권한은 두지 않는다 — 다시 고르면 덮어쓰고, 프로젝트·반복실행을 지우면 함께 지워진다(보관은 앱이 무시).
-- ④ 백업 표 목록(wb_backup_tables)에는 넣지 않는다(다시 고르면 되는 기억). 계정을 지우면 함께 지워진다.
-- 다시 실행해도 같은 결과로 쓴다(IF NOT EXISTS, 정책은 있으면 건너뜀).

CREATE TABLE IF NOT EXISTS public.meeting_brief_memory (
  owner_id   uuid NOT NULL DEFAULT auth.uid() REFERENCES public.app_user(id) ON DELETE CASCADE,
  title_hash text NOT NULL CHECK (title_hash ~ '^[0-9a-f]{64}$'),
  project_id uuid REFERENCES public.project(id) ON DELETE CASCADE,
  area_id    uuid REFERENCES public.area(id) ON DELETE CASCADE,
  updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (owner_id, title_hash),
  CONSTRAINT meeting_brief_memory_one_place CHECK (project_id IS NULL OR area_id IS NULL)
);
-- 프로젝트·반복실행을 지울 때 함께 지우는 쪽 찾기용
CREATE INDEX IF NOT EXISTS meeting_brief_memory_project_idx ON public.meeting_brief_memory (project_id) WHERE project_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS meeting_brief_memory_area_idx ON public.meeting_brief_memory (area_id) WHERE area_id IS NOT NULL;

-- 고친 시각은 서버 시계로(앱 시계가 틀려도 '최근 고른 것' 순서가 맞게)
CREATE OR REPLACE FUNCTION public.wb_brief_memory_touch()
RETURNS TRIGGER
LANGUAGE plpgsql
SET search_path = ''
AS $$
BEGIN
  NEW.updated_at := now();
  RETURN NEW;
END;
$$;
REVOKE ALL ON FUNCTION public.wb_brief_memory_touch() FROM PUBLIC, anon, authenticated;
DROP TRIGGER IF EXISTS wb_brief_memory_touch ON public.meeting_brief_memory;
CREATE TRIGGER wb_brief_memory_touch BEFORE INSERT OR UPDATE ON public.meeting_brief_memory
  FOR EACH ROW EXECUTE FUNCTION public.wb_brief_memory_touch();

ALTER TABLE public.meeting_brief_memory ENABLE ROW LEVEL SECURITY;
DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_policies WHERE schemaname = 'public' AND tablename = 'meeting_brief_memory' AND policyname = 'own_select') THEN
    CREATE POLICY own_select ON public.meeting_brief_memory FOR SELECT TO authenticated
      USING (owner_id = (SELECT auth.uid()));
  END IF;
  -- 가리키는 프로젝트·반복실행도 내 것이어야 한다(외래 키는 RLS를 보지 않아서 남의 번호도 통과하므로)
  IF NOT EXISTS (SELECT 1 FROM pg_policies WHERE schemaname = 'public' AND tablename = 'meeting_brief_memory' AND policyname = 'own_insert') THEN
    CREATE POLICY own_insert ON public.meeting_brief_memory FOR INSERT TO authenticated
      WITH CHECK (
        owner_id = (SELECT auth.uid())
        AND (meeting_brief_memory.project_id IS NULL OR EXISTS (
          SELECT 1 FROM public.project p WHERE p.id = meeting_brief_memory.project_id AND p.owner_id = (SELECT auth.uid())))
        AND (meeting_brief_memory.area_id IS NULL OR EXISTS (
          SELECT 1 FROM public.area a WHERE a.id = meeting_brief_memory.area_id AND a.owner_id = (SELECT auth.uid())))
      );
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_policies WHERE schemaname = 'public' AND tablename = 'meeting_brief_memory' AND policyname = 'own_update') THEN
    CREATE POLICY own_update ON public.meeting_brief_memory FOR UPDATE TO authenticated
      USING (owner_id = (SELECT auth.uid()))
      WITH CHECK (
        owner_id = (SELECT auth.uid())
        AND (meeting_brief_memory.project_id IS NULL OR EXISTS (
          SELECT 1 FROM public.project p WHERE p.id = meeting_brief_memory.project_id AND p.owner_id = (SELECT auth.uid())))
        AND (meeting_brief_memory.area_id IS NULL OR EXISTS (
          SELECT 1 FROM public.area a WHERE a.id = meeting_brief_memory.area_id AND a.owner_id = (SELECT auth.uid())))
      );
  END IF;
END
$$;
GRANT SELECT, INSERT, UPDATE ON public.meeting_brief_memory TO authenticated;
GRANT SELECT ON public.meeting_brief_memory TO service_role;
