-- 0048 Claude 커넥터 접근 기록(DEC-116·DEC-120, 2026-12-08 사용자 승인, Design §4.8.5)
-- Claude MCP 함수(`mcp`)가 도구를 부를 때마다 한 줄 남긴다. 'Claude 연결' 칸(웹 설정·앱 더보기)의 '마지막 사용'과
-- G4 점검(언제 무엇을 했나)에 쓴다.
-- ① 내용은 남기지 않는다: 할 일 제목·검색어·돌려준 글 없이 시각·도구·성공 여부·넣은 할 일 번호·오류 코드만(§8.2 로그 최소).
-- ② 함수는 서버 키가 아니라 Claude가 받은 사용자 열쇠로 넣는다(RLS로 내 행만). 고치기·지우기 권한은 두지 않는다 — 기록이라서.
-- ③ 넣은 할 일을 지우면 번호만 비운다. 계정을 지우면 함께 지워진다. 백업 표 목록(wb_backup_tables)에는 넣지 않는다(기록).
-- 다시 실행해도 같은 결과로 쓴다(IF NOT EXISTS, 정책은 있으면 건너뜀).

CREATE TABLE IF NOT EXISTS public.mcp_call (
  id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  owner_id   uuid NOT NULL DEFAULT auth.uid() REFERENCES public.app_user(id) ON DELETE CASCADE,
  called_at  timestamptz NOT NULL DEFAULT now(),
  tool       text NOT NULL CHECK (tool IN ('list_places', 'add_task', 'today_tasks', 'find_tasks')),
  ok         boolean NOT NULL,
  task_id    uuid REFERENCES public.task(id) ON DELETE SET NULL,
  error_code text CHECK (error_code IS NULL OR char_length(error_code) <= 40)
);
-- '마지막 사용' = 내 최신 한 줄
CREATE INDEX IF NOT EXISTS mcp_call_owner_called_idx ON public.mcp_call (owner_id, called_at DESC);
-- 할 일을 지울 때 번호를 비우는 쪽 찾기용
CREATE INDEX IF NOT EXISTS mcp_call_task_idx ON public.mcp_call (task_id) WHERE task_id IS NOT NULL;

-- 시각은 서버 시계로(보내는 쪽이 정하지 못하게)
CREATE OR REPLACE FUNCTION public.wb_mcp_call_stamp()
RETURNS TRIGGER
LANGUAGE plpgsql
SET search_path = ''
AS $$
BEGIN
  NEW.called_at := now();
  RETURN NEW;
END;
$$;
REVOKE ALL ON FUNCTION public.wb_mcp_call_stamp() FROM PUBLIC, anon, authenticated;
DROP TRIGGER IF EXISTS wb_mcp_call_stamp ON public.mcp_call;
CREATE TRIGGER wb_mcp_call_stamp BEFORE INSERT ON public.mcp_call
  FOR EACH ROW EXECUTE FUNCTION public.wb_mcp_call_stamp();

ALTER TABLE public.mcp_call ENABLE ROW LEVEL SECURITY;
DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_policies WHERE schemaname = 'public' AND tablename = 'mcp_call' AND policyname = 'own_select') THEN
    CREATE POLICY own_select ON public.mcp_call FOR SELECT TO authenticated
      USING (owner_id = (SELECT auth.uid()));
  END IF;
  -- 가리키는 할 일도 내 것이어야 한다(외래 키는 RLS를 보지 않아서 남의 번호도 통과하므로)
  IF NOT EXISTS (SELECT 1 FROM pg_policies WHERE schemaname = 'public' AND tablename = 'mcp_call' AND policyname = 'own_insert') THEN
    CREATE POLICY own_insert ON public.mcp_call FOR INSERT TO authenticated
      WITH CHECK (
        owner_id = (SELECT auth.uid())
        AND (mcp_call.task_id IS NULL OR EXISTS (
          SELECT 1 FROM public.task t WHERE t.id = mcp_call.task_id AND t.owner_id = (SELECT auth.uid())))
      );
  END IF;
END
$$;
REVOKE ALL ON public.mcp_call FROM anon, authenticated;
GRANT SELECT ON public.mcp_call TO authenticated;
GRANT INSERT (tool, ok, task_id, error_code) ON public.mcp_call TO authenticated;
