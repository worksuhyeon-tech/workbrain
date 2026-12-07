-- P1.5 실측: 회의 때 다시(보류)(DEC-115, 마이그레이션 0047) — DB 계층
-- 실행: Supabase SQL(서비스 권한, postgres)에서 통째로 실행. 끝에서 결과를 담은 예외를 일으켜 모든 변경(합성 계정 포함)을 되돌린다.
--   반영 전 시험은 0047 본문을 이 파일 앞에 붙여 한 번에 실행한다(같이 되돌려져 서버에 남지 않음).
-- 사용자는 합성 계정 A·B(@example.test). 지난 날수는 실제 오늘(서울) 기준이라 기한도 오늘에서 빼서 넣는다.
-- 앱이 보내는 것과 같게: 결정을 먼저 남기고(wb_task_decide), 할 일은 버전을 1 올려 held_at·hold_note를 쓰고 기한·알림을 지운다.
-- 결과: 'P1RESULT' 예외 메시지의 줄마다 PASS/FAIL.
do $$
declare
  A uuid := '00000000-0000-4000-a000-0000000047a1';
  B uuid := '00000000-0000-4000-a000-0000000047b1';
  today date := (now() at time zone 'Asia/Seoul')::date;
  wsA uuid; pA uuid; t1 uuid; k1 uuid; tRep uuid; tNone uuid; dec uuid; v int; n int; ok boolean; r record;
  res text[] := '{}';
