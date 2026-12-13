# P8 공통 계약 · S1-a 서버 보강 검증 기록 (2026-10-22)

범위: [m4-api-gap](m4-api-gap.md) 2.4의 **P8 창(shared 계약)** 과 **S1-a**(G1·G2·G4·G5·G6·G7/G9→D1·G8·G10, D4·D9), 사용자 결정 D1~D9(2026-10-22).
기준: PRD 개정 6, [m4-m5-plan](m4-m5-plan.md) P8·S1·2.2, design/final 상태 모델·전이표.
커밋: P8 계약 `15e4077`, S1-a 서버 `45c6342`, 이중 리뷰 반영 `d2adbef`·`d75d794`·`1a7a349`(6절), P8 나머지 `b6c9fee`·`3049f34`(8절), 재검증 반영 `7cc7943`·`c5fe7f3`·`37e1f8e`·`8132bff`(9절), 재검증 2차 반영 `042ccf3`(10절), 리뷰 alt2 반영 `980c983`(10.6절), 재확인 반영 `8c08d79`(10.7절), S1-b는 11절, S1-c 웹 보조 울림 서버 `d1a5ae2`·`060f558`(12절, Flyway 없음), 멱등 영수증 봉인(13절), S1-d 플랜별 한도·웹 울림 등록·웹 세션 상한(14절, **Flyway V5**). 모든 결과는 **로컬 LXC**(amd64, JDK17, Testcontainers PostgreSQL 17.5)이며 운영(oracle-test3) 배포·검증은 하지 않았다.
**Flyway V3(`device_alarm_acks`)가 추가됐다**(리뷰 1번). 서버가 시작할 때 자동 적용되므로 이 커밋 이후 서버를 oracle-test3에 배포하면 운영 DB가 바뀐다 — **배포 전 사용자 승인 필요**, 로컬·테스트 DB에만 적용했다.
m4-m5-plan P8의 storage v4·`DefinitionMerge.threeWay`·초안 전이는 8절(`app_preference`·기록 조회 쿼리는 아직, 5절), 동의·철회 단일 진실 모델과 storage v5는 10절.

## 1. 검증 명령 (순차, `nice -n 10`, `--max-workers=2`)

| 명령 | 결과(전 → 후) |
|---|---|
| `./gradlew :shared:jvmTest :shared:testDebugUnitTest :server:test --rerun` | 성공. shared JVM 24 → **26**, Android unit 23 → **25**, server 100 → 114 → 121(리뷰 회귀 7) → **122**(재검증 1), 실패/skip 0. 재검증 2차는 수가 같고 fixture 흐름만 늘었다(아래 conformance) |
| `./gradlew :shared:storage:jvmTest --rerun` | 성공. 13 → 17(v3→v4 마이그레이션 1, 초안·철회 outbox·임시 동의 3) → 20(재검증 3) → 31(재검증 2차: 순서 전수 3, 원장 7, v4→v5 마이그레이션 1) → 35(리뷰 alt2: 순서 전수 3, 거절 철회 1) → **37**(재확인: 거절 철회와 세션 철회 1, v5→v6 마이그레이션 1) |
| `./gradlew :androidApp:compileDebugKotlin` + `:androidApp:testDebugUnitTest --rerun` | 성공. 49 → 49. 앱 코드는 재검증 2번의 `ServerContract.kt` 한 줄만 바뀜(재검증 2차는 테스트 `EngineCoreTest` 2줄, 리뷰 alt2는 그중 1줄 `dead` → `fail`, 재확인은 `ServerContract.kt` 주석과 `ServerContractTest` 단언 — 앱 동작 변경 없음). assemble은 실행하지 않음 |
| 보조: `-PenableAndroid=false -PenableIos=false :server:test` | 성공. 새 테스트는 먼저 구현 전 코드로 돌려 실패를 확인한 뒤 구현(S1-a **14/14**, 리뷰 회귀 **7/7** 실패 → 수정 → 통과) |
| `docker compose --env-file deploy/.env.example -f deploy/compose.yaml config --quiet` | 성공 |
| `docker build -f deploy/server.Dockerfile -t lets-alarm-server:local .` | 성공(아래 1.1) |
| `pnpm -C web build` | 실행하지 않음(웹 변경 없음, 웹은 Kotlin 계약에 컴파일 의존 없음) |

conformance: 13 suite 369 cases·1,216 checks → S1-a 때 15 suite 404·1,285 → P8 나머지 17 suite 440·1,459 → 재검증 444·1,492 → **17 suite 453 cases·1,612 checks**(대상마다, 재검증 2차). shared JVM·Android unit·서버 JVM 세 대상의 suite별 cases/checks/failures가 같다(`consent` 31→36→**42·239**, `reconsent` 18·42 → 28·116(기기 흐름 10) → **31·154**, 새 `succession` 12·12, 새 `merge` 9·61, 새 `draft` 21·72).
인가 매트릭스(AuthorizationMatrixTest) 90 → 106 → **112** 케이스.

### 1.1 Docker 이미지

`docker build`(내부 Gradle `GRADLE_MAX_WORKERS=2`) 최종(재검증 반영 뒤) 2분 56초, linux/amd64 `sha256:b7d09569…`, 304MB(S1-a 때 2분 58초 `c9d49415…`, P8 나머지 때 2분 53초 `c4c57638…`). `/app/lib` 85 jar, storage·conformance·sqldelight·sqlite jar 0.
`server.jar`에 `db/migration/V3__device_alarm_acks.sql`이 들어 있다 — 이 이미지를 띄우면 V3가 적용된다. 이미지 기동·운영 배포는 하지 않았다.

## 2. P8 공통 계약 (shared, 커밋 `15e4077`)

원칙은 그대로다: 추가는 **선택 필드·새 DTO만**(서버 strict / 클라이언트 tolerant), `explicitNulls=false`라 비어 있는 새 필드는 wire에 나가지 않아 M3 봉투 바이트가 그대로다(`ApiContractTest.p8AdditionsAreOptionalAndTolerant`).
“S1-b”는 계약만 있고 서버가 아직 채우거나 저장하지 않는 필드다(서버는 요청 값의 형식만 검사하고 버린다).

| 항목 | 계약 | 서버 |
|---|---|---|
| G1 | `ApplyState{PENDING,SENT,APPLIED,FAILED,OFF,UNKNOWN}`, `AlarmDeviceStatusDto`, `AlarmDeviceList`, `DeviceDto.pendingAlarms?/failedAlarms?`, 적용 보고 `AckBatch.alarms: [AlarmApplyReport{alarmId, appliedRevision}]`·`AckBatchResult.alarms`(리뷰 1번) | S1-a |
| G2 | `ApiError.latestAlarm?: AlarmDto`, `ApiError.participation?: ParticipationDto`, `AlarmDefinitionDto.updatedAt?` | S1-a |
| D5 | `AlarmDefinitionDto.updatedByDisplayName?` | S1-b(Flyway) |
| G3 | `DeviceRegistration/DeviceUpdate/DeviceDto.displayName?`(1~40자) | 형식 검사만(400 `INVALID_DEVICE_NAME`), 저장 S1-b |
| G4·G10·G12 | `SyncFetchReason`: `PAYLOAD_TOO_LARGE`(기존 값), `DEVICE_DISABLED`, `ROLE_CHANGED`, `RESYNC`(S1-b) | S1-a(RESYNC 제외) |
| G10 | `SseEvents`(`envelope`·`group`·`user`·`session-revoked`, kind `GROUP_STATUS`·`DEVICES`) | S1-a |
| G5·D4 | `MemberStatusView.respondedAt?`, `GroupOccurrenceDto.hiddenCount`(기본 0)·`publicUpdatedAt?` | S1-a |
| G6 | `JobStatus.expiresAt?` | S1-a |
| G8 | `InviteDto`, `InviteList` | S1-a |
| D1(G9) | `SuccessionPreview{groupId, outcome: TRANSFER/ARCHIVE, successorUserId?}`(리뷰 2번에서 `GroupDto.autoSuccessorUserId`를 없애고 대체), `DeletionRequest.successors: [SuccessorChoice{groupId,userId}]`, `MemberRoleUpdate`·`SelfMembershipUpdate`·`GroupDto.successorConsent` 문서 갱신(사용 안 함) | S1-a |
| G9b | `GroupDto.ownerChange?: OwnerChangeDto{at, reason: AUTO_LEFT/AUTO_DELETED/TRANSFER, fromDisplayName?}` | S1-b(Flyway 3열) |
| D2 | `GroupCreate/GroupUpdate.color?`(0~5), `GroupDto.color?` | 형식 검사만(400 `INVALID_COLOR`), 저장 S1-b |
| G11 | `PlanOccurrenceDto.optedIn?`, `SchedulePlanResponse` | S1-b |
| G13 | `HistoryItem.effects?: [HistoryEffectDto{type, actorDisplayName?}]` | S1-b |

shared domain(판정은 shared 1벌, 서버·앱이 같은 함수를 부른다):

- **`ReconsentCas`**(재동의 CAS, m4-api-gap 2.3-2): 철회 응답 `revision == R0 + 실제로 꺼진 종류 수`(R0 시점에 켜져 있던 철회 종류 수)이고 철회한 종류가 응답에서 모두 꺼져 있을 때만 그 응답을 새 base로 쓴다(`Base.Use`). 아니면 `Base.Rejected` → `adopt(server, pendingGrant)`: 서버 값·epoch를 그대로 채택, 출처 `SNAPSHOT`, 서버가 이미 허용한 종류가 아니면 `unmet`(“재동의 미반영”). 200이면 `accepted`(출처 `EXPLICIT`). `ConsentSource{SNAPSHOT, LOCAL_REVOKE, EXPLICIT}` 추가.
  - 다른 기기가 **같은 종류를 먼저 철회**한 경우는 revision이 같아 구별되지 않고 `Use`가 된다. 결과 상태가 같아 무해하다(fixture로 고정).
  - D6 보수 유지: binding 변경·다른 종류 켜기·스누즈 간격 변경도 revision을 올리므로 거절로 처리된다.
- **`OwnershipSuccession`**(D1): 후보 = 떠나는 Owner를 뺀 현재 멤버. 삭제 진행 중(`leaving`)·최근 활동 없음(`now - lastActiveAt >= INACTIVE_AFTER`, 한 번도 안 보임 포함) 제외 → Admin 먼저 → `joinedAt` 오름차순 → 같으면 userId 작은 쪽. 없으면 `null`(보관).
- **`ResponseVisibility.groupView`**(D4·G5): 보는 사람 자신의 행 + 공개 멤버 행만(입력 순서 유지), 나머지는 `hiddenCount`. `publicUpdatedAt` = 공개 행의 `respondedAt` 최댓값(보는 사람은 자신이 공개일 때만 포함).

fixture(기대값은 구현과 별도로 손계산, `shared/fixtures/README.md`): `reconsent.json`(base 10·서버 ConsentPolicy 모사 4·채택 4), `succession.json`(30일 정확 경계·1초 안쪽·never seen·동률 포함 11 + 상수 확인 1), `consent.json` `groupView` 5.

## 3. S1-a 서버 구현 (커밋 `45c6342`)

| ID | 구현 | 테스트(`S1aTest` 외) |
|---|---|---|
| G1 | `GET /alarms/{id}/devices`(읽을 수 있는 사람의 **본인** 알람 가능 기기만, 웹 행 없음, 웹 세션도 조회 가능). 판정은 3.1(리뷰 1번으로 기기 **현재 세션** 기준·`device_alarm_acks`). `GET /devices`에 `pendingAlarms`(PENDING+SENT)·`failedAlarms`(참여 중 알람 기준, 웹 행은 null). `POST /sync/acks`의 `alarms` 보고는 읽을 수 있는 알람·존재하는 revision(1..현재)만 받고 나머지는 `ignored` | `g1ApplyStatePerOwnDevice`(전달≠적용, 새 revision에서 이전 APPLIED 미인정, FAILED, 요약, 스냅숏 기기 UNKNOWN, OFF 2종, 외부인 404), `S1aReviewTest.g1…` 2개, 매트릭스 |
| G2 | 알람 PATCH/DELETE 409에 `latestAlarm`(호출자 시점의 `AlarmDto`: 정의·내 참여·canEdit), 참여 PUT 409에 `participation`. 정의 `updatedAt` = `alarms.updated_at`(REST·snapshot·ALARM_UPSERT·내보내기) | `g2ConflictBodiesCarryTheLatestState`, `reconsentRuleMatchesServerRevisions`(shared 규칙을 실제 서버 revision에 적용: 철회 응답 base 수락, 다른 기기 binding 변경 시 거절·409 채택) |
| G4 | `PATCH /devices/{id} {alarmEnabled:false}`가 **다른** 기기를 끌 때, 끄기 직전에 `SYNC_FETCH_HINT(DEVICE_DISABLED, aggregateId=그 기기, revision=sessionEpoch)`를 그 기기에만 넣는다. 워커의 전송 직전 재인가가 꺼진 기기를 버리므로 이 힌트만 예외로 통과시킨다. 자기 자신 끄기·이미 꺼짐은 힌트 없음 | `g4DisablingAnotherDeviceHintsThatDeviceFirst`(대상 기기 1건만 푸시, 이후 푸시 제외) |
| G5·D4 | `GET /groups/{id}/occurrences`가 shared `groupView`로 비공개 참여자 행을 **데이터에서 제거**하고 `hiddenCount`만 보낸다. 행마다 `respondedAt` = 본인 행동 시각·적용된 그룹 명령 시각 중 최신, `publicUpdatedAt` | `g5d4…`(비공개 ID·이름이 응답 본문에 없음, 내 비공개 응답은 나에게만 보이고 시각 계산 제외), `ActionFanOutTest.sharingFilters…`를 D4 기대값으로 갱신 |
| G6·D8 | 다운로드 수명 1시간 → **15분**(`EXPORT_DOWNLOAD_WINDOW`), 200 파일에 `X-Export-Expires-At` 헤더, 새 `GET /account/export/{jobId}/status`(재인증 없이 `JobStatus`·`expiresAt`, 만료 후 `EXPIRED`), 실패 job은 **422 `EXPORT_FAILED`**(이전 202). 다운로드는 10분 재인증 유지(D8 (b)) | `g6ExportDownloadWindowIsFifteenMinutes`(12분 401 → 재인증 → 200, 15분 410, FAILED 422), `RightsTest` |
| G7·G9 → D1 | `DELETE /groups/{id}/members/me[?successorUserId=…\|?archive=true]`: Owner만 옵션 사용(아니면 403 `OWNER_REQUIRED`), 지정 대상은 다른 현재 멤버·삭제 진행 중 아님(아니면 **422 `SUCCESSOR_NOT_AVAILABLE`**), 둘 다 주면 400. 옵션이 없으면 자동 승계, 대상이 없으면 보관. 409 `OWNER_TRANSFER_REQUIRED` 제거. `PATCH …/members/{uid} {role:OWNER}`는 사전 동의 없이 즉시 이전(이전 Owner → ADMIN, 422 `SUCCESSOR_CONSENT_REQUIRED` 제거). `POST /account/deletion {successors}`: 형식 오류는 400, 무효 지정은 자동 규칙으로 대체(삭제를 막지 않음). 바뀐 역할마다 `ROLE_CHANGED` 힌트·`notifyGroup`. 승계 미리보기는 `GET /groups/{id}/succession-preview`(Owner만, 호출 때 1회 계산, 사용자당 시간 20회 → 429) | `d1OwnerLeavingHandsOverByRule`(Admin 가입 순, 30일 경계 제외, Member 순, 비활성만 남으면 보관), `d1DirectTransferChosenSuccessorAndArchive`, `d1ConcurrentLeavesAndTransfersKeepOneOwner`(동시 나가기 4회·동시 넘기기·나가기+넘기기 동시, 활성 Owner 항상 1명), `d1DeletionUsesChosenSuccessorsAndFallsBack`, `GroupAlarmTest`·`RightsTest` 갱신 |
| G8 | `GET /groups/{id}/invites`(Owner/Admin, Member 403 `ROLE_REQUIRED`, 외부인 404): 최근 7일(최대 TTL) 생성분, 최신순, 최대 100, 토큰 없음 | `g8InviteListForManagersWithoutTokens`, 매트릭스 |
| G10 | `notifyGroup`: 초대 수락·그룹 이름 변경·역할 변경/이전·초대 생성/폐기. 역할이 바뀐 멤버에게 `ROLE_CHANGED`(그룹 revision). 기기 변화(로그인·웹 세션·기기 PATCH·제거·binding·정의 ACK)는 새 NOTIFY 채널 `alarm_user` → SSE `event: user` / `data: {"kind":"DEVICES"}` | `g10GroupAndDeviceChangesWakeStreams`(LISTEN 연결로 채널·샤드 확인), `g10SseSendsUserDevicesHint`(실제 SSE 출력) |
| D9 | 웹 세션의 참여 PUT은 켜기·끄기·좁히기·철회만: 원격 동의를 새로 켜거나 범위를 그룹으로 넓히면 **403 `WEB_GRANT_NOT_SUPPORTED`**. `consents/revoke`는 그대로 허용. 리뷰 5번: **참여를 끄면 그 알람의 원격 해제·스누즈 수신 동의도 철회**(요청에 실린 동의·범위 값은 무시, epoch 증가·SELF·대기 명령 취소·철회 원장), 참여가 꺼진 행의 동의는 OFF로 본다(그 전에 남은 행 포함) | `d9WebMayRevokeButNeverGrantOrWiden`, `S1aReviewTest.optingOutRevokes…` |

공통 변경: 소유권·멤버십 변경은 **그룹 행 → 멤버십 행 → users 행(emit)** 순서로 잠근다(`updateRole`·`leave`·초대 수락·계정 삭제(가진 그룹 행을 UUID 순으로 먼저)·복원 재적용, 리뷰 3번). 같은 그룹의 동시 요청은 순서대로 실행되고 각자 잠금 뒤 역할을 다시 읽는다.
Owner가 명시한 선택(`successor=<id>`·`archive`)은 `MEMBERSHIP_ENDED` 철회 원장 detail에 남고, 복원 재적용이 그 멤버가 다시 Owner인 상태를 만나면 먼저 그 선택(무효면 자동 규칙)으로 넘긴 뒤 멤버십을 끝낸다(리뷰 4번).

### 3.1 G1 적용 상태 정의(리뷰 1번 이후)

증거는 기기의 **현재 세션**(`devices.session_epoch`) 것만 쓴다. 같은 설치의 재로그인·로그아웃은 세션 epoch를 올리므로 그 전 ACK·전송은 무효가 된다.
APPLIED·FAILED·SENT의 ACK 증거는 `device_alarm_acks`(V3)에 남아 30일 동기화 로그 정리와 무관하다. 현재 revision = C.

| 상태 | 언제 |
|---|---|
| `OFF` | 기기 받기 꺼짐, 이 알람 binding 꺼짐, 또는 참여 안 함(그룹 알람은 현재 멤버십 기간의 참여만) |
| `APPLIED` | 현재 세션이 revision ≥ C를 APPLIED로 ACK했거나 `AckBatch.alarms`로 보고 |
| `FAILED` | 현재 세션이 C를 FAILED/UNSUPPORTED로 ACK, 또는 C 이벤트의 현재 세션 전송이 dead |
| `SENT` | 현재 세션이 C를 RECEIVED/STALE로 ACK, 또는 C 이벤트가 현재 세션으로 FCM에 넘겨짐(전달 ≠ 적용) |
| `PENDING` | C 이벤트의 현재 세션 전송이 대기·재시도 중 |
| `UNKNOWN` | 위 어느 것도 아님: 변경을 만든 기기(푸시 제외)가 아직 ACK 안 함, 푸시 주소 없음, 변경 뒤(또는 재로그인 뒤) 스냅숏만 받고 보고 안 함, C 이벤트가 보존 로그(30일)보다 오래됨, 로그아웃한 기기 |

요약 `pendingAlarms` = PENDING+SENT, `failedAlarms` = FAILED. UNKNOWN은 “미적용”으로 세지 않는다.

**클라이언트 계약(I3, 재검증 7번)**: 기기는 정의를 적용할 때마다 그 사실을 서버에 알린다 — 푸시·동기화로 받은 정의 이벤트는 `acks`(APPLIED, `appliedRevision`)로, 이벤트가 없는 경우는 `AckBatch.alarms`(`alarmId`, `appliedRevision`)로 보고한다. 이벤트가 없는 경우는 ① 로그인·재로그인·410 뒤 스냅숏으로 받은 정의 ② **자기가 저장한 변경**(서버는 변경을 만든 기기에 푸시를 보내지 않는다. 같은 이벤트가 동기화 로그에는 있어 나중에 ACK할 수도 있지만, 계약은 저장 응답(200/201)의 `revision`을 적용한 직후 `AckBatch.alarms`로 바로 보고하는 것)이다. 보고하지 않으면 그 기기는 UNKNOWN으로 남는다.

V3 이전의 `delivery_acks`는 세션을 알 수 없어 옮기지 않았다: 배포 직후 기존 기기는 다음 ACK·보고 전까지 UNKNOWN.
`Db.blockingTx`는 직렬화 실패·deadlock(40001/40P01)을 Exposed 예외뿐 아니라 원시 JDBC 예외에서도 최대 3회 재시도한다(그룹 간 교차 emit 등 드문 교착 대비).

## 4. 결정·문서와 다른 점

| 항목 | 결정 | 근거·영향 |
|---|---|---|
| 자동 승계 미접속 기준 | **30일 이상 활동 없음이면 제외**(정확히 30일도 제외), `SUCCESSION_INACTIVE_DAYS`(기본 30)로 서버 설정. shared 상수 `OwnershipSuccession.INACTIVE_AFTER` | D1 “30일은 제안값”. 활동 = 그 사용자의 모든 기기·브라우저 행(철회된 행 포함) `last_seen_at` 최댓값. `last_seen_at`은 인증 요청 때 5분 간격으로만 갱신되므로 경계 오차는 최대 5분 |
| 승계 동률 | 같은 `joined_at`이면 userId(소문자 UUID 문자열) 작은 쪽 | 결정적 결과(fixture) |
| 지정 후계자 무효 | 나가기는 422 `SUCCESSOR_NOT_AVAILABLE`(사용자가 바로 다시 고름), 계정 삭제는 자동 규칙으로 대체 | 삭제 권리를 승계 선택이 막지 않게(m4-api-gap G9 ④) |
| successorConsent | `memberships.successor_consent` 열·`PATCH /groups/{id}/members/me`·`GroupDto.successorConsent`는 남기되 **어떤 판정에도 쓰지 않음** | 호환 규칙(필드 삭제는 출시 전 정리 때, Flyway) |
| 새 Owner 신호 | `SYNC_FETCH_HINT(ROLE_CHANGED)` + `notifyGroup`. 별도 reason(OWNERSHIP_TRANSFERRED)은 두지 않음 | m4-api-gap G9 ⑥. 원인 배너는 G9b(S1-b) |
| 승계 결과 노출 | `GroupDto`에서 빼고 `GET /groups/{id}/succession-preview`로만(Owner, 호출 때 1회 계산, 사용자당 시간 20회), 내보내기·열람에는 없음 | 리뷰 2번: 조회마다 다시 계산되면 Owner가 다른 Admin의 재접속 시각을 ~5분 단위로 추적할 수 있었다. 사유(누구를 왜 건너뛰었는지)는 말하지 않는다. 다만 미리보기 결과가 바뀌는 것으로 장기 미접속을 짐작할 여지는 남는다(시간당 20회로 제한) |
| G1 `UNKNOWN` | 계약에 상태 1개 추가(정의는 3.1) | 서버에 증거가 없을 때 거짓 “미적용”보다 “모름”이 안전 |
| G1 증거 저장 | Flyway V3 `device_alarm_acks`(기기·알람당 1행, 세션 epoch 포함) | 리뷰 1번. 재로그인 무효·30일 로그 정리와 무관. **운영 미적용** |
| 참여 끄기 | 원격 해제·스누즈 수신 동의도 철회 | 리뷰 5번(동의 기본 꺼짐). 다시 참여하면 동의는 처음부터 다시 받는다(앱 2단계, 웹은 켤 수 없음) |
| G6 실패 상태 | 422 `EXPORT_FAILED` + 상태 전용 경로 | 200 파일과 200 JobStatus가 둘 다 JSON이라 구분이 모호해서 |
| G8 범위 | 최근 7일 생성분(만료·폐기·소진 포함, 상태는 필드로 판단) | 최대 TTL이 7일 |
| SSE `event: user` | 사용자 샤드(64) 단위라 같은 샤드의 다른 사용자 변화로도 올 수 있음 | `event: group`과 같은 비영속 “다시 읽기” 힌트라 데이터 노출 없음 |
| G4 힌트 | 다른 기기(웹 포함)가 끌 때만. 그 기기의 사용자 로그에도 남아 다른 내 기기·웹이 SSE/REST로 본다(aggregateId로 대상 구분) | 대상 기기는 `GET /devices`로 자기 `alarmEnabled`를 확인하고 예약을 지운다(클라이언트) |
| **PRD 6.4 해석: 거절 수신 = 보냄** | 철회 행이 거절(400/409/422 등)을 한 번이라도 받으면 세션 철회를 막지 않는다. 철회 행은 그대로 남아(차단 유지, purge 뒤에도 유지) 같은 계정 재로그인 때 다시 간다. 무응답·401·408·429·5xx만 겪은 행은 계속 세션 철회를 기다린다 | PRD 6.4 세션 “끝나지 않은 철회를 모두 보낸 뒤”에서 거절은 서버에 도달한 것이라 ‘보냄’을 충족한다고 본다. 로그아웃 뒤 서버 세션 누수(PRD 8절 ‘로그아웃 누수’, 11절 ‘세션·탈퇴 처리 누수’) 방지가 우선이고, 세션이 철회되면 이 기기는 원격 effect를 받지 않아 수신 차단 목적도 달성된다. 오케스트레이터 결정(2026-10-22, 리뷰 alt2 재확인). PRD 문구는 바꾸지 않았다(10.7) |

## 5. 남은 일

**S1-b(Flyway 1회로 묶어 승인 요청, 운영 마이그레이션은 사용자 확인 필요)**

| ID | 필요한 변경 | 계약 상태 |
|---|---|---|
| G3 | `devices.display_name`(1~40자) 저장·`DeviceDto.displayName` 채움 | 계약·형식 검사 완료 |
| D2 | `groups.color`(0~5) 저장·`GroupDto.color` | 계약·형식 검사 완료 |
| D5 | `alarms.updated_by` → `AlarmDefinitionDto.updatedByDisplayName`(삭제된 사용자는 null) | 계약 완료 |
| G9b | `groups.owner_changed_at`·`owner_change_reason`·`previous_owner_id` → `GroupDto.ownerChange` | 계약 완료 |
| 정리 | `memberships.successor_consent` 열·관련 필드 삭제(출시 전) | — |
| (이미 V3) | `device_alarm_acks`는 리뷰 1번으로 **V3에 들어가 있다**. S1-b 묶음은 V4가 되며, V3와 함께 운영 적용 승인을 받는다 | — |
| (선택) | `sync_events(user_id, aggregate_id)` 인덱스(G1 조회, 사용자 로그가 31일 보존이라 지금은 순차 스캔으로 충분) | — |

**S1-b(Flyway 없음)**: G11 `GET /plan`(계약 `SchedulePlanResponse`), G12 `POST /devices/{id}/resync`(reason `RESYNC`), G13 `HistoryItem.effects`.

