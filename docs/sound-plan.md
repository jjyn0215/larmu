# 알람음 선택 계획 (라이선스가 분명한 음원 기반)

기준: 사용자 결정 2026-12-01.
1. "Larmu 자체 알람음 + 선택": Android, 웹, 리눅스가 같은 알람음 묶음을 쓰고 알람마다 소리를 고른다. Android는 '휴대폰 기본 알람음'도 선택지로 남긴다.
2. 추가 결정: Android는 시스템 소리 선택 창으로 폰의 다른 소리를 그 알람에만 고를 수 있다(6절 '이 휴대폰에서만').
3. 방향 변경: "합성음 자체가 별로다. 사용 가능한 음원을 찾아서 하는 게 낫겠다." 합성 톤(`tools/sound/gen.py`, `design/sound/synth/`)은 보류하고, 상업 앱에 넣어 재배포할 수 있는 라이선스의 기존 음원에서 후보를 골랐다.

PRD 4절(알람 편집 "개인 소리", 그룹은 "참여자별 설정이 분리됨"), 6.3-4(울림), 7.1(Participation), NFR-003/010, README의 울림 방식 기록, [m10-linux-plan](m10-linux-plan.md) 3절(L7b 오디오)을 따른다. 앱 코드는 아직 바꾸지 않았다.

## 0. 요약

- 후보 11개: AOSP 알람음 4개(Apache 2.0), BigSoundBank 녹음 6개(CC0), Kenney 징글 1개(CC0). 미리 듣기는 [design/sound/index.html](../design/sound/index.html), 출처와 표기 문구는 [design/sound/LICENSES.md](../design/sound/LICENSES.md). 사용자가 들어 보고 4~6개와 기본음을 고른다(14절 D8).
- 저장 위치 권장: **알람 정의가 아니라 사람×알람 설정(Participation)에 `sound`**. 스누즈 분과 같은 자리다. 개인 알람이면 결과가 알람 정의에 둔 것과 같고, 그룹 알람이면 멤버마다 자기 소리를 고른다(2절).
- 값: `system_default`(Android 전용 뜻, 웹과 PC에서는 기본음), 채택한 소리마다 Larmu 고유 id(`larmu_chimes`처럼 성격 이름, 원본 파일 이름이 아님). 기본값은 채택할 때 하나 정한다(`AlarmSound.DEFAULT`).
- 점점 커짐은 파일에 굽지 않고 재생기가 manifest의 `ramp`로 적용한다.
- 울림 방식(소리+진동, 소리만, 진동만)은 지금처럼 기기별 로컬 그대로.
- Android 기기 로컬 소리: 시스템 소리 선택 창으로 고른 URI를 그 기기의 그 알람에만 저장한다. 동기화하지 않고, 있으면 동기화 값보다 먼저 쓴다. 열지 못하면(삭제, 권한, 잠금 해제 전) Larmu 기본음으로 울린다. 시스템 기본 알람음 설정은 바꾸지 않는다.
- 출처 표기: 설정의 '정보 > 오픈소스 라이선스' 화면(Android, 데스크톱 공통)과 웹 정보 페이지. Apache 2.0 소리를 채택하면 전문과 NOTICE도 넣는다(1.4절).

## 1. 소리 자산

### 1.1 후보

| id | 종류 | 이름 | 출처, 라이선스 | 한 바퀴 | 정규화 뒤 |
|---|---|---|---|---|---|
| `aosp_awaken` | 부드러운 | Awaken | AOSP, Apache 2.0 | 23.8초 | -16 LUFS |
| `bsb_wind_chimes` | 부드러운 | 풍경 | BigSoundBank (Pierre SIBANARCO), CC0 | 16초 | -17.8 LUFS |
| `aosp_rise` | 벨과 종 | Rise | AOSP, Apache 2.0 | 8.9초 | -16 LUFS |
| `aosp_helium` | 벨과 종 | Helium | AOSP, Apache 2.0 | 8.9초 | -17 LUFS |
| `bsb_pendulum` | 벨과 종 | 괘종시계 | BigSoundBank, CC0 | 16.5초 | -16 LUFS |
| `bsb_mechanical_clock` | 전통 자명종 | 태엽 자명종 | BigSoundBank, CC0 | 16초 | -16 LUFS |
| `bsb_electronic_alarm` | 디지털 | 전자 알람 | BigSoundBank, CC0 | 21.9초 | -16 LUFS |
| `bsb_birds_dawn` | 자연 | 새벽 새소리 | BigSoundBank, CC0 | 20초 | -16.8 LUFS |
| `bsb_blackbird` | 자연 | 검은지빠귀 | BigSoundBank (Le tiroir du fond), CC0 | 5초 | -16 LUFS |
| `aosp_gallop` | 경쾌한 | Gallop | AOSP, Apache 2.0 | 10.8초 | -23.1 LUFS |
| `kenney_steel` | 경쾌한 | 스틸드럼 | Kenney, CC0 | 2.3초 | -16 LUFS |

