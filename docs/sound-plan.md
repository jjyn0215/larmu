# 알람음 선택 계획 (확정본, 라이선스가 분명한 음원 기반)

기준: 사용자 결정 2026-12-01.
1. "Larmu 자체 알람음 + 선택": Android, 웹, 리눅스가 같은 알람음 묶음을 쓰고 알람마다 소리를 고른다. Android는 '휴대폰 기본 알람음'도 선택지로 남긴다.
2. 추가 결정: Android는 시스템 소리 선택 창으로 폰의 다른 소리를 그 알람에만 고를 수 있다(6절 '이 휴대폰에서만').
3. 방향 변경: "합성음 자체가 별로다. 사용 가능한 음원을 찾아서 하는 게 낫겠다." 상업 앱에 넣어 재배포할 수 있는 라이선스의 기존 음원에서 후보를 골랐다.
4. 확정(2026-12-01): "시스템 기본 소리 + CC0 위주로 다 넣고 나머지는 권장." CC0 7개 전부 채택, 기본음과 대체음은 풍경, AOSP 후보와 합성 톤은 저장소에서 제거, D1~D7, D9, D10, D12는 권장안대로(14절).

PRD 4절(알람 편집 "개인 소리", 그룹은 "참여자별 설정이 분리됨"), 6.3-4(울림), 7.1(Participation), NFR-003/010, worklog.md의 울림 방식 기록, [m10-linux-plan](m10-linux-plan.md) 3절(L7b 오디오)을 따른다. 구현은 브랜치 `sound`(worktree `../alarm-sound`)에서 13절 단계별 커밋으로 한다. 서버 Flyway는 V10(V9는 m10-qr), 데스크톱 재생 연결은 m10-desktop(L7b) 몫이라 여기서는 :shared의 소리 id와 자원 경로 계약까지만 한다.

## 0. 요약

- 소리 7개(모두 CC0): 풍경(기본, 대체), 괘종시계, 태엽 자명종, 전자 알람, 새벽 새소리, 검은지빠귀, 스틸드럼. Android에는 여기에 '휴대폰 기본 알람음'(`system_default`)과 '휴대폰 소리 고르기'(기기 로컬)가 더 있다. 미리 듣기 [design/sound/index.html](../design/sound/index.html), 출처 [design/sound/LICENSES.md](../design/sound/LICENSES.md).
- 저장: **사람×알람 설정(Participation)의 `sound`**(스누즈 분과 같은 자리, 내 모든 기기에 같음). 그룹 알람은 멤버마다 자기 소리.
- 값: `system_default` 또는 Larmu id(`larmu_wind_chimes` 등). 기본값과 대체음은 `larmu_wind_chimes`. 알 수 없는 값은 보존하고 울릴 때만 대체음.
- 점점 커짐: 파일에 굽지 않고 재생기가 manifest의 `ramp`로(소리마다 고정, 휴대폰 소리에는 없음).
- 울림 방식(소리+진동, 소리만, 진동만)은 기기별 로컬 그대로.
- Android 기기 로컬 소리: 시스템 소리 선택 창으로 고른 URI를 그 기기의 그 알람에만 저장. 동기화 안 함, 있으면 먼저 씀, 못 열면(삭제, 권한, 잠금 해제 전) 풍경. 시스템 기본 알람음 설정은 바꾸지 않는다.
- 출처 표기: 설정 > 정보 > 오픈소스 라이선스(Android, 데스크톱 공통 화면, 의존 라이브러리와 알람음). 웹은 정보 쪽에 알람음 출처.
- 압축: OGG Vorbis(Android, 웹), 데스크톱은 WAV. 인코더는 사용자 범위 venv의 `soundfile`(libsndfile), 합계 약 1.4 MB(WAV 9.3 MB).

## 1. 소리 자산

### 1.1 채택한 소리

| Larmu id | 이름(ko/en) | 종류 | 출처 | 한 바퀴 | 정규화 | 점점 커짐 |
|---|---|---|---|---|---|---|
| `larmu_wind_chimes` | 풍경 / Wind chimes(기본) | 부드러운 | BigSoundBank, Pierre SIBANARCO | 16초 | -17.8 LUFS | 20초, -30 dB부터 |
| `larmu_pendulum_clock` | 괘종시계 / Pendulum clock | 벨 | BigSoundBank, Joseph SARDIN & Axeline T. | 16.5초 | -16 LUFS | 20초, -30 dB부터 |
| `larmu_wind_up_clock` | 태엽 자명종 / Wind-up clock | 전통 | BigSoundBank, Joseph SARDIN | 16초 | -16 LUFS | 없음 |
| `larmu_electronic_alarm` | 전자 알람 / Electronic alarm | 디지털 | BigSoundBank, Joseph SARDIN | 21.9초 | -16 LUFS | 없음 |
| `larmu_dawn_birds` | 새벽 새소리 / Birds at dawn | 자연 | BigSoundBank, Joseph SARDIN | 20초 | -16.8 LUFS | 10초, -20 dB부터 |
| `larmu_blackbird` | 검은지빠귀 / Blackbird | 자연 | BigSoundBank, Le tiroir du fond | 5초 | -16 LUFS | 10초, -20 dB부터 |
| `larmu_steel_drum` | 스틸드럼 / Steel drum | 경쾌한 | Kenney | 2.3초 | -16 LUFS | 20초, -30 dB부터 |