**P8 나머지 중 아직 안 한 것**: `app_preference`(언어·12/24·주 시작·테마·볼륨 키·첫 저장 여부, UI 전용·purge 제외)와 날짜 범위 기록 조회 쿼리(A7). 둘 다 화면 작업(A1/A7)과 함께 정하는 편이 낫다고 보고 넘겼다.
**Android 연동(androidApp 담당)**: 새 `RevocationKind`(`DEVICE_RECEIVE_OFF` → `PATCH /devices/{id} {alarmEnabled:false}`, `SHARE_OFF` → `PUT /groups/{id}/members/me/sharing {shareResponse:false}`)의 경로 매핑은 아직 없다. 재검증 2번으로 `enqueueRevocation`은 `@OptIn(RevocationOutboxApi::class)` 없이는 부를 수 없고, `ApiOutboxUploader`의 “모르는 kind” 분기 한 줄을 `OutboxRouting.keepWhenUnmapped`로 바꿔 알려진 철회 kind는 TERMINAL이 아니라 NOT_CONFIGURED(행 유지)가 된다. 매핑을 넣을 때 opt-in을 연다. 앱은 서버 값(스냅숏·이벤트·응답)을 `applyServerConsent`·`applyServerReceive`·`applyServerSharing`으로 원장에 넣고, 판정은 `loadConsent`·`receiveEnabled`·`shareResponse`로 읽는다(대기 중 끄기 우선). 철회 행은 2xx 본문(ParticipationDto·DeviceDto·SharingDto)과 함께 `completeConsentRevoke`·`completeReceiveOff`·`completeShareOff`로만 끝낸다(`complete`는 거부, 본문을 못 읽으면 다시 보냄). 실패 응답은 상태 코드와 함께 `fail(id, status, error, nextAttemptAt)`로 넘기고 종결 여부는 shared `OutboxRouting.ends`가 정한다(철회는 403/404/410만). 지금 `ApiTransport.send`는 상태 코드만 돌려주므로 본문 전달을 넣어야 한다(10.6 M4 착수 조건).

**검증 공백**: 실제 앱(FCM 수신 → ACK)으로 G1 상태가 바뀌는지는 I2/I3에서, 운영 PostgreSQL에서의 동시성·성능은 배포 후 확인. Android assemble·앱 단위 테스트·웹 빌드는 이번에 실행하지 않았다(계약 추가가 앱 컴파일을 깨지 않는 것만 확인).

## 6. 이중 리뷰 반영 (2026-10-22, codex 조건부 P2 1건 · Claude 조건부)

각 항목은 먼저 회귀 테스트(`S1aReviewTest`)로 재현해 실패를 확인한 뒤 고쳤다(7/7 실패 → 통과).

| # | 지적 | 수정 | 커밋 | 테스트 |
|---|---|---|---|---|
| 1 | G1: 재로그인 뒤에도 이전 세션의 APPLIED가 쓰임 / `sync_events`(30일 정리)에 묶여 오래된 알람이 영구 UNKNOWN | V3 `device_alarm_acks`(세션 epoch 포함), 현재 세션 증거만 사용(3.1), 스냅숏 적용 보고 `AckBatch.alarms` | `d2adbef` | `g1AppliedBelongsToTheSessionThatReportedIt`(재로그인 → UNKNOWN, 보고 → APPLIED, 미래 revision·남의 알람 무시, 로그아웃 → UNKNOWN), `g1AppliedSurvivesSyncLogRetention`(31일 뒤 로그 0건에도 APPLIED) |
| 2 | 승계 결과가 GroupDto 조회마다 재계산되어 재접속 추적 가능 | 필드 제거, `GET /groups/{id}/succession-preview`(Owner만·1회 계산·시간당 20회) | `d75d794` | `successionPreviewIsOwnerOnlyRateLimitedAndNeverExported`, `S1aTest.d1OwnerLeaving…`, 매트릭스 |
| 3 | 계정 삭제·초대 수락이 users → group 순으로 잠가 반대 순서 | 그룹 행 먼저(삭제는 가진 그룹 전부를 UUID 순으로), 그다음 users 행 | `d75d794` | `deletionAndInviteAcceptTakeTheGroupBeforeTheUser`(다른 연결이 그룹 행을 쥔 동안 두 요청이 users 행을 잡지 않음을 `FOR UPDATE NOWAIT`로 확인), `ownerLeavingWhileSuccessorDeletesOrAJoinerAccepts`(동시 3회 + 수락 동시) |
| 4 | 복원 재적용이 사용자가 고른 후계자를 무시 | `MEMBERSHIP_ENDED` detail에 `successor=<id>`/`archive`, 재적용 때 다시 Owner인 멤버는 그 선택(무효면 자동)으로 먼저 넘김 | `d75d794` | `restoreReappliesTheChosenSuccessorOrFallsBack` |
| 5 | 참여를 꺼도 원격 동의 플래그가 남아 다시 참여하면 되살아남 | 참여 끄기 = 두 동의 철회(새 epoch·SELF·대기 명령 취소·원장), 꺼진 행의 동의는 OFF로 취급 | `1a7a349` | `optingOutRevokesRemoteConsentSoItNeverComesBack` |
| 6 | 내보내기에 승계 정보가 섞이지 않는지 회귀 검사 | (2번으로 필드 자체가 없음) | `1a7a349` | `successionPreview…NeverExported`(내보내기 본문에 `autoSuccessor`·다른 멤버 ID 없음), `RightsTest` |
| 7 | 문서 | 이 문서 3.1·4·6·7절 | — | — |

## 7. README(지금 worklog.md) 반영 필요 (오케스트레이터)

README(지금 worklog.md) 결정 기록에 아래를 옮겨 적어야 한다(이 작업은 README를 고치지 않았다).

- G1 적용 상태에 `UNKNOWN` 추가(3.1의 정의), 스냅숏 적용 보고 `AckBatch.alarms`, 증거는 기기 현재 세션 기준.
- G6 실패한 내보내기는 202가 아니라 **422 `EXPORT_FAILED`**, 상태 전용 `GET /account/export/{jobId}/status`, 다운로드 응답 헤더 `X-Export-Expires-At`.
- D1 나가기에서 지정한 후계자가 무효면 **422 `SUCCESSOR_NOT_AVAILABLE`**(계정 삭제는 자동 규칙으로 대체).
- 자동 승계 미접속 기준은 **정확히 30일도 제외**(`now - 최근 활동 >= 30일`), 서버 설정 `SUCCESSION_INACTIVE_DAYS`.
- 승계 결과는 `GroupDto`·내보내기·열람에 넣지 않고 Owner 전용 미리보기(시간당 20회)로만.
- 참여를 끄면 그 알람의 원격 해제·스누즈 수신 동의도 철회된다(웹 포함, 다시 참여해도 되살아나지 않음).
- Flyway **V3 `device_alarm_acks`는 로컬·테스트에만 적용**, 운영 배포(=자동 마이그레이션)는 사용자 승인 후.
- storage v4(기기 DB): 철회류 outbox(`RevocationKind`)는 먼저 보내고 세션 철회는 마지막, 계정 purge 때 대기 중 철회는 남고 초안은 지운다(“초안 버리고 로그아웃”일 때만 purge), 오프라인 재동의는 R0 기준 임시 동의로 저장하고 신규 명령 수신에는 쓰지 않는다.
- 409 3-way 비교 필드는 이름·시각·반복(요일+종료일 한 묶음)·시간대·시작일·켜짐 6개, 양쪽이 다르게 바꾼 필드는 기본 최신, 기본 조합이 무효면 자동 병합 없이 다른 필드 전부를 사용자가 고른다(`needsChoice`).
- 서버 응답(동기화·재동의 200·409 본문)은 revision이 더 크고 동의 epoch를 낮추지 않을 때만 반영한다(늦게 온 응답이 철회를 되돌리지 않음).
- 끝나지 않은 철회가 있으면 세션 철회(로그아웃)는 보내지 않고 기다린다. 단 서버가 거절(400/409/422)한 철회는 보낸 것으로 본다(PRD 6.4 해석: 거절 수신 = 보냄, 10.7). 로그아웃·재로그인 뒤에도 대기 중인 동의 철회·기기 수신 끄기·응답 공개 끄기가 서버 스냅숏보다 우선한다.
- 승계 미리보기 결과는 (Owner, 그룹)마다 24시간 유지하고 멤버 구성이 바뀔 때만 다시 계산한다(활동 변화로는 바뀌지 않음).
- 정의를 적용한 기기는 스냅숏으로 받은 것과 자기가 저장한 것도 `AckBatch.alarms`로 보고한다(3.1).
- 동의·기기 수신·응답 공개는 **확정값(서버 응답만 씀) + 보내지 않은 끄기(outbox의 열린 행)** 두 사실을 읽을 때 조합해 판정한다. 확정값에 대기 표시를 써 넣지 않는다(storage v5에서 `consent_state.pending_revoke_*` 제거). 서버 값은 보내지 않은 철회를 지우지 못한다(10절).
- 철회 행은 서버 응답을 확정값에 반영하면서 같은 트랜잭션에서만 끝난다. 종결 응답(403/404/410)이면 끄기도 끝나고 서버 값이 정한다. 400/409/422는 종결이 아니다: 행을 남겨 차단을 유지하고, 같은 멱등 키로 백오프 재시도하며, 오류를 앱이 보여 준다(10.6). 이렇게 거절받은 철회는 세션 철회를 막지 않는다(10.7).
- 기기 수신(`DeviceDto.alarmEnabled`)은 버전이 없어 마지막 서버 값이 이긴다. 앱은 철회 outbox를 보낸 뒤 기기 목록을 받는다(근본 해결은 서버 버전, 10.5).

## 8. P8 나머지 — 3-way·초안·임시 동의·storage v4 (커밋 `b6c9fee`·`3049f34`)

| 항목 | 구현 | 검증 |
|---|---|---|
| `DefinitionMerge.threeWay`(shared) | 필드: TITLE·TIME·REPEAT(요일+종료일, 한 번 울림에는 종료일이 없어서 묶음)·ZONE·START_DATE·ENABLED. 한쪽만 바뀜 → 그쪽, 양쪽이 같게 바꿈 → 그 값, 다르게 바꿈 → 충돌(기본 최신). `needsChoice` = 사용자가 정해야 하는 필드(충돌). 기본 조합이 무효 규칙(시작일 > 종료일 등)이면 **자동 병합 없음**: `defaultValid=false`, `merged=null`, mine과 latest가 다른 모든 필드(한쪽만 바뀐 것 포함)가 `needsChoice`(재검증 3번, 이전의 “최신 그대로” 폴백 제거). `resolve(choices)`는 무효 조합이면 null | `merge.json` 9케이스(무효 기본값 → 선택 필요, 전 필드 충돌 포함) |
| `DraftPolicy`·`DefinitionDraft`(shared) | 시작 때 확정 정의를 base로 복사, 재편집·재시도·재전송에 base 고정, 신규 초안은 rev 0·base 없음·생성(POST, 같은 Idempotency-Key), 3-way 해결 뒤에만 최신을 base로. 응답 분류: 2xx 확정(초안 삭제) / 409 `REVISION_CONFLICT` 충돌(초안 유지) / 409 `IDEMPOTENCY_IN_PROGRESS`·401·429·5xx·응답 없음 재시도 / 404 `NOT_FOUND` 거절 / 그 밖의 4xx는 그 코드로 거절(초안·base 유지) | `draft.json` 응답 18·흐름 3(강등 거절 → 재편집 → 재시도, 신규 초안 보관 거절, 충돌 → 해결 → 삭제 거절) |
| 기기 임시 동의(shared `LocalConsent`) | `pendingGrant`(R0, R0 때 켜져 있던 종류, R0 이후 철회한 종류), `source`, `unmet`. `grantLocally`(첫 임시 켜기에서 R0 고정), `revokeLocally`(대기 중인 같은 종류의 임시 켜기 취소), `reconsentBase`(대기 철회 응답 또는 철회가 없으면 현재 확정값으로 `ReconsentCas` 판정), `acceptGrant`, `rejectGrant`(서버 값 채택·`unmet`), `clearUnmet`. 임시 켜기는 수신 명령 허용에 쓰지 않는다(서버 수락 뒤에만) | `reconsent.json` local 6흐름(수락, 사이 쓰기로 거절·채택, 확정값 이동 거절, 이동 없음 수락, 철회가 임시 켜기 취소, 대기 철회 미응답 오류) |
| storage v4(`3.sqm`) | `definition_draft`(base/draft 열 분리, scope·group_id, 상태·사유, 키), `consent_state`에 임시 동의·출처·unmet 열(+ “임시 켜기가 있으면 R0가 있다” CHECK), outbox kind `DEVICE_RECEIVE_OFF`·`SHARE_OFF`. SQLite 3.22(API 29)는 CHECK·제약 열을 제자리에서 못 바꾸므로 outbox·consent_state를 **이름 변경 → 새로 만들기 → 복사 → 옛 표 삭제**로 다시 만든다 | `LedgerMigrationTest`: v3 행 보존(outbox id·상태·시도 횟수, consent 값), 새 열 기본값, AUTOINCREMENT 이어짐, v3는 새 kind 거부·v4는 허용, 새로 만든 v4 스키마와 동일(열 하나를 일부러 빼면 실패함을 확인) |
| `LocalLedger` | `saveDraft/draft/drafts/deleteDraft`, `grantConsentLocally`, `enqueueRevocation(RevocationKind)`, `logoutWarning`(초안 수·대기 철회 수), `due()` 정렬 = 철회류 → 그 밖 → 세션 철회 마지막, `purgeNamespace`는 대기 중 철회류를 남기고 초안은 지움 | `LocalLedgerTest` 3개 추가 |

결정:
- 새 kind는 `OutboxKind`에 넣지 않고 `RevocationKind`로 분리했다. androidApp `ServerContract.forOutbox`가 `OutboxKind`의 빠짐없는 `when`이라 값을 늘리면 앱 컴파일이 깨진다(이번 작업은 androidApp 수정 금지). 저장 문자열은 같은 outbox 표를 쓴다(5절 Android 연동 주의).
- 세션 철회(`SESSION_REVOKE`)는 정렬 맨 뒤이고, 같은 namespace에 끝나지 않은 철회(재시도 대기 포함)가 하나라도 있으면 **아예 내주지 않는다**(재검증 2번): 먼저 나가면 철회가 쓸 세션이 끝난다. 철회가 영구히 실패(5xx 반복)하면 서버 쪽 세션 철회도 그만큼 늦어진다 — 로컬 세션·캐시는 이미 지워지므로 개인정보 면에서 철회 쪽을 우선했다. 계정 purge에서 대기 중인 세션 철회는 지금처럼 지운다(토큰이 없어 보낼 수 없음).
- 초안 내용은 JSON이 아니라 열로 저장했다(CHECK로 불변식 고정: 신규 ⇔ base 없음, 거절 ⇔ 사유 있음, 그룹 ⇔ group_id).
- 3-way 비교에 시작일·켜짐까지 넣었다(시안은 4필드). 시안에 없는 필드는 대개 한쪽만 바뀌므로 화면에는 충돌 필드만 보여 주면 된다.

## 9. 재검증 반영 (2026-10-22, codex 반려 P1·P2 · Claude 조건부 중 2·낮음 5)

각 항목은 먼저 fixture·테스트로 재현해 실패를 확인한 뒤 고쳤다(shared fixture 20건 어긋남, storage 4건, 서버 1건 실패 → 수정 → 통과).

| # | 지적 | 수정 | 커밋 | 테스트 |
|---|---|---|---|---|
| codex P1 | `acceptGrant`·`rejectGrant`가 revision 비교 없이 확정값을 덮어, 최신 철회 R12/OFF 뒤 늦은 R11/ON 응답이 동의·epoch를 되돌림 | `LocalConsent.isNewer`(revision이 더 크고 동의 epoch를 낮추지 않음)를 `applyServer`(아니면 STALE)·`acceptGrant`·`rejectGrant` 모든 응답 경로에 적용. 오래된 응답은 임시 켜기를 더 새 확정값 기준으로 정리만 한다(`unmet`) | `7cc7943` | `reconsent.json` local: 늦은 수락·늦은 거절·epoch 역행 |
| codex P2 | 철회 우선이 “보낼 시각이 된 행” 사이에서만 보장 → 재시도 대기 철회가 있으면 `SESSION_REVOKE`가 먼저 나가 세션 종료 | `selectDueOutbox`: 끝나지 않은 철회가 하나라도 있으면 `SESSION_REVOKE`를 고르지 않음 | `37e1f8e` | `sessionRevokeWaitsForEveryOpenRevocation`, 기존 정렬 테스트 갱신 |
| Claude 중 1 | purge 뒤 재로그인하면 `consent_state`(대기 철회 표시)가 사라져 스냅숏의 ON이 원격 명령을 허용 | 저장·읽기 때 같은 namespace의 끝나지 않은 `CONSENT_REVOKE` 행(payload `type`, 못 읽으면 둘 다)으로 대기 철회를 다시 세움. 기기 수신 끄기·응답 공개 끄기는 `receiveEnabled`·`shareResponse`가 같은 규칙 | `37e1f8e` | `pendingRevocationsBeatTheSnapshotAfterAPurge` |
| Claude 중 2 | `enqueueRevocation`이 public인데 앱 업로더는 모르는 kind를 TERMINAL → 철회가 조용히 사라질 수 있음 | `@RequiresOptIn` `RevocationOutboxApi`, `OutboxRouting.keepWhenUnmapped`(알려진 철회 kind는 행 유지), 앱 `ServerContract.kt`의 모르는 kind 분기 **한 줄**을 이 함수로(NOT_CONFIGURED) | `37e1f8e` | `revocationKindsAreKeptWhenAnUploaderCannotRouteThem`, `:androidApp:testDebugUnitTest` 49 통과 |
| Claude 낮음~중 3 | 무효 기본 병합이 충돌 없이 최신을 돌려줘 사실상 LWW | `defaultValid`·`needsChoice` 노출, 무효면 `merged=null`·다른 필드 전부 선택 대상 | `c5fe7f3` | `merge.json` `invalid-default-needs-a-choice`(기대값 수정), 모든 케이스에 `needsChoice` 검사 |
| Claude 낮음 4 | 승계 미리보기 제한이 약함 | (Owner, 그룹)별 24시간 캐시, 멤버 구성(누구·역할·멤버십 기간·보관)이 바뀔 때만 재계산, 시간당 20회 제한 유지. 실제 나가기·삭제는 항상 실시간 규칙 | `8132bff` | `successionPreviewIsStableForADayUnlessMembershipChanges`, 기존 미리보기 테스트는 하루 뒤 재확인으로 갱신 |
| Claude 낮음 5 | `grantLocally` 빈 집합 | `require(types.isNotEmpty())` | `7cc7943` | `reconsent.json` `empty-grant-is-an-error` |
| Claude 낮음 6 | 3.sqm: 대기 철회 행의 출처·AUTOINCREMENT 시퀀스 | 대기 철회가 있던 행은 `LOCAL_REVOKE`, `sqlite_sequence`를 옛 표에서 복사(삭제된 id 재사용 없음) | `37e1f8e` | `LedgerMigrationTest`(삭제된 id 3 다음은 4, 출처 LOCAL_REVOKE) |
| Claude 낮음 7 | 변경을 만든 기기의 보고 계약 | 3.1 “클라이언트 계약” | 문서 | — |

androidApp 변경은 위 한 줄뿐이다(지시 범위 내 최소 수정).
“Claude 중 1”의 방식(저장·읽기 때 열린 철회 행으로 대기 표시를 다시 세워 `consent_state`에 저장)은 그 저장된 표시가 철회보다 오래 남아 codex 2차 P2가 됐다. 10절에서 표시를 저장하지 않는 모델로 바꿨다.

## 10. 재검증 2차 반영 — 동의·철회 단일 진실 모델 (2026-10-22, codex 반려 P2, 커밋 `042ccf3`)

지적(`LocalLedger.kt:353`): 철회 응답 OFF/R12를 outbox 행이 아직 PENDING일 때 저장하면 `saveConsent`가 열린 행에서 대기 철회를 `consent_state.pending_revoke`에 다시 써 넣었다. `complete()`는 행만 끝내서 표시가 남고, 같은 R12는 중복으로 무시되며, 재동의 ON/R13에서도 표시가 유지되어 수신이 영구 차단됐다.
원인은 같은 사실(“서버가 아직 받지 않은 철회”)이 outbox 행과 `consent_state` 열 두 곳에 있고 서로 다른 때 갱신된 것이다.
재현(수정 전 코드): 원장 2건(응답 먼저 저장 → complete → R12 중복 → R13 / 철회 → 로그아웃 → 재로그인 스냅숏 → R12 → complete → R13, 둘 다 R13에서 차단)과 fixture 1건(다른 기기의 철회 R12 OFF·재동의 R13 ON이 이 기기의 미전송 철회를 지워 R13에서 허용)이 실패 → 수정 → 통과.

### 10.1 모델: 사실마다 원천 하나

| 사실 | 원천 | 쓰는 곳 | 순서 |
|---|---|---|---|
| 확정 동의 | `consent_state`(revision·epoch·허용·범위) | 서버 값만: `applyServerConsent`(동기화·스냅숏·이벤트), `completeConsentRevoke`(철회 응답), `accept/rejectConsentGrant`(재동의 200·409) | revision이 크고 동의 epoch를 낮추지 않을 때만. 뒤로 가는 사본 저장은 거부 |
| 보내지 않은 동의 철회 | outbox의 열린 `CONSENT_REVOKE` 행(payload type, 못 읽으면 둘 다) | `revokeConsentLocally`(payload는 원장이 만듦) | 행이 끝날 때까지 |
| 기기 수신 확정값 | `device_receive`(v5) | 서버 값만: `applyServerReceive`, `completeReceiveOff` | 버전 없음 → 마지막 값(10.5) |
| 응답 공개 확정값 | `share_state`(v5) | 서버 값만: `applyServerSharing`, `completeShareOff` | shareRevision이 클 때만 |
| 보내지 않은 수신 끄기·공개 끄기 | outbox의 열린 `DEVICE_RECEIVE_OFF`·`SHARE_OFF` 행 | `enqueueRevocation` | 행이 끝날 때까지 |
| 오프라인 재동의 | `consent_state`의 임시 동의 열·출처·미반영 배지 | `grantConsentLocally`, 철회가 같은 종류를 취소 | CAS는 열린 철회가 없을 때만 |

판정은 읽을 때 조합하고 어디에도 저장하지 않는다.
- 원격 해제/스누즈 수신 = 확정 동의가 그 종류 ON **이고** 그 종류의 열린 철회 행이 없음(`LocalConsent.allows`·`receiver`, 열린 철회면 수신 guard `PENDING_REVOKE`).
- 기기 수신·응답 공개 = 열린 끄기 행이 있으면 false, 없으면 확정값(모르면 null).
- 서버 값은 열린 철회를 지우지 못한다. 같은 종류를 OFF로 보여 줘도 다른 기기의 철회일 수 있고, 그 뒤 재동의가 오면 이 기기 철회가 다시 꺼야 한다. 열린 철회는 자기 응답(`revokeSettled`, 응답은 더 새로울 때만 확정값이 됨)이나 종결(`revokeDropped`)로만 풀린다.

### 10.2 전이표

| 입력 | 확정값 | 열린 행 | 임시 동의 | 비고 |
|---|---|---|---|---|
| 로컬 철회 T | — | +T(같은 트랜잭션) | T 취소, R0 이후 철회에 T | 출처 LOCAL_REVOKE, 즉시 차단 |
| 서버 값 S | 더 새로우면 S | — | — | 사본이 없으면(재로그인 직후) S로 만든다 |
| 철회 2xx 응답 A | 더 새로우면 A | 그 행 DONE(같은 트랜잭션) | — | 사본이 없으면 A로 만든다. 반복 무해, purge로 사라진 행이면 무시 |
| 철회 종결(403/404/410) | — | 그 행 DEAD | — | 끄기도 끝, 서버 값이 정한다(PRD 6.4 종결) |
| 철회 거절(400/409/422 등) | — | 행 유지(시도 수+1, 다음 시도 시각, 오류, 거절 상태 `refused_status` 기록) | — | 계속 차단, `revocationErrors`로 표시. 세션 철회는 막지 않음(거절 수신 = 보냄, 10.7) |
| 철회 무응답·401/408/429/5xx | — | 행 유지(시도 수+1, 다음 시도 시각, 오류 기록, 거절 상태는 그대로) | — | 계속 차단, `revocationErrors`로 표시. 거절을 받은 적이 없으면 세션 철회를 계속 기다림 |
| 철회 행에 `complete(id)` | — | 거부 | — | 응답 없이 행만 끝내는 길을 없앴다 |
| 재동의 CAS base | — | 열린 철회가 있으면 계산 거부 | R0 vs 확정값(마지막 철회 응답 또는 더 새 값) | 사이에 다른 쓰기가 있으면 거절·채택 |
| 재동의 200 R / 409 S | 더 새로우면 R / S | — | 비움 | 미반영 배지 규칙 그대로 |
| 로그아웃(purge) | 지움 | 열린 철회는 남김, 끝난 행·세션 철회는 지움 | 지움 | 재로그인 스냅숏보다 열린 철회가 우선 |
| 오래된 사본 저장 | 거부 | — | — | 확정값은 뒤로 가지 않고, 끝난 철회는 사본으로 되살아나지 않는다 |

세션 철회는 열린 철회가 하나라도 있으면 나가지 않는다(9절). 철회는 응답과 함께만 끝나므로 응답 본문을 못 읽은 업로더는 행을 남긴다(RETRY, 같은 Idempotency-Key 재전송은 같은 응답).

### 10.3 바뀐 계약

- shared `LocalConsent`: `applyServer`·`acceptGrant`·`rejectGrant`는 `pendingRevoke`를 바꾸지 않는다(이전에는 서버가 OFF를 보이면 지웠다). 새 전이 `revokeSettled(types, answer)`·`revokeDropped(types)`. `reconsentBase(response = null)`은 열린 철회가 있으면 오류, 응답을 생략하면 확정값을 쓴다. 다른 알람·사용자 값은 거부.
- storage v5(`4.sqm`): `consent_state`를 다시 만들며 `pending_revoke_dismiss/snooze`를 빼고 나머지 열을 그대로 복사, `device_receive`·`share_state` 추가. v4의 대기 표시 중 열린 행이 없는 것(고착)은 사라지고 열린 행이 있는 것은 그 행으로 계속 막힌다. 앱은 아직 outbox를 보내지 않아(M4 전) 실제 기기에 “끝났는데 응답이 반영 안 된” 철회 행은 없다.
- `LocalLedger`: `revokeConsentLocally(…, idempotencyKey, now)`(payload를 types로 만듦, 키 중복이면 실패), `applyServerConsent`, `completeConsentRevoke`, `acceptConsentGrant`, `rejectConsentGrant`, `applyServerReceive`, `applyServerSharing`, `completeReceiveOff`, `completeShareOff`, `receiveEnabled(ns, deviceId): Boolean?`, `shareResponse(ns, groupId): Boolean?`, 실패 응답 `fail`·`revocationErrors`(10.6). `enqueueRevocation`은 동의 철회를 받지 않는다. `saveConsent`는 큐에 없는 대기 철회와 뒤로 가는 확정값을 거부한다.
- androidApp: 테스트 `EngineCoreTest` 2줄(행 없이 대기 철회를 저장하던 지름길 → `revokeConsentLocally` 뒤 종결). 앱 코드는 그대로다.

### 10.4 테스트