- 출처 우선순위는 지시대로 CC0 → Apache 2.0 → CC-BY 4.0. CC-BY 4.0 후보(Google Material sound resources)는 원문 페이지가 사라져 라이선스를 확인하지 못해 넣지 않았다. Pixabay, Mixkit, Zapsplat, Google Assistant 사운드 라이브러리는 원문을 확인해 제외 사유를 LICENSES.md에 적었다.
- 이름과 설명은 측정한 사실(길이, 반복)과 원제에서만 붙였다. 성격은 미리 듣기로 판단한다.
- -16 LUFS보다 작은 후보는 순간 최대가 커서 리미터 3 dB 한도 안에서 거기까지만 올렸다(Gallop은 크레스트 팩터 약 24 dB의 타격음이라 -23 LUFS). 채택하면 실제 크기를 실기기에서 다시 듣는다.

### 1.2 파일과 가공

```
design/sound/
  index.html, README.md, LICENSES.md
  candidates/sources/    받은 원본(실행하지 않는 데이터). 긴 녹음 3개는 쓰는 구간만 무손실로 잘라 보존
  candidates/prepared/   가공본, 48 kHz 16 bit 모노 WAV, 끊김 없는 루프
  candidates/wave/       파형 SVG
  candidates/manifest.json(.js)  출처, 라이선스, 해시, 가공 내용, 측정값
  synth/                 보류한 합성 톤
tools/sound/
  candidates.json  후보 명세(출처, 구간, 가공 방식)
  decode.cjs       headless Chrome 디코더(OGG, WAV 등 → 모노 48 kHz). 컨테이너에 오디오 디코더가 없어서
  excerpt.py       긴 WAV에서 무손실 구간 자르기
  prep.py          가공(결정적, --check)
  gen.py           합성 톤(보류)
```

- 가공은 지시 범위만: 직류 제거, 길이 정리와 루프(소절 뒤 무음, 또는 구간 끝을 처음에 동일 전력 교차 페이드), 3 ms 가장자리 페이드, 라우드니스 정규화(BS.1770-4를 루프에서 순환 측정, 트루 피크 -1 dBTP 이하, 리미터 최대 3 dB). EQ와 잡음 제거는 하지 않았다.
- 원본 보존: 받은 파일을 그대로 두고 SHA-256을 manifest에 남긴다. 6분짜리 새소리(108 MB), 4분 풍경(65 MB), 40초 괘종(5.7 MB)은 저장소에 통째로 넣지 않고 쓰는 구간(22초, 18초, 18초)을 원래 형식 그대로 잘라 넣고, 전체 파일 해시와 구간 위치를 기록했다(같은 URL에서 다시 받아 확인 가능).
- 받은 파일은 신뢰하지 않는 데이터로 다뤘다: 전용 디렉터리, 실행 없음, 스크립트는 `tools/sound/`에서 경로 인자로, Python은 `-E -P`로 실행(numpy가 사용자 site-packages에 있어 `-I` 대신 환경 변수와 현재 디렉터리만 막음).
- 결정성: `prep.py --check`가 같은 Chrome 버전에서 바이트 단위로 같음을 확인했다(Chrome이 바뀌면 디코딩 결과가 달라질 수 있어 그때는 다시 만들고 커밋).

### 1.3 채택 뒤 제품 자산

- 고른 소리만 `ui-contract/sound/`로 옮긴다(앱, 웹, 데스크톱이 같이 읽는 계약 자리, 문구와 토큰 옆). 파일 이름은 Larmu id(`larmu_chimes.ogg`처럼), manifest에는 id, 이름(ko/en), 기본 여부, 파일, 루프 길이, 측정값, `ramp`, 그리고 출처(원제, 작성자, URL, 라이선스, 표기 문구, 바뀐 내용)를 둔다. 원본 출처를 바꿔 끼워도 저장된 값(id)은 그대로다.
- 압축은 14절 D6. AOSP와 Kenney 원본은 이미 OGG이지만 길이와 음량을 바꿔 다시 인코딩해야 한다. 원본 OGG를 그대로 넣고 재생할 때 manifest의 이득값만 곱하는 방법도 있으나 리미터가 필요한 소리는 더 작아진다.
- 기존 `androidApp/src/main/res/raw/alarm_tone.wav`(16 kHz 비프, 시스템 알람음 실패 때 대체)는 S5에서 기본음으로 바꾸고 지운다. M10 계획의 "alarm_tone.wav 복사"도 이 목록 복사로 바뀐다(8절).

