# M4·M5 API 공백 점검 (P7)

작성 2026-10-22 · 결정 반영 2026-10-22(2.2 결정 열, G9 교체·G9b 추가) · S1-a 구현 결과와 이 문서와 다른 점은 [s1-verification](s1-verification.md) 3·4절(승계 결과는 `GroupDto` 대신 Owner 전용 `succession-preview`, 적용 상태 `UNKNOWN`, 참여 끄기 = 동의 철회, 웹 동의 켜기 403 등) · 읽기 전용 점검(코드·빌드·테스트 실행 없음) · 기준: [design/final](../design/final/README.md)(화면 32개·상태 모델·전이표·구현 단계 검증 항목), [PRD-SRS 개정5](PRD-SRS.md) 3·4·7절, [m4-m5-plan](m4-m5-plan.md) P7.
대상: 현재 서버 라우트·서비스와 shared protocol DTO. 점검 중 패키지가 `dev.letsalarm.*` → `app.larmu.*`로 옮겨졌다. 줄 번호는 이동 후 파일 기준이고 내용은 이동 전과 같다.

근거 위치 약어(모두 저장소 루트 기준):

| 약어 | 경로 |
|---|---|
| `Routes` | `server/src/main/kotlin/app/larmu/server/Routes.kt` |
| `Groups`·`Alarms`·`Accounts`·`Rights`·`Events` | `server/src/main/kotlin/app/larmu/server/service/<이름>.kt` |
| `Http` | `server/src/main/kotlin/app/larmu/server/http/Http.kt` |
| `Api`·`Msg` | `shared/src/commonMain/kotlin/app/larmu/shared/protocol/Api.kt`·`Messages.kt` |
| `V2` | `server/src/main/resources/db/migration/V2__core.sql` |

판정: **있음**(그대로 사용) / **부분**(일부 필드·흐름 없음) / **없음**. 조치: **서버 추가**(S1) / **클라이언트만**(P8 shared 규칙·앱·웹) / **불필요** / **사용자 결정**. 공백 ID(G·D)는 아래 요약 표와 같다.

## 1. 화면·흐름별 대조

### 1.1 첫 시작·계정·로그인

| 화면/흐름 | 필요한 동작 | 필요한 API·필드 | 현재 | 근거 | 조치 |
|---|---|---|---|---|---|
| welcome·today(비로그인) | 로컬 알람만 | — | 있음(서버 불필요) | — | 불필요 |
| 계정 생성(Google) | 연령 확인 없이 계정 생성(PRD 개정 9, 이전: 16+ 자기 확인) | `POST /account/enroll` 정책 버전(연령 필드 없음, 이전 앱의 `age16Confirmed`는 기록만) | 있음 | `Routes:186`, `Accounts:122` | 불필요 |
| migrate | 고른 로컬 알람만 이전 | `POST /imports`(importId·localAlarmId 멱등) | 있음 | `Routes:274` | 불필요 |
| Android 기기 로그인 | 설치 등록·세션 | `POST /devices` → `DeviceLoginResponse` | 있음 | `Routes:230` | 불필요 |
| 6번째 기기(device-limit) | 받기 꺼진 채 로그인 → 다른 기기 끄기 → 이 기기 켜기 | `POST /devices`(`alarmEnabled=true`면 422 `DEVICE_LIMIT_EXCEEDED`), 재시도 `alarmEnabled=false` → `PATCH /devices/{id}` | 있음(2단계 호출) | `Accounts:240`, `Accounts:391` | 클라이언트만: 422면 `alarmEnabled=false`로 다시 등록하고 한도 카드를 표시 |
| 웹 로그인(W1) | 토큰 교환 → HttpOnly 쿠키·CSRF | `POST /sessions/web`, `GET /sessions/csrf`, 쓰기 `X-CSRF-Token`+Origin | 있음 | `Routes:252-264`, `Routes:131-144` | 서버 설정만 S1(§1.7 `__Host-`·Origin `https://larmu.app`) |
| 재인증 | 권리 API 앞 | `POST /sessions/reauth` → `validUntil`(auth_time+10분) | 있음 | `Routes:265`, `Accounts:72` | 불필요 |
| 로그아웃 | 철회를 먼저 보내고 세션 철회, 토큰 없이 재시도 | `POST /sessions/revoke`(멱등) | 있음 | `Routes:269` | 클라이언트만(철회 우선 순서·경고는 P8) |

### 1.2 오늘·편집·저장 결과·충돌·초안

| 화면/흐름 | 필요한 동작 | 필요한 API·필드 | 현재 | 근거 | 조치 |
|---|---|---|---|---|---|
| today 배지 | OFF·저장 대기·원격 미확인·DST·다른 시간대 | snapshot·`AlarmDto`·`EffectDto` + 로컬 원장 | 있음 | `Routes:392`, `Api:408-431` | 클라이언트만 |
| today 배지 “기기 N대 미적용”, result(그룹 미적용) | 내 다른 기기의 적용 여부 | 기기별·알람별 적용 상태(저장 대기→서버 저장→전달됨→적용됨/실패/꺼짐)·`appliedRevision` | **없음** — 원천(`delivery_outbox`·`delivery_acks.applied_revision`)은 있지만 조회 API가 없다 | `V2:315-351`, `Api:119-137`(DeviceDto에 적용 필드 없음) | **서버 추가 G1** |
| edit “울릴 기기” | 내 기기마다 받기·적용 상태 표시, 다른 내 기기의 binding 켜기/끄기 | 알람별 내 기기 목록(binding enabled·revision·적용 상태) | 부분 — 쓰기 `PUT /devices/{id}/alarm-bindings/{alarmId}`는 있고(내 다른 기기도 가능) snapshot은 이 기기 binding만 준다 | `Routes:247`, `Alarms:372-381`, `Api:413` | **서버 추가 G1**(같은 응답에 binding 포함) |
| edit 저장(온라인) | `baseRevision` CAS | `PATCH /alarms/{id}` `{title, schedule, baseRevision}` → 409 `REVISION_CONFLICT`+`currentRevision` | 있음 | `Routes:346`, `Alarms:207` | 불필요 |
| conflict(409 3-way) | base / 내 초안 / 최신 비교, 최신 rev의 “누가·언제” | 409 본문 또는 재조회에 최신 정의 전체, `updatedAt`, 수정자 | 부분 — 409에는 `currentRevision`만 있다. 최신 정의는 `GET /alarms/{id}`로 다시 받아야 하고 `AlarmDefinitionDto`에 `updatedAt`·수정자가 없다 | `Api:22-28`, `Http:36`, `Msg:90-98` | **서버 추가 G2**(409에 `latestAlarm` 선택 필드, 정의에 `updatedAt`). 수정자 이름은 **D5 → (a)**(Flyway, S1-b) |
| conflict 비교 규칙 | 겹친 필드만 선택, 기본 최신 | — | — | — | 클라이언트만(P8 `DefinitionMerge.threeWay`, fixture) |
| draft(오프라인 그룹 초안) 재전송 | 원래 base 그대로 재전송, 신규는 생성 멱등 | 기존: `PATCH` 원래 `baseRevision`. 신규: `POST /alarms` + 같은 `Idempotency-Key`(receipt 30일) | 있음 | `Routes:336-349`, `Routes:147-153` | 클라이언트만(초안 원장 P8) |
| draft 거절 사유 | 강등·탈퇴·삭제·보관을 구분 | 403 `ROLE_REQUIRED` / 404(멤버 아님) / 410 `ALARM_DELETED` / 422 `GROUP_ARCHIVED` / 409 | 있음 | `Alarms:126-135`, `Alarms:183-187` | 클라이언트만(코드 → “전송 거절 · 초안 보관” 문구 매핑) |
| 그룹 알람 삭제(온라인 전용) | revision 확인 삭제 | `DELETE /alarms/{id}?baseRevision=` | 있음 | `Routes:350-354` | 불필요 |
| 저장 실행 취소 | 최신 revision에서 되돌리기 | 같은 `PATCH`/`PUT participation`(새 base) | 있음 | — | 클라이언트만 |
| 개인 알람 이름 칩(이관 1) | 편집기 저장 경로로 통일 | `PATCH /alarms/{id}` | 있음 | — | 클라이언트만 |
| result “다음 날짜/시각” | 서버 계산 표시(웹) / 로컬 계산(앱) | `GET /alarms/{id}/plan`, `GET /today` | 있음 | `Routes:355-363` | 불필요 |

