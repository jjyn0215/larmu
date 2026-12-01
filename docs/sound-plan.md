# 알람음 선택 계획 (Larmu 자체 알람음)

기준: 사용자 결정 2026-12-01 "Larmu 자체 알람음 + 선택". 저작권 걱정 없는 자체 합성 알람음 4개를 Android, 웹, 리눅스가 같이 쓰고, 알람마다 소리를 고른다. Android는 '휴대폰 기본 알람음'도 선택지로 남기고, 같은 날 추가 결정으로 시스템 소리 선택 창에서 폰의 다른 소리를 그 알람에만 고를 수 있게 한다(6절 '이 휴대폰에서만'). PRD 4절(알람 편집 "개인 소리", 그룹은 "참여자별 설정이 분리됨"), 6.3-4(울림), 7.1(Participation), NFR-003/010과 README의 울림 방식 기록, [m10-linux-plan](m10-linux-plan.md) 3절(L7b 오디오)을 따른다.

이 문서는 1단계(소리 제작과 계획) 산출물이다. 앱 코드는 아직 바꾸지 않았다.

## 0. 요약

- 소리: `larmu_dawn`(새벽, 기본), `larmu_bell`(맑은 종), `larmu_digital`(디지털), `larmu_calm`(잔잔한). [design/sound](../design/sound/README.md)에 원본 WAV, `manifest.json`, 미리 듣기 페이지가 있다. `tools/sound/gen.py`가 결정적으로 만든다.
- 저장 위치 권장: **알람 정의가 아니라 사람×알람 설정(Participation)에 `sound`**. 스누즈 분과 같은 자리다. 개인 알람이면 결과가 "알람 정의에 둔 것"과 같고(주인 한 명), 그룹 알람이면 멤버마다 자기 소리를 고른다. 지시안(알람 정의 필드)과 다른 권장이라 근거를 2절에 적었다.
- 값: `system_default`(Android 전용 뜻, 웹과 PC에서는 새벽으로 울림), `larmu_dawn`, `larmu_bell`, `larmu_digital`, `larmu_calm`. 기본 `larmu_dawn`.
- 점점 커짐은 파일에 굽지 않고 재생기가 `manifest.json`의 `ramp`로 적용한다(새벽 20초, -30 dB부터).
- 울림 방식(소리+진동, 소리만, 진동만)은 지금처럼 기기별 로컬로 그대로 두고, 소리 종류만 새로 고른다.
- Android 기기 로컬 소리: 시스템 소리 선택 창(`ACTION_RINGTONE_PICKER`)으로 고른 URI를 그 기기의 그 알람에만 저장한다. 동기화하지 않고, 있으면 동기화 값보다 먼저 쓴다. 열지 못하면(삭제, 권한, 잠금 해제 전) Larmu 기본 새벽으로 울린다. 시스템 기본 알람음 설정은 바꾸지 않는다.

## 1. 소리 자산

| id | 이름 | 한 바퀴 | 라우드니스 | 트루 피크 | 점점 커짐 |
|---|---|---|---|---|---|
| `larmu_dawn` | 새벽(기본) | 8.96초 | -15 LUFS | -3.8 dBTP | 20초, -30 dB부터 |
| `larmu_bell` | 맑은 종 | 3초 | -14 LUFS | -2.6 dBTP | 3초, -12 dB부터 |
| `larmu_digital` | 디지털 | 1.2초 | -15 LUFS | -11.3 dBTP | 없음 |
| `larmu_calm` | 잔잔한 | 9.6초 | -16 LUFS | -5.8 dBTP | 12초, -24 dB부터 |

- 48 kHz, 16 bit, 모노 WAV, 끊김 없는 루프(루프 밖으로 넘친 울림을 앞에 접어 넣어 한 주기를 만듦). 저음 컷 250 Hz, 고음 컷 9 kHz, 주 에너지 500 Hz~4 kHz로 휴대폰 스피커에서도 들리는 대역.
- 측정은 루프를 한 주기로 보고 순환 계산(BS.1770-4 K 가중과 게이트, 4배 보간 트루 피크). 생성할 때마다 목표를 어기면 스크립트가 실패한다. `--check`는 커밋된 파일과 바이트 단위로 비교한다.
- `manifest.json`이 모든 플랫폼의 원본이다: id, 이름(ko/en), 기본 여부, 파일, 루프 길이, 측정값, `ramp{seconds, fromDb}`. 플랫폼 코드는 이 목록과 shared의 알려진 값 목록이 같은지 테스트한다(12절).
- 기존 `androidApp/src/main/res/raw/alarm_tone.wav`(16 kHz 비프, 시스템 알람음 실패 때 대체)는 S5에서 `larmu_dawn`으로 바꾸고 지운다. M10 계획의 "alarm_tone.wav 복사"도 이 목록 복사로 바뀐다(8절).

