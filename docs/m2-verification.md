# M2 검증 기록 — Android 알람 엔진 (2026-10-16)

범위: PRD 개정5 §10 M2(§6.3 1~10·§6.4 오프라인 행동·§9.1/9.2, M0에서 이동한 Direct Boot·PIN 잠금 FSI·API29~35). 계획·진행은 [m2-plan.md](m2-plan.md),
결정/문서와 다른 점은 [worklog.md](worklog.md) "M2" 절. 로컬 LXC(amd64, JDK17)·redroid 15(10.0.11.3:5555)·공식 에뮬레이터 컨테이너(10.0.11.3:5557)에서만 실행했다.
커밋/push, oracle-test3 접속 없음.
**에뮬레이터·redroid 결과는 실기기 결과가 아니다. 예약 성공·FGS 시작·진동 요청·`MediaPlayer` 시작·`AUDIO_STARTED`는 실제 소리/진동 출력 증거가 아니다.**
에뮬레이터는 `-no-audio`·진동기 없음, redroid는 `hasVibrator=false`이며 둘 다 출력 장치를 확인할 수 없다.

## 1. 검증 명령 (순차, `--rerun-tasks`, 2026-10-15 18:02~18:06 UTC)

| 명령 | 결과 |
|---|---|
| `./gradlew :shared:jvmTest :shared:testDebugUnitTest :server:test` | 성공. shared JVM 21·Android unit 20·server 7, 실패/skip 0 |
| `./gradlew :shared:storage:jvmTest` | 성공. 12(마이그레이션 2·LocalLedger 10) |
| `./gradlew :androidApp:testDebugUnitTest` | 성공. 36(EngineCore 17·Robolectric 11·Manifest 5·RingingPolicy 3) |
| `./gradlew :androidApp:assembleDebug` | 성공. `checkDebugApkBoundary`: shared domain 있음·conformance 없음. APK `034fdcd0…` |
| `pnpm -C web build` | 성공(웹 변경 없음) |
| `docker compose --env-file deploy/.env.example -f deploy/compose.yaml config --quiet` | 성공 |
| `docker build -f deploy/server.Dockerfile -t lets-alarm-server:local .` | 성공 108s, linux/amd64 `sha256:563e2841…`. `/app/lib` 51 jar에 sqldelight/sqlite/storage/conformance/androidx/WorkManager/Robolectric 없음 |
| 보조: `:shared:assembleDebugAndroidTest`, `:androidApp:assembleDebugAndroidTest`, `-PspikeSchedulePermission=true :androidApp:assembleScheduleExactDebug` | 성공(단말 계측·권한 회수 시험용 APK) |

변조 시험(원복 후 `cmp` 동일 확인): `LATE_RING` 즉시 트리거 종류를 PLANNED로, 삭제 전 DE 취소 표식 제거, DE 울림의 snoozeAllowed를 RingStarted 이전 상태로 —
`bootRecovery…`, `explicitCancel…`, `directBootSnooze…` 세 테스트만 정확히 실패했다.

## 2. 새/바뀐 테스트

