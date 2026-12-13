# 실기기 흐름 점검표 — Larmu Android (S24+ → IMUZ K11 → Galaxy A40)

처음 설치부터 계정 삭제까지를 **흐름 단위**로 한 번에 돌리는 점검표다. 화면 하나하나의 시안 대조는
[emulator-2026-10-29](screens/emulator-2026-10-29/README.md)에서 했으므로, 여기서는 **화면이 이어지는 방식·뒤로·예약/울림의 실제 결과**를 본다.
기준: [PRD-SRS](PRD-SRS.md) 4절(흐름)·6.3(엔진)·6.4(동기화)·9.1(신뢰성 매트릭스), [design/final](../design/final/README.md) 모션 스펙,
[m4-m5-plan](m4-m5-plan.md) 4.2 D1~D12. 결과는 m4-m5-plan 4.2대로 `docs/m4-verification.md`에 기기별로 적고 에뮬레이터·redroid 결과와 섞지 않는다.

## 0. 표기

| 표기 | 뜻 |
|---|---|
| **P0** | 이번 회차에 반드시 돌린다. 하나라도 실패면 출시 후보 아님 |
| **P1** | 시간이 남으면, 또는 두 번째 기기부터 생략 가능 |
| 에이전트 | adb(`input tap/swipe/keyevent/motionevent`, `uiautomator dump`, `screencap`, `screenrecord`, `logcat`)로 에이전트가 한다 |
| **사용자** | 에이전트가 할 수 없다: Google 계정 선택·PIN 잠금 해제·실제 소리/진동 체감·잠금화면 체감·전화 걸기·두 번째 사람 계정·PC 웹(Access)·전원 켜기 |
| 화면 키 | 시안 `design/final/index.html#reset=demo&screen=<키>`와 같은 이름(emulator-2026-10-29 표). 키가 없는 화면은 (설명) |
| 로그 | `LarmuEngine` 태그 JSON 한 줄(`{"event":…,"wallMs":…,"elapsedMs":…, 필드…}`). 아래 표에는 `이벤트(필드=값)`로 적는다 |
| 판정 | **합격** / **실패** / **제한**(플랫폼 제약대로 동작 — 예: 강제 종료 뒤 안 울림) / **미실행** / **해당 없음** |

판정 원칙(PRD 9.2): `ARMED`·서버 200·푸시 전송은 **울림 증거가 아니다**. 울림은 `RING_STARTED`+`AUDIO_STARTED`(또는 진동 전용 `RING_OUTPUTS`)와 화면, 소리는 사용자 확인이 있어야 합격이다.

## 1. 준비 (에이전트 20분 + 사용자 5분)

### 1.1 빌드·설치

```sh
git -C ~/projects/alarm rev-parse --short HEAD; git -C ~/projects/alarm status --porcelain | head   # 커밋 안 된 변경이 있으면 기록에 -dirty
./gradlew :androidApp:assembleDebug -PlarmuApiBaseUrl=http://100.89.229.73/api/v1 -PlarmuDevAuth=false
cp androidApp/build/outputs/apk/debug/androidApp-debug.apk ~/device-runs/<날짜>/larmu-<해시>.apk   # 다음 빌드가 덮어씀
```

- 운영 Firebase(`letsalarm-dev`)·운영 서버(Tailscale `http://100.89.229.73`)를 쓰는 debug 빌드, 패키지 `app.larmu.debug`.
- **데이터 초기화(사용자 승인 필요)**: 첫 실행 흐름(F1)을 보려면 `adb uninstall app.larmu.debug` 후 설치(`adb install`). 이전 설치의 로컬 알람·예약이 지워진다.
  승인이 없으면 F1-01~03을 **미실행**으로 두고 기존 데이터 위에서 F2부터 한다.
- 서버 쪽 시험 계정: **A**(주 계정, 사용자 Google), **B**(두 번째 사람, 다른 Google 계정 — 웹 또는 다른 기기). 계정 삭제(F10-03)는 **삭제해도 되는 계정 C**로만 한다.

### 1.2 연결·로그 (사용자 5분: 아래 ①②)

1. **사용자**: 개발자 옵션 → *로거 버퍼 크기 16M*(재부팅·네트워크 끊김 뒤 `logcat -d`로 놓친 로그를 되찾기 위해), 무선 디버깅 켜기·`adb connect`, 휴대폰 Tailscale 켜기.
2. **사용자**: 무선 adb는 **Wi-Fi·재부팅에 묶여 있다**. 비행기 모드·Wi-Fi 끄기·재부팅 뒤에는 adb가 끊기고, Android 11+ 무선 디버깅은 재부팅 뒤 포트가 바뀐다(잠금 해제 후 사용자가 다시 연결).
   USB로 연결할 수 있으면 USB를 쓴다(끊김 단계가 에이전트 몫이 된다).
3. 에이전트:

```sh
D=<serial>; OUT=~/device-runs/<YYYYMMDD>-<s24|k11|a40>; mkdir -p "$OUT"     # 저장소 밖. 저장소에는 가린 캡처만 옮긴다
adb -s $D logcat -c
adb -s $D logcat -v epoch LarmuEngine:I AndroidRuntime:E '*:S' >> "$OUT/engine.log" &   # 다시 연결할 때마다 다시 띄운다
# 끊겼다 다시 붙으면: adb -s $D logcat -d -v epoch LarmuEngine:I AndroidRuntime:E '*:S' > "$OUT/engine-after-<단계>.log"
ev() { grep -o '{.*}' "$OUT"/engine*.log | grep "\"event\":\"$1\""; }       # 예: ev RING_STARTED
cap() { adb -s $D exec-out screencap -p > "$OUT/$1.png"; }                    # 예: cap F3-01
ui()  { adb -s $D shell uiautomator dump /sdcard/ui.xml >/dev/null && adb -s $D exec-out cat /sdcard/ui.xml > "$OUT/$1.xml"; }
rec() { adb -s $D shell screenrecord --time-limit ${2:-20} /sdcard/Download/$1.mp4; adb -s $D pull /sdcard/Download/$1.mp4 "$OUT/" && adb -s $D shell rm /sdcard/Download/$1.mp4; }
```

- 크래시 판정: `grep -c "FATAL EXCEPTION" "$OUT"/engine*.log`가 0이 아니면 그 단계 **실패**.
- 운영 서버 도달: LXC에서 `curl -s -o /dev/null -w '%{http_code}' http://100.89.229.73/api/health`(200), 기기에서
  `adb -s $D shell 'echo | toybox nc -w 3 100.89.229.73 80 && echo reach'`. 기기가 닿지 않으면 로그인 단계 전체 **미실행**.
- 모션 대조: `rec`(기본 60fps 근처, 기기마다 다름) → LXC에서 `ffmpeg -i x.mp4 -vf fps=60 f_%04d.png`로 프레임을 뽑아 방향·축소·길이를 시안 표와 비교.
  시안 쪽은 같은 화면 키를 헤드리스 Chrome으로 412×915에 렌더한다(emulator-2026-10-29와 같은 방법). 길이는 **±30%**, 방향·종류(push/pop/탭/시트)는 일치해야 합격.

### 1.3 기기 기준값 (점검 시작 전·끝난 뒤 둘 다 기록, 끝나면 시작 값으로 되돌린다)