## 2. 도메인: 소리는 누구의 설정인가

| 안 | 내용 | 판단 |
|---|---|---|
| A. 알람 정의 `AlarmDefinition.sound` | 개인은 주인이, 그룹은 관리자가 고르고 모두 같은 소리 | 그룹에서 남이 고른 소리를 강요. 소리만 바꿔도 그룹 정의 revision이 올라 409 비교 화면, 모든 멤버에게 정의 변경 푸시. PRD 4절 "개인 소리", "참여자별 설정 분리"와 어긋남 |
| **B. 사람×알람 `Participation.sound`(권장)** | 내가 이 알람에 고른 소리, 내 Android, 웹, PC 모두 같음 | 스누즈 분(`snoozeMinutes`)과 같은 자리, 같은 PUT, 같은 동기화. 개인 알람에도 Participation이 있어(멤버십 epoch null) 개인과 그룹이 한 모델. 남의 설정 수정 불가 규칙(7.1)을 그대로 받음 |
| C. 기기별 로컬(울림 방식처럼 `device_alarm_setting`) | 기기마다 따로 | 서버 변경이 없지만 휴대폰, 웹, PC에서 세 번 골라야 함. "알람별로 고른다"를 한 번에 못 함 |
| A+B. 그룹 공통 기본 + 개인 덮어쓰기 | 관리자가 기본, 멤버가 바꿀 수 있음 | 값이 두 겹이라 화면과 규칙이 복잡. 필요해지면 B 위에 나중에 더할 수 있음 |

권장 B의 세부:

- 값은 문자열. 서버와 shared가 아는 목록은 위 5개. 새 소리를 더하면 목록과 Flyway CHECK를 함께 늘린다.
- 알 수 없는 값(새 버전이 더한 소리를 옛 앱이 받음): **원문을 그대로 보존**하고 울릴 때만 `larmu_dawn`으로 대신한다. 옛 앱이 다른 설정을 고쳐 PUT할 때 소리를 덮어쓰지 않도록 `ParticipationUpdate.sound`는 생략 가능(null이면 그대로 둠, 3절).
- 플랫폼 해석은 shared 한 곳: `AlarmSound.resolve(hasSystemAlarmSound)`. `system_default`는 시스템 알람음이 있는 플랫폼(Android)에서 그 소리, 웹과 데스크톱에서는 `larmu_dawn`. 그 밖의 값은 같은 이름의 번들 파일, 없으면 `larmu_dawn`.
- 기본값: 새 알람과 새 참여는 `larmu_dawn`. 그룹에 새로 참여한 멤버도 `larmu_dawn`에서 시작한다(다른 멤버 값을 따라가지 않음).
- 두 겹(추가 결정): 동기화 값 `Participation.sound`는 내 모든 기기의 공통 값이고, Android 기기는 그 위에 **기기 로컬 소리**(시스템 소리 URI)를 얹을 수 있다. 울릴 때는 기기 로컬 소리 → (못 열면) `larmu_dawn` 순서이고, 기기 로컬 소리가 없을 때만 동기화 값을 쓴다. 못 열 때 동기화 값으로 돌아가지 않고 새벽으로 가는 것은 사용자 결정이다. 서버, 웹, 데스크톱, 다른 Android 기기는 기기 로컬 소리를 모른다(예: 동기화 값 `larmu_dawn`, 이 휴대폰만 '시스템 소리 X').
- 회차 reducer, 행동 게이트, 원격 효과에는 영향이 없다. 소리는 울릴 때 읽는 설정일 뿐 회차 상태나 ID를 바꾸지 않는다. 바꿔도 scheduleVersion을 올리지 않고, 이미 울리는 회차의 소리는 바꾸지 않는다(다음 울림부터).

## 3. :shared 모델과 프로토콜

- `shared/domain`: `AlarmSound`(value class, `raw: String`, `known`, `isBundled`, `resolve(hasSystemAlarmSound)`), `AlarmSound.DEFAULT = larmu_dawn`, `AlarmSound.KNOWN`. 도메인이 protocol의 `Platform`에 기대지 않도록 플랫폼 대신 불리언을 받는다. iOS(P1)는 AlarmKit 소리 제약을 M9 스파이크에서 보고 정한다(지금은 `larmu_dawn` 대신으로 둠).
- `Participation.sound: AlarmSound = DEFAULT`, `ParticipationDto.sound: String = "larmu_dawn"`(옛 서버 응답에 없으면 기본).
- `ParticipationUpdate.sound: String? = null`. null은 그대로 둠, 값이 있으면 알려진 값만 받음. 서버 400 코드는 기존 검증 오류 형식에 맞춰 `INVALID_SOUND`.
- `RingPlanItem.sound: String`(웹 보조 울림이 회차별로 고름). 스냅숏과 SSE의 참여 DTO에는 `ParticipationDto`를 통해 자동으로 실림.
- `shared/fixtures`: `sound/resolve.json`(플랫폼별 해석, 알 수 없는 값 보존과 대신 울림), 참여 PUT의 null 유지 사례. `:shared:conformance` 러너에 판정 하나 추가.
- 이전(FR-003 Import)은 정의만 올리므로 소리는 이전 뒤 참여 설정 쓰기로 올린다. 로컬에서 고른 스누즈 분이 이전 뒤 어떻게 올라가는지와 같은 길을 쓰며, S4에서 실제 경로를 확인해 맞춘다.