| 위치 | 테스트 | 내용 |
|---|---|---|
| shared commonTest | `CompactTest` 4 | DE 사본 시드가 원본과 같은 status/nextRing/ring deadline/스누즈 판정·후속 이벤트 결과(11 이력×11 시점×후속 5종), pinned=전체 대사와 동일, pinned는 생성/OUT_OF_PLAN 취소 없음 |
| shared fixture | `reconcile.json` +2 시나리오(`pinned`) | 규칙 없는 DE 사본: 스누즈 재예약·지연 울림·누락·만료·재부팅 중 울림 재개/timeout·명시 취소 유지 |
| storage | `LedgerMigrationTest` +1, `LocalLedgerTest` +2 | v2→v3 행 보존·신규 스키마 동등, 기기 설정/OS 예약 기록/reconcile 입력 축소/네임스페이스 purge, 수신 OFF release→재참여 같은 ID |
| androidApp JVM | `EngineCoreTest` 17 | 실제 shared+SQLDelight(JDBC)+가짜 OS 포트: 무장·보충·STALE·해제 journal+outbox 선기록·시계 역행 재울림 0·스누즈 3회 상한·10분 timeout·부팅 지연/누락/만료·울림 재개·Direct Boot 울림/해제/스누즈/timeout 병합·멱등 재병합·충돌 후 DE 취소 표식·정확 권한 없음·시간대 변경·편집·동시 알람·그룹 참여/동의 경계·수신 스위치 |
| androidApp Robolectric 4.16.1 | `AndroidAdaptersTest` 11 | setAlarmClock+immutable 회차별 PI 교체/해제, 정확 권한 없음 fallback, DE 파일 위치·손상 복구, 링잉 포트(FGS/제한 알림), 서비스 FGS 타입(API35 0x400/0x402, API29 0)·진동 반복·wake lock·정리, 포커스 요청 USAGE_ALARM, 중지된 요청도 startForeground 이행, WorkManager 고유 15분 1건, LOCKED_BOOT DE 예약만, 매니페스트 수신 |
| androidApp | `ManifestContractTest` 4 | AlarmActivity 독립 task·잠금 위·Recents 제외, 엔진 컴포넌트 directBootAware·비공개, FGS 타입, 권한(배터리 면제 요청 등 금지), WorkManager 초기화 제거 |
| 단말 계측 | `:shared` commonTest 20, `EngineDeviceTest` 2 | 아래 모든 기기에서 실행 |

## 3. redroid 15 (API35, x86_64, 잠금화면 없음, Play Protect 있음) — `evidence/m2-redroid-2026-10-16/`

APK `1bb1e20b…`(insets·DE 스누즈 수정 전, 해당 경로 영향 없음). 최종 APK `034fdcd0…`로 setup·계측·진동·소리 UI를 다시 실행해 모두 통과(`…-final/`).
각 실행 뒤 시간대 Asia/Seoul·auto_time_zone=1·deviceidle 비활성·Awake·우리 패키지 0으로 복원(`restore.json` diff 없음). 시스템 시계는 바꾸지 않았다.

| 케이스 | 판정 | 핵심 관측 |
|---|---|---|
| setup / 계측 | 통과 | tzdata 2024a. shared 20·엔진 2 통과 |
| 진동 백그라운드(매일) | 통과 | 2회차 ALARM_CLOCK 무장, 트리거 3ms·LATE_RING 판정, FGS 0x400, 다음 2회차 보충(OS 알람 2개 유지), 해제→진동·wake lock 해제, outbox 1 |
| 소리 + 앱 활성 | 통과 | 0x402, 포커스 1회 획득, 시스템 알람 소리 MediaPlayer 시작, 내부 화면 전환, UI 해제 탭→오디오·포커스·wake lock 해제, 화면 종료 |
| 화면 OFF FSI | 통과 | FSI로 AlarmActivity·화면 켜짐, UI 해제 |
| 같은 분 2개 | 통과 | 각 1회, 서비스 1개 active=2, 하나 해제 시 나머지 유지. 이 케이스에서 소리 알람 포커스가 3초 재시도 후 거부 → 포커스 없이 재생(기록) |
| 스누즈 재울림 | 통과 | UI 스누즈 → SNOOZE_ARMED·ALARM_CLOCK·snoozeUntil 정확, 5분 뒤 새 cycle 울림(계획 대비 302s), 해제 정리 |
| 시간대 변경 | 통과 | LA 전환 시 같은 회차 ID·같은 UTC, 복원 |
| MY_PACKAGE_REPLACED | 통과 | 재설치 후 대사, OS 알람 2개 유지(중복 없음) |
| 알림 권한 거부 | 통과 | 준비 상태 notifications=false, FGS는 시작 |
| Doze deep IDLE | 통과 | IDLE 유지 상태에서 3ms 울림 |
| force-stop | 통과(예상된 제한) | 우리 OS 알람 제거·미울림, 재실행 시 즉시 LATE 트리거로 1회 지연 울림(51s) |
| 울림 중 프로세스 종료(`am stop-app`) | 통과 | 재실행 대사가 RESUME 트리거 → 같은 cycle·같은 deadline으로 재개 |
| 정확 권한 거부(SCHEDULE_EXACT_ALARM 변형) | 통과 | ALLOW_WHILE_IDLE 기록, 32s 지연 발화·FGS 없이 제한 알림(`alarm_limited_v1`), 재허용 시 ALARM_CLOCK 재등록 |
| 10분 timeout | 통과 | 600,064ms 후 RingTimedOut 적용·정리, 재울림 0, outbox 증가 0(미응답은 사용자 해제 아님) |

