# WorkBrain 요구사항 추적표

버전 0.2 · 2026-10-16

원본 요구사항은 [PRD](01-PRD.md), 시험 정의는 [로드맵](05-ROADMAP.md), 화면은 [UX](04-UX-PLAN.md), 엔터티는 [데이터 모델](03-DATA-MODEL-PLAN.md)를 따른다. 아래 연결은 설계·검증 계획의 추적이며 구현 완료 표시가 아니다.

## 기능

| ID | 원본 요구사항 묶음 | 배치 | 주요 데이터 | 화면 | 시험 |
|---|---|---|---|---|---|
| FR-01 | 사용자 인증·세션(Android 앱 복귀 때 로그인 기다리기, DEC-96) | P1 | User | S01 | TC-01, 앱 LoginWaitTest |
| FR-02 | 프로젝트·Areas·Resources·Archives·업무 공간·트리 정리 | P1 (부업 공간 추가 P4, AI 정리 제안 P2) | Workspace/Project/Area/Resource/TaskRevision | S03(PARA 트리, (+)·끌어서 옮기기) | TC-02 |
| FR-03 | 회의·음성메모 녹음, 중단 복구 | P1 | AudioAsset | S04(탭 아님: 마이크 길게·기록 탭 [녹음]·녹음 중 띠, DEC-89) | TC-03 |
| FR-04 | 기존 파일·삼성 통화 파일·재시도 | P1 | SourceRecord/ProcessingJob | S05(Android 기록 탭 파일 가져오기·공유 받기 / 웹 기록 목록 업로드, DEC-89) | TC-04 |
| FR-05 | STT·원문 수정 | P1 | TranscriptVersion | S05 | TC-05 |
| FR-06 | 업무/개인/불확실·기존 프로젝트 연결·항목 단위·확신 등급 | P1 | SourceProjectLink(item_ref, confidence) | S05/S06 | TC-06 |
| FR-07 | 회의록 모든 항목·편집·재생성·버전 승인 | P1 | MeetingVersion/ApprovalEvent | S05/S06 | TC-07/TC-08/TC-09 |
| FR-08 | 기본 할 일·기한·우선순위·빠른 입력(Android 말로 넣기 DEC-89, 시간대 낱말·@ 안내 DEC-97)·담당 구분 | P1 / P1.5 Quick Capture(DEC-119: 미룸) | Task(project_id 또는 area_id, owner_kind), InboxItem(P1.5) | S07(S03 트리 '모든 할 일')/S05(후보 바로 추가)/S02 | TC-07/TC-17/TC-26 |
| FR-09 | 기존 프로젝트 상태·할 일 변경(현재 상태 카드·제안 DEC-86, Design §3.12) | P1 | ProjectStateVersion(basis_at·source_record_ids)/ChangeProposal(project_state) · 0037 | S03/S06 | TC-08 |
| FR-10 | 중요 변경 승인·거절·일괄 확인 | P1 / P1.5 보관함(DEC-119: 미룸) | ApprovalEvent, InboxItem(P1.5) | S06(P1.5 보관함) | TC-08 |
| FR-11 | 출처·변경 이력·덮어쓰기 방지 | P1 | EvidenceLink/ActivityLog | S05/S06 | TC-09 |
| FR-12 | 오늘/지연/팔로업·기록별 승인 대기·처리 중 기록, P1.5 하나 고르기·끼어들기 | P1 / P1.5(DEC-119: 만들지 않음) | Task/ChangeProposal/ProcessingJob, TodayPick·Task.doneAt(P1.5) | S02 | TC-17 |
| FR-13 | 프로젝트·기간·기본 필터·키워드(DEC-98, Design §3.14: 할 일·회의록·기록 제목·자료, 전사 제외) | P1 | Task/SourceRecord/MeetingVersion/Resource/ChangeProposal(초안) — `wb_search`(0039) | S08(오늘·프로젝트·기록 탭 🔍) | TC-17, DB fr13_search.sql(19개, 반영 전·후 19/19), 앱 SearchQueryTest(8개) |
| FR-14 | PC/모바일 동기화·처리 상태 | P1 | ProcessingJob | S02/S05 | TC-13 |
| FR-15 | 기간별 보관·삭제·복구·내보내기 | P1 | DeletionRequest/Tombstone | S09 | TC-10/TC-11/TC-12 |
| FR-16 | 운영 비용·사용량·예산 대기 | P1 | CostLedger/BudgetReservation | S09 | TC-14 |
| FR-17 | 비식별화·외부 AI 전송 동의(업로드 전 저장 허용은 DEC-106으로 폐지) | P1 | ConsentGrant/TranscriptVersion | S01/S04/S05/S09 | TC-06/TC-15 |
| FR-18 | 결정·요구·이슈·일정·위험 수명 관리(1단계 결정·미결, DEC-125) | P2 | Decision/Requirement/Issue | S03/S06 확장 | TC-18 |
| FR-19 | 의미 검색·근거·프로젝트 간 비교 | P2/P3(DEC-131: 만들지 않음) | KnowledgeItem/SearchChunk | S08 확장 | TC-18/TC-19 |
| FR-20 | AI 우선순위·브리핑·업무 부담 | P2(DEC-131: 만들지 않음) | KnowledgeItem/Task/Issue | S02 확장 | TC-18 |
| FR-21 | REST·Claude MCP 커넥터(읽기 + 할 일 넣기, DEC-116) | P1 뒤 다음 후보 | ExternalConnection/AccessAudit | S09 확장 | TC-19 |
| FR-22 | 회의록 이메일·수신 주소 설정 | P1 본인 발송 / P4 확장(DEC-131: 만들지 않음) | MeetingVersion/MailDispatch/Settings(mail_recipients) | S05/S09 | TC-24 / TC-20 |
| FR-23a | 하위 할 일(DEC-101, Design §3.15) | P1.5 | Task(parent_id, 0040) | S02 '상위 › 하위'·S03 상위 줄 ⤷ n/m 펼치기·할 일 수정 서랍 '하위 할 일'·하위 서랍 [하위 할 일 삭제](⑦) | DB dec101_subtasks.sql(서버 반영 전·후 13/13), 앱 SubtaskTest, deno work_plan_test, Fold8 실기기(11/12) |
| FR-23 | 반복·태그·고급 필터 | P4 | Task 확장 | S07 확장 | TC-21 |
| FR-24 | 알림·캘린더·Google 동기화 | P1.5 오늘 마감 알림(DEC-119, 9시·1시 요약 — Design §3.24) / P4 | 외부 일정 매핑 추가 | S02/S07(보기 전환 자리 P1)/S09 확장 | TC-20/TC-21 |
| FR-25a | 집중 세션·체크포인트 | P1.5(DEC-119: 비서 집중으로 대신) | FocusSession/Checkpoint | S02(지금 하는 일) | P1.5 TC(미정) |
| FR-25b | 매트릭스·습관·업무 통계 | P4 | 매트릭스는 Task.priority·기한으로 계산(추가 없음), 습관 기록 추가 | S07 보기 전환(매트릭스), 나머지 P4 별도 화면 | TC-21 |
| FR-26 | 화자 분리 검토 | P2 선택(DEC-131: 만들지 않음) | TranscriptVersion 화자 매핑 | S05 확장 | TC-18 |
| FR-27 | 복수 사용자·프로젝트 공유 권한 | P1 격리/P5 공유 | User/멤버십 추가 | S09 확장 | TC-01/TC-22 |
| FR-28 | 검토 미루기·리마인드 | P1 미룸 / P1.5 계속 보관 / P4 알림 | ChangeProposal(snoozedUntil, P1.5 날짜 없음 허용) | S06 | TC-08/TC-23 |
| FR-29 | 회의록 Word 다운로드 | P1 | MeetingVersion(document) | S05 | TC-24 |
| FR-30 | 회의록 작성 지침 가져오기(SKILL.md) | P1 | Settings(minutesGuideline)/MeetingVersion(guidelineRev) | S09/S05 | TC-25 |
| FR-31 | 내 용어집(업무 단어 등록) | P1 | vocab_term·wb_vocab_add | 더보기 > 내 용어집 | TC-27 |
| FR-32 | 업무 재개 카드 | P1.5(제안, DEC-119: 만들지 않음) | ActivityLog·FocusSession·Checkpoint | S03 상세·S02 | P1.5 TC(미정) |
| FR-33 | 주간·월간 업무계획(DEC-81·87·88·95, Design §3.13) | P1 1단계(규칙 + □ 줄 AI) | Task(done_at·due)·Record·SourceProjectLink·ProjectStateVersion·Settings(my_names) → WorkPlan(0038, 기간마다 저장본 하나) | S02 화요일 카드·S09 더보기 '업무계획' 미리보기 | deno work_plan·plan_head, 앱 PlanDatesTest, DB dec95_work_plan.sql, 평가 plan-head.json |
| FR-34 | 내 정리 규칙(DEC-118, 계획 learn-rules.plan.md) | 미룸(12/8) | ChangeProposal(task)·ApprovalEvent·TaskRevision → 규칙 후보(안) | 목업만(검토함 '규칙 후보' · 더보기 '내 정리 규칙' X) | 12/8 먼저 시험(eval/llm/learn-rules.ts·run-record.ts 규칙 인자): 추가한 할 일 5/5 유지, 버릴 후보 감소 작음 → fr34-rules-test.md |
| FR-35 | 업무 메모(DEC-126·127, 계획 work-memo.plan.md) | P2 | SourceRecord(work)·KnowledgeItem(안 `knowledge_line`)·ChangeProposal(task) | 올리기 창 종류·기록 상세 '업무 지식'·S08 검색 확장·Claude 도구 | 먼저 시험(예정, 실제 대화 3개) |