## 4. 로컬 원장 (shared/storage, SQLDelight)

- 현재 스키마 v13(마지막 `12.sqm`). `13.sqm`: `ALTER TABLE consent_state ADD COLUMN sound TEXT`(null = 서버가 아직 모름, 기본으로 울림). 보류 중인 참여 쓰기(outbox `ParticipationUpdate` JSON)에는 필드가 생기므로 테이블 변경 없음.
- 로그인 전 로컬 알람: 스누즈 분과 같은 길(`wantedSnoozeMinutes`)로 `wantedSound(ns, alarmId, userId)`를 둔다. 마지막으로 고른 값이 서버 확인 전이어도 울림에 쓰인다.
- 같은 `13.sqm`에서 기기 로컬 소리: `device_alarm_setting`(이미 기기 로컬, 서버로 보내지 않는 표)에 `sound_uri TEXT`(null = 없음), `sound_title TEXT`(고를 때의 제목, 확인과 표시용), `sound_missing INTEGER NOT NULL DEFAULT 0`(마지막 확인에서 못 엶). 수신 스위치와 binding revision을 서버에 쓰는 기존 경로에는 이 열들을 싣지 않는다(시험으로 고정).
- 로그인 전 알람을 계정으로 옮길 때(Import, 알람 ID가 바뀜) `device_alarm_setting` 행을 옮기는 기존 경로가 새 열도 함께 옮기는지 `MoveAlarmLedgerTest`로 확인한다. 로그아웃으로 그 계정의 로컬 행이 지워지면 기기 로컬 소리도 함께 지워진다.
- `LedgerMigrationTest`에 13 추가(옛 행은 null, 읽으면 기본).
- Direct Boot: DE 사본(`engine-direct-boot.json`)의 회차 항목에 `sound`를 더한다. 없으면 기본. 앱 리소스(raw)는 DE에서도 읽히므로 잠금 상태에서도 고른 Larmu 소리가 난다. 시스템 알람음 URI는 잠금 중 열리지 않을 수 있어 그때는 `larmu_dawn`으로 대신한다(기존 대체 사슬과 같음). 기기 로컬 소리는 DE 사본에 `deviceSound: true` 표시만 넣고 URI와 제목은 넣지 않는다(잠금 전에도 읽히는 저장소에 파일 이름을 남기지 않음). 잠금 해제 전 울림은 이 표시가 있으면 바로 `larmu_dawn`(6절).

## 5. 서버 (Flyway, API)

- 마이그레이션 번호: V9는 M10 QR 작업이 쓴다. 이 작업은 구현 시점의 다음 빈 번호(V10 이후)를 쓰고, 둘이 같은 창이면 QR을 먼저 합친다.
- `ALTER TABLE participations ADD COLUMN sound TEXT NOT NULL DEFAULT 'larmu_dawn' CHECK (sound IN ('system_default','larmu_dawn','larmu_bell','larmu_digital','larmu_calm'))`. 기존 행은 `larmu_dawn`(14절 D3).
- `PUT /api/v1/alarms/{id}/participation`: `sound` 생략은 유지, 값은 shared 검증 함수로 판정. revision CAS와 멱등은 기존 그대로. 소리만 바뀌어도 participation revision이 오르고, 스누즈 분을 바꿀 때와 같은 참여 변경 이벤트가 같은 대상에게 NORMAL로 간다(정의 변경 아님).
- `GET /api/v1/ring-plan` 항목에 `sound`. 웹 계약 골든(`WebContractTest`)과 `pnpm -C web test:contract` 갱신.
- 개인정보: 소리 선택은 본인 설정이라 그룹 API, 다른 멤버 응답에 내보내지 않는다. JSON 내보내기(FR-019)에는 본인 참여 설정으로 포함.
- 운영 반영(마이그레이션 실행)은 사용자 승인 후, 서버와 웹을 함께 배포한다(서버 먼저, 웹은 같은 릴리스).

## 6. Android

### 편집 화면 (shared/ui, androidMain 포트)

