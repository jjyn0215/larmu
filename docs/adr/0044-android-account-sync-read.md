# 0044. Android 계정 동기화 읽기: 계정 원장, 스냅샷과 증분, ACK

- 상태: 제안(R3-2 1단계, 리뷰 대기)
- 날짜: 2026-12-31
- 관련: [0043](0043-android-account-sign-in.md)(세션·401 처리·계약 시험), [0034](0034-android-app-modules.md)(모듈 경계), [0035](0035-android-inexact-alarm-beside-alarm-clock.md)·[0038](0038-android-ringing.md)(알람 코어), PRD 개정 18 6.4(동기화·복구)·7.3(봉투·ACK), `shared/fixtures/SPEC.md` 5.1·6.3, server-go `internal/service/sync.go`·`internal/domain/body.go`, [android/README.md](../../android/README.md) 계정 동기화

## 맥락

- R3-2는 계정의 서버 상태를 새 앱으로 읽어 온다: 스냅샷과 그 cursor, `GET /sync` 증분과 410, reducer·리비전 가드, 계정 회차를 R2 알람 코어에 넘기기, ACK.
- 알람 코어(R2)의 판정은 바꾸지 않는다. 계정 회차를 알람 코어에 넘기는 일은 판정·예약·울림 기록에 닿으므로, 읽기와 원장만 먼저 리뷰받고 그 위에 올린다.
- 서버는 2026-12-30부터 Go다. 이벤트는 사용자마다 쌓이고(`users.event_seq`), 읽는 세션의 기기 ID와 epoch로 봉투를 그려 준다. cursor가 사용자의 바닥(`event_floor`) 아래면 410 FULL_SYNC_REQUIRED다.

## 결정

1. **R3-2를 둘로 나눈다.** 1단계(이 ADR): 계정 원장과 동기화 읽기, ACK. 2단계: 계정 알람을 알람 코어에 넘기기(받는 기기·참여·바인딩·멤버십으로 울릴 알람 고르기, 참여의 스누즈·소리, `ringableFrom`, 자기 상태·효과를 알람 코어 기록으로), APPLIED ACK와 알람 적용 보고(`alarms`), 오늘 화면에 계정 알람 보이기. 2단계도 같은 ADR 번호를 쓰지 않고, 필요하면 새 ADR로 적는다.
2. **계정 원장은 같은 Room DB(`larmu.db`, R6까지 v1을 제자리에서 바꿈)의 따로 된 표다**: `account_alarm`(정의 또는 툼스톤), `account_schedule_version`, `account_participation`, `account_binding`, `account_own_state`, `account_effect`, `account_group`, `account_sync`(키와 cursor), `account_pending_ack`.
   - 원본은 서버다. 기기에서 고치지 않는다(쓰기는 R3-4 outbox). 알람 코어의 원장(`occurrence`, `occurrence_event`)은 건드리지 않으므로, 업로드 전의 로컬 해제 기록을 스냅샷이 덮는 일은 구조상 없다(PRD 6.4). 2단계가 둘을 합칠 때 그 규칙을 지킨다.
   - 외래 키는 두지 않는다. 멤버(참여·상태·효과)가 정의보다 먼저 올 수 있고, 종류마다 리비전을 따로 지킨다.
   - 마지막 작성자 이름(`updatedByDisplayName`)은 두지 않는다. 스냅샷에는 있지만 이벤트에는 없어서(server `alarmUpsertFor`), 이벤트로 만든 원장과 스냅샷 원장이 같을 수 없다. 보여 줄 화면은 `GET /alarms`로 읽는다(R4).
3. **원장의 주인은 (계정, 이 기기 줄)이다.** 다른 계정이나 기기 줄이 열면 원장과 남은 ACK를 모두 지우고 스냅샷부터 받는다. 같은 기기의 새 세션(재로그인·갱신)은 원장과 cursor를 그대로 쓴다: 서버가 읽는 세션으로 봉투를 그리기 때문이다. 로그아웃 때 지우기는 R3-5.
4. **스냅샷은 원장을 통째로 바꾸고 cursor를 준다.** 다른 계정·기기 줄의 스냅샷(그사이 다른 로그인)은 받지 않는다. 참여는 그 사람 것만, 바인딩은 이 기기 것만 둔다.
5. **이벤트는 종류마다 제 리비전으로 지킨다**(SPEC.md 5.1 `Revisions.guard`, `AlarmCopy`).
   - 정의: 더 새 리비전만 적용, 같으면 중복, 낮으면 낡음. 버전 순서(번호와 시각)가 어긋나면 정의 전체를 거부한다. 버전은 서버 스냅샷과 같은 규칙으로 정리한다(창이 지금−60분 전에 끝난 버전은 버리고 마지막은 늘 남김, server `keptVersions`).
   - 삭제는 툼스톤을 남기고 그 알람의 버전·참여·바인딩·상태·효과를 버린다. 툼스톤은 무엇으로도 되살아나지 않고, 툼스톤 뒤의 멤버 이벤트는 낡음이다.
   - 참여·바인딩·회차별 자기 상태는 각자 리비전. 정의가 낡아도 함께 실린 더 새 멤버는 적용한다.
   - 효과는 처음 온 그대로 두고, 철회(REMOTE_EFFECT_REVOKED)가 먼저 오면 그 ID를 기억했다가 효과가 와도 철회된 채로 둔다.
   - SHARING_CHANGED는 아는 그룹의 공유 리비전으로 지킨다. SESSION_REVOKED(R3-5)와 SYNC_FETCH_HINT는 받기만 한다.