| 테스트 | 고정하는 것 |
|---|---|
| `RevocationOrderTest` 단일 행 3개(동의·응답 공개·기기 수신) | 철회 응답×2·더 오래된/같은/더 새 서버 값·로그아웃·종결(404)·거절(400)의 **모든 순서**(종류마다 540 → 리뷰 alt2에서 1,020 → 재확인에서 일시 실패 포함 1,140). 구현과 따로 쓴 참조 모델(행이 열렸는가, purge 이후 가장 새 서버 값)과 매 단계 확정값·허용·수신 guard·epoch·due(세션 철회 보류)·로그아웃 경고 수를 비교하고, 같은 DB를 새 원장으로 다시 읽어도 같아야 한다(재시작). 변이 검사: 응답 무시·열린 행 무시·공개 revision 무시·수신 응답 누락을 넣으면 각각 실패 |
| `aRevokeAnswerInEitherOrderNeverLeavesTheRevokeBehind` | codex P2 그대로: 응답 먼저/동기화 먼저, R12 중복, R13 허용 |
| `aRevokeTakenAfterTheReloginNeverSticks` | 철회 → 로그아웃 → 재로그인 스냅숏 차단 → 응답 → R13 허용 |
| `anUnreadableRevokeBlocksBothUntilItEnds` | payload 해석 실패 = 둘 다 차단, 서버 400은 행 유지·오류 표시, 404 또는 응답으로만 끝남 |
| `aPendingRevokeExistsOnlyAsAQueuedRow` | 행 없는 대기 철회 저장 거부, 철회 열 없음, `complete` 거부(세 종류), 종류·namespace·알람 불일치 거부, 없는 행 무시 |
| `aStaleCopyCanNeitherRollBackNorReviveARevoke` | 응답 전에 읽은 사본을 응답 뒤 저장 → 거부, 저장값 유지 |
| `reconsentWaitsForTheRevokeAnswerAcrossARestart` | 응답 전 CAS 계산 거부, 재시작 뒤 저장값만으로 base(R12 = R0+1) → 수락 |
| `queuedOffsBeatTheServerValueAndEndOnlyWithTheirAnswer` | 수신·공개 끄기: 재로그인 스냅숏보다 우선, 응답과 함께 끝, 오래된 공개 값 무시, 종결 |
| 기존 5개(`pendingRevokePersists…`, `pendingGrant…`, `pendingRevocationsBeat…`, `sessionRevokeWaits…`, `revocationsGoFirst…`) | 새 API로 갱신: payload를 원장이 만들고 키 중복은 실패, 철회는 응답과 함께 끝냄 |
| `LedgerMigrationTest` v4→v5 1개 + v3 경로 갱신 | 나머지 열 보존, 고착 사본 해제, 열린 행은 계속 차단, 임시 동의 보존, 새 표 사용, 새로 만든 v5와 동일 |
| fixture `consent.json` local 1 → 7흐름 | 기존 흐름 기대값 재계산(R7 OFF 뒤에도 응답 전까지 대기) + 서버 값이 미전송 철회를 못 지움, 응답 먼저·동기화 먼저 → R13, 늦은 응답·오래된 동기화 무시, 종결 → 서버 값, 두 종류 독립 |
| fixture `reconsent.json` local 10 → 13흐름 | 기존 3흐름을 `revokeSettled`로(응답 전 base 오류 추가) + 동기화가 먼저 와도 응답 뒤에만 CAS(R13 수락), 응답이 다른 쓰기를 보이면 거절·채택, 409 더 새 값 채택 |

기대값은 손계산(fixture)과 참조 모델(순서 전수)에서 나왔고 구현 출력을 옮겨 적지 않았다.

### 10.5 결정·남은 이슈

- **종결된 철회는 막지 않는다**: 403/404/410이면 끄기도 끝난다(400/409/422는 종결이 아님, 10.6). 계속 막으면 다시 켤 방법이 없는 고착이 되고, 종결 대상(없어진 알람·멤버십·기기)은 명령을 받지 않는다(PRD 6.4 종결 규칙).
- **철회 응답이 사본을 만든다**: 재로그인 뒤 스냅숏보다 응답이 먼저 오면 응답으로 사본을 만든다(뒤늦은 옛 스냅숏을 거르려고). 로그아웃 직후 응답이 도착하면 그 계정 namespace에 본인 동의 1행이 남는다(같은 계정이 다시 로그인하면 그 값에서 이어 가고, 다른 계정은 namespace가 달라 보지 않는다).
- **기기 수신은 서버 버전이 없다**: 마지막 서버 값이 이겨서, 철회 응답 전에 요청한 `GET /devices`가 응답 뒤에 도착하면 ON으로 돌아간다(순서 전수 테스트가 이 계약을 그대로 고정). 앱은 철회 outbox를 보낸 뒤 기기 목록을 받아야 한다. 근본 해결은 `DeviceDto`에 수신 revision을 두는 것(S1-b 후보, 서버·Flyway 변경이라 사용자 결정 필요).
- **앱 연동(M4)**: 업로더가 철회 행의 2xx 본문을 원장에 넘겨야 한다(`ApiTransport.send`는 지금 상태 코드만 돌려줌). 이번 작업은 앱 코드를 바꾸지 않았다.
- 검증은 로컬 LXC 단위·통합 테스트뿐이고 실기기·운영 서버 검증은 하지 않았다.

### 10.6 리뷰 alt2 반영 (조건부 승인, 커밋 `980c983`)

| # | 지적 | 수정 | 테스트 |
|---|---|---|---|
| 주요 | 철회 행을 400/422로 끝내면 끄기가 조용히 풀림(FR-025). PRD 6.4의 종결은 403/404/410뿐 | 실패 응답 입구를 `fail(id, status, error, nextAttemptAt)` 하나로 바꿨다(`retry`·`dead` 대체). 종결 판단은 shared `OutboxRouting.ends`: 무응답·401·408·429·5xx는 모든 행이 유지, 그 밖의 거절은 일반 행만 종결, **철회는 403/404/410에서만 종결**. 거절된 철회는 PENDING으로 남아 계속 막고, 시도 수·오류가 행에 남아 `revocationErrors(ns)`가 앱에 돌려준다 | 먼저 재현(400·422로 끝낸 동의 철회·수신 끄기가 바로 허용됨 → 실패) 뒤 `aRefusedRevocationKeepsBlockingUntilATerminalAnswer`(세 종류 × 상태 9가지 유지, 오류 목록, 재시도 시각 전에는 세션 철회도 안 나감, 403/404/410에서만 끝, 일반 행은 422로 끝, 2xx 거부), `anUnreadableRevokeBlocksBothUntilItEnds` 갱신, 순서 전수에 거절 추가 |
| 경미 | `receiveEnabled`·`shareResponse`의 두 쿼리가 한 읽기 트랜잭션이 아님 | 둘 다 트랜잭션으로 묶음. 같은 모양인 `loadConsent`(사본 + 열린 철회)도 묶음 | 기존 테스트 |
| 경미 | 순서 테스트에 빠진 조합 | 같은 종류 철회 2행(철회 → 오프라인 재동의 → 재철회, 두 번째 철회가 재동의를 취소; 사이에 다른 기기 재동의가 있는 경우 720·없는 경우 120), BOTH와 단일 혼합(단일 먼저 720·BOTH 먼저 120), 철회 행 + 대기 재동의(144: CAS는 응답 뒤에만, R0와 그때의 확정값으로 사용/거절, purge는 재동의도 지움) | `RevocationOrderTest` 6개, 모두 참조 모델과 매 단계 비교 + 재시작 |
| 문서 | M4 착수 조건 | 아래 | — |

변이 검사(각각 넣고 실패 확인 후 원복): 400을 철회 종결로 취급 → 5개 실패, 열린 철회 행을 첫 행만 읽음 → BOTH 혼합 등 2개 실패(같은 종류 2행은 첫 행만 읽어도 같은 결과라 구별 못 함), BOTH를 DISMISS로 읽음 → BOTH 혼합 실패, 한 행의 응답이 같은 알람의 다른 철회 행까지 끝냄 → 같은 종류 2행·BOTH 혼합 실패, 철회 응답 전 CAS 허용 → 재동의 3개 실패.

**거절된 철회의 재시도 정책(결정)**: 기존 outbox 규칙(PRD 6.4 큐·삭제)을 그대로 따른다.
- 같은 멱등 키로 다시 보낸다. 다음 시도 시각은 업로더가 지수 백오프 + full jitter로 계산해 `fail`에 넘긴다. 상한은 일시 실패(무응답·401·408·429·5xx) 10분(서버 워커와 같음), 철회 거절(400/409/422) 6시간이다. 같은 요청이 같은 거절을 받는 동안 서버·배터리 부담을 줄이고, 앱 업데이트나 서버 수정 뒤에는 늦어도 6시간 안에 다시 간다. 이 상한은 M4 업로더가 지킨다(원장은 넘겨받은 시각만 저장).
- 포기하지 않는다. 끄기는 403/404/410(대상이 사라짐) 또는 2xx 응답으로만 끝난다. 그동안 이 기기는 계속 막고, 로그아웃 경고의 철회 수에 들어간다. 세션 철회는 일시 실패만 겪은 철회만 기다린다(거절받은 철회는 보낸 것으로 본다, 10.7).
- 사용자 표시: `revocationErrors(ns)`가 실패가 한 번 이상 기록된 열린 철회를 돌려준다(종류·대상·시도 수·마지막 HTTP 상태, 응답이 없었으면 null·오류 문구). 문구는 M4 화면 작업에서 정한다(예: “이 기기에서는 꺼져 있어요 · 서버에 아직 반영되지 않았어요”, 상태가 400/409/422면 앱 업데이트·문의 안내 추가).

**M4 착수 조건**(이 조건 없이 앱 연동을 시작하지 않는다)
1. `receiveEnabled`를 예약·울림 판정에 연결하기 전에, 이 클라이언트가 한 마지막 수신 쓰기(`PATCH /devices/{id}` 응답 반영, `completeReceiveOff`) 완료보다 **먼저 시작한** `GET /devices` 응답을 버리는 클라이언트 가드를 넣는다. `DeviceDto`에 수신 revision을 두는 서버 변경(Flyway)은 사용자 결정 대기다.
2. `markOutboxDone`·`markOutboxDead`에 상태 가드를 넣는다(PENDING에서만 전이). 지금은 `markOutboxRetry`·`markOutboxRefused`만 PENDING 가드가 있어, 끝난 행에 늦은 실패·완료가 오면 DONE과 DEAD가 서로 덮인다. `fail()`도 같다: 이미 끝난 행에 종결 응답(403/404/410)이 늦게 오면 `markOutboxDead`가 DONE을 DEAD로 바꾼다. 이 가드로 함께 막는다(철회의 열림 여부는 DONE·DEAD 모두 닫힘이라 지금 판정에는 영향 없음).
3. 업로더가 철회 2xx 응답 본문(ParticipationDto·DeviceDto·SharingDto)을 `completeConsentRevoke`·`completeReceiveOff`·`completeShareOff`로 원장에 넘긴다. `ApiTransport.send`가 본문을 돌려주게 바꾸고, 실패는 상태 코드째 `fail`에 넘긴다(앱 `ServerRoutes.classify`의 TERMINAL로 직접 끝내지 않는다. 그 주석에 철회 예외를 적었다).
4. 화면: `revocationErrors`의 `status == null`(마지막 시도에 응답 없음: 오프라인·타임아웃)은 오류로 보이지 말고 “연결되면 보내요”로 따로 다룬다. `refusedStatus != null`(서버가 거절)은 오류로 보이고 앱 업데이트·문의를 안내하며, 그 밖(5xx·429 등)은 “다시 보내는 중”으로 둔다. 거절된 철회는 세션 철회를 막지 않으므로 로그아웃 뒤에도 남아 같은 계정 재로그인 때 다시 간다는 것도 로그아웃 경고에 담는다.
5. 재로그인·재연결 때 열린 철회 행의 `next_attempt_at`을 지금 시각으로 당긴다. 거절 백오프 상한(6시간) 때문에 “재로그인 때 다른 작업보다 먼저 보냄”(design/final 로그아웃·재로그인)이 지켜지지 않을 수 있어서다.

**M4 착수 조건 상태(P9, 2026-10-23, 브랜치 `p9`, 로컬 검증만)**
- 판정 단일 출처: shared `protocol/ApiStatus`(OK·REAUTH 401·BACKOFF 무응답/408/429/5xx·TERMINAL 403/404/410·REJECTED 그 밖, `endsRow`·`refused`). storage `OutboxRouting.ends`·`refused`는 이것에 위임(2xx 외 판정 동일, `ServerContractTest`가 저장 kind 8개 × 상태 12개로 고정), `:shared:client`도 이것을 쓰고, 웹은 서버 테스트가 쓴 `ApiStatus.json` 골든으로 같은지 확인한다. 앱의 M3 `ServerRoutes.classify`·`ApiTransport`·`ApiOutboxUploader`·엔진 `OutboxUploader` 포트는 지웠다(호출처 없음, 철회 400을 TERMINAL로 보던 판정이 사라짐).
- 1 **구현(보장 범위 한정, 리뷰 alt2 반영)**: `:shared:client` `ReceiveReadFence` — 이 클라이언트의 수신 쓰기(`POST /devices`, `PATCH /devices/{id}`, outbox 수신 끄기 포함, 응답 없이 끝나도)와 기기 읽기(`GET /devices`, `GET /sync/snapshot`)가 한 순번을 쓴다. 읽기 값은 `devices(store)`·`snapshot(store)`의 `store` 안에서만, 쓰기 응답은 `finishWrite`(outbox 수신 끄기의 `completeReceiveOff`, `updateDevice`·`registerDevice`의 `store`) 안에서만 원장에 넣고, 둘은 한 잠금(Mutex) 아래에서 "확인+반영"이 한 단계다. 그래서 같은 프로세스에서는 ① 끝난 수신 쓰기보다 먼저 시작한 읽기는 반영되지 않고(다시 읽고, 3회 뒤 `STALE_READ` — kind BACKOFF·status null이지만 오프라인이 아님) ② 그 뒤 시작한 읽기는 쓰기 응답보다 나중에 반영된다. **보장하지 않는 것**: 다른 프로세스·다른 기기·웹의 쓰기 순서(서버 순서, `DeviceDto` 수신 revision은 서버 Flyway라 사용자 결정 대기), 이 두 통로 밖에서 원장에 넣은 값(`alarmDevices()`의 `alarmEnabled`는 표시 전용이라고 KDoc에 명시). 원장 로컬 쓰기 순번 방식은 택하지 않았다: storage 스키마 변경(v7)이 필요하고, 비교 대상(진행 중 요청)이 프로세스 안에만 있어 영속 순번이 더 지켜 주는 것이 없다.
- 2 **완료**: `markOutboxDone`·`markOutboxDead`에 `status = 'PENDING'` 가드, `fail()`은 끝난 행이면 false(`aFinishedRowStaysFinished`). 리뷰 alt2: `completeConsentRevoke`·`completeReceiveOff`·`completeShareOff`도 열린 행만 응답을 반영한다(끝난 행에 같은 응답이 다시 와도 새 값을 덮지 않음, `aLateAnswerToAnEndedRowChangesNothing`, 순서 전수 참조 모델도 같은 규칙으로 갱신).
- 3 **완료**: `OutboxSender`(`:shared:client`)가 철회 2xx 본문을 `OutboxStore.completeConsentRevoke/ReceiveOff/ShareOff`로, 실패는 상태째 `fail`로 넘긴다(본문을 못 읽거나 다른 대상·다른 계정의 응답이면 무응답 취급·행 유지). androidApp `LedgerOutboxStore`가 원장에 잇고, 실제 원장 + MockEngine 종단 테스트가 400 유지·404 종결·응답 본문 반영(R13)·같은 키 재전송을 고정. 백오프: 2초부터 지수, 일시 실패 상한 10분·철회 거절 상한 6시간, 단계 상위 절반에서 무작위(서버 워커와 같은 식), `Retry-After`는 상한 안에서 따름. 리뷰 alt2: 행은 그 계정(`OutboxStore.ownerUserId`)의 세션으로만 나간다 — 다른 계정이 로그인해 있으면 보내지도 기록하지도 않고 pass를 멈추며(REAUTH), 401 재인증이 다른 계정으로 끝나면 재전송하지 않는다(`SESSION_OWNER_CHANGED`; 서버 영수증이 (user, key) 단위라 다른 계정에는 새 쓰기가 된다). pass는 Mutex로 한 번에 하나만 돈다. 이 버전이 모르는 일반 kind는 DEAD(사유 `UNKNOWN_KIND <kind>`)로 정리하고, 철회 kind와 `ALARM_WRITE`(편집 흐름 전)는 남긴다.
- 4 **미착수(화면, A8)**: `revocationErrors` 표시 구분은 M4 화면 작업.
- 5 **완료**: `LocalLedger.expediteRevocations(ns, now)`(열린 철회의 `next_attempt_at`을 지금으로, 다른 행·다른 namespace는 그대로) + `OutboxSender.resume()`(당긴 뒤 전송). 앱이 재로그인·재연결 때 부르는 연결은 I1/동기화 루프 몫.

참고: v5 시점에 이미 거절된 행은 v6에서 `refused_status`가 NULL이라 다음 거절을 받을 때까지(최대 6시간) 세션 철회를 계속 막는다. 이는 안전한 쪽(철회 우선)으로 기울고 다음 시도에서 저절로 풀리므로 backfill(옛 `last_error`에서 거절 상태 복원)은 하지 않는다.

### 10.7 리뷰 alt2 재확인 반영 (조건부 승인, 커밋 `8c08d79`)

| # | 지적 | 수정 | 테스트 |
|---|---|---|---|
| 주요(오케스트레이터 결정) | 거절받은 철회가 세션 철회를 끝없이 막아 로그아웃 뒤 서버 세션이 남는다 | **PRD 6.4 해석: 거절 수신 = 보냄**(4절 결정 기록, PRD 문구는 그대로). outbox에 `refused_status`(v6, `5.sqm`의 ALTER TABLE ADD COLUMN — 열만 추가, 기존 행은 null)를 두고 `fail()`이 거절(`OutboxRouting.refused`: 철회 행 + 무응답·401·408·429·5xx·403/404/410이 아닌 응답)에 마지막 거절 상태를 남긴다. 이후 일시 실패로 지워지지 않는다. `selectDueOutbox`는 거절받지 않은 열린 철회만 세다가 세션 철회를 막는다. 철회 행은 PENDING 그대로라 차단·purge 생존·재로그인 재전송이 유지된다. `RevocationError.refusedStatus` 추가 | 먼저 재현(503 뒤 400을 받아도 세션 철회가 막힘 → 실패) 뒤 `aRefusedRevocationReleasesTheSessionRevokeButKeepsBlocking`(일시 실패만이면 대기, 거절 뒤 해제, 이후 503도 해제 유지, 차단 유지, purge 뒤 재로그인 때 먼저 전송, 새 철회가 일시 실패만이면 다음 세션 철회는 다시 대기), `aRefusedRevocationKeepsBlocking…` 갱신, `LedgerMigrationTest.migrationFromV5AddsTheRefusalMark`, 순서 전수 참조 모델(세션 철회 = 거절받지 않은 열린 철회가 없을 때, 일시 실패 사건 503 추가: 종류마다 1,140) |
| 경미 | 앱 `classify`가 철회도 400/409/422를 TERMINAL로 본다 | `ServerContract.kt`에 철회 예외 주석(기준은 `OutboxRouting.ends`, M4 flush는 상태를 `LocalLedger.fail`에 넘김). `classify`를 `ends`에 위임하면 철회 400이 RETRY로 바뀌어 앱 동작이 달라지므로 주석만 달았다 | `ServerContractTest`: 일반 행은 `classify`와 `ends`가 같고, 철회는 403/404/410에서만 끝남을 상태 12개로 고정 |
| 문서 | `fail()`의 끝난 행 덮어쓰기, status null 표시 | 10.6 M4 착수 조건 2에 `fail()`을 묶고, 조건 4(화면: status null = 오프라인은 오류가 아님)를 추가 | — |

변이 검사(넣고 실패 확인 후 원복): 세션 게이트가 거절 표시를 무시 → 6개 실패, 일시 실패도 거절로 표시 → 5개 실패, 이후 일시 실패가 거절 표시를 지움 → 4개 실패.
마이그레이션 비교는 SQLite가 추가 열을 `"\n, refused_status INTEGER)"`로 붙여 쓰기 때문에 쉼표 앞 공백도 무시하도록 정규화를 넓혔다(열 구조는 `PRAGMA table_info`로 따로 비교).

## 11. S1-b 서버 보강 (2026-10-22, 브랜치 `s1b`, 커밋 `3eee718`, 리뷰 alt2 조건부 승인 반영 `e8182e7`·11.6)

범위: [m4-api-gap](m4-api-gap.md) 2.4의 **S1-b** — Flyway V4 묶음(G3·D2·D5·G9b)과 G11·G12·G13. 계약(P8, 2절)은 이미 있어 **shared/protocol·androidApp·web·deploy 변경 없음**. S1-c(`/ring-plan`)는 하지 않았다(계산 함수만 공유 가능하게, 11.2 G11). 5절의 S1-b 목록은 이 절로 대체한다.
모든 결과는 로컬 LXC(Testcontainers PostgreSQL 17.5)이며 **운영(oracle-test3) 배포·마이그레이션은 하지 않았다**(11.5 승인 요청).

### 11.1 Flyway V4 `V4__names_colors_owner_change.sql`

| 테이블 | 추가 열 | 제약 | 기존 행 |
|---|---|---|---|
| `devices` | `display_name TEXT` | `char_length` 1~40 | NULL |
| `groups` | `color SMALLINT` | 0~5 | NULL |
| `groups` | `owner_changed_at TIMESTAMPTZ`·`owner_change_reason TEXT`·`previous_owner_id UUID` | 사유 `AUTO_LEFT/AUTO_DELETED/TRANSFER`, 시각과 사유는 함께 NULL/NOT NULL(`groups_owner_change_complete`) | NULL |
| `alarms` | `updated_by UUID` | — | backfill: 개인 알람 = `owner_user_id`, revision 1 그룹 알람 = `created_by`, 그 밖(수정된 그룹 알람) NULL |

- NULL 허용 열 추가와 UPDATE 2문뿐(테이블 재작성·새 잠금 패턴 없음). 적용 때 `devices`·`groups`·`alarms`에 짧은 ACCESS EXCLUSIVE(CHECK 검증 스캔, alarms backfill).
- `updated_by`·`previous_owner_id`에 FK를 두지 않았다(`created_by`·`invites.creator_id`와 같음): FK 검사가 users 행에 KEY SHARE 잠금을 더해 기존 users `FOR UPDATE` 경로와 새 대기를 만들지 않게. 계정 purge가 두 열을 NULL로 지운다.

### 11.2 구현

| ID | 구현 | 테스트(`S1bTest`) |
|---|---|---|
| G3 | `POST /devices`·`PATCH /devices/{id}`의 `displayName` 저장(앞뒤 공백 제거, 1~40 코드포인트, 제어문자 400 `INVALID_DEVICE_NAME`). 재로그인에 이름이 없으면 기존 이름 유지. `DeviceDto`(목록·로그인·스냅숏·내보내기)·`AlarmDeviceStatusDto`(G1)에 채움 | `g3DeviceNameIsStoredAndShownOnOwnDeviceViews` |
| D2 | `POST /groups`·`PATCH /groups/{id}`의 `color` 저장, PATCH에 없으면 유지. NULL = 클라이언트의 groupId 해시 색 | `d2GroupColorIsStoredForEveryMember` |
| D5 | `updated_by`: 생성·가져오기 = 만든 사람, PATCH·DELETE = 호출자, 그룹 보관(시스템) = NULL, 계정 삭제 tombstone = 본인. `updatedByDisplayName`은 **실시간 응답에만**(`GET /alarms`·`/alarms/{id}`·쓰기 응답·409 `latestAlarm`·스냅숏), 작성자 계정이 활성이고 그룹 알람이면 지금도 그 그룹 멤버일 때만 | `d5LatestWriterIsNamedInLiveViewsOnly`(동기화 로그 payload에 이름 없음 확인 포함) |
| G9b | 소유권이 옮겨질 때마다 groups에 시각·사유·이전 Owner. `GroupDto.ownerChange`는 **현재 Owner에게만**. 사유: 직접 넘기기·나가기 때 고른 후계자·계정 삭제 때 고른 후계자 = `TRANSFER`, 나가기 자동 = `AUTO_LEFT`, 삭제 자동 = `AUTO_DELETED`(복원 재적용은 원장 detail의 `LEFT`/`ACCOUNT_DELETED`로 같은 규칙). `fromDisplayName` = 이전 Owner의 현재 이름, 그 계정이 활성일 때만 | `g9bNewOwnerSeesWhyAndFromWhom`(purge 뒤 `previous_owner_id` 정리 포함) |
| G11 | `GET /plan?from&to&displayZoneId&formatLocale&hourCycle`: 기본 now~+7일, 31일 초과·역순 400 `PLAN_WINDOW_TOO_LARGE`, 형식 오류 400 `INVALID_FROM/TO`. 내 개인 알람 + 현재 그룹의 삭제되지 않은 알람 전체, 회차마다 `title`·`scope`·`optedIn`(개인 true, 그룹은 현재 멤버십 기간의 참여), plannedAt → alarmId 순. 웹 세션 허용. 계산은 `service/Plans.kt`의 `viewerAlarms(userId, deletedAfter?)` + `viewerOccurrences(alarms, from, until)`(shared `OccurrencePlanner`) — S1-c는 같은 함수에 opt-in만 거르고 `deletedAfter`로 시작된 회차를 만료까지 남기면 된다 | `g11PlanListsEveryReadableAlarmWithOwnOptIn` |
| G12 | `POST /devices/{id}/resync` → 204. 본인·철회 안 된 기기(아니면 404), 웹 행 422 `WEB_CANNOT_RECEIVE_ALARMS`, 받기 꺼짐 422 `DEVICE_NOT_ALARM_ENABLED`, 기기당 10분 3회(429), `Idempotency-Key` 재전송은 재생(힌트 1개). `SYNC_FETCH_HINT(RESYNC)`(aggregateId = 그 기기, aggregateRevision = 그 사용자 로그 위치라 매번 커짐)를 그 기기에만 푸시. 웹 세션도 호출 가능(웹 피크 “다시 보내기”) | `g12ResyncHintsOnlyThatDeviceAndIsLimited` |
| G13 | `HistoryItem.effects`: 적용된 그룹 명령(적용 순서). `actorDisplayName`은 `visible_actor_id`가 있고(행동 때 공개), **지금도** 보는 사람·보낸 사람이 그 그룹의 현재 멤버이며 보낸 사람이 응답 공개 중이고 계정이 활성일 때만. 적용된 명령이 없으면 `effects` 생략(바이트 호환), `appliedEffects`는 그대로 | `g13HistoryNamesTheSenderOnlyWhileShared` |
| 인가 | 매트릭스에 `/plan`(익명·철회 401, 멤버·웹 200), resync(익명·철회 401, 외부인·남의 기기 404, 본인 204, 웹 행 422) 추가 | 112 → **123** 케이스 |
| 리뷰 alt2 추가 | G9b 복원 재적용 경로, G13 보낸 사람이 나가거나 계정 삭제, `/plan` 정확히 31일·+1ms, `America/New_York` DST 두 주(손계산 기대값), 최악 600알람×31일(11.3 G11 크기) | `g9bRestoreReapplicationKeepsTheReason`, `g13SenderWhoLeavesOrDeletesIsNotNamed`, `g11PlanAcceptsExactlyThirtyOneDays`, `g11PlanFollowsDstTransitionsInAlarmZone`, `g11WorstCasePlanIsCompleteAndMeasured` |

공통: `memberView`의 적용 effect 조회에 `ORDER BY applied_at, id`를 넣었다(그 전에는 순서 미정이라 reducer 입력 seq가 실행마다 달라질 수 있었다).

