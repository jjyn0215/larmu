# M4 검증 기록 — 실기기

결과는 [device-flow-check](device-flow-check.md) 4장 양식이다. 에뮬레이터·redroid 결과는 여기에 섞지 않는다.
증거(캡처·녹화·로그)는 저장소 밖 `~/device-runs/<날짜>-<기기>/`에 있다. 다른 앱 알림이나 계정 이름이 찍힌 캡처는 저장소로 옮기지 않는다.

## 1. 실기기 회차 2026-12-02 — 릴리스 0.2.1

```text
회차: 2026-12-02 · 빌드 204a681(release 0.2.1, versionCode 5) · APK ~/larmu-apks/larmu-0.2.1-5-204a681.apk(sha256 76cbcd73…) · 서버 운영 https://larmu.app (release 20261202T063056Z)
기기: S24+ (SM-S926N, Android 17 / API 37, CP2A.260605.016.S926NKSSJEZK1) · WayDroid (x86_64, Android 13 / API 33, GMS 있음)
연결: 둘 다 무선 adb(Tailscale) · 데이터 초기화: 함(사용자 승인 — 두 기기 모두 0.2.0 삭제 후 새 설치, 로컬 알람이 지워짐)
```

- 기준 APK가 debug가 아니라 릴리스다. 점검표 1.6절(2026-12-02 추가)대로 패키지 `app.larmu`, `run-as` 불가.
- 테스트 중 master에는 lang-flicker·ringing-report 등이 더 병합됐다(204a681 뒤 10커밋). 이 회차 판정은 0.2.1 APK 기준이다.

### 1.1 기준값 (시작)

| 항목 | S24+ | WayDroid |
|---|---|---|
| 시간대·자동 시간·자동 시간대 | Asia/Seoul · 1 · 1 | Asia/Seoul · 1 · 1 |
| 방해 금지·절전 | 0 · 0 | 0 · 0 |
| 애니메이터 배율(창·전환·애니메이터) | 1.0 · 1.0 · 1.0 | 1.0 · 1.0 · null |
| 글자 크기·12/24·내비게이션 | 1.0 · 12 · 2(제스처) | 1.0 · null · 0(3버튼) |
| 배터리 최적화 예외 | 0(최적화 중) | 1(예외) |
| 알림 권한(새 설치 직후) | 거부(묻기 전) | 거부(묻기 전) |
| 정확 알람 | USE_EXACT_ALARM granted | USE_EXACT_ALARM granted |
| 알람 음량(스피커) | 5/15 | 6 |
| App Links larmu.app | verified | verified |
| `enable_back_animation`(개발자 옵션 예측형 뒤로 애니메이션) | 0 | — |
| 로거 버퍼 | 5 MiB(16M 아님) | — |

S24+ 중간 변경과 복원: 자동 시간(F4-02)·시간대 LA(F10-06)·글자 200%(F11-03)·앱 언어 English(F11-01)는 각 단계 끝에 되돌렸다(시계 차 0초 확인).

### 1.2 판정 — S24+ (블록 A, 로그인 전 단독)

요약(블록 A 끝, 18:05 KST): P0 72개 중 42개 판정 — 합격 38, 부분 1(F5-05 미리보기), 제한 1(F10-03, 기대값), 실패 2(F10-06·DI-06, F3-11·DI-09 — F3-11의 소리 체감은 U1에서 따로). 크래시(`FATAL EXCEPTION`) 0.