## 4. 공식 에뮬레이터 (google_apis x86_64, 중첩 KVM, 4GiB/2CPU, PIN 1234) — `evidence/m2-emulator-api*-2026-10-16*/`

APK `e531a1e8…`(최종 소스와 동일 내용, API35 run1만 `56a8f66e…`=DE 스누즈 수정 전). 컨테이너당 재부팅 1회. 각 API 뒤 컨테이너·시스템 이미지 삭제(api35 이미지는 유지).

| API (tzdata) | 계측(20+2) | 진동 백그라운드 | 소리+UI | PIN 잠금+화면 OFF FSI | Direct Boot(재부팅→첫 해제 전 울림→UI 행동→해제 후 병합) | 시계 |
|---|---|---|---|---|---|---|
| 35 (2024a) | ✅ | ✅ 0x400 | ✅ 0x402 | ✅(run1) | ✅ 스누즈(run2) · 해제(run1, 검토 판정) | ✅ 역행 재울림 0·전진 지연 1회(run2) |
| 34 (2023a) | ✅ | ✅ 0x400 | ✅ 0x402 | ✅ | ✅ 해제 | — |
| 33 (2023a) | ✅ | ✅ 0 | ✅ 0x2 | ✅ | ✅ 스누즈 | — |
| 32 (2021a) | ✅ | ✅ 0 | ✅ 0x2 | ✅ | ✅ 해제 | — |
| 31 (2021a) | ✅ | ✅ 0 | ✅ 0x2 | ✅(울림 중 keyguard 확인) | ✅ 스누즈 | — |
| 29 (2019b) | ✅ | ✅(검토 판정) 0 | ✅ 0x2 | ✅(울림 중 keyguard 확인) | ✅ 해제 | — |

Direct Boot 통과 조건(케이스마다 15개 검사): 재부팅 후 `RUNNING_LOCKED`, LOCKED_BOOT_COMPLETED에서 **DE만으로** 대사(CE 대사 0), 같은 UTC로 재무장,
첫 해제 전 발화(DE 트리거), FGS 타입, 잠금화면 위 AlarmActivity(일반 이름 "Alarm"만), UI 탭 해제/스누즈가 DE journal에 기록, 정리, PIN 해제 후
DE journal 2건 CE 병합·DE journal 0·outbox 정확히 +1, 해제 후 중복 울림 0, 원장 상태가 행동과 일치. 재부팅 18~41s, 첫 해제 전 발화 지연 3~54ms.
M0에서 미검증이던 **API29 잠금/Direct Boot와 API33 해제 후 대사가 이번에 통과**했다.

공통 fixture를 단말 ART·단말 tzdb(2019b~2024a)에서 실행: 6개 API×`:shared` commonTest 20개(conformance 포함) 모두 통과(NFR-012).

### 스크립트 판정과 검토 판정이 다른 항목(근거는 원본 이벤트/덤프)