### 1.3 참여·동의·철회 outbox

| 화면/흐름 | 필요한 동작 | 필요한 API·필드 | 현재 | 근거 | 조치 |
|---|---|---|---|---|---|
| consent(2단계) 켜기 | 명시 동의 + 최신 CAS | `PUT /alarms/{id}/participation` `consentConfirmed=true`, `baseRevision` → 422 `CONSENT_CONFIRMATION_REQUIRED` / 409 | 있음 | `Routes:364`, `Alarms:303`, `Alarms:312` | 불필요 |
| 동의 철회(①) | base 없이 멱등, 대기 effect 취소 | `POST /alarms/{id}/consents/revoke` `{type}` → `ParticipationDto`(새 epoch·revision) | 있음 | `Routes:368`, `Alarms:340-355` | 클라이언트만(outbox `CONSENT_REVOKE` 있음) |
| 오프라인 재동의 → 재연결 CAS | 철회를 먼저 보낸 뒤 임시 동의를 서버 최신과 CAS. 거절이면 서버 snapshot 값·epoch를 채택 | 409와 함께 서버 최신 participation | 부분 — CAS는 participation `revision` 단위다. 409에는 `currentRevision`만 있어 채택하려면 `GET /alarms/{id}`가 한 번 더 필요하다. **주의:** 같은 기기의 철회 전송(종류마다 revision+1)과 다른 기기의 binding 변경(participation revision+1)도 revision을 올리므로 그대로 보내면 재동의가 항상 409가 된다 | `Alarms:303`, `Alarms:376-377`, `shared/src/commonMain/kotlin/app/larmu/shared/domain/Consent.kt:56-70` | 클라이언트만(P8 규칙: 철회 응답의 `revision`이 `R0 + 실제로 바뀐 종류 수`와 같을 때만 그 응답을 새 base로 삼고, 아니면 거절로 처리 → fixture) + **서버 추가 G2**(participation 409에 `participation` 선택 필드). binding 변경까지 거절 사유로 칠지는 **D6 → (a) 유지** |
| 편집 중 외부 철회 반영 | 즉시 OFF | `CONSENT_CHANGED` 이벤트 | 있음 | `Alarms:350`, `Msg:217` | 클라이언트만 |
| 참여 켜기/끄기·범위·스누즈 간격 | 본인 설정 | `PUT participation`(전체 교체·`baseRevision`) | 있음 | `Api:292-301` | 클라이언트만(오프라인 opt-out은 FR-008상 로컬 즉시, 전송은 재연결 후) |
| 기기 수신 끄기(②) outbox | base 없이 끄기, 재시도 안전 | `PATCH /devices/{id}` `{alarmEnabled:false}`(base 없음, 멱등) | 있음 | `Routes:235`, `Accounts:384-405` | 클라이언트만(outbox `DEVICE_RECEIVE_OFF`, P8) |
| 다른 기기 끄기 → 그 기기 반영 | “연결되면 꺼요”: 대상 기기가 꺼짐을 알고 예약을 지움 | 대상 기기에 가는 이벤트 | **없음** — `updateDevice`는 이벤트를 내지 않고, 꺼진 기기는 푸시 대상에서도 빠진다(`d.alarm_enabled`). 대상 기기는 snapshot의 `device.alarmEnabled`로만 알 수 있다 | `Accounts:384-405`, `Events:103` | **서버 추가 G4** + 클라이언트(재연결 때 `GET /devices`로 자기 `alarmEnabled` 확인) |
| 응답 공개 끄기(③) outbox | base 없이 끄기 | `PUT /groups/{id}/members/me/sharing` `shareResponse=false`(끄기는 base 무시) | 있음 | `Groups:302-306` | 클라이언트만(outbox `SHARE_OFF`, P8) |
| 응답 공개 켜기 | 설명 대화상자 뒤 CAS | 같은 경로 `shareResponse=true`+`baseShareRevision` → 409 | 있음 | `Groups:306` | 불필요 |

### 1.4 함께·그룹·멤버·초대