### 11.3 결정·문서와 다른 점

| 항목 | 결정 | 근거·영향 |
|---|---|---|
| D5 이름 채널 | `updatedByDisplayName`은 실시간 응답(REST·409·스냅숏)에만, **동기화 로그(ALARM_UPSERT)에는 넣지 않음** | 31일 보존 로그에 다른 사람 이름을 복사해 두면 이름 변경·계정 삭제(PRD 5.3 작성자 정보 제거) 뒤에도 남는다. 409 비교 화면은 `latestAlarm`으로 받는다. 앱이 푸시로 받은 정의에는 이름이 없다 |
| D5 노출 조건 | 작성자가 그룹을 떠났거나 계정 삭제(진행 중 포함)면 이름 없음(“언제”만) | 떠난 사람의 현재 이름을 알리지 않음(review m-3과 같은 원칙) |
| D5 V4 이전 데이터 | 확실한 것만 backfill(11.1), 수정된 그룹 알람은 NULL | 마지막 수정자를 알 수 없음. 그룹 보관 같은 시스템 변경도 NULL |
| G9b 보는 사람 | 현재 Owner에게만 | design/final은 `g.role === 'owner'`일 때만 배너를 그림 |
| **G9b 이름 = D5 원칙의 예외** | `AUTO_LEFT`와 나가며 고른 `TRANSFER`는 이미 그룹을 떠난 이전 Owner의 **현재** 이름을 새 Owner에게 보인다(계정이 활성일 때). D5·G13은 떠난 사람의 이름을 보이지 않는다 | 문구 `own.newBody`(“{name}님이 나가서…”)가 이름을 요구해서다. 떠난 뒤 바꾼 이름도 보인다. **재검토 항목**: 화면 문구를 정할 때(아래 문구 공백과 함께) 이름 없는 문구로 바꿀지 다시 본다. 넘긴 시점 이름을 따로 저장하는 방법은 이름 사본이 남아 쓰지 않았다 |
| G9b 사유 매핑 | 나가기·계정 삭제에서 **고른 후계자도 `TRANSFER`** | 문서는 사유 3개만 정의. 고른 사람은 “넘김”이고 가입 순 자동이 아니다 |
| G9b 문구 공백 | 계정 삭제 흐름에서 고른 후계자 = `TRANSFER` + 이름 없음 | design/final 문구는 `own.newBody`(나가서·가입 순)와 `own.newBodyAnon`(계정 삭제·가입 순)뿐이라 넘김(이름 있음/없음) 문구가 필요하다 → 화면·i18n 작업에 요청 |
| G9b·G13 내보내기 | 내보내기에서 이전 Owner 이름·명령 보낸 사람 이름을 뺌(사유·명령 종류는 남김) | 내보내기는 본인 데이터만(Rights 원칙) |
| G13 이름 조건 | 문서(“visibleActorId 기준, 공개일 때만”)보다 엄격: 지금도 공개 중·둘 다 현재 멤버 | 응답 공개 끄기(철회, `SHARING_OFF` 원장)가 지난 기록의 이름에도 적용된다. 다시 켜면 다시 보인다 |
| G11 크기 | 상한·`truncated` 없음(계약에 없음). **S1-c 계약 창에서 `truncated`/cursor와 함께 처리**(리뷰 alt2) | 측정(`g11WorstCasePlanIsCompleteAndMeasured`, 로컬 LXC·in-process 테스트 클라이언트·Testcontainers PG): 한 사용자 최악(개인 100 + 그룹 10×50 = 600알람, 매일) × 31일 = **18,600항목, 5,884,838 B(약 5.6 MiB), 443 ms(첫 호출)·252 ms·265 ms**. 한 트랜잭션에서 메모리로 만든다(테스트 JVM 1 GiB에서 문제 없음) |
| 힌트 revision | `SyncFetchHint`의 revision(envelope aggregateRevision)은 **순서 키가 아님**을 `SyncFetchReason` KDoc에 명시(코드 변경 없음) | 같은 기기 aggregate에 DEVICE_DISABLED는 세션 epoch, RESYNC는 로그 위치를 써서 숫자 기준이 다르다(리뷰 alt2 경미 5). 순서는 eventSeq로만 |
| G12 응답·한도 | 204, 기기당 10분 3회, 푸시 주소가 없는 기기도 204(힌트는 로그에만 남아 다음 동기화 때 봄) | 계약 없음(“rate limit”만) |
| G3 지우기 | 이름을 지우는 요청 없음(`displayName` null = 변경 없음). 웹 행은 로그인 때 이름 없음(PATCH로는 지정 가능) | 계약 그대로 |
| 넣지 않은 것 | `memberships.successor_consent` 삭제(출시 전 정리), `DeviceDto` 수신 revision(10.6 M4 착수 조건 1, 사용자 결정 대기), `sync_events(user_id, aggregate_id)` 인덱스(선택) | 범위 밖 또는 결정 대기. V4에 묶지 않았다 |

### 11.4 검증 (순차, `nice -n 10`, `--max-workers=2`)

| 명령 | 결과 |
|---|---|
| `:server:test -PenableAndroid=false -PenableIos=false` | 성공 **130/130**(122 → S1bTest 7 + DatabaseTest V3→V4 1), 매트릭스 123 케이스, conformance suite 결과 기존과 같음. 리뷰 alt2 반영 뒤 11.6 |
| 레드 확인 | master의 `server/src/main`에 새 테스트만 얹어 실행 → **10/10 실패**(S1bTest 7, DatabaseTest 2, 매트릭스 1) → 커밋 코드로 되돌려 통과 |
| `:shared:jvmTest --rerun`(서버만 플래그) | 성공 26/26 |
| `:shared:storage:jvmTest --rerun`(플래그 없이) | 성공 37/37 |
| `:shared:testDebugUnitTest`·`:androidApp:testDebugUnitTest` | 실행 안 함: shared·androidApp 변경 없음(`git diff master -- shared androidApp` 비어 있음) |
| `docker build`·`compose config` | 실행 안 함(deploy 변경 없음, 부하 규칙). 이 커밋의 이미지는 V4를 포함하므로 배포 전에 빌드해야 한다 |

마이그레이션 두 경로: **빈 DB → V1~V4**(`DatabaseTest.migrationsApply…`, 모든 서버 테스트 DB도 빈 DB에서 V4까지), **V3 데이터 → V4**(`DatabaseTest.v4UpgradesV3DataAndBackfillsOnlyWhatIsCertain`: Flyway `target=3`으로 만든 DB에 사용자·기기·그룹·멤버십·알람 4종(개인 rev4, 그룹 rev1, 그룹 rev2, 만든 사람 없는 그룹 rev1)을 넣은 뒤 `Db.open`으로 V4 — 행 보존, 새 열 NULL, backfill 규칙, 새 CHECK 5종 거부·경계값(40자 한글) 허용).

### 11.5 운영 적용 승인 요청 요약 (V3 + V4)

운영 DB가 지금 어느 버전인지 이 작업에서는 확인하지 않았다(운영 접속 없음) → **V3·V4 모두 미적용으로 가정**한다. 서버가 시작할 때 Flyway가 자동 적용하므로 이 브랜치가 든 이미지를 oracle-test3에 띄우는 순간 둘 다 적용된다.

| 버전 | 변경 | 데이터 |
|---|---|---|
| V3 `device_alarm_acks` | 새 테이블(`device_id`·`alarm_id`·`session_epoch`·`status`·`revision`·`applied_revision`·`at`, PK(기기, 알람), FK devices·alarms `ON DELETE CASCADE`) + 인덱스 `alarm_id`. 기존 테이블 변경 없음 | 빈 테이블로 시작(배포 직후 기존 기기는 다음 ACK·보고 전까지 G1 `UNKNOWN`, 3.1) |
| V4 | 11.1의 열 6개·CHECK 4개 추가, `alarms.updated_by` backfill | 기존 행은 NULL(+ backfill) |

되돌리기:
1. **코드만**: 이전 이미지로 되돌린다. V3·V4는 추가만(새 테이블·NULL 열)이라 이전 코드가 그대로 쓰고 쓰기도 실패하지 않는다. **로컬 확인(리뷰 alt2)**: master `6ec460f` 서버 코드(Flyway V1~V3)를 s1b의 V1~V4가 적용된 Testcontainers DB에 붙였다(임시 worktree의 일회성 테스트, 끝난 뒤 worktree 삭제). Flyway는 `Successfully validated 4 migrations` 뒤 `WARN Schema "public" has a version (4) that is newer than the latest available migration (3)`만 남기고 기동했고(11.8.2 기본 `ignoreMigrationPatterns=*:future`), `/api/health/ready` = ready, 가입·기기 로그인·그룹 생성·초대 수락·그룹 알람 생성·수정·`GET /groups`·`/devices`·`/sync/snapshot`·소유권 직접 넘기기가 모두 200이었다. `flyway_schema_history`는 4행 그대로.
   - **다시 V4 코드로 올릴 때 정리**: 이전 코드는 `alarms.updated_by`·`groups.owner_*`를 쓰지 않으므로, 되돌린 동안의 수정·승계가 다시 올린 뒤 **예전 작성자·예전 사유(다른 사람 이름)**로 보인다. 이전 코드의 purge도 두 열을 지우지 않는다. **서버를 멈춘 상태에서, V4 이미지를 띄우기 직전에** 실행한다(`:rollback_at` = V4 이미지를 멈춘 시각, 이르게 잡아도 손해는 원인·수정자 표시가 빠지는 것뿐). 되돌린 동안 만든 기기·그룹은 이름·색이 NULL로 남는다(클라이언트 대체 표시, 정리 불필요).
     ```sql
     BEGIN;
     -- D5: 개인 알람의 작성자는 늘 소유자, 그 사이 쓰인 그룹 알람은 모름.
     UPDATE alarms SET updated_by = owner_user_id WHERE scope = 'PERSONAL';
     UPDATE alarms SET updated_by = NULL WHERE scope = 'GROUP' AND updated_at > :rollback_at;
     -- revision 1 그룹 알람(되돌린 동안 이전 코드가 만든 것 포함)의 마지막 수정자는 확실히 만든 사람 → V4 backfill 규칙과 맞춘다.
     -- 위 줄 뒤(그 줄이 다시 지우지 않게), 아래 purge 정리 앞(삭제된 계정이면 다시 지워지게)에 둔다.
     UPDATE alarms SET updated_by = created_by WHERE scope = 'GROUP' AND revision = 1 AND updated_by IS NULL;
     -- G9b: 이전 코드의 소유권 이전·보관·이름 변경은 groups.updated_at만 올린다 → 그 사이 바뀐 그룹의 기록을 지운다(원인 없는 배너).
     UPDATE groups SET owner_changed_at = NULL, owner_change_reason = NULL, previous_owner_id = NULL WHERE updated_at > :rollback_at;
     -- 그 사이 purge된 계정의 ID.
     UPDATE alarms SET updated_by = NULL WHERE updated_by IN (SELECT id FROM users WHERE deletion_status = 'DELETED');
     UPDATE groups SET previous_owner_id = NULL WHERE previous_owner_id IN (SELECT id FROM users WHERE deletion_status = 'DELETED');
     COMMIT;
     ```
2. **스키마까지**(기기 이름·그룹 색·소유권 변경 원인·마지막 수정자·적용 증거가 사라짐). **이전 이미지로 바꾼 뒤 또는 서버를 멈춘 뒤에만 실행한다** — V4 코드가 도는 중에 열을 지우면 그 코드의 쿼리가 실패한다:
   ```sql
   BEGIN;
   ALTER TABLE alarms DROP COLUMN updated_by;
   ALTER TABLE groups DROP CONSTRAINT groups_owner_change_complete,
     DROP COLUMN previous_owner_id, DROP COLUMN owner_change_reason, DROP COLUMN owner_changed_at, DROP COLUMN color;
   ALTER TABLE devices DROP COLUMN display_name;
   DELETE FROM flyway_schema_history WHERE version = '4';
   -- V3까지 되돌릴 때만:
   -- DROP TABLE device_alarm_acks; DELETE FROM flyway_schema_history WHERE version = '3';
   COMMIT;
   ```
3. 권장 순서: 배포 전 운영 DB 백업(Compose 프로젝트 letsalarm의 PostgreSQL, pg_dump 또는 볼륨 스냅숏, **끝난 뒤** 배포) → 이미지 빌드·배포(자동 마이그레이션) → `/api/health/ready`와 `flyway_schema_history`에서 3·4 확인.

`lock_timeout`(리뷰 alt2 1c): **V4에 넣지 않았다.** 마이그레이션은 서버가 기동할 때 `Db.open`에서 워커·LISTEN·HTTP보다 먼저 돌고, 서버는 컨테이너 하나(단일 JVM)이며 Compose가 이전 컨테이너를 내린 뒤 새 컨테이너를 띄운다. 그래서 V4가 잠금을 기다릴 상대는 운영자 세션(백업 `pg_dump`·psql)뿐이고, 그때는 기다리는 쪽이 맞다(백업이 끝나야 함). 대기 중에 막히는 앱 트래픽도 없다. `lock_timeout`을 두면 이 정상 대기가 기동 실패 → `restart: unless-stopped` 재시작 반복으로 바뀐다. 대상 테이블이 작아 잠금을 잡은 뒤의 작업도 짧다. 서버를 두 개 이상 동시에 띄우는 배포(롤링)로 바뀌면 그때 마이그레이션 첫 줄에 `SET LOCAL lock_timeout`을 넣는다.

README(지금 worklog.md) 결정 기록 반영 필요(오케스트레이터): 11.3 표 전체, G12 응답·한도, D5 이름은 실시간 응답에만.

### 11.6 리뷰 alt2 조건부 승인 반영 (커밋 `e8182e7`, 문서)

| # | 지적 | 반영 |
|---|---|---|
| 경미 1 | 코드만 되돌렸다 다시 올리면 D5·G9b 값이 틀림 / 스키마 되돌리기 순서 / `lock_timeout` | 11.5: 다시 올릴 때 정리 SQL, “이전 이미지로 바꾼 뒤 또는 서버를 멈춘 뒤”, `lock_timeout`을 넣지 않는 이유 |
| 확인 필요 | 이전 이미지가 V4 DB에서 기동하는지 | 로컬에서 실제 확인(11.5 1번): 기동·기본 API 정상 |
| 경미 3 | G9b와 D5의 이름 규칙이 다름 | 11.3에 예외로 기록, 문구 확정 때 재검토 |
| 경미 4 | `/plan` 상한 없음 | S1-c 계약 창에서 `truncated`/cursor. 최악 크기·시간 측정(11.3) |
| 경미 5 | 힌트 revision 기준이 둘 | `SyncFetchReason` KDoc(shared/protocol 주석만, 코드 동일) |
| 경미 6 | 테스트 누락 | 11.2 “리뷰 alt2 추가” 5개(V4 잠금 시간 측정은 하지 않음: 대상 테이블이 작음) |
| 선택 제안 | 다시 올릴 때 revision 1 그룹 알람의 작성자가 NULL로 남음 | 11.5 정리 SQL에 `updated_by = created_by`(revision 1 그룹 알람) 한 줄 추가(2026-10-23, 문서만 — 이 SQL은 실행·테스트하지 않음) |

검증(순차, 한 번에 한 태스크 묶음, load 4 미만에서 시작):

| 명령 | 결과 |
|---|---|
| `:server:test -PenableAndroid=false -PenableIos=false` | 성공 **135/135**(130 + 리뷰 alt2 추가 5), 매트릭스 123 케이스. 최악 `/plan` 두 번째 측정 309·237·322 ms(크기 같음) |
| `:shared:jvmTest --rerun`(서버만 플래그) | 성공 26/26(protocol KDoc만 바뀜) |
| `:shared:storage:jvmTest --rerun`(플래그 없이) | 성공 37/37 |
| 이전 이미지 on V4(임시 worktree, 일회성) | 성공 1/1(11.5 1번), worktree·컨테이너 정리함 |
| `:shared:testDebugUnitTest`·`:androidApp:testDebugUnitTest` | 실행 안 함: shared 변경은 KDoc 주석뿐, androidApp 변경 없음 |
| `docker build`·`compose config` | 실행 안 함(deploy 변경 없음) |


## 12. S1-c 웹 보조 울림 서버 (2026-10-23, 브랜치 `s1c`, 커밋 `d1a5ae2`, 리뷰 alt2 조건부 승인 반영 `060f558`·12.6, master 병합 뒤 재검증 12.4)

범위: [m4-api-gap](m4-api-gap.md) 2.2b C1~C7, [web-ringing-plan](web-ringing-plan.md) 3절, PRD 개정 7 FR-029/030, 11.3에서 넘어온 G11 상한. **Flyway 없음**(스키마·인덱스 변경 없음). androidApp·web·deploy 변경 없음. shared는 **새 DTO 3개만** 추가했다(기존 DTO 필드 변경 없음, `SchedulePlanResponse`는 KDoc만). 모든 결과는 로컬 LXC이며 운영(oracle-test3) 배포·검증은 하지 않았다.

### 12.1 구현

| ID | 구현 | 테스트(`S1cTest` 외) |
|---|---|---|
| C1 | `GET /api/v1/ring-plan?from&to&displayZoneId&formatLocale&hourCycle`: 기본 `now-60분`~`now+48시간`, 최대 7일(초과·역순 400 `PLAN_WINDOW_TOO_LARGE`). G11과 같은 `viewerAlarms(userId, deletedAfter = from)` + `viewerOccurrences`에서 **참여 중인 것만**(개인 + 현재 멤버십 기간의 opt-in 그룹 알람, 비활성 규칙·비참여·나간 그룹 제외, 시작 뒤 삭제된 알람은 그 회차만). 응답 `RingPlanResponse{userId, serverNow, generatedAt, cursor, from, to, truncated, items}` — `cursor`는 같은 REPEATABLE READ 트랜잭션에서 읽은 사용자 eventSeq라 그 뒤 SSE `Last-Event-ID`로 빠짐없이 이어진다. 항목 `RingPlanItem`은 문서 필드 그대로(`ownState`=`OwnKind`, `snoozeCount`/`remoteSnoozeCount`=서버 gate 횟수, `memberRevision`, `snoozeMinutes`·범위는 내 참여, `lateRingUntil`=+10분, `expiresAt`=+60분). 다른 멤버 ID·이름·actor 없음 | `ringPlanOnlyOptedInWithOwnState`, `ringPlanWindowFollowsDstAndBounds`(New York DST 손계산), `ringPlanUserIdAndRemoteStopped` |
| C1 `remoteStopped` | `RingPlanRemoteStop{type, until?}`: 나를 대상으로 한 effect 중 **PENDING/APPLIED**(철회 아님) · **TTL 안**(`expires_at > now`, 스냅숏 `validEffects`와 같은 규칙) · 그 행동의 **현재 동의 epoch**와 같고 현재 멤버십 기간·참여 중인 것. 해제가 있으면 DISMISS, 아니면 스누즈 중 가장 늦은 `until` | 같은 테스트: 그룹 스누즈 → SNOOZE(until), 그룹 해제가 우선, 휴대폰이 적용(APPLIED)한 해제도 동의 철회 뒤에는 epoch가 달라 빠짐, 대기 스누즈는 철회로 REVOKED → 사라짐, 재동의 뒤 새 해제는 다시 보이고 TTL(120초) 지나면 사라짐 |
| G11 상한 | `/plan` 최대 **2,000항목**. 넘으면 한 시각(plannedAt)을 쪼개지 않는 위치에서 자르고 응답 `to`를 그 시각으로 당긴다(`[from, to)`는 빠짐없음, 다음 요청 `from = to`), `truncated=true`(12.6 L1). 한 시각만으로 상한을 넘으면 그 시각 전체를 준다(항상 앞으로 진행) | `capKeepsWholeInstantsAndMovesTheEndBack`, `planAndRingPlanWorstCaseAreCappedAndMeasured`, `S1bTest.g11WorstCasePlanIsCompleteAndMeasured`(1쪽 1,800 + 이어 받기 = 18,600) |
| C1 상한 | `/ring-plan` 최대 **200항목**(문서값), 같은 자르기 규칙 + `truncated=true` | 최악 측정(12.3) |
| C2 | `POST /occurrences/{id}/actions`: Web 세션은 **CSRF·Origin 검사**(`principal(csrf = true)`), 본문을 읽은 뒤 `requestedScope != SELF_DEVICES`면 403 `WEB_ACTION_NOT_SUPPORTED`(receipt·상태 변경 전). `DEVICE_NOT_ALARM_ENABLED`은 웹에 적용하지 않음. 웹 SELF 규칙: `clientActionAt`이 서버 시각 ±5분 밖이면 422 `CLIENT_TIME_RANGE`, **서버 시각으로** 시작 전이면 422 `NOT_STARTED`, 만료(`expiresAt`) 뒤면 422 `OCCURRENCE_CLOSED`(기존 코드 재사용). 같은 `actionId`: 그 회차의 마지막 접수 행동이 같은 ID이고 상태가 그 행동 결과(해제/스누즈)면 다시 적용하지 않고 지금 상태를 200으로 돌려준다(다른 Idempotency-Key로 와도). 그 밖은 기존 reducer·gate 그대로(Android STOP/SNOOZE HIGH는 RINGING 기기에만) | `webSelfActionAllowedGroupForbidden`, `webSelfActionOnGroupAlarmStaysSelf`, `ActionFanOutTest.webGroupAndNonAndroidSessionsCannotAct`(수정), 매트릭스 |
| C3·D9 | `/sync/acks`는 웹이면 CSRF와 무관하게 403 `WEB_ACTION_NOT_SUPPORTED`(`device_executions` 0행). 웹 동의 켜기 403 `WEB_GRANT_NOT_SUPPORTED` 그대로 | `webAcksStillForbidden` |
| C5 | **확인됨, 수정 불필요**: 휴대폰 SELF 행동은 사용자 로그에 `SNOOZE/STOP_OCCURRENCE`(source SELF) + `MEMBER_STATE_CHANGED`를, 그룹 effect는 대상 로그에 `STOP/SNOOZE_OCCURRENCE`(source GROUP_REMOTE)를 남긴다(`emit`이 푸시 대상과 무관하게 먼저 로그에 씀). 웹 세션이 ring-plan `cursor`부터 `/sync`와 SSE(쿠키)로 같은 순서로 읽는다. effect가 철회되면 그 명령은 재생되지 않고 `CONSENT_CHANGED`·`REMOTE_EFFECT_REVOKED`가 남는다. 대상의 `MEMBER_STATE_CHANGED`는 그룹 effect로는 생기지 않는다(effect와 자기 상태 분리, PRD 6.4) — 웹은 C5 목록대로 STOP/SNOOZE·REVOKED 이벤트에도 ring-plan을 다시 받는다 | `phoneSelfAndGroupEffectsReachTheWebSessionLog` |
| C6 | shared `RingPlanResponse`·`RingPlanItem`·`RingPlanRemoteStop`(중첩 `remoteStopped{type, until?}`를 위한 세 번째 새 DTO). 64비트 값은 십진 문자열, 없는 선택 필드는 직렬화하지 않음 | `ApiContractTest.ringPlanContractIsDecimalAndTolerant` |
| 인가 | 매트릭스에 `/ring-plan`(익명·철회 401, 멤버·웹 200), 웹 SELF 200(이미 휴대폰으로 해제된 회차 → 멱등), 웹 GROUP 403 추가 | 123 → **128** 케이스 |

### 12.2 결정·문서와 다른 점

| 항목 | 결정 | 근거·영향 |
|---|---|---|
| G11 잘림 표시 | 잘렸으면 응답 `to`가 요청보다 앞선다(“`from = to`로 이어 받기”) + **선택 필드 `truncated: Boolean = false`**(리뷰 L1로 추가, 12.6). 기존 필드는 그대로 | 처음엔 지시 “기존 DTO는 바꾸지 않는다”에 따라 `to` 당기기만 했다. `to`를 생략한 요청은 잘린 값과 기본값을 구분하기 어려워 오케스트레이터가 추가만 하는 변경으로 허용. `/plan` 사용처는 아직 없다(web·app 모두) |
| `/plan` 상한값 2,000 | 측정 근거(12.3): 최악 페이지(80자 한글 제목) 974,876 B로 1 MiB 미만. 31일 전체를 한 번에 받는 범위 = 매일 알람 64개까지, 최악 밀도(600개)에서는 3일씩 11쪽 | S1-b 측정 18,600항목·5.6 MiB는 짧은 제목 기준이라 실제 최악은 더 크다(80자 제목 31일 한 번이면 약 9.6 MiB, 쪽 크기로 계산) |
| **상한 200은 시각 단위(같은 시각은 쪼개지 않음)** | 한 시각에 200개를 넘으면 그 시각 전체를 준다(최악 600항목, 440,219 B). 시각 중간에서 자르면 같은 시각의 나머지를 다음 요청으로 이어 받을 방법이 없다(`from`이 그 시각을 다시 포함) | **웹 지침(리뷰 M1로 수정)**: `truncated`면 **즉시** `from = to`(끝은 원래 `to`)로 잘리지 않을 때까지 이어 받아 병합하고, SSE는 **첫 페이지 `cursor`**부터 이어 받는다. `to`까지 기다렸다 같은 기본 창으로 다시 받으면 안 된다 — 기본 창은 `now-60분`부터라 지난 회차가 상한을 먼저 채우고, 그 시각이 지나기 전에는 같은 페이지만 온다(06:00 회차 150개 + 07:00 회차 100개면 06:59에도 06:00 페이지뿐) |
| `remoteStopped`의 “만료” = effect TTL(**유지, 오케스트레이터 결정 2026-10-23**) | 제어 TTL(≤120초, `min(수락+120초, 회차 만료)`)이 지난 effect는 내리지 않는다(스냅숏·로그 재생과 같은 기준) | 웹을 “적용 ACK 없는 또 하나의 기기”로 본 해석: 오프라인이던 Android도 TTL 뒤에 받은 명령은 적용하지 않는다(PRD 6.4 “수신자가 offline이면 TTL 내 전달만”, shared `EffectGuard` `TTL_EXPIRED`). **한계**: TTL이 지난 그룹 해제·스누즈는 웹에 보이지 않는다 → ① 얼었다(절전·탭 잠재우기) 2분 넘게 지나 돌아온 탭은 그룹 해제를 모른 채 `lateRingUntil`(10분) 안에서 **늦게 울릴 수 있고** ② 그 사이 그룹 스누즈를 놓친 탭은 그 `until`에 **울리지 않을 수 있다**(휴대폰은 울림, web-ringing-plan 재확인 2 ⑤ “놓친 뒤 받은 서버 스누즈”는 웹이 TTL 안에 본 스누즈에만 해당). 늦게 울리는 쪽은 알람에서 안전한 방향이다 |
| `baseMemberRevision` 필수의 뜻 | 요청에 없으면 400(strict 디코딩, 원래 필수 필드). 값 검사는 reducer 그대로: 해제는 base가 낡아도 접수(종료 상태·동시 스누즈와 교환 가능), 스누즈는 다르면 409 `MEMBER_REVISION_CONFLICT`+`memberState` | shared reducer·fixture를 바꾸지 않음 |
| 같은 `actionId` 멱등 범위 | **웹만**, 그 회차의 **마지막** 접수 행동만 기억(`member_states.last_action_id`, 호출자 본인 행만 봄 — 다른 사용자와 ID가 겹쳐도 새지 않음). 그 뒤 다른 행동이 있었으면 일반 규칙(해제 → 200 `AlreadyDismissed`, 스누즈 → 낡은 base로 409). Android는 기존 Idempotency-Key receipt만(동작 변경 없음). **웹 계약: `actionId`는 차수 사이에 재사용 금지**(리뷰 L2, `RingPlanItem`·`OccurrenceActionRequest` KDoc) — 휴대폰이 그 사이 새 행동을 했는데 탭이 최신 base로 옛 ID를 보내면 스누즈가 한 번 더 소모될 수 있다 | 웹은 리더가 (회차, 차수, 행동)마다 actionId를 하나 만들어 탭이 공유한다(2.4). 같은 키·같은 본문 재전송은 receipt 재생(`Idempotency-Replayed`, receipt는 (사용자, 키) 단위) |
| 웹 시작 판정은 서버 시각 | 시작 전(`now < plannedAt`)은 422 `NOT_STARTED`, 5분 넘게 앞선 회차는 해석 창 밖이라 404(위조 ID와 같음). 허용 오차 없음 | 웹은 `serverNow`로 시계를 맞추고 정시 뒤에 울리므로 실제로 걸릴 일이 거의 없다. 미래 회차를 미리 끄면 휴대폰이 그 시각에 울리지 않게 되므로 엄격하게 둔다 |
| CSRF가 플랫폼 거부보다 먼저 | CSRF 없는 웹 action은 403 `CSRF_REQUIRED`(이전 `WEB_ACTION_NOT_SUPPORTED`). `/sync/acks`는 그대로 CSRF와 무관하게 `WEB_ACTION_NOT_SUPPORTED` | 웹이 이제 쓰기를 할 수 있는 경로라 다른 쓰기와 같은 순서 |
| `RingPlanResponse` 필드 | 문서 목록 그대로(표시 시간대·로케일 echo 없음), `generatedAt == serverNow`(한 번 읽은 서버 시각) | — |
| ring-plan 세션 | 웹 전용으로 막지 않았다(Android 세션도 200) | 읽기 전용·본인 데이터. 매트릭스에 포함 |
| “WebContractTest 골든” | 저장소에 아직 없다(P6/W1). shared 계약 테스트로 대신했고 웹 골든·zod는 웹 작업 | — |