| 실행 | 스크립트 | 검토 | 이유 |
|---|---|---|---|
| API35 run1 시계 변경 | FAIL | 통과 | 시계를 뒤로 돌리면 이전 행의 wallMs가 새 시각보다 커서 "재무장/재울림"으로 셌다. 로그 순서로 보면 역행 후 대사가 내일·모레만 무장하고 해당 회차 TRIGGER/RING 0. run2(로그 순서 커서로 수정)에서 통과 |
| API35 run1 Direct Boot 해제 | FAIL(5개 검사) | 통과 | 앞 케이스가 시계를 5분 앞당긴 뒤의 wallMs 하한 때문에 부팅 직후 행이 걸러졌다. 로그 순서로 LOCKED_BOOT DE 대사·같은 UTC 무장·49ms 발화·0x400·잠금 위 UI·DE 해제·병합 2건 확인. 이때 스크린샷에서 아래 버그 1 발견 |
| API35 run2 잠금 FSI | FAIL(화면 asleep 3초 내 미확인) | 하네스 | 나머지 FSI 검사 통과, 같은 기능은 run1에서 통과. SLEEP 반영 지연(중첩 KVM) → 폴링으로 수정 |
| API29 진동 | FAIL(OS 알람 2개 검사) | 통과 | API29 `dumpsys alarm` 형식(`when`)과 WorkManager의 10년 뒤 강제종료 감지 알람(API<30) 때문에 개수를 잘못 셌다. 원본 덤프: 엔진 트리거 알람 정확히 2개(오늘 울린 뒤 내일·모레). 파서 수정 |
| API31/29 잠금 FSI 이름 | `screen-off-fsi`(PIN 미표기) | 통과 | 울림 전 keyguard 플래그 표기가 늦거나 형식이 다름. 울림 중 창 덤프 `occluded=true`·`isKeyguardShowing=true`(31), ALARM_UI `locked=true`로 PIN 잠금 위 표시 확인 |

### 시험 중 찾아 고친 결함

1. **Direct Boot 울림 화면의 스누즈 비활성**: DE 경로가 RingStarted 이전 상태로 snoozeAllowed를 계산. RingStarted 적용 후 상태로 판정하도록 수정 + 단위 테스트 추가(변조 시험으로 검출 확인), API35/33/31에서 잠금 해제 전 UI 스누즈 통과.
2. **targetSdk 35 edge-to-edge**: 울림 화면이 상태바·heads-up 아래로 그려짐 → `safeDrawingPadding` + 중앙 정렬(최종 APK 스크린샷 확인).
3. 프로브: 케이스 경계(1초 여유가 앞 케이스 정리 행을 잡음), 시계 변경 시 wallMs 필터, uiautomator가 첫 해제 전 덤프 불가(같은 화면의 이전 좌표 재사용, 결과에 명시), API29 덤프 형식.
4. redroid의 Play Protect가 targetSdk 29 계측 APK 설치를 막음 → `:shared` `testOptions.targetSdk=35`.

## 5. PRD 요구별 상태

| 요구 | 상태 |
|---|---|
| §6.3.1~3 계획→예약, 다음 2회차+스누즈, setAlarmClock·부정확 대안·회차별 immutable PI | 통과(단위·Robolectric·redroid·에뮬레이터 6 API) |
| §6.3.4 단일 FGS·API별 타입·포커스 재시도·진동 반복·10분·정리·무음 루프 없음 | 통과(타입/정리/타이밍: redroid·에뮬레이터). **실제 소리/진동 출력 미검증** |
| §6.3.5 AlarmActivity·FSI·앱 활성 내부 전환 | 통과(redroid·에뮬레이터 PIN 잠금 6 API). FSI 설정 토글(API34+ `canUseFullScreenIntent`) 실기기 미검증 |
| §6.3.6 자가치유(앱 foreground·BOOT·USER_UNLOCKED·MY_PACKAGE_REPLACED·TIME_SET·TIMEZONE_CHANGED·권한 변경·주기 작업) | 통과(TIME_SET은 에뮬레이터 API35만, redroid는 시계 공유로 미실행) |
| §6.3.7 Direct Boot DE 예약만·첫 해제 전 울림·해제 후 병합 | 통과(에뮬레이터 API29/31/32/33/34/35). 실기기 미검증 |
| §6.3.9 10분 지연·60분 만료·역행 재울림 0·같은 부팅 monotonic 스누즈 | 통과(단위·fixture·redroid force-stop·에뮬레이터 시계). monotonic 스누즈는 리뷰 반영으로 구현·에뮬레이터 API35 통과(8절) |
| §6.3.10 강제종료 | 통과(예상된 제한: 미울림→재실행 대사·지연 울림) |
| §6.4 오프라인 행동(journal+outbox 원자 기록 후 정지) | 통과. 서버 전송은 M3(seam만) |
| FR-010/011/025 수신 경계 | 단위 통과(로컬 동의·pending revoke·epoch). FCM 경로 M3 |
| FR-002 준비 상태·1분 시험 알람 | 최소 구현(정확/알림/채널/FSI/음량/DND/배터리 표시, 시험 알람). 본격 UI M4 |
| NFR-012 공통 fixture | 통과(JVM·Android unit·server + 단말 ART 6 API) |