- 모두 CC0 1.0이라 표기 의무는 없지만 오픈소스 라이선스 화면에 작성자와 사이트를 적는다.
- 가공은 길이 정리, 루프 이음새, 라우드니스 정규화(-16 LUFS 목표, 트루 피크 -1 dBTP, 리미터 최대 3 dB)와, 지시에 따른 두 가지: 전자 알람 노이즈 게이트(비프 사이 중앙값 -41 → -64 dB), 태엽 자명종 고역 기울기(5 kHz 위 옥타브당 -3 dB, 12 kHz 위 비중 21 → 13 %). 자세한 값은 LICENSES.md.

### 1.2 파일

```
tools/sound/sounds.json     명세(id, 이름, 종류, 램프, 출처, 구간, 가공)
tools/sound/prep.py         가공(결정적, --check), dsp.py(측정, 리미터), decode.cjs(headless Chrome 디코더), excerpt.py
design/sound/sources/       받은 원본(데이터로만 다룸, 긴 녹음은 쓰는 구간만 무손실)
design/sound/               미리 듣기(index.html, wav/, wave/, manifest.js), LICENSES.md
ui-contract/sound/          제품 자산: <id>.wav, manifest.json(id, 이름, 기본, 램프, 측정값, credit, provenance)
```

- `ui-contract/sound/manifest.json`이 모든 플랫폼의 원본이다. shared의 `AlarmSound.BUNDLED`와 id 목록이 같은지, 모든 소리에 credit이 있는지 시험한다.
- 데스크톱 자원 경로 계약: 클래스패스 `sounds/<id>.wav`(`AlarmSound.resourcePath(id)`). Android는 `res/raw/<id>`, 웹은 Vite 자산.
- 기존 `androidApp/src/main/res/raw/alarm_tone.wav`는 지우고, 시스템 알람음이 실패할 때의 대체도 풍경으로 한다.

### 1.3 출처 표기 (앱 안)

- 설정 > 정보 > '오픈소스 라이선스'(shared/ui 공통). 의존 라이브러리 목록과 알람음 목록을 한 화면에 그린다. 알람음은 `ui-contract/sound/manifest.json`의 credit에서, 라이브러리는 빌드가 만든 목록에서.
- 알람음 시트에는 출처를 보이지 않는다.

## 2. 도메인: 소리는 누구의 설정인가

| 안 | 내용 | 판단 |
|---|---|---|
| A. 알람 정의 `AlarmDefinition.sound` | 개인은 주인이, 그룹은 관리자가 고르고 모두 같은 소리 | 그룹에서 남이 고른 소리를 강요. 소리만 바꿔도 그룹 정의 revision이 올라 409 비교 화면, 모든 멤버에게 정의 변경 푸시. PRD 4절 "개인 소리", "참여자별 설정 분리"와 어긋남 |
| **B. 사람×알람 `Participation.sound`(확정)** | 내가 이 알람에 고른 소리, 내 Android, 웹, PC 모두 같음 | 스누즈 분(`snoozeMinutes`)과 같은 자리, 같은 PUT, 같은 동기화. 개인 알람에도 Participation이 있어(멤버십 epoch null) 개인과 그룹이 한 모델. 남의 설정 수정 불가 규칙(7.1)을 그대로 받음 |
| C. 기기별 로컬(울림 방식처럼 `device_alarm_setting`) | 기기마다 따로 | 서버 변경이 없지만 휴대폰, 웹, PC에서 세 번 골라야 함 |
| A+B. 그룹 공통 기본 + 개인 덮어쓰기 | 관리자가 기본, 멤버가 바꿀 수 있음 | 값이 두 겹이라 화면과 규칙이 복잡. 필요해지면 B 위에 나중에 더할 수 있음 |

B의 세부:

- 값은 문자열. 서버와 shared가 아는 목록(`AlarmSound.KNOWN`)은 `system_default`와 1.1절의 Larmu id 7개. 소리를 더하면 목록과 Flyway CHECK를 함께 늘린다. 소리를 빼면 값은 남기고 울릴 때 기본음으로 대신한다(아래 '알 수 없는 값'과 같은 처리).
- 알 수 없는 값(새 버전이 더한 소리를 옛 앱이 받음): **원문을 그대로 보존**하고 울릴 때만 기본음으로 대신한다. 옛 앱이 다른 설정을 고쳐 PUT할 때 소리를 덮어쓰지 않도록 `ParticipationUpdate.sound`는 생략 가능(null이면 그대로 둠, 3절).
- 플랫폼 해석은 shared 한 곳: `AlarmSound.resolve(hasSystemAlarmSound)`. `system_default`는 시스템 알람음이 있는 플랫폼(Android)에서 그 소리, 웹과 데스크톱에서는 기본음. 그 밖의 값은 같은 id의 번들 파일, 없으면 기본음.
- 기본값: 새 알람과 새 참여는 `AlarmSound.DEFAULT`. 그룹에 새로 참여한 멤버도 기본음에서 시작한다(다른 멤버 값을 따라가지 않음).
- 두 겹(추가 결정): 동기화 값 `Participation.sound`는 내 모든 기기의 공통 값이고, Android 기기는 그 위에 **기기 로컬 소리**(시스템 소리 URI)를 얹을 수 있다. 울릴 때는 기기 로컬 소리 → (못 열면) Larmu 기본음 순서이고, 기기 로컬 소리가 없을 때만 동기화 값을 쓴다. 못 열 때 동기화 값으로 돌아가지 않고 기본음으로 가는 것은 사용자 결정이다(처음 결정의 '새벽 톤'은 합성 보류로 'Larmu 기본음'이 됨). 서버, 웹, 데스크톱, 다른 Android 기기는 기기 로컬 소리를 모른다.
- 회차 reducer, 행동 게이트, 원격 효과에는 영향이 없다. 소리는 울릴 때 읽는 설정일 뿐 회차 상태나 ID를 바꾸지 않는다. 바꿔도 scheduleVersion을 올리지 않고, 이미 울리는 회차의 소리는 바꾸지 않는다(다음 울림부터).

