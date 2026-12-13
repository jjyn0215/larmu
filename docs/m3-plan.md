# M3 계획 — 서버 API/동기화/전달/백업

기준: PRD-SRS 개정5 §3.1, §5.3, §6.2, §6.4, §6.6, §6.7, §7.1~7.3, §8, §9, §10 M3 행.
완료 조건(§10): 단일 Ktor JVM API+코루틴 워커·NOTIFY+SKIP LOCKED/lease·Google16+·인가/동의·원자 snooze 카운트/멱등·
SSE/FCM NORMAL/HIGH·recipient payload/hint·PITR/권리 API·공용 예산.
원칙: 판정 로직은 shared(`AlarmEditor`·`OccurrencePlanner`·`ServerMemberReducer`·`FanOutPlanner`·`MemberActionGate`·`ConsentPolicy`·
`ResponseVisibility`·`MemberOccurrence`·`ProtocolCodec`/`PayloadBudget`·`Receipts`)를 호출하고 서버는 인가·트랜잭션·영속화·전달만 한다.
요청 본문은 `ProtocolJson.strict`, API DTO는 shared `protocol/Api.kt`(신규, 계약만)에 둔다.

## 1. 구성

| 위치 | 내용 |
|---|---|
| shared `protocol/Api.kt` | 계정/기기/세션/그룹/초대/알람/참여/동의/동기화/권리 요청·응답 DTO, 오류 본문, 실행 보고·ACK 묶음. 로직 없음 |
| server `Config.kt` | env 설정, 마스터 키(파일/env)에서 HMAC 하위 키 파생, 모드(serve/reapply-revocations) |
| server `db/` | Hikari(16)+Flyway+Exposed, TIMESTAMPTZ/DATE 컬럼 타입, 테이블 객체, 제한 dispatcher 트랜잭션·직렬화 실패 재시도 |
| server `auth/` | `IdTokenVerifier`(firebase/dev-insecure/disabled), `AuthAdmin`(계정 삭제), 세션 토큰·CSRF·재인증, `Crypto`(AES-GCM 푸시 토큰·HMAC) |
| server `push/` | `PushSender`(fcm/log/disabled+테스트 가짜) |
| server `http/` | 오류 매핑(code/messageKey/requestId/currentRevision), strict 수신, 인증 principal, 멱등 receipt, rate limit, 감사 |
| server `service/` | Accounts·Devices·Groups·Invites·Alarms·Participation·Actions·Sync(이벤트 발행/조회/스냅샷/ACK)·Projection·Rights·Revocations |
| server `worker/` | `Listener`(전용 LISTEN 연결), `DeliveryWorker`(claim/lease/전송/backoff), `Housekeeping`(보존·export·삭제 작업·철회 원장 내보내기), `SyncHub`(SSE 깨우기) |
| deploy | pgBackRest PostgreSQL 이미지·sidecar·로컬 PITR 리허설 스크립트, OCI S3 repo 템플릿, compose 갱신 |
| androidApp `sync/` | outbox kind→API 경로 매핑·응답 분류 업로더(전송 seam), FCM data→shared 디코드→엔진 적용 어댑터(Firebase SDK 없음) |

## 2. API 목록 ↔ PRD 7.2 매핑 (`/api/v1` prefix)