```sh
for p in ro.product.model ro.build.version.release ro.build.version.sdk ro.build.display.id persist.sys.timezone persist.sys.locale; do echo "$p=$(adb -s $D shell getprop $p)"; done
for k in "global auto_time" "global auto_time_zone" "global zen_mode" "global low_power" "global window_animation_scale" \
         "global transition_animation_scale" "global animator_duration_scale" "system font_scale" "system time_12_24" "secure navigation_mode"; do
  echo "$k=$(adb -s $D shell settings get $k)"; done
adb -s $D shell dumpsys battery | grep -E 'level|AC powered|USB powered'
adb -s $D shell dumpsys deviceidle whitelist | grep -c larmu                    # 배터리 최적화 예외(0 = 최적화 중, 기본)
adb -s $D shell cmd appops get app.larmu.debug | grep -E 'SCHEDULE_EXACT|USE_FULL_SCREEN|RUN_ANY_IN_BACKGROUND|POST_NOTIFICATION'
adb -s $D shell dumpsys package app.larmu.debug | grep -E 'versionName|POST_NOTIFICATIONS|USE_EXACT_ALARM'
adb -s $D shell dumpsys audio | grep -A4 'STREAM_ALARM' | head -6               # 알람 음량
adb -s $D shell pm get-app-links app.larmu.debug                               # API31+: larmu.app verified 여부
adb -s $D shell pm list packages com.google.android.gms                        # K11: 없으면 로그인·FCM 단계는 '해당 없음'(FR-027 안내만 확인)
adb -s $D shell wm size; adb -s $D shell wm density                           # 좌표 계산용
```

기록에 남길 기준값: 시간대·자동 시간·자동 시간대·배터리 최적화·알림 권한·정확 알람·FSI·방해 금지·절전·애니메이터 배율 3개·글자 크기·12/24·내비게이션 방식(2=제스처)·알람 음량·App Links 검증·GMS.

### 1.4 민감 정보가 찍히지 않게

- Google 계정 선택·PIN 입력 화면은 **사용자 단계**이고 그동안 `screenrecord`를 돌리지 않는다(`rec`를 그 단계 앞에서 끝낸다).
- 상태바 알림 미리보기(다른 앱 메시지)가 캡처에 들어갈 수 있다. 저장소로 옮기는 캡처는 상단 상태바를 잘라내거나(`convert x.png -crop +0+<상태바px> …`) 다시 본 뒤 옮긴다.
- 초대 링크에는 토큰이 들어 있다. 기록·로그 발췌에는 `https://larmu.app/invite?…(가림)`으로 쓴다. 이메일은 앱이 가린 형태(`an•••@…`)만 남긴다.
- logcat은 `LarmuEngine`·`AndroidRuntime`만 거른다(전체 logcat은 GMS가 계정 이름을 찍을 수 있어 저장하지 않는다). 내보내기 JSON(F10-02)은 저장소에 넣지 않는다.
- `~/device-runs/`는 저장소 밖이다. 저장소에는 다시 본 캡처만 `docs/screens/device-<날짜>/`에 412px로 줄여 넣는다.

### 1.5 시간 아끼기: 울림 사슬

울림을 기다리는 단계가 많다. 블록을 시작할 때 **3분 간격 알람 여러 개**(이름 `r1`, `r2` …, adb 입력은 ASCII만)를 한 번에 만들어 두고 순서대로 소비한다.
울림 시각 확인은 `ev ARMED`의 `atMs`, 실제 시각은 `RING_STARTED`의 `wallMs`·`lateMs`.

### 1.6 릴리스 회차 (0.2.1부터, 2026-12-02 추가)

debug·Tailscale 대신 **배포하는 APK 그대로** 돌릴 때 1.1~1.3에서 바뀌는 것만 적는다.

- APK: `~/larmu-apks/larmu-<버전>-<versionCode>-<해시>.apk`(옆 `.sha256`으로 확인). 패키지 **`app.larmu`** — 위 명령의 `app.larmu.debug`를 모두 바꾼다.
- 서버: 운영 `https://larmu.app/api/v1`(Tailscale 불필요). 설치 전 `unzip -p <apk> 'classes*.dex' | grep -aoE 'https://[a-z.]+/api/v1' | sort -u`로 주소 확인.
  도달: LXC `curl -s -o /dev/null -w '%{http_code}' https://larmu.app/api/health`(200), 기기에서 브라우저 없이 확인할 방법이 마땅치 않으므로 로그인 결과로 판단.
- 로그: 릴리스도 R8을 끄고 `Log.i`를 지우지 않으므로 `LarmuEngine` 로그가 그대로 나온다.
- debuggable이 아니다: `run-as`가 안 되므로 F10-04(`kill -9`)는 **미실행**, 내부 파일(원장·DE 사본) 확인도 불가. `am kill`·`force-stop`·`pm revoke/grant`는 된다.
- 데이터 초기화: `adb uninstall app.larmu`(사용자 승인 후). 서버 기기 행은 남으므로 재설치 뒤 로그인이 F8-06(이어받기) 시험이 된다 — 지우기 전에 기기 화면을 캡처해 둔다.
- 두 번째 기기가 계정 A·B를 단계별로 바꿔 쓰면(같은 계정 동기화 → 그룹 상대) 단계마다 로그인 계정을 기록 머리에 적는다.

## 2. 흐름별 시나리오

열: **ID · P · 누가 · 조작 → 기대 화면(키) → 기대 로그 → 합격 조건**. 기기 차이는 ID 아래 "기기" 줄에 적는다(A40=API30: 알림 권한 대화상자·예측형 뒤로·블러 없음).

### F1 첫 실행·온보딩·권한

| ID | P | 누가 | 조작 | 기대 화면 | 기대 로그 | 합격 조건 |
|---|---|---|---|---|---|---|
| F1-01 | P0 | 에이전트 | 새로 설치 → `rec F1-01 8` 하면서 `am start -W -n app.larmu.debug/app.larmu.MainActivity` | welcome | — (`am start` TotalTime 기록) | **제목 바·액션바·검은 상태바 없음**, 하늘이 상태바·내비 바 밑까지, 첫 프레임 흰 화면 없음 |
| F1-02 | P0 | 에이전트 | `바로 알람 만들기` | edit-new | — | 연령·로그인을 묻지 않음(PRD 4 첫 시작) |
| F1-03 | P0 | 에이전트 | 지금+3분 단발로 첫 저장 → 알림 권한 대화상자 `허용` | permission-notifications → result | `ALARM_CREATED`, `ARMED(kind=PLANNED)` | 결과 화면 문구가 "예약했어요"(울림 아님), `atMs` = 정한 시각. 기기: A40은 대화상자 없음이 정상 |
| F1-04 | P0 | 에이전트 | 설정 → 준비 상태 | readiness | — | 정확 알람·알림·전체 화면·음량·배터리 줄이 1.3 기준값과 일치 |
| F1-05 | P1 | 에이전트 | `pm revoke app.larmu.debug android.permission.POST_NOTIFICATIONS` → 앱 복귀 → 다시 허용(`pm grant`) | readiness·today 배지 | `RECONCILE(reason=…)` | 거부 중 제한 배지·해결 버튼, 허용 뒤 배지 사라짐, 크래시 0. 기기: A40 해당 없음 |
| F1-06 | P1 | 에이전트 | 준비 상태 → 시험 울림(1분) | ring → (들렸나요) | `RING_STARTED`, `RING_STOPPED` | 시험 울림이 오늘 목록·계정 가져오기 목록에 안 보임 |
| F1-07 | P0 | 에이전트 | 새 설치 첫 화면(F1-01 녹화로 판정) | welcome | — | 랜딩 히어로: 워드마크 `Larmu.`와 한 줄, 그 아래 세 동작. 다이얼 없음, 약 0.9초 안에 자리 잡음 |
| F1-08 | P0 | 에이전트 | 첫 실행·편집기 열기까지 알림 프롬프트 유무 → 첫 저장 | welcome·edit-new → permission-notifications | — | 첫 실행에는 묻지 않고, 이 기기에서 울릴 알람을 처음 저장할 때 1회(로그인 경로는 F6-11). 기기: Android 12 이하 해당 없음 |
| F1-09 | P0 | 에이전트 | `pm revoke <pkg> android.permission.POST_NOTIFICATIONS` → 오늘·준비 상태 확인 → 지금+2분 알람 → 정시에 홈 화면 → 런처로 앱 열기 → `끄기` → `pm grant` | today(`알림이 꺼져 있어…` 줄) → ring | `RING_SCREEN(screen=NONE,limited=true)`, `ALARM_UI_ENTRY(from=…)`, `ACTION(type=DISMISS)`, `RING_STOPPED` | 알림 꺼진 동안 오늘 머리에 화면이 안 뜬다는 줄, 준비 상태에서 알림이 맨 앞·`필수`. 울리는 중 앱을 열면 바로 울림 화면, 끄기로 멈춤 |