### 12.3 측정 (로컬 LXC, in-process 테스트 클라이언트, Testcontainers PG)

| 경우 | 결과 |
|---|---|
| `/plan` 최악(600알람 매일, 31일, **80자 한글 제목**) | 11쪽(1,800 × 10 + 600), 쪽당 최대 **974,876 B**, 쪽마다 18~90 ms. 합계 18,600·중복 없음 |
| `/plan` 최악(S1-b와 같은 짧은 제목) | 첫 쪽 1,800항목 **570,182 B**, 85~153 ms(S1-b 전체 한 번 5,884,838 B·252~443 ms) |
| `/ring-plan` 최악(600알람 모두 참여, 기본 창) | **600항목**(첫 시각 전체, `truncated`, `to` = 다음 날), **440,219 B**, 23~28 ms. `from = to`로 이어 받아 6쪽 만에 7일 창 끝 |

### 12.4 검증 (순차, `nice -n 10`, `flock`, `--max-workers=2`, load 4 미만에서 시작)

**최종(리뷰 반영 `060f558` + master `124a393` 병합 뒤, P11: KGP 2.4.20·KMP Android library 플러그인·새 태스크 이름)**:

| 명령 | 결과 |
|---|---|
| `:shared:jvmTest :server:test -PenableAndroid=false -PenableIos=false --rerun` | 성공. shared JVM **28**, server **147**(S1cTest 12), 매트릭스 **128** 케이스, 실패/skip 0 |
| `:shared:storage:jvmTest :shared:testAndroidHostTest :androidApp:testDebugUnitTest --rerun`(플래그 없이) | 성공 storage **37**, shared Android host **27**, androidApp **49** |
| `:androidApp:assembleDebug`(플래그 없이) | 성공(debug APK 30,206,927 B) |
| conformance | 세 대상(shared JVM·shared Android host·서버 JVM) 모두 **17 suite 453 cases·1,612 checks·실패 0**(S1-c는 fixture를 바꾸지 않음) |
| `docker compose --env-file deploy/.env.example -f deploy/compose.yaml config --quiet` | 성공 |
| `docker build`(임시 태그 `lets-alarm-server:s1c-check`, `nice`·`flock`) | 성공 2분 38초, linux/amd64 `sha256:81b3dcee…`, 304MB, `/app/lib` 85 jar(storage·conformance·sqldelight·sqlite jar 0, `kotlin-stdlib-2.4.20`). 확인 뒤 태그 삭제 |
| `pnpm -C web build` | 실행 안 함(web 변경 없음, 병합에도 web 변경 없음) |

병합 전(첫 커밋 `d1a5ae2`, P11 이전 태스크 이름): server 135 → 144, shared JVM 26 → 27, `:shared:storage:jvmTest` 37, `:shared:testDebugUnitTest`(P11 뒤 `:shared:testAndroidHostTest`) 25 → 26, androidApp 49.
레드 확인(첫 커밋): `Routes.kt`·`Actions.kt`만 master로 되돌려(나머지 커밋 코드 유지 — 테스트가 `capByInstant`·`Limits`를 직접 쓴다) S1cTest·ActionFanOutTest·매트릭스 실행 → **9/19 실패**(S1cTest 7, Web403 1, 매트릭스 1). 통과한 2개는 기존 동작 고정(`webAcksStillForbidden`)과 순수 함수(`capKeepsWholeInstants…`). 되돌린 뒤 작업 트리 깨끗함 확인.
측정(12.3)은 병합 뒤에도 같다(`/plan` 쪽 크기만 `"truncated"` 필드만큼 +17 B: 974,893 B·570,199 B).

### 12.5 남은 이슈

1. ~~TTL 뒤에 돌아온 탭의 그룹 해제~~ → **현행 TTL 규칙 유지**(오케스트레이터 결정 2026-10-23), 한계는 12.2에 기록, README(지금 worklog.md) W-D1 문구는 오케스트레이터가 넣는다.
2. ~~G11 `truncated` 명시 필드~~ → 12.6 L1로 추가.
3. 웹 쪽 계약 반영(W 작업): zod 스키마·골든, 스누즈 요청의 `snoozeUntil = clientActionAt + snoozeMinutes`(항목의 `snoozeMinutes`), **`truncated`면 즉시 `from = to`로 이어 받아 병합하고 SSE는 첫 페이지 `cursor`부터**, `actionId`는 차수마다 새로(재사용 금지), 응답 `userId`가 로그인 계정과 다르면 버리기.
4. README(지금 worklog.md) 결정 기록 반영(오케스트레이터): 12.2 표, ring-plan·`/plan` 상한값, 웹 action 오류 코드(`CSRF_REQUIRED`·`NOT_STARTED`·`OCCURRENCE_CLOSED`·`CLIENT_TIME_RANGE`).
5. 운영 검증 없음: 실제 브라우저 울림은 I4(https), 이 서버 변경은 Flyway가 없어 V3·V4 승인과 독립으로 배포할 수 있지만 s1c 브랜치는 V3·V4가 든 master 기준이다.

### 12.6 리뷰 alt2 조건부 승인 반영 (2026-10-23)

| # | 지적 | 반영 |
|---|---|---|
| M1 | `truncated` 때 “`to` 전에 다시 받기” 지침은 지난 회차가 상한을 채우면 다음 시각을 그 시각이 지날 때까지 숨긴다 | 지침을 “즉시 `from = to`로 이어 받아 병합, SSE는 첫 페이지 `cursor`”로 고침(12.2, 12.5-3, `RingPlanResponse`·`SchedulePlanResponse` KDoc). 회귀 `ringPlanPagesOnAtOnceWhenPastOccurrencesFillTheCap`: 06:50에 06:00 회차 150개 + 07:00 회차 100개 → 첫 쪽은 06:00 150개·`to=07:00`, 06:59에 같은 요청도 같은 쪽, `from = to` 이어 받기 5쪽으로 650개 모두(07:00 100개는 둘째 쪽) |
| L1 | `/plan`에 `truncated` 없음 | `SchedulePlanResponse.truncated: Boolean = false` 선택 필드를 마지막에 추가(기존 필드 그대로, `encodeDefaults`라 이제 `"truncated":false`가 실린다 — tolerant 클라이언트는 영향 없음). `ApiContractTest.planTruncatedIsAnOptionalAddition`, 최악 테스트에서 쪽마다 확인 |
| L2 | 웹 `actionId` 멱등은 마지막 행동만 기억 | 웹 계약에 “차수 사이 재사용 금지” 명시(12.2, KDoc) |
| L3 | 상한 200을 넘겨 줄 수 있음 | 12.2에 “상한 200은 시각 단위(같은 시각은 쪼개지 않음)” |
| TTL | 회차 만료까지 해제로 유지할지 | **현행 유지**(오케스트레이터 결정). 한계(늦은 울림, 놓친 그룹 스누즈 `until`) 12.2 기록, 테스트 `groupSnoozePastItsTtlIsNotShownToTheWeb`(`until`이 남아도 TTL 120초 뒤 사라짐) |
| 테스트 누락 | Origin 없음, 다른 사용자 같은 `actionId`, 나간 그룹 | `webActionNeedsOriginAndNeverLeaksAcrossUsers`: Origin 없으면 403 `ORIGIN_REQUIRED`; 다른 사용자가 같은 `actionId`·본문·Idempotency-Key를 보내도 재생 없이 그 사람의 새 행동(각자 gate 1, `last_action_id`는 각자 행), 같은 ID로 해제해도 그 사람만 바뀜; 나간 그룹 회차는 이미 만들어진 회차·아직 없는 회차 모두 404 |

S1cTest 9 → **12**, shared JVM 27 → **28**, shared Android host 26 → **27**(최종 검증은 12.4).

## 13. 멱등 영수증의 비밀 봉인 (2026-10-23, 브랜치 `invrcpt`)

리뷰 지적: 초대 생성 요청의 `action_receipts.response_body`에 초대 토큰이 평문으로 30일(Housekeeping 보존) 남는다. PRD 8은 “초대 토큰 서버 HMAC 저장”이므로 DB·백업 유출 때 아직 유효한 링크가 드러난다.

### 13.1 전수 확인 (영수증을 쓰는 `idempotentWrite` 25개 경로와 비밀을 돌려주는 경로)

| 응답 비밀 | 경로 | 영수증 | 처리 |
|---|---|---|---|
| 초대 토큰 `token` (128비트, 최대 7일 유효) | `POST /groups/{id}/invites` | 씀 | **봉인** |
| 탈퇴 상태 토큰 `statusToken` (세션 폐기 뒤 `GET /account/deletion/{jobId}` 권한) | `POST /account/deletion` | 씀 | **봉인**(purge 때 행 삭제는 그대로) |
| 기기 세션 토큰 `sessionToken` | `POST /devices` | 안 씀 | 해당 없음 |
| 웹 세션 쿠키·`csrfToken` | `POST /sessions/web`, `GET /sessions/csrf`, `/sessions/reauth` | 안 씀 | 해당 없음 |
| 내보내기 | `POST /account/export` | 씀 | 비밀 없음: `JobAccepted`에 링크·토큰이 없고 파일은 10분 재인증 세션으로만 받는다 |
| 나머지 22개(알람·참여·그룹·기기 수정 등) | — | 씀 | 비밀 필드 없음(`hasPushToken`은 boolean) |

요청 본문은 영수증에 남지 않고 `request_hash`(SHA-256)만 남는다. `/invites/accept` 본문에는 토큰이 있지만 128비트 무작위 값이라 해시에서 되찾을 수 없다.

### 13.2 결정: (a) AEAD 봉인

- `ReceiptSeal`(`service/Core.kt`): 응답 본문에 이름이 `token`/`…Token`인 JSON 문자열 멤버가 있으면 영수증에 `sealed:v1:` + base64(AES-256-GCM)로 저장한다. 키는 `APP_MASTER_KEY`에서 파생한 `Keys.receipt`(`receipt-aes-v1`, FCM 토큰 암호화와 같은 방식)다. AAD는 `action_receipt:v1` + 사용자 ID + 멱등 키라 다른 행(다른 키·다른 사용자)으로 옮긴 암호문은 열리지 않는다. 비밀 없는 영수증은 지금처럼 평문이다.
- AAD에 형식 버전을 넣었다(리뷰 6): 접두사 `sealed:v1:`과 같은 버전이 AAD에도 들어가서, 뒤에 v2가 같은 키를 써도 v1 암호문을 v2로(또는 그 반대로) 붙여 열 수 없다. 모르는 버전의 `sealed:` 본문은 평문으로 내보내지 않고 “열 수 없음”으로 처리한다. 이 브랜치는 아직 배포 전이라 버전을 넣어도 깨지는 행이 없다.
- 재생: 같은 키 재전송은 복호화한 같은 응답(같은 토큰)을 돌려준다. 초대가 하나 더 생기지 않는다. 열 수 없는 영수증(마스터 키 교체, 행 이동, 다른 버전)은 **410 `IDEMPOTENCY_RECEIPT_UNREADABLE`**로 끝내고 요청을 다시 실행하지 않는다(키 교체 뒤에는 옛 초대 HMAC도 맞지 않아 옛 링크는 이미 무효). 이때 `requestId`와 코드만 담은 warn 로그(`app.larmu.server.receipts`)를 남긴다. 복호화 실패로 보는 예외는 `GeneralSecurityException`·`IllegalArgumentException`(base64·길이)뿐이다.
- 판정을 경로 표시 대신 응답 내용으로 한 이유: 새 경로가 `…Token` 필드를 돌려줘도 표시를 빠뜨릴 수 없다. JSON 문자열 값 안의 따옴표는 이스케이프되므로 제목 같은 사용자 값으로는 오탐이 생기지 않는다. 이름 규칙 밖의 비밀(`link`·`url`·`secret`·`code`, 문자열 배열)은 가드 테스트 `secretLikeProtocolFieldsAreSealedOrAllowed`가 막는다: shared protocol 패키지의 모든 직렬화 DTO(중첩 타입 포함)에서 그런 이름의 String·String 배열 필드는 봉인 규칙에 걸리거나 사유가 적힌 허용 목록에 있어야 한다. 현재 허용 목록은 `ApiError.code`(오류 코드, 실패한 쓰기는 롤백되어 영수증이 없다) 하나다.
- (b) 비밀 빼고 저장 + 재전송 때 회수·재발급은 재생 응답이 처음과 달라지고 재생 경로에서 쓰기가 생겨 동시 중복 처리가 복잡해져 고르지 않았다. (c) 초대 영수증만 만료까지 보존은 만료 전 노출이 남아 봉인과 함께 둘 실익이 작아 넣지 않았다(영수증 보존은 PRD 7.2대로 30일).

### 13.3 기존 행 정리·배포·롤백 (Flyway 없음)

**기존 행 봉인.** Housekeeping은 `WORKER_ENABLED=true`(기본값)인 서버 프로세스에서만, 기동 **60초 뒤**부터 60초마다 돈다. 그 첫 차례부터 `response_body ~ '"[A-Za-z0-9_]*[tT]oken":"'`인 평문 행을 500개씩 `FOR UPDATE SKIP LOCKED`로 잡아 같은 방식으로 봉인한다. 한 차례가 500개 미만이면 그 프로세스에서는 다시 훑지 않는다. 이미 봉인한 행은 base64라 규칙에 걸리지 않아 다시 봉인하지 않는다. 스키마 변경이 없고, 봉인한 행도 재생된다. 배포 뒤 첫 60초 동안은 기존 평문 행이 그대로이고, 그 사이 재생은 평문 행을 그대로 돌려준다(정상 동작). **운영 DB 행을 바꾸는 단계이므로 이 브랜치의 운영 배포는 사용자 승인 대상**이다.

**배포 전.** 배포 직전 DB 백업이 필수다(`dc exec -T backup /bin/sh /scripts/backup-once.sh`, deploy/README “일일 백업·복원”). 봉인 전 평문 상태로 되돌릴 기준이자, 13.4의 평문 잔존 범위를 정하는 기준점이다.

**롤백 비호환.** 봉인 전 이미지는 `sealed:v1:…` 본문을 모르므로, 그 이미지로 롤백하면 봉인된 영수증의 재생 요청에 이 문자열을 응답 본문으로 그대로 돌려준다(상태 201/202, JSON 아님). 클라이언트는 응답 해석에 실패하고, 그 초대 링크는 다시 받을 수 없다(새로 만들면 된다). 그러므로 롤백할 때는 다음 순서로 봉인을 풀어야 한다. 풀지 않으려면 봉인된 영수증의 재전송 실패를 감수해야 한다.

1. 새 이미지 서버 중지: `dc stop server`. 먼저 멈추는 이유는 둘이다. ① 서버가 돌고 있으면 해제 뒤에 새로 생기는 영수증(초대 생성·탈퇴 요청)이 봉인된 채 남아 옛 이미지에서 재생할 수 없다. ② 기동 직후라면 Housekeeping의 첫 봉인 배치(기동 60초 뒤)와 겹쳐 푼 행이 다시 봉인될 수 있다(첫 차례를 이미 마친 프로세스는 다시 훑지 않으므로, 이미 돌던 서버가 푼 행 전체를 다시 봉인하지는 않는다).
   서비스가 켜진 채 실수로 `unseal-receipts`를 실행했으면 서버를 재기동해 다시 봉인한다(기동 60초 뒤 첫 차례가 평문 행을 봉인). 롤백하려면 그 뒤 1번부터 다시 한다.
2. 새 이미지로 일회성 명령 실행: `dc run --rm --no-deps server unseal-receipts`(`reapply-revocations`와 같은 방식; 같은 서비스 정의라 운영과 같은 `APP_MASTER_KEY`를 쓴다). 로그는 `unsealed receipts opened=<n> unreadable=<m>` 개수만 남기고 본문은 남기지 않는다. 열 수 없는 행(키가 바뀐 경우)은 그대로 두며, 그 행은 옛 이미지에서도 재생할 수 없다.
3. `SERVER_IMAGE`를 이전 이미지로 돌리고 `dc up -d server`.

봉인을 풀면 그 영수증들은 다시 평문이 된다(롤백 이전 상태와 같음). 다시 이 이미지로 올리면 Housekeeping이 다시 봉인한다.

### 13.4 문서와 다른 점·남는 평문

- PRD 8 “초대 토큰 서버 HMAC 저장”: `invites`는 그대로 HMAC만 갖지만, 재생을 위해 영수증에는 토큰이 **암호화되어** 최대 30일 남는다. DB·백업만으로는 못 열고, DB와 마스터 키가 함께 새면 아직 만료되지 않은(최대 7일) 링크가 드러난다. 같은 한계가 FCM 토큰 암호문에도 있다.
- 봉인 전 평문 잔존: 배포 전에 만들어진 영수증의 토큰은 (1) 배포 전·첫 봉인 전 백업(현재 oracle은 같은 VM의 일일 `pg_dump`, 7일 보관; 이후 PITR을 붙이면 그 백업·WAL 보존 21~30일), (2) 그 기간의 WAL 세그먼트, (3) 봉인 UPDATE 뒤 vacuum 전까지 테이블에 남는 옛 행 버전에 평문으로 남는다. 봉인은 이것들을 지우지 못한다. 실제 피해 범위는 그 안의 **아직 유효한 초대 링크**로, 초대 유효기간이 최대 168시간이므로 배포 뒤 7일이 지나면 쓸 수 있는 링크는 남지 않는다. 탈퇴 상태 토큰은 탈퇴 작업 상태만 읽는 권한이다. 즉시 줄이려면 배포 뒤 해당 초대를 회수(`DELETE /invites/{id}`)하면 된다. 배포 뒤 새로 만든 영수증은 처음부터 봉인되어 이런 잔존이 없다.
- 새 오류 코드 410 `IDEMPOTENCY_RECEIPT_UNREADABLE`(클라이언트 큐 규칙상 410은 종결).
- 새 일회성 명령 `server unseal-receipts`(롤백 전용).

### 13.5 검증 (순차, `larmu-heavy`: load 4 미만·여유 메모리 3GiB, `nice`, `flock`, `--max-workers=2`)

- 실패 먼저: `ReceiptSecretsTest`의 초대·탈퇴 영수증 평문 검사 2개가 수정 전 실패(“the receipt row holds the … token in clear”).
- `ReceiptSecretsTest` 9개:
  - 초대 영수증에 토큰이 없다. 같은 키 재전송은 같은 본문을 돌려주고(`Idempotency-Replayed`) 초대는 1개이며, 그 토큰으로 가입할 수 있다. 비밀 없는 영수증(그룹 생성)은 평문으로 남는다.
  - 탈퇴 영수증에 상태 토큰이 없고, 봉인을 열면 같은 토큰이 나온다.
  - 평문으로 되돌린 영수증을 Housekeeping이 봉인하고 재생은 그대로 된다. Housekeeping을 두 번 돌려도 본문이 그대로다(재봉인 없음).
  - 같은 사용자의 다른 키 행이나 같은 키의 다른 사용자 행으로 옮긴 암호문은 410이고, 초대 수는 그대로다.
  - 다른 마스터 키로 열면 410이고 쓰기를 다시 실행하지 않는다.
  - `unsealReceipts`는 열 수 있는 행만 평문으로 되돌리고(1/1), 열 수 없는 행은 그대로 둔다.
  - 내보내기 응답에 토큰이 없다.
  - `needsSeal`: 중첩 객체는 봉인한다. 서버 인코딩의 `statusToken: null`, 리터럴 `null`, 필드 생략, `hasPushToken` boolean, 제목 속 `","token":"`은 봉인하지 않는다. 같은 입력도 nonce가 달라 암호문이 다르다.
  - 가드: protocol DTO의 비밀형 이름 String·배열 필드가 봉인 규칙에 걸리거나 허용 목록에 있고, 오래된 허용 항목이 없다.
- `./gradlew :shared:jvmTest :server:test -PenableAndroid=false -PenableIos=false` 통과: server 157 tests(153 → 157), shared JVM 29, 실패 0. 웹 골든 변화 없음이라 `test:contract`는 돌리지 않았다.
- 운영 검증 없음. `unseal-receipts`는 테스트에서 함수(`unsealReceipts`)로만 확인했고 컨테이너 명령으로는 돌려 보지 않았다.

### 13.6 리뷰 alt2 조건부 승인 반영 (2026-10-23)

| # | 지적 | 반영 |
|---|---|---|
| 중간 | 롤백 비호환 | 13.3: 봉인 전 이미지는 `sealed:` 본문을 그대로 돌려줌, 롤백 절차(서버 중지 → `unseal-receipts` → 이전 이미지), 배포 직전 백업 필수. 봉인 해제 명령 `server unseal-receipts` 추가(기본 동작 없음, 명시 실행만) |
| 낮음 | 가드 테스트 | `secretLikeProtocolFieldsAreSealedOrAllowed`(13.2) |
| 낮음 | 테스트 보강 | 다른 사용자 행 410, 다른 마스터 키 410, Housekeeping 2회 재봉인 없음, `needsSeal` 단위(13.5) |
| 낮음 | 복호화 실패 로그·예외 범위 | `requestId`·코드만 담은 warn 로그, `GeneralSecurityException`·`IllegalArgumentException`만 실패로 처리 |
| 낮음 | 문서 | 13.3에 Housekeeping 조건(`WORKER_ENABLED=true`, 기동 60초 뒤), 13.4에 평문 잔존(백업·WAL·vacuum 전 행)과 범위 |
| 6 | AAD 버전 | 넣음(13.2): `action_receipt:v1`, 모르는 버전은 열 수 없음 |

## 14. S1-d 플랜별 사용 한도 · 웹 울림 브라우저 등록 · 웹 세션 상한 (2026-10-23, 브랜치 `s1d`)

근거: 사용자 결정(2026-10-23) “사용량 한도를 유료 플랜에 넣는다”, 같은 날 변경 결정 “웹 세션 상한 = 울림 브라우저 수, 무료 1개”. 결제·구독 연동은 하지 않는다. **Flyway V5가 추가됐다**: 운영 적용은 사용자 승인 대상이며, 로컬 Testcontainers DB에만 적용했다(14.6).

### 14.1 값 (`server` `service/Entitlements.kt`의 `PlanTable`이 유일한 위치)

| 한도 | FREE | PAID(자리표시) | 이전 |
|---|---|---|---|
| 알람 받는 기기 `alarmDevices` | **3** | 5 | 5 (`Limits.ALARM_DEVICES`) |
| 웹 세션 `webSessions` | **1** | 3 | 없음(제한 없음) |
| 웹 울림 브라우저 `webRingers` | **1** | 3 | 없음(브라우저 로컬 설정) |
| 가입 그룹·그룹당 멤버·그룹당 활성 알람·개인 알람 | 10·20·50·100 | 같음 | 같음 |

- 웹 세션과 울림 브라우저는 플랜마다 상수 하나(`FREE_WEB_BROWSERS`)에서 나온다. 처음 지시의 “관리용 웹 로그인 2개”는 변경 결정으로 없앴다. 두 값은 `Entitlements`에서 따로 두고 검사도 둘 다 한다(플랜 값이 달라질 수 있게).
- 모든 계정은 FREE다(`users.plan` 기본값). PAID 값은 결제 전 구조 확인용 자리표시이고 운영에 PAID 계정은 없다. 알람 기기는 어떤 플랜도 5를 넘기지 않는다: PRD 6.4의 FCM 예산(20명×5기기)이 그 값으로 검증됐다. 넘기려면 그 예산을 다시 잰다.
- 그룹 단위 한도(멤버 수·활성 알람 수·초대 `maxUses` 상한)는 **그룹의 현재 Owner 플랜**을 따른다(가입하는 사람·만드는 Admin의 플랜이 아님). Owner가 바뀌어 한도가 낮아져도 기존 멤버·알람은 그대로다.
- `Limits`에는 플랜과 무관한 요청·응답 한계(페이지, 계획 창·항목 수)만 남겼다. 테스트는 `TestEnv(plans = PlanTable(...))`로 표를 바꾼다(앱 기본값은 위 표).

### 14.2 구현

- **기기 3대(FR-004)**: `POST /devices`·`PATCH /devices/{id}`의 기존 검사가 플랜 값을 쓴다. `GET /devices`의 `alarmDeviceLimit`도 플랜 값이다.
- **이미 3대를 넘는 계정(결정)**: 자동 축출 없이 그대로 받는다. 받는 중인 설치의 재로그인도 받기를 유지한다(멱등). 새 활성화(새 기기, 꺼 둔 기기 다시 켜기)는 받는 기기가 한도보다 적어질 때까지 422 `DEVICE_LIMIT_EXCEEDED`다. 그래서 `activeAlarmDevices`가 `alarmDeviceLimit`보다 클 수 있다(예: 5/3). 기존 기기를 끄지 않게 하는 쪽이 FR-004(자동 축출 없음)와 맞고, 마이그레이션에서 행을 바꾸지 않아도 된다.
- **웹 울림 등록 `PUT /devices/{id}/ringer` `{"enabled":bool}`** → `DeviceDto`(멱등 키 필수, 웹은 CSRF·Origin):
  - 켜기는 그 브라우저 자신의 세션만 한다(다른 세션·앱은 403 `RINGER_SELF_ONLY`). 웹 행이 아니면 422 `RINGER_WEB_ONLY`, 남의 행·살아 있는 세션이 없는 행은 404다.
  - 사용자 행 잠금 아래에서 지금 울리는 다른 브라우저 수를 세어 플랜 값 이상이면 422 `RINGER_LIMIT_EXCEEDED` + `activeRingers`(그 브라우저들의 `DeviceDto`: `displayName`·`lastSeenAt`·`createdAt`·`ringerEnabled`)를 돌려준다. 사용자는 그 브라우저를 끄고 다시 켤 수 있다. **FREE에서는 웹 세션이 하나뿐이라 이 422는 사실상 나지 않는다**(14.1, 검사는 유지).
  - 끄기는 본인의 어느 세션이든 된다(다른 브라우저·Android 앱). 다른 곳에 켜 두고 온 브라우저를 풀 수 있게 하려는 것이다(권장안대로 웹·Android 모두).
  - 바뀌면 기기 화면 갱신 힌트(G10 `event: user {"kind":"DEVICES"}`)와 감사 `WEB_RINGER`(`ON`/`OFF`)를 남긴다.