begin
  -- ── 0. 시드 ──
  insert into auth.users (id, aud, role, email, created_at, updated_at) values
    (A, 'authenticated', 'authenticated', 'p1-hold-a@example.test', now(), now()),
    (B, 'authenticated', 'authenticated', 'p1-hold-b@example.test', now(), now());
  insert into public.app_user (id, email) values (A, 'p1-hold-a@example.test'), (B, 'p1-hold-b@example.test') on conflict (id) do nothing;
  select id into wsA from public.workspace where owner_id = A limit 1;
  if wsA is null then insert into public.workspace (owner_id, name) values (A, '본업') returning id into wsA; end if;

  perform set_config('request.jwt.claims', json_build_object('sub', A, 'role', 'authenticated')::text, true);
  set local role authenticated;
  insert into public.project (workspace_id, name) values (wsA, '합성 보류 프로젝트') returning id into pA;
  -- t1: 28일째 기다리는 팔로업 + 기한 있는 하위 하나
  insert into public.task (title, project_id, owner_kind, assignee, due_date, remind_before_min)
    values ('합성 IF 항목 받기', pA, 'other', '합성 담당', today - 28, 0) returning id into t1;
  insert into public.task (title, parent_id, due_date) values ('항목 목록 요청 메일', t1, today - 28) returning id into k1;
  insert into public.task (title, project_id, due_date, repeat_rule) values ('합성 주간 점검', pA, today - 1, 'FREQ=WEEKLY') returning id into tRep;
  insert into public.task (title, due_date) values ('곳 없는 할 일', today - 3) returning id into tNone;

  -- ── 1. 결정 남기기: 보류 ──
  dec := public.wb_task_decide(t1, 'hold');
  select * into r from public.task_decision where id = dec;
  res := res || format('%s 보류 결정 남김 (종류 %s, 지난 날 %s, 미룸 %s)',
    case when r.kind = 'hold' and r.days_late = 28 and r.defer_count = 0 and r.snapshot is null then 'PASS' else 'FAIL' end, r.kind, r.days_late, r.defer_count);
  ok := public.wb_task_decide_undo(dec);
  res := res || format('%s 보류 결정 되돌리기 (%s)', case when ok then 'PASS' else 'FAIL' end, ok);
  begin
    perform public.wb_task_decide(k1, 'hold');
    res := res || 'FAIL 하위 할 일은 보류 결정 거부 (통과됨)';
  exception when others then
    res := res || format('%s 하위 할 일은 보류 결정 거부 (%s)', case when sqlerrm like 'WB400%' then 'PASS' else 'FAIL' end, sqlerrm);
  end;
  begin
    perform public.wb_task_decide(tRep, 'hold');
    res := res || 'FAIL 반복 할 일은 보류 결정 거부 (통과됨)';
  exception when others then
    res := res || format('%s 반복 할 일은 보류 결정 거부 (%s)', case when sqlerrm like 'WB400%' then 'PASS' else 'FAIL' end, sqlerrm);
  end;
  begin
    perform public.wb_task_decide(tNone, 'hold');
    res := res || 'FAIL 곳 없는 할 일은 보류 결정 거부 (통과됨)';
  exception when others then
    res := res || format('%s 곳 없는 할 일은 보류 결정 거부 (%s)', case when sqlerrm like 'WB400%' then 'PASS' else 'FAIL' end, sqlerrm);
  end;
  dec := public.wb_task_decide(tNone, 'later');
  res := res || format('%s 다른 결정은 그대로 (%s)', case when dec is not null then 'PASS' else 'FAIL' end, dec is not null);

  -- ── 2. 앱처럼 보류: 기한·시각·알림을 지우고 held_at·hold_note를 쓴다(로그인 사용자 권한) ──
  dec := public.wb_task_decide(t1, 'hold');
  select version into v from public.task where id = t1;
  update public.task set held_at = now(), hold_note = '합성: 전세버스 쪽 무기한 연기', due_date = null, due_time = null, remind_before_min = null, version = v + 1 where id = t1;
  select version into v from public.task where id = k1;
  update public.task set held_at = now(), due_date = null, due_time = null, version = v + 1 where id = k1;
  select * into r from public.task where id = t1;
  res := res || format('%s 보류 저장 (보류 %s, 메모 %s, 기한 %s, 알림 %s)',
    case when r.held_at is not null and r.hold_note = '합성: 전세버스 쪽 무기한 연기' and r.due_date is null and r.remind_before_min is null then 'PASS' else 'FAIL' end,
    r.held_at is not null, r.hold_note, coalesce(r.due_date::text, 'NULL'), coalesce(r.remind_before_min::text, 'NULL'));
  select held_at is not null into ok from public.task where id = k1;
  res := res || format('%s 하위도 보류 (%s)', case when ok then 'PASS' else 'FAIL' end, ok);
  begin
    update public.task set hold_note = repeat('가', 201), version = r.version + 1 where id = t1;
    res := res || 'FAIL 메모 200자 넘으면 거부 (통과됨)';
  exception when others then
    res := res || format('%s 메모 200자 넘으면 거부 (%s)', case when sqlstate = '23514' then 'PASS' else 'FAIL' end, sqlstate);
  end;
  select d.defers into n from public.wb_task_defer_counts(array[t1]) d;
  res := res || format('%s 보류는 미룬 횟수에 안 셈 (%s)', case when n = 0 then 'PASS' else 'FAIL' end, n);

  -- ── 3. 기한을 정하면 풀림(상위만), 하위는 그대로 ──
  select version into v from public.task where id = t1;
  update public.task set due_date = today + 3, version = v + 1 where id = t1;
  select * into r from public.task where id = t1;
  res := res || format('%s 기한을 정하면 보류·메모 비움 (보류 %s, 메모 %s)',
    case when r.held_at is null and r.hold_note is null then 'PASS' else 'FAIL' end, r.held_at is not null, coalesce(r.hold_note, 'NULL'));
  select held_at is not null into ok from public.task where id = k1;
  res := res || format('%s 상위가 풀려도 하위 보류는 그대로 (%s)', case when ok then 'PASS' else 'FAIL' end, ok);
  select d.defers into n from public.wb_task_defer_counts(array[t1]) d;
  res := res || format('%s 보류 뒤 새 기한도 미룬 횟수에 안 셈 (%s)', case when n = 0 then 'PASS' else 'FAIL' end, n);

  -- ── 4. 시각만 정해도 풀림, 끝내도 풀림, 보류 없이 메모만은 안 남음 ──
  select version into v from public.task where id = t1;
  update public.task set held_at = now(), hold_note = '다시 보류', due_date = null, version = v + 1 where id = t1;
  select version into v from public.task where id = t1;
  update public.task set due_time = now() + interval '1 day', version = v + 1 where id = t1;
  select held_at is null into ok from public.task where id = t1;
  res := res || format('%s 시각만 정해도 풀림 (%s)', case when ok then 'PASS' else 'FAIL' end, ok);
  select version into v from public.task where id = t1;
  update public.task set held_at = now(), hold_note = '또 보류', due_date = null, due_time = null, version = v + 1 where id = t1;
  select version into v from public.task where id = t1;
  update public.task set status = 'done', version = v + 1 where id = t1;
  select * into r from public.task where id = t1;
  res := res || format('%s 끝내면 풀림 (보류 %s, 메모 %s)', case when r.held_at is null and r.hold_note is null then 'PASS' else 'FAIL' end, r.held_at is not null, coalesce(r.hold_note, 'NULL'));
  select version into v from public.task where id = tNone;
  update public.task set hold_note = '보류 없이 메모만', version = v + 1 where id = tNone;
  select hold_note is null into ok from public.task where id = tNone;
  res := res || format('%s 보류 없이 메모만은 안 남음 (%s)', case when ok then 'PASS' else 'FAIL' end, ok);
  -- 계속 보류: held_at만 지금으로 다시(메모 고침)
  select version into v from public.task where id = k1;
  update public.task set held_at = now() - interval '31 days', version = v + 1 where id = k1;
  select version into v from public.task where id = k1;
  update public.task set held_at = now(), version = v + 1 where id = k1;
  select held_at > now() - interval '1 minute' into ok from public.task where id = k1;
  res := res || format('%s 계속 보류면 보류한 때를 지금으로 (%s)', case when ok then 'PASS' else 'FAIL' end, ok);
  reset role;

  -- ── 5. 남의 할 일 ──
  perform set_config('request.jwt.claims', json_build_object('sub', B, 'role', 'authenticated')::text, true);
  set local role authenticated;
  update public.task set held_at = now(), version = version + 1 where id = k1;
  get diagnostics n = row_count;
  res := res || format('%s B는 A의 할 일을 보류 못 함 (%s줄)', case when n = 0 then 'PASS' else 'FAIL' end, n);
  begin
    perform public.wb_task_decide(k1, 'hold');
    res := res || 'FAIL B는 A의 할 일 보류 결정 못 남김 (통과됨)';
  exception when others then
    res := res || format('%s B는 A의 할 일 보류 결정 못 남김 (%s)', case when sqlerrm like 'WB404%' then 'PASS' else 'FAIL' end, sqlerrm);
  end;
  reset role;

  raise exception 'P1RESULT%', E'\n' || array_to_string(res, E'\n');
end
$$;
