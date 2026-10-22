# P8 공통 계약 · S1-a 서버 보강 검증 기록 (2026-10-22)

범위: [m4-api-gap](m4-api-gap.md) 2.4의 **P8 창(shared 계약)** 과 **S1-a**(G1·G2·G4·G5·G6·G7/G9→D1·G8·G10, D4·D9), 사용자 결정 D1~D9(2026-10-22).
기준: PRD 개정 6, [m4-m5-plan](m4-m5-plan.md) P8·S1·2.2, design/final 상태 모델·전이표. Flyway 변경 없음(S1-b로 미룸).
커밋: P8 계약 `15e4077`, S1-a 서버 `45c6342`. 모든 결과는 **로컬 LXC**(amd64, JDK17, Testcontainers PostgreSQL 17.5)이며 운영(oracle-test3) 배포·검증은 하지 않았다.
이번 범위에는 m4-m5-plan P8의 storage v4(`definition_draft`·임시 동의 열·outbox kind 추가)와 `DefinitionMerge.threeWay`가 **들어 있지 않다**(5절).

## 1. 검증 명령 (순차, `nice -n 10`, `--max-workers=2`)

| 명령 | 결과(전 → 후) |
|---|---|
| `./gradlew :shared:jvmTest :shared:testDebugUnitTest :server:test --rerun` | 성공. shared JVM 24 → **26**, Android unit 23 → **25**, server 100 → **114**, 실패/skip 0 |
| `./gradlew :shared:storage:jvmTest --rerun` | 성공. 13 → 13 |
| `./gradlew :androidApp:compileDebugKotlin --rerun` | 성공(shared 계약 변경이 앱 컴파일을 깨지 않음). assemble·앱 단위 테스트는 실행하지 않음 |
| 보조: `-PenableAndroid=false -PenableIos=false :server:test` | 성공. 114(새 테스트는 먼저 구현 전 코드로 돌려 **14/14 실패**를 확인한 뒤 구현) |
| `docker compose --env-file deploy/.env.example -f deploy/compose.yaml config --quiet` | 성공 |
| `docker build -f deploy/server.Dockerfile -t lets-alarm-server:local .` | 성공(아래 1.1) |
| `pnpm -C web build` | 실행하지 않음(웹 변경 없음, 웹은 Kotlin 계약에 컴파일 의존 없음) |

conformance: 13 suite 369 cases·1,216 checks → **15 suite 404 cases·1,285 checks**(대상마다). shared JVM·Android unit·서버 JVM 세 대상의 suite별 cases/checks/failures가 같다(`consent` 31→36, 새 `reconsent` 18·42, 새 `succession` 12·12).
인가 매트릭스(AuthorizationMatrixTest) 90 → **106** 케이스.

### 1.1 Docker 이미지

`docker build`(내부 Gradle `GRADLE_MAX_WORKERS=2`) 2분 58초, linux/amd64 `sha256:c9d49415…`, 303MB. `/app/lib` 85 jar, storage·conformance·sqldelight·sqlite jar 0.
이미지 기동·운영 배포는 하지 않았다.

## 2. P8 공통 계약 (shared, 커밋 `15e4077`)

원칙은 그대로다: 추가는 **선택 필드·새 DTO만**(서버 strict / 클라이언트 tolerant), `explicitNulls=false`라 비어 있는 새 필드는 wire에 나가지 않아 M3 봉투 바이트가 그대로다(`ApiContractTest.p8AdditionsAreOptionalAndTolerant`).
“S1-b”는 계약만 있고 서버가 아직 채우거나 저장하지 않는 필드다(서버는 요청 값의 형식만 검사하고 버린다).