- 알람 편집의 '울림 방식' 행 아래에 '알람음' 행. 누르면 시트: 휴대폰 기본 알람음, 새벽(기본), 맑은 종, 디지털, 잔잔한, 그 아래 '이 휴대폰에서만' 구역의 '휴대폰 소리 고르기'(아래 소절). 라디오 의미(TalkBack "선택됨"), 행 48dp 이상.
- 행을 누르면 고르면서 바로 미리 듣기(약 3초, 점점 커짐 없이). 다시 누르거나 시트를 닫거나 앱이 뒤로 가면 멈춤. 공통 화면은 포트 `SoundPreviewPort { play(sound), stop() }`만 부르고, 구현은 androidMain(`MediaPlayer`, USAGE_ALARM, 알람 음량으로 들림)과 desktop(Clip) 쪽.
- 이 기기가 '진동만'이면 행 보조 문구로 알림(값은 그대로 고를 수 있음, 다른 기기에 쓰임). 알람 음량 0이면 기존 `edit.soundOnlyMuted*` 안내를 같이 보임.
- 그룹 알람 편집에서도 같은 행(본인 참여 설정). 관리자도 남의 소리는 바꾸지 못함.

### 울림 (AlarmRingingService)

- `RingRequest.sound`(intent extras와 DE 사본에 저장). 엔진이 예약 시 `wantedSound`를 읽어 넣는다.
- 소스 사슬(순수 함수 `SoundSource.chain(sound)`로 분리해 단위 시험): 
  - `larmu_*`: 번들 raw → 실패하면 시스템 알람음 → 실패하면 `AUDIO_FAILED`(진동 대신 규칙 그대로).
  - `system_default`: 시스템 알람음 URI → 실패하면 번들 `larmu_dawn`.
  - 알 수 없는 값: `larmu_dawn`부터.
  - 기기 로컬 소리가 있으면 맨 앞: 사용자 잠금이 풀린 상태에서만 그 URI → 실패하면 번들 `larmu_dawn` → 시스템 알람음 → `AUDIO_FAILED`. 잠금 해제 전이면 URI를 시도하지 않고 `larmu_dawn`부터.
  - 로그 `AUDIO_STARTED`에 `source`(system/bundled/device)와 `sound` id를 남긴다. 기기 로컬 소리의 URI와 제목은 로그에 남기지 않고 실패는 `DEVICE_SOUND_FAILED`(사유 분류만).
- 점점 커짐: `MediaPlayer.createVolumeShaper`(API 26+, minSdk 29라 항상 가능). manifest의 `ramp`를 dB 직선 곡선으로 16점 샘플해 선형 보간 곡선으로 넘긴다. 시스템 알람 음량은 바꾸지 않는다(그 안에서 비율만). 통화로 멈췄다 재생하면 남은 램프를 이어 간다. 스누즈 뒤 다시 울림, 지연 울림은 새 울림이라 처음부터 커진다. `system_default`와 기기 로컬 소리(휴대폰 소리)에는 램프를 적용하지 않는다(14절 D5).
- 여러 회차가 겹치면 플레이어는 하나라 먼저 소리를 낸 회차의 소리를 유지하고, 소리 회차가 모두 끝날 때까지 바꾸지 않는다(중간 교체로 끊기지 않게).
- 바꾸지 않는 것: USAGE_ALARM 속성, 포커스 재시도와 화면 표시 때 재요청, 통화 중 보류, '소리만'인데 안 들리면 진동 대신, 10분 종료, FGS 타입.
- 제한 모드(정확 권한 없음)의 알림 채널 소리는 채널마다 고정이라 알람별 소리를 적용하지 않는다(지금처럼 시스템 알람음 1회). 소리별 채널 5개를 만드는 안은 채널 설정이 사용자 손에 넘어가 관리가 어려워 권하지 않는다. 문서와 준비 상태 설명에 남긴다.
- 자산: `res/raw/larmu_*.ogg`(14절 D6 승인 시) 또는 `.wav`. Gradle 복사 작업이 `manifest.json` 목록에서 만들어 생성 res 디렉터리로 넣고(수동 사본 없음), 목록의 모든 id에 파일이 있는지 빌드에서 확인한다.

### 이 휴대폰에서만: 시스템 소리 선택 창 (추가 결정 2026-12-01)