### F2 로컬 알람 만들기·고치기·반복·시간대

| ID | P | 누가 | 조작 | 기대 화면 | 기대 로그 | 합격 조건 |
|---|---|---|---|---|---|---|
| F2-01 | P0 | 에이전트 | `+` → 시간 직접 입력으로 지금+3분 | edit-kb → today(스낵바 "예약했어요 · …") | `ALARM_CREATED`, `ARMED` | 오늘 히어로의 다음 울림·남은 시간이 `atMs`와 같음 |
| F2-02 | P0 | 에이전트 | 평일 반복 알람 저장 | today | `ARMED` 2건(다음 2회차) | 다음 울림 요일이 맞음(금요일 저녁이면 월요일) |
| F2-03 | P0 | 에이전트 | 기존 알람 시각 변경 저장 → 스낵바 `실행 취소` 한 번 시험 | today | `ALARM_EDITED(scheduleVersion+1)`, 새 `ARMED` | 옛 시각에 안 울리고 새 시각에 울림(F3에서 소비), 실행 취소면 원래 시각 복귀 |
| F2-04 | P0 | 에이전트 | 스위치 끄기 → 켜기 | today(OFF 배지) | `ALARM_SWITCH(enabled=false/true)` | 끈 동안 그 시각에 `TRIGGER` 없음 |
| F2-05 | P0 | 에이전트 | 지금+3분 알람 삭제 | today | `ALARM_DELETED` | 그 시각이 지나도 `TRIGGER`·`RING_STARTED` 없음 |
| F2-06 | P1 | 에이전트 | 편집 → 시간대 `America/Los_Angeles` → 저장 | edit-timezone-sheet → today | `ARMED(atMs=LA 현지 시각의 UTC)` | 현지 표시와 시간대 표시가 맞음. `Kolkata` 미번역은 결정(5)로 실패 아님 |
| F2-07 | P1 | 에이전트 | (날짜 지정이 되면) LA 2027-03-14 02:30 | 편집기 미리보기 | — | 미리보기가 03:30(DST로 없는 시각은 뒤로)을 보임. 날짜 지정이 없으면 미실행(공통 fixture가 검증) |
| F2-08 | P0 | 에이전트 | `+` → 연 순간의 시각 확인 → 그대로 저장 | edit-new → today | `ARMED(atMs=다음 날 그 시각)` | 새 알람 기본 시각 = 연 순간의 지금(분 단위, 시안 07:00 아님), 그대로 저장하면 다음 날 |
| F2-09 | P0 | 에이전트 | 편집기 휠: 오전/오후·시·분 끌기, 시 11↔12 넘기기, 분 59→00, 행 탭 | edit | — | 오늘 화면에 다이얼 없음. 시계판은 12가 위·숫자 12·3·6·9·판 = 고른 시각의 오전/오후(표시 전용). 시 11↔12에서 오전↔오후가 바뀜, 분 59→00에서 시는 그대로, 분 1분 단위. 24시간 표기면 F11-02 |
| F2-10 | P0 | 에이전트 | 오늘 카드 길게 눌러 선택 → 2~3개 더 고름 → 삭제 → 스낵바 `실행 취소` → 다시 선택 삭제 | today(선택 막대) | `ALARM_DELETED` n건, 실행 취소 뒤 다시 `ARMED` | 고른 것만 지워짐, 실행 취소로 모두 시각·반복 그대로 복귀, 최종 삭제분은 정시에 `TRIGGER` 0 |
| F2-11 | P0 | 에이전트 | 카드 옆으로 밀어 삭제 → `실행 취소` / 연달아 2개 밀기 → 실행 취소 1번 / 반쯤 밀다 놓기 | today | `ALARM_DELETED` | 밀기로 삭제, 연속 밀기도 실행 취소 하나로 모두 복귀, 반쯤 밀다 놓으면 그대로 |
| F2-12 | P0 | 에이전트+**사용자** | 편집기 알람음 → 목록(Larmu 소리 7개·휴대폰 기본 알람음·휴대폰 소리 고르기) → `미리 듣기` → 기본(풍경) 아닌 소리로 저장 → 결과 화면 `1분 시험` | 알람음 목록 → result → ring | `AUDIO_STARTED(sound=<고른 id>)` | 미리 듣기가 실제로 들리고 목록을 떠나면 멈춤(사용자), 시험 울림이 고른 소리(사용자, OGG), 로그 `sound`가 고른 id |
| F2-13 | P1 | 에이전트+**사용자** | `휴대폰 소리 고르기`(시스템 선택기) → 저장 → 정시 | ring | `DEVICE_SOUND_SET(set=true)`, `AUDIO_STARTED(source=…)` | 이 기기의 그 알람만 고른 휴대폰 소리, 실패하면 대체음(`DEVICE_SOUND_FAILED` 뒤 풍경) |

### F3 울림 (화면·출력·행동)