| 화면/흐름 | 필요한 동작 | 필요한 API·필드 | 현재 | 근거 | 조치 |
|---|---|---|---|---|---|
| together | 그룹 목록·내 역할·공개 여부·한도 | `GET /groups` → `GroupList{groups, groupLimit}` | 있음 | `Routes:286`, `Api:184-207` | 불필요 |
| together “받은 초대” | 열어 본 초대 링크 목록 | — | 서버 모델 없음(초대는 링크로만 존재) | — | 클라이언트만(로컬에 연 링크 보관) |
| group-new | 이름·**구슬 색**·**표시 이름**, 10개 한도 422 | `POST /groups {name}` → 422 `GROUP_LIMIT_EXCEEDED` | 부분 — 색·그룹별 표시 이름 필드가 없다 | `Api:178`, `Groups:88-101`, `V2:78-85` | 색 **D2 → (a) 서버 저장**, 표시 이름 **D3 → (b)** 계정 표시 이름(`PATCH /account/profile`) 편집 + “모든 그룹에 같은 이름” 안내 |
| group 상세 응답 행 | 공개 멤버만 + “N명 비공개”, 업데이트 시각 = 공개 응답 시각의 최댓값 | `GET /groups/{id}/occurrences` 멤버별 응답 시각, 회차별 공개 갱신 시각 | 부분 — `MemberStatusView`에 응답 시각이 없어 업데이트 시각을 만들 수 없다. 비공개 참여자도 `userId`·`displayName`이 담긴 채 `visible=false`로 내려온다 | `Api:350-367`, `Alarms:454-478` | **서버 추가 G5**(`respondedAt`·`publicUpdatedAt`). 비공개 행 제거는 **D4 → (a)**(`hiddenCount`만) |
| group “그룹 명령 보낸 사람”(공개일 때만 이름) | 발신자 식별 | `EffectDto.actorUserId`(공개일 때만 채움) | 있음(회차·snapshot) | `Events:215`, `Msg:162` | 클라이언트만(그룹 멤버 이름과 연결) |
| members(멤버와 역할) | 역할·가입일, 역할 변경(Owner만) | `GET /groups/{id}` → `GroupDetail`, `PATCH /groups/{id}/members/{uid} {role}` → 403 `OWNER_REQUIRED` | 있음 | `Routes:287`, `Routes:312`, `Groups:217-238` | 불필요 |
| leave-owner·delete 자동 승계 대상 | 나가면 누가 소유자가 되는지(D1 자동 승계, 나가기·삭제 흐름에서만) | Owner 전용 `GET /groups/{id}/succession-preview`(설계 당시 `GroupDto.autoSuccessorUserId?`) | **없음** — 지금은 사전 동의(`successorConsent`) 모델이라 본인 동의 값만 `GroupDto`에 있다 | `Api:194`, `Api:198-203` | **서버 추가 G9**(교체) |
| leave-owner 나가기(자동 승계)·다른 멤버에게 넘기고 나가기, members 직접 넘기기(즉시) | Owner 탈퇴 = 자동 승계 또는 고른 사람, 직접 넘기기 = 수락 없이 즉시 | `DELETE /groups/{id}/members/me`(`successorUserId?`), `PATCH /groups/{id}/members/{uid} {role: OWNER}` | **없음** — 서버는 “상대가 미리 `successorConsent`를 켬 → Owner가 `role=OWNER` 지정” 모델이다(아니면 422 `SUCCESSOR_CONSENT_REQUIRED`), Owner 탈퇴는 다른 멤버가 있으면 409 | `Routes:308-315`, `Groups:226-230`, `Groups:247-256` | **D1 → 자동 승계**, **서버 추가 G9**(교체) |
| leave-owner “보관하고 나가기” | 다른 멤버가 있어도 보관 후 나가기 | Owner 보관 탈퇴 | **없음** — 다른 멤버가 있으면 409 `OWNER_TRANSFER_REQUIRED`, 보관은 혼자 남았을 때만 | `Groups:247-256` | **서버 추가 G7** |
| 멤버 나가기 | 탈퇴·새 epoch | `DELETE /groups/{id}/members/me` | 있음 | `Routes:316` | 불필요 |
| owner-new(넘겨받은 사람) | “이 그룹의 소유자가 되었어요” 알림·배너 + 다른 멤버에게 넘기기 | 역할 변경 신호 + 원인(`ownerChange`) | **없음**(`updateRole`은 이벤트 없음) | `Groups:217-238` | **G10**(`ROLE_CHANGED`) + **G9b** |
| 초대 링크 만들기(앱 공유 시트·웹) | 토큰 1회 반환 | `POST /groups/{id}/invites {ttlHours, maxUses}` → `InviteCreated{inviteId, token}` | 있음 | `Routes:292`, `Groups:128-140` | 클라이언트만(링크 형식 아래 주의 1) |
| 초대 링크 열기·폐기, 웹 초대 목록 | 살아 있는 초대 보기·폐기 | `GET /groups/{id}/invites`(토큰 없이 id·만료·사용 수·만든 사람) | **없음** — 폐기 `DELETE /invites/{id}`는 있지만 inviteId를 만든 기기만 안다 | `Routes:304`, `Groups:142-148` | **서버 추가 G8** |
| invite 미리보기 | 그룹·초대자·멤버 수·만료, 가입 여부, 알람 개수·구슬 색(S1-d8, 정의는 없음) | `POST /invites/preview {token}` → `InvitePreview` / 404 `INVITE_NOT_FOUND` / 410 `INVITE_EXPIRED` / 429 | 있음(로그인 필요) | `Routes:296`, `Api:225-231`, `Groups:161-181` | 불필요 |
| invite 수락 | 서버만 멤버십 생성, 참여 OFF | `POST /invites/accept` → `GroupDto` / 410 `INVITE_EXHAUSTED` / 422 `GROUP_FULL`·`GROUP_LIMIT_EXCEEDED` | 있음 | `Routes:300`, `Groups:183-213` | 불필요(PRD 7.2 “수락은 재인증”과 다름 → **D7 → (a)** PRD 개정 6에서 문서 수정) |
| invite 거절 | 가입하지 않음 | — | 서버 상태 없음 | — | 클라이언트만(로컬 목록에서 제거) |
| invite 가입 직후 “모두 꺼짐 → 선택” | 그룹 알람 목록과 참여 켜기 | `GET /alarms`(가입 그룹 알람 포함) + `PUT participation` | 있음 | `Alarms` `list`, `Routes:340` | 불필요 |
| 그룹 이름 변경 | Owner/Admin CAS | `PATCH /groups/{id} {name, baseRevision}` | 있음 | `Routes:288`, `Groups:116-125` | 불필요 |

### 1.5 울림·기록

| 화면/흐름 | 필요한 동작 | 필요한 API·필드 | 현재 | 근거 | 조치 |
|---|---|---|---|---|---|
| ring·ring-multi 그룹 해제/스누즈 | 행동 접수·fan-out 요약 | `POST /occurrences/{id}/actions` → `ActionResponse.fanOut`, 웹 403 `WEB_ACTION_NOT_SUPPORTED` | 있음 | `Routes:372-378`, `Api:388-397` | 불필요 |
| 실행 보고·ACK | 울림 보고·적용 ACK | `POST /sync/acks` | 있음 | `Routes:396-401` | 불필요 |
| history | 30일 본인 응답·스누즈·미확인, 중복 1회 | `GET /history/me` → `HistoryItem{status, source, ownState, appliedEffects}` | 있음 | `Routes:379`, `Alarms:482-502` | 클라이언트만(이 기기 로컬 기록과 합치기·중복 제거) |
| history “그룹 명령 적용” 발신자(공개일 때만) | 받은 effect의 공개 발신자 | `HistoryItem`의 effect별 `actorDisplayName?` | 부분 — `appliedEffects`는 종류만 있다 | `Api:372-381` | **서버 추가 G13** |
| history “자동 종료”(다른 내 기기) | 기기 실행 결과 | `device_executions` 요약 | 부분 — 서버에 저장은 되지만 기록 API에 없다. 이 기기 결과는 로컬 원장에 있다 | `Alarms:499` | 클라이언트만(MVP는 이 기기 로컬 기록, 다른 기기 결과는 범위 밖) |

### 1.6 설정·기기·내 데이터·삭제

