-- Claude 제안 → 검토함(DEC-121, 마이그레이션 0049) — DB 계층
-- 실행: Supabase SQL(서비스 권한, postgres)에서 통째로 실행. 끝에서 결과를 담은 예외를 일으켜 모든 변경(합성 계정 포함)을 되돌린다.
--   반영 전 시험은 0049 본문을 이 파일 앞에 붙여 한 번에 실행한다(같이 되돌려져 서버에 남지 않음).
-- 사용자는 합성 계정 A·B(@example.test). Claude 열쇠는 claims에 client_id를 넣어 흉내 낸다(앱 로그인 열쇠에는 없음).
-- 결과: 'P1RESULT' 예외 메시지의 줄마다 PASS/FAIL.
do $$
declare
  A uuid := '00000000-0000-4000-a000-0000000049a1';
  B uuid := '00000000-0000-4000-a000-0000000049b1';
  claudeA text; appA text; claudeB text;
  wsA uuid; wsB uuid; pA uuid; pA2 uuid; pArch uuid; pB uuid; aA uuid;
  tMove uuid; tKid uuid; tDone uuid; tConf uuid; tB uuid;
  srA uuid; tvA uuid; runA uuid; pAna uuid;
  r jsonb; r2 jsonb; prop record; t record; i int; n int; v_err text;
  res text[] := '{}';