## 3. :shared 모델과 프로토콜

- `shared/domain`: `object AlarmSound`(문자열 id 위의 함수들: `SYSTEM_DEFAULT`, `DEFAULT = FALLBACK = "larmu_wind_chimes"`, `BUNDLED`(7개, 시트 순서), `KNOWN`, `isKnown`, `isWellFormed`(소문자, 숫자, `_`, 64자 이하), `resolve(id, hasSystemAlarmSound)`(System 또는 Bundled(id)), `resourcePath(id) = "sounds/<id>.wav"`). 도메인이 protocol의 `Platform`에 기대지 않도록 플랫폼 대신 불리언을 받는다. iOS(P1)는 M9 스파이크에서 정한다(지금은 대체음).
- `Participation.sound: String = AlarmSound.DEFAULT`(형식만 검사, 알 수 없는 값도 보존), `ParticipationDto.sound: String = DEFAULT`(옛 서버 응답에 없으면 기본). 둘 다 생성자 맨 끝이라 위치 인자 호출이 그대로 맞는다.
- `ParticipationUpdate.sound: String? = null`. null은 그대로 둠, 값이 있으면 알려진 값만 받음. 서버 400 코드는 기존 검증 오류 형식에 맞춰 `INVALID_SOUND`.
- `RingPlanItem.sound: String`(웹 보조 울림이 회차별로 고름). 스냅숏과 SSE의 참여 DTO에는 `ParticipationDto`를 통해 자동으로 실림.
- `shared/fixtures`: `sound/resolve.json`(플랫폼별 해석, 알 수 없는 값 보존과 대신 울림), 참여 PUT의 null 유지 사례. `:shared:conformance` 러너에 판정 하나 추가.
- PRD 개정 11(2026-12-02 승인, 울림 화면 D가 개정 10): 이전(FR-003 Import)과 그룹 참여 요청이 스누즈 분과 소리를 함께 싣는다(`ImportAlarm.snoozeMinutes/sound`, 생략하면 서버 기본). 이전을 보낸 뒤 이 기기에서 바뀐 값은 참여 설정 쓰기로 이어 보낸다. 전에는 이전이 정의만 올려 로그인 전에 고른 스누즈 분과 소리가 서버 기본값으로 덮였다.

## 4. 로컬 원장 (shared/storage, SQLDelight)

- 현재 스키마 v13(마지막 `12.sqm`). `13.sqm`: `consent_state`에 `sound TEXT NOT NULL DEFAULT 'larmu_wind_chimes'`. 표가 테이블 제약으로 끝나 `ADD COLUMN`이면 현재 DDL과 글자가 달라지므로 12.sqm처럼 이름 바꾸고 새로 만들고 복사한다(`LedgerMigrationTest`가 새 스키마와 같음을 증명). 보류 중인 참여 쓰기(outbox `ParticipationUpdate` JSON)는 필드만 늘어 테이블 변경 없음.
- 로그인 전 로컬 알람: 스누즈 분과 같은 길(`wantedSnoozeMinutes`)로 `wantedSound(ns, alarmId, userId)`. 마지막으로 고른 값이 서버 확인 전이어도 울림에 쓰인다.
- 같은 `13.sqm`에서 기기 로컬 소리: `device_alarm_setting`(이미 기기 로컬, 서버로 보내지 않는 표)에 `sound_uri TEXT`(null = 없음), `sound_title TEXT`(고를 때의 제목, 확인과 표시용), `sound_missing INTEGER NOT NULL DEFAULT 0`. 수신 스위치와 binding revision을 서버에 쓰는 기존 경로에는 이 열들을 싣지 않는다(시험으로 고정).
- 로그인 전 알람을 계정으로 옮길 때(Import, 알람 ID가 바뀜) `device_alarm_setting` 행을 옮기는 기존 경로가 새 열도 옮기는지 `MoveAlarmLedgerTest`로 확인한다. 로그아웃으로 그 계정의 로컬 행이 지워지면 기기 로컬 소리도 지워진다.
- `LedgerMigrationTest`에 13 추가(옛 행은 null, 읽으면 기본).
- Direct Boot: DE 사본(`engine-direct-boot.json`)의 회차 항목에 `sound`를 더한다. 없으면 기본. 앱 리소스(raw)는 DE에서도 읽히므로 잠금 상태에서도 고른 Larmu 소리가 난다. 시스템 알람음 URI는 잠금 중 열리지 않을 수 있어 그때는 풍경(기존 대체 사슬). 기기 로컬 소리는 DE 사본에 `deviceSound: true` 표시만 넣고 URI와 제목은 넣지 않는다. 잠금 해제 전 울림은 이 표시가 있으면 바로 풍경(6절).