- 진입: 소리 시트 아래 '이 휴대폰에서만' 구역의 '휴대폰 소리 고르기'. `registerForActivityResult`로 `RingtoneManager.ACTION_RINGTONE_PICKER`를 연다. extras: `EXTRA_RINGTONE_TYPE = TYPE_ALARM`(14절 D9), `EXTRA_RINGTONE_SHOW_DEFAULT = false`(기본 알람음은 위 목록에 이미 있음), `EXTRA_RINGTONE_SHOW_SILENT = false`(무음은 '진동만'으로), `EXTRA_RINGTONE_EXISTING_URI = 지금 값`, `EXTRA_RINGTONE_TITLE = 알람음`. 결과는 `EXTRA_RINGTONE_PICKED_URI`, 취소하면 그대로.
- 선택 창이 없는 기기를 위해 `resolveActivity`로 확인하고 없으면 행을 숨긴다. Android 11+ 패키지 가시성 때문에 매니페스트에 `<queries><intent><action android:name="android.intent.action.RINGTONE_PICKER"/></intent></queries>`를 더한다. 선택 창은 시스템(AOSP SoundPicker 또는 제조사 화면)이라 모양과 '추가' 버튼 유무가 기기마다 다르고, 미리 듣기는 선택 창이 직접 한다.
- 시스템 기본 설정은 바꾸지 않는다: `setActualDefaultRingtoneUri`를 부르지 않고 `WRITE_SETTINGS`도 요청하지 않는다. 고른 URI는 `device_alarm_setting.sound_uri`에만 저장한다.
- 고른 직후 확인: `contentResolver.openAssetFileDescriptor(uri, "r")`로 열어 보고 닫는다. 열리면 제목(`Ringtone.getTitle` 또는 MediaStore `TITLE`)과 함께 저장. 못 열면(`SecurityException`, `FileNotFoundException`) 저장하지 않고 "이 소리는 쓸 수 없어요". 새 권한(`READ_MEDIA_AUDIO`, `READ_EXTERNAL_STORAGE`)은 요청하지 않는다(14절 D10). 시스템 내장 소리는 권한 없이 열리고, 사용자가 추가한 파일은 기기에 따라 막힐 수 있다.
- 시트에서의 의미: 위 목록(동기화 값)을 고르면 기기 로컬 소리를 지운다. '휴대폰 소리'를 고르면 동기화 값은 그대로 두고, 선택된 행에 제목과 "다른 기기에서는 새벽"처럼 동기화 값을 보조 문구로 보인다. 구역 아래 한 줄 "못 열면 새벽으로 울려요".
- 삭제와 접근 불가: 
  - 울릴 때 못 열면 `larmu_dawn`으로 울리고 `sound_missing = 1`.
  - 앱이 앞에 올 때와 기존 원장 대사 때 기기 로컬 소리들을 짧게 열어 보고(파일을 읽지 않고 열고 닫기만) `sound_missing`을 갱신한다. 제목이 저장된 제목과 다르면(미디어 다시 색인으로 ID가 다른 파일을 가리킴, Android 12+ 기기 간 이전으로 원장이 새 폰에 옮겨짐 — `allowBackup=false`가 기기 간 이전까지 막지는 않음) 같은 소리가 아니므로 없음으로 본다.
  - `sound_missing`이면 편집 행에 "찾을 수 없어 새벽으로 울려요". 준비 상태 항목으로 올리지는 않는다(기기 전체 문제가 아니라 알람 하나의 설정).
  - 저장된 URI를 자동으로 지우지 않는다(SD 카드를 다시 꽂으면 돌아올 수 있음). 사용자가 다른 소리를 고르면 바뀐다.
- Direct Boot(재부팅 뒤 첫 잠금 해제 전): 사용자가 추가한 소리는 외부 저장소라 잠금 해제 전에는 열 수 없고, 시스템 내장 소리도 미디어 제공자를 거쳐 열려 보장이 없다. 그래서 `UserManager.isUserUnlocked()`가 아니면 URI를 시도하지 않고 바로 `larmu_dawn`(DE 사본의 `deviceSound` 표시로 판단). 실기기에서 내장 소리가 잠금 중 열리는지는 기록만 하고 1차 규칙은 바꾸지 않는다. 해제 뒤 다음 울림부터 기기 로컬 소리가 난다.
- 재생은 같은 `MediaPlayer`(USAGE_ALARM, 반복), 점점 커짐 없음. 시스템 소리는 대개 OGG에 `ANDROID_LOOP` 태그가 있어 반복이 매끄럽고, 사용자 파일(긴 곡 등)도 그대로 반복한다.
- 범위: 웹, 데스크톱, iOS에는 이 기능이 없다(서버가 모름). 데스크톱의 '내 파일 고르기'는 범위 밖.

## 7. 웹