6. **증분은 페이지마다 한 트랜잭션이다**: 그 페이지의 적용, ACK 기록, 다음 cursor. 페이지를 반쯤 받는 일은 없다.
   - 각 이벤트는 core:logic 코덱으로 읽고 `Receiver`(스키마, 계획 알고리즘, 채널, 명령 TTL, 대상, 세션·멤버십 epoch, 만료)로 이 세션과 원장의 그룹에 맞춰 검사한다. 통과하면 적용, 거부면 그 상태와 이유로 ACK(이벤트 ID가 있을 때).
   - **스냅샷으로 다시 시작하는 경우**: 410 FULL_SYNC_REQUIRED, SYNC_FETCH_HINT(받고 ACK한 뒤), 원장이 모르는 그룹이나 더 새 멤버십 epoch의 그룹 메시지(그룹에 들어옴. 그 메시지는 ACK하지 않고 스냅샷에 맡김). 먼저 cursor를 버리고 저장하므로, 중간에 멈춘 실행도 다음에 스냅샷부터 한다. 한 실행에 스냅샷은 3번까지.
7. **ACK.** 1단계는 원장에 받은 이벤트를 RECEIVED로 보낸다(알람 코어가 아직 적용하지 않음). 거부는 그 상태·이유. APPLIED와 알람 적용 보고는 2단계(서버 ACK는 덮어쓰기라 나중의 APPLIED가 RECEIVED를 바꾼다).
   - ACK는 이벤트와 같은 트랜잭션에 쌓고 페이지마다 보낸다(한 번에 100개, 서버 한도). 서버가 받으면 지운다.
   - 보내기가 실패하면(연결, 401, 408, 429, 5xx) 남겨 두고 그 실행은 더 보내지 않은 채 계속 읽는다: ACK는 보고일 뿐이다. 서버가 영구히 거부하는 묶음(그 밖의 4xx)은 버린다.
8. **동기화는 프로세스 범위에서 한 번에 하나다.** 시작: 앱이 앞으로 올 때마다(Activity STARTED) 로그인돼 있으면, 그리고 그사이 로그인으로 새 세션 세대가 생기면 곧바로. 화면을 떠나도 끊지 않는다. 실시간(SSE·FCM·주기 작업)은 R3-3.
9. **계약 시험**(CI `android contract (go)`, ADR 0043 결정 6): 앱의 클라이언트·원장(Room, Robolectric)·동기화를 실제 Go 서버에 엄격 디코딩으로 돌린다. 스냅샷·페이지·ACK 응답, **각 이벤트의 봉투와 본문**, 오류 몸체까지 앱이 모르는 필드가 있으면 실패한다.
   - 스냅샷 뒤 쓰기(알람 둘, 새 규칙의 편집, 참여, 이 기기 바인딩, 삭제)를 증분으로 읽은 원장이 새로 받은 스냅샷 원장과 같아야 한다. 모든 이벤트가 ACK되어야 한다.
   - 410: CI 스크립트가 넘기는 SQL 훅(`-PlarmuContractSql`, 스택 PostgreSQL에서 stdin을 psql로 돌리는 실행 파일)으로 계정의 `event_floor`를 올리고, 옛 cursor가 엄격한 410 FULL_SYNC_REQUIRED를 받고 동기화가 스냅샷으로 넘어가는지 본다.
   - 이 잡에 Robolectric jar 캐시를 더한다.

## 받아들인 것

- 회차 행동의 본문(STOP_OCCURRENCE, SNOOZE_OCCURRENCE, MEMBER_STATE_CHANGED)과 CONSENT_CHANGED·REMOTE_EFFECT_REVOKED·SHARING_CHANGED·SESSION_REVOKED는 계약 시험에 나오지 않는다. 서버 인코더(`domain.EncodeBody`)와 대조해 모델을 맞췄고, fixture가 판정하는 것만 판정된다. 행동 쓰기(R3-4)와 그룹(R4)에서 계약 시험에 들어온다.
- 그룹에서 나가거나 내보내진 것은 1단계 원장이 알 수 없다(그 그룹의 이벤트가 끊길 뿐). 다음 스냅샷까지 `account_group`에 남는다. R4.
- 증분 원장에는 닫힌 회차의 자기 상태와 만료된 효과가 남는다(스냅샷에는 열린 것만). 2단계가 알람 코어에 넘길 때 거르고, 정리 규칙도 그때 정한다. 철회만 알려진 효과(알람 ID 없음)는 알람이 지워져도 남는다.
- 30일이 지난 툼스톤도 지우지 않는다(스냅샷은 30일까지만 준다). 작고, 되살리지 않는다는 규칙에만 쓴다.
- 시작 트리거(앱 앞으로·새 세션)는 앱 시험이 따로 확인하지 않는다. 동기화 자체는 단위·계약 시험이 본다.

## 결과

- 계정 알람은 원장에만 있고 아직 울리지 않는다(2단계). 예약 성공을 울림으로 보지 않는다.
- `AccountRepository.api`를 모듈 안에서 읽을 수 있게 했다(`internal`): 동기화가 같은 클라이언트를 `authorized`로 부른다.