| 항목 | 계약 | 서버 |
|---|---|---|
| G1 | `ApplyState{PENDING,SENT,APPLIED,FAILED,OFF,UNKNOWN}`, `AlarmDeviceStatusDto`, `AlarmDeviceList`, `DeviceDto.pendingAlarms?/failedAlarms?` | S1-a |
| G2 | `ApiError.latestAlarm?: AlarmDto`, `ApiError.participation?: ParticipationDto`, `AlarmDefinitionDto.updatedAt?` | S1-a |
| D5 | `AlarmDefinitionDto.updatedByDisplayName?` | S1-b(Flyway) |
| G3 | `DeviceRegistration/DeviceUpdate/DeviceDto.displayName?`(1~40자) | 형식 검사만(400 `INVALID_DEVICE_NAME`), 저장 S1-b |
| G4·G10·G12 | `SyncFetchReason`: `PAYLOAD_TOO_LARGE`(기존 값), `DEVICE_DISABLED`, `ROLE_CHANGED`, `RESYNC`(S1-b) | S1-a(RESYNC 제외) |
| G10 | `SseEvents`(`envelope`·`group`·`user`·`session-revoked`, kind `GROUP_STATUS`·`DEVICES`) | S1-a |
| G5·D4 | `MemberStatusView.respondedAt?`, `GroupOccurrenceDto.hiddenCount`(기본 0)·`publicUpdatedAt?` | S1-a |
| G6 | `JobStatus.expiresAt?` | S1-a |
| G8 | `InviteDto`, `InviteList` | S1-a |
| D1(G9) | `GroupDto.autoSuccessorUserId?`(Owner에게만), `DeletionRequest.successors: [SuccessorChoice{groupId,userId}]`, `MemberRoleUpdate`·`SelfMembershipUpdate`·`GroupDto.successorConsent` 문서 갱신(사용 안 함) | S1-a |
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
| G1 | `GET /alarms/{id}/devices`(읽을 수 있는 사람의 **본인** 알람 가능 기기만, 웹 행 없음, 웹 세션도 조회 가능). 판정(`service/ApplyStatus.kt`): 받기 꺼짐·binding 꺼짐·참여 안 함 → `OFF` / APPLIED ACK의 최대 revision ≥ 현재 → `APPLIED` / 현재 revision의 최신 정의 이벤트 기준: FAILED·UNSUPPORTED ACK·dead 전송 → `FAILED`, 그 밖의 ACK·sent 전송 → `SENT`, 대기 전송 → `PENDING`, 이 기기 기록 없음 → `UNKNOWN`. `GET /devices`에 `pendingAlarms`(PENDING+SENT)·`failedAlarms`(참여 중 알람 기준, 웹 행은 null) | `g1ApplyStatePerOwnDevice`(전달≠적용, 새 revision에서 이전 APPLIED 미인정, FAILED, 요약, 스냅숏 기기 UNKNOWN, OFF 2종, 외부인 404), 매트릭스 |
| G2 | 알람 PATCH/DELETE 409에 `latestAlarm`(호출자 시점의 `AlarmDto`: 정의·내 참여·canEdit), 참여 PUT 409에 `participation`. 정의 `updatedAt` = `alarms.updated_at`(REST·snapshot·ALARM_UPSERT·내보내기) | `g2ConflictBodiesCarryTheLatestState`, `reconsentRuleMatchesServerRevisions`(shared 규칙을 실제 서버 revision에 적용: 철회 응답 base 수락, 다른 기기 binding 변경 시 거절·409 채택) |
| G4 | `PATCH /devices/{id} {alarmEnabled:false}`가 **다른** 기기를 끌 때, 끄기 직전에 `SYNC_FETCH_HINT(DEVICE_DISABLED, aggregateId=그 기기, revision=sessionEpoch)`를 그 기기에만 넣는다. 워커의 전송 직전 재인가가 꺼진 기기를 버리므로 이 힌트만 예외로 통과시킨다. 자기 자신 끄기·이미 꺼짐은 힌트 없음 | `g4DisablingAnotherDeviceHintsThatDeviceFirst`(대상 기기 1건만 푸시, 이후 푸시 제외) |
| G5·D4 | `GET /groups/{id}/occurrences`가 shared `groupView`로 비공개 참여자 행을 **데이터에서 제거**하고 `hiddenCount`만 보낸다. 행마다 `respondedAt` = 본인 행동 시각·적용된 그룹 명령 시각 중 최신, `publicUpdatedAt` | `g5d4…`(비공개 ID·이름이 응답 본문에 없음, 내 비공개 응답은 나에게만 보이고 시각 계산 제외), `ActionFanOutTest.sharingFilters…`를 D4 기대값으로 갱신 |
| G6·D8 | 다운로드 수명 1시간 → **15분**(`EXPORT_DOWNLOAD_WINDOW`), 200 파일에 `X-Export-Expires-At` 헤더, 새 `GET /account/export/{jobId}/status`(재인증 없이 `JobStatus`·`expiresAt`, 만료 후 `EXPIRED`), 실패 job은 **422 `EXPORT_FAILED`**(이전 202). 다운로드는 10분 재인증 유지(D8 (b)) | `g6ExportDownloadWindowIsFifteenMinutes`(12분 401 → 재인증 → 200, 15분 410, FAILED 422), `RightsTest` |
| G7·G9 → D1 | `DELETE /groups/{id}/members/me[?successorUserId=…\|?archive=true]`: Owner만 옵션 사용(아니면 403 `OWNER_REQUIRED`), 지정 대상은 다른 현재 멤버·삭제 진행 중 아님(아니면 **422 `SUCCESSOR_NOT_AVAILABLE`**), 둘 다 주면 400. 옵션이 없으면 자동 승계, 대상이 없으면 보관. 409 `OWNER_TRANSFER_REQUIRED` 제거. `PATCH …/members/{uid} {role:OWNER}`는 사전 동의 없이 즉시 이전(이전 Owner → ADMIN, 422 `SUCCESSOR_CONSENT_REQUIRED` 제거). `POST /account/deletion {successors}`: 형식 오류는 400, 무효 지정은 자동 규칙으로 대체(삭제를 막지 않음). 바뀐 역할마다 `ROLE_CHANGED` 힌트·`notifyGroup`. `GroupDto.autoSuccessorUserId`는 Owner에게만 | `d1OwnerLeavingHandsOverByRule`(Admin 가입 순, 30일 경계 제외, Member 순, 비활성만 남으면 보관), `d1DirectTransferChosenSuccessorAndArchive`, `d1ConcurrentLeavesAndTransfersKeepOneOwner`(동시 나가기 4회·동시 넘기기·나가기+넘기기 동시, 활성 Owner 항상 1명), `d1DeletionUsesChosenSuccessorsAndFallsBack`, `GroupAlarmTest`·`RightsTest` 갱신 |
| G8 | `GET /groups/{id}/invites`(Owner/Admin, Member 403 `ROLE_REQUIRED`, 외부인 404): 최근 7일(최대 TTL) 생성분, 최신순, 최대 100, 토큰 없음 | `g8InviteListForManagersWithoutTokens`, 매트릭스 |
| G10 | `notifyGroup`: 초대 수락·그룹 이름 변경·역할 변경/이전·초대 생성/폐기. 역할이 바뀐 멤버에게 `ROLE_CHANGED`(그룹 revision). 기기 변화(로그인·웹 세션·기기 PATCH·제거·binding·정의 ACK)는 새 NOTIFY 채널 `alarm_user` → SSE `event: user` / `data: {"kind":"DEVICES"}` | `g10GroupAndDeviceChangesWakeStreams`(LISTEN 연결로 채널·샤드 확인), `g10SseSendsUserDevicesHint`(실제 SSE 출력) |
| D9 | 웹 세션의 참여 PUT은 켜기·끄기·좁히기·철회만: 원격 동의를 새로 켜거나 범위를 그룹으로 넓히면 **403 `WEB_GRANT_NOT_SUPPORTED`**. `consents/revoke`는 그대로 허용 | `d9WebMayRevokeButNeverGrantOrWiden` |