| PRD 7.2 | 구현 경로 | 인가·비고 |
|---|---|---|
| POST /account/enroll | 동일 | Firebase ID token(google.com)+age16Confirmed=true+정책 버전. false/누락 403 AGE_REQUIRED |
| PATCH /account/preferences | 동일 | 본인. uiLanguage/formatLocale/displayZoneId/hourCycle |
| POST /devices | 동일 | **ID token으로 설치 로그인**: 기기 등록/재사용+새 세션 발급(sessionEpoch++). 5대 초과 422 DEVICE_LIMIT_EXCEEDED(사용자 행 잠금 직렬화) |
| PATCH /devices/{id}; DELETE /devices/{id} | 동일 (+GET /devices) | 본인 기기만. DELETE=철회(세션·라우팅 즉시 차단, SESSION_REVOKED) |
| (웹 토큰 교환) | POST /sessions/web, GET /sessions/csrf | HttpOnly/SameSite=Strict 쿠키, CSRF=HMAC(sessionId)+Origin allowlist |
| (최근 재인증) | POST /sessions/reauth | ID token auth_time≤5분 → 세션 reauthAt, 권리 API는 10분 이내 요구 |
| POST /sessions/revoke | 동일 | CURRENT(로그아웃)/ALL(accountEpoch++) |
| POST /imports | 동일 | (user,importId,localAlarmId) 멱등, 로컬 UUID를 서버 ID로 재사용(충돌 시 새 ID) |
| POST /groups; PATCH /groups/{id} | 동일 (+GET /groups, GET /groups/{id}) | 생성=Owner, 수정 Owner/Admin+baseRevision |
| POST /groups/{id}/invites; POST /invites/accept; DELETE /invites/{id} | 동일 (+POST /invites/preview) | 128bit 토큰·HMAC 저장·24h 기본/7일 최대·maxUses 원자 소비. 수락/미리보기 rate limit |
| PATCH /groups/{id}/members/{uid}; DELETE /groups/{id}/members/me | 동일 (+PATCH .../members/me) | 역할 변경 Owner만, OWNER 이전은 대상 successorConsent 필요, Admin은 Owner 변경 불가. 탈퇴 새 epoch |
| POST /alarms; PATCH /alarms/{id}; DELETE /alarms/{id} | 동일 (+GET /alarms, GET /alarms/{id}) | 개인 본인, 그룹 Owner/Admin. `AlarmEditor` CAS, scheduleVersion/effectiveAt=서버 수락 시각 |
| GET /alarms/{id}/plan; GET /today | 동일 | ≤31일, displayZoneId/formatLocale/hourCycle projection(shared 계획+서버 형식화) |
| PUT /groups/{id}/members/me/sharing | 동일 | OFF는 baseRevision 무관 수락(fail-safe), ON은 CAS |
| PUT /alarms/{id}/participation; PUT /devices/{id}/alarm-bindings/{alarmId} | 동일 | 본인만, 신규 허용은 CAS+consentConfirmed, 범위는 `ConsentPolicy.setScope` |
| POST /alarms/{id}/consents/revoke | 동일 | DISMISS/SNOOZE/BOTH, baseRevision 없음, 대기 effect REVOKED |
| POST /occurrences/{id}/actions | 동일 | 활성 Android 세션만, Web 403 WEB_ACTION_NOT_SUPPORTED. `ServerMemberReducer`+`FanOutPlanner` 한 트랜잭션 |
| GET /groups/{id}/occurrences; GET /history/me | 동일 | `ResponseVisibility`로 공유 OFF 필터, 페이지 50/최대100 |
| GET /sync; GET /sync/snapshot; GET /events | 동일 | cursor 증분/410 FULL_SYNC_REQUIRED, REPEATABLE READ 스냅샷, SSE(Last-Event-ID 재개) |
| POST /sync/acks | 동일 | Android 세션만(Web 403). ACK+실행 보고(RINGING 증거) |
| POST /account/deletion; GET /account/deletion | POST 동일, **GET /account/deletion/{jobId}**(상태 토큰) | 재인증, 즉시 revoke·202 jobId |
| GET /account/data; POST /account/export; GET /account/export/{jobId}; PATCH /account/profile | 동일 | 재인증(profile 제외), 다운로드 1시간 |
| (프로세스) | GET /api/health, GET /api/health/ready | ready=DB+LISTEN 상태(내용 없음) |