## 5. 서버 (Flyway, API)

- 마이그레이션 번호: V12(2026-12-02 리뷰). V9(QR)와 V11(설치 키)이 이 작업 없이 먼저 운영에 나가고, Flyway는 적용된 최신보다 낮은 번호를 거부한다(outOfOrder 꺼짐). V10은 비운다.
- `V12__participation_sound.sql`: `ALTER TABLE participations ADD COLUMN sound TEXT NOT NULL DEFAULT 'larmu_wind_chimes' CHECK (sound IN ('system_default', 'larmu_wind_chimes', 'larmu_pendulum_clock', 'larmu_wind_up_clock', 'larmu_electronic_alarm', 'larmu_dawn_birds', 'larmu_blackbird', 'larmu_steel_drum'))`. 기존 행은 풍경(D3).
- `PUT /api/v1/alarms/{id}/participation`: `sound` 생략은 유지, 값은 shared 검증 함수로 판정. revision CAS와 멱등은 기존 그대로. 소리만 바뀌어도 participation revision이 오르고, 스누즈 분을 바꿀 때와 같은 참여 변경 이벤트가 같은 대상에게 NORMAL로 간다(정의 변경 아님).
- `POST /api/v1/imports` 항목의 `snoozeMinutes`, `sound`: 허용 값만(`INVALID_SNOOZE_MINUTES`, `INVALID_SOUND`), 생략하면 기본.
- `GET /api/v1/ring-plan` 항목에 `sound`. 웹 계약 골든(`WebContractTest`)과 `pnpm -C web test:contract` 갱신.
- 개인정보: 소리 선택은 본인 설정이라 그룹 API, 다른 멤버 응답에 내보내지 않는다. JSON 내보내기(FR-019)에는 본인 참여 설정으로 포함.
- 운영 반영(마이그레이션 실행)은 사용자 승인 후, 서버 먼저 웹은 같은 릴리스.

## 6. Android

### 편집 화면 (shared/ui, androidMain 포트)

- 알람 편집의 '울림 방식' 행 아래에 '알람음' 행. 누르면 시트: 휴대폰 기본 알람음, 채택한 Larmu 소리들(기본음에 '기본'), 그 아래 '이 휴대폰에서만' 구역의 '휴대폰 소리 고르기'. 라디오 의미(TalkBack "선택됨"), 행 48dp 이상.
- 행을 누르면 고르면서 바로 미리 듣기(약 3초, 점점 커짐 없이). 다시 누르거나 시트를 닫거나 앱이 뒤로 가면 멈춤. 공통 화면은 포트 `SoundPort`(`preview`, `previewDevice`, `stopPreview`, `pickDeviceSound`)만 부르고, Android 구현은 `AndroidSoundPort`(`MediaPlayer`, USAGE_ALARM, 알람 음량, 4초). 데스크톱은 기본 구현(아무것도 안 함)이라 목록만 보이고 미리 듣기는 L7b에서.
- '진동만'이어도 알람음은 그대로 고를 수 있다(다른 기기에 쓰임). 고른 울림 방식을 글자로 되풀이하는 안내는 두지 않는다(2026-12-02 사용자 지시, 섹션 제목 옆 '내 설정' 꼬리표도 제거). 알람 음량 0이면 기존 `edit.soundOnlyMuted*` 안내를 보인다.
- 그룹 알람 편집에서도 같은 행(본인 참여 설정). 관리자도 남의 소리는 바꾸지 못함.

### 울림 (AlarmRingingService)

- `RingRequest.sound`(intent extras와 DE 사본에 저장). 엔진이 예약 시 `wantedSound`를 읽어 넣는다.
- 소스 사슬(순수 함수 `SoundSource.chain(sound)`로 분리해 단위 시험):
  - Larmu 소리: 번들 raw → 실패하면 시스템 알람음 → 실패하면 `AUDIO_FAILED`(진동 대신 규칙 그대로).
  - `system_default`: 시스템 알람음 URI → 실패하면 번들 기본음.
  - 알 수 없는 값: 번들 기본음부터.
  - 기기 로컬 소리가 있으면 맨 앞: 사용자 잠금이 풀린 상태에서만 그 URI → 실패하면 번들 기본음 → 시스템 알람음 → `AUDIO_FAILED`. 잠금 해제 전이면 URI를 시도하지 않고 기본음부터.
  - 로그 `AUDIO_STARTED`에 `source`(system/bundled/device)와 `sound` id. 기기 로컬 소리의 URI와 제목은 로그에 남기지 않고 실패는 `DEVICE_SOUND_FAILED`(사유 분류만).