- **`GET /ring-plan`**: 웹 세션은 등록된 동안만 200이고, 아니면 **403 `RINGER_NOT_ENABLED`**다. 빈 목록 대신 403을 고른 이유: 빈 목록은 “울릴 알람 없음”과 구별되지 않아 탭이 꺼진 줄 모르고 “알람 없음”을 보이거나 조용히 안 울린다(FR-030 출시 게이트의 오표시). 403은 `ApiStatus` TERMINAL이라 재시도하지 않는다. 다른 브라우저·앱이 끄면 그 탭의 다음 `/ring-plan`이 403이 되고, `/devices`에서도 `ringerEnabled=false`로 보인다. 네이티브 세션은 바뀌지 않았다(알람 기기 한도가 그 제한이다).
- **풀림**: 세션 철회·기기 삭제·로그아웃(현재·전체)·계정 삭제·복구 재적용은 같은 UPDATE에서 등록을 지운다(`revokeDevice`, 웹 로그인 정리, `reapply`). 만료된 세션의 행은 바로 세지 않고(살아 있는 세션이 있는 행만 셈), Housekeeping `webRingers`가 지운다.
- **웹 세션 상한**: `POST /sessions/web`이 새 세션을 만든 뒤 같은 트랜잭션(사용자 행 잠금)에서 살아 있는 웹 세션이 플랜 값을 넘으면 **로그인 시각이 가장 오래된 것부터** 철회한다. 철회는 그 브라우저의 로그아웃과 같다(행 퇴역, 울림 등록 해제, 열린 SSE에 알림). 세션 행에 `revoked_reason='REPLACED_BY_NEW_WEB_SESSION'`을 남기고 감사 `WEB_SESSION_REPLACED`(`SESSION_LIMIT`)를 쓴다. 응답 `replacedWebSessions`에 철회한 수가 있다(0이면 없음). 울리던 브라우저도 예외가 아니다(변경 결정: 그 세션의 등록도 같이 풀림).
- **철회된 탭이 아는 방법**: 그 세션의 다음 요청은 **401 `SESSION_REVOKED` + `reason: "REPLACED_BY_NEW_WEB_SESSION"`**이다(`/ring-plan` 포함). 열려 있던 SSE는 `event: session-revoked`, `data: {"reason":"REPLACED_BY_NEW_WEB_SESSION"}`로 끝난다. 웹은 이 사유로 “다른 브라우저에서 로그인해서 로그아웃됐어요”를 띄운다.

### 14.3 shared protocol (추가만, 기존 필드 변경 없음)

| 대상 | 추가 |
|---|---|
| `ApiError` | `reason?`(401 `SESSION_REVOKED`), `activeRingers?: List<DeviceDto>`(422 `RINGER_LIMIT_EXCEEDED`) |
| `DeviceDto` | `ringerEnabled?`(WEB 행에만 true/false, 다른 플랫폼은 생략) |
| `DeviceList` | `activeWebRingers?`·`webRingerLimit?`·`webSessionLimit?` |
| `WebSessionResponse` | `replacedWebSessions?` |
| 새 DTO·상수 | `RingerUpdate(enabled)`, `SessionRevokeReason.REPLACED_BY_NEW_WEB_SESSION` |
| 새 오류 코드 | 422 `RINGER_LIMIT_EXCEEDED`·`RINGER_WEB_ONLY`, 403 `RINGER_SELF_ONLY`·`RINGER_NOT_ENABLED`, 401 `SESSION_REVOKED` |

`ApiStatus` 분류는 바꾸지 않았다: 422는 REJECTED, 403은 TERMINAL, 401은 REAUTH(`ApiContractTest.s1dAdditionsAreOptional`, 골든 `ApiStatus.json`). 웹 zod 스키마(`web/src/api/schemas.ts`)에 같은 필드를 넣었다(계약 골든이 모르는 필드를 실패로 보므로). 웹 클라이언트 동작(등록 호출, 사유 표시)은 넣지 않았다(14.7).

### 14.4 결정·문서와 다른 점

1. **PRD 3.1 기기 참여·W-D6**: “이 브라우저에서 울리기”의 켜기·끄기가 브라우저 로컬 설정에서 **서버 등록**(플랜당 1개)으로 바뀐다. 알람별 끄기는 그대로 브라우저 로컬이다. 7.1 Device의 “웹 보조 울림은 alarmEnabled와 별개인 브라우저 로컬 설정”도 바뀐다(`alarmEnabled=false`는 유지).
2. **W-D7**: 웹 울림은 여전히 알람 기기 한도(3대)·적용 상태(G1)에 넣지 않는다. 대신 별도 한도(울림 브라우저 1개)가 생겼다.
3. **FR-004·3.2·7.1·7.2**: “5대” → 플랜 값(무료 3대). 기존 초과 계정은 유지·새 활성화만 거절(14.2).
4. ~~**`SESSION_REVOKED`는 사유가 기록된 철회에만 쓴다.**~~ **→ 14.11(S1-d5)로 대체**: 의도적인 철회는 모두 사유를 갖고 `SESSION_REVOKED`이며, 같은 설치의 새 로그인·만료만 `UNAUTHENTICATED`다. 아래는 당시 기록이다. **`SESSION_REVOKED`는 사유가 기록된 철회에만 쓴다.** 로그아웃·전체 로그아웃·기기 삭제·같은 설치 재로그인 등 다른 철회는 지금처럼 401 `UNAUTHENTICATED`다. 기존 클라이언트 동작을 바꾸지 않으려는 것이다(웹 `client.ts`는 `/sessions/reauth`의 401 중 `UNAUTHENTICATED`만 세션 종료로 본다).
5. **“가장 오래된” = 로그인 시각(세션 `created_at`) 순.** FREE(1개)에서는 순서가 의미 없고 다른 웹 세션이 모두 철회된다. 마지막 사용 시각 순(LRU)은 고르지 않았다(지시 문구 그대로).
6. **`/ring-plan` 403의 감사**: 403은 기존 규칙대로 `AUTHZ_DENIED` 감사 행을 남긴다. 웹은 등록되지 않은 상태에서 `/ring-plan`을 주기적으로 부르지 않아야 한다(403을 받으면 멈춤).
7. **→ 14.11(S1-d5)로 대체**(재적용에 가장 가까운 사유를 붙임). 당시 기록: **복구(PITR) 뒤 재적용**: 철회 사유는 저널에 없다. 복구 뒤 재적용된 웹 세션 철회는 사유 없이 `UNAUTHENTICATED`로 보일 수 있다(세션은 그대로 철회됨).
8. **네이티브 `/ring-plan`**: 게이트를 두지 않았다(shared/client에 메서드가 있으나 앱이 쓰지 않음, Desktop은 알람 기기로 셀 예정).

### 14.5 테스트

`S1dTest` 11개(전부 새로 작성, 동시성 2개는 리뷰 alt2 경미 반영):
- FREE 기기 3대째까지 201, 4번째 422(받지 않는 4번째는 로그인되고 켜기는 422).
- PAID에서 5대 → FREE로 낮추면 5대 유지(5/3), 받는 설치의 재로그인 유지, 새 기기 422, 3대 미만이 될 때까지 다시 켜기 422.
- FREE 새 웹 로그인 → 이전 세션의 다음 요청·`/ring-plan`·`PUT ringer`가 401 `SESSION_REVOKED`+사유, 등록 해제·행 퇴역·감사 1행, `replacedWebSessions=1`. 로그아웃은 사유 없는 `UNAUTHENTICATED` 그대로.
- 웹 세션 2개 표에서 3번째 로그인이 가장 오래된 세션만 철회.
- 세션 3·울림 1 표: 2번째 브라우저 `/ring-plan` 403, 켜기 422 + `activeRingers`(이름·마지막 접속), 다른 브라우저에서 끄고 바꾸기, 앱은 끄기만(켜기 403), 다른 브라우저 켜기 403, 휴대폰 행 422, 남의 행 404, 네이티브 `/ring-plan` 200.
- 전체 로그아웃·만료로 등록 해제(만료 행은 바로 안 셈, Housekeeping이 지움).
- PAID → 웹 3개·울림 3개, FREE로 낮춘 뒤 새 로그인이 3개를 철회.
- 그룹·멤버·알람 한도가 플랜에서 나오고 그룹 단위는 Owner 플랜을 따른다.
- 철회된 브라우저의 SSE가 사유와 함께 끝난다.
- 동시 웹 로그인 6개 뒤 살아 있는 웹 세션이 정확히 1개, 나머지 5개는 401 `SESSION_REVOKED`+사유, 철회 합계·감사 5.
- PAID 표(웹 세션 6·울림 2)에서 6개 브라우저가 동시에 울림을 켜면 정확히 2개만 200, 나머지는 422 `RINGER_LIMIT_EXCEEDED`(`activeRingers` 2개).

그 밖에: `AuthorizationMatrixTest`에 새 경로(익명·철회·외부인·앱·웹, 128 → 136 케이스), `DatabaseTest.v5UpgradesV4DataWithoutChangingRows`(V4 데이터 → V5, 빈 DB V1~V5), `AccountDeviceTest`의 동시 등록을 8개 중 3개 성공으로, `WebContractTest` 골든 7개 추가(`ApiError.ringerNotEnabled`·`ringerLimit`·`sessionRevoked`, `DeviceDto.ringer`, `DeviceList.ringer`, `WebSessionResponse.replaced`), `ApiContractTest.s1dAdditionsAreOptional`.
기존 테스트 조정: FREE 한도에 걸리는 시나리오는 의도를 유지하도록 표를 바꿨다(`DeliveryWorkerTest` 20명×5기기 예산 = 기기 5, `ReviewFixesTest.m3` 웹 3개 동시 = 웹 4). `/ring-plan`을 읽는 `S1cTest` 7개는 `ringingWeb()`(등록한 브라우저)로 바꿨다.

검증(순차, `larmu-heavy`, `--max-workers=2`, worktree `alarm-s1d`):
- `./gradlew :shared:jvmTest :server:test -PenableAndroid=false -PenableIos=false` 통과: server 169 tests(157 → 169), shared JVM 30, 실패 0.
- `./gradlew :shared:client:jvmTest -PenableAndroid=false -PenableIos=false` 통과.
- `pnpm -C web test:contract` 53 통과(위 `:server:test` 바로 뒤), `pnpm -C web test` 178 통과, `pnpm -C web build` 통과.
- Android·Desktop·운영 검증 없음.

### 14.6 Flyway V5 `V5__plans_web_ringers.sql`와 운영 적용 승인 요약

| 변경 | 기존 행 |
|---|---|
| `users.plan TEXT NOT NULL DEFAULT 'FREE' CHECK (plan IN ('FREE','PAID'))` | 모두 `FREE`(상수 기본값, 테이블 재작성 없음) |
| `devices.ringer_enabled_at TIMESTAMPTZ` + CHECK `devices_ringer_live_web`(NULL이거나 퇴역하지 않은 WEB 행) | 모두 NULL |
| `sessions.revoked_reason TEXT CHECK (IN ('REPLACED_BY_NEW_WEB_SESSION'))` + CHECK `sessions_reason_revoked`(사유는 철회된 행만) | 모두 NULL |

- 기존 행의 의미는 바뀌지 않는다. 3대를 넘는 계정의 기기도 그대로 받는다. 새 상한은 배포 뒤 새 활성화·새 웹 로그인부터 적용된다. 배포 직후 웹 세션이 여러 개인 계정은 다음 웹 로그인 때 가장 최근 것 하나만 남는다.
- 잠금: 세 테이블에 짧은 ACCESS EXCLUSIVE(열 추가 + CHECK 검증 스캔, 재작성 없음). 테이블이 작고 서버는 단일 컨테이너라 `lock_timeout`은 두지 않았다(11.5와 같은 이유).
- **배포 순서·영향**: 지금 웹 화면은 `/ring-plan`을 부르지 않는다(`web/src/api/plans.ts` `fetchRingPlan`은 아직 어느 화면에도 연결돼 있지 않다). 그래서 **웹 울림 UI(M5)는 등록 호출(`PUT /devices/{id}/ringer`)과 함께 출시한다**. 이 서버를 먼저 배포했을 때 실제로 생기는 영향은 **무료 계정의 웹 세션 1개 상한**뿐이다: 두 번째 브라우저로 로그인하면 첫 브라우저가 로그아웃되고, 그 탭은 다음 요청에서 401 `SESSION_REVOKED`를 받는다. 지금 웹은 이 코드를 따로 다루지 않으므로 일반 세션 만료처럼 보인다(14.7). 일시 호환 코드는 넣지 않는다.
- 되돌리기 (로컬에서 실행해 보지 않았다, 코드 확인만):
  1. **코드만**: 이전 이미지는 새 열을 읽거나 쓰지 않는다. `users`·`sessions` INSERT는 기본값·NULL로 통과한다. 다만 이전 코드는 로그아웃·웹 로그인 정리에서 `devices.revoked_at`만 바꾸므로, 울림 등록이 남은 웹 행이 있으면 CHECK `devices_ringer_live_web`에 걸려 실패한다. **서버를 멈춘 뒤, 이전 이미지를 띄우기 전에** 등록을 지운다:
     ```sql
     UPDATE devices SET ringer_enabled_at = NULL WHERE ringer_enabled_at IS NOT NULL;
     ```
     이전 코드가 도는 동안에는 한도가 예전처럼 동작한다(기기 5, 웹 세션 무제한). 다시 V5 코드로 올리면 그사이 늘어난 기기는 유지되고(새 활성화만 막힘), 웹 세션은 다음 로그인 때 줄어든다.
  2. **스키마까지**(서버를 멈춘 뒤 또는 이전 이미지로 바꾼 뒤):
     ```sql
     BEGIN;
     ALTER TABLE sessions DROP CONSTRAINT sessions_reason_revoked, DROP COLUMN revoked_reason;
     ALTER TABLE devices DROP CONSTRAINT devices_ringer_live_web, DROP COLUMN ringer_enabled_at;
     ALTER TABLE users DROP COLUMN plan;
     DELETE FROM flyway_schema_history WHERE version = '5';
     COMMIT;
     ```
  3. 권장 순서: 운영 DB 백업(끝난 뒤) → 웹 등록 반영과 함께 이미지 배포(자동 마이그레이션) → `/api/health/ready`, `flyway_schema_history` 5 확인.

### 14.7 남은 일

- **웹(M5) 필수 항목**:
  - “이 브라우저에서 울리기” 켜기·끄기는 `PUT /devices/{id}/ringer`로 한다(브라우저 로컬 설정은 알람별 끄기만 남는다). 울림 UI는 이 호출과 함께 출시한다(14.6).
  - `/ring-plan`이 403 `RINGER_NOT_ENABLED`면 울림을 멈추고 **`/ring-plan` 폴링도 멈춘다**(다시 켤 때까지 부르지 않는다). 다른 곳에서 꺼진 경우도 같다.
  - 422 `RINGER_LIMIT_EXCEEDED`면 `activeRingers`(이름·마지막 접속)로 “지금 울리는 브라우저 끄고 여기서 울리기” 대화상자를 띄운다(그 행 `PUT ringer {"enabled":false}` 뒤 다시 켜기).
  - 401 `SESSION_REVOKED`이고 `reason`이 `REPLACED_BY_NEW_WEB_SESSION`이면 **재로그인 대화상자 대신 사유를 안내한다**(“다른 브라우저에서 로그인해서 로그아웃됐어요”). 다시 로그인하면 **그 다른 브라우저가 로그아웃된다**는 문구를 함께 띄운다(무료는 웹 세션 1개). `client.ts`의 `/sessions/reauth` 판정은 지금 401 `UNAUTHENTICATED`만 세션 종료로 보므로 `SESSION_REVOKED`도 세션 종료로 넣는다. SSE `event: session-revoked`의 `reason`도 같은 안내로 처리한다.
  - 기기 화면 “n/5” → `alarmDeviceLimit`(n이 한도보다 클 수 있음), 웹 행 울림 표시·끄기. 문구 키는 `ui-contract`.
- **Android(M4)**: 기기 화면 한도 표시를 `alarmDeviceLimit`로, 웹 행 “울림 끄기”(`PUT ringer {"enabled":false}`, shared/client에 메서드 추가 필요).
- **문서(다른 에이전트)**: PRD FR-004, 3.1 기기 참여, 3.2 끝 문단(초기 상한), FR-030, 6.4(최대 플랜 5기기 예산), 6.5 Web 행, 7.1 User(`plan`)·Device/DeviceSession(울림 등록·철회 사유), 7.2 `POST /devices`·`POST /sessions/web`·`GET /ring-plan`·새 `PUT /devices/{id}/ringer`·오류(401 `SESSION_REVOKED`), 9.1 “동시6번째 등록”, 10·11(유료 값·결제 수단 미정), web-ringing-plan W-D6·W-D7, README(지금 worklog.md) 결정 기록, design/final “기기 5대” 화면.
- 유료 플랜 값·결제 수단은 미정이다. 정해지면 `PlanTable.PAID`만 바꾼다(기기 5 초과는 6.4 재검증).

### 14.8 S1-d2 후속: 교체된 웹 세션 알려 주기 (2026-10-24, 브랜치 `s1d2`, PRD 개정 8 리뷰 주요 2)

- 새 웹 로그인(B)이 이전 웹 세션을 철회하면 B가 **무엇이 꺼졌는지** 알 수 있게, `POST /sessions/web` 응답에 선택 필드 `replaced: List<ReplacedWebSessionDto>`를 추가했다. 기존 개수 필드 `replacedWebSessions`는 그대로 두고, 이름이 겹치지 않는 새 필드로 추가만 했다. 둘의 수는 같고, 철회한 세션이 없으면 둘 다 생략한다.
- `ReplacedWebSessionDto{deviceName?, lastSeenAt?, wasRinging}`: 철회된 **본인** 브라우저의 이름(G3 `devices.display_name`, 이름을 정하지 않았으면 생략), 마지막 접속(`devices.last_seen_at`, 5분 단위로 갱신), 울림 등록 여부만 담는다. 기기 ID·IP·User-Agent·다른 사용자 정보는 넣지 않는다. 값은 철회 전에(울림 등록이 지워지기 전에) 같은 트랜잭션에서 읽는다. 순서는 최근 로그인 먼저다.
- 웹 zod 스키마(`ReplacedWebSessionDto`, `WebSessionResponse.replaced`)와 골든 `WebSessionResponse.replaced`(이름 있는 교체 세션)를 갱신했다. 웹 화면 문구는 M5 몫이다(예: “Firefox · 회사(울리던 브라우저)가 로그아웃됐어요”, 이름이 없으면 “다른 브라우저”).
- 테스트: `S1dTest`에서 울리던 이름 있는 세션이 교체되면 `wasRinging=true`, 이름과 마지막 접속도 맞다. 울리지 않던 세션은 `wasRinging=false`·이름 생략, PAID에서 FREE로 바꾼 뒤 교체된 3개는 모두 `wasRinging=true`, 동시 로그인 6개에서 `replaced` 합계는 5다. `ApiContractTest`에서 이전 본문을 그대로 읽고 생략값은 직렬화하지 않는다.
- 검증(`larmu-heavy`, `--max-workers=2`): `:shared:jvmTest :server:test -PenableAndroid=false -PenableIos=false` 통과(server 169, shared JVM 30, 실패 0), 바로 뒤 `pnpm -C web test:contract` 57 통과, `pnpm -C web build` 통과. Flyway 변경 없음.

### 14.9 S1-d3 후속: 웹 로그인 때 브라우저 이름 받기 (2026-10-24, 브랜치 `s1d3`)

- `WebSessionRequest`에 선택 필드 `deviceName`(예: “Chrome · Windows”)을 추가만 했다. 서버는 앞뒤 공백을 지운 **문자열**이 G3 기기 이름 규칙에 맞으면 새 웹 기기 행의 `display_name`으로 저장한다. 맞지 않는 문자열은 **400 없이 버리고** 이름 없이 저장한다(로그인을 막지 않음). 필드가 없거나 `null`이면 이름이 없다. **문자열이 아닌 `deviceName`(숫자·불리언·객체·배열)은 400 `INVALID_REQUEST`**다(다른 잘못된 본문과 같은 strict 디코딩). `PATCH /devices/{id}`·`POST /devices`의 이름 검사(400 `INVALID_DEVICE_NAME`)도 같은 규칙 함수를 쓴다.
- **G3 이름 규칙(리뷰 alt2 반영으로 강화)**: 공백을 지운 뒤 1~40 코드 포인트(이모지 하나 = 1, PostgreSQL `char_length`와 같음). 다음 Unicode 일반 범주가 하나라도 있으면 거부한다: Cc(제어문자), **Cf**(U+202E·U+2066 같은 bidi 제어, U+200B·U+200D·U+FEFF 같은 폭 없는 문자), **Zl·Zp**(U+2028·U+2029), 짝 없는 서로게이트(Cs). 이름이 다른 화면에서 순서를 뒤집거나 숨거나 줄을 끊지 못하게 하려는 것이다. 그 결과 ZWJ(U+200D)로 이은 이모지(👩‍💻 등)와 태그 문자를 쓰는 지역 깃발은 이름으로 쓸 수 없다. 이 규칙은 앱·웹의 기기 이름 바꾸기(G3 `PATCH`)와 앱 로그인 이름에도 함께 적용된다. 그전에 저장된 이름은 그대로 둔다(다시 검사하지 않음).
- 그래서 기기 목록, 422의 `activeRingers`, 로그인 응답의 `replaced[].deviceName`이 이름을 갖는다. 이름을 보내지 않은 웹(지금 웹 `signIn`)은 전과 같다.
- **이전 행의 사용자 이름을 이어받지 않는다(결정).** 웹 행은 로그인 한 번이고, 서버는 새 로그인이 같은 브라우저인지 알 수 없다(설치 ID 같은 브라우저 식별자가 없고 쿠키를 지우면 새 행이다). 무료는 웹 세션이 1개라 다른 PC에서 로그인하면 이전 브라우저가 교체되는데, 이름을 이어받으면 새 PC가 “집 PC”로 보인다. 그러면 `replaced`·`activeRingers`로 “어느 브라우저가 꺼졌나”를 알리려던 목적과 반대가 된다. 사용자가 G3로 바꾼 이름은 그 행에 남고, 교체될 때 `replaced[].deviceName`으로 새 브라우저에 알려진다. 같은 브라우저에서 이름을 이어 쓰려면 웹이 바꾼 이름을 브라우저 로컬에 두었다가 다음 로그인의 `deviceName`으로 보내면 된다(M5 선택, 서버가 행끼리 연결하지 않음).
- **배포 순서**: 웹이 `deviceName`을 보내는 변경은 **이 서버를 배포한 뒤에** 출시한다. 이전 서버는 요청을 strict로 읽어 모르는 키 `deviceName`에 400을 주므로 웹 로그인이 막힌다. 같은 이유로 서버를 이 커밋 이전으로 되돌릴 때는 **웹도 함께 되돌린다**(또는 웹이 이름을 보내지 않게 먼저 내린다).
- 웹 zod 스키마는 응답만 다루므로 바뀐 것이 없다. 골든은 첫 웹 로그인이 이름을 보내도록 바꿨다(`WebSessionResponse.replaced`의 `deviceName`이 로그인 이름, `ApiError.ringerLimit`의 `activeRingers` 이름 `Chrome · Windows`). 웹 `client.ts` `signIn`이 이름을 보내는 것은 M5 몫이다.
- 테스트:
  - `S1dTest.webSignInNamesTheBrowserRow`: 공백을 지운 이름이 저장되고, 422 `activeRingers`에 그 이름이 나온다. G3로 바꾼 이름이 교체 때 `replaced`로 전달되고 새 행은 이름을 이어받지 않는다. 빈 문자열·공백만·41자·제어문자는 201에 이름 없음이고, 40자는 저장된다.
  - `S1dTest.deviceNamesRefuseInvisibleAndBidiCharacters`(리뷰 반영): U+202E·U+2066·U+200B·U+200D·U+2028·U+2029·U+FEFF·짝 없는 서로게이트(앞·뒤)·BEL은 `PATCH` 400 `INVALID_DEVICE_NAME`이고 로그인에서는 버려진다. 이모지 40개는 저장되고 41개는 버려진다(`PATCH`는 400). `"deviceName": null`은 이름 없음, 숫자·불리언·객체·배열은 400 `INVALID_REQUEST`다.
  - `ApiContractTest`: 토큰만 있는 이전 요청 본문도 strict로 그대로 읽힌다.
- 검증(`larmu-heavy`, `--max-workers=2`): `:shared:jvmTest :server:test -PenableAndroid=false -PenableIos=false` 통과(server 171, shared JVM 30, 실패 0), 바로 뒤 `pnpm -C web test:contract` 57 통과. Flyway 변경 없음.

### 14.10 S1-d4 후속: 재로그인의 `alarmEnabled` 선택 필드 (2026-10-25, 브랜치 `s1d4`, I1 리뷰)

- 문제: `POST /devices`(설치 로그인)는 `alarmEnabled`가 필수였다. 다른 기기나 웹이 이 기기의 받기를 꺼도 앱이 그 사실을 모르는 채 세션을 갱신하면서 `true`를 보내면 받기가 다시 켜졌다.
- 변경: `DeviceRegistration.alarmEnabled`를 `Boolean` 필수에서 `Boolean? = null` 선택으로 바꿨다(필드 추가가 아니라 필수 → 선택. 타입·이름·의미는 같다).
  - `true`/`false`: 지금처럼 그 값으로 정한다.
  - **생략(또는 `null`)**: 기존 행의 값을 그대로 둔다. 다른 곳에서 끈 받기는 꺼진 채 남는다.
  - **새 설치, 또는 삭제(철회)된 설치가 생략으로 다시 로그인**: 받지 않음(`false`)으로 시작한다. PRD 3.1 “새 알람 지원 기기는 ‘알람 받을 기기’ 확인 후 활성화”를 따르는 기본값이다. 삭제된 행은 CHECK상 이미 `alarm_enabled=false`라 “기존 값 유지”와 결과가 같다.
  - **한도(422 `DEVICE_LIMIT_EXCEEDED`)는 켜는 경우에만 본다**: 결과가 받기이고 직전에 받지 않던 경우만이다. 생략은 켜지 않으므로 한도에 걸리지 않는다. 한도보다 많은 기기를 이미 받고 있는 계정(14.2)에서도 받는 기기는 생략으로 갱신해 그대로 받는다.
- 계약 호환:
  - 이전 클라이언트는 이 값을 늘 보내므로 동작이 같다. 서버 strict 디코딩은 필드가 없는 본문도 받는다.
  - 생략하는 클라이언트는 `null`을 그대로 두면 키가 빠진다(`explicitNulls = false`).
  - Kotlin 소스 호환: 위치 인자 `true`와 이름 인자 `alarmEnabled = …`(Android `AccountService`, shared/client 테스트)는 그대로 컴파일된다. `req.alarmEnabled`를 `Boolean`으로 읽는 곳은 서버뿐이며 고쳤다.
  - 웹은 `POST /devices`를 쓰지 않는다. 응답 스키마(`DeviceDto.alarmEnabled` 필수)도 그대로라 `schemas.ts`와 골든은 바뀌지 않는다.