| 화면/흐름 | 필요한 동작 | 필요한 API·필드 | 현재 | 근거 | 조치 |
|---|---|---|---|---|---|
| settings 언어·지역 형식·시간대·12/24 | 계정 설정 CAS | `PATCH /account/preferences`(`baseRevision`=`profileRevision`) | 있음 | `Routes:191`, `Api:68-75` | 불필요 |
| settings 주 시작·테마·볼륨 키 | 기기 설정 | — | 서버 필드 없음 | — | 클라이언트만(앱 `app_preference`, 웹 localStorage. 주 시작 기본값은 `formatLocale`에서 계산) |
| settings 표시 이름 | 본인 정정 | `PATCH /account/profile` | 있음 | `Routes:195` | 불필요 |
| settings 그룹별 응답 공개·원격 허용 목록 | 목록 조회 | `GroupDto.shareResponse`, `AlarmDto.participation` | 있음 | `Api:184-195`, `Api:263-268` | 클라이언트만 |
| devices 목록·n/5 | 기기·사용 수·한도·이 기기 | `GET /devices` → `DeviceList{devices, activeAlarmDevices, alarmDeviceLimit}`, `current` | 있음 | `Routes:234`, `Api:119-137` | 불필요 |
| devices 기기 이름(“Galaxy A40”) | 사람이 읽는 이름 | `DeviceRegistration`/`DeviceDto` `displayName`(모델명) | **없음** | `Api:85-134`, `V2:31-45` | **서버 추가 G3**(Flyway 1열) |
| devices “최근 연결”·90일 비활성 | 마지막 접속 | `DeviceDto.lastSeenAt`(인증 때마다 갱신), 90일 자동 꺼짐 | 있음 | `Accounts:320`, `Api:131` | 불필요 |
| devices 적용 상태·실패 “다시 보내기” | 기기별 적용 요약·재전송 | G1 + 대상 기기에 재동기화 힌트 | **없음** | — | **서버 추가 G1·G12** |
| devices 켜기 | 플랜 한도(무료 3대, 개정 8 — 이전 5대) | `PATCH /devices/{id} {alarmEnabled:true}` → 422 `DEVICE_LIMIT_EXCEEDED`, 웹 기기 422 `WEB_CANNOT_RECEIVE_ALARMS` | 있음 | `Accounts:388-392` | 불필요 |
| devices 제거 | 기기 철회 | `DELETE /devices/{id}` | 있음 | `Routes:239` | 불필요 |
| data 계정 데이터 열람 | 재인증 후 본인 데이터 | `GET /account/data` → `AccountData` | 있음 | `Routes:199`, `Api:462-470` | 불필요 |
| data 내보내기 | 재인증 → 처리 중 → 완료(파일)/실패, **완료부터 15분 미만만 다시 받기** | `POST /account/export` 202 → `GET /account/export/{jobId}` 202(`JobStatus`)/200(파일)/410 `EXPORT_EXPIRED`, `JobStatus.expiresAt` | 부분 — 다운로드 수명이 **1시간**이고 `JobStatus`에 만료 시각이 없다. `FAILED`도 202로 온다. 다운로드에도 10분 재인증이 필요해 “15분 안 다시 받기”가 10분 뒤에는 401 `REAUTH_REQUIRED`가 된다 | `Rights:98-117`, `Routes:207-214`, `Api:498-504`, `Accounts:72` | **서버 추가 G6**(15분·`expiresAt`·실패 응답 상태). 재인증 창 정합은 **D8 → (b)** 10~15분 다시 받기는 재인증 |
| delete 계정 삭제 4단계 | 접수 ✓ · 접근 철회 ✓ · 서버 삭제(7일 이내) · 꺼진 기기 정리(연결되면) | `POST /account/deletion` 202 `statusToken` → `GET /account/deletion/{jobId}`(`X-Deletion-Token`) `steps=REVOKED,SERVER_DATA_DELETED,AUTH_ACCOUNT_DELETED` | 있음 — 단계 이름이 화면과 1:1은 아니다 | `Routes:215-225`, `Rights:150-222` | 클라이언트만(접수=job 존재, 7일 기한=`requestedAt`+7일, 꺼진 기기 정리=로컬 문구) |
| delete 소유 그룹 승계 선택 | 그룹마다 “소유권이 △△님에게 넘어가요. 다른 사람을 고를까요?”(고르지 않으면 자동, 대상 없으면 보관) | `succession-preview`, `POST /account/deletion {successors?}` | 부분 — 삭제 요청에 승계자 지정이 없고 삭제 승계도 사전 동의 모델 | `Rights:150-222` | **G9**(교체) |
| 이 기기 데이터 삭제·로컬 내보내기 | 로컬만 | — | 서버 불필요 | — | 클라이언트만 |

### 1.7 웹 전용(M5)

| 화면/흐름 | 필요한 동작 | 필요한 API·필드 | 현재 | 근거 | 조치 |
|---|---|---|---|---|---|
| web(표) 열 `시각·이름·다음·적용·참여` | 알람별 다음 울림(서버 계산)·적용 요약·내 참여 | 여러 알람의 projection 한 번에 | 부분 — `GET /today`는 **참여 중인 알람만, 24시간 안**이고 `GET /alarms/{id}/plan`은 알람마다 따로 불러야 한다. 적용 요약은 없음 | `Alarms:426-432`, `Routes:355` | **서버 추가 G11**(집계 projection), 적용은 G1 |
| web-cal(주간 캘린더) | 한 주의 모든 회차 | 같은 집계 projection(기간 ≤31일) | 부분(알람마다 plan N회 호출로 대체 가능) | `Routes:355-359` | **G11** |
| web-peek 열기·저장·409 | 연 때의 revision으로 조건부 저장, 409 비교 대화상자 | `GET /alarms/{id}`, `PATCH`, 409 최신 | 부분(1.2 conflict와 같음) | `Routes:345-349` | **G2** |
| web-peek 기기별 적용 표·다시 보내기 | 내 기기별 상태 | G1·G12 | **없음** | — | **G1·G12** |
| web-peek 범위·동의 | 범위·수신 동의 읽기 전용, 철회(끄기)만, 켜기는 “앱에서 켜세요” | `consents/revoke`(웹 세션 허용) | 있음 | `Routes:364-371` | **D9 → (a)**(m4-m5-plan W4 갱신, 서버는 S1에서 켜기 403 추가) |
| web-groups(현황) | 그룹 알람 회차·공개 응답·업데이트 시각 | `GET /groups/{id}/occurrences?date&displayZoneId&formatLocale&hourCycle` | 부분(1.4 group과 같음) | `Routes:324-331` | **G5**·**D4** |
| web-members 역할 메뉴·소유권 넘기기 대화상자 | 역할 변경, 소유권 즉시 넘기기 | `PATCH /groups/{id}/members/{uid}` | 역할 있음, 즉시 넘기기는 1.4 | `Routes:312` | **D1**·**G9**(교체) |
| web 그룹 알람 탭 | 그룹 알람 목록·적용 요약 | `GET /alarms` 그룹으로 거르기 + G1 | 부분 | `Routes:340-344` | 클라이언트만 + G1 |
| web 초대 | 만들기·목록·폐기 | 1.4 | 부분 | — | **G8** |
| web-devices `기기·받기·적용·최근 연결` | | `GET /devices`·`PATCH` + G1 | 부분 | — | **G1·G3** |
| web 계정·데이터 | 내보내기·삭제 재인증 → 진행 | 1.6과 같음 | 부분 | — | **G6** |
| 웹 해제/스누즈(개정 7로 바뀜) | 본인 SELF 해제·스누즈는 허용(온라인·CSRF), GROUP 요청 0·서버 403, 실행 ACK 403 | `actions`(웹 SELF만)·`sync/acks` 403 `WEB_ACTION_NOT_SUPPORTED` | 부분 — 지금은 웹 `actions` 전부 403(`requireAndroidActor`) | `Routes:372-378`, `Routes:396-399`, `Actions.kt:66` | **서버 추가 S1-c C2**(웹 SELF만 열기), acks 403 유지(C3) |
| 웹 보조 울림 회차 목록(개정 7) | 탭이 열려 있을 때만 울리기 위한 다가올 회차·내 상태 | `GET /ring-plan` → `RingPlanResponse{serverNow, generatedAt, cursor, from, to, truncated, items}`, 항목 `RingPlanItem{occurrenceId, alarmId, scheduleVersion, plannedAt, expiresAt, lateRingUntil, title, scope, groupId?, localLabel, ownState, snoozeUntil?, snoozeCount, remoteSnoozeCount, memberRevision, snoozeMinutes, dismissScope, snoozeScope, remoteStopped?}` | **없음** | — | **서버 추가 S1-c C1**(새 DTO, Flyway 없음) |