| ID | P | 누가 | 조작 | 기대 화면 | 기대 로그 | 합격 조건 |
|---|---|---|---|---|---|---|
| F3-01 | P0 | 에이전트 | 앱 오늘 화면을 띄운 채 정시 | ring(앱 안 전환) | `TRIGGER(kind=PLANNED)`, `FGS_STARTED`, `FOREGROUND_UI_DISPATCH`, `RING_STARTED`, `AUDIO_STARTED` | `lateMs` ≤ 5,000, 울림 화면이 바로 뜸 |
| F3-02 | P0 | 에이전트 | 홈 화면(다른 앱)에서 정시 → 헤드업 탭 | ring-notification → ring | 위와 같음(`FOREGROUND_UI_DISPATCH` 없음) | 울림 화면 진입. **헤드업이 울림 화면 시각을 가리는지** 캡처(결정 4 후속, 가리면 이슈) |
| F3-03 | P0 | 에이전트 | `끄기`(울림 화면 D, 이전 `해제`) | ring → 이전 화면 | `ACTION(type=DISMISS,scope=SELF)`, `DISMISSED_HERE(storage=CE)`, `RING_STOPPED(reason=DISMISS)`, `FGS_CLEANUP` | `ACTION`→`RING_STOPPED` `wallMs` 차 ≤ 200ms(NFR-003), 최근 앱에 울림 화면 없음(`dumpsys activity recents`), 원래 화면·탭 그대로 |
| F3-04 | P0 | 에이전트 | `N분 뒤 다시`(이전 `스누즈`) → 기다림 | 스누즈 카운트다운 알림 | `ACTION(type=SNOOZE)`, `SNOOZE_ARMED`, 간격 뒤 `TRIGGER(kind=SNOOZE)` | 스누즈 간격(편집기 값)대로 다시 울림. P1: 3회째 뒤 스누즈 버튼 상태 |
| F3-05 | P0 | 에이전트 | 아무것도 안 누름 | ring → 닫힘 | `RING_TIMEOUT`, `RING_STOPPED(reason=TIMEOUT)` | `RING_STARTED`→`RING_TIMEOUT` 600±5초, 기록에 "자동 종료"(해제 아님), 반복이면 다음 `ARMED`. S24+만 P0 |
| F3-06 | P0 | 에이전트 | 울림 화면에서 뒤로 키(`keyevent 4`)·왼쪽 가장자리 제스처 | ring 유지 | `RING_STOPPED` 없음 | 화면·소리 유지(뒤로 무시) |
| F3-07 | P1 | 에이전트 | 같은 시각 2개 → 끄기(시안 D는 한 번에 하나씩 보임 — 차례로 끄는지 기록) | ring-multi | `ACTION` 2건(scope=SELF) | 둘 다 멈춤, 그룹 fan-out 없음 |
| F3-08 | P1 | 에이전트 | 울림 중 볼륨 키 | ring | `ALARM_UI_VOLUME_KEY(action=…)` | 정한 동작대로(값 기록) |
| F3-09 | P1 | 에이전트 | `dumpsys battery unplug; input keyevent 223; dumpsys deviceidle force-idle` 뒤 정시 → 끝나면 `dumpsys deviceidle unforce; dumpsys battery reset` | ring | `TRIGGER`, `RING_STARTED` | Doze에서도 `lateMs` ≤ 5,000. 잠금이 걸리면 U1로 옮김 |
| F3-10 | P0 | **사용자**+에이전트 | 화면 끄고(PIN 잠금) 정시. 에이전트는 잠금 위 캡처, 사용자는 잠금 위 표시 확인 | 잠금 위 ring | `ALARM_UI(locked=true)` | 화면 켜짐·잠금 위 표시, **잠금 위에는 일반 이름 "알람"만**, 해제 후 잠금 유지 |
| F3-11 | P0 | **사용자** | 소리+진동 알람 | — | `RING_OUTPUTS(mode=…)`, `AUDIO_STARTED` | 시작~해제까지 소리·진동 실제 출력, 해제 즉시 둘 다 멈춤(D1) |
| F3-12 | P0 | **사용자** | 소리만 알람 → 알람 음량 0으로 한 번 더 | — | `SOUND_ONLY_VIBRATION(haptics=…)` | 소리 나는 동안 진동 0, 음량 0이면 대신 진동, 음량 올리면 진동 멈춤(D12) |
| F3-13 | P0 | **사용자** | 진동만 알람 | — | `RING_OUTPUTS(mode=VIBRATE…)`, `AUDIO_STARTED` 없음 | 반복 진동·소리 없음 |
| F3-14 | P1 | **사용자** | 무음 모드·진동 모드·방해 금지(알람 허용/전체 차단) 각각 | readiness DND 안내 | — | 정책대로 들림/막힘, 막힐 때 준비 상태에 안내, 우회 없음(D2·D12) |
| F3-15 | P1 | **사용자** | 통화 중 정시(다른 폰으로 전화) | — | `AUDIO_DEFERRED_IN_CALL`, 통화 끝 `AUDIO_RESUMED_AFTER_CALL` | D7 기대대로 |
| F3-16 | P0 | 에이전트 | 울림 화면 구성(`ui`·캡처) | ring(시안 D) | `RING_STARTED` | 이름 작게, 시각 한 줄 굵게, 날짜, 둥근 `끄기`(탭, 밀기 아님), 아래 `N분 뒤 다시` 알약과 −/+. 첫 울림엔 남은 스누즈 표시 없음 |
| F3-17 | P0 | 에이전트 | −/+로 이번 스누즈 길이 바꾸기(최소·최대 확인) → `1분 뒤 다시` → 다시 울림에서 남은 횟수 → 3회 소진 | ring → 알림 → ring | `ACTION(type=SNOOZE)`, `SNOOZE_ARMED`, `TRIGGER(kind=SNOOZE)` | 단계 1·2·3·4·5·10·15·20·25·30분, 회차 만료(최초+60분)를 넘는 값은 못 고름, 고른 길이 뒤 울림, 편집기의 스누즈 설정은 그대로, 두 번째부터 남은 횟수, 소진 시 `더 미룰 수 없어요` |
| F3-18 | P0 | 에이전트+**사용자** | 진동만 알람 저장 → 결과 화면 `1분 시험` | ring | `RING_OUTPUTS(mode=VIBRATE_ONLY)`, `AUDIO_STARTED` 없음 | 시험 울림도 소리 0(사용자), 시험이 끝나도 앱이 열리지 않음. 제한 모드(정확 알람 권한 없음) 채널은 API33+ `USE_EXACT_ALARM`이라 재현 수단 없음 → 해당 없음 |
| F3-19 | P0 | 에이전트(두 기기) | 그룹 알람(두 멤버 동의, 해제 범위 그룹) 울림 → 한 기기에서 `끄기`, 5초 동안 아무것도 안 누름 | ring(5초 카운트·`나만 끄기`) → 닫힘 | 누른 기기 `ACTION(scope=GROUP…)`, 약 6초 뒤 `ACTION_SEND`, 다른 기기 `SERVER_EVENT`→`RING_STOPPED` | 누른 기기 소리는 즉시 멈춤, 5초 뒤 다른 멤버 기기도 멈춤(지연 기록) |
| F3-20 | P0 | 에이전트(두 기기) | 같은 조건에서 5초 안에 `나만 끄기`(스누즈면 `나만 미루기`) | ring → 닫힘 | `ALARM_UI_JUST_ME(narrowed=true)`, `ACTION_NARROWED(narrowed=true)`, `ACTION_SEND(via=justMe)` | 다른 멤버 기기는 계속 울림(그룹 전송 0) |

### F4 늦은 울림·놓침·지난 회차 다시 울림 없음

실기기에서 나온 "지난 회차가 늦은 울림으로 다시 울림"을 잡는 절이다. **10분 창**(PRD 6.3.9: 최초 시각+10분 안이면 늦은 울림 1회) 안에서 시험해야 의미가 있다.
기준 회차: 직전에 해제했거나 자동 종료한 회차의 `occurrenceId`를 적어 두고 아래 모든 단계에서 그 ID로 `ev TRIGGER`·`ev RING_STARTED`를 찾는다. **한 줄이라도 나오면 실패**.