### 1.4 출처 표기 (앱 안)

- 자리: 설정의 '정보' 아래 '오픈소스 라이선스' 화면(shared/ui 공통이라 Android와 데스크톱이 같이 씀). 지금 앱에는 이 화면이 없지만, AndroidX, Ktor 같은 Apache 2.0 라이브러리의 NOTICE 때문에도 필요하다. 라이브러리 목록은 생성 도구(예: Compose Multiplatform을 지원하는 AboutLibraries)로, 알람음은 `ui-contract/sound/manifest.json`의 출처로 한 화면에 그린다. 웹은 정보 페이지(또는 바닥글 링크)에 같은 목록.
- 문구는 LICENSES.md '앱에 넣을 표기 문구'를 쓴다. CC0는 의무가 아니지만 작성자와 사이트를 적는다. Apache 2.0 소리를 하나라도 채택하면 전문, NOTICE, "음량 맞춤과 반복 구간 정리를 위해 바꿨어요"를 함께 둔다.
- 알람음 시트 자체에는 출처를 보이지 않는다(짧은 화면 유지). 시험으로 manifest의 모든 소리가 출처 화면 데이터에 있는지 확인한다(12절).

## 2. 도메인: 소리는 누구의 설정인가

| 안 | 내용 | 판단 |
|---|---|---|
| A. 알람 정의 `AlarmDefinition.sound` | 개인은 주인이, 그룹은 관리자가 고르고 모두 같은 소리 | 그룹에서 남이 고른 소리를 강요. 소리만 바꿔도 그룹 정의 revision이 올라 409 비교 화면, 모든 멤버에게 정의 변경 푸시. PRD 4절 "개인 소리", "참여자별 설정 분리"와 어긋남 |
| **B. 사람×알람 `Participation.sound`(권장)** | 내가 이 알람에 고른 소리, 내 Android, 웹, PC 모두 같음 | 스누즈 분(`snoozeMinutes`)과 같은 자리, 같은 PUT, 같은 동기화. 개인 알람에도 Participation이 있어(멤버십 epoch null) 개인과 그룹이 한 모델. 남의 설정 수정 불가 규칙(7.1)을 그대로 받음 |
| C. 기기별 로컬(울림 방식처럼 `device_alarm_setting`) | 기기마다 따로 | 서버 변경이 없지만 휴대폰, 웹, PC에서 세 번 골라야 함 |
| A+B. 그룹 공통 기본 + 개인 덮어쓰기 | 관리자가 기본, 멤버가 바꿀 수 있음 | 값이 두 겹이라 화면과 규칙이 복잡. 필요해지면 B 위에 나중에 더할 수 있음 |

권장 B의 세부:

- 값은 문자열. 서버와 shared가 아는 목록은 `system_default`와 채택한 Larmu id들. 소리를 더하면 목록과 Flyway CHECK를 함께 늘린다. 소리를 빼면 값은 남기고 울릴 때 기본음으로 대신한다(아래 '알 수 없는 값'과 같은 처리).
- 알 수 없는 값(새 버전이 더한 소리를 옛 앱이 받음): **원문을 그대로 보존**하고 울릴 때만 기본음으로 대신한다. 옛 앱이 다른 설정을 고쳐 PUT할 때 소리를 덮어쓰지 않도록 `ParticipationUpdate.sound`는 생략 가능(null이면 그대로 둠, 3절).
- 플랫폼 해석은 shared 한 곳: `AlarmSound.resolve(hasSystemAlarmSound)`. `system_default`는 시스템 알람음이 있는 플랫폼(Android)에서 그 소리, 웹과 데스크톱에서는 기본음. 그 밖의 값은 같은 id의 번들 파일, 없으면 기본음.
- 기본값: 새 알람과 새 참여는 `AlarmSound.DEFAULT`. 그룹에 새로 참여한 멤버도 기본음에서 시작한다(다른 멤버 값을 따라가지 않음).
- 두 겹(추가 결정): 동기화 값 `Participation.sound`는 내 모든 기기의 공통 값이고, Android 기기는 그 위에 **기기 로컬 소리**(시스템 소리 URI)를 얹을 수 있다. 울릴 때는 기기 로컬 소리 → (못 열면) Larmu 기본음 순서이고, 기기 로컬 소리가 없을 때만 동기화 값을 쓴다. 못 열 때 동기화 값으로 돌아가지 않고 기본음으로 가는 것은 사용자 결정이다(처음 결정의 '새벽 톤'은 합성 보류로 'Larmu 기본음'이 됨). 서버, 웹, 데스크톱, 다른 Android 기기는 기기 로컬 소리를 모른다.
- 회차 reducer, 행동 게이트, 원격 효과에는 영향이 없다. 소리는 울릴 때 읽는 설정일 뿐 회차 상태나 ID를 바꾸지 않는다. 바꿔도 scheduleVersion을 올리지 않고, 이미 울리는 회차의 소리는 바꾸지 않는다(다음 울림부터).