### 1.8 실시간 갱신(SSE `GET /events`)

현재 보내는 것(`Routes:405-470`): `retry: 15000`, `event: envelope`(사용자 원장 이벤트, `id`=eventSeq, `Last-Event-ID`/`cursor`로 이어 받기, 하한보다 오래되면 410 `FULL_SYNC_REQUIRED`), `event: group` `{"kind":"GROUP_STATUS"}`(비영속 힌트, `notifyGroup` 때), `event: session-revoked`, 15초 heartbeat, 사용자당 3개 초과 시 429 `SSE_LIMIT`.
envelope 종류(`Msg:50-62`): `ALARM_UPSERT`, `ALARM_DELETE`, `MEMBER_STATE_CHANGED`, `STOP_OCCURRENCE`, `SNOOZE_OCCURRENCE`, `CONSENT_CHANGED`, `REMOTE_EFFECT_REVOKED`, `SHARING_CHANGED`, `SESSION_REVOKED`, `PARTICIPATION_CHANGED`, `SYNC_FETCH_HINT`.

| 화면이 기다리는 변화 | 현재 신호 | 판정 | 조치 |
|---|---|---|---|
| 알람 정의 변경·삭제(오늘·표·피크·409 재비교) | `ALARM_UPSERT`/`ALARM_DELETE` | 있음 | — |
| 내 동의·참여·공개 변경(다른 기기) | `CONSENT_CHANGED`·`PARTICIPATION_CHANGED`·`SHARING_CHANGED` | 있음 | — |
| 그룹 현황 응답 변화(공개 멤버) | `group` 힌트(행동·ACK·공개·참여 변경 때 `notifyGroup`) | 있음 | — |
| 새 멤버 가입·탈퇴 | 탈퇴는 `notifyGroup`(`Groups:297`), **가입(`accept`)은 신호 없음** | 부분 | **G10** |
| 역할 변경·Owner 이전(대상 멤버의 편집 권한·초안 거절 판정) | **없음**(`updateRole`은 이벤트도 `notifyGroup`도 없음) | 없음 | **G10** |
| 그룹 이름 변경 | **없음** | 없음 | **G10** |
| 초대 생성·폐기(웹 초대 목록) | **없음** | 없음 | **G10**(G8과 함께) |
| 내 기기 목록·받기 켜기/끄기·적용 상태(기기 화면·웹 기기) | 기기 제거·로그아웃 때 `notifyUser`만, 사용자 스트림에 기기 이벤트 없음 | 없음 | **G10**(`event: user` `{"kind":"DEVICES"}` 비영속 힌트) + G4 |
| 내보내기 완료 | 없음 | 없음 | 불필요(202 폴링) |

## 2. 요약

### 2.1 서버 추가 항목(확정 13개 + D1 결정분 G9b, 2026-10-22 G9 교체)

규모: S ≤1일, M 2~4일. “계약”은 shared `protocol/Api.kt`·`Messages.kt`에 **선택 필드로만** 추가한다(서버 strict / 클라 tolerant, worklog.md 호환 규칙, [ADR 0005](adr/0005-protocol-compatibility.md)). Flyway가 필요한 항목은 사용자 승인 대상이다.