| ID | P | 누가 | 조작 | 기대 화면 | 기대 로그 | 합격 조건 |
|---|---|---|---|---|---|---|
| F4-01 | P0 | 에이전트 | F3-03에서 해제한 직후 최근 앱에서 스와이프 → 다시 실행 | today | `RECONCILE` | 기준 회차 `TRIGGER`·`RING_STARTED` 0 |
| F4-02 | P0 | 에이전트 | 해제 직후 설정 앱(`am start -a android.settings.DATE_SETTINGS`, 자동 시간 끄기)에서 시각을 5분 뒤로 → 기다림 → 자동 시간 되돌림 | today | `RECONCILE` | 같은 ID가 다시 울리지 않음(6.3.9). 설정 앱 조작이 막히면 사용자 |
| F4-03 | P0 | 에이전트+**사용자** | 지금+2분 알람, 정시 30초 전 `adb reboot`, 사용자는 **잠금 해제하지 않고** 기다림 | 잠금 위 ring | `RECONCILE(storage=DE)`, `TRIGGER(kind=LATE 또는 PLANNED, storage=DE)`, `RING_STARTED(lateMs≤600000)` | 첫 잠금 해제 전 **한 번만** 울림(Direct Boot·D4·D11), 해제 후 `DE_MERGE` 뒤 같은 ID 다시 울림 0 |
| F4-04 | P0 | 에이전트+**사용자** | 지금+4분 알람, 바로 `adb reboot`(정시 전 부팅 끝남), 잠금 해제 전 정시 | 잠금 위 ring | `RECONCILE(storage=DE)`, `TRIGGER(kind=PLANNED)` | `lateMs` ≤ 5,000, 울림 화면 문자열이 정상(공유 UI 문자열, `ALARM_UI_STRINGS(sharedStrings=true)`) |
| F4-05 | P1 | **사용자** | 지금+2분 알람, `adb shell reboot -p`로 끄고 **12분 뒤** 사용자 전원 켬 | today·history | `MARK_MISSED` 계열 `RECONCILE` | 울리지 않음, 기록에 놓침/미확인, 다음 회차 `ARMED` |
| F4-06 | (규칙) | — | F6-01·F6-03·F6-04·F6-05에서 같은 규칙으로 판정(따로 세지 않음) | | | 로그인·로그아웃·계정 전환·웹 로그인 뒤 기준 회차 재울림 0 |

### F5 탭·뒤로·화면 전환

규칙(worklog.md 뒤로): 하위 화면 pop → 함께·기록 탭 루트에서 뒤로는 **오늘**로 → 오늘 루트에서 뒤로는 앱이 받지 않아 **홈으로**(시스템 홈 애니메이션).
매 단계 `ui F5-xx`로 ① 보이는 화면 제목·내용, ② 탭 노드 `selected="true"`(없으면 캡처의 indicator 위치), ③ 하단 탭 바(오늘·함께·기록 글자) 존재를 본다. **셋이 어긋나면 실패.**
제스처 좌표(1080폭 기준, `wm size`로 환산): 확정 `input motionevent DOWN 2 1200; MOVE 300 1200; MOVE 700 1200; UP 700 1200`,
취소 `DOWN 2 1200; MOVE 250 1200; MOVE 20 1200; UP 20 1200`(MOVE 사이 짧은 sleep).

| ID | P | 누가 | 조작 | 기대 화면 | 기대 로그 | 합격 조건 |
|---|---|---|---|---|---|---|
| F5-01 | P0 | 에이전트 | `rec` 하며 오늘→함께→기록→오늘 탭 | today·together·history | — | 매번 선택 탭 = 보이는 화면, 탭 전환 모션이 X±24 방향(오른쪽 탭이면 오른쪽에서), 들어옴 약 621ms |
| F5-02 | P0 | 에이전트 | 함께 → 그룹 → 알람 편집(2단계) → 뒤로 키 1번씩 | edit → group → together | — | 매 pop이 한 단계, 하단 바는 탭 루트에서 다시 보임, 선택 탭은 계속 함께 |
| F5-03 | P0 | 에이전트 | 함께 루트·기록 루트에서 뒤로 키 | today | — | 오늘로 가고 **선택 탭도 오늘** |
| F5-04 | P0 | 에이전트 | 오늘 루트에서 뒤로 키 → 런처 아이콘으로 다시 열기 | 홈 → today | — | 뒤로가 막히지 않고 홈으로 감(`dumpsys activity activities | grep -m1 ResumedActivity`가 런처), 다시 열면 오늘·바 정상 |
| F5-05 | P0 | 에이전트 | F5-02~04를 **제스처 확정**으로 반복(`rec`) | 같음 | — | 결과가 키와 같음. 끄는 동안 현재 화면 축소(≈0.9)·모서리 둥글어짐·이전 화면 비침, 오늘 루트는 홈으로 줄어듦. 기기: A40은 미리보기 없이 pop만(제한 아님, 정상) |
| F5-06 | P0 | 에이전트 | 하위 화면·함께 루트에서 **제스처 취소** | 그대로 | — | 화면·선택 탭·하단 바 변화 없음, 원위치 복귀 모션 |
| F5-07 | P0 | 에이전트 | 2단계 깊이에서 뒤로 키 3연타(`input keyevent 4 4 4`), 제스처 2연속 | today 또는 홈 | — | 빈 화면·하단 바 사라짐·탭 불일치·크래시 없음. 최종 위치를 기록 |
| F5-08 | P0 | 에이전트 | 시간대 시트·초대 시트·언어 시트를 연 채 뒤로 키/제스처 | 시트만 닫힘 | — | 아래 화면 그대로. 편집 중 변경이 있으면 "버릴까요?" 대화상자 |
| F5-09 | P1 | 에이전트 | 대화상자(나가기·삭제 확인) 연 채 뒤로 | 대화상자만 닫힘 | — | 아래 화면 그대로 |
| F5-10 | P0 | 에이전트 | 기록 탭에서 홈 → 복귀, 다시 기록 탭에서 홈 → `am kill app.larmu.debug` → 복귀 | history 또는 today | — | 복귀 화면과 선택 탭이 일치(어느 쪽인지 기록), 하단 바 있음 |
| F5-11 | P1 | 에이전트 | `rec`로 push(목록→편집)·pop·시트 등장/닫힘·대화상자·울림 등장·해제 빛 번짐 | | — | 모션 스펙 표와 방향·종류 일치, 길이 ±30% |

### F6 로그인·가져오기·동기화·계정 전환

**앞 조건**: 로그인 전 알람 2개 — `L1`(지금+2분, 울면 해제) `L2`(내일). `L1` 해제 직후 **10분 안에** F6-01~05를 끝낸다(U1 첫머리에 둔 이유).