공통 변경: 소유권·멤버십 변경은 **그룹 행 → 멤버십 행 → users 행(emit)** 순서로 잠근다(`updateRole`·`leave`·계정 삭제·복원 재적용). 같은 그룹의 동시 요청은 순서대로 실행되고 각자 잠금 뒤 역할을 다시 읽는다.
`Db.blockingTx`는 직렬화 실패·deadlock(40001/40P01)을 Exposed 예외뿐 아니라 원시 JDBC 예외에서도 최대 3회 재시도한다(그룹 간 교차 emit 등 드문 교착 대비).

## 4. 결정·문서와 다른 점

| 항목 | 결정 | 근거·영향 |
|---|---|---|
| 자동 승계 미접속 기준 | **30일 이상 활동 없음이면 제외**(정확히 30일도 제외), `SUCCESSION_INACTIVE_DAYS`(기본 30)로 서버 설정. shared 상수 `OwnershipSuccession.INACTIVE_AFTER` | D1 “30일은 제안값”. 활동 = 그 사용자의 모든 기기·브라우저 행(철회된 행 포함) `last_seen_at` 최댓값. `last_seen_at`은 인증 요청 때 5분 간격으로만 갱신되므로 경계 오차는 최대 5분 |
| 승계 동률 | 같은 `joined_at`이면 userId(소문자 UUID 문자열) 작은 쪽 | 결정적 결과(fixture) |
| 지정 후계자 무효 | 나가기는 422 `SUCCESSOR_NOT_AVAILABLE`(사용자가 바로 다시 고름), 계정 삭제는 자동 규칙으로 대체 | 삭제 권리를 승계 선택이 막지 않게(m4-api-gap G9 ④) |
| successorConsent | `memberships.successor_consent` 열·`PATCH /groups/{id}/members/me`·`GroupDto.successorConsent`는 남기되 **어떤 판정에도 쓰지 않음** | 호환 규칙(필드 삭제는 출시 전 정리 때, Flyway) |
| 새 Owner 신호 | `SYNC_FETCH_HINT(ROLE_CHANGED)` + `notifyGroup`. 별도 reason(OWNERSHIP_TRANSFERRED)은 두지 않음 | m4-api-gap G9 ⑥. 원인 배너는 G9b(S1-b) |
| autoSuccessorUserId 노출 | Owner의 `GroupDto`에만, **내보내기·열람(`/account/data`)에서는 제거** | 다른 멤버의 ID라 본인 데이터 내보내기 규칙(타인 데이터 0)에 어긋남. 다른 멤버의 접속 시각은 어디에도 내보내지 않음. 다만 Owner는 “건너뛴 Admin이 있다”는 사실로 그 Admin의 장기 미접속을 짐작할 수 있다(남는 위험) |
| G1 `UNKNOWN` | 계약에 상태 1개 추가. 변경을 만든 기기(푸시 제외)·푸시 주소 없는 기기·변경 뒤 로그인해 스냅숏으로 받은 기기는 `UNKNOWN`이고 요약 `pendingAlarms`에 세지 않음 | 서버에는 “스냅숏을 적용했다”는 증거가 없다. 거짓 “미적용”보다 “모름”이 안전. 클라이언트가 정의 이벤트를 ACK(APPLIED, appliedRevision)하면 바로 `APPLIED` |
| G6 실패 상태 | 422 `EXPORT_FAILED` + 상태 전용 경로 | 200 파일과 200 JobStatus가 둘 다 JSON이라 구분이 모호해서 |
| G8 범위 | 최근 7일 생성분(만료·폐기·소진 포함, 상태는 필드로 판단) | 최대 TTL이 7일 |
| SSE `event: user` | 사용자 샤드(64) 단위라 같은 샤드의 다른 사용자 변화로도 올 수 있음 | `event: group`과 같은 비영속 “다시 읽기” 힌트라 데이터 노출 없음 |
| G4 힌트 | 다른 기기(웹 포함)가 끌 때만. 그 기기의 사용자 로그에도 남아 다른 내 기기·웹이 SSE/REST로 본다(aggregateId로 대상 구분) | 대상 기기는 `GET /devices`로 자기 `alarmEnabled`를 확인하고 예약을 지운다(클라이언트) |