| ID | 우선 | 규모 | 내용 | 계약 변경 | Flyway | 쓰는 화면 |
|---|---|---|---|---|---|---|
| G1 | P0 | M | **기기별 적용 상태 projection**: `GET /alarms/{id}/devices` → 내 기기마다 `{deviceId, displayName?, platform, alarmEnabled, binding{enabled, revision}?, applyState(PENDING/SENT/APPLIED/FAILED/OFF), appliedRevision?, updatedAt?}`. `GET /devices`의 각 기기에 `pendingAlarms`·`failedAlarms` 요약. 원천은 `sync_events`(aggregate)×`delivery_outbox`×`delivery_acks`. 본인 기기만 | 새 DTO 2개 + `DeviceDto` 선택 필드 | 없음(조회만, 필요하면 인덱스) | today·edit·result·devices·readiness·web 표/피크/기기 |
| G2 | P0 | S | **409 본문 보강**: `ApiError.latestAlarm: AlarmDto?`(알람 PATCH/DELETE 409), `ApiError.participation: ParticipationDto?`(participation 409). `AlarmDefinitionDto.updatedAt?`(테이블에 이미 있음) | `ApiError`·`AlarmDefinitionDto` 선택 필드 | 없음 | conflict·draft·consent CAS·web-peek |
| G4 | P0 | S | **다른 기기 끄기 통지**: `alarmEnabled=false`가 되면 끄기 직전에 대상 기기에 `SYNC_FETCH_HINT(reason=DEVICE_DISABLED)`를 그 기기에만 푸시하고 `notifyUser`. 꺼진 기기는 이후 푸시 대상이 아니므로 순서가 중요하다 | 없음(reason 값만) | 없음 | devices·web-devices·I3 |
| G5 | P0 | S | **공개 응답 시각**: `MemberStatusView.respondedAt?`(visible일 때만), `GroupOccurrenceDto.publicUpdatedAt?`(공개 응답 최댓값, 나는 공개일 때만) | 선택 필드 2개 | 없음 | group·web-groups |
| G6 | P0 | S | **내보내기**: 다운로드 수명 1시간 → 15분, `JobStatus.expiresAt?`, `FAILED`는 202가 아닌 상태 코드(예: 200 + status=FAILED, 또는 422 `EXPORT_FAILED`)로 구분 | `JobStatus` 선택 필드 | 없음 | data·web 데이터 |
| G7 | P0 | S | **보관하고 나가기**: `DELETE /groups/{id}/members/me?archive=true`(Owner만, 다른 멤버가 있어도 `archive()` 뒤 탈퇴). 없으면 G9 자동 승계(또는 `successorUserId`) | 쿼리 파라미터 | 없음 | leave-owner |
| G8 | P0 | S | **초대 목록**: `GET /groups/{id}/invites`(Owner/Admin) → `{inviteId, expiresAt, maxUses, usedCount, revoked, creatorDisplayName?, createdAt}`, 토큰 없음 | 새 DTO | 없음 | group·web 초대 |
| G9 | P0 | M | **(교체, D1) 소유권 자동 승계·직접 넘기기·삭제 시 지정** — 이전 ‘승계 동의 노출’은 불필요. ① 판정: shared domain 순수 함수(예: `OwnershipSuccession`) — Admin 가입 순(`joined_at`) → Member 가입 순, 계정 삭제 진행 중·최근 접속 30일 이상(그 사용자 기기·웹 세션 `last_seen_at` 최댓값, 서버 설정값) 제외, 없으면 보관. fixture로 고정하고 서버만 호출 ② `DELETE /groups/{id}/members/me`: Owner면 `successorUserId?`(현재 멤버·삭제 진행 중 아님) 또는 자동 승계, `archive=true`면 보관(G7). 지금의 409 `OWNER_TRANSFER_REQUIRED` 제거 ③ `PATCH /groups/{id}/members/{uid} {role: OWNER}`: 즉시 이전(이전 Owner → ADMIN). `successorConsent` 검사·422 `SUCCESSOR_CONSENT_REQUIRED`를 없애고 `PATCH /groups/{id}/members/me`(승계 동의)·`GroupDto.successorConsent`는 서버가 무시(필드 삭제는 호환 규칙상 출시 전 정리 때) ④ `POST /account/deletion {successors?: [{groupId, userId}]}`: 지정이 그 사이 무효가 되면 자동 규칙으로 대체(삭제를 막지 않음) ⑤ 자동 승계 대상 표시: ~~`GroupDto.autoSuccessorUserId?`~~ → 구현은 Owner 전용 `GET /groups/{id}/succession-preview`((Owner, 그룹)별 24시간 유지·멤버 구성 변화 때만 재계산·사용자당 시간 20회, 열람·내보내기에 없음 — 조회마다 다시 계산하면 다른 멤버의 재접속 시각을 추적할 수 있어서, s1-verification 4·6절). 화면은 나가기·삭제 흐름에서만 부르고, 실제 판정은 실시간이므로 확인 화면에 보인 사람을 지정으로 보낸다 ⑥ 새 Owner에게 `SYNC_FETCH_HINT(reason=ROLE_CHANGED)`·`notifyGroup`(G10) | `GroupDto`·탈퇴·삭제 요청 선택 필드 | 없음 | leave-owner·members·owner-new·delete·web-members·web 계정 |
| G10 | P0 | S | **SSE·동기화 힌트 보강**: `accept`·`updateRole`·`update`·초대 생성/폐기에 `notifyGroup`. 역할이 바뀐 멤버에게는 `SYNC_FETCH_HINT(reason=ROLE_CHANGED)`(편집 가능 여부·초안 판정용). 기기 변화는 `event: user {"kind":"DEVICES"}` 비영속 힌트 | `SyncFetchHint.reason` 값 + SSE 이벤트 이름 | 없음 | 함께·members·devices·web 전반 |
| G3 | P1 | S | **구현됨(S1-b)** **기기 이름**: `DeviceRegistration.displayName?`·`DeviceUpdate.displayName?`·`DeviceDto.displayName?`(모델명, 1~40자). 지우는 요청 없음(null = 변경 없음), 웹 행은 로그인 때 이름 없음 | 선택 필드 3개 | **1열** | devices·edit·result·web-devices |
| G11 | P1 | S | **구현됨(S1-b)** **일정 집계 projection**: `GET /plan?from&to&displayZoneId&formatLocale&hourCycle`(≤31일, 내 개인 알람 + 가입 그룹 알람 전체, 회차마다 `optedIn`). 항목 상한·`truncated`는 S1-c 계약 창으로 넘김 → **S1-c**: 2,000항목, 넘으면 응답 `to`를 당김(`truncated` 필드 없음, s1-verification 12절) | 새 응답 DTO(`PlanOccurrenceDto` 재사용) | 없음 | web 표 ‘다음’·web-cal |
| G12 | P1 | S | **구현됨(S1-b)** **다시 보내기**: `POST /devices/{id}/resync`(본인 기기에 `SYNC_FETCH_HINT(reason=RESYNC)` 재발행, rate limit) → 204, 기기당 10분 3회(429) | 없음 | 없음 | devices·web-peek 실패 행 |
| G13 | P1 | S | **구현됨(S1-b)** **기록의 그룹 명령 발신자**: `HistoryItem.effects?: [{type, actorDisplayName?}]`(이미 있는 `visibleActorId` 기준, 공개일 때만). 구현은 더 엄격: 지금도 공개 중·둘 다 현재 멤버·계정 활성일 때만, 내보내기에서 이름 제외 | 선택 필드 | 없음 | history |
| G9b | P1 | S | **구현됨(S1-b)** 현재 Owner에게만, 나가기·계정 삭제의 고른 후계자도 `TRANSFER`, 이름은 이전 Owner 계정이 활성일 때 현재 이름(D5 원칙의 예외, 문구 확정 때 재검토), 내보내기에서 이름 제외. **(D1) 새 Owner 배너의 원인**: `GroupDto.ownerChange?{at, reason: AUTO_LEFT/AUTO_DELETED/TRANSFER, fromDisplayName?}`(이전 Owner가 계정을 삭제했으면 이름 없음). 앱이 이 값이 새로우면 로컬 알림·“이 그룹의 소유자가 되었어요” 배너. 그 전에는 역할이 OWNER로 바뀐 것만 보고 원인 없는 배너 | 선택 필드 | **3열**(`groups.owner_changed_at`·`owner_change_reason`·`previous_owner_id`) | owner-new·web 그룹 |

결정으로 생긴 서버 항목(위 표 밖): D2(a) `groups.color` 0~5·`GroupCreate/Update/Dto.color`(S, Flyway 1열), D4(a) 비공개 행 제외 + `GroupOccurrenceDto.hiddenCount`(S, G5와 함께), D5(a) `alarms.updated_by` + `AlarmDefinitionDto.updatedByDisplayName?`(S, Flyway 1열). D3·D6·D7·D8·D9는 서버 변경 없음.

### 2.2 사용자 결정(서버 추가 여부가 결정에 달린 것 4개 + 정책 5개) — 2026-10-22 결정 완료

결정 결과는 [PRD 개정 6](PRD-SRS.md)(3.1 그룹 소유권·FR-006·4·5.3·7.1·7.2·8절)과 README(지금 worklog.md) 결정 기록에 반영했다. D1은 두 선택지 모두 아닌 **자동 승계** 모델로 정했다.