| ID | P | 누가 | 조작 | 기대 화면 | 기대 로그 | 합격 조건 |
|---|---|---|---|---|---|---|
| F6-01 | P0 | 에이전트→**사용자** | 설정 → 로그인 → 만 16세 이상 확인 → (사용자) Google 계정 A 선택 → 가져올 알람 고르기(L1·L2) | age → migrate → today-signed-in | `SIGNED_IN(epoch)`, `IMPORT_QUEUED(alarms=2)`, `IMPORTED` | 가져오기 목록에 시험 울림 없음, 가져온 알람 다음 울림 그대로, **L1 회차 재울림 0** |
| F6-02 | P0 | 에이전트 | 설정 → 로그아웃 → 확인 | settings-signed-out | `ACCOUNT_ENDED(reason=…)` | 계정 알람(L1·L2)이 목록·예약에서 빠짐(취소 로그와 `ARMED` 부재로 판단), 크래시 0 |
| F6-03 | P0 | 에이전트→**사용자** | 같은 계정 A로 다시 로그인 | today-signed-in | `SIGNED_IN`, `SNAPSHOT`, 미래 회차만 `ARMED` | **L1 회차 `TRIGGER(kind=LATE)`·`RING_STARTED` 0**(실기기 버그 회귀), 알람 중복 없음 |
| F6-04 | P0 | 에이전트→**사용자** | 로그아웃 → 계정 B로 로그인 → 확인 → 로그아웃 → A로 로그인 | today-signed-in | `ACCOUNT_CHANGE`, `SNAPSHOT` | B 로그인 중 A의 알람 표시·예약·울림 0, A로 돌아와 A 알람 복귀, L1 재울림 0 |
| F6-05 | P0 | **사용자** | PC에서 `https://larmu.app` 로그인(계정 A, 보조 울림 켠 브라우저) — L1 10분 창 안 | (웹) | 앱: 새 `RING_STARTED` 없음 | **웹이 L1을 울리지 않음**, 앱도 다시 울리지 않음 |
| F6-06 | P0 | **사용자**→에이전트 | 웹에서 계정 알람 시각 변경 → 앱 관찰 / 앱에서 변경 → 웹 새로고침 | today, (웹) 기기 적용 상태 | `ALARM_MOVED(by=SYNC)` 또는 `SNAPSHOT` 뒤 새 `ARMED` | 앱 반영 시간 기록(FCM NORMAL, 보고만), 웹에 `적용됨` 아이콘, 새 시각에 울림 |
| F6-07 | P1 | **사용자**→에이전트 | 비행기 모드(또는 Tailscale 끄기) → 앱에서 개인 알람 변경 → 다시 연결 | today(동기화 대기 배지) | 즉시 `ARMED`, 연결 뒤 대기 해소 | 오프라인에서도 새 시각에 예약, 연결 뒤 배지 사라짐·웹 반영. 무선 adb면 연결 뒤 `logcat -d` |
| F6-08 | P1 | **사용자**→에이전트 | 오프라인에서 그룹 알람 편집 → 연결 전 웹에서 같은 알람을 다르게 변경 → 연결 | draft → conflict | `REVISION_CONFLICT`, `COMPARISON_RESOLVED` 또는 `COMPARISON_KEPT_LATEST` | 초안 동안 확정 시각대로 울림, 연결 뒤 비교 화면, 고른 값이 웹에 반영 |
| F6-09 | P0 | **사용자** | 웹 기기 화면에서 이 기기 로그아웃(원격) | session-ended | `ACCOUNT_ENDED(reason=SESSION_REVOKED…)` | 앱에 세션 종료 안내, 계정 알람 예약 제거, 로컬 전용 알람은 유지 |
| F6-10 | P1 | **사용자**+에이전트 | 앱·웹 동시 울림 중 웹에서 `내 기기 모두` 해제 | ring → 닫힘 | `SERVER_EVENT(event=…)`, `RING_STOPPED` | 앱 정지까지 지연 기록(HIGH, 목표 p95≤3초, D10 보고만) |
| F6-11 | P0 | 에이전트→**사용자** | 알림을 아직 묻지 않은 새 설치에서 알람 없이 바로 로그인 | today-signed-in | `SIGNED_IN` | 로그인 직후(옮기기 시트가 있으면 그 뒤, 다른 시트 없을 때) 알림 프롬프트 1회. 거부해도 설정으로 자동 이동 없음, 계정이 새 알람을 가져오면 준비 상태 시트 1회 |
| F6-12 | P0 | 에이전트(두 기기) | 같은 계정으로 로그인한 두 기기에서 같은 계정 알람이 울림 → 한 기기에서 `끄기`(해제 범위 내 기기 모두) | ring → 닫힘(두 기기) | 누른 기기 `ACTION`·`ACTION_SEND`, 다른 기기 `SERVER_EVENT`·`RING_STOPPED` | **다른 기기가 수 초 안에 멈춤**(해제 즉시 전송). 지연 = 두 `wallMs` 차, 기기 시계 차도 함께 기록 |
| F6-13 | P0 | **사용자**(PC) | 웹 `https://larmu.app` → `Google로 계속하기` | (웹) | — | 팝업이 아니라 페이지 전체가 Google로 갔다가 돌아와 로그인됨 |
| F6-14 | P1 | **사용자** | 메신저 인앱 브라우저(카카오톡 등)에서 larmu.app·초대 링크 열기 | (웹 인앱) | — | Google 버튼 대신 실제 브라우저로 여는 안내, 초대 토큰 유지 |

### F7 그룹 (만들기·초대·참여·동의·나가기·다시 가입)

| ID | P | 누가 | 조작 | 기대 화면 | 기대 로그 | 합격 조건 |
|---|---|---|---|---|---|---|
| F7-01 | P0 | 에이전트 | 함께 → 그룹 만들기(이름·구슬 색·내 표시 이름) | group-new → group | — | 웹(사용자)에서도 같은 구슬 색 |
| F7-02 | P0 | 에이전트→**사용자** | 초대 링크 → 공유 시트에서 복사 → 사용자가 계정 B(웹)로 수락 | group-new-invite-sheet | — | B가 웹 미리보기 → 가입. 링크만 열어서는 가입 안 됨 |
| F7-03 | P0 | **사용자**→에이전트 | B가 웹에서 만든 그룹(알람 2개, 하나는 지금+5분)의 초대 링크 → 에이전트 `am start -a android.intent.action.VIEW -d '<링크>'` | invite | — | 브라우저가 아닌 **앱**의 미리보기(App Links verified가 아니면 선택창 — 기록), 알람 **개수·구슬 색이 서버 값**, 제목·시각·요일 없음 |
| F7-04 | P0 | 에이전트 | 가입 → 참여할 알람 고르기에서 지금+5분 알람 켜기 | invite-joined-pick → group | `JOIN_QUEUED`, `BINDING(enabled=true)`, 그 뒤 `ARMED` | 목록이 비어 있지 않음, 서버 응답 뒤 예약, **정시에 울림** |
| F7-05 | P0 | 에이전트 | 그 알람 편집 → 해제 받기 허용 켜기(동의 2단계) | consent-step1 → consent-step2 → edit(멤버) | `GROUP_SETTINGS_SAVED(granted=…)` | 기본값 꺼짐이었음, 2단계 거쳐 켜짐, 그룹 화면 범위 요약 갱신 |
| F7-06 | P1 | 에이전트 | 해제·스누즈 범위, 스누즈 간격 변경 | edit(멤버) → group | `SETTINGS_QUEUED`, 이후 확인 | "확인 대기"가 풀림, 웹(B 또는 A)에서 같은 값 |
| F7-07 | P0 | 에이전트 | 그룹 나가기(멤버) → 그 알람 정시까지 기다림 | group → together | `OPTED_OUT` 또는 `JOIN_WITHDRAWN`, 그 알람 `ARMED` 해제 | **나간 그룹 알람이 울리지 않음**(7c9c95e 회귀) |
| F7-08 | P0 | 에이전트 | 같은 그룹에 다시 가입(새 링크) → 참여 켜기 | invite → invite-joined-pick | `JOIN_QUEUED`, `BINDING(enabled=true)` | 참여가 모두 꺼진 채 시작, 켜면 다시 예약·울림, 409가 나도 화면이 멈추지 않음(b030e1c·d62ed78 회귀) |
| F7-09 | P1 | 에이전트+**사용자** | A 소유 그룹에서 소유자 나가기 → B가 넘겨받음 | leave-owner → (B) owner-new | — | 받을 사람 이름이 확인 대화상자에 있음, B에게 소유자 안내 |
| F7-10 | P1 | 에이전트 | 멤버와 역할 보기 | members | — | 멤버로 볼 때 역할 읽기 전용 |
| F7-11 | P0 | 에이전트 | 그룹 알람을 오늘에서 밀기·선택 삭제(소유자) / 멤버 기기에서 같은 시도 | 확인 대화상자 | `ALARM_DELETED` | 소유자·관리자만 확인 대화상자 뒤 삭제(실행 취소 없음), 멤버는 삭제되지 않음 |