- 점점 커짐: 250 ms마다 `MediaPlayer.setVolume`으로 `AlarmSound.ramp`의 dB 직선 값을 준다(실제 시간 기준, 20초 -30 dB에서 한 단계 약 0.4 dB). VolumeShaper는 반복 재생에서 시간 기준이 기기마다 애매해 쓰지 않았다(구현 때 변경). 시스템 알람 음량은 바꾸지 않는다. 스누즈 뒤 다시 울림, 지연 울림은 처음부터 커진다. `system_default`와 기기 로컬 소리에는 적용하지 않는다.
- 여러 회차가 겹치면 플레이어는 하나라 먼저 소리를 낸 회차의 소리를 유지하고, 소리 회차가 모두 끝날 때까지 바꾸지 않는다.
- 바꾸지 않는 것: USAGE_ALARM 속성, 포커스 재시도와 화면 표시 때 재요청, 통화 중 보류, '소리만'인데 안 들리면 진동 대신, 10분 종료, FGS 타입.
- 제한 모드(정확 권한 없음)의 알림 채널 소리는 채널마다 고정이라 알람별 소리를 적용하지 않는다(지금처럼 시스템 알람음 1회). 문서와 준비 상태 설명에 남긴다.
- 자산: `res/raw/larmu_*.ogg`(OGG가 없는 소리만 `.wav`). Gradle 복사 작업이 `ui-contract/sound/manifest.json` 목록에서 생성 res 디렉터리로 넣고, 목록의 모든 id에 파일이 있는지 빌드에서 확인한다. OGG에는 `ANDROID_LOOP=true` 주석을 넣어 반복 이음새를 매끄럽게 한다.

### 이 휴대폰에서만: 시스템 소리 선택 창 (추가 결정 2026-12-01)

- 진입: 소리 시트 아래 '이 휴대폰에서만' 구역의 '휴대폰 소리 고르기'. `registerForActivityResult`로 `RingtoneManager.ACTION_RINGTONE_PICKER`를 연다. extras: `EXTRA_RINGTONE_TYPE = TYPE_ALARM`(D9), `EXTRA_RINGTONE_SHOW_DEFAULT = false`(기본 알람음은 위 목록에 있음), `EXTRA_RINGTONE_SHOW_SILENT = false`(무음은 '진동만'으로), `EXTRA_RINGTONE_EXISTING_URI = 지금 값`, `EXTRA_RINGTONE_TITLE = 알람음`. 결과는 `EXTRA_RINGTONE_PICKED_URI`, 취소하면 그대로.
- 선택 창이 없는 기기를 위해 `resolveActivity`로 확인하고 없으면 행을 숨긴다. Android 11+ 패키지 가시성 때문에 매니페스트에 `<queries><intent><action android:name="android.intent.action.RINGTONE_PICKER"/></intent></queries>`를 더한다. 선택 창은 시스템(AOSP SoundPicker 또는 제조사 화면)이라 모양과 '추가' 버튼 유무가 기기마다 다르고, 미리 듣기는 선택 창이 한다.
- 시스템 기본 설정은 바꾸지 않는다: `setActualDefaultRingtoneUri`를 부르지 않고 `WRITE_SETTINGS`도 요청하지 않는다. 고른 URI는 `device_alarm_setting.sound_uri`에만 저장한다.
- 고른 직후 확인: `contentResolver.openAssetFileDescriptor(uri, "r")`로 열어 보고 닫는다. 열리면 제목(`Ringtone.getTitle` 또는 MediaStore `TITLE`)과 함께 저장. 못 열면 저장하지 않고 "이 소리는 쓸 수 없어요". 새 권한(`READ_MEDIA_AUDIO`, `READ_EXTERNAL_STORAGE`)은 요청하지 않는다(D10).
- 시트에서의 의미: 위 목록(동기화 값)을 고르면 기기 로컬 소리를 지운다. '휴대폰 소리'를 고르면 동기화 값은 그대로 두고, 선택된 행에 제목과 "다른 기기에서는 {이름}"을 보인다. 구역 아래 한 줄 "못 열면 Larmu 기본음이 울려요".
- 삭제와 접근 불가:
  - 울릴 때 못 열면 기본음으로 울리고 `sound_missing = 1`.
  - 앱이 앞에 올 때와 원장 대사 때 기기 로컬 소리들을 열고 닫기만 해서 `sound_missing`을 갱신한다. 제목이 저장된 제목과 다르면(미디어 다시 색인, Android 12+ 기기 간 이전으로 원장이 새 폰에 옮겨짐 — `allowBackup=false`가 기기 간 이전까지 막지는 않음) 없음으로 본다.
  - `sound_missing`이면 편집 행에 "찾을 수 없어 Larmu 기본음이 울려요". 준비 상태 항목으로는 올리지 않는다.
  - 저장된 URI를 자동으로 지우지 않는다(SD 카드를 다시 꽂으면 돌아올 수 있음).
- Direct Boot(재부팅 뒤 첫 잠금 해제 전): 사용자가 추가한 소리는 외부 저장소라 열 수 없고, 내장 소리도 미디어 제공자를 거쳐 열려 보장이 없다. `UserManager.isUserUnlocked()`가 아니면 URI를 시도하지 않고 바로 기본음. 실기기 결과는 기록만 하고 1차 규칙은 바꾸지 않는다.
- 재생은 같은 `MediaPlayer`(USAGE_ALARM, 반복), 점점 커짐 없음.
- 범위: 웹, 데스크톱, iOS에는 이 기능이 없다(서버가 모름).