- **배포 순서**: 값을 생략하는 앱은 **이 서버를 배포한 뒤에** 출시한다. 이전 서버는 필수 필드가 빠진 본문에 400을 준다. 서버를 되돌릴 때는 앱도 함께 되돌리거나, 앱이 값을 보내게 한 뒤 되돌린다.
- 테스트:
  - `AccountDeviceTest.reloginWithoutAlarmEnabledKeepsTheStoredReceiving`: 새 설치가 생략하면 꺼짐, 켠 뒤 생략하면 유지, 다른 기기가 끈 뒤 생략하면 꺼진 채 유지, 명시값은 양쪽 모두 적용, 삭제된 설치가 생략으로 돌아오면 꺼짐.
  - `AccountDeviceTest.onlySwitchingOnCountsAgainstTheDeviceLimit`: 3대가 받는 상태에서 4번째는 생략으로 로그인·갱신되고 받지 않으며 켜기만 422다. PAID → FREE로 한도가 낮아져도 받는 기기는 생략 갱신으로 유지된다(4/3). 5번째 생략은 201이다.
  - `ApiContractTest.deviceRegistrationAlarmEnabledIsOptional`: 값이 있는 본문과 없는 본문 모두 strict로 읽히고, `null`은 키 없이 직렬화된다.
- 검증(`larmu-heavy`, `--max-workers=2`): `:shared:jvmTest :server:test -PenableAndroid=false -PenableIos=false` 통과(server 177, shared JVM 32, 실패 0), 바로 뒤 `pnpm -C web test:contract` 57 통과, `:shared:client:jvmTest` 통과. Flyway 변경 없음.
- Android(M4) 몫: 세션 갱신(I1 renewal)에서 받기를 바꾸려는 뜻이 없으면 `alarmEnabled`를 생략한다. 응답의 `device.alarmEnabled`가 서버의 현재 값이다.

### 14.11 S1-d5 후속: FCM을 FID로 보내기 · 의도적으로 끝낸 세션의 사유 (2026-10-25, 브랜치 `s1d5`, I2 리뷰)

**1. FCM 대상 지정 (FID)**
- 배경: Android I2(`e8af81f`)는 FCM에 Firebase installation ID(FID)로 등록하고 그 FID를 기기 행의 `pushToken`에 올린다. 서버는 지금까지 `Message.setToken`(등록 토큰 대상)으로 보냈다.
- 확인한 것:
  - firebase-admin **9.10.0**이 `Message.fid`/`setFid()`(`MulticastMessage`는 `addFid`·`addAllFids`)를 추가했고, `token`/`setToken`을 deprecated로 바꿨다. 우리가 쓰는 **9.11.0** jar에도 `setFid`가 있고 `setToken`은 `@Deprecated`다(`javap`로 확인). **Admin SDK 버전 변경은 필요 없다.**
  - Firebase Admin SDK 전송 문서: FID 대상이 “Recommended”, 등록 토큰은 “Deprecated”다. “During the migration period, the `token` field also accepts FIDs.” 즉 지금까지 FID를 `token`으로 보낸 것도 마이그레이션 기간에는 동작했다. 기간의 끝 날짜는 문서에 없다.
- 변경(`push/Push.kt`): 주소가 FID 모양이면 `setFid`, 아니면 `setToken`(deprecated)으로 보낸다(`fcmMessage`, `FcmAddress.isFid`).
  - FID 모양: 정확히 22자의 URL-safe base64이고 첫 글자가 c~f다(FID 헤더 비트 0111; Firebase JS SDK installations `VALID_FID_PATTERN = /^[cdef][\w-]{21}$/`).
  - FCM 등록 토큰은 훨씬 길고(보통 150자 이상) `:`를 담고 있어 이 모양과 겹치지 않는다.
- 섞임 판단: I2 이전 빌드(M3·M4 개발판)가 올린 **등록 토큰이 기존 기기 행에 남아 있을 수 있다**. 그 설치가 I2 이상으로 업데이트되면 FID를 한 번 올려 같은 행의 주소를 바꾼다(`PATCH /devices/{id}` `pushToken`). 그 전까지는 등록 토큰으로 보낸다. FCM이 그 토큰을 죽었다고 하면(`UNREGISTERED` 등) 지금처럼 주소를 지운다. 클라이언트에 종류를 따로 보내게 하지 않은 것은 모양으로 확실히 구분되고 Android 변경이 필요 없어서다. FCM이 `token` 필드를 없애면 이 폴백을 지운다(그때 남은 등록 토큰 행은 앱 업데이트 전까지 푸시를 받지 못하고 SSE·REST 복구만 남는다).
- 실제 FCM 전송은 로컬에서 하지 않았다(운영 Firebase 모드 금지·실기기 필요). 테스트는 만든 메시지의 대상 필드만 확인한다. FID 주소로 실제 기기에 도착하는지는 **실기기 검증 항목**이다.

**2. 의도적으로 끝낸 세션의 사유 (네이티브·웹 공통)**
- 문제: 네이티브 세션은 철회돼도 401 `UNAUTHENTICATED`만 받았다. 원격 로그아웃 푸시(SESSION_REVOKED)를 놓친 기기가 이 401을 만나면 화면 없는 갱신(I1 renewal, `POST /devices`)이 철회된 기기를 다시 등록한다.
- 변경: 명시적으로 끝낸 세션은 모두 사유를 남긴다(`sessions.revoked_reason`). 그 세션의 다음 요청은 **401 `SESSION_REVOKED` + `reason`**이다. 웹 S1-d 계약과 같은 모양이고, SSE `event: session-revoked`의 `reason`과 SESSION_REVOKED 푸시 payload의 새 선택 필드 `reason`도 같다.

| 동작 | `reason` |
|---|---|
| `POST /sessions/revoke` CURRENT(이 기기·브라우저 로그아웃) | `SIGNED_OUT` |
| `POST /sessions/revoke` ALL — 요청한 세션 / 그 밖의 모든 세션(앱·웹) | `SIGNED_OUT` / `REMOTE_SIGN_OUT` |
| `DELETE /devices/{id}`(다른 기기에서 또는 스스로) | `DEVICE_REMOVED` |
| `POST /account/deletion`(모든 세션) | `ACCOUNT_DELETED` |
| 새 웹 로그인이 플랜 상한을 넘김(S1-d) | `REPLACED_BY_NEW_WEB_SESSION` |
| **같은 설치의 새 로그인**(`POST /devices` 갱신)이 이전 세션을 대체, 만료, 모르는 토큰 | 사유 없음 → 401 `UNAUTHENTICATED`(갱신 가능) |

- 같은 설치의 새 로그인에 사유를 주지 않는 이유: 그 이전 토큰을 들고 있는 것은 방금 갱신한 그 앱이다. `SESSION_REVOKED`를 주면 앱이 계정을 끝내 버린다.
- 정보 노출: 사유는 **제시한 그 토큰, 그 경로(Bearer/쿠키)의 세션 행**에서만 읽는다(`token_hash`·`kind` 일치). 다른 세션·계정의 존재는 드러나지 않는다. 토큰이 없거나 다른 경로로 보내면 `UNAUTHENTICATED`다. `REMOTE_SIGN_OUT`이 알려 주는 것은 같은 계정의 다른 세션이 “모두 로그아웃”을 했다는 사실뿐이다.
- shared protocol(추가만):
  - `SessionRevokeReason`에 `SIGNED_OUT`·`REMOTE_SIGN_OUT`·`DEVICE_REMOVED`·`ACCOUNT_DELETED`를 추가했다.
  - `SessionRevoked` payload에 `reason?`을 추가했다.
  - `ApiStatus.SESSION_REVOKED`와 `ApiStatus.revokedSession(status, code)`를 추가했다: 401이면서 `SESSION_REVOKED`이면 조용히 갱신하지 않는다.
  - `ApiStatus.of(401)`은 그대로 `REAUTH`라 outbox 판정·웹 골든 `ApiStatus.json`은 바뀌지 않는다. `ApiError` 모양도 같아서 웹 `schemas.ts`와 골든은 그대로이고 `test:contract` 57이 통과한다.
- 웹 영향: 로그아웃·모두 로그아웃·기기 삭제·계정 삭제 뒤 웹 세션도 `UNAUTHENTICATED` 대신 `SESSION_REVOKED`+사유를 받는다. 웹 `client.ts`는 이미 `SESSION_REVOKED`를 세션 종료로 보고, `isReplaced`는 `REPLACED_BY_NEW_WEB_SESSION`만 특별히 다룬다. 그래서 동작은 전과 같다(일반 세션 종료). 웹도 이 사유들에서 조용히 다시 로그인하지 않게 할지는 M5가 판단한다.
- 복구(PITR) 재적용: 저널에는 사유가 없다. 재적용한 철회에는 가장 가까운 사유를 붙여 복원된 세션도 조용히 갱신되지 않게 했다: `DEVICE_REVOKED` → `DEVICE_REMOVED`, `SESSION_REVOKED` → `SIGNED_OUT`, `ACCOUNT_SESSIONS_REVOKED` → `REMOTE_SIGN_OUT`, `ACCOUNT_DELETED` → `ACCOUNT_DELETED`. “모두 로그아웃”의 기기별 항목이 먼저 적용되므로 그 기기들은 `SIGNED_OUT`이 된다(근사). 계정 삭제는 그 앞의 `DEVICE_REVOKED` 항목이 먼저 적용되므로, `ACCOUNT_DELETED` 분기가 그 계정의 모든 세션 사유를 `ACCOUNT_DELETED`로 덮어쓴다(리뷰 L1). 14.4의 4·7번은 이것으로 바뀐다.
- **Flyway V6 `V6__session_revoke_reasons.sql`**: `sessions.revoked_reason` CHECK를 다시 만들어 허용 값만 늘린다. 기존 행(NULL, `REPLACED_BY_NEW_WEB_SESSION`)은 그대로 통과한다. `sessions`에 짧은 ACCESS EXCLUSIVE(검증 스캔)가 걸린다. 운영 적용은 사용자 승인 대상이고 로컬 Testcontainers DB에만 적용했다.
  - 되돌리기(코드만): V5 이미지는 새 값을 쓰지 않고, 이미 저장된 새 사유는 그 코드에서도 `SESSION_REVOKED`+사유로 읽힌다. 스키마 변경 없이 내려도 된다.
  - 되돌리기(스키마까지, 서버를 멈춘 뒤):
    ```sql
    BEGIN;
    UPDATE sessions SET revoked_reason = NULL WHERE revoked_reason <> 'REPLACED_BY_NEW_WEB_SESSION';
    ALTER TABLE sessions DROP CONSTRAINT sessions_revoked_reason_check;
    ALTER TABLE sessions ADD CONSTRAINT sessions_revoked_reason_check CHECK (revoked_reason IN ('REPLACED_BY_NEW_WEB_SESSION'));
    DELETE FROM flyway_schema_history WHERE version = '6';
    COMMIT;
    ```

**테스트·검증**
- `S1d5Test` 3개:
  - FID와 등록 토큰의 구분(헤더 c~f·22자·URL-safe·`:` 토큰)과 만든 메시지의 `fid`/`token`.
  - 네이티브 기기 삭제 → `DEVICE_REMOVED`(다음 요청과 푸시 payload), 같은 설치 갱신 → 갱신 가능한 `UNAUTHENTICATED`, CURRENT 로그아웃 → `SIGNED_OUT`, ALL → 요청한 기기 `SIGNED_OUT`·다른 기기와 브라우저 `REMOTE_SIGN_OUT`(푸시 포함), 다른 경로·모르는 토큰·만료 → `UNAUTHENTICATED`.
  - 계정 삭제 → 모든 기기 `ACCOUNT_DELETED`(푸시 포함).
- `DatabaseTest.v6WidensRevokeReasonsAndKeepsRows`(V5 데이터 → V6).
- `RightsTest` 복구 재적용 → `SESSION_REVOKED`.
- `ApiStatusTest.aRevokedSessionIsTheOne401NotToRenew`, `ApiContractTest.sessionRevokedPushReasonIsOptional`.
- 기존 `S1dTest`의 로그아웃 기대값을 `SIGNED_OUT`으로, 마이그레이션 버전 목록을 V6로 바꿨다.
- 검증(`larmu-heavy`, `--max-workers=2`): `:shared:jvmTest :server:test -PenableAndroid=false -PenableIos=false` 통과(server 181, shared JVM 34, 실패 0), 바로 뒤 `pnpm -C web test:contract` 57 통과, `:shared:client:jvmTest`(플래그 없음) 23 통과.

**리뷰 alt2 후속 (같은 브랜치)**
- **M1 shared/client**: `LarmuApi`가 `RIGHTS_REAUTH`만 빼고 모든 401을 갱신하던 것을 고쳤다. 401 `SESSION_REVOKED`면(사유 유무와 상관없이, `ApiStatus.revokedSession`) **갱신하지 않고 다시 보내지 않는다**. 앱에는 두 경로로 알린다:
  - 새 `SessionAuth.sessionRevoked(rejected, reason)`: 기본 구현은 아무것도 하지 않으므로 기존 구현(Android `AccountService`)은 그대로 컴파일된다.
  - 그 요청의 결과 `ApiResult.Failure`: `kind` REAUTH, `code` `SESSION_REVOKED`, 새 `revokedSession`·`revokeReason`. 원시 `Exchange`에도 같은 두 속성이 있다.
  - 그 밖의 401(`UNAUTHENTICATED` 등)은 지금처럼 한 번 갱신하고 같은 키로 다시 보낸다.
- **L1**: 위 “복구(PITR) 재적용”의 계정 삭제 덮어쓰기.
- **N1**: 서버 코드 문자열 대신 `ApiStatus.SESSION_REVOKED`, `Rights.kt` import 정렬.
- **로그아웃 뒤 FCM 주소(I2 리뷰 추가 확인)**: 결론은 “다음 계정에게 A의 내용이 가지 않는다”이다.
  - 전송 시점 재검사(`DeliveryWorker.prepare`)가 SESSION_REVOKED가 아닌 메시지를 모두 막는다. 세션이 끝난 기기 행에 대해서는 epoch가 다르면 `SESSION_STALE`, 살아 있는 세션이 없으면 `NO_ACTIVE_SESSION`, 삭제된 행이면 `NOT_ROUTABLE`, 탈퇴 중이면 `ACCOUNT_INACTIVE`로 버린다.
  - 주소를 비우는 시점:
    - 스스로 로그아웃했거나 “모두 로그아웃”을 요청한 기기: 그 자리에서 비운다.
    - 다른 기기에서 끊긴 경우(모두 로그아웃·기기 삭제·계정 삭제): 그 SESSION_REVOKED를 보낸 뒤 비운다.
    - 삭제된 행: Housekeeping이 1일 뒤에 비운다.
    - 같은 설치의 다음 계정(B)이 같은 FID를 올릴 때: 같은 주소는 한 행만 가지므로 이전 행에서 빠진다(`assignPushToken`).
  - 남은 틈 하나를 고쳤다: SESSION_REVOKED 전달이 재시도 소진·만료·`tokenInvalid`가 아닌 종결로 끝나면 주소가 “모두 로그아웃”된 행(삭제되지 않은 행)에 남아 있었다. 그 주소로 갈 메시지는 위 재검사로 막혀 있었지만, 이제는 포기해도 보낸 것과 똑같이 비운다(`Worker.process`). A의 SESSION_REVOKED가 B 로그인 뒤에 도착하면 앱이 `TARGET_MISMATCH`로 버리는 것은 그대로다(의도된 동작).
- **M2(재확인)**: 철회 푸시 뒤 주소를 지우는 세 경로(보냄·포기·Terminal)가 기기 ID만 보고 지워서, 같은 설치가 다시 로그인해 올린 새 주소까지 지울 수 있었다. 앱은 계정·기기·주소마다 한 번만 올리므로 그러면 다음 로그인까지 푸시가 끊긴다. 고친 내용:
  - prepare 때 읽은 `push_token_hash`와 세션 epoch를 `Prepared.Send`에 담고, `WHERE id = ? AND push_token_hash = ? AND session_epoch = ?`로 그때와 같을 때만 지운다.
  - `tokenInvalid` 경로는 주소만 같으면 지운다(죽은 주소는 세션과 무관).
  - 철회 뒤 그 설치가 이미 다시 로그인했으면(행에 살아 있는 세션이 있으면) 처음부터 지울 대상으로 보지 않는다. 같은 주소를 다시 올린 경우도 지켜진다.
  - 테스트 `aReloginKeepsItsAddressWhatTheOldRevocationPushComesTo`: Terminal·재시도 소진·보냄 × 새 주소·같은 주소 모두 주소가 유지된다. 대조군(다시 로그인하지 않음)은 주소가 비워진다. 수정 전 코드에서는 실패하는 것을 확인했다.
  - 검증: 서버 플래그 `:shared:jvmTest :server:test` 통과(server 185, shared JVM 34, 실패 0), 바로 뒤 `pnpm -C web test:contract` 57 통과.
- 테스트(추가):
  - `S1d5Test.aReappliedAccountDeletionSaysAccountDeleted`: 복구 시뮬레이션 뒤 재적용하면 두 기기 모두 `ACCOUNT_DELETED`다.
  - `anEndedSessionsAddressCarriesOnlyItsSessionRevoked`: 모두 로그아웃 뒤 그 기기 주소로 시도된 것은 SESSION_REVOKED뿐이다. 그 밖의 메시지는 `SESSION_STALE`/`NO_ACTIVE_SESSION`으로 버려지고, 요청한 기기 주소는 바로 비워지며, 전달 포기 뒤에는 주소가 비워진다.
  - `theNextAccountOnTheInstallationTakesTheAddress`: 기기 삭제 뒤 같은 설치의 B가 같은 주소를 올리면 A의 행에서 빠지고, A의 SESSION_REVOKED는 그 주소로 시도되지 않는다.
  - shared/client `LarmuApiTest.aRevokedSessionIsNeverRenewed`: 사유 2종과 사유 없음 모두 갱신 0회·요청 1회·훅 1회다. `UNAUTHENTICATED`는 지금처럼 갱신된다.
- 검증(`larmu-heavy`, `--max-workers=2`, 순차): 서버 플래그 `:shared:jvmTest :server:test` 통과(server 184, shared JVM 34, 실패 0), 바로 뒤 `pnpm -C web test:contract` 57 통과, `:shared:client:jvmTest` 24 통과, `:androidApp:compileDebugKotlin` 통과(`SessionAuth` 기본 메서드 추가의 호출부 영향 확인).

**Android(M4) 몫**
- `SessionAuth.sessionRevoked(rejected, reason)`를 구현한다. `rejected`가 지금 세션일 때만 이 기기의 계정을 끝내고 `reason`별로 안내한다. 지금 세션이 이미 다른 세션이면 무시한다.
- 401을 받으면 `ApiStatus.revokedSession(status, code)`로 가른다. `SESSION_REVOKED`면 화면 없는 갱신을 하지 않고, 이 기기의 계정을 끝낸 뒤 `reason`별로 안내한다(`DEVICE_REMOVED`·`REMOTE_SIGN_OUT`·`ACCOUNT_DELETED`·`SIGNED_OUT`, 모르는 사유는 일반 안내). `UNAUTHENTICATED`만 지금처럼 갱신한다.
- SESSION_REVOKED 푸시 payload의 `reason`을 같은 안내에 쓸 수 있다(없으면 일반 안내).
- FID 쪽은 바꿀 것이 없다(지금처럼 FID를 `pushToken`으로 올린다).

### 14.12 S1-d6: 서버 복원 뒤의 sync cursor — 새 sync 세대 (2026-10-28, 브랜치 `s1d6`)

**문제**: Android I3-4는 storage `sync_reached`(cursor가 닿은 최댓값)보다 작은 스냅숏 cursor를 보고 서버 복원을 안다(`0bb46d5`). 그런데 서버는 복원 뒤 사용자 `event_seq`를 복원 시점 값부터 이어 쓴다. 그래서 그 위치를 이미 지난 cursor를 가진 기기는 410 없이 빈 페이지만 받는다. 스냅숏을 다시 받지 않으니 복원도 모르고, 복원 뒤 cursor 사이 구간의 새 이벤트를 놓친다(`S1d6Test`가 이 상태를 먼저 재현한다). 반대로 `event_seq`를 크게 올리기만 하면 410은 받지만 cursor 크기 비교로는 복원을 알 수 없다.

**확인한 현재 동작**:
- `reapply-revocations`(PRD 6.7 복구 런북 5번)는 철회 원장만 재적용하고 cursor·로그 바닥은 그대로 둔다.
- deploy-plan 4.5(스키마 되돌리기)는 데이터를 되돌리지 않아 cursor에 영향이 없다.
- 일일 dump를 운영 DB로 복원하는 절차는 런북에 따로 없었다.
- 410은 지금까지 “로그 바닥(30일 보존) 아래”일 때만 났다.

**비교**

| 방법 | 기존 cursor 410 | 복원을 아는 방법 | 비용 |
|---|---|---|---|
| A. **sync 세대를 cursor 상위 비트에**(권장, 구현) | 복원 단계가 모든 사용자의 `event_seq`·`event_floor`를 새 세대 시작값(`세대 << 40`)으로 올린다. 그 전의 모든 cursor는 바닥 아래가 되어 410이다 | `generation(스냅숏 cursor) > generation(닿은 cursor)`(shared `SyncCursor.serverRestored`). 410에도 사유 `SERVER_RESTORED`가 붙는다 | 계약은 추가만(상수·도우미, 오류 사유). cursor는 그대로 10진 64비트, Flyway 없음, 런북 단계는 기존 `reapply-revocations` 안 |
| B. cursor에 세대 문자열(`<세대>:<seq>`) | 410 | 세대 비교 | cursor 형식 변경(웹·Android·SSE `Last-Event-ID` 파서 모두), 기존 계약 변경이라 기각 |
| C. 클라이언트가 `?generation=`을 보내고 응답에 세대 필드 | 보내는 클라이언트만 410 | 필드 비교 | 옛 클라이언트·웹은 보호되지 않는다. A가 이것을 포함한다 |
| D. 런북이 모든 세션 철회 | 401 → 재로그인 | 알 수 없음 | 앱은 cursor를 계정에 두므로 재로그인 뒤에도 같은 cursor로 빈 페이지를 받는다(문제 그대로). s1d5 이후로는 `SESSION_REVOKED`면 계정이 끝나서 모든 사용자가 다시 로그인해야 한다. 기각(필요하면 A와 함께 쓰는 선택 단계로 런북에 남김) |
| E. `event_seq`만 크게 올림 | 410 | 알 수 없음(cursor가 커짐) | 문제의 반대편 — 기각 |

**구현(A)**:
- shared `SyncCursor`(protocol, 추가만):
  - cursor의 상위 비트(`GENERATION_SHIFT = 40`)가 세대이고, 아래 40비트가 세대 안 위치다. `generation(cursor)`, `base(generation)`, `MAX_GENERATION`.
  - `serverRestored(reached, snapshotCursor)`는 세대가 높아졌거나 cursor가 뒤로 갔으면 참이다(세대를 시작하지 않은 복원도 잡는다).
  - 410 사유 상수 `SERVER_RESTORED`.
  - 복원 전 서버는 모두 세대 0이고 지금 운영 값도 그대로라 데이터 이전은 없다. 사용자당 2^40개 이벤트, 세대는 약 838만 개까지다.
- 서버:
  - `requireReplayable(cursor, floor)`: `/sync`와 SSE `/events`가 쓴다. 바닥 아래면 410 `FULL_SYNC_REQUIRED`이고, cursor 세대가 바닥 세대보다 낮을 때만 `reason: SERVER_RESTORED`를 붙인다(30일 보존 바닥의 410은 사유 없음).
  - `startSyncGeneration`: 새 세대 = max(DB의 최대 세대, 원장 디렉터리 `sync-generation` 파일의 값) + 1. `UPDATE users SET event_seq = GREATEST(event_seq, base), event_floor = GREATEST(event_floor, base)`.
  - 파일은 같은 트랜잭션이 커밋되기 전에 임시 파일·fsync·원자 rename으로 쓴다. 커밋이 실패해도 다음 실행이 한 세대 더 올리므로 같은 세대를 다시 쓰지 않는다.
  - ~~`reapply-revocations`가 철회 재적용 뒤 이것을 호출한다~~ → **S1-d7에서 별도 명령 `start-sync-generation <journal-dir> --after-restore`로 분리**(아래 S1-d7). 런북은 5번 `reapply-revocations` → 6번 `start-sync-generation --after-restore`(복원 직후 1회)다.
- 스냅숏 `cursor`, `/ring-plan` `cursor`, 페이지 `nextCursor`는 그대로 사용자 `event_seq`라서 새 세대 값이 나간다. 새로 만든 사용자는 세대 0에서 시작하는데, 그 사용자에게는 이전 cursor가 없어 문제가 없다.
- 런북: deploy/README “M3 복구 런북” 5·6번(S1-d7 순서). **일일 dump를 운영 DB로 되돌리는 복원도 같은 단계가 필요하다**는 것도 “일일 백업·복원”에 적었다.

**웹 영향**: 바꿀 것이 없다.
- 웹은 `/ring-plan` cursor로 SSE를 연다. 복원 뒤 옛 cursor의 SSE는 410이라 `EventSource`가 닫히고(`onClosed`), 스케줄러가 `/ring-plan`을 다시 읽어 새 cursor로 다시 연다(`ringing/scheduler.ts`).
- cursor는 10진 문자열 그대로(최대 19자리, `schemas.ts` `decimal`)이고 `ApiError.reason`도 이미 있다. 그래서 `schemas.ts`와 골든은 바뀌지 않는다(`test:contract` 57 통과).
- 웹의 보조 울림 원장(이 브라우저만의 해제·스누즈)은 회차 기준이라 복원과 무관하다.

**테스트·검증**:
- `S1d6Test` 3개:
  - 복원 시점을 지난 cursor가 세대 시작 전에는 빈 페이지를 받는 것을 먼저 재현한다. 세대 시작 뒤에는 그 cursor, 복원 시점 cursor, 0, SSE가 모두 410 `SERVER_RESTORED`를 받는다. 스냅숏 cursor는 `base(1)`이고 `serverRestored`가 참이다. 복원 뒤 이벤트는 새 cursor로 받고 `/ring-plan` cursor도 새 세대다.
  - 이전 복원보다 앞 시점으로 다시 복원해도 파일 덕분에 세대 2가 되고, 세대 1 cursor는 410이다. 두 번 돌리면 세대 3이다.
  - 30일 보존 바닥의 410은 사유가 없다.
- `MaintenanceCommandTest`(S1-d7 기준): `reapply-revocations`는 두 번 돌려도 세대를 올리지 않는다. `start-sync-generation`은 플래그 없이는 거부한다(설명 출력, 파일·DB 그대로). 플래그가 있으면 1, 다시 2이고, 플래그 위치는 상관없다.
- `ApiContractTest.syncCursorGenerations`: 세대 계산, 범위, `serverRestored` 진리표, 와이어는 10진 19자리 이내.
- 검증(`larmu-heavy`, `--max-workers=2`, 순차): 서버 플래그 `:shared:jvmTest :server:test` 통과(server 190, shared JVM 35, 실패 0), 바로 뒤 `pnpm -C web test:contract` 57 통과, `:shared:client:jvmTest` 25 통과. Flyway 변경 없음(V7 불필요). 운영 조작 없음.