## 5. 남은 일

**S1-b(Flyway 1회로 묶어 승인 요청, 운영 마이그레이션은 사용자 확인 필요)**

| ID | 필요한 변경 | 계약 상태 |
|---|---|---|
| G3 | `devices.display_name`(1~40자) 저장·`DeviceDto.displayName` 채움 | 계약·형식 검사 완료 |
| D2 | `groups.color`(0~5) 저장·`GroupDto.color` | 계약·형식 검사 완료 |
| D5 | `alarms.updated_by` → `AlarmDefinitionDto.updatedByDisplayName`(삭제된 사용자는 null) | 계약 완료 |
| G9b | `groups.owner_changed_at`·`owner_change_reason`·`previous_owner_id` → `GroupDto.ownerChange` | 계약 완료 |
| 정리 | `memberships.successor_consent` 열·관련 필드 삭제(출시 전) | — |
| (선택) | `sync_events(user_id, aggregate_id)` 인덱스(G1 조회, 사용자 로그가 31일 보존이라 지금은 순차 스캔으로 충분) | — |

**S1-b(Flyway 없음)**: G11 `GET /plan`(계약 `SchedulePlanResponse`), G12 `POST /devices/{id}/resync`(reason `RESYNC`), G13 `HistoryItem.effects`.

**P8 나머지(이번 범위 밖)**: storage v4(`definition_draft`, `consent_state` 임시 동의·출처 열, outbox `DEVICE_RECEIVE_OFF`·`SHARE_OFF`, `app_preference`, 철회류 우선 정렬)와 `DefinitionMerge.threeWay`·초안 전이 fixture. `ReconsentCas`·`ConsentSource`는 이 저장소 작업이 쓸 판정 함수다.

**검증 공백**: 실제 앱(FCM 수신 → ACK)으로 G1 상태가 바뀌는지는 I2/I3에서, 운영 PostgreSQL에서의 동시성·성능은 배포 후 확인. Android assemble·앱 단위 테스트·웹 빌드는 이번에 실행하지 않았다(계약 추가가 앱 컴파일을 깨지 않는 것만 확인).