- 참여 설정 편집(`web/src/participation`): '알람음' 선택(라디오 목록), 각 항목 옆 미리 듣기 버튼(사용자 동작 안에서 재생). '휴대폰 기본 알람음'은 보이되 보조 문구로 "웹과 PC에서는 새벽으로 울려요". 저장은 기존 PUT에 `sound`만 더함.
- 울림(`ringing/sound.ts`): 지금은 코드로 합성한 2초 비프. 바꾼 뒤에는 회차의 `sound`를 해석해 같은 파일을 `fetch` + `decodeAudioData`로 `AudioBuffer`를 만들고 `loop = true`(끊김 없음). 회차 목록을 받을 때 쓰일 소리를 미리 받아 디코드해 둔다(잠긴 AudioContext에서도 디코드 가능). 받지 못했으면(오프라인 등) 지금의 합성 비프로 대신 울린다.
- 점점 커짐: `GainNode`에 `setValueAtTime(10^(fromDb/20))` 후 `exponentialRampToValueAtTime(1, +seconds)`(지수 이득 = dB 직선). 얼었다 깨어난 탭(W11)은 남은 시간만큼 이어 간다.
- 시험 소리(울림 켜기 3단계): 기본 소리 2.5초로 바꾼다(실제로 울릴 소리를 들려 줌).
- 파일: 빌드가 `manifest.json` 목록을 `web/public/sounds/`가 아니라 Vite 자산으로 가져와 해시 이름과 긴 캐시를 받는다. 같은 출처라 CSP(`connect-src 'self'`, `media-src`는 `default-src 'self'`) 변경 없음. 형식은 WAV로 시작하고, OGG가 생기면 `canPlayType('audio/ogg; codecs=vorbis')`로 고르고 WAV를 대체로 둔다(Safari 대비).
- NFR-010: 무음 루프나 Wake Lock을 새로 쓰지 않는다. 미리 받은 버퍼는 메모리에만.

## 8. 데스크톱 (M10 L7b와 연결)

- L7b 오디오는 `javax.sound.sampled.Clip` 반복이다. 원본 WAV(48 kHz, 16 bit PCM)를 그대로 쓰고 `clip.loop(LOOP_CONTINUOUSLY)`로 끊김 없이 돈다. 리소스는 Gradle이 `manifest.json` 목록에서 복사(m10 계획의 `alarm_tone.wav` 한 개 복사를 이 목록으로 바꿈).
- 점점 커짐: `FloatControl.Type.MASTER_GAIN`(dB 단위)을 50ms마다 `fromDb`에서 0으로. 컨트롤이 없으면 램프 없이 재생. `pw-play`/`paplay` 대체 경로는 한 번 재생을 되풀이해 이음새에 짧은 틈이 생길 수 있고 램프가 없다(준비 상태에 따로 표시하지 않음, 실기 기록만).
- 시스템 볼륨, 음소거, 방해 금지는 바꾸지 않는다(m10 계획 그대로). `system_default`는 `larmu_dawn`.
- 편집 화면은 shared/ui 공통이라 6절 시트를 그대로 쓰고, '휴대폰 기본 알람음' 항목은 웹과 같은 보조 문구.
- 순서: 소리 선택(S2~S6)이 L7b보다 먼저 끝나면 L7b가 처음부터 `RingRequest.sound`를 쓰고, 늦으면 L7b는 `larmu_dawn` 고정으로 시작해 S8에서 바꾼다.

## 9. 진동, 울림 방식, 포커스, 음량

- 울림 방식(소리+진동, 소리만, 진동만)은 기기별 로컬 그대로(README 울림 방식 "소리만"). 소리 종류는 사람×알람 동기화. 둘은 독립이고 진동만이면 소리 종류는 그 기기에서 쓰이지 않을 뿐이다.
- 진동 패턴은 바꾸지 않는다(소리별 진동 패턴은 범위 밖).
- 오디오 포커스: 울림은 기존 GAIN_TRANSIENT와 USAGE_ALARM 그대로. 미리 듣기는 GAIN_TRANSIENT를 요청하고 멈추면 반납. 거부돼도 미리 듣기는 하지 않는다(편집 중 다른 앱 소리를 깨지 않게).
- 음량: 어떤 플랫폼도 시스템 음량을 올리거나 바꾸지 않는다. 점점 커짐은 그 음량 안에서의 비율이다. 톤 사이 라우드니스를 -14~-16 LUFS로 맞춰 소리를 바꿔도 크기가 크게 달라지지 않는다.

## 10. 문구 (ui-contract/i18n/strings.json 절차)

기존 `sound.*`는 울림 방식이라 헷갈리지 않게 `tone.*`를 쓴다. 짧게, 가운데점 없이.