**Android(I3-4) 몫**:
- 복원 판정을 `snapshot.cursor < sync_reached`에서 `SyncCursor.serverRestored(sync_reached, snapshot.cursor)`로 바꾼다. **이 서버가 배포된 뒤에는 기존 비교만으로는 복원을 알 수 없다**(새 세대 cursor는 더 크다). 도우미는 세대를 시작하지 않은 복원(cursor가 뒤로 감)도 함께 잡는다.
- `/sync` 410의 `reason == SERVER_RESTORED`는 “다음 스냅숏을 복원으로 받아라”는 신호로 쓸 수 있다. 판정은 스냅숏 cursor로 하면 되므로 보조 신호다. 사유 없는 410은 지금처럼 일반 스냅숏이다.
- `sync_reached`는 지금처럼 cursor가 닿은 최댓값을 저장한다(세대가 상위 비트라 최댓값 비교가 그대로 맞다).

**S1-d7: 명령 분리와 확인 플래그 (2026-10-28, 브랜치 `s1d7`, s1d6 리뷰 남은 이슈)**
- `reapply-revocations`는 원래대로 **멱등 철회 재적용만** 한다. 다시 돌려도 바뀌는 것이 없고 sync 세대도 건드리지 않는다.
- 세대 올리기는 별도 명령 `start-sync-generation <journal-dir> --after-restore`다(런북 6번, 5번 다음, 복원 직후 1회, 서비스 정지 상태).
  - `--after-restore`가 없으면 `IllegalArgumentException`으로 거부한다(종료 코드 1). 메시지에 하는 일·위험(모든 기기 410 `SERVER_RESTORED`, 다음 스냅숏을 복원으로 처리, 대기 중 동의 켜기 등이 사라질 수 있음)·실행 시점을 적는다. 실행할 때도 같은 설명을 로그에 남긴다.
  - 스키마는 옮기지 않는다(`migrate = false`, 5번이 이미 옮김). 원장 디렉터리는 파일을 쓰므로 쓰기 가능해야 한다. 로컬 리허설 스크립트 `pitr-rehearsal.sh`가 원장을 읽기 전용으로 마운트하던 것은 5번에만 남기고, 6번은 쓰기 가능으로 더했다.
  - 이 스크립트는 고친 뒤 실행하지 않았다(`bash -n`만). s1d6이 합쳐 놓은 동작이었다면 읽기 전용 마운트 때문에 리허설이 실패했을 것이다.
- 하지 않은 것(남은 이슈): DB 지문(시스템 식별자·타임라인·DB OID)을 세대 파일에 저장해, 복원이 없었으면 플래그가 있어도 거부하는 자동 확인.
- 검증: 서버 플래그 `:shared:jvmTest :server:test` 통과(server 191, shared JVM 35, 실패 0), 바로 뒤 `pnpm -C web test:contract` 57 통과. 운영 조작 없음. s1d6과 함께 배포할 예정이다.

**S1-d7 리뷰 낮음 반영 (2026-10-29)**:
- `start-sync-generation`은 위치 인자가 원장 디렉터리 정확히 1개이고 플래그는 `--after-restore`만 받는다. 디렉터리를 둘 주거나 플래그를 잘못 쓰면(`--after-restor`·`--force`) 무시하지 않고 `usage: …`로 거부한다(종료 코드 1, 파일·DB 그대로). 전에는 첫 디렉터리만 쓰고 나머지는 조용히 버렸다.
- `pitr-rehearsal.sh`의 세대 단계는 출력을 통째로 받아, 거부·실패면 그 메시지(스택 줄 제외)를 보이고 멈춘다. 전에는 `sync generation started|ERROR`만 걸러 거부 이유가 화면에 나오지 않고 `pipefail`로 조용히 끝났다. 바꾼 부분은 대역 명령으로 두 경로를 확인했고, 리허설 전체는 다시 돌리지 않았다(이미지·PITR 구성 필요).
- `MaintenanceCommandTest` 2개 추가: 여분·모르는 인자 거부(수정 전 실패 확인), 원장 디렉터리를 쓸 수 없으면 예외와 함께 DB가 그대로(세대 0, `event_seq`·`event_floor` 그대로) — 세대 파일을 DB 트랜잭션 안에서 쓰기 때문이다. 파일을 커밋 뒤에 쓰도록 바꾼 변이에서 실패함을 확인했다.

**남은 위험**:
- 런북 6번을 빼먹은 복원은 이 보호를 받지 못한다(옛 동작). `serverRestored`의 “cursor가 뒤로 감” 조건으로 스냅숏을 받은 기기만 안다.
- 복원 없이 `start-sync-generation --after-restore`를 실행하는 실수는 플래그로만 막는다(위 자동 확인은 하지 않음).
- `sync-generation` 파일이 원장 디렉터리와 함께 사라지면(VM 소실) DB의 최대 세대 + 1만 남는다. 그 DB보다 뒤에 시작된 세대가 있었다면 같은 세대를 다시 쓸 수 있다. 원장을 VM 밖에 보관하는 PRD 6.7 항목(외부 Object Storage)이 그때 이 파일도 함께 옮긴다.

### 14.13 S1-d8: 초대 미리보기의 알람 개수와 구슬 색 (2026-11-02, 브랜치 `s1d8`, 사용자 결정 B)

시안의 가입 전 알람 목록은 PRD 5.3(알람 정의는 현재 멤버만)과 충돌했다. 사용자 결정: 5.3은 그대로, 제목·시각·요일은 가입 전에 주지 않고 개수와 색만 준다.

- `InvitePreview`에 선택 필드 추가: `alarmCount: Int?`(그 그룹의 지우지 않은 알람 수, 0도 보냄), `orb: Int?`(0~5). 다른 필드와 다른 응답은 그대로다. 옛 앱은 `ProtocolJson.tolerant`로 모르는 키를 무시하고, 새 앱은 옛 서버의 본문을 null로 읽는다(`ApiContractTest`).
- `orb`는 서버가 계산한다: 저장 색이 0~5면 그 값, 아니면 그룹 ID의 마지막 16진수 4자리 mod 6(`ui-contract/tokens.json` `orb`). 서버의 `orbIndex`도 같은 `examples`로 시험한다. 비회원에게 그룹 ID는 주지 않는다.
- **성공 조회 제한: 넣었다.** 계정·초대마다 시간당 30회(`INVITE_PREVIEW_PER_HOUR`), 유효성 확인 뒤에 센다. 근거: 개수는 작은 정보지만 유효한 링크로 최대 7일 동안 반복 조회하면 그룹의 알람 추가·삭제 시점을 지켜볼 수 있고, 기존 `RateLimiter` 한 줄이면 된다. 사람이 화면을 여는 데에는 닿지 않는 수치이고, 초과는 이미 모든 클라이언트가 처리하는 429다(웹 `web.inv.tooMany`). 실패 예산(사용자 5·IP 20/15분)은 그대로다. 메모리 안 제한이라 서버 재시작으로 비워진다.
- 감사: 성공은 기록하지 않고, 초과는 기존 `RATE_LIMITED` 한 줄(경로 참조는 `audit()`이 가명화, 코드)이다. 토큰·제목·개수는 없다.
- PRD: 4절 초대 미리보기와 7.2 초대 행에 항목만 더했다. 개인정보 표(5.3)는 그대로, 개정 번호는 올리지 않았다(작은 API 추가를 행 안에서 고친 `3df63f9` 관례).
- `S1d8Test` 6개(수정 전 4개 실패 확인): 개수(지운 알람·개인 알람·다른 그룹 제외), 색(저장·대체·나중에 정함), 계약 예시, 본문에 정의·그룹 ID 없음, 폐기·만료는 그대로 410, 성공 제한과 감사.

### 14.14 S1-d9: 서버에 생기기 전에 계획된 회차 (2026-11-29, 브랜치 `s1d9`, 실사용 버그)

S24+ 로그(오케스트레이터 확인): 22:45:00 로그인 전 로컬 알람이 울리고 22:45:01 이 기기에서 해제했다(로컬이라 보고 안 됨). 22:45:49 로그인하면서 가져오기(ID 그대로)를 했다. 22:50:57 로그아웃(계정 namespace 정리로 해제 기록 소실) 뒤 22:51:27 재로그인하자 스냅숏에서 22:45 회차를 `LATE_RING`(392초 늦음)으로 다시 울렸다. 웹도 같다: 서버는 22:45를 응답 없는 회차로 알고 있어, 새로 로그인한 웹의 `/ring-plan`이 +10분 지연 울림 창 안의 그 회차를 울렸다.

원인: `POST /imports`는 회차 ID(알람 ID·scheduleVersion·plannedAt)를 지키려고 기기의 effectiveAt을 그대로 쓴다(`minOf(item.effectiveAt, now)`). 그래서 서버 타임라인은 가져오기 전의 회차도 가진다. 그 회차의 기록은 가져온 기기에만 있다.

PRD 확인: 6.3-9(지연 울림 +10분·이후 누락), 3.2 종료 기준(웹 +10분 한 번·60분까지 놓침 표시, “종료된 회차를 재접속으로 새로 울리지 않는다”), FR-030, 6.4(“로컬 해제 원장은 업로드 전 스냅샷으로 덮어쓰지 않음”), 7.2 `POST /imports`(“원본 로컬 예약 유지”). 가져오기 전 회차를 누가 울리는지는 정하지 않았고 반대되는 규칙도 없다. 그래서 7.2 가져오기 행에 규칙만 더했다(개정 번호 그대로).

규칙(shared `RingingContract.ringable(plannedAt, now, ringableFrom, recorded)` 하나):
- 알람이 서버에 생긴 시각 `ringableFrom`(가져오기를 받은 서버 시각) 이전·같은 시각에 계획된 **지난** 회차는, 기록이 없으면 울림·지연 울림·놓침 대상이 아니다.
- 기록은 기기의 로컬 원장(Android `LedgerEntry`), 또는 서버의 본인 상태(`member_states`, 기기가 보고한 것)다. 기록이 있으면 그것을 따른다(예: 가져오기 때 울리던 중이라 뒤에 스누즈를 보고했으면 웹도 그 스누즈를 따른다).
- 아직 오지 않은 회차(그 기기 시계로)는 빼지 않는다. 기기 시계가 서버보다 늦어 `ringableFrom`보다 앞선 시각에 울릴 회차를 빠뜨리지 않기 위해서다.
- 회차 계획(`OccurrencePlanner`)과 행동 검증은 그대로다. 기기는 그 회차를 계속 보고할 수 있다.

구현:
- shared 도메인: `ScheduleTimeline.ringableFrom`, `AlarmDefinition.ringableFrom`(선택), `AlarmRecord.timeline()`이 정의의 값을 넘긴다. `Reconciler`는 계획에서 만든 후보 중 규칙에 맞지 않는 것을 만들지 않는다. 원장에 있는 회차는 그대로 판단한다.
- 프로토콜: `AlarmDefinitionDto.ringableFrom`(선택, 추가만). 서버는 보관한 버전 중 effectiveAt이 생성 시각보다 앞선 것이 있을 때(가져온 알람)만 보낸다. 서버에서 만든 알람은 effectiveAt = 생성 시각이라 보내지 않는다. 스냅숏·알람 목록·단건·ALARM_UPSERT 모두 같은 정의 DTO다.
- 서버 `/ring-plan`: 규칙에 맞지 않는 회차를 뺀다(본인 상태가 있으면 남긴다). 웹은 `/ring-plan`만 보고 울리므로 웹 코드 변경은 스키마뿐이다.
- 이전 앱 호환: 옛 앱은 모르는 키를 무시한다(지금과 같은 동작). 새 앱은 옛 서버에서 null을 받는다(제한 없음).

웹 지연 울림 규칙에 대한 제안(구현하지 않음): 아래 “남은 것” 참고.

검증:
- fixture `reconcile.json` 5개 시나리오(Android·서버 공통 러너): 가져오기 뒤 지연 울림·놓침 없음, 같은 시각 경계, 원장에 있으면 그대로 지연 울림, 가져오기가 먼저면 지연 울림, 서버보다 늦은 시계의 미래 회차 유지. 수정 전 2개 시나리오 실패 확인.
- `S1d9Test` 4개(수정 전 3개 실패 확인): 가져오기 전 회차가 `/ring-plan`에 없음(6분·26분 뒤), 다음 날 회차는 있음, 스냅숏·목록·단건의 `ringableFrom`. 보고된 스누즈는 남음. 가져오기가 먼저면 `lateRingUntil`이 있음. 서버에서 만든 알람에는 필드가 없고, 가져오기의 ALARM_UPSERT 기록에는 있음.
- `ApiContractTest`: 선택 필드 양방향, 도메인 타임라인까지 전달.
- `S1cTest.ringPlanPagesOnAtOnceWhenPastOccurrencesFillTheCap`: SQL로 넣은 알람의 `created_at`을 `effective_at`과 같게 맞췄다(1시간 전부터 있던 알람이라는 테스트 의도, 새 규칙에서는 가져온 알람으로 보였다).
- 결과: 서버 플래그 `:shared:jvmTest :server:test`(shared 37, server 203) → `test:contract` 58(새 골든 `AlarmDto.imported`), `:shared:client:jvmTest` 28, `:shared:storage:jvmTest` 154, `:shared:ui:compileKotlinDesktop`·`:androidApp:compileDebugKotlin` 성공(공통 생성자에 기본값 필드만 더함), 웹 `test` 366·`build`, e2e `ringing.spec.ts` 6 — 실패 0. 운영 배포 없음.

남은 것(첫 커밋 기준, 아래 후속에서 두 제안은 구현):
- **Android 엔진 적용(Android 담당)**: 아래 후속의 “Android가 적용할 것” 참고.

**S1-d9 후속 (사용자 결정 2026-11-29: 두 제안 승인)**

1. 웹 세션의 하한 = 알람 `ringableFrom`과 이 브라우저의 울림 등록 시각(`devices.ringer_enabled_at`) 중 늦은 쪽(`RingingContract.boundOf`).
   - 등록된 채 잠들었다 깬 탭은 지금처럼 지연 울림한다. 새 로그인은 새 기기 행·새 등록이고, 끄고 다시 켜면 그 시각이 새 하한이다. 이미 켜져 있을 때 다시 켜는 요청은 시각을 바꾸지 않는다(서버는 전환 때만 씀).
   - FR-030과 맞다: 지연 울림은 “잠재우기·종료·절전 뒤 복귀”이고, 등록이 풀린 동안 탭은 울리지 않는다. PRD FR-030에 문장 하나를 더했다.
2. 그룹 알람 참여 시각 `optedInAt`을 하한에 더했다.
   - Flyway **V7** `participations.opted_in_at TIMESTAMPTZ`(추가만, 기존 행 NULL = 제한 없음, **로컬만, 운영 미적용**).
   - `PUT /alarms/{id}/participation`이 끔→켬일 때 서버 시각을 쓰고, 켠 채 설정만 바꾸면 그대로, 끄면 NULL이다. 그룹을 나가면(멤버십 종료) NULL이고, 새 가입 기간의 첫 참여는 새로 쓴다. 개인 알람은 언제나 NULL(항상 참여)이다.
   - `ParticipationDto.optedInAt`(선택)으로 REST·스냅숏(`SnapshotAlarm.participation`)·`PARTICIPATION_CHANGED`에 실린다. 도메인 `Participation.optedInAt`.
   - `/ring-plan`은 그 전에 계획된 지난 회차를 본인 응답이 없으면 뺀다. 앱 세션의 `/ring-plan`에는 브라우저 하한이 없다.
- `/ring-plan`에서 클라이언트가 따로 판정할 값은 없다. 서버가 하한을 적용해 뺀 뒤 보내고, 웹 원장은 plan에서 빠진 회차를 지금 울리는 것만 남기고 버린다(`ringing/ledger.ts` `reconcile`).

V7 되돌리기(필요할 때만, 서버를 V6 이미지로 되돌린 뒤): 옛 이미지는 이 열을 읽지도 쓰지도 않으므로 남겨 둬도 된다. 지우려면:
```sql
ALTER TABLE participations DROP COLUMN opted_in_at;
DELETE FROM flyway_schema_history WHERE version = '7';
```

**Gemini 리뷰 1회차 반려 반영 (같은 브랜치)**
1. [중] `/ring-plan`이 200 상한을 센 뒤에 걸러, 뺀 회차가 자리를 차지해 빈 `truncated` 페이지가 나올 수 있었다. → `ringableOccurrences`가 상한 **전에** 뺀다. 하한 아래의 지난 회차(후보)만 `member_states`를 조회하고, 후보가 없으면 조회하지 않는다.
2. [중] `recorded = id in own`이 그룹 명령 fan-out(`Actions.lockMember`)이 쓰는 `own_kind = 'NONE'`(revision 0) 행도 기록으로 봤다. → `own_kind <> 'NONE'`만 기록이다. 참여 하한과 함께 고쳤다.
3. [낮음] 테스트를 더했다: 가져온 뒤 PATCH로 v2가 생겨도 `ringableFrom` 유지(v1 07:00 빠짐, v2 07:30 울림). 가져온 알람 150개의 06:00(빠짐)과 100개의 07:00일 때 첫 페이지가 07:00 100개(빈 페이지 없음). fan-out NONE 행이 있어도 참여 전 회차는 빠짐.
4. [사소] 테이블 이름 `member_occurrence_states` → `member_states`.

후속 검증(수정 전 실패 확인):
- `S1d9Test`에 9개를 더했다(모두 13개). 새 브라우저(07:03 로그인·등록)는 07:00을 울리지 않고 앱 plan은 그대로. 06:55에 등록한 탭은 07:06에 `lateRingUntil`이 있음. 끄고 켜면 빠짐. 07:02에 참여한 멤버는 07:00이 없고 다음 날은 있음(소유자는 07:00 있음). `optedInAt`이 REST·스냅숏·`PARTICIPATION_CHANGED` 기록에 있음. 끄면 null, 다시 켜면 새 시각, 설정만 바꾸면 유지, 나갔다 다시 가입하면 새 시각. V7 이전 행(null)은 제한 없음. 위 리뷰 3건.
- 수정 전: 브라우저·참여 테스트 4개가 실패했다(잠든 탭·null 행은 이미 통과). 리뷰 3건의 테스트는 수정과 함께 썼고, 수정 전 실패는 확인하지 않았다.
- `DatabaseTest.v7AddsOptedInAtAsNullForExistingParticipations`: V6에서 만든 참여 행이 V7 뒤 NULL이다. Flyway 목록 기대값은 1~7(DatabaseTest·MaintenanceCommandTest).
- 기존 테스트 2개는 브라우저 등록 시점만 옮겼다. `S1cTest.ringPlanPagesOnAtOnceWhenPastOccurrencesFillTheCap`은 06:00 전에 등록한 브라우저(SQL)이고, `WebContractTest`는 07:00 전에 등록한다. 둘 다 “등록된 브라우저가 놓친 지난 회차”를 보는 테스트라 의도는 같다.
- `ApiContractTest`: `optedInAt` 선택 필드 양방향, `boundOf`, `AlarmRecord.timeline(optedInAt)`.

Android가 적용할 것(Android 담당, androidApp·shared/storage는 건드리지 않음):
- 필드: `AlarmDefinitionDto.ringableFrom`(정의: 스냅숏·ALARM_UPSERT·REST), `ParticipationDto.optedInAt`(참여: 스냅숏·`PARTICIPATION_CHANGED`·REST). 둘 다 선택이고, 없으면 제한 없음이다.
- 저장: 정의의 `ringableFrom`(도메인 `AlarmDefinition.ringableFrom`), 참여의 `optedInAt`(도메인 `Participation.optedInAt`).
- 적용: `AlarmRecord.timeline(optedInAt = participation?.optedInAt)`이 `ScheduleTimeline.ringableFrom = boundOf(정의의 ringableFrom, optedInAt)`을 만들고, `Reconciler.reconcile`이 계획에서 만든 지난 회차 중 하한 이하를 만들지 않는다. 원장에 있는 회차와 아직 오지 않은 회차는 그대로다. `RecoveryPolicy`를 직접 부르는 경로가 있으면 `RingingContract.ringable`을 먼저 적용한다.
- 휴대폰에는 브라우저 하한이 없다.

**Gemini 재확인(2회차) 반려 반영**
1. [높음] 도메인 `Participation`에 `optedInAt`이 들어가 `ParticipationDto.toDomain()`이 채우는데, 저장소(`shared/storage`)는 이 값을 저장·복원하지 않는다. 그래서 저장된 `before`(null)와 서버 응답(non-null)을 `==`로 비교한 LocalLedger의 세 곳이 늘 거짓이었다. `followServer`의 OPT_OUT 판정, `grantedOnly`, `revokedOnly`다.
   - 결과로 오프라인 동의 철회 뒤 OPT_OUT이 SUPERSEDED로 버려져 알람이 계속 울리고, 대기 중인 설정 쓰기가 rebase되지 않아 409가 났다.
   - 고친 방법: 비교 전용 함수 `Participation.sameState(other)`(= `optedInAt`만 빼고 비교)를 두고, 위 세 곳과 같은 종류인 `completeOptOut`의 `server == answer`에 썼다.
   - 나중에 저장소가 `optedInAt`을 저장해도 깨지지 않는다(서버는 opt-out에서 `optedInAt`을 비우므로 OPT_OUT 기대값과도 맞음). 저장소의 `optedInAt` 저장 자체는 하지 않았다(최소 변경, Android 엔진 적용 때).
   - 테스트: `OptOutLedgerTest` 2개(오프라인 철회+OPT_OUT, sync로 온 철회·우리 grant 판정)와 `ParticipationWriteLedgerTest` 1개(설정 쓰기 rebase)는 서버 값에 `optedInAt`이 있는 경우다. 수정 전 3개 모두 실패를 확인했다(SUPERSEDED, 열린 OPT_OUT 없음, base 3에 그대로). `ApiContractTest`는 `sameState`가 `optedInAt`만 무시하는지 본다.
2. [낮음] `S1d9Test.aRevokeAndABindingKeepTheOptInTime`: 동의 철회(`/consents/revoke`)와 기기 바인딩(`/alarm-bindings`) 뒤에도 `optedInAt`이 그대로다. `DatabaseTest` V7에 그룹 알람 참여 행(membership_epoch 1)을 더했다(NULL로 시작).
- 결과: `:shared:jvmTest` 38, `:shared:storage:jvmTest --rerun` 157, 서버 플래그 `:server:test` 214 → `test:contract` 58, `:shared:client:jvmTest` 28, `:androidApp:testDebugUnitTest` 259 — 실패 0.

### 14.15 age-gate: 앱 내 연령 확인 없음 (2026-11-29~30, 브랜치 `age-gate`, PRD 개정 9)

(14.14 s1d9 뒤에 병합했다: master `1978d94`를 age-gate에 합치며 Flyway 기대값은 V1~V8, `DatabaseTest`는 V7·V8을 따로 검증한다.)

사용자 결정(2026-11-29): 앱·웹에서 “만 16세 이상” 확인과 문구를 없앤다. 이용 연령은 약관에 명시한다(약관은 출시 전 작성).
- 서버 `POST /account/enroll`: 403 `AGE_REQUIRED`를 없앴고 새 계정은 연령 값이 없다.
- 이전 앱의 `age16Confirmed=true`+`agePolicyVersion`은 값이 없는 계정(새 계정, 웹 가입 계정)에 기록한다. 이미 있는 값은 바꾸지 않고, 계정 삭제(`purgeUser`) 때 NULL로 지운다.
- `ProfileDto`·`EnrollRequest`의 연령 필드는 선택이다. 웹은 체크박스와 연령 필드를 없앴다.
- 문구 계약: 16+ 공용 키의 문구를 바꿨고 `web.age`는 삭제했다. `age.*`·`u16.*`는 Android 연령 시트가 지워진 뒤 삭제한다.

Flyway **V8** `V8__no_age_check.sql`: `users.age16_confirmed_at`·`age_policy_version` DROP NOT NULL(완화만, 로컬만, 운영 미적용).
- **V8은 V7(s1d9 `participations.opted_in_at`) 뒤**다. 병합 순서 s1d9 → age-gate(오케스트레이터 결정), `outOfOrder` 미사용.
- age-gate 브랜치만으로 V8을 적용한 로컬 DB는 V7이 들어온 코드에서 “적용되지 않은 마이그레이션 7”로 검증에 실패하므로 새로 만든다. 테스트 DB는 매번 새로 만든다.

**V8 롤백 제약**: V8 뒤에 연령이 NULL인 users 행(새 계정·삭제된 계정)이 생기면, V8 이전 이미지는 users 행을 읽을 때 Exposed non-null 열에서 실패한다. 그래서 코드만 되돌리기(deploy-plan 4.2)는 그대로는 안 된다. 서버를 멈춘 뒤 옛 이미지를 띄우기 **전에** NULL을 표식 값으로 채운다. 이 값은 연령 확인이 아니다(표식):
```sql
UPDATE users SET age16_confirmed_at = COALESCE(age16_confirmed_at, created_at), age_policy_version = COALESCE(age_policy_version, 'none-rev9')
 WHERE age16_confirmed_at IS NULL OR age_policy_version IS NULL;
```
다시 V8 이상 코드로 올리면 표식을 되돌린다:
```sql
UPDATE users SET age16_confirmed_at = NULL, age_policy_version = NULL WHERE age_policy_version = 'none-rev9';
```
NOT NULL은 다시 걸지 않는다(옛 코드는 NULL 허용 열에서도 동작). V8 자체를 되돌릴 일은 없다.

**배포 순서(이전 앱 호환은 보장하지 않음, 오케스트레이터 결정 2026-11-30)**: 이전 Android 앱의 `ProfileDto`는 연령 필드가 필수라 연령 값이 없는 계정의 프로필을 읽지 못한다. 서버(이 변경)를 배포하기 **전에** 시험 기기의 앱을 이 변경(shared `ProfileDto` 연령 필드 선택)이 들어간 빌드로 먼저 바꾼다.

Gemini 리뷰 1회차 반려 반영:
1. [높음] `PolicyVersionsTest`가 웹에서 지운 `AGE_POLICY_VERSION`을 검사해 `--rerun`에서 실패했다(캐시로 통과). 테스트는 이제 “웹에 연령 정책 버전 없음”과 약관·개인정보 버전 일치를 본다. `shared/build.gradle.kts`가 `web/src/session/policy.ts`를 `jvmTest` 입력으로 둔다(수정 전 `--rerun` 실패 확인).
2. [높음] V8 순서·롤백 제약을 위와 README(지금 worklog.md)에 기록했다.
3. [높음] 이전 앱 호환은 보장하지 않고 배포 순서로 해결한다(README(지금 worklog.md)·PRD 7.2·개정 9 기록). 연령 값이 없는 기존 계정에 이전 앱이 true+버전을 보내면 채운다.
4. [중간] `purgeUser`가 연령 두 열도 NULL로 지운다(PRD 5.3 “계정 삭제 때 함께 삭제”).
5. [중간] `u16.*`(`u16.title`·`u16.body`·`u16.ok`)를 Android 정리 대상 키에 더했다(README(지금 worklog.md)·시안 README).
6. [낮음] PRD 남은 문구 3곳(M4 온보딩, 배포 체크리스트, OQ 정리 문단의 “글로벌 배포/16+”)을 고쳤다.
7. [중간] 테스트를 더했다.
   - `RightsTest.ageFieldsInDataAndExportAndAfterDeletion`: 새 계정은 `/account/data`·export에 연령 필드가 없고, 기존 계정은 그대로이며, 삭제 뒤에는 NULL이다.
   - `AccountDeviceTest`: 연령 값이 없는 계정에 이전 앱이 보내면 채우고, 이미 있으면 그대로다. true에 버전이 없으면 기록하지 않고, 잘못된 버전은 400 `INVALID_POLICY_VERSION`이다.
   - `WebContractTest` 골든 `ProfileDto.olderAccount`.
   - 수정 전에 채우기·삭제 2개가 실패하는 것을 확인했다.