### F8 기기 화면·받기 끄기·한도

| ID | P | 누가 | 조작 | 기대 화면 | 기대 로그 | 합격 조건 |
|---|---|---|---|---|---|---|
| F8-01 | P0 | 에이전트 | 설정 → 기기 | devices | — | 이 기기·웹 브라우저 행(‘보조 알람 · 탭이 열려 있을 때만’), 적용 상태 범례, 한도 `n/플랜 값` |
| F8-02 | P1 | 에이전트 | 이 기기 받기 끄기 → 계정 알람 정시 → 다시 켜기 | devices | `ACCOUNT_RECEIVING(on=false/true)` | 끈 동안 계정 알람 안 울림, 로컬 알람은 울림, 켜면 다시 `ARMED` |
| F8-03 | P1 | 에이전트 | (기기 3대가 받는 중) 네 번째 기기에서 켜기 | device-limit(대화상자) | — | 422 안내, 다른 기기 자동 축출 없음. K11·A40까지 로그인한 뒤에만 가능 |
| F8-04 | P1 | 에이전트 | 웹 행의 보조 울림 끄기 | devices | — | 웹 기기 화면에서도 꺼짐 |
| F8-05 | P0 | 에이전트 | 로그인 후 설정 → 기기 | devices | — | 이 기기 이름 = 휴대폰 설정의 기기 이름(`settings get global device_name`, 없으면 모델 코드), 정상 상태엔 행 아래 줄 없음, 같은 이름이 둘이면 등록일 |
| F8-06 | P0 | 에이전트 | 로그인 상태의 기기 화면 기록 → 앱 삭제·재설치 → 같은 계정 로그인 → 기기 | devices | `SIGNED_IN` | 같은 폰·같은 패키지 행이 하나(이전 행을 넘겨받음), 개수 그대로. debug와 release는 다른 행이 정상 |
| F8-07 | P0 | 에이전트 | 기기 → `PC에서 로그인` → (처음) 카메라 권한 → 스캐너 → 뒤로 | 스캐너 | — | 카메라 권한은 스캐너를 열 때만, 거부하면 안내, 뒤로 닫힘. PC 쪽이 없으면 실제 승인은 미실행 |
| F8-08 | P1 | 에이전트 | `am start -a android.intent.action.VIEW -d 'https://larmu.app/pair#<가짜>'` | PC 로그인 승인(오류) | — | 브라우저가 아니라 앱으로 열림, 없는 요청 안내, 크래시 0 |

### F9 내 데이터·내보내기·재인증·계정 삭제

| ID | P | 누가 | 조작 | 기대 화면 | 기대 로그 | 합격 조건 |
|---|---|---|---|---|---|---|
| F9-01 | P1 | 에이전트→**사용자** | 설정 → 내 데이터 → 다시 확인하고 보기 → (사용자) Google 재인증 | data-reauth → data | — | 재인증 뒤 계정(서버) 수, "이 기기에만 있는 알람"에 계정 알람이 섞이지 않음 |
| F9-02 | P1 | 에이전트 | 내보내기 → 저장 위치 고르기(SAF) → `adb pull` 후 LXC에서 검사 | data | — | `my-alarm-data.json`에 토큰·타인 응답 없음(키 이름만 확인, 저장소에 넣지 않음) |
| F9-03 | P1 | **사용자** 승인→에이전트 | 계정 **C**로 로그인 → 계정 삭제(재인증 포함) | delete → settings-signed-out | `ACCOUNT_ENDED` | 계정 알람 예약 0, 로컬 알람은 남는지/안내대로인지 기록. A·B로는 하지 않음 |

### F10 앱 수명주기·재부팅·시간 변경

| ID | P | 누가 | 조작 | 기대 화면 | 기대 로그 | 합격 조건 |
|---|---|---|---|---|---|---|
| F10-01 | P0 | 에이전트 | 최근 앱에서 스와이프 → 정시 | ring | `TRIGGER`, `RING_STARTED` | 정시 울림 |
| F10-02 | P0 | 에이전트 | 백그라운드에서 `am kill app.larmu.debug` → 정시 | ring | 같음 | 정시 울림 |
| F10-03 | P0 | 에이전트 | `am force-stop app.larmu.debug` → 정시 지남 → 다시 실행 | today(안내) | 정시에 아무것도 없음, 실행 뒤 `RECONCILE` | **안 울림이 기대값(판정: 제한)**, 다시 실행하면 다음 회차 `ARMED`·놓침 표시. 울리면 오히려 기록 |
| F10-04 | P1 | 에이전트 | 울림 중 `adb shell run-as app.larmu.debug kill -9 <pid>` | ring 재개 | `RINGING_SERVICE_RESTART`, `RING_RESUMED` | 소리 하나만(중복 루프 없음), 해제 가능 |
| F10-05 | P1 | 에이전트 | 같은 APK `adb install -r` | today | `RECONCILE(reason=…REPLACED…)` | 예약 유지, 다음 울림 그대로 |
| F10-06 | P0 | 에이전트 | 설정 앱에서 자동 시간대 끄고 LA로 → 오늘 확인 → 서울로 되돌림 | today | `RECONCILE(reason=…)` | 서울 고정 알람의 `atMs` 불변·현지 표시만 바뀜, 하늘 단계는 앱 복귀 뒤 맞음(바로 안 바뀌면 기록, 알려진 한계) |
| F10-07 | P1 | 에이전트 | 수동 시각을 다음 회차 5분 뒤로 건너뜀 / 15분 뒤로 건너뜀 | ring / history | `TRIGGER(kind=LATE)` / 놓침 | 5분이면 늦은 울림 1회, 15분이면 놓침·다음 회차 예약 |

F4-03·F4-04가 재부팅(Direct Boot) P0다.

### F11 언어·형식·접근성

| ID | P | 누가 | 조작 | 기대 화면 | 기대 로그 | 합격 조건 |
|---|---|---|---|---|---|---|
| F11-01 | P0 | 에이전트 | 설정 → 언어 English → 세 탭·편집·설정 → 한국어로 되돌림 | today-en-12h 등 | 새 `ALARM_EDITED`·`ARMED` 없음 | 한국어 문구가 남지 않음, 시각·다음 울림 불변 |
| F11-02 | P1 | 에이전트 | `settings put system time_12_24 12`·`24` → 오늘·편집 → 되돌림 | today-en-12h, welcome | — | 오전/오후·AM 위치 정상(ko는 휠 앞, en은 뒤). 24시간이면 휠 [시 00–23][분], 시계판 오전 판 0·3·6·9·오후 판 12·15·18·21 |
| F11-03 | P0 | 에이전트 | `settings put system font_scale 2.0` → 오늘·편집·울림(시험 울림) → 되돌림 | today-en-200pct, edit-new-en-200pct | — | 잘림·겹침 없음, 울림 화면 해제·스누즈 스크롤 없이 닿음 |
| F11-04 | P1 | 에이전트 | 애니메이터 배율 3개 0 → F5-01·F5-02 일부·울림 → 되돌림 | | — | 모션 줄이기 분기(화면 160ms 페이드, 예측형 뒤로는 비침만). 기기의 "애니메이션 제거" 접근성 설정과 같은지 기록 |
| F11-05 | P1 | 에이전트 | (A40) 오늘·시트 | today-battery-saver-noblur | — | 블러 대신 단색 유리 |