| 키 | ko | en |
|---|---|---|
| `tone.title` | 알람음 | Alarm sound |
| `tone.system_default` | 휴대폰 기본 알람음 | Phone alarm sound |
| `tone.larmu_dawn` | 새벽 | Dawn |
| `tone.larmu_bell` | 맑은 종 | Clear bell |
| `tone.larmu_digital` | 디지털 | Digital |
| `tone.larmu_calm` | 잔잔한 | Calm |
| `tone.default` | 기본 | Default |
| `tone.rampHint` | 점점 커져요 | Gets louder |
| `tone.systemElsewhere` | 웹과 PC에서는 새벽으로 울려요 | Plays Dawn on web and PC |
| `tone.vibrateOnlyHere` | 이 기기는 진동만 울려요 | This device only vibrates |
| `tone.preview` / `tone.stopPreview` | 미리 듣기 / 그만 듣기 | Preview / Stop |
| `tone.deviceSection` | 이 휴대폰에서만 | This phone only |
| `tone.pickDevice` | 휴대폰 소리 고르기 | Choose a phone sound |
| `tone.otherDevices` | 다른 기기에서는 {name} | Other devices: {name} |
| `tone.deviceFallback` | 못 열면 새벽으로 울려요 | Plays Dawn if it can't open |
| `tone.deviceMissing` | 찾을 수 없어 새벽으로 울려요 | Not found, plays Dawn |
| `tone.deviceUnusable` | 이 소리는 쓸 수 없어요 | Can't use this sound |

이름은 `manifest.json`의 `name`과 같아야 한다(12절 테스트).

## 11. 리스크

| 리스크 | 대응 |
|---|---|
| 휴대폰 스피커에서 새벽, 잔잔한이 약하게 들림(주 에너지 500 Hz~1 kHz) | 실기기(S24+, A40, K11)에서 최대 알람 음량으로 확인. 약하면 gen.py에서 배음 비율이나 음역을 올려 다시 생성(라우드니스는 자동으로 맞춰짐) |
| 20초 램프 동안 못 깸 | 램프는 20초 뒤 최대, 10분 울림 중 첫 20초만 작음. 14절 D4에서 길이 결정 |
| 옛 앱이 새 소리 값을 덮어씀 | `sound` 생략은 유지 규칙, 알 수 없는 값 원문 보존, 시험으로 고정 |
| WAV로 APK 2.1 MB 증가 | D6: OGG(약 0.3 MB) 또는 Android용 24 kHz WAV(절반, 9 kHz 컷이라 음질 동일) |
| Safari의 Ogg Vorbis 지원 불확실 | 웹은 WAV 대체를 항상 둠 |
| 시스템 알람음 URI가 잠금 중 안 열림 | 번들 `larmu_dawn`으로 대신(기존 사슬) |
| 제조사 선택 창이 extras를 무시하거나 다른 URI 형식을 돌려줌 | 결과 URI를 열어 보고 저장, 실기기 3종(S24+ One UI, K11 AOSP, J2 Pro Lineage)에서 확인 |
| 사용자가 추가한 소리가 권한 때문에 안 열림 | 고를 때 확인해 저장하지 않음(D10), 문구로 안내 |
| 미디어 ID가 다른 파일을 가리킴(다시 색인, 기기 간 이전) | 저장한 제목과 비교해 다르면 없음 처리, 새벽으로 울림 |

## 12. 테스트

| 층 | 내용 | 명령 |
|---|---|---|
| 자산 | 목표 라우드니스, 트루 피크, 이음새, 결정성 | `python3 tools/sound/gen.py --check` |
| shared | `AlarmSound` 해석, 알 수 없는 값 보존, `manifest.json` id와 `KNOWN`이 같음, 문구 이름과 manifest 이름이 같음, fixture | `./gradlew :shared:jvmTest :shared:testAndroidHostTest` |
| storage | 13 마이그레이션, consent_state 왕복, outbox의 `sound`, `wantedSound`, `device_alarm_setting` 새 열 왕복과 서버 쓰기에 안 실림, 알람 이동 때 함께 이동 | `./gradlew :shared:storage:jvmTest` |
| 서버 | Flyway, PUT 유지/변경/잘못된 값 400, 다른 멤버에게 안 보임, ring-plan과 스냅숏의 `sound`, 웹 계약 골든 | `./gradlew :server:test` 뒤 `pnpm -C web test:contract` |
| Android | 소스 사슬(기기 로컬 소리 있음/없음, 잠금 전후, 열기 실패), 램프 곡선 점, RingRequest와 DE JSON 왕복(필드 없음 = 기본, `deviceSound`만 있고 URI 없음), 선택 창 결과 처리(취소, 못 엶, 제목 불일치), 편집 시트 | `./gradlew :androidApp:assembleDebug`, 단위 시험 |
| shared/ui | 시트, 보조 문구, 미리 듣기 포트 호출 | `./gradlew :shared:ui:desktopTest` |
| 웹 | 편집 저장(null 유지), 회차 소리 선택, 램프 일정(가짜 AudioContext), 받기 실패 시 합성 대체 | `pnpm -C web test`, `pnpm -C web build` |
| 문구 | ui-contract 절차 | `node ui-contract/scripts/strings.mjs --check && node ui-contract/scripts/check-tokens.mjs && pnpm -C web test:gen` |
| 실기기 | 톤마다 실제 울림, 점점 커짐, 잠금과 Direct Boot, 통화 중, 방해 금지, 음량 0, 휴대폰 기본, 미리 듣기, 선택 창으로 고른 내장 소리와 추가한 파일, 그 파일 삭제 뒤 울림(새벽), 재부팅 뒤 잠금 해제 전 울림(새벽) | 사용자 기기. 예약 성공을 울림으로 보고하지 않음 |
| 데스크톱 | Clip 루프와 MASTER_GAIN 램프(가짜 컨트롤), 실기 소리 | `./gradlew :desktopApp:test`, 사용자 PC |