| ID | 질문 | 선택지 | 권장 | 결정(2026-10-22) |
|---|---|---|---|---|
| D1 | Owner 승계: 시안은 “요청 → 상대 수락 → 이전”(대기 표시), 서버는 “상대가 미리 동의 → Owner가 지정” | (a) 서버 추가: 승계 요청 테이블·`POST/DELETE /groups/{id}/ownership-transfer`·대상의 accept/decline·만료·`GroupDto.pendingTransfer`·대상에게 이벤트(M, Flyway) (b) 화면 축소: 후보를 `successorConsent=true` 멤버로 제한하고(G9), 설정에 “승계 미리 동의” 스위치, 대기 상태 없음 | **(b)로 MVP**. FR-006 “동의받은 소유권 이전”을 충족하고 계정 삭제 승계와 같은 모델이다. (a)는 출시 후 | **자동 승계**(새 모델): Owner가 나가거나 계정을 삭제하면 Admin 가입 순 → Member 가입 순(계정 삭제 진행 중·최근 접속 30일 이상 제외, 30일은 제안값), 대상이 없으면 보관. 새 Owner에게 알림 + 바로 “다른 멤버에게 넘기기”. Owner의 직접 넘기기는 고른 멤버에게 즉시(받은 사람도 다시 넘길 수 있음). 계정 삭제 흐름에서 그룹마다 승계자를 고를 수 있고 고르지 않으면 자동 규칙. 사전 동의 스위치·요청-수락·대기 상태 없음. PRD FR-006 “동의받은 이전”을 이 모델로 수정(거절 대신 즉시 다시 넘기기 권리). 서버는 **G9(교체)**·G9b |
| D2 | 그룹 구슬 색 | (a) 서버 `groups.color`(0~5)·`GroupCreate/Update/Dto.color`(S, Flyway) (b) groupId 해시로 클라이언트에서 계산(만든 사람이 고를 수 없음) | **(a)**. 앱·웹·다른 기기가 같은 색을 보여야 한다 | **(a)** 서버 저장 0~5(S1-b Flyway 묶음) → **구현됨(S1-b)** |
| D3 | 그룹별 표시 이름(group-new·초대 수락 입력칸) | (a) 서버 `memberships.display_name`(M, Flyway, 그룹 현황·멤버·발신자 이름이 모두 바뀜) (b) 화면 축소: 입력칸이 계정 표시 이름(`PATCH /account/profile`)을 고치고 “모든 그룹에 같은 이름” 안내 | **(b)** | **(b)** 그룹별 표시 이름 없음. 입력칸은 계정 표시 이름 편집 + “모든 그룹에 같은 이름” 안내(서버 변경 없음) |
| D4 | 비공개 참여자 행: 지금은 `visible=false`인 채 `userId`·이름이 내려온다(화면이 안 그릴 뿐) | (a) 서버가 비공개 행을 빼고 `hiddenCount`만 보냄(S, 계약 변경) (b) 유지 | **(a)**. 시안 개인정보 점검(“데이터에 있어도 어디에도 그리지 않음”)을 서버에서 보장 | **(a)** 비공개 행 제외 + `hiddenCount`(S1-a, G5와 함께) |
| D5 | 409 비교 화면 최신 rev의 “누가” | (a) `alarms.updated_by` 추가 + `AlarmDefinitionDto.updatedByDisplayName?`(S, Flyway) (b) “언제”만 표시 | (a). 같은 Flyway 묶음이면 G3와 함께 | **(a)** “누가 바꿨는지” 표시(S1-b Flyway 묶음, 그 전에는 “언제”만) → **구현됨(S1-b)**: 이름은 실시간 응답(REST·409 `latestAlarm`·스냅숏)에만, 동기화 로그 제외, 작성자가 떠났거나 계정 삭제면 “언제”만 |
| D6 | participation CAS 범위: 다른 기기의 binding 변경·스누즈 간격 변경도 재동의를 거절시킨다 | (a) 유지(보수적, 클라 규칙만) (b) `ParticipationUpdate`에 `baseDismissConsentEpoch?/baseSnoozeConsentEpoch?`를 두고 동의 켜기만 epoch로 CAS(S) | (a)로 시작하고 I5에서 거절률을 보고 결정 | **(a)** 보수적 유지(I5 거절률은 계속 관찰) |
| D7 | PRD 7.2 “초대 수락은 재인증” vs 서버(재인증 없음, rate limit만) | (a) 문서를 서버에 맞춰 고침 (b) 수락에 `requireRecentReauth` 추가 | (a). 로그인 직후 흐름이라 재인증이 중복된다. README 결정 기록 | **(a)** PRD 개정 6 7.2를 서버에 맞춤(재인증 없음) |
| D8 | 내보내기 “15분 안 다시 받기” vs 다운로드 재인증 창 10분 | (a) 다운로드는 job 소유자·15분 만료만 검사(재인증은 요청 때만) (b) 10분 뒤 다시 받으려면 재인증(시안 “만료 경계에서 새 재인증” 문구와 맞음) | (b). 서버 변경 없음, 클라이언트가 401 `REAUTH_REQUIRED`를 재인증 시트로 연결 | **(b)** 10~15분 다시 받기는 재인증(서버 변경 없음, G6의 15분·`expiresAt`은 그대로) |
| D9 | 웹의 범위·수신 동의 편집: 시안 피크는 읽기 전용, m4-m5-plan W4는 편집(2단계 동의) | (a) 시안대로 읽기 전용, 철회만 허용 (b) W4대로 편집 | 사용자 결정(서버는 둘 다 지원). 결정 결과를 m4-m5-plan W4와 시안 README 중 하나에 반영 | **(a)** 웹은 읽기 전용 + 철회만, 켜기는 “앱에서 켜세요” 안내. m4-m5-plan W4·시안 README에 반영. 구현에서 서버도 Web 세션의 켜기·범위 넓히기를 403 `WEB_GRANT_NOT_SUPPORTED`로 거부(s1-verification) |

### 2.2b 웹 보조 울림 서버 항목(S1-c, PRD 개정 7·[web-ringing-plan](web-ringing-plan.md) 3절, 결정 W-D1~W-D10 확정 2026-10-22)