공통: 쓰기 `Idempotency-Key` 필수(예외: 토큰 발급 /devices POST·/sessions/web·/sessions/reauth, 자연 멱등 /sync/acks — 결정 기록),
변경 baseRevision 필수, 오류 `{code,messageKey,requestId,currentRevision?}`, 페이지 기본50·최대100, revision/eventSeq/epoch는 decimal-string.

## 3. 스키마 / Flyway (V2__core.sql, V1 outbox는 delivery_outbox로 대체)

| 테이블 | 핵심 컬럼 / 제약 (PRD 7.1) |
|---|---|
| users | auth_subject UNIQUE(삭제 시 NULL), email, display_name, ui_language, format_locale, display_zone_id, hour_cycle, age16_confirmed_at NOT NULL, age_policy_version, terms/privacy_version, account_epoch, event_seq, event_floor, profile_revision, deletion_status |
| devices | user_id 불변, installation_id UNIQUE(user,installation), platform CHECK, alarm_enabled(WEB=false CHECK), capabilities, engine/plan/tzdb/schema 버전, session_epoch, push_token_cipher(AES-GCM), push_token_hash UNIQUE(부분), last_seen_at, revoked_at |
| sessions | token_hash UNIQUE, user/device, kind NATIVE/WEB, session_epoch, account_epoch, reauth_at, expires_at, revoked_at |
| groups / memberships | owner 1명(부분 UNIQUE role=OWNER), membership_epoch, share_response=false, share_revision, successor_consent, removed_at |
| invites | code_hmac UNIQUE, expires_at≤생성+7일 CHECK, max_uses, used_count≤max_uses CHECK, revoked_at |
| alarms / alarm_versions | scope별 소유 필드 정확히 하나 CHECK, revision, schedule_version, effective_at, deleted_at / 버전별 규칙(시작 회차 검증용) |
| participations / device_alarm_bindings | 행동별 scope·allow·consentEpoch, GROUP scope는 allow 필요 CHECK / 기기별 enabled·revision |
| occurrences | 결정적 ID, 검증된 정의에서 계산해 upsert |
| member_states / member_action_gates / remote_snooze_cooldowns | 본인 ownState·revision / snooze_count≤3·remote≤2 CHECK, action_revision / 발신자별 60초 |
| remote_effects / effect_applications | UNIQUE(origin_action_id,target,type), status PENDING/APPLIED/REVOKED/EXPIRED, actor는 서버 전용 / 기기별 적용 |
| device_executions | UNIQUE(device,occurrence), execution_seq 역순 폐기, reported_at=서버 시각 |
| action_receipts | PK(user,key), request_hash, 응답 30일 |
| sync_events | PK(user,event_seq), event_id UNIQUE, 수신자 본인 payload, closes_membership |
| delivery_outbox / delivery_acks | UNIQUE(event,device), pending/leased/retry/sent/dead·lease_owner·lease_until·attempt·next_attempt_at·priority·bytes·hint / ACK 상태 |
| imports, export_jobs, deletion_jobs, revocation_journal, audit_events | 멱등 매핑 / 권리 작업 / 외부 철회 원장 / 축약 식별자 감사 |

트리거: delivery_outbox INSERT → `pg_notify('alarm_outbox','due')`(문장 단위), sync_events INSERT → `pg_notify('alarm_sync', shard)`(user 해시 64 shard, PII 없음).

## 4. 인가 매트릭스 (요약, 전수 테스트는 `AuthorizationMatrixTest`)

