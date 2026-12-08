-- Claude 커넥터 접근 기록(DEC-116·DEC-120, 마이그레이션 0048) — DB 계층
-- 실행: Supabase SQL(서비스 권한, postgres)에서 통째로 실행. 끝에서 결과를 담은 예외를 일으켜 모든 변경(합성 계정 포함)을 되돌린다.
--   반영 전 시험은 0048 본문을 이 파일 앞에 붙여 한 번에 실행한다(같이 되돌려져 서버에 남지 않음).
-- 사용자는 합성 계정 A·B(@example.test). MCP 함수처럼 OAuth 열쇠(client_id 있음)로 들어온 것으로 흉내 낸다 — RLS는 같다.
-- 결과: 'P1RESULT' 예외 메시지의 줄마다 PASS/FAIL.
do $$
declare
  A uuid := '00000000-0000-4000-a000-0000000048a1';
  B uuid := '00000000-0000-4000-a000-0000000048b1';
  tA uuid; tB uuid; cA uuid; n int; ok boolean; r record;
  res text[] := '{}';
begin
  -- ── 0. 시드 ──
  insert into auth.users (id, aud, role, email, created_at, updated_at) values
    (A, 'authenticated', 'authenticated', 'p1-mcp-a@example.test', now(), now()),
    (B, 'authenticated', 'authenticated', 'p1-mcp-b@example.test', now(), now());
  insert into public.app_user (id, email) values (A, 'p1-mcp-a@example.test'), (B, 'p1-mcp-b@example.test') on conflict (id) do nothing;

  perform set_config('request.jwt.claims', json_build_object('sub', B, 'role', 'authenticated', 'client_id', 'claude-test')::text, true);
  set local role authenticated;
  insert into public.task (title) values ('합성 B 할 일') returning id into tB;
  insert into public.mcp_call (tool, ok) values ('today_tasks', true);
  reset role;

  perform set_config('request.jwt.claims', json_build_object('sub', A, 'role', 'authenticated', 'client_id', 'claude-test')::text, true);
  set local role authenticated;
  insert into public.task (title) values ('합성 A 할 일') returning id into tA;

  -- ── 1. 내 기록 넣기·읽기 ──
  insert into public.mcp_call (tool, ok, task_id) values ('add_task', true, tA) returning id into cA;
  select * into r from public.mcp_call where id = cA;
  res := res || format('%s 내 기록 넣기 (주인 A %s, 시각 서버 %s)',
    case when r.owner_id = A and r.called_at > now() - interval '1 minute' then 'PASS' else 'FAIL' end, r.owner_id = A, r.called_at);
  insert into public.mcp_call (tool, ok, error_code) values ('find_tasks', false, 'place_ambiguous');
  select count(*) into n from public.mcp_call;
  res := res || format('%s 내 기록만 보임 (%s줄, B 것 안 보임)', case when n = 2 then 'PASS' else 'FAIL' end, n);

  -- ── 2. 막혀야 하는 것 ──
  begin
    insert into public.mcp_call (tool, ok, task_id) values ('add_task', true, tB);
    res := res || 'FAIL 남의 할 일 번호로 기록 못 넣음 (통과됨)';
  exception when others then
    res := res || format('%s 남의 할 일 번호로 기록 못 넣음 (%s)', case when sqlstate = '42501' then 'PASS' else 'FAIL' end, sqlerrm);
  end;
  begin
    insert into public.mcp_call (owner_id, tool, ok) values (B, 'add_task', true);
    res := res || 'FAIL 주인을 남으로 못 정함 (통과됨)';
  exception when others then
    res := res || format('%s 주인을 남으로 못 정함 (%s)', case when sqlstate = '42501' then 'PASS' else 'FAIL' end, sqlerrm);
  end;
  begin
    insert into public.mcp_call (called_at, tool, ok) values (now() - interval '9 days', 'add_task', true);
    res := res || 'FAIL 시각을 보내는 쪽이 못 정함 (통과됨)';
  exception when others then
    res := res || format('%s 시각을 보내는 쪽이 못 정함 (%s)', case when sqlstate = '42501' then 'PASS' else 'FAIL' end, sqlerrm);
  end;
  begin
    insert into public.mcp_call (tool, ok) values ('delete_task', true);
    res := res || 'FAIL 없는 도구 이름 거절 (통과됨)';
  exception when others then
    res := res || format('%s 없는 도구 이름 거절 (%s)', case when sqlstate = '23514' then 'PASS' else 'FAIL' end, sqlerrm);
  end;
  begin
    update public.mcp_call set ok = false where id = cA;
    res := res || 'FAIL 기록 고치기 막힘 (통과됨)';
  exception when others then
    res := res || format('%s 기록 고치기 막힘 (%s)', case when sqlstate = '42501' then 'PASS' else 'FAIL' end, sqlerrm);
  end;
  begin
    delete from public.mcp_call where id = cA;
    res := res || 'FAIL 기록 지우기 막힘 (통과됨)';
  exception when others then
    res := res || format('%s 기록 지우기 막힘 (%s)', case when sqlstate = '42501' then 'PASS' else 'FAIL' end, sqlerrm);
  end;

  -- ── 3. 할 일을 지우면 번호만 비움 ──
  delete from public.task where id = tA;
  select task_id is null into ok from public.mcp_call where id = cA;
  res := res || format('%s 넣은 할 일을 지우면 기록은 남고 번호만 비움 (%s)', case when ok then 'PASS' else 'FAIL' end, ok);
  reset role;

  -- ── 4. 로그인 안 한 요청 ──
  perform set_config('request.jwt.claims', json_build_object('role', 'anon')::text, true);
  set local role anon;
  begin
    select count(*) into n from public.mcp_call;
    res := res || format('FAIL 로그인 안 하면 못 읽음 (%s줄 읽힘)', n);
  exception when others then
    res := res || format('%s 로그인 안 하면 못 읽음 (%s)', case when sqlstate = '42501' then 'PASS' else 'FAIL' end, sqlerrm);
  end;
  reset role;

  raise exception 'P1RESULT%', E'\n' || array_to_string(res, E'\n');
end
$$;
