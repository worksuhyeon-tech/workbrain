-- P1.5 실측: 회의 전 브리핑 '같은 제목 회의 → 프로젝트' 기억(DEC-114, 마이그레이션 0046) — DB 계층
-- 실행: Supabase SQL(서비스 권한, postgres)에서 통째로 실행. 끝에서 결과를 담은 예외를 일으켜 모든 변경(합성 계정 포함)을 되돌린다.
--   반영 전 시험은 0046 본문을 이 파일 앞에 붙여 한 번에 실행한다(같이 되돌려져 서버에 남지 않음).
-- 사용자는 합성 계정 A·B(@example.test). 제목 해시는 합성 값(실제 일정 제목 아님).
-- 결과: 'P1RESULT' 예외 메시지의 줄마다 PASS/FAIL.
do $$
declare
  A uuid := '00000000-0000-4000-a000-0000000046a1';
  B uuid := '00000000-0000-4000-a000-0000000046b1';
  h1 text := repeat('a1', 32);
  h2 text := repeat('b2', 32);
  h3 text := repeat('c3', 32);
  wsA uuid; wsB uuid; pA uuid; aA uuid; pB uuid; n int; v_err text; r record;
  res text[] := '{}';
begin
  -- ── 0. 시드 ──
  insert into auth.users (id, aud, role, email, created_at, updated_at) values
    (A, 'authenticated', 'authenticated', 'p1-brief-a@example.test', now(), now()),
    (B, 'authenticated', 'authenticated', 'p1-brief-b@example.test', now(), now());
  insert into public.app_user (id, email) values (A, 'p1-brief-a@example.test'), (B, 'p1-brief-b@example.test') on conflict (id) do nothing;
  select id into wsA from public.workspace where owner_id = A limit 1;
  if wsA is null then insert into public.workspace (owner_id, name) values (A, '본업') returning id into wsA; end if;
  select id into wsB from public.workspace where owner_id = B limit 1;
  if wsB is null then insert into public.workspace (owner_id, name) values (B, '본업') returning id into wsB; end if;

  perform set_config('request.jwt.claims', json_build_object('sub', B, 'role', 'authenticated')::text, true);
  set local role authenticated;
  insert into public.project (workspace_id, name) values (wsB, 'B의 프로젝트') returning id into pB;
  reset role;

  perform set_config('request.jwt.claims', json_build_object('sub', A, 'role', 'authenticated')::text, true);
  set local role authenticated;
  insert into public.project (workspace_id, name) values (wsA, '합성 브리핑 프로젝트') returning id into pA;
  insert into public.area (workspace_id, name) values (wsA, '합성 주간 보고') returning id into aA;

  -- ── 1. 내 기억 쓰기 ──
  insert into public.meeting_brief_memory (title_hash) values (h1);
  select * into r from public.meeting_brief_memory where title_hash = h1;
  res := res || format('%s 브리핑 안 보기 = 둘 다 빈 기억 (주인 %s)',
    case when r.owner_id = A and r.project_id is null and r.area_id is null then 'PASS' else 'FAIL' end, r.owner_id = A);

  insert into public.meeting_brief_memory (title_hash, project_id, updated_at) values (h2, pA, '2020-01-01');
  select * into r from public.meeting_brief_memory where title_hash = h2;
  res := res || format('%s 내 프로젝트 기억, 고친 시각은 서버 시계 (%s)',
    case when r.project_id = pA and r.updated_at = now() then 'PASS' else 'FAIL' end, r.updated_at);

  -- 앱이 쓰는 덮어쓰기(insert … on conflict do update)
  insert into public.meeting_brief_memory (title_hash, project_id, area_id) values (h2, null, aA)
    on conflict (owner_id, title_hash) do update set project_id = excluded.project_id, area_id = excluded.area_id;
  select count(*) into n from public.meeting_brief_memory where title_hash = h2 and area_id = aA and project_id is null;
  res := res || format('%s 같은 제목을 다시 고르면 덮어씀 → 반복실행 (%s줄)', case when n = 1 then 'PASS' else 'FAIL' end, n);

  -- ── 2. 막는 것 ──
  v_err := null;
  begin
    insert into public.meeting_brief_memory (title_hash, project_id) values (h3, pB);
  exception when others then v_err := sqlstate;
  end;
  res := res || format('%s 남의 프로젝트는 못 가리킴 (%s)', case when v_err = '42501' then 'PASS' else 'FAIL' end, coalesce(v_err, '허용됨'));

  v_err := null;
  begin
    insert into public.meeting_brief_memory (title_hash, project_id, area_id) values (h3, pA, aA);
  exception when others then v_err := sqlstate;
  end;
  res := res || format('%s 프로젝트·반복실행 둘 다는 거부 (%s)', case when v_err = '23514' then 'PASS' else 'FAIL' end, coalesce(v_err, '허용됨'));

  v_err := null;
  begin
    insert into public.meeting_brief_memory (title_hash) values ('제목 그대로');
  exception when others then v_err := sqlstate;
  end;
  res := res || format('%s 해시가 아닌 제목은 거부 (%s)', case when v_err = '23514' then 'PASS' else 'FAIL' end, coalesce(v_err, '허용됨'));

  v_err := null;
  begin
    insert into public.meeting_brief_memory (owner_id, title_hash) values (B, h3);
  exception when others then v_err := sqlstate;
  end;
  res := res || format('%s 남의 이름으로 못 씀 (%s)', case when v_err = '42501' then 'PASS' else 'FAIL' end, coalesce(v_err, '허용됨'));

  v_err := null;
  begin
    delete from public.meeting_brief_memory where title_hash = h1;
  exception when others then v_err := sqlstate;
  end;
  res := res || format('%s 앱은 지우기 권한 없음 (%s)', case when v_err = '42501' then 'PASS' else 'FAIL' end, coalesce(v_err, '허용됨'));
  reset role;

  -- ── 3. 남은 못 봄·못 고침 ──
  perform set_config('request.jwt.claims', json_build_object('sub', B, 'role', 'authenticated')::text, true);
  set local role authenticated;
  select count(*) into n from public.meeting_brief_memory;
  update public.meeting_brief_memory set project_id = null, area_id = null where title_hash = h2;
  reset role;
  res := res || format('%s B는 A의 기억을 못 봄 (%s줄)', case when n = 0 then 'PASS' else 'FAIL' end, n);
  select count(*) into n from public.meeting_brief_memory where owner_id = A and title_hash = h2 and area_id = aA;
  res := res || format('%s B는 A의 기억을 못 고침 (%s줄 그대로)', case when n = 1 then 'PASS' else 'FAIL' end, n);

  -- ── 4. 프로젝트·반복실행을 지우면 함께 지워짐 ──
  insert into public.meeting_brief_memory (owner_id, title_hash, project_id) values (A, h3, pA);
  delete from public.project where id = pA;
  delete from public.area where id = aA;
  select count(*) into n from public.meeting_brief_memory where owner_id = A and title_hash in (h2, h3);
  res := res || format('%s 지운 곳의 기억도 지워짐 (남은 %s줄)', case when n = 0 then 'PASS' else 'FAIL' end, n);

  raise exception 'P1RESULT%', E'\n' || array_to_string(res, E'\n');
end
$$;