| ID | 우선 | 규모 | 내용 | 계약 변경 | Flyway |
|---|---|---|---|---|---|
| C1 | P0 | M | **구현됨(S1-c, [s1-verification](s1-verification.md) 12절)** **`GET /api/v1/ring-plan?from&to&displayZoneId&formatLocale&hourCycle`**: 기본 `from=now-60분`·`to=now+48시간`(최대 7일), 본인 개인 알람 + opt-in한 그룹 알람의 회차만(비참여·비활성 제외, 이미 시작된 회차는 삭제돼도 만료까지), 서버가 shared `OccurrencePlanner`로 계산, 상한 200(`truncated`). 응답에 `userId`(웹은 지금 로그인한 계정과 다르면 버림). 항목에 `ownState`·`snoozeUntil`(휴대폰 SELF 반영)과 `remoteStopped?{type: DISMISS|SNOOZE, until?}`(서버가 지금 유효하다고 본 그룹 effect, W-D1 — 웹은 적용 ACK 없음, 그룹 스누즈는 `until`에 다시 울림. effect가 나중에 철회돼도 해제·멈춤은 되돌리지 않고, 이미 받은 스누즈 `until`은 유지해 그 시각에 다시 울림 — Android 적용 결과 유지와 같음), `lateRingUntil`(+10분)·`expiresAt`(+60분). 타 멤버 정보·actor 없음. G11 `/plan`과 계산 함수 공유 | 새 DTO `RingPlanResponse`·`RingPlanItem` | 없음 |
| C2 | P0 | S | **구현됨(S1-c)** **웹 SELF action**: `requireAndroidActor` → Web 세션이면 `requestedScope == SELF_DEVICES`만 통과(CSRF 켬, `DEVICE_NOT_ALARM_ENABLED` 미적용, `clientActionAt` 허용 범위 약 5분), GROUP은 403 `WEB_ACTION_NOT_SUPPORTED`(W-D2·W-D3). 웹 SELF 규칙: **시작~만료(`expiresAt`) 사이 회차만**(미래 회차·만료 뒤는 거부), **`baseMemberRevision` 필수**. **`actionId` 공유**: 웹 리더 탭이 (회차, 스누즈 차수, 행동)마다 한 번 만들어 IndexedDB 원장에 두고 BroadcastChannel로 모든 탭에 알린다 — 다른 탭이나 재시도에서 누르면 같은 `actionId`라 서버 receipt로 한 번만 접수된다 | 없음 | 없음 |
| C3 | — | 0 | `/sync/acks` 웹 403 유지(실행·적용 ACK 없음 → `device_executions`·G1·원격 스누즈 RINGING 증거와 무관, W-D7) | 없음 | 없음 |
| C4 | — | 0 | 웹 기기 행은 지금처럼 `alarmEnabled=false`, 알람 기기 한도·G1 제외(W-D7). “이 브라우저에서 울리기”는 개정 7에서 브라우저 로컬이었으나 **개정 8(S1-d)에서 서버 등록**: `DeviceDto.ringerEnabled?`·`PUT /devices/{id}/ringer`(울림 브라우저 한도, 무료 1), 웹 세션도 플랜별(무료 1, `POST /sessions/web` 응답 `replaced[]`) — [s1-verification](s1-verification.md) 14절 | 있음(S1-d) | **V5**(S1-d) |
| C5 | P0 | S | **확인됨(S1-c, 수정 없음)** SSE 새 이벤트 없음: 웹은 `ALARM_UPSERT/DELETE`·`PARTICIPATION_CHANGED`·`MEMBER_STATE_CHANGED`·`CONSENT_CHANGED`·`REMOTE_EFFECT_REVOKED`·`STOP/SNOOZE_OCCURRENCE`·`SESSION_REVOKED` → 1초 디바운스로 C1 다시 받기. 휴대폰 SELF 행동·그룹 effect가 대상 사용자 로그에 남는지 테스트로 고정 | 없음 | 없음 |
| C6·C7 | P0 | S | **구현됨(S1-c, 웹 골든은 W 작업)** `WebContractTest` 골든에 ring-plan, 서버 테스트 `ringPlanOnlyOptedInWithOwnState`·`ringPlanUserIdAndRemoteStopped`(응답 `userId`, 유효 effect의 `remoteStopped{type, until}`, 철회 뒤 사라짐)·`webSelfActionAllowedGroupForbidden`(CSRF·GROUP 403, **미래 회차·만료 뒤 거부, `baseMemberRevision` 없으면 400, 같은 `actionId` 재전송 멱등**, SELF 후 Android STOP outbox)·`webAcksStillForbidden`·C5 이벤트 로그 고정, 기존 Web403 테스트 수정 | — | — |

규모 합계 M(약 3~5일), Flyway 없음. 의존은 **G11 계산 함수**뿐이라 S1-b와 같은 창에서 하되 S1-b의 Flyway 승인과는 무관하다(W-D10). shared DTO 추가는 P8 동결 뒤라 오케스트레이터 직렬 작업이다. 웹 W7~W13은 C1·C2 뒤.

### 2.3 주의(구현 규칙, 서버 변경 아님)

1. **초대 링크의 토큰은 URL fragment에 둔다**(`https://larmu.app/invite#<token>`). 서버 계약은 토큰을 본문으로만 받는다(`Api:221`). m4-m5-plan §1.7의 `/invite/...` 경로형이면 Caddy·Cloudflare 접근 로그에 토큰이 남는다. App Links는 경로 `/invite`만 매칭한다.
2. 재동의 CAS 규칙(1.3)은 shared 한 곳(P8)에서 fixture로 고정한다: 철회 응답 `revision == R0 + (실제로 꺼진 종류 수)`이면 그 응답을 새 base로 쓰고, 다르면 거절로 보고 서버 값을 채택한다.
3. 6번째 기기는 2단계 호출(422 → `alarmEnabled=false` 재등록)이다. 서버가 자동으로 받기를 끈 채 등록해 주지 않는다.
4. `/today`는 참여 중인 알람만 24시간 안에서 돌려준다. 웹 표의 ‘다음’에 쓰면 비참여·주간 알람이 빈다(G11 전까지 알람마다 `plan`을 부른다).

### 2.4 M4·M5 병렬 착수 전에 끝낼 서버 변경(P8/S1 범위 제안)

shared는 P8/P9 뒤 동결되므로(m4-m5-plan 2.2) **계약(DTO)은 모두 P8 창에 넣고**, 서버 구현은 S1을 둘로 나눈다.

| 묶음 | 시점 | 항목 | 이유 |
|---|---|---|---|
| P8 창(shared 계약) | P8과 함께, 병렬 착수 전 | G1·G2·G3·G5·G6·G8·G9(교체)·G9b·G11·G13의 DTO 선택 필드·새 DTO, G4·G10·G12의 `SyncFetchHint.reason` 값, D2·D4·D5 결정분(`color`·`hiddenCount`·`updatedByDisplayName`), G9의 승계 판정 순수 함수·fixture | 동결 뒤 DTO 추가는 오케스트레이터 직렬 작업이 되어 두 에이전트를 막는다. `WebContractTest` 골든·zod 스키마의 출발점 |
| **S1-a(선행 필수)** | P9 끝나기 전, A3·A4·A6·A8·W2~W5 착수 전 | **G1, G2, G4, G5, G6, G7, G8, G9(교체: 자동 승계·직접 넘기기·삭제 시 지정), G10**, D4(a) | 편집·충돌·동의 CAS·기기·그룹·데이터 화면의 상태 모델(초안 거절, 재동의 채택, 기기 적용 아이콘, 공개 업데이트 시각)이 이 필드 없이는 구현하거나 시험할 수 없다. 모두 Flyway 없이 가능 |
| S1-b(병행 가능) | M4/M5 진행 중 | **구현됨(S1-b)**(master `ad94643`, Flyway V4는 로컬·테스트만 — 운영 적용은 V3와 함께 승인 대기, [s1-verification](s1-verification.md) 11절). Flyway 1회로 묶어 승인: G3·D5(a)·D2(a)·G9b. 그 밖에 G11, G12, G13. **S1-c(웹 보조 울림 C1·C2, 2.2b)를 같은 창에서**(G11과 계산 공유, Flyway 없음) | 화면은 대체 표시(기기 이름 = 플랫폼·OS, 웹 ‘다음’ = 알람별 plan)로 먼저 갈 수 있다 |
| S1 공통(m4-m5-plan §1.7) | I4 전 | `__Host-` 쿠키·Origin `https://larmu.app`·`CF-Connecting-IP` 신뢰 1회 규칙, Caddy 정적 문서 경로 | 이번 점검 범위 밖, 계획 그대로 |

규모 합계(2026-10-22 결정 반영): S1-a는 M 2개(G1·G9) + S 7개 + D4(약 5~7일), S1-b는 S 6~7개(약 3~4일, Flyway 승인 대기 별도). 그룹 색(D2)은 Flyway 전까지 화면이 groupId 해시 색으로 대체 표시할 수 있다.