## 13. 단계 (커밋 단위)

| 단계 | 내용 | 크기 |
|---|---|---|
| S0 | 소리 4개, 생성 스크립트, 미리 듣기, 이 계획(이번 커밋) | 끝 |
| S1 | 자산 승격: 원본과 manifest를 앱이 읽는 자리로(권장 `ui-contract/sound/`, gen.py 출력 경로 변경, 미리 듣기는 그것을 가리킴), D6 압축, Android와 데스크톱 Gradle 복사, 웹 Vite 가져오기. 동작 변화 없음 | S |
| S2 | shared: `AlarmSound`, Participation과 DTO, `ParticipationUpdate.sound?`, `RingPlanItem.sound`, fixture, conformance | S |
| S3 | 서버: Flyway V1x, 저장소와 라우트, 검증, 웹 계약 골든 | S |
| S4 | storage `13.sqm`(consent_state.sound, device_alarm_setting 기기 로컬 소리 열), LocalLedger `wantedSound`, outbox, 엔진이 RingRequest와 DE 사본에 실음 | M |
| S5 | Android 울림: 소스 사슬, VolumeShaper 램프, `alarm_tone.wav` 제거, 로그 | M |
| S6 | shared/ui 편집 시트, `SoundPreviewPort`(Android 구현, 데스크톱 자리), 문구 | M |
| S6b | Android 기기 로컬 소리: 선택 창 포트(`DeviceSoundPickerPort`, androidMain), `<queries>`, 고른 뒤 확인과 저장, 대사 때 확인, 울림 사슬 맨 앞, DE 표시 | M |
| S7 | 웹: 편집, 미리 듣기, 파일 기반 울림과 램프, 합성 대체, 시험 소리 | M |
| S8 | 데스크톱: L7b에 연결(8절 순서) | S |
| S9 | 문서: PRD 7.1 Participation에 `sound` 추가(개정 기록), README 결정 기록, 운영 반영은 사용자 승인 | S |

엔진 파일이 M10 L1~L2(엔진을 `:shared:engine`으로 이동)와 겹치므로 S4, S5는 이동 뒤에 한다. S2, S3는 이동과 독립이라 먼저 해도 된다.

## 14. 사용자 결정 필요

| # | 항목 | 권장 | 대안 |
|---|---|---|---|
| D1 | 소리를 어디에 저장 | 사람×알람(Participation), 내 기기 모두 같음 | 알람 정의 / 기기별 로컬 |
| D2 | 그룹 알람 | 멤버마다 자기 소리 | 관리자가 정한 공통 소리(+개인 덮어쓰기) |
| D3 | 지금 있는 알람의 값 | `larmu_dawn`(출시 전이라 새 기본으로) | `system_default`(지금 Android 동작 유지) |
| D4 | 새벽 점점 커짐 | 20초, -30 dB부터 | 30초 |
| D5 | 점점 커짐 범위 | 톤마다 고정(디지털 없음), 휴대폰 기본에는 없음 | 알람별 '점점 크게' 켜기/끄기 |
| D6 | 압축본 | OGG Vorbis(추정 0.3 MB 안팎): 컨테이너에 `vorbis-tools` 설치(sudo 승인) 또는 사용자 PC에서 생성해 커밋 | WAV 유지(APK +2.1 MB) 또는 Android용 24 kHz WAV |
| D7 | 웹과 PC의 '휴대폰 기본 알람음' | 보이고 "웹과 PC에서는 새벽으로 울려요" | 웹과 PC에서는 숨김 |
| D8 | 톤 자체 | 미리 듣기 페이지로 들어 보고 고칠 점 지시(음역, 빠르기, 성격) | 그대로 확정 |
| D9 | 선택 창에 보일 소리 | 알람음 목록만(`TYPE_ALARM`), AOSP는 선택 창의 '추가'로 내 파일도 | 벨소리와 알림음까지 한 목록(`TYPE_ALL`, 제조사마다 동작이 달라 실기기 확인 필요) 또는 '벨소리에서 고르기' 진입점 하나 더 |
| D10 | 사용자 파일 읽기 권한 | 요청하지 않음, 못 여는 소리는 고를 수 없게 | `READ_MEDIA_AUDIO` 요청(권한 화면 하나 늘고 Play 데이터 보안 항목 추가) |