## 7. 웹

- 참여 설정 편집(`web/src/participation`): '알람음' 선택(라디오 목록), 각 항목 옆 미리 듣기 버튼(사용자 동작 안에서 재생). '휴대폰 기본 알람음'은 보이되 보조 문구로 "웹과 PC에서는 Larmu 기본음이 울려요". 저장은 기존 PUT에 `sound`만 더함.
- 울림(`ringing/sound.ts`): 지금은 코드로 합성한 2초 비프. 바꾼 뒤에는 회차의 `sound`를 해석해 같은 파일을 `fetch` + `decodeAudioData`로 `AudioBuffer`를 만들고 `loop = true`(끊김 없음, 미리 듣기 페이지와 같은 방식). 회차 목록을 받을 때 쓰일 소리를 미리 받아 디코드해 둔다. 받지 못했으면(오프라인 등) 지금의 합성 비프로 대신 울린다.
- 점점 커짐: `GainNode`에 `setValueAtTime(10^(fromDb/20))` 후 `exponentialRampToValueAtTime(1, +seconds)`. 얼었다 깨어난 탭(W11)은 남은 시간만큼 이어 간다.
- 시험 소리(울림 켜기 3단계): 기본음 2.5초로 바꾼다.
- 파일: 빌드가 `ui-contract/sound/manifest.json` 목록을 Vite 자산으로 가져와 해시 이름과 긴 캐시를 받는다. 같은 출처라 CSP 변경 없음. 형식은 WAV로 시작하고, OGG가 생기면 `canPlayType('audio/ogg; codecs=vorbis')`로 고르고 WAV를 대체로 둔다.
- 출처 표기: 정보 페이지에 1.4절 목록.
- NFR-010: 무음 루프나 Wake Lock을 새로 쓰지 않는다.

## 8. 데스크톱 (M10 L7b와 연결)

- L7b 오디오는 `javax.sound.sampled.Clip` 반복이다. 48 kHz 16 bit PCM WAV를 그대로 쓰고 `clip.loop(LOOP_CONTINUOUSLY)`로 끊김 없이 돈다. 리소스는 Gradle이 manifest 목록에서 복사(m10 계획의 `alarm_tone.wav` 한 개 복사를 이 목록으로 바꿈). 데스크톱은 설치 크기 부담이 작아 OGG 디코더를 넣지 않고 WAV를 쓴다.
- 점점 커짐: `FloatControl.Type.MASTER_GAIN`(dB)을 50ms마다 `fromDb`에서 0으로. 컨트롤이 없으면 램프 없이. `pw-play`/`paplay` 대체 경로는 이음새에 짧은 틈이 생길 수 있고 램프가 없다(실기 기록만).
- 시스템 볼륨, 음소거, 방해 금지는 바꾸지 않는다. `system_default`는 기본음.
- 편집 화면과 오픈소스 라이선스 화면은 shared/ui 공통.
- 이 브랜치의 범위는 계약까지: shared `AlarmSound.resourcePath(id)`(클래스패스 `sounds/<id>.wav`), `ui-contract/sound/`의 WAV와 manifest, 공통 시트와 오픈소스 라이선스 화면. 데스크톱 쪽 Gradle 복사, Clip 재생, 램프, 미리 듣기 포트 구현은 L7b(m10-desktop)에서 이 계약대로 연결한다(남은 이슈).

## 9. 진동, 울림 방식, 포커스, 음량

- 울림 방식(소리+진동, 소리만, 진동만)은 기기별 로컬 그대로. 소리 종류는 사람×알람 동기화. 둘은 독립이다.
- 진동 패턴은 바꾸지 않는다.
- 오디오 포커스: 울림은 기존 GAIN_TRANSIENT와 USAGE_ALARM 그대로. 미리 듣기는 GAIN_TRANSIENT를 요청하고 멈추면 반납. 거부돼도 미리 듣기는 하지 않는다.
- 음량: 어떤 플랫폼도 시스템 음량을 바꾸지 않는다. 점점 커짐은 그 음량 안에서의 비율이다. 소리를 -16 LUFS 근처로 맞춰 바꿔도 크기가 크게 달라지지 않게 했다(작게 남은 것은 1.1절).

## 10. 문구 (ui-contract/i18n/strings.json 절차)

기존 `sound.*`는 울림 방식이라 헷갈리지 않게 `tone.*`를 쓴다. 짧게, 가운데점 없이. 키 이름은 구현 때 ui-contract 관례에 맞춰 조정할 수 있다.