begin
  -- ── 0. 시드 ──
  insert into auth.users (id, aud, role, email, created_at, updated_at) values
    (A, 'authenticated', 'authenticated', 'p1-suggest-a@example.test', now(), now()),
    (B, 'authenticated', 'authenticated', 'p1-suggest-b@example.test', now(), now());
  insert into public.app_user (id, email) values (A, 'p1-suggest-a@example.test'), (B, 'p1-suggest-b@example.test') on conflict (id) do nothing;
  select id into wsA from public.workspace where owner_id = A limit 1;
  if wsA is null then insert into public.workspace (owner_id, name) values (A, '본업') returning id into wsA; end if;
  select id into wsB from public.workspace where owner_id = B limit 1;
  if wsB is null then insert into public.workspace (owner_id, name) values (B, '본업') returning id into wsB; end if;
  claudeA := json_build_object('sub', A, 'role', 'authenticated', 'client_id', 'claude-test')::text;
  appA := json_build_object('sub', A, 'role', 'authenticated')::text;
  claudeB := json_build_object('sub', B, 'role', 'authenticated', 'client_id', 'claude-test')::text;

  perform set_config('request.jwt.claims', claudeB, true);
  set local role authenticated;
  insert into public.project (workspace_id, name) values (wsB, '남의 합성 프로젝트') returning id into pB;
  insert into public.task (title) values ('남의 할 일') returning id into tB;
  reset role;

  perform set_config('request.jwt.claims', appA, true);
  set local role authenticated;
  insert into public.project (workspace_id, name) values (wsA, '합성 상담 도입') returning id into pA;
  insert into public.project (workspace_id, name) values (wsA, '옮겨 갈 합성 프로젝트') returning id into pA2;
  insert into public.project (workspace_id, name) values (wsA, '보관할 합성 프로젝트') returning id into pArch;
  insert into public.area (workspace_id, name) values (wsA, '합성 주간 보고') returning id into aA;
  insert into public.task (title, due_date) values ('개인정보 검토 요청', '2026-12-10') returning id into tMove;
  insert into public.task (title, parent_id) values ('검토 양식 받기', tMove) returning id into tKid;
  insert into public.task (title, project_id, status) values ('끝낸 할 일', pA, 'done') returning id into tDone;
  insert into public.task (title, project_id) values ('충돌 시험 할 일', pA) returning id into tConf;
  reset role;
  update public.project set archived_at = now(), version = version + 1 where id = pArch;

  -- ── 1. 누가 만들 수 있나 ──
  perform set_config('request.jwt.claims', appA, true);
  set local role authenticated;
  begin
    perform public.wb_mcp_suggest(null, jsonb_build_object('title', '앱 열쇠 제안', 'project_id', pA), '근거', null);
    res := res || text 'FAIL 앱 로그인 열쇠로는 Claude 제안 못 만듦 (통과됨)';
  exception when others then
    res := res || format('%s 앱 로그인 열쇠로는 Claude 제안 못 만듦 (%s)', case when sqlstate = '42501' then 'PASS' else 'FAIL' end, sqlerrm);
  end;
  reset role;

  perform set_config('request.jwt.claims', claudeA, true);
  set local role authenticated;

  -- ── 2. 새 할 일 제안 ──
  r := public.wb_mcp_suggest(null,
    jsonb_build_object('title', '  상담 시나리오 초안 공유 ', 'project_id', pA, 'due_date', '2026-12-12', 'status', 'done', 'parent_id', tMove, 'owner_id', B),
    '32:10 시나리오 초안은 금요일까지', 'AI 상담 도입 회의 메모');
  select * into prop from public.change_proposal where id = (r ->> 'id')::uuid;
  res := res || format('%s 새 할 일 제안 만듦 (결과 %s, 출처 %s/%s, 분석 실행 비움 %s, 대기 %s)',
    case when r ->> 'result' = 'suggested' and prop.origin = 'claude' and prop.source_title = 'AI 상담 도입 회의 메모'
              and prop.analysis_run_id is null and prop.status = 'pending' and prop.target_id is null and prop.owner_id = A then 'PASS' else 'FAIL' end,
    r ->> 'result', prop.origin, prop.source_title, prop.analysis_run_id is null, prop.status);
  res := res || format('%s 허용 밖 칸은 버리고 제목은 다듬음 (%s)',
    case when not prop.after_json ?| array['status', 'parent_id', 'owner_id'] and prop.after_json ->> 'title' = '상담 시나리오 초안 공유'
              and prop.after_json ->> 'owner_kind' = 'me' and (prop.after_json ->> 'priority')::int = 2 and (prop.after_json ->> 'project_id')::uuid = pA then 'PASS' else 'FAIL' end,
    prop.after_json);
  r := public.wb_mcp_suggest(null, jsonb_build_object('title', '상담시나리오 초안공유', 'project_id', pA2), '다시 넣은 회의록', null);
  res := res || format('%s 같은 제목(띄어쓰기 무시) 새 제안은 또 만들지 않음 (%s)', case when r ->> 'result' = 'duplicate' then 'PASS' else 'FAIL' end, r);
  r := public.wb_mcp_suggest(null, jsonb_build_object('title', '견적 비교표 받기', 'area_id', aA, 'owner_kind', 'other', 'assignee', '구매 담당'), '41:05 견적은 구매 쪽에서', '  ');
  select * into prop from public.change_proposal where id = (r ->> 'id')::uuid;
  res := res || format('%s 출처 제목이 비면 ''Claude 대화'', 반복실행·팔로업 (%s · %s)',
    case when prop.source_title = 'Claude 대화' and (prop.after_json ->> 'area_id')::uuid = aA and prop.after_json ->> 'assignee' = '구매 담당' then 'PASS' else 'FAIL' end,
    prop.source_title, prop.after_json);
  begin
    perform public.wb_mcp_suggest(null, jsonb_build_object('title', '곳 없는 제안'), '근거', null);
    res := res || text 'FAIL 새 제안은 곳이 꼭 있음 (통과됨)';
  exception when others then
    res := res || format('%s 새 제안은 곳이 꼭 있음 (%s)', case when sqlstate = '22023' then 'PASS' else 'FAIL' end, sqlerrm);
  end;
  begin
    perform public.wb_mcp_suggest(null, jsonb_build_object('title', '근거 없는 제안', 'project_id', pA), ' ', null);
    res := res || text 'FAIL 근거 한 줄이 꼭 있음 (통과됨)';
  exception when others then
    res := res || format('%s 근거 한 줄이 꼭 있음 (%s)', case when sqlstate = '22023' then 'PASS' else 'FAIL' end, sqlerrm);
  end;
  begin
    perform public.wb_mcp_suggest(null, jsonb_build_object('title', '날짜 틀림', 'project_id', pA, 'due_date', '2026-13-40'), '근거', null);
    res := res || text 'FAIL 틀린 날짜 거절 (통과됨)';
  exception when others then
    res := res || format('%s 틀린 날짜 거절 (%s)', case when sqlstate = '22023' then 'PASS' else 'FAIL' end, sqlerrm);
  end;
  r := public.wb_mcp_suggest(null, jsonb_build_object('title', '보관된 곳 제안', 'project_id', pArch), '근거', null);
  r2 := public.wb_mcp_suggest(null, jsonb_build_object('title', '남의 곳 제안', 'project_id', pB), '근거', null);
  res := res || format('%s 보관된 곳·남의 곳 거절 (%s · %s)',
    case when r ->> 'result' = 'place-archived' and r2 ->> 'result' = 'not-found' then 'PASS' else 'FAIL' end, r, r2);

  -- ── 3. 있는 할 일 고치기 제안 ──
  r := public.wb_mcp_suggest(tMove, jsonb_build_object('project_id', pA, 'due_date', '2026-12-15', 'priority', 1), '12:40 보안 검토는 다음 주 월요일로', 'AI 상담 도입 회의 메모');
  select * into prop from public.change_proposal where id = (r ->> 'id')::uuid;
  select * into t from public.task where id = tMove;
  res := res || format('%s 고치기 제안 만듦 — 할 일은 그대로 (결과 %s, 기준 버전 %s=%s, 할 일 곳 %s)',
    case when r ->> 'result' = 'suggested' and prop.target_id = tMove and prop.base_version = t.version and t.project_id is null
              and prop.before_json ->> 'project_id' is null and (prop.after_json ->> 'project_id')::uuid = pA
              and prop.before_json ->> 'due_date' = '2026-12-10' and prop.after_json ->> 'due_date' = '2026-12-15'
              and prop.before_json ->> 'title' = '개인정보 검토 요청' then 'PASS' else 'FAIL' end,
    r ->> 'result', prop.base_version, t.version, t.project_id);
  r := public.wb_mcp_suggest(tMove, jsonb_build_object('title', '개인정보 검토 요청서 보내기'), '다시 넣은 회의록', null);
  res := res || format('%s 기다리는 제안이 있는 할 일은 새 제안 거절 (%s)', case when r ->> 'result' = 'pending-exists' then 'PASS' else 'FAIL' end, r);
  r := public.wb_mcp_suggest(tB, jsonb_build_object('title', '남의 것 고치기'), '근거', null);
  res := res || format('%s 남의 할 일은 없음과 같은 답 (%s)', case when r ->> 'result' = 'not-found' then 'PASS' else 'FAIL' end, r);
  r := public.wb_mcp_suggest(tDone, jsonb_build_object('title', '끝난 것 고치기'), '근거', null);
  res := res || format('%s 끝난 할 일 거절 (%s)', case when r ->> 'result' = 'task-done' then 'PASS' else 'FAIL' end, r);
  r := public.wb_mcp_suggest(tKid, jsonb_build_object('project_id', pA2), '근거', null);
  res := res || format('%s 하위 할 일의 곳은 제안 못 함 (%s)', case when r ->> 'result' = 'subtask-place' then 'PASS' else 'FAIL' end, r);
  r := public.wb_mcp_suggest(tConf, jsonb_build_object('title', '충돌 시험 할 일', 'project_id', pA), '근거', null);
  r2 := public.wb_mcp_suggest(tConf, jsonb_build_object('status', 'done'), '끝내기 시도', null);
  res := res || format('%s 바뀌는 게 없거나 끝내기만 주면 만들지 않음 (%s · %s)',
    case when r ->> 'result' = 'no-change' and r2 ->> 'result' = 'no-change' then 'PASS' else 'FAIL' end, r, r2);
  r := public.wb_mcp_suggest(tConf, jsonb_build_object('due_text', '다음 주'), '언젠가 다음 주', null);
  reset role;

  -- ── 4. 앱에서 승인 ──
  perform set_config('request.jwt.claims', appA, true);
  set local role authenticated;
  -- 새 할 일 제안 승인: 전사 근거 없이도 할 일이 된다
  select id, revision into prop from public.change_proposal where owner_id = A and dedup_key = 'claude:new:상담시나리오초안공유';
  r := public.approve_proposal(prop.id, prop.revision, 'inbox', null);
  select count(*) into n from public.task where title = '상담 시나리오 초안 공유' and project_id = pA and due_date = '2026-12-12';
  res := res || format('%s 새 할 일 제안 승인 → 제안한 곳에 할 일 (%s, %s개)', case when r ->> 'result' = 'approved' and n = 1 then 'PASS' else 'FAIL' end, r ->> 'result', n);
  -- 고치기 승인: 곳이 옮겨지고 하위가 따라감
  select id, revision into prop from public.change_proposal where owner_id = A and target_id = tMove and status = 'pending';
  r := public.approve_proposal(prop.id, prop.revision, 'inbox', null);
  select * into t from public.task where id = tMove;
  select count(*) into n from public.task where id = tKid and project_id = pA;
  res := res || format('%s 고치기 승인 → 곳·기한·중요도 반영, 하위 따라감 (%s, 곳 %s, 기한 %s, 중요도 %s, 하위 %s)',
    case when r ->> 'result' = 'approved' and t.project_id = pA and t.due_date = '2026-12-15' and t.priority = 1 and n = 1 then 'PASS' else 'FAIL' end,
    r ->> 'result', t.project_id = pA, t.due_date, t.priority, n);
  select count(*) into n from public.task_revision where task_id = tMove and actor = 'ai-approved';
  res := res || format('%s 승인한 고침은 변경 이력에 남음 (%s줄)', case when n >= 1 then 'PASS' else 'FAIL' end, n);
  -- 충돌: 제안 뒤 앱에서 고쳤으면 승인해도 반영하지 않음
  select id, revision into prop from public.change_proposal where owner_id = A and target_id = tConf and status = 'pending';
  update public.task set title = '앱에서 고친 제목', version = version + 1 where id = tConf;
  r := public.approve_proposal(prop.id, prop.revision, 'inbox', null);
  select * into t from public.task where id = tConf;
  res := res || format('%s 그사이 앱에서 고쳤으면 conflict, 할 일은 앱 값 그대로 (%s, %s, 모호한 기한 %s)',
    case when r ->> 'result' = 'conflict' and t.title = '앱에서 고친 제목' and t.due_text is null then 'PASS' else 'FAIL' end, r ->> 'result', t.title, t.due_text);
  -- 고치기 제안은 수정값을 받지 않는다(녹음 변경 제안과 같음)
  perform set_config('request.jwt.claims', claudeA, true);
  r := public.wb_mcp_suggest(tConf, jsonb_build_object('priority', 3), '중요도 낮추기', null);
  perform set_config('request.jwt.claims', appA, true);
  begin
    perform public.approve_proposal((r ->> 'id')::uuid, 0, 'inbox', '{"title":"덮어쓰기"}'::jsonb);
    res := res || text 'FAIL 고치기 제안은 수정값 거절 (통과됨)';
  exception when others then
    res := res || format('%s 고치기 제안은 수정값 거절 (%s)', case when sqlstate = '22023' then 'PASS' else 'FAIL' end, sqlerrm);
  end;
  reset role;

  -- ── 5. 녹음 분석 제안은 그대로 ──
  insert into public.source_record (owner_id, workspace_id, channel, storage_permission) values (A, wsA, 'recording', 'sample') returning id into srA;
  insert into public.transcript_version (owner_id, source_record_id, kind, content, retention_expires_at)
    values (A, srA, 'stt-original', '합성 전사', now() + interval '6 months') returning id into tvA;
  insert into public.analysis_run (owner_id, input_transcript_version_id, model_id, prompt_version, config_hash, status)
    values (A, tvA, 'test', 'v', 'h', 'done') returning id into runA;
  insert into public.change_proposal (owner_id, analysis_run_id, target_type, after_json, rationale)
    values (A, runA, 'task', '{"title":"근거 없는 녹음 후보"}', '근거') returning id into pAna;
  select origin into v_err from public.change_proposal where id = pAna;
  perform set_config('request.jwt.claims', appA, true);
  set local role authenticated;
  r := public.approve_proposal(pAna, 0, 'inbox', null);
  reset role;
  res := res || format('%s 녹음 제안은 출처 analysis, 전사 근거 없으면 그대로 막힘 (%s, %s)',
    case when v_err = 'analysis' and r ->> 'result' = 'evidence-missing' then 'PASS' else 'FAIL' end, v_err, r ->> 'result');
  begin
    insert into public.change_proposal (owner_id, target_type, after_json, rationale) values (A, 'task', '{"title":"분석 없는 녹음 후보"}', '근거');
    res := res || text 'FAIL 녹음 제안은 분석 실행이 꼭 있음 (통과됨)';
  exception when others then
    res := res || format('%s 녹음 제안은 분석 실행이 꼭 있음 (%s)', case when sqlstate = '23514' then 'PASS' else 'FAIL' end, sqlerrm);
  end;
  begin
    insert into public.change_proposal (owner_id, target_type, after_json, rationale, origin) values (A, 'task', '{"title":"출처 제목 없음"}', '근거', 'claude');
    res := res || text 'FAIL Claude 제안은 출처 제목이 꼭 있음 (통과됨)';
  exception when others then
    res := res || format('%s Claude 제안은 출처 제목이 꼭 있음 (%s)', case when sqlstate = '23514' then 'PASS' else 'FAIL' end, sqlerrm);
  end;

  -- ── 6. 쌓이는 것 막기: 기다리는 Claude 제안 50개 ──
  perform set_config('request.jwt.claims', claudeA, true);
  set local role authenticated;
  select count(*) into n from public.change_proposal where owner_id = A and origin = 'claude' and status = 'pending';
  for i in 1..(50 - n) loop
    r := public.wb_mcp_suggest(null, jsonb_build_object('title', '채우기 ' || i, 'project_id', pA), '근거', null);
  end loop;
  r := public.wb_mcp_suggest(null, jsonb_build_object('title', '51번째', 'project_id', pA), '근거', null);
  res := res || format('%s 기다리는 Claude 제안 50개면 더 받지 않음 (%s)', case when r ->> 'result' = 'too-many' then 'PASS' else 'FAIL' end, r);

  -- ── 7. 접근 기록 도구 이름 ──
  insert into public.mcp_call (tool, ok, task_id) values ('suggest_change', true, tConf);
  insert into public.mcp_call (tool, ok) values ('suggest_task', true);
  res := res || text 'PASS 접근 기록에 suggest_task·suggest_change 남김';
  begin
    insert into public.mcp_call (tool, ok) values ('delete_task', true);
    res := res || text 'FAIL 없는 도구 이름 거절 (통과됨)';
  exception when others then
    res := res || format('%s 없는 도구 이름 거절 (%s)', case when sqlstate = '23514' then 'PASS' else 'FAIL' end, sqlerrm);
  end;
  reset role;

  -- ── 8. 로그인 안 하면 못 부름 ──
  perform set_config('request.jwt.claims', json_build_object('role', 'anon')::text, true);
  set local role anon;
  begin
    perform public.wb_mcp_suggest(null, '{"title":"x"}', '근거', null);
    res := res || text 'FAIL 로그인 안 하면 못 부름 (통과됨)';
  exception when others then
    res := res || format('%s 로그인 안 하면 못 부름 (%s)', case when sqlstate = '42501' then 'PASS' else 'FAIL' end, sqlerrm);
  end;
  reset role;

  raise exception 'P1RESULT%', E'\n' || array_to_string(res, E'\n');
end
$$;