| ID | P | S24+ | 캡처(`~/device-runs/20261202-s24/`) | 로그 발췌 | 이슈 |
|---|---|---|---|---|---|
| F1-01 | P0 | 합격 | F1-01.png, F1-01.mp4 | am start TotalTime=359ms, 첫 프레임 어두운 스플래시(아이콘) → 하늘, 흰 화면 없음 | — |
| F1-02 | P0 | 합격 | F1-02.png/xml | 연령·로그인 묻지 않음 | — |
| F1-03 | P0 | 합격 | F1-03b.png(권한), F1-03c.png | `ALARM_CREATED(oneTime=true)`, `ARMED(atMs=16:57:00)`, 결과 "한 번 오후 4:57 예약됨" | — |
| F1-04 | P0 | 합격 | F3-05.png | 준비 상태: 알림(맨 앞)·정확한 알람·전체 화면·알람 음량·방해 금지 정상, 배터리 최적화 "확인 필요"(deviceidle 예외 0과 일치) | — |
| F1-06 | P1 | 합격 | tl.xml | 준비 상태 `시험 알람` → 17:56 울림(이름 "시험 알람", 끄기만), 끈 뒤 "실제로 소리가 들렸나요?" 시트, 오늘 목록에 시험 알람 없음 | DI-02 |
| F1-07 | P0 | 합격 | F1-01.png, F1-01.mp4 | `Larmu.`+한 줄+세 동작(알람 만들기·계정으로 시작·초대 링크로 열기), 앱 첫 프레임→점 찍힘 약 0.85초 | — |
| F1-08 | P0 | 합격 | F1-03b.png | 첫 실행·편집기에서 프롬프트 없음, 첫 저장에서 시스템 프롬프트 1회 | — |
| F1-09 | P0 | 합격 | F1-09a~e | 회수 중 오늘 머리 "알림이 꺼져 있어 울릴 때 화면이 안 떠요", 준비 상태 알림 맨 앞·`필수`·`꺼짐`. 정시 `RING_SCREEN(screen=NONE,limited=true)` 화면 없음 → 런처로 열기 `ALARM_UI_ENTRY(from=MAIN)` → AlarmActivity → 끄기. 재허용 뒤 줄 사라짐, 회수 뒤 저장해도 프롬프트 다시 안 뜸 | — |
| F2-01 | P0 | 합격 | today-1.xml | 휠로 지금+3분 → 오늘 머리 "오늘 다음 울림 오후 4시 57분·2분 후" = `atMs`(직접 입력 화면은 휠로 대체됨) | — |
| F2-02 | P0 | 합격 | F2-02.xml | 평일 23:05 → `ARMED` 수 23:05·목 23:05, 오늘 머리 "오늘 다음 울림 오후 11시 05분" | — |
| F2-03 | P0 | 합격 | e2.xml, e4.xml | 17:44→17:47 저장 `ALARM_SAVED`+`ARMED(17:47)`, 17:48로 다시 저장 후 즉시 실행 취소 → `ALARM_SAVED`+`ARMED(17:47)` 새 회차, 17:44·17:48 회차 `TRIGGER` 0, 17:47 `TRIGGER(lateMs=35)`. 로그 이름은 `ALARM_EDITED`가 아니라 `ALARM_SAVED` | DI-07 |
| F2-04 | P0 | 합격 | F2-04-off.png | `ALARM_SWITCH(enabled=false)` → 17:32(기기 시각) `TRIGGER` 0 → 켜기 `ALARM_SWITCH(enabled=true)`, 지난 한 번 알람이라 `ARMED` 내일 17:32 | DI-05 |
| F2-05 | P0 | 합격 | — | 17:46 알람 밀기 삭제 `ALARM_DELETED` → 17:46 `TRIGGER` 0 | — |
| F2-08 | P0 | 합격 | F1-02.png | 16:54:13에 열어 휠 오후 4:54, "1일 후 울려요", 기본 반복 평일 | — |
| F2-09 | P0 | 합격 | F2-09.png | 오늘에 다이얼 없음, 시계판 12 위·12·3·6·9, 휠 오후 11→오전 12 전환·되돌리면 오후 11, 분 59→00에서 시 유지, 끌기 스냅(05), 1분 단위 | — |
| F2-10 | P0 | 합격 | F2-10a.png, F2-10b.png | 길게 눌러 선택 → "3개 선택"·전체 선택·삭제, 확인 없이 `ALARM_DELETED` 3, 스낵바 "3개를 삭제했어요·실행 취소". 실행 취소는 새 alarmId로 `ALARM_CREATED`(시각·반복 그대로) | DI-07 |
| F2-11 | P0 | 합격 | F2-11a.png | 밀기 삭제+실행 취소, 연속 2개 밀기 → "2개를 삭제했어요" 실행 취소 1번에 둘 다 복귀, 300px 밀다 놓으면 그대로 | DI-07 |
| F3-01 | P0 | 합격 | F3-01.png, F3-01.mp4 | `TRIGGER(PLANNED,lateMs=33)`, `RING_SCREEN(FULL_SCREEN)`, `FGS_STARTED`, `RING_STARTED`, `AUDIO_STARTED(sound=larmu_wind_chimes)`, `ALARM_UI` +179ms, `ALARM_UI_ENTRY(from=MAIN)`. `FOREGROUND_UI_DISPATCH`는 notif-perm-fix 뒤 MainActivity가 직접 넘기므로 없음(기대 로그 갱신 필요) | DI-01(헤드업이 시각 가림) |
| F3-02 | P0 | 합격 | F3-02a.png, F10-01.png(헤드업, 저장소 금지: 다른 앱 알림) | 홈 화면에서 헤드업 → 탭 → AlarmActivity. 단 17:20 회차는 Larmu 작업이 살아 있어 헤드업 없이 바로 울림 화면(`ALARM_UI_ENTRY(from=MAIN)`), 끈 뒤 홈이 아닌 Larmu 화면이 남음 | DI-01, DI-03 |
| F3-03 | P0 | 합격 | F3-03.xml | `RING_STOPPED(DISMISS)`가 `ACTION(DISMISS,scope=SELF_DEVICES)`보다 51ms 먼저, 최근 앱에 AlarmActivity 없음, 편집 중이던 새 알람 화면으로 복귀. `DISMISSED_HERE` 이벤트는 없음(기대 로그 갱신 필요) | — |
| F3-04 | P0 | 합격 | F3-04a.xml, F3-04b.png | 오늘 머리 "스누즈 후 다시 오후 5시 1분 후", 1분 뒤 `TRIGGER(kind=SNOOZE)`. `SNOOZE_ARMED` 이벤트 이름은 로그에 없음(ACTION의 snoozeUntilMs로 판정) | — |
| F3-05 | P0 | 합격 | F3-05.png, F3-05-hist.png | `RING_STARTED`→`RING_TIMEOUT` 600.04초, `RING_STOPPED(reason=TIMEOUT)`, 기록 "자동 종료 · 10분 동안 응답 없음" | DI-04(종료 뒤 준비 상태 시트가 열려 있었음, 원인 미확인) |
| F3-06 | P0 | 합격 | F3-06.png/xml | 뒤로 키·왼쪽 가장자리 제스처 뒤 화면 유지, "끄거나 미루세요." 안내, `RING_STOPPED` 없음 | — |
| F3-11 | P0 | 실패 | pwr/a-ringing.png, pwr/b-after-power.png, pwr/*-vibrator-full.txt, pwr/systemui-headsup-larmu.txt | 사용자 관찰(17:07:29 전원 버튼) + 18:02 재현: 소리+진동 울림 중 전원 버튼 → 진동 `cancelled_by_screen_off`(usage ALARM, uid 10255, 17:02:36~17:07:29.920 / 18:02:00~18:02:07.850, 전원 버튼 18:02:07.309, `mLastSleepReason=power_button`). 소리(MediaPlayer USAGE_ALARM `state:started`)는 계속, 엔진은 모름(`RING_STOPPED` 없음, 진동 재시작 없음). 약 3초 뒤 화면이 다시 켜져 잠금 위 울림 화면 | DI-09, DI-01 |
| F3-16 | P0 | 합격 | F3-01.png, F3-04b.xml | 이름 작게·시각·날짜·둥근 끄기·`5분 뒤 다시` −/+, 첫 울림엔 남은 횟수 없음 | DI-01, DI-02(알림 버튼 문구 해제/5분 스누즈) |
| F3-17 | P0 | 합격 | F3-17-max.png, F3-17-none.png | 단계 1·2·3·4·5·10·15·20·25·30, `ACTION(SNOOZE, snoozeUntilMs=누른 시각+60.0초)`, 재울림 `TRIGGER(SNOOZE)` 17:00:00.655, 다음 울림 기본 5분으로 복귀 + "2번 남음"→"1번 남음"→"더 미룰 수 없어요" | — |
| F4-01 | P0 | 합격 | F4-01-recents.png | 최근 앱 스와이프 뒤 재실행 `RECONCILE(FOREGROUND)`, 기준 회차 657a3994 `TRIGGER`·`RING_STARTED` 각 1(원래 것만). 이 스와이프에서는 프로세스가 남아 있었음 | — |
| F4-02 | P0 | 합격 | — | 61b03797 해제 직후 `cmd alarm set-time`으로 5분 되돌림 → `RECONCILE(TIME_SET)`, 기기 시각이 다시 17:29·17:30을 지나도 `TRIGGER` 1(원래 것)뿐. 자동 시간 복원 뒤 시계 차 0초 | — |
| F5-01 | P0 | 합격 | F5-01.mp4 | 탭마다 머리 제목 = 선택 탭, 전환 가시 이동 433~466ms(스펙 621ms는 스프링 꼬리 포함) | — |
| F5-02 | P0 | 합격(설정 경로) | b1.xml, b2.xml | 오늘→설정→오픈소스 라이선스에서 뒤로 키 1번씩: 설정 → 오늘(탭 바·선택 탭 오늘). 그룹 경로(함께→그룹→편집)는 로그인 뒤 U2 | — |
| F5-03 | P0 | 합격 | F5-03a.xml, F5-03b.xml | 함께·기록 루트에서 뒤로 → 오늘, 선택 탭도 오늘 | — |
| F5-04 | P0 | 합격 | F5-04.xml | 오늘 루트 뒤로 → 런처(topResumed=LauncherActivity), 다시 열면 오늘·탭 바 | — |
| F5-05 | P0 | 부분 | F5-05-peek.png, F5-05-peek2.png | 주입 제스처(`input motionevent`) 확정: 라이선스→설정→오늘→런처, 결과는 키와 같음. 끄는 도중 화면 축소·모서리·이전 화면 비침은 안 보이고 시스템 뒤로 화살표만(이 기기 `enable_back_animation=0`). 손가락 제스처 확인 필요(U1) | — |
| F5-06 | P0 | 합격 | F5-06a.xml | 라이선스에서 제스처 취소 → 화면 그대로 | — |
| F5-07 | P0 | 합격(키) | b3.xml | 깊이 2(설정→오픈소스 라이선스)에서 `keyevent 4 4 4` → 런처, 다시 열면 오늘·탭 바, 크래시 0. 제스처 2연속은 아래 F5-05에서 | — |
| F5-08 | P0 | 합격(언어 시트) | F5-08a.xml | 언어 시트에서 뒤로 → 시트만 닫힘, 설정 그대로. 편집기 "변경 사항을 버릴까요?" 대화상자 확인(닫기 버튼) | — |
| F5-10 | P0 | 합격 | F5-10a.xml, F5-10b.xml | 기록 탭에서 홈→복귀, 홈→`am kill`→복귀 둘 다 기록 화면·기록 탭 선택·탭 바 있음 | — |
| F10-01 | P0 | 합격 | F10-01.png | 최근 앱에서 지워 프로세스 없음 → `TRIGGER(lateMs=158)`, `RING_STARTED` | — |
| F10-02 | P0 | 합격 | F10-02.png | 홈에서 `am kill` 뒤 pid 없음 → `TRIGGER(lateMs=135)`, `AUDIO_STARTED` | — |
| F10-03 | P0 | 제한 | F10-03.png | 17:26:10 force-stop → 17:29 정시 `TRIGGER` 0. 17:29:41 재실행 → `RECONCILE(FOREGROUND·LOCKED_BOOT_COMPLETED·BOOT_COMPLETED)`, `ARMED(kind=LATE)`, `TRIGGER(kind=LATE,lateMs=46552)` 지연 울림 1회(10분 창 안이라 PRD 6.3.9대로) | — |
| F10-05 | P1 | 합격 | — | 같은 APK `install -r` → `RECONCILE(MY_PACKAGE_REPLACED)`, 내일 17:32 예약 유지 | — |
| F10-06 | P0 | 실패 | F10-06b.png, F10-06d.png, DI-06-editor-stale-zone.png | LA로 바꾸면 `RECONCILE(TIMEZONE_CHANGED)`, `ARMED` atMs 불변(합격 부분). 그러나 앱 복귀(홈→다시 열기) 뒤에도 오늘이 서울 시각 "오후 5시 32분"·시간대 줄 없음, 프로세스를 다시 띄워야 "오전 12시 32분 · 서울 기준". 서울로 되돌린 뒤에도 같은 프로세스의 새 알람 기본 시각이 LA 시각(오전 12:39) | DI-06 |
| F11-01 | P0 | 합격 | F11-01b.png, F11-01-edit.png | English에서 세 탭·편집기 한국어 문구 0(알람 이름 "알람"은 사용자 데이터), 되돌린 뒤 같은 회차 8add45e9·같은 atMs. `ARMED`는 화면 재생성의 `RECONCILE(FOREGROUND)` 재등록뿐(수정·새 회차 없음). 검은 깜빡임(알려진 문제)은 따로 보지 않음 | — |
| F11-03 | P0 | 합격(이슈 1) | F11-03-today.png, F11-03-edit*.png, F11-03-ring.png | 200%에서 오늘·편집기 잘림·겹침 없음, 시험 울림 화면 `끄기` 스크롤 없이 닿음 | DI-08, DI-01 |

### 1.3 판정 — WayDroid (진행 중)

| ID | P | WayDroid | 캡처(`~/device-runs/20261202-waydroid/`) | 로그 발췌 | 이슈 |
|---|---|---|---|---|---|
| F1-01 | P0 | 합격 | F1-01.png, F1-01.mp4 | TotalTime=176ms, 어두운 스플래시 → 하늘(17:05 황혼), 흰 프레임 없음 | — |
| F1-07 | P0 | 합격 | F1-01.mp4 | `Larmu.`+한 줄+세 동작 | — |

WayDroid는 알림 권한을 묻지 않은 채 첫 화면에서 멈춰 두었다(F6-11: 알람 없이 로그인한 뒤 프롬프트를 보기 위해).

### 1.4 미실행·대기 (사용자 필요)

- U1(S24+ 옆): F6-01~04(계정 선택), F8-05·06(로그인 뒤), F2-12·F3-10~13·F3-18(소리·진동·잠금 체감), F4-03·04(재부팅, 재연결), F5-05 미리보기 축소(손가락 제스처).
- U2(PC 웹·WayDroid 계정 B): F6-05·06·09·12·13, F7 전체, F3-19·20, F8-01·07, F9.
- P1 생략: F3-07·08·09·14·15, F10-04(릴리스라 `run-as` 불가), F10-07, F11-02·04, F2-06·07·13.

### 1.5 이슈

| ID | 흐름·기기 | 재현 | 기대 / 실제 | 증거 |
|---|---|---|---|---|
| DI-01 | F3-01·02·16, S24+ | ① 앱을 앞에 두거나 홈 화면에서 정시를 맞는다 ② 울림 화면이 뜬다 | 울림 화면이 보이는 동안은 헤드업 없이 알림 창에만 / 울림 화면(`ALARM_UI` 18:02:00.316)과 같은 순간 SystemUI가 헤드업을 띄워(`HeadsUpManager … pinned: PinnedBySystem`, `HEADS_UP_APPEAR` 18:02:00.539) 위쪽에 계속 남고 이름·큰 시각을 가린다(시험 울림·글자 200%도 같음). 헤드업은 전원 버튼(화면 꺼짐) 때 `CentralSurfacesImpl (keysToRemove) => remove entry`(18:02:07.669, 사용자 관찰 회차 17:07:29.719)로 내려가고, 알림 레코드(id 1001, ONGOING·FOREGROUND_SERVICE, 중요도 4, 전체 화면 인텐트 있음)는 전·후·깨운 뒤 모두 남아 있다 — 사용자가 본 ‘알림 사라짐’은 헤드업 해제 | F3-01.png, F3-01b.png, F3-02a.png, F11-03-ring.png, pwr/a-ringing.png, pwr/*-notification.txt, pwr/systemui-headsup-larmu.txt |
| DI-02 | F3-16, S24+ | 울림 중 알림을 본다 | 화면과 같은 말 / 알림 버튼은 “해제”·“5분 스누즈”, 화면은 “끄기”·“N분 뒤 다시”. 시험 울림 화면엔 스누즈가 없는데 알림엔 “5분 스누즈”가 있다 | F3-01.png, F11-03-ring.png |
| DI-03 | F3-02·03, S24+ | ① Larmu를 열었다가 홈으로 ② 정시에 헤드업 없이 울림 화면이 바로 뜸(`ALARM_UI_ENTRY(from=MAIN)`) ③ 끄기 | 원래 있던 홈으로 / Larmu 오늘 화면이 남음(작업이 살아 있을 때만, 작업이 없으면 헤드업→끄기 뒤 홈으로 정상) | F3-02a.png, dumpsys topResumedActivity |
| DI-04 | F3-05, S24+ | ① 한 번 알람을 1분 스누즈 3회로 소진 ② 10분 자동 종료 | 원래 화면 / 종료 뒤 오늘 위에 “울림 준비 상태” 시트가 열려 있었다. 그 사이(17:01:13) 오늘 화면 빈 곳을 4번 누른 적이 있어 원인 미확인, 재현 시도 필요 | F3-05.png |
| DI-05 | F2-04, S24+ | ① 한 번 알람이 울리고 끄기(또는 자동 종료) ② 오늘 목록 | 지난 한 번 알람은 꺼짐으로 보임 / 스위치가 켜진 채인데 OS 예약은 없고 머리는 “켜진 알람 없음”. worklog.md “지난 한 번 알람을 켜면 오늘(지났으면 내일)로 옮긴다”는 켤 수 있어야 의미가 있다 | today3.png, F2-04-off.png, `dumpsys alarm`(예약 1건) |
| DI-06 | F10-06, S24+ | ① 앱을 띄운 채(또는 백그라운드) 기기 시간대를 LA로 ② 홈→앱 다시 열기 ③ 서울로 되돌린 뒤 새 알람 | 현지 표시가 바뀜 / 오늘 머리·카드가 계속 서울 시각(“오후 5시 32분”, 시간대 줄 없음), 프로세스를 다시 띄워야 “오전 12시 32분 · 서울 기준”. 서울로 되돌린 뒤에도 그 프로세스의 새 알람 기본 시각이 LA 시각(오전 12:39). 예약(atMs)은 맞음 | F10-06b.png, F10-06d.png, DI-06-editor-stale-zone.png |
| DI-07 | F2-03·10·11, S24+ | ① 알람 저장·삭제 ② 스낵바 `실행 취소`를 3~4초 뒤 누름 | 실행 취소 / 스낵바가 약 4초 만에 사라지고, 같은 자리를 누른 탭이 아래 카드의 켜기 스위치를 눌러 23:05 평일 알람이 꺼졌다(`ALARM_SWITCH(enabled=false)`) | e2.xml, 로그 17:42:56 |
| DI-08 | F11-03, S24+ | 글자 크기 200% → 새 알람 → 울림 방식 | 단어를 끊지 않음(worklog.md dial ⑪) / “소리+진동”이 “소리+진 / 동”으로 줄바꿈 | F11-03-edit2.png |
| DI-09 | F3-11, S24+(A17) | ① 소리+진동 알람이 울리는 중 ② 전원 버튼 1번 | 해제·스누즈 전까지 소리·진동 계속(D1) / 시스템이 진동을 `cancelled_by_screen_off`로 끊고 소리만 계속. 앱은 진동을 다시 걸지 않고 엔진 기록에 흔적이 없다. 진동은 `VibrationAttributes.USAGE_ALARM`으로 요청한다(`AlarmRingingService.startVibration`) — ‘USAGE_ALARM이 아니어서’ 가설은 아님. 이전 설치에서도 같은 끊김 기록(02:56, uid 10151). 화면은 약 3초 뒤 다시 켜져 잠금 위 울림 화면 | pwr/*-vibrator-full.txt(Recent vibrations ALARM), pwr/*-audio.txt, engine.log |

점검표 기대 로그 갱신 필요(실패 아님): `FOREGROUND_UI_DISPATCH`(notif-perm-fix 뒤 MainActivity가 직접 넘김, `ALARM_UI_ENTRY(from=MAIN)`), `DISMISSED_HERE`, `SNOOZE_ARMED`(대신 `ACTION`의 `snoozeUntilMs`), `ALARM_EDITED`(대신 `ALARM_SAVED`)는 0.2.1에서 나오지 않는다. 해제는 `RING_STOPPED`가 `ACTION`보다 약 50ms 먼저 찍힌다.