| 대상 | 익명 | 미가입(ID token만) | 다른 사용자 | 그룹 비멤버 | Member | Admin | Owner | Web 세션 | 철회/삭제 세션 |
|---|---|---|---|---|---|---|---|---|---|
| enroll | token 필요 | 16+면 허용 | - | - | - | - | - | - | - |
| 내 계정/기기/세션 | 401 | 401 | 404(타인 기기) | - | 본인 | 본인 | 본인 | 본인(기기 alarmEnabled 불가) | 401 |
| 그룹 조회 | 401 | 401 | - | 404 | 200 | 200 | 200 | 200 | 401 |
| 그룹 수정/초대 생성·회수 | 401 | 401 | - | 404 | 403 | 200 | 200 | 200(CSRF) | 401 |
| 역할 변경/소유권 이전 | 401 | 401 | - | 404 | 403 | 403 | 200(+동의) | 200(CSRF) | 401 |
| 개인 알람 R/W | 401 | 401 | 404 | - | - | - | - | 본인 200 | 401 |
| 그룹 알람 R | 401 | 401 | - | 404 | 200 | 200 | 200 | 200 | 401 |
| 그룹 알람 W | 401 | 401 | - | 404 | 403 | 200 | 200 | 200(CSRF) | 401 |
| 참여/동의/공유/바인딩 | 401 | 401 | 타인 대상 경로 없음/404 | 404 | 본인 | 본인 | 본인 | 본인(바인딩 불가 422) | 401 |
| 회차 행동·ACK | 401 | 401 | 404 | 404 | Android 200 | Android 200 | Android 200 | **403 WEB_ACTION_NOT_SUPPORTED** | 401 |
| 그룹 현황 | 401 | 401 | - | 404 | 200(공유 필터) | 동일 | 동일 | 동일 | 401 |
| 권리 API | 401 | 401 | - | - | 본인+재인증 | 동일 | 동일 | 동일 | 401 |

404는 비노출(존재 여부 숨김), 403은 존재를 아는 멤버의 권한 부족. 사용자 제공 ownerId/role/targetUserIds는 strict 파서가 거부(400).

## 5. 워커 설계 (§6.2)

- 같은 JVM의 supervised 코루틴. JDBC는 `Dispatchers.IO.limitedParallelism(16)`(풀16), LISTEN은 풀 밖 전용 연결 1개(재연결 시 due 대사 신호), 전송 병렬 4.
- 깨우기: NOTIFY 주 신호 + **20초 백업 폴링**(설정 10~30초). claim: `FOR UPDATE SKIP LOCKED` batch50 → 같은 문장에서 leased·lease 30초·attempt+1 commit 후 네트워크 I/O(잠금 없음).
- 전송 직전 재인가(짧은 읽기 트랜잭션): 사용자 활성·기기 활성/토큰·현재 세션 epoch·멤버십 epoch(종료 이벤트는 직전 epoch)·effect PENDING/APPLIED와 현재 동의 epoch·TTL.
  실패 시 dead(사유). 봉투는 shared `Envelope`/`PayloadBudget.forRecipient`로 만들고 3,500B 초과면 `SYNC_FETCH_HINT`(NORMAL).
- 완료는 `lease_owner` 조건부 UPDATE(lease를 잃으면 무시, 중복 전송은 기기 eventId 멱등). 재시도: 지수 backoff+jitter(2s×2ⁿ, 최대10분, 최대8회, 명령은 만료까지),
  UNREGISTERED/INVALID_ARGUMENT/SENDER_ID_MISMATCH는 terminal+토큰 제거. 전송 성공(sent)≠적용(ACK APPLIED).
- 우선순위: COMMAND이고 대상 기기의 30초 이내 RINGING 보고가 있으면 HIGH(shared `ProtocolCodec.priority`), 그 외 NORMAL.
- Housekeeping(60초): effect 만료, export/삭제 작업, 철회 원장 외부 sink 내보내기, 보존 삭제(receipt·event 30일, 감사 90일, outbox 7일), 90일 미접속 기기 비활성.

## 6. 백업/PITR (§6.7)