| 키 | ko | en |
|---|---|---|
| `tone.title` | 알람음 | Alarm sound |
| `tone.system_default` | 휴대폰 기본 알람음 | Phone alarm sound |
| `tone.larmu_wind_chimes` | 풍경 | Wind chimes |
| `tone.larmu_pendulum_clock` | 괘종시계 | Pendulum clock |
| `tone.larmu_wind_up_clock` | 태엽 자명종 | Wind-up clock |
| `tone.larmu_electronic_alarm` | 전자 알람 | Electronic alarm |
| `tone.larmu_dawn_birds` | 새벽 새소리 | Birds at dawn |
| `tone.larmu_blackbird` | 검은지빠귀 | Blackbird |
| `tone.larmu_steel_drum` | 스틸드럼 | Steel drum |
| `tone.default` | 기본 | Default |
| `tone.systemElsewhere` | 웹과 PC에서는 Larmu 기본음이 울려요 | Web and PC play Larmu's default |
| `tone.preview` / `tone.stopPreview` | 미리 듣기 / 그만 듣기 | Preview / Stop |
| `tone.deviceSection` | 이 휴대폰에서만 | This phone only |
| `tone.pickDevice` | 휴대폰 소리 고르기 | Choose a phone sound |
| `tone.otherDevices` | 다른 기기에서는 {name} | Other devices: {name} |
| `tone.deviceFallback` | 못 열면 Larmu 기본음이 울려요 | Plays Larmu's default if it can't open |
| `tone.deviceMissing` | 찾을 수 없어 Larmu 기본음이 울려요 | Not found, plays Larmu's default |
| `tone.deviceUnusable` | 이 소리는 쓸 수 없어요 | Can't use this sound |
| `about.licenses` | 오픈소스 라이선스 | Open source licenses |
| `about.sounds` | 알람음 | Alarm sounds |
| `about.changedNote` | 음량 맞춤과 반복 구간 정리를 위해 바꿨어요 | Changed to even out volume and loop cleanly |

'Larmu 기본음'은 조사(으로/로)가 이름에 따라 바뀌지 않게 "이 울려요" 꼴로 썼다.

## 11. 리스크