## 6. 미검증 (M2 완료로 선언하지 않음)

- **실제 소리·진동 출력**(에뮬레이터 `-no-audio`·진동기 없음, redroid 출력 확인 불가), 음량 0·DND·채널 차단 시 실제 들림.
- **실기기·OEM**(Pixel/Samsung/Xiaomi/OPPO/OnePlus 절전·자동시작·최근앱 스와이프·LMK), 장시간(2주·1만 회), 실기기 정시 KPI(5초).
- FSI 권한 설정 토글(API34+)과 진단 일치, 알림 그늘의 액션 버튼 탭(엔진 경로는 수신기 단위 테스트·UI 버튼으로만 확인).
- START_STICKY 시스템 재시작 경로(`am stop-app`은 재시작하지 않아 앱 재실행 대사로만 확인), Doze 중 부정확 대안 지연 폭.
- (리뷰 반영으로 같은 부팅 중 스누즈 monotonic 보정 구현·검증 — 8절.) 통화 중 오디오 보류는 단위/Robolectric만(기기에서 통화 상태 재현 안 함).
- TIME_SET은 에뮬레이터 API35에서만(redroid 호스트 시계 공유).
- 에뮬레이터 발화 지연(최대 수십 초, 계측 실행 중)은 중첩 KVM 부하 수치이며 KPI 근거가 아니다.

## 7. 자원·정리

- redroid: 2026-10-15 16:20Z 중지(`docker stop -t 30`) → 18:01Z 재시작. 재시작 후 Asia/Seoul·auto_time_zone=1·deviceidle deep/light 비활성·Awake·우리 패키지/알람 0 확인. 최종 확인 실행 뒤에도 복원 diff 없음.
- VM 10.0.11.3: 가드 로그 1분 표본 기준 MemAvailable 최저 약 2.2GiB(하한 1.5GiB, 발동 0), 디스크 여유 최저 11.8GB(API33 이미지 압축 해제 중, 하한 10GB). API34/33/32/31/29 이미지는 받아 쓰고 삭제, `letsalarm-emu:api35-google_apis-r09`만 유지. 시험 컨테이너 0개. 다른 컨테이너/이미지 무변경, prune·sudo 없음.
- 증거: `docs/spikes/evidence/m2-*`(results.json·events.jsonl·commands.jsonl·덤프·스크린샷·runner/guard 로그). 프로브 `docs/spikes/scripts/m2_probe.py`, 실행기 `m2_emulator_run.sh`.

## 8. 리뷰(Gemini) 반영 — 2026-10-16

원칙: 각 항목을 먼저 실패하는 테스트로 재현한 뒤 수정했다. 수정 전 실행에서 새 테스트 9개가 실패(아래 "재현"), 수정 후 전부 통과.
수정 중 1건을 더 찾았다(늦게 병합된 DE 해제가 같은 대사의 OS 재무장보다 늦어 다음 대사까지 무장이 남음 → 병합 후 해당 알람 재판정).