pgBackRest 선정(PRD 결정 유지, WAL-G 대안): 암호화 repo·time 기반 보존·S3 호환(OCI)·`archive-push` 비동기, PG17 지원, 공식 PGDG apt 패키지로 이미지 재현.
로컬: `deploy/postgres-pitr.Dockerfile`(postgres:17.5-bookworm digest+pgbackrest), archive_timeout 60s, sidecar가 주간 full/일간 diff·check.
repo1=로컬 볼륨(리허설), repo2=OCI S3(자격증명 있을 때 env로 활성). 리허설 스크립트: 백업→쓰기→목표 시각→추가 쓰기/철회→새 볼륨에 time PITR→검증→철회 원장 재적용.

## 7. 시험 계획

| 범주 | 내용 |
|---|---|
| 통합(Testcontainers PG17.5, 한 컨테이너·테스트별 DB) | enroll/16+, 기기 5대·동시 6번째, 세션 epoch·로그아웃·계정 전환, 그룹/초대/역할/탈퇴/재가입 epoch, 알람 CAS 409·버전, 참여/동의/철회·공유, 행동·fan-out·원자 카운트, sync/snapshot/SSE, ACK/실행, 권리 |
| 인가 매트릭스 전수 | 위 4절 행×열 표 기반 테이블 테스트 |
| 동시성 | 두 기기 동시 스누즈(1건만 수락, 나머지 409), 다수 발신자 동시 원격 스누즈(원격≤2·총≤3), 초대 maxUses 경쟁, 6번째 기기 경쟁 |
| 워커 | NOTIFY 즉시 전달, NOTIFY 유실(LISTEN 비활성) 폴링 복구, claim 후 crash(lease 만료 재claim), 두 워커 SKIP LOCKED 중복 claim 0, 재시도/terminal, 전송 전 철회 재인가, 3,500B hint |
| payload | 20명×5기기 recipient payload ≤3,500B, 타 멤버 ID/현황 0, compact 명령 ≤1,500B |
| 경계 | BoundaryTest(서버 runtime classpath: firebase-admin 허용, 클라이언트 SDK/SQLDelight 금지), shared conformance 서버 경로 |
| 로컬 Compose | 기동 smoke(health/ready, dev 인증으로 enroll→기기→알람→sync), PITR 복원 리허설 |

## 8. 진행 상태

| 단계 | 상태 |
|---|---|
| 0. 문서 읽기·Firebase CLI(프로젝트/앱/SHA-1/설정 파일)·계획 | 완료 (2026-10-18) |
| 1. shared Api DTO + 서버 기반(config/db/auth/http) | 완료 |
| 2. 계정/기기/세션/그룹/초대/알람/참여 API | 완료 (AccountDevice 8·GroupAlarm 8) |
| 3. 행동·fan-out·이벤트·sync/snapshot/SSE/ACK | 완료 (ActionFanOut 9·Sync 5) |
| 4. 워커(LISTEN/claim/lease/FCM)·housekeeping·철회 원장 | 완료 (DeliveryWorker 6) |
| 5. 권리 API·감사 | 완료 (Rights 4) |
| 6. 테스트(통합/인가/동시성/워커) | 완료 (서버 48, 인가 매트릭스 90케이스) |
| 7. Android 인터페이스 맞춤 | 완료 (ServerContract 2) |
| 8. 백업/PITR 이미지·스크립트·리허설, Compose smoke | 완료 (로컬 리허설 PASS) |
| 9. 검증 명령·m3-verification·README(지금 worklog.md) | 완료 |
| 10. 공식 리뷰(Gemini) 반영 C-1·M-1~7·m-1~5 | 완료 (ReviewFixesTest 14, m3-verification 6절) |

## 9. 후속(이연)

- Android 본격 연동(Ktor client 전송·FCM 서비스·Credential Manager 로그인·snapshot 대사): M4. 이번에는 seam/매핑만.
- 웹 UI(로그인·CSRF·projection 화면): M5. 서버 쿠키/CSRF/Origin 검사는 M3에 구현.
- OCI Object Storage 실연결·외부 철회 원장 업로드·oracle-test3 재배포: 자격증명/사용자 승인 후.