## 3. :shared 모델과 프로토콜

- `shared/domain`: `AlarmSound`(value class, `raw: String`, `known`, `isBundled`, `resolve(hasSystemAlarmSound)`), `AlarmSound.DEFAULT`, `AlarmSound.KNOWN`. 도메인이 protocol의 `Platform`에 기대지 않도록 플랫폼 대신 불리언을 받는다. iOS(P1)는 AlarmKit 소리 제약을 M9 스파이크에서 보고 정한다(지금은 기본음 대신으로 둠).
- `Participation.sound: AlarmSound = DEFAULT`, `ParticipationDto.sound: String = DEFAULT`(옛 서버 응답에 없으면 기본).
- `ParticipationUpdate.sound: String? = null`. null은 그대로 둠, 값이 있으면 알려진 값만 받음. 서버 400 코드는 기존 검증 오류 형식에 맞춰 `INVALID_SOUND`.
- `RingPlanItem.sound: String`(웹 보조 울림이 회차별로 고름). 스냅숏과 SSE의 참여 DTO에는 `ParticipationDto`를 통해 자동으로 실림.
- `shared/fixtures`: `sound/resolve.json`(플랫폼별 해석, 알 수 없는 값 보존과 대신 울림), 참여 PUT의 null 유지 사례. `:shared:conformance` 러너에 판정 하나 추가.
- 이전(FR-003 Import)은 정의만 올리므로 소리는 이전 뒤 참여 설정 쓰기로 올린다. 로컬에서 고른 스누즈 분이 이전 뒤 올라가는 길과 같게 하며, S4에서 실제 경로를 확인해 맞춘다.

## 4. 로컬 원장 (shared/storage, SQLDelight)

- 현재 스키마 v13(마지막 `12.sqm`). `13.sqm`: `ALTER TABLE consent_state ADD COLUMN sound TEXT`(null = 서버가 아직 모름, 기본음으로 울림). 보류 중인 참여 쓰기(outbox `ParticipationUpdate` JSON)는 필드만 늘어 테이블 변경 없음.
- 로그인 전 로컬 알람: 스누즈 분과 같은 길(`wantedSnoozeMinutes`)로 `wantedSound(ns, alarmId, userId)`. 마지막으로 고른 값이 서버 확인 전이어도 울림에 쓰인다.
- 같은 `13.sqm`에서 기기 로컬 소리: `device_alarm_setting`(이미 기기 로컬, 서버로 보내지 않는 표)에 `sound_uri TEXT`(null = 없음), `sound_title TEXT`(고를 때의 제목, 확인과 표시용), `sound_missing INTEGER NOT NULL DEFAULT 0`. 수신 스위치와 binding revision을 서버에 쓰는 기존 경로에는 이 열들을 싣지 않는다(시험으로 고정).
- 로그인 전 알람을 계정으로 옮길 때(Import, 알람 ID가 바뀜) `device_alarm_setting` 행을 옮기는 기존 경로가 새 열도 옮기는지 `MoveAlarmLedgerTest`로 확인한다. 로그아웃으로 그 계정의 로컬 행이 지워지면 기기 로컬 소리도 지워진다.
- `LedgerMigrationTest`에 13 추가(옛 행은 null, 읽으면 기본).
- Direct Boot: DE 사본(`engine-direct-boot.json`)의 회차 항목에 `sound`를 더한다. 없으면 기본. 앱 리소스(raw)는 DE에서도 읽히므로 잠금 상태에서도 고른 Larmu 소리가 난다. 시스템 알람음 URI는 잠금 중 열리지 않을 수 있어 그때는 기본음(기존 대체 사슬). 기기 로컬 소리는 DE 사본에 `deviceSound: true` 표시만 넣고 URI와 제목은 넣지 않는다. 잠금 해제 전 울림은 이 표시가 있으면 바로 기본음(6절).

## 5. 서버 (Flyway, API)