## 비기능

| ID | 요구사항 | 관련 영역 | 시험 |
|---|---|---|---|
| NFR-01 | 권한·키·접근 로그 | 모든 API/저장소/검색 | TC-01/TC-19 |
| NFR-02 | 추출 정확도·근거·비허구 | STT/AI/승인 | TC-07/TC-18 |
| NFR-03 | 재시도·중복·복구 | 녹음/업로드/작업/승인 | TC-03/TC-04/TC-05/TC-08 |
| NFR-04 | 동기화 지연 | 웹/Android | TC-13 |
| NFR-05 | 접근성·Fold | 전체 화면 | TC-16 |
| NFR-06 | 개인정보·삭제·저장 암호화 | 보관/검색/백업/저장소 | TC-01/TC-10/TC-11/TC-12 |
| NFR-07 | 비용 제한 | 장부/작업 큐 | TC-14 |
| NFR-08 | AI 입력 안전 | 분석·출력 검증 | TC-15 |
| NFR-09 | 공급자 교체·백업 운영 | 어댑터/작업/내보내기 | TC-05/TC-12/TC-14 |

## 범위 제외 기록

PC 마이크 녹음, 무인 통화 직접 캡처, 무인 파일 감시, 실시간 STT, 오프라인 업무 편집·승인, 무승인 자동 반영은 현재 범위에서 제외한다. 외부 AI 쓰기 도구는 후속 독립 Plan이다. 개인정보를 완전히 탐지한다고 보장하거나 승인 없는 회사 자료 처리를 지원하지 않는다.

하위 작업·알림·프로젝트 간 비교·비식별화는 삭제된 요구사항이 아니라 위 표에 각각 FR-23a/24/19/17로 배치되어 있다.