| 리스크 | 대응 |
|---|---|
| 업로더가 남의 저작물을 CC0로 올린 경우 | 출처를 작성자가 직접 녹음하고 장비를 적는 BigSoundBank와 팩 라이선스가 있는 Kenney로 한정. 익명 업로드 위주인 Freesound는 쓰지 않음 |
| 녹음 소리가 휴대폰 스피커에서 약하거나 거침(괘종과 스틸드럼은 300 Hz 아래 에너지가 있어 작은 스피커에서 얇게 들릴 수 있음) | 실기기(S24+, A40, K11)에서 최대 알람 음량으로 확인. 자명종 고역과 전자 알람 잡음은 C1에서 다듬음 |
| 전자 알람 원본이 아주 작게 녹음됨(-41 dB RMS) | 노이즈 게이트로 비프 사이를 24 dB 줄임. 그래도 거슬리면 다른 BigSoundBank 버저(#2, #3)로 바꿈 |
| 20초 램프 동안 못 깸 | 램프는 20초 뒤 최대, 10분 울림 중 첫 20초만 작음. D4 |
| 옛 앱이 새 소리 값을 덮어씀 | `sound` 생략은 유지 규칙, 알 수 없는 값 원문 보존, 시험으로 고정 |
| WAV로 APK가 약 9 MB 커짐(7개 합계) | OGG로 약 1.4 MB(완료) |
| Safari의 Ogg Vorbis 지원 불확실 | 웹은 WAV 대체를 항상 둠 |
| 시스템 알람음 URI가 잠금 중 안 열림 | 번들 기본음으로 대신 |
| 제조사 선택 창이 extras를 무시하거나 다른 URI 형식을 돌려줌 | 결과 URI를 열어 보고 저장, 실기기 3종(S24+ One UI, K11 AOSP, J2 Pro Lineage)에서 확인 |
| 사용자가 추가한 소리가 권한 때문에 안 열림 | 고를 때 확인해 저장하지 않음(D10) |
| 미디어 ID가 다른 파일을 가리킴 | 저장한 제목과 비교해 다르면 없음 처리, 기본음으로 울림 |

## 12. 테스트

| 층 | 내용 | 명령 |
|---|---|---|
| 자산 | 가공 결정성, 트루 피크, 라우드니스, ui-contract와 미리 듣기 사본 일치 | `python3 -E -P tools/sound/prep.py --check` |
| 출처 | manifest의 모든 소리에 라이선스, 작성자, URL, 해시가 있고 오픈소스 라이선스 화면 데이터에 들어감 | `./gradlew :shared:ui:desktopTest` |
| shared | `AlarmSound` 해석, 알 수 없는 값 보존, manifest id와 `KNOWN`이 같음, 문구 이름과 manifest 이름이 같음, fixture | `./gradlew :shared:jvmTest :shared:testAndroidHostTest` |
| storage | 13 마이그레이션, consent_state 왕복, outbox의 `sound`, `wantedSound`, `device_alarm_setting` 새 열 왕복과 서버 쓰기에 안 실림, 알람 이동 때 함께 이동 | `./gradlew :shared:storage:jvmTest` |
| 서버 | Flyway, PUT 유지/변경/잘못된 값 400, 다른 멤버에게 안 보임, ring-plan과 스냅숏의 `sound`, 웹 계약 골든 | `./gradlew :server:test` 뒤 `pnpm -C web test:contract` |
| Android | 소스 사슬(기기 로컬 소리 있음/없음, 잠금 전후, 열기 실패), 램프 곡선 점, RingRequest와 DE JSON 왕복, 선택 창 결과 처리, 편집 시트 | `./gradlew :androidApp:assembleDebug`, 단위 시험 |
| shared/ui | 시트, 보조 문구, 미리 듣기 포트, 오픈소스 라이선스 화면 | `./gradlew :shared:ui:desktopTest` |
| 웹 | 편집 저장(null 유지), 회차 소리 선택, 램프 일정(가짜 AudioContext), 받기 실패 시 합성 대체, 정보 페이지 출처 | `pnpm -C web test`, `pnpm -C web build` |
| 문구 | ui-contract 절차 | `node ui-contract/scripts/strings.mjs --check && node ui-contract/scripts/check-tokens.mjs && pnpm -C web test:gen` |
| 실기기 | 채택한 소리마다 실제 울림과 크기, 점점 커짐, 잠금과 Direct Boot, 통화 중, 방해 금지, 음량 0, 휴대폰 기본, 미리 듣기, 선택 창으로 고른 내장 소리와 추가한 파일, 그 파일 삭제 뒤 울림, 재부팅 뒤 잠금 해제 전 울림 | 사용자 기기. 예약 성공을 울림으로 보고하지 않음 |
| 데스크톱 | Clip 루프와 MASTER_GAIN 램프(가짜 컨트롤), 실기 소리 | `./gradlew :desktopApp:test`, 사용자 PC |

## 13. 단계 (커밋 단위, 브랜치 `sound`)

| 단계 | 내용 |
|---|---|
| S0, S0b | 합성 톤과 음원 후보, 미리 듣기, 계획(master에 있음) |
| C1 | 확정: CC0 7개로 정리(AOSP, 합성 제거), 노이즈 게이트와 고역 기울기, `ui-contract/sound/`, 이 확정본 (커밋 c1f1e98) |
| C2 | shared: `AlarmSound`, `Participation.sound`, DTO, `ParticipationUpdate.sound?`, `RingPlanItem.sound`, fixture와 conformance, manifest 일치 시험 (bb189a5) |
| C3 | 서버: Flyway V12(처음 V10, ef3c9d9), 매핑, PUT 검증(`INVALID_SOUND`), ring-plan, 시험, 웹 계약 골든 (ef3c9d9) |
| C4 | storage `13.sqm`(consent_state.sound, device_alarm_setting 기기 로컬 소리 열), LocalLedger(`wantedSound`, 쓰기, 기기 로컬 소리) (233fc2e) |
| C5 | Android 엔진과 울림: 소리를 RingRequest, intent, DE 사본에 싣고, 소스 사슬, VolumeShaper 램프, raw 자원 생성, `alarm_tone.wav` 제거 |
| C6 | shared/ui 알람음 시트(개인, 그룹), `SoundPort`(미리 듣기, 휴대폰 소리 고르기), 문구 |
| C7 | Android 휴대폰 소리 고르기(기기 로컬): C6과 같은 포트라 한 커밋 |
| C8 | 설정 > 정보 > 오픈소스 라이선스 화면(알람음, 글꼴, 라이브러리). 라이브러리 목록은 AboutLibraries 15.3.0 `:androidApp:exportLibraryDefinitions`(따로 실행, release 의존성 178개)로 만들어 커밋 |
| C9 | 웹: 참여 설정의 알람음, 미리 듣기, 파일 기반 울림과 램프, 합성 비프 대체, 시험 소리, 알람음 출처 |
| C10 | 문서: README(지금 worklog.md) 결정 기록, PRD 개정 11(7.1 Participation `sound`, 7.2 참여 쓰기와 이전, 7.3 ALARM_UPSERT) |
| C11 | OGG 압축: 사용자 범위 venv의 soundfile로 `prep.py`가 함께 생성, Android와 웹은 OGG |

엔진 이동(M10 L1~L2)과 겹치는 C5는 병합 순서를 오케스트레이터가 조율한다.

## 14. 결정 (2026-12-01 확정)

| # | 항목 | 결정 |
|---|---|---|
| D8 | 채택 | CC0 7개 전부 + Android '휴대폰 기본 알람음' + '휴대폰 소리 고르기'. 기본음과 대체음(못 열 때, Direct Boot, 웹과 PC의 `system_default`)은 풍경 |
| D11 | AOSP 소리 | 제외(저장소에서도 제거) |
| D1 | 저장 위치 | 사람×알람(Participation) |
| D2 | 그룹 알람 | 멤버마다 자기 소리 |
| D3 | 지금 있는 알람 | 풍경 |
| D4, D5 | 점점 커짐 | 소리마다 고정(1.1절), 휴대폰 소리에는 없음 |
| D6 | 압축 | OGG Vorbis(libsndfile, 품질 약 7, 합계 약 1.4 MB), 데스크톱은 WAV (완료) |
| D7 | 웹과 PC의 '휴대폰 기본 알람음' | 보이고 "웹과 PC에서는 Larmu 기본음이 울려요" |
| D9 | 선택 창 | 알람음 목록(`TYPE_ALARM`) |
| D10 | 파일 읽기 권한 | 요청 안 함 |
| D12 | 출처 표기 | 설정 > 정보 > 오픈소스 라이선스 |