- 마이그레이션 번호: V9는 M10 QR 작업이 쓴다. 이 작업은 구현 시점의 다음 빈 번호(V10 이후)를 쓰고, 둘이 같은 창이면 QR을 먼저 합친다.
- `ALTER TABLE participations ADD COLUMN sound TEXT NOT NULL DEFAULT '<기본 id>' CHECK (sound IN ('system_default', <채택 id들>))`. 기존 행은 기본음(14절 D3).
- `PUT /api/v1/alarms/{id}/participation`: `sound` 생략은 유지, 값은 shared 검증 함수로 판정. revision CAS와 멱등은 기존 그대로. 소리만 바뀌어도 participation revision이 오르고, 스누즈 분을 바꿀 때와 같은 참여 변경 이벤트가 같은 대상에게 NORMAL로 간다(정의 변경 아님).
- `GET /api/v1/ring-plan` 항목에 `sound`. 웹 계약 골든(`WebContractTest`)과 `pnpm -C web test:contract` 갱신.
- 개인정보: 소리 선택은 본인 설정이라 그룹 API, 다른 멤버 응답에 내보내지 않는다. JSON 내보내기(FR-019)에는 본인 참여 설정으로 포함.
- 운영 반영(마이그레이션 실행)은 사용자 승인 후, 서버 먼저 웹은 같은 릴리스.

## 6. Android

### 편집 화면 (shared/ui, androidMain 포트)

- 알람 편집의 '울림 방식' 행 아래에 '알람음' 행. 누르면 시트: 휴대폰 기본 알람음, 채택한 Larmu 소리들(기본음에 '기본'), 그 아래 '이 휴대폰에서만' 구역의 '휴대폰 소리 고르기'. 라디오 의미(TalkBack "선택됨"), 행 48dp 이상.
- 행을 누르면 고르면서 바로 미리 듣기(약 3초, 점점 커짐 없이). 다시 누르거나 시트를 닫거나 앱이 뒤로 가면 멈춤. 공통 화면은 포트 `SoundPreviewPort { play(sound), stop() }`만 부르고, 구현은 androidMain(`MediaPlayer`, USAGE_ALARM, 알람 음량으로 들림)과 desktop(Clip).
- 이 기기가 '진동만'이면 행 보조 문구로 알림(값은 그대로 고를 수 있음, 다른 기기에 쓰임). 알람 음량 0이면 기존 `edit.soundOnlyMuted*` 안내를 같이 보임.
- 그룹 알람 편집에서도 같은 행(본인 참여 설정). 관리자도 남의 소리는 바꾸지 못함.

### 울림 (AlarmRingingService)

- `RingRequest.sound`(intent extras와 DE 사본에 저장). 엔진이 예약 시 `wantedSound`를 읽어 넣는다.
- 소스 사슬(순수 함수 `SoundSource.chain(sound)`로 분리해 단위 시험):
  - Larmu 소리: 번들 raw → 실패하면 시스템 알람음 → 실패하면 `AUDIO_FAILED`(진동 대신 규칙 그대로).
  - `system_default`: 시스템 알람음 URI → 실패하면 번들 기본음.
  - 알 수 없는 값: 번들 기본음부터.
  - 기기 로컬 소리가 있으면 맨 앞: 사용자 잠금이 풀린 상태에서만 그 URI → 실패하면 번들 기본음 → 시스템 알람음 → `AUDIO_FAILED`. 잠금 해제 전이면 URI를 시도하지 않고 기본음부터.
  - 로그 `AUDIO_STARTED`에 `source`(system/bundled/device)와 `sound` id. 기기 로컬 소리의 URI와 제목은 로그에 남기지 않고 실패는 `DEVICE_SOUND_FAILED`(사유 분류만).
- 점점 커짐: `MediaPlayer.createVolumeShaper`(API 26+, minSdk 29라 항상 가능). manifest의 `ramp`를 dB 직선 곡선으로 16점 샘플해 선형 보간 곡선으로 넘긴다. 시스템 알람 음량은 바꾸지 않는다. 통화로 멈췄다 재생하면 남은 램프를 이어 간다. 스누즈 뒤 다시 울림, 지연 울림은 처음부터 커진다. `system_default`와 기기 로컬 소리에는 적용하지 않는다(14절 D5). 녹음 자체가 서서히 커지는 소리(예: 새소리)는 램프를 짧게 하거나 없앨 수 있도록 소리마다 정한다.
- 여러 회차가 겹치면 플레이어는 하나라 먼저 소리를 낸 회차의 소리를 유지하고, 소리 회차가 모두 끝날 때까지 바꾸지 않는다.
- 바꾸지 않는 것: USAGE_ALARM 속성, 포커스 재시도와 화면 표시 때 재요청, 통화 중 보류, '소리만'인데 안 들리면 진동 대신, 10분 종료, FGS 타입.
- 제한 모드(정확 권한 없음)의 알림 채널 소리는 채널마다 고정이라 알람별 소리를 적용하지 않는다(지금처럼 시스템 알람음 1회). 문서와 준비 상태 설명에 남긴다.
- 자산: `res/raw/larmu_*.ogg`(D6) 또는 `.wav`. Gradle 복사 작업이 `ui-contract/sound/manifest.json` 목록에서 생성 res 디렉터리로 넣고, 목록의 모든 id에 파일이 있는지 빌드에서 확인한다. OGG에는 `ANDROID_LOOP=true` 주석을 넣어 반복 이음새를 매끄럽게 한다.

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
- 순서: 소리 선택(S2~S6)이 L7b보다 먼저 끝나면 L7b가 처음부터 `RingRequest.sound`를 쓰고, 늦으면 L7b는 기본음 고정으로 시작해 S8에서 바꾼다.