| # | 지적 | 재현(수정 전) | 수정 | 검증 |
|---|---|---|---|---|
| 1 | 수신 OFF 시 SNOOZE_ARMED까지 DELETE → 재활성 시 부활·스누즈 상한 우회 | **지적한 경로 그대로는 재현 안 됨**: release는 Reconciler가 CANCEL(OUT_OF_PLAN)을 낸 행에만 쓰이고 CANCEL은 SCHEDULED 상태에서만 나온다. 스누즈 중 행은 REGISTER_SNOOZE라 삭제되지 않았고, member_state가 별도 테이블이라 횟수도 남는다. 대신 관련 결함 2건이 재현됨: ① member_state가 있는 미시작 행 삭제(`reviewReceiveOffKeepsAnOccurrenceThatHasMemberStateAsATombstone` 실패), ② 로컬 OFF 뒤에도 현재 스누즈가 계속 무장되어 재울림(`reviewReceiveOffWhileSnoozed…` 실패, PRD 6.4 끝 단락 위반) | SQL은 `desired_state='ARMED' AND NOT EXISTS member_state`만 삭제, 그 외 tombstone. 수신 OFF(본인 로컬 opt-out)는 DE 취소 표식을 먼저 쓰고 진행 중 울림/스누즈를 `LOCAL_OPT_OUT` tombstone으로 닫음(해제 위장 없음, member 상태 보존) | 단위: OFF→ON 후 스누즈 횟수 1 유지·재울림 0·내일/모레만 재무장, storage 테스트 추가. **redroid**: 울림→스누즈→OFF(진행 중 1건 닫힘, OS 알람 0)→ON(2개만)→snoozeUntil+40s까지 재울림 0 |
| 2 | 원장에 없는 DE journal 항목 영구 삭제 → 잠금 해제 전 행동 유실 | `reviewDirectBootJournal…KeptAndMergedLater` 실패(첫 대사에서 바로 삭제) | 병합된 키만 제거, 미병합은 보존·재시도. 보존 한도=회차 만료(60분)+오프라인 기록 창(30일) 초과 시 `DE_JOURNAL_EXPIRED` 기록 후 제거 | 단위: 다음 날 원장에 회차가 생긴 뒤 해제가 병합(outbox 1, 무장 해제), 31일 지난 항목은 기록 후 제거 |
| 3 | 같은 부팅 스누즈 monotonic(§6.3.9) | 시계 −30분/+20분 단위 테스트 3개 실패(UTC로 07:06 무장, +20분은 MISSED) | shared `MonotonicSnooze`·`Reconciler(…, snoozeClock)`(+fixture 시나리오 5 run), 엔진이 본인 스누즈 때 elapsedRealtime·BOOT_COUNT 기록, 같은 부팅이면 TIME_SET 때 OS 예약 재계산, 재부팅·2초 미만 차이는 UTC | 단위 4(뒤로/앞으로/재부팅 UTC/DE). **에뮬레이터 API35**: 스누즈 후 시계 −3분 → now+잔여로 재무장(오차 0.2s), 실제 299.9s 뒤 재울림 / +20분 → MISSED 아님, 299.6s 뒤 재울림. 첫 redroid 실행에서 벽시계·monotonic 읽기 지터 32ms로 UTC와 달라 기존 계측 테스트 1개·프로브 검사 2개 실패 → 같은 순간에 읽고 2초 허용 오차 추가 후 통과 |
| 4 | null-intent 재시작을 stopSelf 하면서 STICKY 반환 | Robolectric `reviewNullIntentRestart…NotSticky` 실패(1=STICKY) | 복원할 것이 없으면 대사만 요청하고 `START_NOT_STICKY`; 울림이 활성일 때만 STICKY(상태는 원장에 있어 재시작 시 RESUME으로 복원) | Robolectric 통과 |
| 5 | startForegroundService 후 startForeground 실패/미호출 | Robolectric 실패 + **redroid API35에서 실제 크래시 재현**(수정 전 sched APK `191191aa…`, 정확 권한 거부·앱 foreground·FGS 직접 시작 → `ForegroundServiceDidNotStartInTimeException`, `evidence/m2-review-fgs-crash-redroid/`) | 정책 타입이 없어도 평소 타입으로 `startForeground`를 항상 호출(알림 생성 실패 시 최소 알림). AOSP `ActiveServices.setServiceForegroundInnerLocked`(android-10/12/13/14/15 태그 원문 확인 = API29·31·33·34·35)는 `fgRequired`를 배경 시작 제한·타입 권한 검사 **전에** 해제하므로 그 예외 뒤 stopSelf는 안전, 미호출 뒤 stop은 `bringDownServiceLocked`가 크래시시킴. API29~30은 배경 제한 없음, 31~33은 `ForegroundServiceStartNotAllowedException`, 34~35는 systemExempted `SecurityException`이 예상 경로 | Robolectric(예외 주입) 통과. **redroid API35·에뮬레이터 API35**: `FGS_START_REJECTED`(0x400, SecurityException) 기록, 크래시 0, 프로세스 생존 |
| 6 | 통화 중 포커스 없는 강제 재생 | Robolectric `reviewDuringACall…` 실패(통화 중 포커스 요청) | `AudioPolicy`(통화 중 WAIT, 그 외 포커스 재시도 후 무포커스 재생), 통화 종료 후 시작·재생 중 통화 시 일시정지/재개 | 정책 단위 테스트 + Robolectric(통화 중 진동만·포커스 요청 0 → 통화 종료 후 포커스 요청). 기기 통화 재현은 안 함 |
| 7 | 볼륨 키 스누즈/해제 | — | M4 이연(m2-plan 후속 목록) | — |