## 3. 실행 순서 (사용자가 기다리는 시간을 줄이게 묶음)

| 순서 | 블록 | 누가 | 단계 | 시간(S24+) |
|---|---|---|---|---|
| 0 | 준비 | 사용자 5분 → 에이전트 | 1.1~1.3, 데이터 초기화 승인, 기준값 기록 | 25분 |
| A | 로그인 전 단독 | 에이전트 | F1 → F2 → 울림 사슬로 F3-01~09·F10-01~05 → F4-01·F4-02 → F5 → F11 → F10-06·07. 마지막에 **L1(지금+2분)·L2** 만들고 L1 해제 | 110분(자동 종료 10분 대기 포함) |
| U1 | 사용자 묶음 1(기기 옆) | **사용자**+에이전트 | ① 로그인 묶음: F6-01 → F6-02 → F6-03 → F6-04(L1 해제 뒤 10분 안, 계정 선택 4번) ② 체감 묶음: F3-10~15(알람 3분 간격 사슬로 미리 걸어 둠) ③ 재부팅: F4-04 → F4-03(잠금 해제 대기, 끝나면 무선 adb 다시 연결) ④ P1이면 F4-05 시작(전원 끄고 12분 뒤 켬 — 그 사이 U2 준비) | 45분(사용자 40분) |
| B | 로그인 후 단독 | 에이전트 | F7-01 → F8-01·02·04 → F7-06(앞 단계 그룹) → F9-02 | 35분 |
| U2 | 사용자 묶음 2(PC 웹·계정 B) | **사용자**+에이전트 | F6-05(새 L1로 10분 창 다시 만들기) → F6-06 → F7-02 → F7-03 → F7-04·05·07·08(에이전트, 사용자는 웹 대기) → F7-09 → F6-10 → F6-07·08(비행기 모드) → F9-01 → F6-09(원격 로그아웃은 마지막) → F9-03(선택) | 50분(사용자 40분) |
| C | 마무리 | 에이전트 | 기준값 복원(1.3과 diff 0), `FATAL` 0 확인, 기록 작성, 가린 캡처만 저장소로 | 20분 |

- S24+ 전체 약 **4시간 45분**(P0만이면 약 3시간 30분), 사용자 개입 약 **85분**이 세 번(준비 5분·U1 40분·U2 40분)으로 묶인다.
- **K11(Android 15 AOSP)**: GMS 확인 먼저. P0 중 F1·F2-01~05·F3-01~03·06·10~13·F4-01~04·F5 전부·F10-01~03·06·F11-01·03만, GMS가 있으면 F6-01~04·F7-03·04를 더한다. F3-05(10분)는 생략. 약 **100분**(사용자 20분: 체감·잠금·재부팅·로그인).
- **A40(Android 11)**: K11과 같은 묶음 + F11-05, F1-03은 대화상자 없음 확인, F5-05는 미리보기 없는 pop 확인. 저사양이라 F5-11 프레임은 `dumpsys gfxinfo app.larmu.debug`도 남긴다. 약 **100분**(사용자 20분).
- 두 번째·세 번째 기기는 U1 체감 묶음과 재부팅을 한 자리에서 이어 해 사용자 호출을 기기당 한 번으로 줄인다.

## 4. 판정 기록 양식 (`docs/m4-verification.md`의 실기기 절에 붙인다)

머리:

```text
회차: <YYYY-MM-DD> · 빌드 <해시>[-dirty] · APK larmu-<해시>.apk · 서버 release <id>
기기: S24+ (Android 17 / One UI 9, <빌드>) · K11 (Android 15, GMS 있음/없음) · A40 (Android 11)
기준값: (1.3 결과 표) · 데이터 초기화: 함/안 함 · 연결: USB/무선
```

본문 — 모든 ID에 한 줄, 기기 열에는 판정만, 근거는 오른쪽 열에:

| ID | P | S24+ | K11 | A40 | 캡처(저장소 밖 경로) | 로그 발췌(이벤트·필드만) | 이슈 |
|---|---|---|---|---|---|---|---|
| F3-01 | P0 | 합격 | 합격 | 실패 | `~/device-runs/…-a40/F3-01.png` | `RING_STARTED lateMs=7210` | DI-03 |
| F5-03 | P0 | 실패 | — | — | `…-s24/F5-03.xml`, `F5-03.mp4` | — | DI-01 |
| F10-03 | P0 | 제한 | 제한 | 제한 | — | 정시 이벤트 없음, 실행 뒤 `RECONCILE` | — |

이슈 목록(같은 파일 안): `DI-<번호> · ID · 기기 · 재현 절차 3줄 · 기대/실제 · 증거 경로 · 고친 커밋(나중에)`.
같은 증상이 여러 기기에서 나면 이슈 하나에 기기를 늘린다. 로그 발췌에는 `occurrenceId`·`alarmId` 앞 8자만 쓴다.

## 5. P0 목록 (72개 — 2026-12-02에 0.2.x 기능 20개 추가)

| 흐름 | P0 ID | 수 |
|---|---|---|
| F1 첫 실행 | 01·02·03·04·**07·08·09** | 7 |
| F2 로컬 알람 | 01·02·03·04·05·**08·09·10·11·12** | 10 |
| F3 울림 | 01·02·03·04·05·06·10·11·12·13·**16·17·18·19·20** | 15 |
| F4 늦은 울림·재울림 없음 | 01·02·03·04 (06은 판정 규칙) | 4 |
| F5 탭·뒤로 | 01·02·03·04·05·06·07·08·10 | 9 |
| F6 로그인·동기화 | 01·02·03·04·05·06·09·**11·12·13** | 10 |
| F7 그룹 | 01·02·03·04·05·07·08·**11** | 8 |
| F8 기기 | 01·**05·06·07** | 4 |
| F10 수명주기 | 01·02·03·06 | 4 |
| F11 언어·접근성 | 01·03 | 2 |

사용자가 있어야 하는 P0는 F3-10~13·F4-03·04·F6-01·03·04·05·06·09·F7-02·03(14개)에 F2-12·F3-18(소리 체감)·F6-11(로그인)·F6-13(PC 웹)을 더한 18개이고 모두 U1·U2에 들어 있다.
F3-19·20·F6-12는 두 번째 기기가 있어야 한다(없으면 웹 탭을 두 번째 기기로 쓰되 `ACTION_SEND` 이후 정지 지연만 기록).

### 5.1 새 행을 3장 순서에 끼우는 곳

| 블록 | 더하는 행 |
|---|---|
| A | F1-07·08(F1-01~03 안에서), F1-09(F2 뒤), F2-08~11(F2 안), F3-16·17(울림 사슬 첫 두 알람) |
| U1 | F2-12·F3-18(체감 묶음), F6-11(로그인을 처음 하는 기기에서) |
| B | F8-05·07·F8-08, F7-11(그룹을 만든 뒤) |
| U2 | F6-12(같은 계정 두 기기) → 두 번째 기기 계정 전환 → F3-19·20(그룹), F6-13(PC 웹 로그인 첫머리), F6-14(선택) |
| 재설치 | F8-06은 데이터 초기화(0 준비)에서 지우기 전 기기 화면을 찍어 두고 U1 로그인 뒤 판정 |