## 9. 진동, 울림 방식, 포커스, 음량

- 울림 방식(소리+진동, 소리만, 진동만)은 기기별 로컬 그대로. 소리 종류는 사람×알람 동기화. 둘은 독립이다.
- 진동 패턴은 바꾸지 않는다.
- 오디오 포커스: 울림은 기존 GAIN_TRANSIENT와 USAGE_ALARM 그대로. 미리 듣기는 GAIN_TRANSIENT를 요청하고 멈추면 반납. 거부돼도 미리 듣기는 하지 않는다.
- 음량: 어떤 플랫폼도 시스템 음량을 바꾸지 않는다. 점점 커짐은 그 음량 안에서의 비율이다. 후보를 -16 LUFS 근처로 맞춰 소리를 바꿔도 크기가 크게 달라지지 않게 했다(작게 남은 후보는 1.1절).

## 10. 문구 (ui-contract/i18n/strings.json 절차)

기존 `sound.*`는 울림 방식이라 헷갈리지 않게 `tone.*`를 쓴다. 짧게, 가운데점 없이. 소리 이름은 채택할 때 `tone.<id>`로 더한다(LICENSES.md의 한국어 이름이 초안).

| 키 | ko | en |
|---|---|---|
| `tone.title` | 알람음 | Alarm sound |
| `tone.system_default` | 휴대폰 기본 알람음 | Phone alarm sound |
| `tone.<id>` | 채택한 소리 이름 | |
| `tone.default` | 기본 | Default |
| `tone.rampHint` | 점점 커져요 | Gets louder |
| `tone.systemElsewhere` | 웹과 PC에서는 Larmu 기본음이 울려요 | Web and PC play Larmu's default |
| `tone.vibrateOnlyHere` | 이 기기는 진동만 울려요 | This device only vibrates |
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
| 업로더가 남의 저작물을 CC0로 올린 경우 | 출처를 작성자가 직접 녹음하고 장비와 날짜를 적는 BigSoundBank, 저장소 라이선스가 명시된 AOSP, 팩 라이선스가 있는 Kenney로 한정. 익명 업로드 위주인 Freesound는 이번에 쓰지 않음 |
| Apache 2.0 소리의 표기 누락 | 출처 화면이 manifest에서 그려지고, 시험으로 빠짐을 막음. 채택을 CC0로만 하면 의무 자체가 없음(D11) |
| AOSP 소리는 일부 휴대폰(픽셀 등)의 기본 소리와 같음 | 사용자에게 '휴대폰 소리 같다'는 인상. Larmu 고유 느낌을 원하면 CC0 녹음 위주로 채택(D11) |
| 녹음 소리가 휴대폰 스피커에서 약하거나 거침(자명종 벨은 에너지 97%가 4 kHz 위, 일부 AOSP와 괘종은 300 Hz 아래 에너지가 큼) | 실기기(S24+, A40, K11)에서 최대 알람 음량으로 확인. EQ는 이번 범위 밖이라 필요하면 결정 뒤 별도 단계 |
| 전자 알람 녹음은 원래 아주 작게 녹음돼(-41 dB RMS) 정규화로 바닥 잡음도 올라감 | 들어 보고 거슬리면 다른 BigSoundBank 버저(#2, #3)로 바꿈 |
| Gallop은 -23 LUFS로 다른 후보보다 7 dB 작음 | 타격음이라 체감은 덜 작을 수 있음. 채택 시 실기기로 판단 |
| 20초 램프 동안 못 깸 | 램프는 20초 뒤 최대, 10분 울림 중 첫 20초만 작음. D4 |
| 옛 앱이 새 소리 값을 덮어씀 | `sound` 생략은 유지 규칙, 알 수 없는 값 원문 보존, 시험으로 고정 |
| WAV로 APK가 커짐(후보 가공본은 하나에 0.2~2.2 MB) | D6 OGG |
| Safari의 Ogg Vorbis 지원 불확실 | 웹은 WAV 대체를 항상 둠 |
| 시스템 알람음 URI가 잠금 중 안 열림 | 번들 기본음으로 대신 |
| 제조사 선택 창이 extras를 무시하거나 다른 URI 형식을 돌려줌 | 결과 URI를 열어 보고 저장, 실기기 3종(S24+ One UI, K11 AOSP, J2 Pro Lineage)에서 확인 |
| 사용자가 추가한 소리가 권한 때문에 안 열림 | 고를 때 확인해 저장하지 않음(D10) |
| 미디어 ID가 다른 파일을 가리킴 | 저장한 제목과 비교해 다르면 없음 처리, 기본음으로 울림 |

## 12. 테스트

| 층 | 내용 | 명령 |
|---|---|---|
| 자산 | 후보 가공 결정성, 트루 피크, 라우드니스(채택 뒤에는 제품 manifest 대상) | `python3 -E -P tools/sound/prep.py --check` |
| 출처 | 제품 manifest의 모든 소리에 라이선스, 작성자, URL, 해시, 표기 문구가 있고 출처 화면 데이터에 들어감. Apache 2.0이 하나라도 있으면 전문과 NOTICE 포함 | shared/ui 단위 시험 또는 `ui-contract` 검사 스크립트 |
| shared | `AlarmSound` 해석, 알 수 없는 값 보존, manifest id와 `KNOWN`이 같음, 문구 이름과 manifest 이름이 같음, fixture | `./gradlew :shared:jvmTest :shared:testAndroidHostTest` |
| storage | 13 마이그레이션, consent_state 왕복, outbox의 `sound`, `wantedSound`, `device_alarm_setting` 새 열 왕복과 서버 쓰기에 안 실림, 알람 이동 때 함께 이동 | `./gradlew :shared:storage:jvmTest` |
| 서버 | Flyway, PUT 유지/변경/잘못된 값 400, 다른 멤버에게 안 보임, ring-plan과 스냅숏의 `sound`, 웹 계약 골든 | `./gradlew :server:test` 뒤 `pnpm -C web test:contract` |
| Android | 소스 사슬(기기 로컬 소리 있음/없음, 잠금 전후, 열기 실패), 램프 곡선 점, RingRequest와 DE JSON 왕복, 선택 창 결과 처리, 편집 시트 | `./gradlew :androidApp:assembleDebug`, 단위 시험 |
| shared/ui | 시트, 보조 문구, 미리 듣기 포트, 오픈소스 라이선스 화면 | `./gradlew :shared:ui:desktopTest` |
| 웹 | 편집 저장(null 유지), 회차 소리 선택, 램프 일정(가짜 AudioContext), 받기 실패 시 합성 대체, 정보 페이지 출처 | `pnpm -C web test`, `pnpm -C web build` |
| 문구 | ui-contract 절차 | `node ui-contract/scripts/strings.mjs --check && node ui-contract/scripts/check-tokens.mjs && pnpm -C web test:gen` |
| 실기기 | 채택한 소리마다 실제 울림과 크기, 점점 커짐, 잠금과 Direct Boot, 통화 중, 방해 금지, 음량 0, 휴대폰 기본, 미리 듣기, 선택 창으로 고른 내장 소리와 추가한 파일, 그 파일 삭제 뒤 울림, 재부팅 뒤 잠금 해제 전 울림 | 사용자 기기. 예약 성공을 울림으로 보고하지 않음 |
| 데스크톱 | Clip 루프와 MASTER_GAIN 램프(가짜 컨트롤), 실기 소리 | `./gradlew :desktopApp:test`, 사용자 PC |

## 13. 단계 (커밋 단위)

| 단계 | 내용 | 크기 |
|---|---|---|
| S0 | 합성 톤과 미리 듣기(보류), 이 계획 첫판 | 끝 |
| S0b | 음원 후보 11개, 원본 보존과 가공, 미리 듣기 교체, LICENSES.md, 이 계획 개정(이번 커밋) | 끝 |
| S1 | 채택(D8): 고른 소리를 Larmu id로 `ui-contract/sound/`에 옮기고 제품 manifest(출처 포함), D6 압축, Android와 데스크톱 Gradle 복사, 웹 Vite 가져오기. 동작 변화 없음 | S |
| S2 | shared: `AlarmSound`, Participation과 DTO, `ParticipationUpdate.sound?`, `RingPlanItem.sound`, fixture, conformance | S |
| S3 | 서버: Flyway V1x, 저장소와 라우트, 검증, 웹 계약 골든 | S |
| S4 | storage `13.sqm`(consent_state.sound, device_alarm_setting 기기 로컬 소리 열), LocalLedger `wantedSound`, outbox, 엔진이 RingRequest와 DE 사본에 실음 | M |
| S5 | Android 울림: 소스 사슬, VolumeShaper 램프, `alarm_tone.wav` 제거, 로그 | M |
| S6 | shared/ui 편집 시트, `SoundPreviewPort`(Android 구현, 데스크톱 자리), 문구 | M |
| S6b | Android 기기 로컬 소리: 선택 창 포트, `<queries>`, 고른 뒤 확인과 저장, 대사 때 확인, 울림 사슬 맨 앞, DE 표시 | M |
| S6c | 오픈소스 라이선스 화면(shared/ui, 라이브러리 목록 생성 도구 + 알람음 출처), 설정 '정보'에서 진입, 웹 정보 페이지 | M |
| S7 | 웹: 편집, 미리 듣기, 파일 기반 울림과 램프, 합성 대체, 시험 소리 | M |
| S8 | 데스크톱: L7b에 연결(8절 순서) | S |
| S9 | 문서: PRD 7.1 Participation에 `sound` 추가(개정 기록), README 결정 기록, 운영 반영은 사용자 승인 | S |

엔진 파일이 M10 L1~L2(엔진을 `:shared:engine`으로 이동)와 겹치므로 S4, S5는 이동 뒤에 한다. S2, S3는 이동과 독립이라 먼저 해도 된다. S6c는 소리와 무관하게도 출시 전 필요하다(Apache 2.0 라이브러리 NOTICE).

## 14. 사용자 결정 필요

| # | 항목 | 권장 | 대안 |
|---|---|---|---|
| D8 | 채택할 소리와 기본음 | 미리 듣기로 4~6개(종류마다 하나 정도)와 기본음 하나. 기본음은 부드러운 계열(풍경 또는 Awaken)에서 고르는 것을 권함 | 후보를 더 찾기(종류, 분위기 지시) |
| D11 | AOSP(Apache 2.0) 소리 쓰기 | CC0 녹음 위주로 채택하고 AOSP는 귀로 들어 꼭 원할 때만(표기 의무, 일부 휴대폰 기본 소리와 같음) | AOSP도 동등하게 |
| D6 | 압축 | OGG Vorbis: 컨테이너에 `vorbis-tools` 설치(sudo 승인) 또는 사용자 PC에서 인코딩해 커밋. Android와 웹은 OGG, 데스크톱은 WAV | WAV 유지(채택 5개면 APK 약 +6~8 MB), Android용 24 kHz WAV(절반), 원본 OGG 그대로 + 재생 이득(리미터 없음, 일부는 더 작아짐) |
| D12 | 출처 표기 자리 | 설정 '정보 > 오픈소스 라이선스'(앱 공통) + 웹 정보 페이지 | 알람음 시트 아래 작은 '출처' 링크 추가 |
| D1 | 소리를 어디에 저장 | 사람×알람(Participation), 내 기기 모두 같음 | 알람 정의 / 기기별 로컬 |
| D2 | 그룹 알람 | 멤버마다 자기 소리 | 관리자가 정한 공통 소리(+개인 덮어쓰기) |
| D3 | 지금 있는 알람의 값 | Larmu 기본음(출시 전이라) | `system_default`(지금 Android 동작 유지) |
| D4, D5 | 점점 커짐 | 소리마다 고정값: 부드러운, 벨, 경쾌한은 20초 -30 dB부터, 자연은 녹음에 따라 짧게, 자명종과 디지털은 없음. 휴대폰 소리에는 없음 | 모든 소리 같은 값 / 알람별 켜기, 끄기 |
| D7 | 웹과 PC의 '휴대폰 기본 알람음' | 보이고 "웹과 PC에서는 Larmu 기본음이 울려요" | 웹과 PC에서는 숨김 |
| D9 | 선택 창에 보일 소리 | 알람음 목록만(`TYPE_ALARM`) | 벨소리와 알림음까지(`TYPE_ALL`, 제조사마다 다름) |
| D10 | 사용자 파일 읽기 권한 | 요청하지 않음, 못 여는 소리는 고를 수 없게 | `READ_MEDIA_AUDIO` 요청 |

합성 톤은 보류(사용자 결정). 다시 쓸 일이 생기면 `design/sound/synth/`와 `tools/sound/gen.py`가 그대로 있다.