### 리뷰 반영 후 검증 명령 (순차, `--rerun-tasks`, 2026-10-15 19:35~19:40 UTC)

| 명령 | 결과 |
|---|---|
| `./gradlew :shared:jvmTest :shared:testDebugUnitTest :server:test` | 성공. 21 / 20 / 7 (reconcile fixture에 monotonic 시나리오 추가, conformance 3경로 동일) |
| `./gradlew :shared:storage:jvmTest` | 성공. 13 |
| `./gradlew :androidApp:testDebugUnitTest` | 성공. 47(EngineCore 24·Robolectric 14·AudioPolicy 1·Manifest 5·RingingPolicy 3) |
| `./gradlew :androidApp:assembleDebug` | 성공, APK 경계 검사 통과. APK `9e9f768e…`(기기 시험 APK `563007fe…`와 같은 소스) |
| `pnpm -C web build` / `docker compose … config --quiet` | 성공 / 성공 |
| `docker build -f deploy/server.Dockerfile -t lets-alarm-server:local .` | 성공 105s, `sha256:f01c0aab…` amd64. `/app/lib` 51 jar, 클라이언트/테스트 jar 없음 |

### 기기 회귀 (리뷰 반영 APK `563007fe…`, sched `ebc48fee…`, shared 계측 `0848b282…`)

| 기기 | 케이스 | 결과 |
|---|---|---|
| redroid API35 (`evidence/m2-review-redroid-2026-10-16/`; 지터 수정 전 실행은 `…-run1/`) | 정확 권한 없는 FGS 시작, 진동 정상(4~5ms), 스누즈 재울림(UI 탭), 수신 OFF→ON(스누즈 중), 시간대 변경 | 모두 통과, 복원 diff 없음 |
| redroid 계측 | 계측 APK 설치 | **미실행**: Play Protect가 "보안 검사를 위해 앱 보내기" 동의 대화상자에서 설치를 멈춤(`…-instrumented/play-protect-upload-prompt.png`). "보내지 않음"만 눌러 닫고 남은 패키지 제거, 설정 변경 없음. 계측은 에뮬레이터에서 실행 |
| 에뮬레이터 API35 (`evidence/m2-review-emulator-api35-2026-10-16/`) | 계측 20+2, monotonic 스누즈 시계 변경, 정확 권한 없는 FGS 시작, Direct Boot(재부팅→첫 해제 전 울림 68ms→DE 해제→해제 후 병합 2건·outbox +1·중복 0) | 모두 통과, 복원 diff 없음 |

정리: redroid는 19:13Z 중지 → 19:34Z 재시작, Asia/Seoul·auto_time_zone=1·deviceidle 비활성·Awake·우리 패키지/알람 0 확인. 에뮬레이터 컨테이너 0개, api35 이미지만 유지.

