# 새 Android 앱 검증 기록

기준: [native-migration-plan](native-migration-plan.md) 2.5절(실기기 매트릭스), ADR [0016](adr/0016-android-ringing-policy.md). R2부터 적는다.
**CI·LXC·redroid·에뮬레이터 결과와 사용자 실기기 결과를 섞지 않는다.** 예약 성공을 실제 울림으로 적지 않는다(AGENTS.md). 기록마다 기기·OS·빌드(커밋)·시각·증거(울림 로그 `adb logcat -s LarmuEngine`, 화면 녹화)를 남긴다.

## 1. 매트릭스 A(로컬)를 누가 하나

에이전트는 redroid 15(10.0.11.3:5555)와 공식 에뮬레이터를 쓸 때만 켜고 끈다(둘은 교대, [android-test-env] 메모). 둘 다 실제 스피커·진동기·제조사 배터리 정책·잠금 해제 암호가 없어서 들리는지, 5초 안에 시작했는지는 판정하지 못한다.
그 판정과 제조사 동작은 사용자 실기기 몫이다(S24+ Android 17, A40 Android 11, IMUZ K11 Android 15 AOSP, J2 Pro LineageOS Android 11 GMS 없음).

| 묶음 | 시나리오 | 에이전트(redroid·에뮬레이터) | 사용자 실기기 |
|---|---|---|---|
| A 로컬 | 정시 울림(소리·진동·소리만) | 예약(`dumpsys alarm`), 트리거 시각과 울림 시작 로그, FGS 타입, 오디오 포커스·재생 시도 로그 | 실제로 들리고 진동하는지, 정시부터 5초 안(PRD 1절 SLI), 4대 |
| | 잠금 화면, 화면 꺼짐 | `input keyevent` 전원·`wm dismiss-keyguard`로 울림 Activity·전체 화면 알림이 뜨는지(잠금 암호 없음) | 암호 잠금 위 울림 화면, 전원 버튼으로 끈 뒤 진동 재개 |
| | 무음·DND·음량 0 | `cmd notification set_dnd`, `media volume`으로 소리만 → 진동 대체 경로 로그 | 실제 무음 모드·DND 예외 동작(삼성 설정 포함) |
| | 정확 알람 권한 회수 | API 33+는 `USE_EXACT_ALARM`이라 회수 불가. API 32 이하 경로는 에뮬레이터(API 31·32 이미지)에서 `appops`로 회수 → 부정확 예약과 제한 표시 | A40·J2 Pro(Android 11)는 권한이 기본 허용이라 회수 시험 없음 |
| | 알림 권한 거부 | `pm revoke … POST_NOTIFICATIONS` 뒤 울림·제한 표시 | 실기기에서 거부 상태 울림 |
| A Doze | `dumpsys deviceidle force-idle` 뒤 울림 | redroid·에뮬레이터에서 강제 idle 뒤 예약 시각 트리거 로그 | 밤새 충전기 없이 둔 뒤 아침 울림, 삼성 배터리 최적화 기본값(S24+·A40 우선) |
| A 부팅 | 재부팅 뒤 잠금 해제 전 울림(DE 사본, ADR 0041), 해제 뒤 합치기와 대사, 재부팅 중 지난 회차 | redroid: 잠금 암호가 없어 `LOCKED_BOOT_COMPLETED` 때 이미 잠금 해제 상태다. 그래서 사본 파일(`/data/user_de/0/<패키지>/files/alarm-direct-boot-v1.json`)이 생기는지, 재시작 뒤 `LOCKED_BOOT_COMPLETED`·`BOOT_COMPLETED` 대사, 지난 회차의 늦은 울림까지만 본다. 잠금 중 경로는 PIN을 건 공식 에뮬레이터에서 할 수 있다(아직 하지 않음) | 실제 암호 잠금 상태(FBE)에서 재부팅 뒤 잠금 해제 전 울림(제목 없이)과 스누즈, 잠금 해제 뒤 제목과 기록이 돌아오는지, 4대 |
| A 시간대·시계 | 시간대 수동 변경, 시계 앞뒤로, DST 경계 | `cmd alarm set-timezone`·시계 설정 뒤 대사 로그와 예약 시각(IANA 계획대로, 중복·누락 없음) | 설정 앱에서 바꾼 뒤 같은 확인, 4대 |
| A 부하(PRD 6.3.2, ADR 0037) | 알람 600개, 같은 시각 100개, 앱당 한도 | redroid에서 디버그 빌드의 시험용 수신기(`LoadProbeReceiver`, adb에서만): `PROBE_LIMIT`로 한도, `LOAD`로 첫 대사의 예약 수·시간, 같은 시각 100개의 연속 트리거와 채우기(`dumpsys alarm`의 `Pending alarms per uid`) | 제조사 한도가 다른지(`PROBE_LIMIT`, 디버그 APK와 adb), 실기기의 대사 시간 |

### 매트릭스 B(계정, R3)를 누가 하나

서버: CI와 에이전트는 dev-insecure Go 서버(`dev:<subject>` 토큰, `PUSH_SENDER=log`), 실기기 B는 이 LXC의 Go 서버를 Tailscale 주소(100.73.169.73)에만 열어 쓴다(ADR 0043 결정 4, 그 단계에서만 띄우고 끔). 운영 서버와 운영 계정에는 붙지 않는다. Firebase는 `letsalarm-dev`(사용자 결정 2026-12-30).

| 시나리오 | CI(`android contract (go)`) | 에이전트(redroid) | 사용자 실기기 |
|---|---|---|---|
| 로그인(가입, 재로그인, 기기 한도, 갱신, 철회 뒤 끝남) | 앱의 클라이언트와 리포지토리로 Go 서버에(엄격 디코딩) | debug `-PlarmuDevAuth=true` APK로 로컬 Go 서버에 dev 로그인, 화면·세션 | Google 로그인(Credential Manager, `letsalarm-dev`), S24+·A40·K11 |
| Google Play 서비스 없음 | — | — | J2 Pro: 로그인 대신 `app.login.noGoogle`, 로컬 알람은 그대로 |
| 다른 기기에서 해제 → 이 기기 정지(FCM), 오프라인 해제 → 재연결 뒤 전송, 세션 철회 푸시 | 봉투·ACK 형식(R3-3·4) | SSE·동기화 로그(R3-2·3) | FCM 실제 수신과 정지(R3-3 뒤) |
| 사용자 할 일 | — | — | 실기기 B 때 휴대폰의 Tailscale 켜기 |

## 2. 결과

### R2 1부(편집·저장·예약), 2026-12-21

CI·LXC(자동):

| 항목 | 결과 |
|---|---|
| `:core:data:testDebugUnitTest`(LXC) | 8 통과: 새 알람, 일회성 날짜, 규칙 변경과 설정만 변경, CAS 충돌·삭제 뒤 Gone, 꺼진 알람 편집, 울린 일회성 켜기, 같은 값 켜기, 사건 재생 |
| `:core:alarm:testDebugUnitTest`(LXC) | 13 통과: 다음 2회차 setAlarmClock, 다시 돌려도 요청 없음·재부팅 뒤 다시 요청, 정확 권한 없음 → 부정확·제한, 시각 변경 → 옛 회차 영구 취소, 끄기·삭제, 5분 지연 → 지연 울림 한 번·20분 → 놓침, 2시간 지남 → 종료만, 예약 거부 → 실패 알림과 재시도, 아무도 원하지 않는 예약 취소, 저장 알림 / Robolectric AlarmManager: 옛 PendingIntent 식별, 회차별 취소, 부정확 경로 |
| `:app:testDebugUnitTest`(LXC) | 4 통과: R0 셋 + 빈 화면에서 알람 만들기 → 목록에 보이고 AlarmManager에 alarm clock 1건 |
| CI #51 | 17개 잡 모두 초록, 재실행 없음(https://github.com/jjyn0215/larmu/actions/runs/50772701114). `android (new app)` 4분 5초: `android/gradlew -p android test assembleDebug` |
| CI #53(`a72a7326`) | 17개 잡 모두 초록, 재실행 없음(https://github.com/jjyn0215/larmu/actions/runs/50775414856). `:app` 시험은 실제 실행, `:core:data`·`:core:alarm`은 #51 결과 FROM-CACHE |

redroid(에이전트, 2026-12-21 18:53~18:58 KST, Android 15 `redroid15_x86_64`, 커밋 `151ad3cf`을 이 LXC에서 `-PlarmuNext=true`로 빌드한 `app.larmu.next.debug`. 옛 `app.larmu.debug` 0.2.1이 깔려 있어 덮지 않으려고 나란히 설치):

| 항목 | 결과 |
|---|---|
| 첫 화면 | 오늘, 빈 화면 문구, `Create alarm` |
| 편집 → 매일 07:00 저장 | 목록에 07:00, Alarm, Every day, 남은 시간. `dumpsys alarm`에 `app.larmu.next.debug`의 RTC_WAKEUP 2건(`tag=*walarm*:app.larmu.action.ALARM_TRIGGER`, Alarm clock, `exactAllowReason=policy_permission`), 시각 2026-12-22 07:00·12-23 07:00 KST |
| 끄기 → 켜기 | 예약 0건 → 2건 |
| 한계 | 예약까지만 봤다(울림은 2부). redroid의 다른 시험 앱(`app.larmu.sikr`) 헤드업 알림이 저장 버튼을 가려 한 번 위로 밀어 접었다(그 앱은 건드리지 않음). lowmemorykiller 로그가 버퍼를 채워 `LarmuEngine` 로그는 남지 않았다 |
| 정리 | `app.larmu.next.debug` 삭제, 기준 상태(Asia/Seoul, auto_time_zone=1, 옛 패키지 2개는 원래대로), `redroid-gms-intel` 중지 |

사용자 실기기: 1부는 울리지 않으므로 대상 없음. 2부 뒤에 매트릭스 A 전부.

### R2 1부 리뷰 수정(강제종료 복구, 저장 스낵바, 새 알람 시각), 2026-12-21

LXC(자동, 커밋 전 작업 트리):

| 항목 | 결과 |
|---|---|
| `:core:alarm:testDebugUnitTest` | 17 통과(13 → 17). 새 시험: Android 15 강제종료(알람·PendingIntent 둘 다 사라짐) → 같은 프로세스에서 다시 예약, Android 14 이하 강제종료(PendingIntent 남음) → 다음 프로세스의 첫 대사가 다시 예약·두 번째는 요청 없음, 검사는 정확인데 OS가 부정확으로 받음 → 제한 알림·권한이 돌아오면 다시 예약, Robolectric `FLAG_NO_CREATE` 확인. 원장 선기록 시험은 AlarmManager가 불릴 때 원장에 회차가 이미 있는지 본다 |
| `:feature:today:testDebugUnitTest`(새로) | 4 통과: 예약됨·제한(울림 준비)·예약 실패 스낵바가 보이고, 보이는 동안 소비되지 않으며 사라진 뒤 소비, 새 알림이 앞 것을 대신함 |
| `:app:testDebugUnitTest` | 5 통과: 새 알람이 기기 현재 분으로 저장되고 `Scheduled for Tomorrow …` 스낵바가 보임, 정확 권한 없음 → `Check Ring readiness so it rings on time.`이 보이고 부정확 예약 |
| 변이 확인 | 소비를 스낵바 앞으로 되돌리면 `NoticeSnackbarTest` 4건·앱 시험 2건 실패. `isArmed` 확인을 빼면 Android 15 강제종료 시험, 첫 대사 재예약을 빼면 Android 14 이하 시험, 원장 기록을 OS 호출 뒤로 옮기면 선기록 시험이 각각 실패. 모두 되돌린 뒤 통과 |
| CI #55(`a985aff2`) | 17개 잡 모두 초록, 재실행 없음(https://github.com/jjyn0215/larmu/actions/runs/50791663134). 새 앱 `:core:data`·`:core:alarm`·`:feature:today`·`:app` 시험 실제 실행 |

redroid(에이전트, 2026-12-21 20:31~20:33 KST, Android 15, 같은 방식으로 나란히 설치한 `app.larmu.next.debug`, 작업 트리 빌드):

| 항목 | 결과 |
|---|---|
| 새 알람 | 편집기가 기기 현재 시각 20:31로 열림, `Rings in 23 hr 59 min` |
| 매일 저장 | `Scheduled for Tomorrow 20:31` 스낵바가 보임(저장 1.5초 뒤 UI 덤프). `dumpsys alarm`에 alarm clock 2건(12-22·12-23 20:31 KST, `exactAllowReason=policy_permission`) |
| `am force-stop` | 알람 0건, 프로세스 없음, `dumpsys activity intents`에 PendingIntent 없음 |
| 다시 열기 | 알람 2건으로 돌아옴(같은 시각). `LarmuEngine`: 회차마다 `REARM`(`firstInProcess=true`)·`ARMED`, `RECONCILED armed=2` |
| 홈 → 다시 열기(같은 프로세스) | `RECONCILED armed=0 firstInProcess=false`, 알람 2건 그대로 |
| 정리 | `app.larmu.next.debug` 삭제, 기준 상태(Asia/Seoul, auto_time_zone=1, 옛 패키지 2개 그대로), `redroid-gms-intel` 중지 |

예약까지만 봤다(울림은 2부). Android 14 이하의 강제종료(PendingIntent가 남는 경우)는 단위 시험으로만 확인했다.

위 "프로세스 첫 대사는 모두 다시 예약"은 2차 리뷰에서 반려됐다(정상 예약을 바꿔 늦춤, 전달된 지연 트리거를 한 번 더 부름). 아래로 대체했다.

### R2 1부 2차 리뷰 수정(일괄 재예약 조건, 전달된 트리거), 2026-12-21

LXC(자동, 커밋 전 작업 트리):

| 항목 | 결과 |
|---|---|
| `:core:alarm:testDebugUnitTest` | 25 통과. 엔진 17: 메모리 회수 뒤 새 프로세스가 07:00 2초 전에 떠도 아무것도 다시 묻지 않음, Android 15 강제종료(PendingIntent 없음)는 곧 울릴 회차까지 다시 예약, Android 14 이하 강제종료(종료 사유로 판정)는 한 번만 다시 예약·처리 기록 뒤 다음 프로세스는 요청 없음, 의심(Android 10·강제종료 사유)일 때 1분 안 회차는 바꾸지 않음, 전달된 지연 트리거는 새 프로세스에서도 다시 묻지 않음, 방금 전달된 07:00 트리거는 지연 울림으로 다시 묻지 않음. `AndroidProcessExits` 4(Robolectric 종료 기록): 기록 없음, 강제종료는 처리 전까지만, 가장 최근 종료만, 다른 프로세스 무시 |
| `:app:testDebugUnitTest` | 6 통과. 새 `AlarmReceiverTest`: 트리거 방송이 회차 ID를 대사(`RECONCILED delivered`)까지 넘김 |
| 변이 확인 | 각각 하나만 빼거나 되돌리고 돌림: 메모리 회수 뒤에도 첫 대사 재예약 → 2건 실패, 1분 보호 제거 → 2건, 전달 회차 규칙 제거 → 1건, PendingIntent 확인 제거 → 1건, 강제종료를 의심으로 보지 않음 → 2건, 처리 기록 안 함 → 1건, 저장한 처리 시각 무시 → 1건, 주 프로세스 필터 제거 → 1건, 수신기가 회차 ID를 안 넘김 → 앱 시험 1건. 모두 되돌린 뒤 통과 |

redroid(에이전트, 2026-12-21 20:55~20:58 KST, Android 15, 나란히 설치한 `app.larmu.next.debug`, 작업 트리 빌드):

| 항목 | 결과 |
|---|---|
| 첫 실행 | `RECONCILED suspect=null`(종료 기록 없음) |
| 매일 20:56 저장 | `Scheduled for Tomorrow 20:56` 스낵바, alarm clock 2건(12-22·12-23 20:56) |
| `am force-stop` → 다시 열기 | 0건 → 2건(같은 시각). 회차마다 `REARM why=PENDING_INTENT_GONE`, `RECONCILED suspect=FORCE_STOPPED`(종료 사유로도 판정) |
| 홈 → 다시 열기(같은 프로세스) | `RECONCILED armed=0` |
| `run-as … kill -9`(강제종료 아닌 종료) → 다시 열기 | 알람 2건 그대로, 종료 기록 `SIGNALED`, `RECONCILED suspect=null armed=0`(정상 예약을 다시 걸지 않음) |
| 정리 | `app.larmu.next.debug` 삭제, 기준 상태(Asia/Seoul, auto_time_zone=1, 옛 패키지 2개 그대로), `redroid-gms-intel` 중지 |

예약까지만 봤다(울림은 2부). 전달된 트리거를 다시 묻지 않는 것은 단위·앱 시험으로만 확인했다(기기에서 트리거를 기다리지 않음). Android 10·14 이하 경로는 단위 시험으로만 확인했다.

위 종료 사유 판정은 3차 리뷰에서 반려됐다(처리한 강제종료를 종료 기록의 벽시계 시각으로 기억해, 시계를 뒤로 돌린 뒤의 강제종료를 놓침). 아래로 대체했다.

### R2 1부 3차 리뷰 수정(감시 작업으로 강제종료 감지, 전달 기록), 2026-12-21

설계([android/README.md](../android/README.md) 로컬 알람): 종료 사유와 처리 시각 저장(`ProcessExits`)을 없앴다. 강제종료는 JobScheduler 감시 작업이 사라진 것으로 안다(강제종료·재부팅이 지운다, API 29~35+ 같은 길, 시각을 기억하지 않음. 4차 리뷰에서 바로잡음: 앱 비활성화·삭제도 지운다).
그 밖의 증거는 PendingIntent 없음, 다음 알람 시계가 우리 것보다 늦거나 없음, 1분 넘게 지난 정확 알람 시계에 전달 기록 없음. 증거 없이 기록만 바뀐 예약은 트리거 앞뒤 1분 밖에서만 다시 묻는다. 전달은 예약의 `delivered_at`에 남는다(Room 스키마 버전 1을 그대로 고침).

LXC(자동, 커밋 전 작업 트리):

| 항목 | 결과 |
|---|---|
| `:core:alarm:testDebugUnitTest` | 33 통과. 엔진 26: 메모리 회수 뒤 새 프로세스는 아무것도 바꾸지 않음, 강제종료(Android 14 이하는 PendingIntent가 남음, 15+는 없음)는 07:00 30초 전이라도 모두 다시 예약하고 감시 작업은 그 뒤에 다시 검, 시계를 뒤로 돌린 뒤의 강제종료, 예약이 중간에 실패하면 감시 작업을 걸지 않아 다음 프로세스가 다시 함, 프로세스 안에서는 감시 작업을 한 번만 읽음, JobScheduler가 답하지 않으면 1분 넘게 남은 것만 다시, PendingIntent만 없어도 다시, 다음 알람 시계로만 알 수 있는 손실(다른 앱 알람이 더 늦거나 없음), 전달된 트리거는 PendingIntent 수거·재부팅·강제종료·시계 되돌림 뒤에도 다시 묻지 않음, 전달된 지연 트리거, 같은 07:00의 두 알람이 서로의 지연 울림을 묻지 않음, 1분 넘게 지난 정확 알람 시계에 전달 기록이 없으면 다시, 부정확 지연 울림은 밀지 않음과 기존 시험. Robolectric 7: 다음 알람 시계 읽기, 감시 작업(영속 아님, 10년 뒤, `BIND_JOB_SERVICE`, 내보내지 않음, Direct Boot 인식), 거부된 감시 작업 |
| `:app:testDebugUnitTest` | 7 통과. `AlarmReceiverTest` 2: 회차 ID가 대사까지 가고, 그 예약에 전달 시각이 남음 |
| `android/gradlew -p android test` | 모두 통과(`:core:logic` 13, `:core:data` 8, `:feature:today` 4 포함) |
| 변이 확인 | 아래 24개를 하나씩 넣고 돌려 모두 1건 이상 실패. 끝난 뒤 소스가 원래대로인지 대조했다 |
| CI #64(`050fcf49`) | 17개 잡 중 16개 초록, `android (new app)` 5분 41초(`android/gradlew -p android test assembleDebug`). `web e2e 3/6`은 샤드 첫 시험(`responsive.spec.ts` 599px · week)이 60초 시간 초과로 실패했다. 이번 변경은 `android/`와 문서뿐이라 웹은 그대로고, 다른 브랜치에서도 같은 꼴(샤드 첫 시험 시간 초과)이 있었다(https://github.com/jjyn0215/larmu/actions/runs/50810537345). 다음 문서 커밋에서 새로 돌렸다 |

| 변이 | 실패한 시험 |
|---|---|
| 감시 작업 무시 | 7 |
| 감시 작업을 대사 전에 걸기 | 4 |
| 읽음 표시를 대사 전에 | 1 |
| 대사마다 감시 작업 다시 읽기 | 1 |
| JobScheduler 무응답을 "없음"으로 / "있음"으로 | 1 / 1 |
| 다음 알람 시계 비교 빼기 / 더 이른 것도 증거로 / 1분 안 우리 알람과 비교 | 1 / 6 / 2 |
| PendingIntent 확인 빼기 | 1 |
| 지난 정확 알람 시계 믿기 / 지난 부정확 예약도 다시 | 1 / 1 |
| 앞뒤 1분 보호 빼기 / 앞쪽만 보호 | 2 / 1 |
| 전달된 예약 유지 빼기 / 전달된 시각 다시 묻기 / 지연 울림을 시각으로 비교 | 4 / 1 / 1 |
| 전달 기록 안 함(엔진 시험 / 앱 시험) | 3 / 1 |
| 수신기가 회차 ID를 안 넘김 | 앱 2 |
| 그대로 둔 예약의 방식 보고 안 함 | 1 |
| 감시 작업 영속 / 서비스 권한 빼기 / OS 다음 알람 시계 안 읽음 | 1 / 1 / 1 |

redroid(에이전트, 2026-12-21 22:09~22:21 KST, Android 15 `redroid15_x86_64`, VM의 `redroid-gms-intel`, 작업 트리를 `-PlarmuNext=true`로 빌드한 `app.larmu.next.debug`를 옛 패키지 2개 옆에 설치). `Alarm{…}`는 `dumpsys alarm`의 알람 객체 ID로, 같으면 AlarmManager가 그 알람을 바꾸지 않은 것이다:

| 항목 | 결과 |
|---|---|
| 첫 실행 | `RECONCILED sentinel=false forgotten=SENTINEL_GONE armed=0` 뒤 `SENTINEL_ARMED ok=true`. `cmd jobscheduler get-job-state` → `waiting`, `dumpsys jobscheduler`에 `AlarmSentinelService`, 최소 지연 3650일 |
| 일회성 23:10 저장 | `Scheduled for Today 23:10`, alarm clock 1건 `Alarm{97df764}`, 다음 알람 시계 23:10(다른 앱의 다음 날 07:00보다 앞) |
| `run-as … kill -9` → 다시 열기 | 콜드 시작, `RECONCILED sentinel=true forgotten=null armed=0`, `Alarm{97df764}` 그대로 |
| `am stop-app`(작업 관리자 중지와 같은 길) → 다시 열기 | 감시 작업·알람 그대로, `armed=0`, `Alarm{97df764}` 그대로 |
| `am force-stop` | 알람 0건, 감시 작업 없음, PendingIntent 없음, 다음 알람 시계는 다른 앱의 07:00 |
| 다시 열기 | `REARM why=SENTINEL_GONE` → `ARMED`(23:10 그대로, 새 `Alarm{6ac9a87}`), `SENTINEL_ARMED ok=true` |
| 일회성 22:15, 22:14:21(39초 전) 강제종료 → 22:14:23 다시 열기 | 1분 안 회차도 `REARM why=SENTINEL_GONE`. 22:15:00.006에 트리거 한 번(`TRIGGER_NO_RING`), `DELIVERED`, 지연 울림 결정은 `KEPT_DELIVERED` |
| 전달 뒤 `kill -9` → 다시 열기 / 강제종료 → 다시 열기 | `KEPT_DELIVERED armed=0` / 23:10만 `REARM why=SENTINEL_GONE`, 22:15는 `KEPT_DELIVERED` |
| 일회성 22:20, 22:19:41 최근 앱 화면에서 밀어 닫기 → 22:19:49 다시 열기 | 종료 기록 `USER REQUESTED`·`REMOVE TASK`(옛 설계가 강제종료로 의심하던 사유). `RECONCILED sentinel=true armed=0`, `Alarm{750be52}` 그대로, 22:20:00.004에 트리거 한 번, `DELIVERED` |
| 앱 업데이트(같은 APK를 `adb install -r`, 22:25~22:27에 컨테이너를 다시 켜서 따로 확인) → 다시 열기 | 프로세스는 끝나고 `Alarm{52bb301}`·감시 작업 그대로, `RECONCILED sentinel=true armed=0`(2부의 `MY_PACKAGE_REPLACED` 대사도 다시 묻지 않는다) |
| 시계 되돌리기 | 하지 않았다. adb shell은 uid 2000이라 `date`로 바꿀 수 없고, `cmd alarm set-time`은 컨테이너가 함께 쓰는 VM 커널 시계를 바꾼다(금지). 단위 시험(`aClockSetBackDoesNotHideAForceStop`, `aDeliveredTriggerIsNotAskedAgainWhenTheClockGoesBack`)으로만 확인 |
| 정리 | `app.larmu.next.debug` 삭제, 기준 상태(Asia/Seoul, auto_time_zone=1, 옛 패키지 2개 그대로), `redroid-gms-intel` 중지 |

예약과 트리거 전달까지만 봤다(울림은 2부, `TRIGGER_NO_RING`은 울리지 않았다는 기록이다). Android 10~14의 강제종료(PendingIntent가 남는 경우)와 다음 알람 시계로만 알 수 있는 손실은 단위 시험으로만 확인했다.
스키마 버전 1을 그대로 고쳐, 이전 R2 빌드가 깔린 기기는 앱을 지우고 설치해야 한다.

### R2 1부 4차 리뷰 수정(증거가 말하는 예약만 다시, 선 적 없는 감시 작업은 증거 아님), 2026-12-21

반려 2건은 둘 다 "사라졌다는 증거"를 너무 넓게 써서 정상 예약을 바꾸는 문제였다. 반려 내용과 고친 설계는 다음과 같다([android/README.md](../android/README.md) 로컬 알람).
- 다음 알람 시계: 가장 이른 정확 알람 시계 하나만 보여 주는데, 먼 알람 시계가 빠졌다는 이유로 살아 있는 부정확 예약까지 바꿨다. 이제 정확 알람 시계 예약에만, 그것도 예약마다 적용한다. 다음 알람 시계를 읽은 때보다 5초 넘게 남은 우리 알람 시계에 대해, 다음 알람 시계가 없거나 그보다 늦으면 그 예약만 다시 묻는다. 부정확 예약은 PendingIntent 없음 같은 직접 증거로만 다시 묻는다.
- 감시 작업 등록 거부: 거부된 뒤의 일반 재시작을 강제종료로 봤다. 이제 감시 작업을 건 부팅 번호를 원장(`engine_state`, Room 스키마 버전 1을 그대로 고침)에 적고, 등록이 거부되면 지운다. 이 부팅에 선 적이 없는 감시 작업이 없는 것은 증거가 아니다. JobScheduler가 답하지 않는 것도 증거가 아니어서, 전에 있던 "1분 넘게 남은 것은 다시"를 없앴다. 이때는 직접 증거만 쓴다.
- 정확 권한(새 증거, 같은 시나리오의 빈틈): 정확 권한이 지금 없으면 정확 알람 시계 예약을 모두 다시 묻는다. 권한을 회수하면 OS가 앱의 정확 알람을 모두 취소한다(API 31·32). 전에는 다른 앱의 더 이른 알람 시계가 다음 알람 시계를 가리면, 1분 안 회차가 `KEPT_DUE`로 남아 울리지 않을 수 있었다. 부정확 예약에는 쓰지 않는다.
- 문구: 감시 작업은 앱 비활성화·삭제로도 지워진다.

LXC(자동, 커밋 전 작업 트리):

| 항목 | 결과 |
|---|---|
| `:core:alarm:testDebugUnitTest` | 41 통과(엔진 34·Robolectric 7). 새로 넣거나 바꾼 시험은 다음과 같다. (0) 정확 권한 회수 40초 전, 다른 앱의 06:59:50 알람 시계가 가려도 두 알람 시계를 부정확으로 다시 묻는다. (1) 부정확 07:00은 정확 권한 회수로 알람 시계가 빠져도 그대로 두고, 빠진 수요일 알람 시계만 다시 묻는다(`aMissingAlarmClockTellsNothingOfAnInexactReservation`). (2) 다음 알람 시계는 그보다 이른 우리 알람 시계만 말한다. (3) 읽은 때 5초 안 알람 시계는 판단하지 않는다. (4) 거부된 감시 작업 뒤 07:00 2초 전 재시작은 아무것도 다시 묻지 않는다. (5) 강제종료 뒤 다시 걸기가 거부되면 그 뒤 재시작도 그렇다. (6) 서 있는데 기록이 없으면 기록을 고친다. (7) JobScheduler 무응답이면 직접 증거만 쓴다. (8) 무응답 뒤 같은 프로세스의 다음 대사에서 다시 읽는다. (9) 프로세스 안에서는 한 번만 읽는다. 바꾼 기대: 호스트 시험의 "감시 작업 거부 뒤 재시작은 모두 다시"를 "아무것도 다시 묻지 않음"으로 |
| `android/gradlew -p android test` | 통과(`:core:logic` 13, `:core:data` 8, `:feature:today` 4, `:app` 7, `:core:alarm` 41) |
| 변이 확인 | 아래 33개를 하나씩 넣고 `AlarmEngineTest`를 돌렸다. 31개는 1건 이상 실패했다. 끝난 뒤 소스가 원래대로인지 해시로 대조했다. 정확 권한 규칙을 넣은 뒤 그 주변 6개(부정확에도 적용, 알람 시계로 취급, "지금+1분" 비교, 없음 빼기, 1분 보호 빼기, 방식 차이 무시)를 다시 돌려 모두 걸렸다 |

| 변이 | 실패한 시험 |
|---|---|
| 정확 권한 규칙 빼기 / 부정확 예약에도 적용 | 1 / 2 |
| 다음 알람 시계를 부정확 예약에도 적용 / 모든 규칙에서 알람 시계로 취급 | 2 / 2 |
| 예약마다가 아니라 "지금+1분"과 비교(옛 방식) / 없음을 증거에서 빼기 | 9 / 1 |
| 읽은 때 5초 여유 빼기 / 아직 오지 않았는지 보지 않기 | 1 / 2 |
| 선 적 없는 감시 작업이 없으면 강제종료로 / 기록 무시(이 부팅이면 없음은 모두 강제종료) | 3 / 4 |
| 거부해도 기록 안 지움 / 거부해도 기록 적음 / 기록 고치기 빼기 / 기록 저장 안 함(원장) | 1 / 2 / 1 / 6 |
| 대사마다 읽기 / 무응답도 읽은 것으로 | 1 / 1 |
| 감시 작업을 대사 전에 걸기 | 4 |
| 무응답을 "없어짐"으로 / "선 적 없음"으로 / 없어짐을 "선 적 없음"으로 | 2 / 2 / 5 |
| 감시 작업 무시 / PendingIntent 확인 빼기 | 5 / 2 |
| 지난 정확 알람 시계 믿기 / 지난 부정확 예약도 다시 / 앞뒤 1분 보호 빼기 / 지연·재개를 시각으로 비교 / 방식 차이 무시 | 1 / 1 / 2 / 1 / 3 |
| 전달된 예약 유지를 이 대사의 회차로만 / 전달된 지연·재개 다시 묻기 / 전달 시각 대신 지금과 비교 / 전달 기록 안 함 | 4 / 4 / 1 / 3 |
| 살아남음: 부팅 번호 확인 빼기 | 재부팅은 PendingIntent도 지워 PendingIntent 확인이 같은 일을 한다(이중 장치, 부팅 번호를 못 읽을 때만 다름) |
| 살아남음: 이 부팅 예약 조건에서 전달 기록 빼기 | 전달된 회차에 더 늦은 트리거가 생길 때만 닿는다(다시 울림, 2부). 2부 시험으로 고정할 것 |

redroid(에이전트, 2026-12-21 23:20~23:46 KST, Android 15 `redroid15_x86_64`, VM의 `redroid-gms-intel`, `boot_count` 80, 작업 트리를 `-PlarmuNext=true`로 빌드한 `app.larmu.next.debug`를 옛 패키지 2개 옆에 설치). `Alarm{…}`가 같으면 AlarmManager가 그 알람을 바꾸지 않은 것이다:

| 항목 | 결과 |
|---|---|
| 첫 실행 | `RECONCILED sentinel=UNSET armed=0` 뒤 `SENTINEL_ARMED ok=true`, 원장 `sentinel_boot=80`, 감시 작업 `waiting` |
| 일회성 23:30·23:35·23:40·23:45 저장 | alarm clock 4건, 다음 알람 시계 23:30 |
| 23:29:22 `run-as … kill -9` → 23:29:30 다시 열기(30초 전) | 콜드 시작, `RECONCILED sentinel=STANDING armed=0`, 4건 모두 `Alarm{…}` 그대로(다음 알람 시계 23:30보다 늦은 23:35~23:45도 바꾸지 않음). 23:30:00.003에 트리거 한 번, `DELIVERED` |
| 거부된 감시 작업 재현: 23:34:13 `am stop-app`, `cmd jobscheduler cancel`, 원장 기록을 NULL로(`run-as … sqlite3`) → 23:34:30 다시 열기(30초 전) | `RECONCILED sentinel=UNSET armed=0`, `Alarm{364e18f}` 그대로, 이어서 `SENTINEL_ARMED ok=true`, 기록 80. 23:35:00.003에 트리거 한 번 |
| 23:39:12 `pm disable-user` | 프로세스 끝남, 감시 작업 없어짐, 알람 2건(`Alarm{bca19a1}`·`Alarm{94daedd}`)은 남음 |
| `pm enable` → 23:39:30 다시 열기 | `REARM why=SENTINEL_GONE` 2건(같은 시각, 새 `Alarm{37e1e45}`·`Alarm{51b3aa8}`). README에 적은 비용이다. 30초 앞이라 늦지 않고 23:40:00.004에 한 번 옴 |
| 23:44:25 `am force-stop` → 23:44:35 다시 열기(25초 전) | 강제종료 뒤 알람 0건, 감시 작업 없음, 다음 알람 시계는 다른 앱의 다음 날 07:00. `REARM why=SENTINEL_GONE`, `sentinel=GONE armed=1`(새 `Alarm{ede54cc}`), 23:45:00.003에 한 번 |
| 정확 알람 권한 회수 | 하지 않았다(위 기기 확인은 정확 권한 규칙을 넣기 전 빌드다. 정확 권한이 늘 있는 redroid에서는 이 규칙이 닿지 않는다). API 33+는 `USE_EXACT_ALARM`(설치 때 허용, 회수 불가)을 쓰고 `SCHEDULE_EXACT_ALARM`은 maxSdk 32라 redroid(API 35)에서 `canScheduleExactAlarms()`가 늘 참이다. 단위 시험으로만 확인했다. API 31·32 에뮬레이터나 실기기로 확인할 것 |
| 정리 | `app.larmu.next.debug` 삭제, 기준 상태(Asia/Seoul, auto_time_zone=1, 옛 패키지 2개 그대로, deviceidle 꺼짐), `redroid-gms-intel` 중지 |

예약과 트리거 전달까지만 봤다(울림은 2부, `TRIGGER_NO_RING`은 울리지 않았다는 기록이다). 원장 기록을 손으로 비운 것은 등록 거부를 흉내 낸 것이다. 실제 거부는 단위 시험으로만 확인했다.

### R2 1부 5차 리뷰 수정(정확 권한이 없다는 것은 증거가 아님, 부정확 알람은 자기 PendingIntent), 2026-12-22

반려: 4차의 규칙 "정확 권한이 없으면 알람 시계를 모두 다시 요청"이 살아 있는 정확 예약을 부정확 예약으로 바꿨다. API 31·32에서 `canScheduleExactAlarms()`는 권한을 회수해도, 권한 대신 쓰이던 배터리 최적화 예외만 해제해도 false가 되는데, 뒤의 경우 AlarmManager는 아무것도 취소하지 않는다.
판단과 설계는 [ADR 0035](adr/0035-android-inexact-alarm-beside-alarm-clock.md)에 있다. 요약하면 다음과 같다.
- 두 경우를 가를 공개 증거는 없다(AOSP `AlarmManagerService` android-12.0.0_r1·12.1.0_r1·13·14·15·16.0.0_r1, `PendingIntentController` 12·15를 읽고 판단). 그래서 권한이 없다는 이유로는 아무것도 교체하지 않는다.
- 부정확 알람은 알람 시계와 다른 PendingIntent(요청 코드 2)를 쓴다. 요청해도 알람 시계 예약이 바뀌지 않는다.
- API 31·32에서는 알람 시계를 요청할 때 부정확 알람을 함께 요청한다(원장 `BOTH`). 회수는 정확 알람만 지우므로, 대사가 돌기 전에도 회차마다 트리거가 남는다.
- 권한이 없을 때 대사는 `BOTH` 기록을 원장에서만 `INEXACT`로 고치고(제한 표시), 알람 시계만 있던 기록에는 부정확 알람을 곁에 더한다.
- 트리거는 요청된 시각을 싣고 오고, 전달 기록은 그 시각의 예약에만 남긴다(쌍의 두 번째 트리거, 스누즈 뒤에 도착한 앞 시각의 트리거).

LXC(자동, 이 절을 넣은 커밋의 작업 트리):

| 항목 | 결과 |
|---|---|
| `:core:alarm:testDebugUnitTest` | 58 통과(엔진 46, Robolectric 12: API 30·31·32·35). 가짜 OS는 권한 검사 답(`exact`)과 예약 상태(알람 시계, 부정확 알람, 각각의 PendingIntent)를 따로 움직이고, 살아 있는 예약을 다시 요청하거나 취소하면 `replaced`에 적는다 |
| 새 엔진 시험 | (1) 07:00 3초 전 예외만 해제(검사만 false, 알람은 그대로), 다른 앱의 06:59:58 알람 시계가 가림: 요청 0건, 알람 시계 그대로, `replaced` 비어 있음, 원장 `INEXACT`·제한 표시. (2) 실제 회수 40초 전: 요청 0건, 부정확 알람이 회차마다 남음. (3) 회수 뒤 대사 없이 07:00:10에 부정확 알람이 옴: 전달 기록, 다음 회차는 부정확으로 추가. (4) 알람 시계만 있던 기록: 3초 전에도 부정확 알람을 곁에 더하고 알람 시계는 그대로, 다음 대사는 요청 0건. (5) 회수를 본 뒤 권한이 돌아옴(다른 앱이 가림): 1분 밖 회차는 쌍을 다시 요청, 40초 앞 회차는 부정확으로 둠. (6) 회수 뒤 대사 없이 다시 허용(가림, PendingIntent는 아직 있음): 알 수 없어 요청 0건이지만 부정확 알람이 남아 있음, 가림이 풀리면 다시 요청. (7) 같은 경우에 알람 시계의 PendingIntent가 거둬졌으면 가려져 있어도 쌍을 다시 요청. (8) 권한 없이 쌍의 부정확 알람까지 사라지고 그 PendingIntent가 거둬짐: 그 회차만 부정확으로 다시 요청, 교체 없음. (9) 권한 없이 강제종료: 부정확으로 다시 요청. (10) 다른 시각으로 다시 요청하면 옛 시각의 알람 시계를 남기지 않음. (11) 쌍의 두 번째 트리거: 요청 0건, 전달 시각은 첫 번째 것. (12) 스누즈를 요청한 뒤 도착한 07:00 트리거: 스누즈 예약에 전달 기록을 남기지 않고, 그 뒤 강제종료는 스누즈를 다시 요청. (13) 시각을 싣지 않은 트리거는 기록하지 않음 |
| 새 어댑터 시험(Robolectric) | API 31·32: 알람 시계(요청 코드 0)와 부정확 알람(요청 코드 2, allow-while-idle, 같은 시각·수신기·회차) 둘, 다시 요청하면 각각 교체, 취소는 둘 다. API 30·35: 알람 시계 하나. 권한 없이 `beside`면 알람 시계를 그대로 두고 부정확 알람만 더함, 다른 시각이면 알람 시계 취소. 알람 시계만 요청하면 이전 부정확 알람 취소. extras에 요청 시각 `at` |
| `:core:data:testDebugUnitTest`, `:app:testDebugUnitTest` | 8, 7 통과(수신기: 다른 시각의 트리거는 기록하지 않고 같은 시각이면 기록) |
| 전체 `android/gradlew -p android test assembleDebug` | 로컬에서는 위 세 모듈만 돌렸다. 전체는 CI(아래) |
| CI #77(로컬 `19da306d`, 원격 `ad7af390`) | 17개 잡 모두 초록(https://github.com/jjyn0215/larmu/actions/runs/50851260137). `android (new app)` 4분 55초(`android/gradlew -p android test assembleDebug`). `desktop` 잡이 처음에 Kotlin Gradle 플러그인을 저장소에서 받지 못해 31초 만에 떨어졌고(옛 루트 빌드, 이 변경과 무관), 그 잡만 다시 돌려 통과했다. 그 앞의 #76은 문서 커밋을 이어서 올려 취소된 실행이다 |
| 변이 확인 | 아래 29개를 하나씩 넣고 `:core:alarm:testDebugUnitTest`(수신기 2개는 `:app:testDebugUnitTest`)를 돌렸다. 29개 모두 1건 이상 실패했다. 끝난 뒤 소스가 원래대로인지 해시로 대조했다. 앞의 27개는 `145ed750`(시험 56개)에서, PendingIntent 2개는 시험 2개를 더한 뒤(58개)에 돌렸다 |

| 변이 | 실패한 시험 |
|---|---|
| 옛 규칙(권한 없으면 알람 시계 다시 요청) / 권한 없는 쌍을 알람 시계로 판단 | 5 / 5 |
| 쌍의 기록을 고치지 않음 / 쌍을 제한으로 알리지 않음 / 제한 표시 끔 | 3 / 4 / 10 |
| 알람 시계만 있는 기록에 곁에 더하지 않음 / 곁에 두지 않고 알람 시계 취소(엔진) / 언제나 곁에 둠(다른 시각의 알람 시계도 남김) | 1 / 1 / 1 |
| 어느 시각의 트리거든 전달로 기록(원장) / 전달 기록 안 함 | 1 / 6 |
| 권한이 돌아와도 부정확 기록을 그대로 둠 / 다음 알람 시계를 부정확 예약에도 적용 / PendingIntent 확인을 늘 알람 시계 것으로 | 3 / 5 / 3 |
| 쌍을 권한이 있을 때도 부정확 알람의 PendingIntent로 판단 / 권한 없는 쌍의 PendingIntent를 보지 않음 | 1 / 1 |
| 어댑터: API 31·32에서 부정확 알람 안 함 / 모든 API에서 쌍 / API 31 이상 모두 / API 32 이하 모두 / API 31만 | 2 / 5 / 4 / 1 / 1 |
| 어댑터: 부정확 알람이 알람 시계와 같은 PendingIntent / `beside`인데 알람 시계 취소 / 알람 시계를 취소하지 않음 | 10 / 1 / 1 |
| 어댑터: 알람 시계만 요청할 때 이전 부정확 알람을 남김 / 취소가 알람 시계만 / PendingIntent 확인이 방식 무시 / 요청 시각을 싣지 않음 | 1 / 2 / 4 / 4 |
| 수신기가 시각을 넘기지 않음 / 수신기 경로에서 어느 시각이든 기록 | 1 / 1 |

Android 12(API 31·32) 에뮬레이터: **돌리지 못했다.** 공식 에뮬레이터는 VM(10.0.11.3)에서만 돌 수 있는데(이 LXC에는 `/dev/kvm`이 없다), VM 디스크 여유가 9.84GiB로 에뮬레이터 가드 기준(10GB)보다 겨우 0.3GB 많다. API 31 시스템 이미지(약 3GB)를 받으면 가드가 컨테이너를 바로 멈춘다. 가드와 VM의 다른 파일은 건드리지 않았다.

redroid(에이전트, 2026-12-22, Android 15 `redroid15_x86_64`, VM의 `redroid-gms-intel`). **Android 12가 아니고, 아래 "시험용 빌드" 행은 출시 설정이 아니다.** 회수와 예외 해제가 AlarmManager에 하는 일을 보려고, 커밋하지 않은 두 줄만 바꾼 빌드(`USE_EXACT_ALARM` 없이 `SCHEDULE_EXACT_ALARM`만, 쌍을 모든 API에서 요청)를 `-PlarmuNext=true`로 만들어 `app.larmu.next.debug`로 설치했다. 빌드 뒤 소스는 되돌렸다(해시 대조, APK의 권한과 dex도 대조).
Android 15의 회수 처리(`removeExactAlarmsOnPermissionRevoked`)는 조건이 12와 같다(`windowLength == 0`, 예외 앱은 건너뜀, 종료). `Alarm{…}`가 같으면 AlarmManager가 그 알람을 바꾸지 않은 것이다.

시험용 빌드, 1차(01:15~01:21 KST, `boot_count` 81):

| 항목 | 결과 |
|---|---|
| 앱 연산 허용(`cmd appops set … SCHEDULE_EXACT_ALARM allow`) 뒤 일회성 저장 | 알람 시계 `Alarm{4440f64}`(window=0)와 부정확 `Alarm{1a61c9}`(window=+1h), 원장 `BOTH` |
| **회수**(`… deny`) | 알람 시계 `4440f64`만 사라지고 부정확 `1a61c9`는 남음. 프로세스 종료(종료 기록 `PERMISSION CHANGE`, "schedule_exact_alarm revoked"), 감시 작업은 그대로 |
| 회수 뒤 첫 대사(다시 열기) | `EXACT_NOT_ALLOWED stands=INEXACT`, `RECONCILED armed=0 exact=false inexact=true sentinel=STANDING`. `Alarm{1a61c9}` 그대로, 원장 `INEXACT` |
| 앱 연산은 거부인 채 배터리 예외 추가(`dumpsys deviceidle whitelist +…`) 뒤 대사 | 검사가 true가 되어 `REARM why=CHANGED`, `ARMED api=BOTH`: 알람 시계 `Alarm{480d70f}`와 부정확 `Alarm{65e397a}` |
| **예외 해제**(`whitelist -…`) | 아무것도 사라지지 않음(두 `Alarm{…}` 그대로), 프로세스도 살아 있음. 검사는 false |
| 예외 해제 뒤 첫 대사 | `EXACT_NOT_ALLOWED stands=INEXACT`, `RECONCILED armed=0`. 두 알람 그대로(5차 반려의 경로: 살아 있는 알람 시계를 건드리지 않음) |
| 예외가 있을 때 01:20 일회성 저장 → 예외 해제 → 01:19:00쯤 대사(1분 전) | 요청 0건, 알람 시계 `Alarm{f7174bf}`(01:20:00, window=0)와 부정확 `Alarm{4529ddb}`(window=+51s) 그대로 |
| 01:20 트리거 | 01:20:00.005 알람 시계의 트리거(`at` 01:20:00), `DELIVERED`, `KEPT_DELIVERED`, `RECONCILED armed=0`. 01:20:51.270 부정확 알람의 트리거(창의 끝): `DELIVERED` 없음(이미 기록), `KEPT_DELIVERED`, `RECONCILED armed=0`. 원장 전달 시각은 01:20:00.005 하나 |

시험용 빌드, 2차(01:33~01:41 KST, `boot_count` 82):

| 항목 | 결과 |
|---|---|
| 01:37 일회성 저장(01:34:16) | 알람 시계 `Alarm{e85db89}`(window=0)와 부정확 `Alarm{d776e9a}`(window=+2m2s), 원장 `BOTH` |
| **회수한 뒤 앱을 열지 않음** | 알람 시계 `e85db89`만 사라짐, 프로세스 종료. 01:39:02까지 프로세스 없음 |
| 부정확 알람의 트리거 | 01:39:02.665(창의 끝, 2분 2초 늦음)에 프로세스가 새로 떠서 `TRIGGER_NO_RING`(`at` 01:37:00), `DELIVERED`, `KEPT_DELIVERED kind=LATE`, `RECONCILED armed=0 exact=false sentinel=STANDING`. 원장 전달 시각 01:39:02.727 |
| **회수 뒤 대사 없이 다시 허용**(내일 01:40의 쌍, 다른 앱의 알람 시계 07:00이 우리 것보다 이름) | 회수 때 알람 시계 `16f0f54`가 사라지고 부정확 `b57ccc0`은 남음. 다시 허용해도 그대로. 회수 6초 뒤의 첫 대사: `REARM why=PENDING_INTENT_GONE`, `ARMED api=BOTH`, 알람 시계 `Alarm{4cf72e9}`와 부정확 `Alarm{1a354a5}` |

회수는 PendingIntent를 취소하지 않는다. 그런데도 위에서 PendingIntent 증거가 나온 까닭은 시스템이 PendingIntent를 약한 참조로만 갖고 있어서다(`PendingIntentController.mIntentSenderRecords`): 알람이 지워지고 프로세스가 끝나면 잡고 있는 것이 없어 곧 거둬진다.
언제 거둘지는 정해져 있지 않으므로, 남아 있다는 것은 증거로 쓰지 않는다(엔진 시험 (6)이 그 경우다).

출시 설정 그대로(`-PlarmuNext=true`만, 01:42~01:47 KST):

| 항목 | 결과 |
|---|---|
| 01:44 일회성 저장 | 알람 시계 `Alarm{17646aa}` 하나(부정확 알람 없음), 원장 `ALARM_CLOCK` |
| 01:44 트리거 | 01:44:00.064 `TRIGGER_NO_RING`(`at` 01:44:00), `DELIVERED`, `KEPT_DELIVERED`, `RECONCILED armed=0`. 그 뒤 100초 동안 두 번째 트리거 없음 |
| 프로세스 종료(`am stop-app`) 뒤 다시 열기 | 알람 `Alarm{6e74185}` 그대로, `RECONCILED armed=0 sentinel=STANDING` |
| 강제종료(`am force-stop`) 뒤 다시 열기 | 알람과 감시 작업이 사라짐. `REARM why=SENTINEL_GONE`, `ARMED api=ALARM_CLOCK`, `SENTINEL_ARMED`, 새 알람 `Alarm{89f3204}` |
| 정리(1차·2차 끝마다) | `app.larmu.next.debug` 삭제, 기준 상태(Asia/Seoul, auto_time_zone=1, 옛 패키지 2개 그대로, 예외 목록에 없음, deviceidle ACTIVE), `redroid-gms-intel` 중지 |

예약과 트리거 전달까지만 봤다(울림은 2부, `TRIGGER_NO_RING`은 울리지 않았다는 기록이다). 혼자 남은 부정확 알람은 두 번 다 창의 끝에 왔다(51초 창에서 51.27초, 2분 2초 창에서 2분 2.7초). 멀리 잡은 예약은 창이 최대 1시간이다.

남은 확인(Android 12·12L 실기기나 에뮬레이터, VM 디스크를 4GB쯤 비우면 `docs/spikes/scripts/m2_emulator_run.sh` 절차로 가능):
- 출시 빌드 그대로 설정의 "알람 및 리마인더"를 끄면 알람 시계만 사라지고 부정확 알람이 남는지, 프로세스가 끝나는지, 다시 열면 요청 0건에 제한 표시인지(`dumpsys alarm`의 `Alarm{…}`).
- 앱 연산 거부 + 배터리 "제한 없음"에서 저장한 뒤 "최적화"로 바꾸면 알람이 그대로이고 알람 시계가 제때 오는지.
- 회수 뒤 앱을 열지 않았을 때 부정확 알람이 실제로 언제 오는지(Doze 포함). 2부에서 제한 알림까지.

### R2 1부 6차 리뷰 수정(쌍의 알람을 따로 다룸, 가까운 회차에만 쌍, AlarmManager 한도), 2026-12-22

ADR 0035 설계 리뷰의 반려는 둘이다. 5차의 "절전 예외 해제를 회수로 오인"은 해결로 확인됐다.
1. 쌍 가운데 한쪽만 사라져도 양쪽을 다시 요청했다. API 31·32에서 알람 시계의 PendingIntent만 거둬진 채 06:59:58에 대사가 돌면, 살아 있는 부정확 알람(요청 코드 2)까지 교체돼 07:00:03 뒤로 밀린다.
2. AlarmManager의 앱당 한도 500에서 `setAlarmClock()`이 던지는 `IllegalStateException`이 대사 밖으로 나갔다(잡는 것은 `SecurityException`뿐이었다). 쌍 때문에 반복 알람 125개에서 닿는다.

고친 것([ADR 0035](adr/0035-android-inexact-alarm-beside-alarm-clock.md) 결정 1·2·6과 "6차 리뷰에서 바뀐 것"):
- 어댑터는 알람 하나를 요청하거나 취소하는 호출만 갖는다(`arm(alarm, …)`, `cancel(alarm, …)`). 엔진은 알람마다 서 있는지를 따로 판단해 사라진 쪽만 요청한다. 기록이 같은 트리거의 것이면 아무것도 취소하지 않는다.
- 쌍은 1분 넘게 남은 회차 가운데 가장 이른 것과 그 뒤 2시간까지의 회차에만 둔다. 회수 뒤 대사가 없어도 그 회차의 부정확 알람은 오고, 그 대사가 나머지 회차에 부정확 알람을 건다.
- 한도: 어댑터가 거절을 결과(`REFUSED`)로 돌려준다. 엔진은 필요 없어진 예약을 먼저 지우고 이른 회차부터 묻는다. 알람이 하나도 서지 못한 회차는 원장 예약 기록에 `FAILED`로 남기고 대사 결과의 실패 목록에 넣으며(저장 직후면 "예약 실패"), 대사마다 다시 묻는다.
- 변이 확인에서 살아남은 규칙 하나를 뺐다: 기록에 있던 부정확 알람이 사라지면 필요 없어도(쌍 범위 밖이고 알람 시계가 서 있음) 다시 요청하던 것. 지금은 기록만 고친다.
- PRD 6.3.3은 개정 18(사용자 결정)로 바뀌었고, master를 이 브랜치에 병합했다.

AOSP로 확인한 것(`AlarmManagerService.java`, android-10.0.0_r1·11·12·12.1·13·14·15·16.0.0_r1):
- `DEFAULT_MAX_ALARMS_PER_UID = 500`이 모든 버전에서 같고, 기기 설정으로는 이보다 낮출 수 없다.
- `setImpl`은 `mAlarmsPerUid.get(callingUid, 0) >= MAX_ALARMS_PER_UID`면 `IllegalStateException`을 던진다. 같은 PendingIntent의 옛 알람을 지우는 `removeLocked`는 모든 버전에서 그 뒤다(12.0.0_r1은 L2028과 L2056). 그래서 한도에서는 교체 요청도 거절되고 옛 알람이 남는다.
- 부정확 알람의 창(`maxTriggerTime`, 12.0.0_r1 L1209~1229): 남은 시간의 75 %, 일회성은 최대 1시간, 남은 시간이 10초 미만이면 0.

LXC(자동, 코드 커밋 `ae615351`의 트리):

| 항목 | 결과 |
|---|---|
| `:core:alarm:testDebugUnitTest` | 79 통과(엔진 63, Robolectric 16: API 30·31·32·34·35). 가짜 OS는 권한 검사 답, 알람 시계, 부정확 알람, 각각의 PendingIntent, 한도(`cap`), 거절(`refuse`)을 따로 움직인다. 서 있는 알람을 다시 요청하거나 취소하면 `replaced`에 적는다 |
| 반려 1의 시험(엔진) | (1) API 31·32, 07:00의 알람 시계와 그 PendingIntent가 사라지고 부정확 알람은 서 있음, 다른 앱의 06:59:59 알람 시계가 가림, 06:59:58에 대사: 07:00의 알람 시계만 요청, 부정확 알람은 그대로, `replaced` 비어 있음. (2) 반대로 부정확 알람만 사라짐(90초 전): 부정확 알람만 요청. (3) 쌍을 두지 않는 기기에서 곁에 있던 부정확 알람이 사라짐: 요청 0건, 기록만 `ALARM_CLOCK`. (4) 07:00:20에 전달 기록이 없고 알람 시계의 PendingIntent도 없지만 부정확 알람이 서 있음: 지연 울림으로 새로 묻지 않음(교체 없음). 둘 다 사라지면 바로 묻는다. (5) 부정확 알람만 선 회차에 권한이 돌아옴(40초 전): 알람 시계의 PendingIntent가 없으니 곁에 요청, 부정확 알람은 그대로. (6) 회수를 본 뒤 권한이 돌아왔고 알람 시계의 PendingIntent가 남아 있고 다른 앱이 가림(40초 전): 묻지 않음. 가림이 풀리면(30초 전) 다음 알람 시계가 더 늦으니 그것만 요청. (7) 지연 울림의 알람을 다시 물을 때 기록의 시각 그대로 |
| 반려 1의 시험(어댑터, Robolectric) | 한 알람을 다시 요청해도 다른 알람은 같은 예약 객체 그대로(`assertSame`). 취소(`cancel`)는 그 알람과 PendingIntent만, `disarm`은 둘 다이고 다른 회차는 그대로 |
| 쌍의 시험 | (8) 07:00·08:30·09:30 매일: 쌍은 화요일 07:00과 08:30뿐, OS 예약 8개(모든 회차에 쌍이면 12개). 바뀐 것이 없는 대사는 요청 0건. (9) 07:00 30초 전에 저장: 07:00과 다음 날 회차 모두 쌍. (10) 회수할 수 없는 API에서는 쌍 없음. (11) 회수 뒤 대사 없이 07:00의 부정확 알람이 옴: 그 대사가 수요일·목요일 회차에 부정확 알람을 건다 |
| 반려 2의 시험(엔진) | (12) 한도 3: 넷째 요청이 거절돼도 대사가 끝까지 가고 저장은 "예약 실패", 원장 `FAILED`. 다음 대사는 그 회차만 다시 묻고 실패로 보고, 다른 예약은 그대로. 07:00이 울려 자리가 나면 가장 이른 실패 회차(수요일 08:00)가 자리를 얻고 새로 생긴 목요일 07:00이 실패로 남는다. (13) 필요 없어진 예약이 자리를 잡고 있으면 그것부터 지워 새 알람이 선다. (14) 강제종료 뒤 한도 2: 화요일 두 회차가 서고 수요일 두 회차가 실패. (15) 쌍의 부정확 알람만 거절: 실패도 제한도 아니고(`ALARM_CLOCK`), 대사마다 다시 묻다가 자리가 나면 `BOTH`. (16) 권한 없이 부정확 알람이 거절: `FAILED`, 알람 시계는 취소하지 않음, 다음 대사에서 곁에 선다. (17) 알람 시계가 거절되고 부정확 알람이 서 있음: `INEXACT`(제한), 실패 아님 |
| 반려 2의 시험(어댑터, Robolectric) | AlarmManager shadow에 한도를 넣었다(AOSP처럼 교체도 거절). 한도에서 새 알람 시계·부정확 알람은 `REFUSED`, 그 요청으로 생긴 PendingIntent는 남지 않고, 갖고 있던 알람의 교체 요청도 `REFUSED`이며 옛 알람과 그 PendingIntent는 그대로, `ALARM_REFUSED` 로그. 권한 없는 알람 시계는 `NOT_ALLOWED` |
| `:core:data:testDebugUnitTest`, `:app:testDebugUnitTest`, `:core:logic:test` | 8, 7, 13 통과. 모두 master 병합 뒤의 결과다(병합으로 `:core:logic`의 계획·편집·멤버 reducer와 fixture가 바뀌었다). `:core:logic` 13은 fixture 적합성 1, 로캘 3, 러너 자체 시험 6, wire 3 |
| 전체 `android/gradlew -p android test assembleDebug` | 로컬에서는 위 모듈만 돌렸다. 전체는 CI(아래) |
| CI #84(로컬 `ae615351`, 원격 `4f7d659a`) | 15개 잡 초록, 2개 실패(https://github.com/jjyn0215/larmu/actions/runs/51060408334). `android (new app)` 3분 57초(`android/gradlew -p android test assembleDebug`) 통과. 실패한 `image amd64`·`image arm64`는 `deploy/postgres-pitr.Dockerfile`이 고정한 `pgbackrest=2.59.3-1.pgdg12+1`이 PGDG 저장소에서 빠져서이고 이 변경과 무관하다(master `c158e639`가 2.60.2로 고쳤다) |
| CI #85(로컬 `e169d9a5`, 원격 `09fdd581`) | master를 한 번 더 병합한 커밋(바뀐 것은 그 Dockerfile과 작업 기록뿐). 17개 잡 모두 초록(https://github.com/jjyn0215/larmu/actions/runs/51063771117), 재실행 없음. `android (new app)`은 입력이 #84와 같아 1분 27초 |
| 변이 확인 | 아래 55개를 하나씩 넣고 `:core:alarm:testDebugUnitTest`(수신기 2개는 `:app:testDebugUnitTest`)를 돌렸다. 55개 모두 1건 이상 실패했다. 52개는 그 코드 커밋과 같은 트리에서 이어서 돌리고 끝난 뒤 소스가 원래대로인지 해시로 대조했다. †표 3개는 그 뒤 같은 트리에서 따로 돌렸다(같은 대조). 그 앞의 실행(시험 78개)에서 변이 하나가 살아남았는데, 쓸모없는 규칙이어서 규칙을 빼고 시험을 더한 뒤 반대 방향의 변이(N29)로 바꿨다 |

| 변이 | 실패한 시험 |
|---|---|
| 알람별 판단: 쌍의 부정확 알람을 알람 시계와 함께 다시 요청 / 알람 시계를 부정확 알람과 함께 다시 요청† / 같은 트리거의 기록에서도 서지 못한 알람을 취소 | 7 / 2 / 5 |
| 기록에 없는 알람 시계: 1분 안에도 증거 없이 요청 / 증거가 있어도 1분 안이면 요청하지 않음 / 증거가 없으면 서 있는 것으로 봄 | 2 / 5 / 2 |
| 다른 트리거의 기록이 1분 안일 때: 알람 시계만 보고 판단 / 기다리지 않고 새로 요청 | 1 / 2 |
| 증거: 부정확 알람의 PendingIntent를 보지 않음 / 알람 시계의 PendingIntent를 보지 않음 / 다음 알람 시계를 보지 않음 / 다음 알람 시계를 곧 올 것에도 적용 | 4 / 7 / 4 / 2 |
| 기록: 다시 요청할 때 기록이 아닌 계획의 시각 / 달라진 기록을 고치지 않음 / 권한이 없어도 알람 시계를 기록에 둠 / OS에 묻기 전에 원장에 회차를 쓰지 않음 / 실패를 원장에 적지 않음† | 1 / 15 / 8 / 4 / 2 |
| 새로 요청: 감시 작업 무시 / 1분 넘게 지난 알람 시계를 그대로 둠 / 지연 울림을 대사마다 새로 요청 / 다른 시각의 알람 시계를 남김 / 다른 시각의 부정확 알람을 남김 | 6 / 1 / 2 / 1 / 1 |
| 쌍: 모든 회차에 / 가장 이른 회차에만 / 1시간까지만 / 곧 올 회차를 기준으로 / 회수할 수 없는 API에도 / 쌍 없음 | 13 / 1 / 1 / 2 / 20 / 17 |
| 부정확 알람이 필요한 때: 알람 시계가 서지 못해도 요청하지 않음 / 사라지면 필요 없어도 다시 요청 | 5 / 1 |
| 한도(엔진): 이른 순서로 요청하지 않음 / 필요 없는 예약을 요청 뒤에 지움 / 실패를 보고하지 않음 / 실패를 제한으로도 알림 / 제한 표시 끔 | 1 / 1 / 4 / 3 / 13 |
| 한도(어댑터): 한도의 예외가 밖으로 나감 / 권한 없음을 거절로 답함 / 거절된 요청의 PendingIntent를 남김 / 거절된 교체가 갖고 있던 알람의 PendingIntent를 취소 / 거절을 로그에 남기지 않음 | 1 / 1 / 2 / 1 / 1 |
| 어댑터: 부정확 알람이 알람 시계와 같은 PendingIntent / 한 알람의 취소가 알람 시계를 취소 / 한 알람의 요청이 다른 알람을 취소† / `disarm`이 알람 시계만 | 4 / 2 / 2 / 1 |
| 어댑터: 회수 가능을 API 31 이상 모두 / API 32 이하 모두 / API 31만 / 요청 시각을 싣지 않음 / 부정확 알람이 allow-while-idle이 아님 | 1 / 1 / 1 / 2 / 2 |
| 앞선 회차의 규칙(코드는 그대로): 어느 시각의 트리거든 전달로 기록 / 전달을 기록하지 않음 / 전달된 트리거를 다시 요청 / 다른 부팅의 기록을 서 있는 것으로 봄 | 1 / 6 / 9 / 1 |
| 수신기가 시각을 넘기지 않음 / 수신기 경로에서 어느 시각이든 기록 | 1 / 1 |

에뮬레이터·redroid·실기기: **이번 수정은 돌리지 않았다.** 단위 시험(JVM, Robolectric)과 CI뿐이다. 5차의 redroid 기록(회수는 알람 시계만 지움, 부정확 알람은 창의 끝에 옴)은 쌍을 모든 회차에 두던 빌드의 것이다.

남은 확인(위 5차 목록에 더함, Android 12·12L 실기기나 에뮬레이터):
- 알람 여러 개에서 `dumpsys alarm`의 쌍이 가장 이른 회차와 2시간 안의 회차에만 있는지, 회수 뒤 앱을 열지 않았을 때 그 부정확 알람의 대사가 나머지 회차에 부정확 알람을 거는지.
- 한도: 알람을 250개 넘게 만들어 `IllegalStateException` 없이 "예약 실패"가 나오고, 트리거가 올 때마다 가까운 회차부터 채워지는지(PRD 6.3.2 예약 상한 부하 시험과 함께).

### R2 1부 7차 리뷰 수정(거절된 요청은 아무것도 바꾸지 않음: 남은 알람과 기록을 그대로), 2026-12-22

재리뷰의 반려는 하나다. 6차의 "쌍 가운데 사라진 쪽만 다시 요청"과 "한도 예외 처리"는 확인됐다.
- 교체 요청이 거절되면 살아 있는 기존 예약을 앱이 취소했다. 07:00 부정확 예약이 전달되지 않은 채 07:02에 대사가 돌면 엔진은 `PLANNED`를 `LATE`로 바꾸려 한다. 한도 500에 걸리면 AlarmManager는 교체를 거절하고 옛 알람을 그대로 두는데, 엔진이 그 알람을 취소하고 `FAILED`로 적었다. 다음 대사까지 그 회차가 올 길이 없었다.
- 반려가 아닌 지적(문서): "먼 회차는 알람 시계 하나"의 근거는 조건부다. 기준 회차의 부정확 알람이 1시간보다 더 밀리면 먼 회차의 시각을 넘긴다.

고친 것([ADR 0035](adr/0035-android-inexact-alarm-beside-alarm-clock.md) 결정 5·6, "받아들인 것", "7차 리뷰에서 바뀐 것"):
- 엔진: 회차를 새로 요청했는데 새 트리거로 알람이 하나도 서지 못하면 아무것도 취소하지 않는다. 이 부팅에 요청해 아직 전달되지 않은 기록은 옛 트리거 그대로 두고, 아직 서 있을 수 있는 알람만 말하게 한다(기존 증거 그대로. 1분 넘게 지난 알람 시계와 강제종료 뒤의 알람은 서 있지 않은 것으로 본다). 하나도 없을 때만 `FAILED`다. 대사마다 새로 요청한다.
  새 트리거로 알람이 하나라도 서면 전과 같이 서지 못한 쪽의 옛 알람을 취소한다(회차에 새 트리거의 알람이 있다).
- 어댑터: PendingIntent가 이미 있으면 그것으로 먼저 요청하고, 받아들여진 뒤에만 extras(`kind`·`at`)를 고쳐 쓴다. 전에는 extras를 먼저 고쳐서, 거절돼 남은 옛 알람이 새 트리거의 종류와 시각을 싣고 왔다(남긴 기록의 시각과 맞지 않아 전달로 적히지 않는다).
  어댑터 계약은 "받아들여지지 않은 요청은 아무것도 바꾸지 않는다" 하나가 됐다(전에는 "extras는 바뀌고 호출자가 취소한다").

AOSP로 확인한 것:
- 한도 검사는 옛 알람을 지우기 전이다(6차 기록과 같다. 12.0.0_r1 `setImpl` L2028, `removeLocked` L2056).
- PendingIntent의 extras: `PendingIntentController.getIntentSender`(android-12.0.0_r1 L128~155, 15.0.0_r1 L167~194)는 `FLAG_UPDATE_CURRENT`면 같은 레코드의 `key.requestIntent` extras를 그 자리에서 바꾸고, `PendingIntentRecord.sendInner`(12.0.0_r1 L313~334)는 보낼 때의 `key.requestIntent`로 인텐트를 만든다. 그래서 요청 전에 고치면 거절돼 남은 옛 알람이 새 extras로 온다.
- 부정확 알람이 창(최대 1시간)보다 더 밀리는 경우(`AlarmManagerService.java` android-12.0.0_r1. 12.1과 13~16의 같은 함수·상수를 버전마다 대조했고, 다른 것은 아래 Doze 할당량의 값뿐이다):
  - 백그라운드 제한(배터리 "제한됨"): 알람 시계가 아닌 알람은 앱이 앞에 오거나 제한이 풀릴 때까지 보류(`isBackgroundRestricted` L3844, `triggerAlarmsLocked` L3874~3885).
  - 앱 대기 버킷: S 이상을 대상으로 하는 앱의 부정확 allow-while-idle 알람은 `FLAG_ALLOW_WHILE_IDLE`이 지워지고 `FLAG_ALLOW_WHILE_IDLE_COMPAT`을 받는다(L2517~2557). `isExemptFromAppStandby`(L4016)는 `FLAG_ALLOW_WHILE_IDLE`만 보므로 예외가 아니고, 한 시간 할당량(Working 10, Frequent 2, Rare 1, Restricted 버킷은 하루 1. L552~560)을 다 쓰면 앞선 전달에서 한 시간(하루) 뒤로 밀린다(L2250~). 세는 것은 예외가 아닌 알람의 전달뿐이다(L5021).
    처음에는 "allow-while-idle 알람은 대기 버킷 예외"로 읽었다가 플래그 교체(L2555~2556)를 보고 고쳤다.
  - Doze·배터리 세이버: 보류하지 않고 앱당 9분에 하나(`ALLOW_WHILE_IDLE_COMPAT_QUOTA`·`_WINDOW` L569·L573, L2128~2243). 14~16은 한 시간에 7이다.

LXC(자동, 코드 커밋 `035bdafa`의 트리):

| 항목 | 결과 |
|---|---|
| `:core:alarm:testDebugUnitTest` | 95 통과(엔진 76, Robolectric 19: API 30·31·32·34·35). 가짜 OS는 거절하면 가진 알람과 그 알람이 싣고 올 내용(종류·시각)을 그대로 둔다(AOSP·어댑터와 같다). 서 있는 알람을 다시 요청하거나 취소하면 `replaced`에 적는다 |
| 반려의 시험(엔진) | (1) 리뷰의 시나리오: 정확 권한 없이 건 07:00 부정확 알람, 한도가 찬 채 07:02에 대사. 07:00의 알람은 취소되지 않고(`replaced` 비어 있음) 기록은 전과 같으며 결과는 실패가 아니라 제한이다(알람이 없던 목요일 회차만 실패). 07:03의 대사도 같다. 07:04에 옛 알람이 제 시각(07:00)을 싣고 오면 그 기록에 전달로 적히고, 자리가 나도 늦은 울림을 다시 요청하지 않는다. (2) 전달 전에 자리가 나면 늦은 울림으로 교체된다. (3) 쌍이 다른 시각으로 서 있고 한도가 참: 두 알람 모두 그대로, 기록 그대로, 결과에 실패 없음. 자리가 나면 둘 다 계획의 시각으로 요청. (4) 같은 상태에서 정확 권한 없음: 아무것도 취소하지 않고 기록은 부정확 알람만 말한다(`INEXACT`, 제한). (5) 옛 알람과 PendingIntent가 모두 없음: `FAILED`, 받아 주면 요청. (6) 07:00의 알람 시계가 오지 않은 쌍(1분 넘게 지남), 늦은 울림이 거절: 부정확 알람은 그대로이고 기록은 `PLANNED` 07:00에 `INEXACT`만. 다음 대사도 같다. 그 알람이 오면 전달로 적히고 늦은 울림을 다시 요청하지 않는다. (7) 알람 시계만 있던 회차의 늦은 울림이 거절: 남은 것이 없으니 `FAILED`, 자리가 나면 요청. (8) 한쪽만 받아들여짐(늦은 울림의 알람 시계는 서고 부정확 알람의 교체는 거절): 회차는 늦은 울림의 것이 되고, 07:00의 부정확 알람은 취소돼 그 자리가 다음 회차에 간다. (9) 강제종료 뒤 모두 거절: `FAILED`, 감시 작업이 다시 서고 PendingIntent가 남아 있어도 다음 대사가 다시 요청. (10) 감시 작업만 사라지고 알람은 살아 있는데 모두 거절: 아무것도 취소하지 않는다. (11) 울린 뒤 스누즈가 거절: 쌍의 남은 부정확 알람을 취소하지 않고, 그 알람이 와서 돈 대사가 스누즈를 요청 |
| 반려의 시험(어댑터, Robolectric) | 한도에서 거절된 교체(`LATE`, 다른 시각) 뒤에 갖고 있던 알람은 그대로이고 그 PendingIntent의 extras는 `PLANNED`와 옛 시각이다. 권한 없음(`NOT_ALLOWED`)으로 거절된 알람 시계도 같다. 받아들여진 교체는 같은 PendingIntent에 새 시각이고 extras는 새 트리거(`LATE`, 새 시각, `alarmId`)다(두 알람 모두). 알람은 없고 PendingIntent만 남은 상태에서 요청하면 그 PendingIntent에 새 extras |
| '1시간 넘게 늦은 전달'의 시험 | 07:00과 09:30(쌍 범위 밖) 알람, 회수 뒤 대사 없음. (12) 07:00의 부정확 알람이 창의 끝인 08:00에 옴: 그 대사가 09:30에 부정확 알람을 건다. (13) 09:45까지 밀림: 09:30은 15분 지나 놓침(`RecoveryMissed`, 종료)으로 기록되고 요청하지 않는다. 앞으로 올 회차에는 부정확 알람을 건다 |
| `:app:testDebugUnitTest` | 7 통과(다시 실행) |
| `:core:data:testDebugUnitTest`, `:core:logic:test` | 8, 13. 입력이 그대로라 UP-TO-DATE였다(같은 날 앞선 실행의 결과) |
| 전체 `android/gradlew -p android test assembleDebug` | 로컬에서는 위 모듈만 돌렸다. 전체는 CI(아래) |
| CI #91(로컬 `035bdafa`, 원격 `b6ca4341`) | 17개 잡 모두 초록(https://github.com/jjyn0215/larmu/actions/runs/51079645721), 재실행 없음. `android (new app)` 1분 58초: `:core:alarm`·`:app`의 시험은 실행됐고, `:core:data`·`:core:logic`은 입력이 그대로라 빌드 캐시에서 왔다 |
| 변이 확인 | 71개를 하나씩 넣고 `:core:alarm:testDebugUnitTest`(수신기 2개는 `:app:testDebugUnitTest`)를 돌렸다. 71개 모두 1건 이상 실패했다. 코드 커밋과 같은 트리에서 이어서 돌리고 끝난 뒤 소스가 원래대로인지 해시로 대조했다. †표 1개는 처음 형태가 컴파일되지 않아(스마트 캐스트) 같은 뜻의 다른 형태로 따로 돌렸다(같은 트리, 같은 대조). 6차 표의 55개(문구가 옮겨진 5개는 새 문구로)는 변이마다 실패 수가 6차와 같거나 많다. 새 16개는 아래 |

| 변이(7차) | 실패한 시험 |
|---|---|
| 엔진, 취소: 하나도 서지 못해도 서지 못한 알람을 취소(6차 동작) / 이 부팅의 기록이 없을 때는 거절돼도 취소 / 새 트리거로 알람이 서도 서지 못한 쪽의 옛 알람을 남김 | 7 / 1 / 3 |
| 엔진, 기록: 거절된 교체를 `FAILED`로 적음† / 남긴 기록을 서 있을 수 있는 알람으로 고치지 않음 / 남긴 기록을 새 트리거로 바꿈 / 결과를 고치기 전 기록으로 알림 | 6 / 6 / 6 / 7 |
| 엔진, 남긴 기록이 말하는 알람: 강제종료 뒤에도 부정확 알람을 서 있는 것으로 / 1분 넘게 지난 알람 시계를 서 있는 것으로 / 권한이 없어도 알람 시계를 둠 / 알람 시계의 증거를 보지 않음 / 부정확 알람의 PendingIntent를 보지 않음 / 기록에 없는 알람 시계를 서 있는 것으로 | 1 / 2 / 1 / 1 / 1 / 1 |
| 어댑터: 요청 전에 extras를 고침(6차 동작) / 받아들여진 교체 뒤 extras를 고치지 않음 / 새 PendingIntent에 extras를 싣지 않음 | 2 / 4 / 2 |

에뮬레이터·redroid·실기기: **이번 수정은 돌리지 않았다.** 단위 시험(JVM, Robolectric)과 CI뿐이다. 요청한 뒤에 extras를 고쳐 쓰는 순서와 거절 뒤의 상태는 AOSP 소스와 Robolectric shadow로만 확인했다.

남은 확인(위 5차·6차 목록에 더함, Android 12·12L 실기기나 에뮬레이터):
- 한도에서 교체가 거절된 뒤 `dumpsys alarm`에 옛 알람이 그대로 있고 그 트리거가 옛 extras(`kind`·`at`)로 오는지, 받아들여진 교체는 새 extras로 오는지.
- 회수 뒤 부정확 알람이 얼마나 밀리는지: 배터리 "제한됨", 대기 버킷(`adb shell am set-standby-bucket app.larmu rare`), Doze.

### R2 2부 1단계(OS 예약 한도: 가까운 회차부터 예산까지, ADR 0037), 2026-12-28

바뀐 것: 대사는 예산(전체 480, 계획 400) 안에서만 묻는다. 진행 중인 울림(스누즈·늦은 울림·이어 울림)이 먼저, 그다음 계획 회차를 이른 순서로 넣다 들지 못한 첫 회차에서 멈춘다. 넘는 회차는 대기(`deferred`, 실패 아님)이고 서 있던 알람은 먼저 취소한다(트리거가 1분 안인 것은 지킨다). 회차마다 대사 뒤 서 있을 수 있는 알람 수(1·2)로 센다.

LXC(자동):

| 항목 | 결과 |
|---|---|
| `:core:alarm:testDebugUnitTest` | 107 통과(엔진 76, Robolectric 19, 새 `ReservationBudgetTest` 12) |
| `:app:testDebugUnitTest` | 7 통과(엔진 생성자에 예산이 더해져 Hilt 그래프 확인) |
| 부하 시험 `aDayOf600AlarmsStaysWithinTheBudgetAndAsksEveryOccurrenceBeforeItIsDue` | 알람 600개(07:00에 100개, 07:02부터 2분마다 500개), 가짜 AlarmManager 한도 500, 30시간을 한 시간씩. 매 대사에서 서 있는 알람 ≤ 480, 계획 ≤ 400, 거절 0, 실패 0, 선 계획 회차는 모두 첫 대기 회차보다 이르다. 그 시간에 올 회차는 모두 제 시각 전에 서 있다. 07:00의 100개를 15분 스누즈하면 스누즈 100 + 계획 380. 저장 207 ms, 대사 31번(첫 318 ms, 최대 318 ms, 평균 123 ms) |
| 변이 | 아래 15개를 하나씩 넣었다. 모두 1건 이상 실패했다. 최종 엔진 코드에서 돌렸고 끝난 뒤 소스를 해시로 대조했다 |

| 변이 | 실패한 시험 |
|---|---|
| 진행 중인 울림을 먼저 넣지 않음 / 들지 못한 회차 뒤의 작은 회차를 넣음 / 곧 올 대기 회차의 알람을 취소 / 회차를 늘 1로 셈 | 3 / 1 / 1 / 6 |
| 대기 회차의 알람을 남김 / 대기를 실패로 알림 / 계획 회차가 전체 몫을 보지 않음 / 취소를 요청 뒤로(`AlarmEngineTest` 1건 포함) | 3 / 5 / 3 / 3 |
| 자리 계산(새): 고치기 전 계산(최댓값(필요, 기록)과 전달된 회차 0) / 쌍의 한쪽만 온 회차를 0으로 / 기록의 부정확 알람을 안 셈 / 기록의 알람 시계를 안 셈 / API 31·32 권한 없음에 알람 시계를 안 셈 / 쌍을 안 셈 / 전달된 회차를 늘 1로 | 3 / 1 / 1 / 1 / 2 / 2 / 1(`ReservationBudgetTest` 12개만 돌림) |

자리 계산은 이 단계에서 한 번 고쳤다. 처음 계산(필요한 수와 기록이 말하는 수 가운데 큰 것, 전달된 회차 0)은 변이 "기록이 말하는 수를 무시"가 살아남아 따져 보다 틀린 것을 찾았다.
- API 31·32에서 권한이 돌아온 대사: 기록은 부정확 알람 하나를 말하지만 대사가 알람 시계를 다시 요청하고 부정확 알람을 옆에 남기므로 둘이 선다(`anInexactAlarmKeptBesideAnAlarmClockAskedAgainCountsToo`, 고치기 전에는 예산 6에 7개).
- 쌍의 알람 시계가 와서 전달된 회차: 부정확 알람이 아직 AlarmManager에 있다(`theOtherAlarmOfADeliveredPairStillCounts`, 고치기 전에는 예산 5에 6개).

redroid(에이전트, VM `redroid-gms-intel`, Android 15 x86_64, `-PlarmuNext=true` 디버그 APK, 2026-12-28 15:05~15:17 KST):
자리 계산을 고치기 전의 작업 트리로 만든 APK다. 고친 계산은 API 31·32와 쌍에서만 달라지고 이 기기(API 35, 정확 권한 있음)에서는 같은 수를 낸다.

| 항목 | 결과 |
|---|---|
| 한도(`PROBE_LIMIT`, 앱 알람 0개에서) | 부정확 알람 500개를 받고 501번째를 `IllegalStateException: Maximum limit of concurrent alarms 500 reached for uid: u0a95`로 거절. 모두 취소 |
| 첫 대사(`LOAD`, 15:13에 100개 + 15:15부터 2분마다 500개) | 저장 1,084 ms. 대사 `armed 400, deferred 800, failed 0`, `tookMs 2682`. `dumpsys alarm`: 앱 UID 400개, 모두 `RTC_WAKEUP`(알람 시계), 고유 `Alarm{}` 400 |
| 같은 시각 100개의 연속 트리거(15:13) | 트리거 대사 167번(아래 66번 포함): 평균 1,025 ms(최소 953, 최대 1,636). 100개의 트리거가 하나씩 차례로 와서 마지막은 103초 늦게 수신기에 닿았다. 끝난 뒤 앱 UID 400개: 울린 100개가 비운 자리를 다음 대기 회차가 채웠다. 거절(`ALARM_NOT_SET`) 0, 실패 0 |
| 지우기(`CLEAR`) | 600개 삭제, `disarmed 400`, `tookMs 2230`, 앱 UID가 `dumpsys alarm`에서 사라짐 |
| 정리 | 앱 삭제, 기준 상태(Asia/Seoul, auto_time_zone=1, deviceidle 비활성, 우리 새 패키지 없음) 확인, 컨테이너 중지 |

**울림은 확인하지 않았다**(2부 1단계는 아직 울리지 않는다. 트리거는 `TRIGGER_NO_RING`으로 기록된다).

부하 시험이 찾은 것(R2 1부부터 있던 동작, 2단계에서 고친다):
- 같은 시각 100개 가운데 66개는 트리거가 수신기에 1분 넘게 늦게 닿았다(AlarmManager는 제시각에 보냈지만 수신기가 대사를 하나씩 끝낼 때까지 방송이 차례를 기다린다).
- 그동안 앞선 트리거의 대사가 그 회차의 알람 시계를 "1분 넘게 지났는데 전달되지 않음 = 사라짐"으로 보고(`REARM`, `TRIGGER_PAST`) 늦은 울림을 지금으로 다시 요청했다. 뒤늦게 닿은 원래 트리거는 시각(15:13)이 새 기록과 달라 전달로 적히지 않았고, 다시 요청한 늦은 울림이 66번 더 왔다.
- 울림이 붙으면 한 회차에 트리거가 두 번 온다. 2단계에서 고칠 방향:
  - 수신기는 전달 기록과 울림 서비스 시작만 하고 곧바로 끝낸다. 대사는 몰아서 한 번 돈다. 그러면 방송이 몇 초 안에 다 닿는다.
  - 울릴지는 회차의 지금 상태로 정하고, 울림 시작을 원장에 적어 두 번째 트리거가 다시 울리지 않게 한다(1부 리뷰에서 넘어온 1·2번).
  - 같은 시나리오를 redroid에서 다시 돌린다.
- 대사 한 번이 redroid에서 약 1초다(알람 600개). 대부분 회차마다 PendingIntent를 확인하는 바인더 호출(`FLAG_NO_CREATE`)과 계획 계산으로 보인다(측정은 안 했다).

CI #99(코드 커밋 `4283ab84`, 문서 `a36cdfb1`, 원격 `872425b2`): 18개 잡 모두 초록(https://github.com/jjyn0215/larmu/actions/runs/52240232359). 웹 e2e 두 잡(글꼴 내려받기 503, `landing.spec.ts:536`)은 실패해 그 잡만 다시 돌렸다. `android (new app)`의 시험은 모두 실행됐다(캐시 아님).

### R2 2부 1단계 리뷰 수정(곧 올 예약을 먼저 셈, 전달 기록 유지, 같은 시각 묶음), 2026-12-28

바뀐 것(ADR 0037 "1단계 리뷰에서 바뀐 것"):
- 트리거가 온 회차와 트리거가 1분 안인 서 있는 예약을 무엇을 고르기 전에 넣고 예산에서 뺀다. 선발 뒤에 덧붙이던 것은 480을 넘겼다.
- 트리거가 온 회차는 대기로 밀지 않는다. 대기로 밀리는 다른 예약도 전달을 말하는 기록은 지우지 않는다(알람만 취소).
- 계획 회차는 같은 시각끼리 통째로 넣거나 미룬다. 아직 오지 않은 계획 트리거 가운데 가장 이른 시각만 계획 400을 넘어 남은 전체만큼 넣는다. 그래도 남는 회차가 늦게 울리는 한계는 ADR에 적었다.

LXC(자동):

| 항목 | 결과 |
|---|---|
| `:core:alarm:testDebugUnitTest` | 111 통과(엔진 76, Robolectric 19, `ReservationBudgetTest` 16) |
| `:app:testDebugUnitTest` | 7 통과 |
| 반려의 시험 | (1) `alarmsAboutToComeAreCountedBeforeTheRingsUnderWayAreChosen`: 07:00 예약 셋이 30초 남은 채 스누즈 둘, 예산·한도 4. 스누즈 하나만 서고 하나는 대기, 거절 0. 대기한 스누즈는 전달 기록이 남고 07:00 트리거 대사가 묻는다. 고치기 전에는 거절 1. (2) `anOccurrenceWhoseTriggerCameIsNeverDeferredAndKeepsItsDelivery`: 07:00·07:05가 전달된 뒤 시계를 06:50으로 돌리고 07:01에 알람 둘(자리 하나). 07:00·07:05는 대기로 밀리지 않고, 자리가 나도 다시 요청하지 않는다. 고치기 전에는 07:05를 다시 요청했다. (3) `aMomentIsAskedWholeOrWaitsWhole`: 08:00 셋이 통째로 대기하고 07:00 트리거 대사가 셋 모두 묻는다. (4) `theEarliestMomentTakesWhatIsLeftOfTheTotalAndWhatDoesNotFitComesLate`: 07:00 넷, 계획 2·전체 3이면 셋이 서고 넷째는 첫 트리거 대사가 늦은 울림으로 묻는다 |
| 부하 시험 | 매 대사에서 선 계획 회차가 모두 첫 대기 회차보다 이른 시각인지(같은 시각 불허)로 강화. 마지막 실행에서 저장 465 ms, 대사 31번(첫 500 ms, 평균 149 ms). LXC 부하에 따라 같은 코드에서도 100~150 ms 평균 사이로 흔들렸다 |
| 기존 시험 둘을 새 규칙에 맞춤 | `aDeferredOccurrenceAboutToComeKeepsItsAlarm`: 예산 1에서 곧 올 07:00이 먼저 세어져 스누즈가 대기하고 07:00 트리거 대사가 묻는다(전에는 스누즈가 먼저 서고 07:00이 예산 밖에 남았다). `snoozesTakeTheirRoomFirstAndWidenItAtAlarmManagersLimit`: 수요일 07:00 둘이 한 묶음이라 통째로 대기하므로, 스누즈가 자리를 넓히는 장면이 남도록 11:00 알람을 더했다 |
| 변이 | 21개를 하나씩 넣었다. 모두 1건 이상 실패했다. 최종 엔진 코드에서 돌렸고 끝난 뒤 소스를 해시로 대조했다(아래) |

| 변이 | 실패한 시험 수 |
|---|---|
| 반려 1: 곧 올 예약을 먼저 넣지 않음 / 반려 2: 트리거가 온 회차를 먼저 넣지 않음 / 대기로 밀 때 전달 기록도 지움 | 2 / 1 / 1 |
| 반려 3: 시각 묶음 없이 회차 단위 / 가장 이른 시각의 넘침 없음 / 가장 이른 시각을 정할 때 트리거가 온 회차도 셈 / 넘침이 전체를 보지 않음 | 2 / 3 / 1 / 2 |
| 진행 중인 울림을 먼저 넣지 않음 / 멈춘 뒤 다음 묶음을 넣음 / 회차를 늘 1로 셈 / 대기 회차의 알람을 남김 / 대기를 실패로 알림 / 계획이 전체를 보지 않음 / 진행 중인 울림이 전체를 보지 않음 / 취소를 요청 뒤로 | 1 / 3 / 6 / 4 / 6 / 3 / 2 / 4 |
| 자리 계산: 쌍의 한쪽만 온 회차를 0으로 / 기록의 부정확 알람을 안 셈 / 기록의 알람 시계를 안 셈 / API 31·32 권한 없음에 알람 시계를 안 셈 / 쌍을 안 셈 / 전달된 회차를 늘 1로 | 1 / 1 / 1 / 2 / 2 / 6 |

redroid·에뮬레이터·실기기: **이번 수정은 돌리지 않았다.** 바뀐 것은 선발 순서와 같은 시각 묶음이라 단위 시험(Robolectric)과 CI로 확인했다. 같은 시각 100개 시나리오는 2단계에서 redroid로 다시 돌린다.

### R2 2부 1단계 2차 리뷰 수정(1분 보호는 서 있을 수 있는 알람만), 2026-12-28

앞 커밋의 CI #101(코드 `32bdad82`, 문서 `93ac54b2`, 원격 `b600fdb3`): 18개 잡 모두 초록, 재실행 없음(https://github.com/jjyn0215/larmu/actions/runs/52246554264). `:core:alarm`·`:app` 시험은 실행됐다.

바뀐 것: 1분 안 기록이라도 사라졌다는 증거(감시 작업이 사라짐, PendingIntent가 없음, 다음 알람 시계가 말함)가 있는 알람은 지키지 않는다. 지키는 것은 서 있을 수 있는 알람뿐이고, 그 옆에 다시 요청할 알람은 남은 전체 안에서 고르며 자리가 없으면 서 있는 것만 지킨다. 알람이 모두 사라진 회차는 다른 회차처럼 고른다(ADR 0037 결정 2·4).

LXC(자동):

| 항목 | 결과 |
|---|---|
| `:core:alarm:testDebugUnitTest` | 114 통과(엔진 76, Robolectric 19, `ReservationBudgetTest` 19) |
| `:app:testDebugUnitTest` | 7 통과 |
| 반려의 시험 | (1) `afterAForceStopTheAlarmsAboutToComeAreAskedAnewWithinTheBudget`: 리뷰의 시나리오(API 31·32, 07:00 알람과 10:00 일회성 300개, 07:00 전 강제종료, 같은 부팅 09:59:30에 앱 열기). 다른 앱의 09:59:50 알람 시계로 "다음 알람 시계" 증거를 가리고 PendingIntent도 남겨 감시 작업만이 증거인 상태. 10:00은 쌍으로 240개(480자리)가 서고 60개와 수요일 07:00은 대기, 거절 0. (2) `withoutTheirPendingIntentsTheAlarmsAboutToComeAreAskedAnewWithinTheBudget`: 감시 작업은 서 있고 10:00의 PendingIntent가 사라진 경우, 결과 같음. (3) `anAlarmClockGoneBesideAnInexactAlarmAboutToComeIsAskedAnewOnlyWithinTheBudget`: 쌍의 알람 시계만 사라지고 부정확 알람 셋이 선 채 자리 4. 부정확 알람 셋을 먼저 세고 알람 시계는 하나만 다시 요청, 거절 0 |
| 고치기 전 코드(앞 커밋의 엔진) | 위 세 시험이 실패한다(거절) |
| 변이 | 5개를 하나씩 넣었고 모두 실패했다: 감시 작업을 증거로 안 봄 1 / 증거를 안 보고 기록대로 지킴 2 / 옆에 다시 요청할 알람을 예산 밖에서 묻음 1 / 자리가 없어도 서 있는 것만 지키지 않고 다시 요청 1 / 지키는 회차를 다시 요청할 몫까지 세어 먼저 넣음 1. 끝난 뒤 소스를 해시로 대조했다 |

감시 작업 변이는 처음에 살아남았다. 강제종료 시험에서 "다음 알람 시계" 증거가 대신 잡아서였다. 다른 앱의 더 이른 알람 시계를 넣어 감시 작업만이 증거인 상태로 시험을 고쳤다. 첫 변이 실행 하나는 시험 JVM이 SIGSEGV로 죽어 판정되지 않아 다시 돌렸다(충돌 기록 파일은 지웠다).

redroid·에뮬레이터·실기기: **이번 수정은 돌리지 않았다.** 단위 시험(Robolectric)과 CI로 확인했다.

이 커밋의 CI #102(코드 `99599f54`, 문서 `e9378016`, 원격 `9d8528ed`): 18개 잡 모두 초록(https://github.com/jjyn0215/larmu/actions/runs/52250463058). 첫 시도에서 `shared UI components, editor, start` 잡이 시험 전 단계인 CJK 글꼴 내려받기에서 503으로 실패해 그 잡만 다시 돌렸다. `android (new app)`의 `:core:alarm`·`:app` 시험은 실행됐다.

### R2 2부 2단계 앞부분(울림: 회차 상태로 판정, 울림 기록 먼저, 묶음 대사, ADR 0038), 2026-12-28

바뀐 것: 트리거는 `AlarmEngine.onTrigger`가 그 회차 하나만 읽어 판정하고, 울림(`RingStarted`)과 지난 예약의 전달(`markDue`)을 먼저 적는다. 전체 대사는 1초 묶음(`Reconciles`). 울림 FGS·제한 알림·fail-open·소리·알림 버튼·울림 화면(`:feature:ringing`)·앱 안 전환.

LXC(자동):

| 항목 | 결과 |
|---|---|
| `:core:alarm:testDebugUnitTest` | 140 통과: 엔진 76, Robolectric 19, `ReservationBudgetTest` 19, 새 `RingTriggerTest` 13, `RingControllerTest` 8, `RingPolicyTest` 5. 전체 실행은 순서 수정 전(139)이고, 수정 뒤에는 `RingTriggerTest`·`RingControllerTest`만 다시 돌렸다 |
| `RingTriggerTest` | 제때 트리거 → 울림, 울림과 전달 기록. 시각 전 트리거 → 울리지 않음. 스누즈 중 07:00 트리거 → 울리지 않음(`REGISTER_SNOOZE`), 스누즈 끝 → 새 울림. 끈 알람·모르는 회차 → 울리지 않음. extras가 대체된 트리거 → 전달 기록, 재부팅 뒤 재개(같은 cycle, 울림 한 번). 쌍의 다른 쪽 → `AlreadyRinging`. 끊긴 울림 → 마감까지 재개, 울리는 프로세스에서는 묻지 않음, 마감 뒤 놓침. 재개된 울림의 순서. 답(지난 cycle 거절, 해제 뒤 다음 회차). 시간 초과 → 놓침. 스누즈 3회 뒤 거절. 같은 시각 100개 → 회차마다 한 번(1분 넘게 붙잡힌 하나는 늦은 울림이 요청되지만 그 트리거는 `AlreadyRinging`) |
| `RingControllerTest` | 트리거 셋 → 울림 셋, 대사는 묶여 한 번. 스누즈 → 울림 끝, 스누즈 예약 즉시. 한도로 거절된 스누즈 → 울림 유지. 10분 → 놓침 기록. 정확 권한·FGS 없음 → 제한. FGS 전경 실패 → 제한으로. 원장 실패 → fail-open 한 번(회차당), 여기서만 끔 |
| `RingPolicyTest` | FGS 유형(API 29·33·34·36), 소리 순서(번들 → 시스템, `system_default` → 번들 기본, 모르는 id), 램프(dB 선형), 진동(소리만은 들리지 않을 때만, 통화 중 짧은 패턴), 번들 소리 7개와 매니페스트 램프 |
| `:app:testDebugUnitTest` | 10 통과. 새 `RingingFlowTest` 2: 수신기 → 울림 기록 → `AlarmRingingService` 전경(알림 ID·채널 `alarm_ringing_v1`·제목·잠금 화면 일반 이름·전체 화면 알림·버튼 `Again in 5 min`·`Stop`) → 버튼 방송으로 해제 → 서비스 중지·원장에 해제. 정확 권한 없음 → 서비스 없이 `alarm_limited_v1` 제한 알림, 버튼으로 해제하면 알림이 사라짐. `MainActivityTest`에 앱 안 전환 1 |
| `:feature:ringing:testDebugUnitTest`(새로) | 5 통과: 두 버튼과 화면 낭독 문구(`Again in 5 min, 3 left`), 함께 울림은 하나씩(`Up next …`), 잠금 화면은 `Alarm`·`Unlock to see details`만, 스누즈를 다 쓰면 `No snoozes left`, fail-open은 일반 이름과 `Stop`만 |
| 계약 생성물 | `android-res.mjs --check` 최신, `android-res.test.mjs` 10 통과, `strings.mjs --check` 통과(새 채널 이름이 계약 이름과 겹치지 않음) |
| 시험이 찾은 것 | Room은 DB가 닫히면 `CancellationException`(`JobCancellationException`)을 던진다. 컨트롤러가 이를 우리 취소로 보고 다시 던져 fail-open이 빠졌다. 우리 코루틴이 취소된 때만 다시 던지게 고쳤다(`failedUnlessCancelled`, `Reconciles`도 같음) |
| 변이 | 10개를 하나씩 넣었고 모두 1건 이상 실패했다: 상태 대신 스누즈 중에도 울림 1 / `RingStarted`를 적지 않음 9 / `markDue` 뺌 1 / `RINGING_HERE` 뺌 3 / `AlreadyRinging` 뺌 2 / 남의 `CancellationException`을 다시 던짐 2 / 한도 거절에도 울림을 멈춤 1 / 묶음 지연 뺌 1 / 시작 순서 정렬 뺌 1. 끝난 뒤 소스를 해시로 대조했다 |

변이에서 바뀐 것은 둘이다.
- 재개를 "온 트리거"로 보지 않는 가드(`cameAlready`의 RESUME)가 살아남았다. 재개의 시각은 늘 지금이라 가드가 없어도 결과가 같아서였고, 중복이라 지웠다.
- 묶음 지연 변이도 처음에 살아남았다. 시험이 트리거 셋을 대사 루프가 돌기 전에 모두 넣어서였다. 첫 트리거 뒤 루프를 돌린 다음 나머지를 넣도록 고쳤다.
  그러자 지연이 없는 변이에서 시험 스레드(`runBlocking`)와 대사(시험 스케줄러)가 엔진 뮤텍스를 두고 서로 기다려 시험이 멈췄다. 시험 본문에 20초 제한을 두어 멈추지 않고 실패하게 했다.

redroid(에이전트, VM `redroid-gms-intel`, Android 15, `-PlarmuNext=true` 디버그 APK `app.larmu.next.debug`, 알림 권한 허용):

| 항목 | 결과 |
|---|---|
| 같은 시각 100개(2부 1단계와 같은 시나리오: `LOAD same=100 count=500 step=2`, 알람 600개) | 첫 대사: 예약 400, 대기 800, 2.6초. 17:52 트리거 100개가 17:52:00.004~03.759 사이에 모두 왔고 회차마다 한 번 울렸다(`RING_STARTED` 100, 회차 100). 늦은 울림·재개 요청 0, `TRIGGER_NO_RING` 0, 거절 0. 트리거 → 울림 시작 중앙값 10 ms, 최대 1.77초(대사 뒤에 기다린 것). 그사이 대사 두 번(1.77초·1.38초), 첫 대사에서 아직 오지 않은 53개는 `KEPT_DUE`. 1단계에서는 66개가 1분 넘게 늦었다 |
| 이어서 2분마다 하나(17:54~18:12) | 10개 모두 정시 2~8 ms 뒤 울림. 트리거마다 대사 한 번(1.2~1.3초), 계획 회차는 늘 400(`Pending alarms per uid` 우리 UID 400) |
| 울림 FGS | `AlarmRingingService` 전경, 유형 `0x402`(`systemExempted\|mediaPlayback`), 알림 ID `0x4C52`, 채널 `alarm_ringing_v1`, 버튼 2, `vis=PRIVATE`와 공개 버전, 제목은 앞 울림 이름, 본문 `N more ringing` |
| 소리 | 백그라운드(화면에 런처)에서는 오디오 포커스가 30번 모두 거절돼(`AUDIO_FOCUS_DENIED`) 3초 뒤 포커스 없이 번들 소리(`larmu_wind_chimes`, 램프 20초)를 재생했다: 정시 + 3.1초. 울림 화면이 앞에 있을 때는 첫 시도에 포커스를 받았다. 진동은 redroid에 진동 HAL이 없어 요청 로그(`VIBRATION ALARM`)까지만 봤다 |
| 10분 시간 초과 | 105개가 마감에 놓침으로 기록(`recorded=true`), 묶음 대사 여러 번(약 2초 간격) |
| 울리는 중 `am force-stop` → 앱 열기 | 감시 작업이 사라져(`sentinel=GONE`) 계획 400을 다시 묻고(`REARM SENTINEL_GONE`), 마감 전 울림 5개는 재개로 물었다(`ARMED RESUME` 5). 그 트리거로 같은 울림이 다시 울렸다(`resumed=true`). 앱 안 전환으로 울림 화면이 열렸다(`RING_SCREEN_ENTRY`, `topResumedActivity=AlarmActivity`) |
| 울림 화면 | `Up next 18:04 Load 105`, 이름, 큰 시각, `Monday, December 28`, `Again in 5 min`(낭독 `Again in 5 min, 3 left`), `Stop`. 스누즈 → 5분 뒤 알람 시계(`ARMED SNOOZE`), 다음 울림이 앞으로. `Stop` → 해제 |
| 스누즈 끝 | 18:18:30.104에 트리거, 새 울림(새 cycle, `resumed=false`) |
| 알림 버튼 | 알림을 펼쳐 `STOP` → 그 회차만 해제(`RING_ACTION DISMISS applied`), 알림은 다음 울림으로 |
| 찾은 것 | 재개된 울림이 트리거가 온 순서로 보여 늦게 시작한 울림이 앞에 왔다. 시작 시각 순으로 고쳤다(`ddeb65a2`). redroid에서는 다시 돌리지 않았고 단위 시험으로 확인했다 |
| 정리 | `app.larmu.next.debug` 삭제, 기준 상태(Asia/Seoul, auto_time_zone=1, deviceidle 비활성, 옛 패키지 2개 그대로), `redroid-gms-intel` 중지. 시험 중 LXC의 adb 서버가 한 번 내려가 있어 다시 연결했다(원인 모름, 다른 프로세스는 건드리지 않음) |

**예약과 트리거, 울림 시작 로그, FGS·알림 상태까지 본 것이다. 소리가 실제로 들리는지, 진동, 5초 SLI는 확인하지 않았다(redroid에 소리 출력·진동 HAL 없음).**

매트릭스 A에서 이번에 남은 것:
- 에이전트: 잠금 화면 위 울림 화면(`wm dismiss-keyguard` 전후), 화면 꺼짐 뒤 전체 화면 알림, DND·음량 0에서 소리만 → 진동 대체 로그, 알림 권한 거부 상태 울림, 강제 idle 뒤 울림. 부팅·Direct Boot·시간대는 2단계 뒷부분 뒤에 한다.
- 사용자 실기기(4대): 실제 소리·진동, 정시부터 5초 안(백그라운드 포커스 거절 때 3초 지연이 실기기에서도 나는지 포함), 암호 잠금 위 울림 화면과 전원 버튼 뒤 진동 재개, 무음·DND, 삼성 절전, 밤새 둔 뒤 울림. 2단계 뒷부분(DE 사본·복구)까지 마친 APK로 한 번에 하는 것을 권한다.

이 단계의 CI #105(코드 `0c804116`·`ddeb65a2`, 문서 `bde31cf7`, 원격 `107ba9d9`): 18개 잡 모두 초록, 다시 돌린 잡 없음(https://github.com/jjyn0215/larmu/actions/runs/52265247247). `android (new app)`의 `:core:data`·`:core:alarm`·`:feature:ringing`·`:feature:today`·`:app` 시험은 실행됐다(`:core:logic`만 캐시).

### R2 2부 2단계 앞부분 첫 리뷰 수정(ADR 0038 결정 1·2·4·5·6), 2026-12-28

바뀐 것:
- 전달, 판정, 울림은 한 트랜잭션이다.
- 울림 없는 전달은 늦은 울림·재개를 막지 않는다.
- 울리는 회차의 예약은 그대로 두고 센다(전에는 취소).
- 답은 그 사람이 본 cycle에만 닿고, 거절된 답은 울림을 그대로 둔다(예외: `TERMINAL`·`FAIL_OPEN`·`ENGINE_FAILED`).
- 진동을 먼저 시작한다.
- `reconcileAll(delivered)`를 지웠다. 시험은 `onTrigger`와 그 뒤 대사로 옮겼다.

LXC(자동):

| 항목 | 결과 |
|---|---|
| `:core:alarm:testDebugUnitTest` | 149 통과: 엔진 76, Robolectric 19, `ReservationBudgetTest` 19, `RingTriggerTest` 16, `RingControllerTest` 11, `RingPolicyTest` 5, 새 `RingPlayerTest` 2 |
| 새 시험 | 울림을 적다가 프로세스가 끝남 → 전달도 남지 않고, 75초 뒤 대사가 늦은 울림을 묻고 그 트리거가 울림. 울림 없는 전달 → 늦은 울림을 물음. 시계를 되돌린 뒤 처리된 트리거 → 07:00을 다시 묻지 않고, 07:00이 다시 지나면 늦은 울림. 시계를 되돌린 채 끊긴 울림 → 재개. 스누즈 끝 울림 중 지난 cycle의 해제·스누즈 → 거절, 울림·타이머·대사 그대로(타이머가 놓침으로 끝냄). 그 상태에서 엔진 실패 → 지난 cycle의 답은 울림을 두고 지금 cycle의 답은 끔. 회차 마감 뒤 해제(`TERMINAL`) → 끔. cycle이 다르면 지우지 않음. 진동 → 포커스 → 플레이어 순서, 소리만 울림은 그동안 진동 없음 |
| 옮긴 시험 | `reconcileAll(delivered)`를 쓰던 23곳을 실제 경로(트리거 → 울림 → 대사)로 옮겼다. 울림 없이 전달만 적어 "다시 묻지 않음"을 확인하던 것은 "새 늦은 울림은 묻지 않고, 프로세스가 끝나면 같은 울림을 재개로 물음"으로 바꿨다 |
| `:app` | 10 통과. `:feature:ringing` 5 통과 |
| 변이 | 12개를 하나씩 넣었고 모두 1건 이상 실패했다: 전달을 트랜잭션 밖에서 1 / 전달이 늦은 울림을 막음 2 / 전달이 재개를 막음 1 / 울리는 회차의 예약 취소 13 / 그 예약을 세지 않음 1 / cycle을 보지 않고 답 1 / 거절에도 울림을 끔 1 / `TERMINAL`에 울림을 둠 1 / `ENGINE_FAILED`에 울림을 둠 1 / cycle 없이 지움 1 / 포커스 뒤 진동 1 / 소리 준비 표시 없이 진동 2. "거절에도 울림을 끔"과 "cycle 없이 지움"은 처음에 살아남아 시험을 보강했다(거절 뒤 대사 없음, `ActiveRings.remove` 직접 시험). 끝난 뒤 소스를 해시로 대조했다 |

redroid(에이전트, VM `redroid-gms-intel`, Android 15, `-PlarmuNext=true` 디버그 APK, 알림 권한 허용):

| 항목 | 결과 |
|---|---|
| 같은 시각 100개(1단계·2단계 앞부분과 같은 시나리오, 알람 600개) | 첫 대사: 예약 400, 대기 800, 2.8초. 19:12 트리거 100개가 00.005~03.529 사이에 왔고 회차마다 한 번 울렸다. 늦은 울림·재개 요청 0, `TRIGGER_NO_RING` 0, `AlreadyRinging` 0. 트리거 → 울림 시작 중앙값 8 ms, 최대 1.6초. 대사 두 번, `DISARMED` 0(울리는 회차의 예약을 그대로 둠, `RINGING_HERE` 146), `KEPT_DUE` 54 |
| 진동 순서(포커스 거절) | 백그라운드: `VIBRATION ALARM` 19:12:00.062 → 포커스 30번 거절(`AUDIO_FOCUS_DENIED`, 3초) → 번들 소리 재생, 정시 + 3.08초 |
| 진동 순서(포커스 받음) | 앱이 앞에 있는 채 알람 하나: 트리거 → 울림 화면 → `RING_STARTED`(68 ms) → FGS 전경 → `VIBRATION` → `AUDIO_FOCUS_GRANTED`(첫 시도, 2 ms 뒤) → 재생, 정시 + 322 ms. 고치기 전 코드는 이 경우 미디어 준비 뒤에 진동했다 |
| 울리는 중 `am force-stop` → 앱 열기 | `sentinel=GONE`, 재개 100 + 계획 380(전체 480), 대기 820. 그 트리거로 100개 모두 같은 울림을 재개(`resumed=true`). 다음 트리거 대사가 계획을 400으로 채움(21). 앱 안 전환으로 울림 화면 |
| 재개된 울림 순서(`ddeb65a2`) | 울림 화면이 `Load 10`, `Up next 19:12 Load 46`. 원장의 시작 순서(앱 DB 사본을 LXC에서 읽음: `Load 10` → `Load 46` → `Load 42`)와 같다. 사본은 확인 뒤 지웠다 |
| 정리 | `app.larmu.next.debug` 삭제, 기준 상태(Asia/Seoul, auto_time_zone=1, deviceidle 비활성, 옛 패키지 2개 그대로), `redroid-gms-intel` 중지 |

**울림 시작 로그와 FGS·화면 상태까지 본 것이다. 실제 소리·진동, 5초 SLI는 확인하지 않았다(redroid에 소리 출력·진동 HAL 없음).** 지난 cycle 답의 거절은 redroid에서 돌리지 않았다(알림 버튼 수신기는 내보내지 않아 adb로 옛 cycle을 보낼 수 없음). 단위 시험으로만 확인했다.

이 수정의 CI #107(코드 `902bcbe7`, 문서 `c47db401`, 원격 `d2ab4b0d`): 18개 잡 모두 초록, 다시 돌린 잡 없음(https://github.com/jjyn0215/larmu/actions/runs/52274421107). `android (new app)`의 `:core:alarm`·`:feature:ringing`·`:feature:today`·`:app` 시험은 실행됐다(`:core:data`는 캐시).

### R2 2부 2단계 앞부분 2차 리뷰 수정(ADR 0038 결정 6·9), 2026-12-28

바뀐 것:
- 시각이 지난 알람 시계는 PendingIntent만으로 서 있다고 보지 않는다. 시각(가깝게 요청했으면 요청 5초 뒤)이 지났는데 트리거 기록이 없고 PendingIntent만 남았으면 `TRIGGER_CAME`이다. 1분 안이어도 늦은 울림을 묻는다.
- 예외: 이 프로세스에 같은 시각의 트리거가 이미 왔으면(`momentsHere`, 잠금을 기다리기 전에 적음) 그 시각의 나머지는 오는 중으로 보고 1분까지 둔다.
- 다시 요청한 알람 시계는 요청 시각(`registeredAt`)을 새로 적는다.
- 알림 버튼의 cycle을 식별(data `larmu://action/<동작>/<회차>/<cycle>`)에 넣었다. 끝난 울림의 버튼은 취소한다. 옛 앱 버튼(cycle은 extra)도 읽는다.

LXC(자동):

| 항목 | 결과 |
|---|---|
| `:core:alarm:testDebugUnitTest` | 157 통과: 엔진 76, Robolectric 19, `ReservationBudgetTest` 20, `RingTriggerTest` 22, `RingControllerTest` 11, `RingPolicyTest` 5, `RingPlayerTest` 2, 새 `RingingNotificationsTest` 2 |
| 새 시험 | 롤백 뒤 07:00:03(새 프로세스) 대사 → 늦은 울림을 묻고 한 번 울림(리뷰어 시나리오). 같은 시각 트리거가 이 프로세스에 왔으면 10초 뒤 대사도 나머지를 묻지 않고, 새 프로세스면 묻는다. 대사가 도는 중 온 트리거를 그 대사가 앎. 지금 요청한 늦은 울림은 3초 뒤 대사가 다시 묻지 않고, 온 뒤 기록이 없으면 8초 뒤 대사가 다시 묻는다. 07:00 2초 전 다시 요청한 알람 시계는 07:00:01 대사가 다시 묻지 않음. 예산이 1분 안 예약으로 찬 채 잃은 트리거의 늦은 울림 → 거절 없이 대기, 07:01 트리거 대사가 물음. 알림 빌더가 만든 버튼 PendingIntent가 cycle마다 다르고 지난 것의 data가 덮이지 않음, 끝난 울림의 버튼은 취소 |
| 바꾼 시험 | `aDueOccurrenceRingsLateWithinTenMinutesThenIsMissed`: 늦은 울림이 60초 동안 AlarmManager에 남아 있다고 가정하던 확인을 3초(요청 5초 안)로 옮겼다. 알람 시계는 그 사이에 오므로, 60초 뒤에 기록이 없으면 이제 다시 묻는다 |
| `:app` | 11 통과: `RingingFlowTest` 3(알림이 가진 버튼을 실제로 누름, 새 시험 "지난 cycle의 버튼 → 취소돼 있고, 그 식별의 답은 거절, 지금 울림은 계속"), `MainActivityTest` 6, `AlarmReceiverTest` 2. `:feature:ringing` 5 통과 |
| 변이 | 13개를 하나씩 넣었고 모두 1건 이상 실패했다: 시각 기록 안 함 6 / 잠금 안에서 기록 1 / 증거 무시 6 / `FUTURITY` 0 3 / 요청 시각 안 고침 1 / `TRIGGER_CAME` 없음 4 / PendingIntent 없는 것도 `TRIGGER_CAME` 2 / 1분 넘은 것만 봄 1 / `alarmClockGone`에서 빠짐 1 / URI에 cycle 없음 3 / 수신기가 extra만 읽음 1 / 취소 안 함 2 / 취소 무동작 2. "잠금 안에서 기록"과 "`alarmClockGone`에서 빠짐"은 잡을 시험이 없어 보여서, 변이를 돌리기 전에 시험을 더했다(대사 중 온 트리거, 잃은 트리거와 예산). 끝난 뒤 소스를 해시로 대조했다 |

redroid(에이전트, VM `redroid-gms-intel`, Android 15, `-PlarmuNext=true` 디버그 APK `1a8a3eaa`, 알림 권한 허용):

| 항목 | 결과 |
|---|---|
| 같은 시각 100개, 차가운 프로세스(알람 600개, 울리기 전 홈으로 보내고 `am kill`) | 첫 대사: 예약 400, 대기 800, 2.5초. 20:03 트리거 100개가 새 프로세스 하나로 +0.24~+5.73초에 왔다(5초를 넘긴 것은 같은 시각 증거로 지킴). 회차마다 한 번 울림. 늦은 울림·재개 요청 0, `REARM` 0, `TRIGGER_NO_RING` 0. 대사 세 번(+3.3·+5.6·+7.8초), `KEPT_DUE` 77, 다음 회차 채움 100. 트리거 → 울림 시작 중앙값 8 ms, 최대 1.9초 |
| 알림 버튼 식별 | 울림 중 `dumpsys activity intents`: `larmu://action/SNOOZE/<회차>/<cycle 1>`, `.../DISMISS/<회차>/<cycle 1>` |
| 알림의 스누즈를 실제로 누름(알림창, `uiautomator`) | 수신기가 data에서 cycle 1을 읽음(`RING_ACTION cycleId=cycle 1 applied`). 스누즈 예약 섬. cycle 1 버튼 PendingIntent 둘 다 사라짐(취소) |
| 5분 뒤 다시 울림 | 새 cycle 2, 버튼은 cycle 2 식별 둘만 있음. 알림의 `STOP`을 누르자 cycle 2 해제, 버튼 PendingIntent 0 |
| 정리 | `app.larmu.next.debug` 삭제, 기준 상태(Asia/Seoul, auto_time_zone=1, deviceidle 비활성, 옛 패키지 2개 그대로), `redroid-gms-intel` 중지 |

**울림 시작 로그와 알림·PendingIntent 상태까지 본 것이다. 실제 소리·진동은 확인하지 않았다.** 롤백(울림을 적는 중 프로세스가 끝남) 뒤 1분 안 대사는 redroid에서 재현하지 않았다(그 몇 밀리초에 프로세스를 끝낼 방법이 없음). 단위 시험으로만 확인했다. 지난 cycle 식별의 답이 거절되는 것도 단위·Robolectric 흐름 시험으로만 확인했다(수신기를 내보내지 않아 adb로 보낼 수 없음). 기기에서는 그 버튼이 취소돼 있는 것까지 봤다.


### R2 2부 2단계 앞부분 3차 리뷰 수정(Hard problems 재설계, ADR 0038 결정 9·10), 2026-12-28

바뀐 것(판정 전체를 원칙과 네 시각으로 다시 세움, ADR 0038 결정 10):
- `registeredAt`은 AlarmManager가 요청을 받아 준(`SET`) 뒤 읽은 시각이다(받은 때 이후). 알람 시계가 가장 늦게 오는 때는 `firesBy` = max(트리거, `registeredAt` + 5초)다.
- "왔다"(`TRIGGER_CAME`·`TRIGGER_PAST`)는 `firesBy` + `SLACK`(5초)부터 본다. 1분 창의 끝은 `firesBy` + 1분이다.
- 같은 시각 증거(`momentsHere`)는 그 시각 트리거가 이 프로세스에 마지막으로 오거나 처리된 뒤 `SLACK`까지만 쓴다.
- 늦은 울림·재개는 지금 물어도 제때 못 오면 PendingIntent가 있는 알람 위에 묻지 않는다(`TOO_LATE`). 그 부정확 알람은 `firesBy` + 1분 뒤 사라진 것으로 본다.
- 대사가 의심을 남기면 판정이 바뀌는 때를 알리고(`recheckAt`), `Reconciles`가 프로세스 안에서 그때 다시 돈다.
- 무작위 모델 시험 `ReservationModelTest`를 더했다.

LXC(자동):

| 항목 | 결과 |
|---|---|
| `:core:alarm:testDebugUnitTest` | 167 통과: 엔진 76, Robolectric 19, `ReservationBudgetTest` 20, `RingTriggerTest` 26, `RingControllerTest` 12, 새 `ReservationModelTest` 5(기본 280회, 15초), `RingPolicyTest` 5, `RingPlayerTest` 2, `RingingNotificationsTest` 2 |
| 새 시험 | 3차 리뷰 반례 그대로: 07:09:50에 시작한 대사가 07:09:53에 요청하면 07:09:56 대사가 아무것도 묻지 않고, 07:09:58에 와서 울린다. 마감 가드: 07:09:52에 PendingIntent가 있으면 묻지 않고, 없으면 마지막으로 묻는다. 대사가 남긴 의심을 `Reconciles`가 그때 한 번 다시 돈다. 같은 시각 트리거가 오는 동안만 나머지를 지킨다. 앞 프로세스와 함께 사라진 트리거는 나머지가 온 뒤 `SLACK`에 재확인이 묻는다(1분이 아님). `SLACK`보다 오래 막힌 트리거는 다시 묻고 한 번 울린다 |
| 바꾼 시험(판정이 바뀜) | 여섯. (1) `aRingRolledBack…`: 07:00:03 대사는 바로 묻지 않고 07:00:05.001 재확인이 묻는다. (2) `aLateRingJustAsked…`: 경계가 받은 때 + 10초다. (3) 부정확 늦은 울림은 PendingIntent가 있어도 `firesBy` + 1분 뒤 다시 묻는다(옛 `…NotPushedBackWhileItMayStillCome`를 대체). (4) `aLateRingAfterALostTrigger…`(예산): 대사를 +6초로. (5) `onceAnAlarmIsTaken…`: `recheckAt`을 확인한다. (6) `aTriggerOfTheSameMomentHere…`: 트리거가 하나도 오지 않은 10초는 더 지키지 않는다. 막힌 대기열은 늦게 온 트리거로 흉내 내고, 마지막 트리거 + `SLACK`의 재확인을 확인한다 |
| 모델 시험(로컬) | 구성마다 시드 300개(1500회)를 세 번 통과했다(AlarmManager 지연 추가 전, 추가 후, 대기열 막힘 추가 후). 마지막 실행의 EXACT 300회: 울림 3239, 롤백 755, 울리던 중 끊김 2164, 재개 2031, 재확인 1387, 늦은 울림 재요청(`TRIGGER_CAME`) 272, 대기 중인 트리거 위 재요청 115, 대기열 막힘 129, `TOO_LATE` 14, 실패 0 |
| 모델이 찾은 것 | 엔진 버그 하나: 같은 시각 증거를 1분 동안 썼다. 같은 대사에서 요청한 재개 셋 가운데 하나가 앞 프로세스와 함께 사라졌는데, 새 프로세스가 1분 동안 두다가 끊긴 울림의 마감을 넘겼다. 고치는 중에 "프로세스가 시작하기 전 시각만" 안은 기존 시험 `aTriggerWaitingForAPassIsKnownToIt`이 잡았다(묶음 때문에 시작한 프로세스). 모델 자신의 오류와 너무 엄격한 확인도 고쳤다: 재부팅 뒤 멈춘 전달, 울림 창을 판정한 시각, 대기 중인 둘째 사본과 강제종료 뒤 첫 대사가 끝나기 전에 끝난 경우를 "밀었다"고 본 것. 뒤의 둘은 몇 초 늦어짐이라 ADR 0038 "받아들인 것"에 적었다 |
| 변이(시드 200, 모델·`RingTriggerTest`·`RingControllerTest`·`AlarmEngineTest`) | 8개 모두 1건 이상 실패. (M1) 요청 시각 = 대사 시작(3차 리뷰 버그): 3, 모델이 EXACT·PAIRS에서 "기록이 말하는 알람 시계를 밀었다"로 잡음. (M2) `SLACK` 없음: 7. (M3) 마감 가드 없음: 1(단위 시험만). (M4) 같은 시각 증거 1분(옛 규칙): 2(단위 시험만). (M5) 재확인 안 부름: 1(`RingControllerTest`만). (M6) M1+M2+M3(옛 판정): 9. (M7) 같은 시각 재확인 시각 없음: 2. (M8) 늦은 부정확 알람 규칙 없음: 1. 끝난 뒤 소스를 원본과 대조했다 |

CI(GitHub Actions, 원격 커밋 `b18e72c3` = 로컬 `60f6eb7b`):

| 실행 | 결과 |
|---|---|
| [#115](https://github.com/jjyn0215/larmu/actions/runs/52305029367)(push) | 새 Android 잡 초록(`:core:alarm:testDebugUnitTest` 실행, 캐시 아님). 나머지 잡도 초록이고 `web e2e 5/6`만 실패했다. 한글 글꼴을 내려받는 외부 주소가 503을 돌려줬다 |
| [#116](https://github.com/jjyn0215/larmu/actions/runs/52307061515)(같은 커밋, 수동 실행) | 새 Android 잡과 `web e2e 5/6` 초록. `web e2e 4/6`만 실패했다: `responsive.spec.ts` 1024px 일정 편집기. 웹 화면 시험이라 이 변경(Android·문서만)과 무관하고, #115에서는 통과했다 |

redroid(에이전트, VM `redroid-gms-intel`, Android 15, 로컬 `60f6eb7b`를 `-PlarmuNext=true`로 빌드한 디버그 APK, 알림 권한 허용, 2026-12-28 22:47~23:05 KST):

| 항목 | 결과 |
|---|---|
| 같은 시각 100개, 차가운 프로세스(알람 600개, 홈으로 보내고 `am kill`) | 22:52 트리거 100개가 새 프로세스 하나로 +0.25~+4.50초에 왔다(트리거 사이 최대 2.1초, 중앙값 18 ms). 회차마다 한 번 울렸다. 늦은 울림·재개 요청 0, `REARM` 0, `TRIGGER_NO_RING` 0. 대사는 셋(+3.5·+5.9·+8.1초에 끝남)이다. 첫 두 대사가 +5.0초로 잡은 재확인은 셋째 대사에 트리거와 함께 돌았고(`RECHECK+TRIGGER`), 할 일이 없었다. 트리거 → 울림 시작은 중앙값 10 ms, 최대 2.1초 |
| 묶음 도중 충돌(`am crash`, 22:59 묶음 100개, +1.6초) | 앞 프로세스가 64개를 받았다. 63개는 울렸고 1개는 처리 중 끝나 롤백됐다. 충돌 때 보내던 방송 1개는 어느 프로세스에도 오지 않았다. 새 프로세스가 나머지 35개를 받아 울렸다. 잃은 둘은 이렇게 처리됐다. (1) 새 프로세스의 첫 대사(+3.0초 시작)는 `firesBy` + `SLACK` 전이라 두었다. (2) 첫 재확인(+7.5초 시작)은 같은 시각 트리거를 마지막으로 다룬 때(+2.7초) + `SLACK`까지 두었다. (3) 다음 재확인(+10.4초 시작)이 +12.7초에 `TRIGGER_CAME`으로 늦은 울림 둘을 물었고, +19초에 울렸다. 100개 회차가 모두 새 울림을 한 번씩 냈고(최대 1), 끊긴 63개는 한 번씩 재개됐다 |
| 지운 알람의 울림 | 두 시험 사이에 낸 `force-stop`이 22:52 울림 101개를 끊었다. 그 뒤 앱 시작 대사가 재개를 물었고, 그다음 CLEAR로 그 알람들을 지웠다. 재개 예약은 그대로 와서 울렸고, 충돌 뒤에도 한 번씩 다시 재개됐다. PRD 92행(이미 시작된 울림은 본인의 행동으로 끝낸다)대로다 |
| 정리 | `app.larmu.next.debug` 삭제, 기준 상태(Asia/Seoul, auto_time_zone=1, deviceidle ACTIVE, 옛 패키지 2개 그대로), `redroid-gms-intel` 중지 |

**울림 시작 로그까지 본 것이다. 실제 소리·진동은 확인하지 않았다.** 3차 리뷰 반례(요청 호출이 3초 걸림)와 마감 가드는 redroid에서 만들 수 없어 단위 시험과 모델 시험으로만 확인했다.

### R2 2부 2단계 앞부분 4차 리뷰 수정(울림 창 끝의 기다림, ADR 0038 결정 10), 2026-12-29

바뀐 것(ADR 0038 결정 10):
- 기다림의 끝(`lastWait`)을 두었다. 알람 시계의 `SLACK` 기다림, 같은 시각 묶음의 기다림, 늦은 울림·재개의 부정확 알람의 1분 기다림은 max(`firesBy`, 울림의 끝 − `RECHECK_LAG` − 10초)를 넘지 않는다. 그 뒤로는 `firesBy`가 지난 알람 시계를 왔다고 보고 곧바로 묻는다. 기다린 대사의 재확인도 그때로 당긴다.
- 기다려도 되는지는 그 회차를 판정할 때의 시계로 본다(대사 시작이 아님).
- 새로 물은 알람 시계가 거절되고 부정확 알람만 서도, 아직 울릴 옛 알람 시계는 취소하지 않는다(ADR 0035 결정 5를 좁힘). 2000시드 모델 시험이 찾았다.
- 모델 시험을 고쳤다.
  - 1분 예외를 없애고, 고장 뒤 가드가 닫히기 전에 그 회차를 판정한 대사가 있었는지로 본다.
  - 새로 넣은 경우: `SLACK`보다 긴 자기 지연(2%, 5~15초), 창 끝 5~45초 전의 열기(기한마다 20%), 몇 초 안의 다시 열기, 마감 12~40초 전의 끊김(울림의 20%).
  - 기한 앞 강제종료 뒤 창 끝 8~32초 전까지 앱을 닫아 두는 경우도 넣었다(실행의 80%). 그때 물은 트리거의 70%는 기록 전에 끝난다.
  - 약속 값은 모델이 따로 둔다. `LARMU_MODEL_ALL`을 더했다.

LXC(자동):

| 항목 | 결과 |
|---|---|
| `:core:alarm:testDebugUnitTest` | 174 통과: 엔진 77, Robolectric 19, `ReservationBudgetTest` 20, `RingTriggerTest` 32, `RingControllerTest` 12, `ReservationModelTest` 5(기본 280회, 16초), `RingPolicyTest` 5, `RingPlayerTest` 2, `RingingNotificationsTest` 2 |
| 새 시험 | 4차 리뷰 반례 그대로(`aLateRingLostNearTheEndOfItsWindowIsAskedAgainAtOnce`): 07:09:42에 물은 늦은 울림이 07:09:47에 왔고, 기록 전에 프로세스가 끝났다. 07:09:48 대사가 곧바로 묻고, 07:09:53에 울린다. 나머지 새 시험은 아래 다섯이다.<br>(1) 창 끝 가까이에서 기다린 대사의 재확인은 07:09:45.001이다(`SLACK` 뒤인 07:09:47.001이 아님). 그 재확인이 묻는다.<br>(2) 원장 읽기에 3초 걸린 대사는 판정할 때의 시계로 보고 곧바로 묻는다.<br>(3) 같은 시각 묶음의 기다림과 부정확한 늦은 울림의 기다림에도 같은 끝이 있다.<br>(4) 같은 시각 트리거가 창 끝의 늦은 울림을 붙잡지 않는다.<br>(5) 한도로 거절된 알람 시계 교체 뒤에는 옛 알람 시계가 남아 한 번 울린다 |
| 바꾼 시험(판정이 바뀜) | 하나다. `aLateRingIsGivenItsTimeFromWhenAlarmManagerTookIt`(3차 리뷰 반례)의 재확인 시각은 이제 받은 때 + 5초 + 1 ms다. 창 끝이 가까워 `firesBy`에서 기다림이 끝나기 때문이다 |
| 모델 시험, 고친 엔진(로컬, `LARMU_MODEL_ALL`) | 모델을 다듬는 동안 구성마다 시드 400개·1000개를 여러 번 돌렸다. 최종 모델로는 구성마다 400개가 통과했다.<br>구성마다 2000개(1만 회)에서는 CAP 한 번이 실패했다(시드 4001036). 강제종료 뒤 모두를 다시 묻는 대사가 두 번 돌았고, 둘째 대사에서 한도 때문에 알람 시계 교체가 거절되고 부정확 알람만 섰다. 그때 1.6초 뒤 울릴 살아 있는 옛 알람 시계를 취소했다.<br>엔진을 고친 뒤 그 시드는 통과했고, 구성마다 2000개를 다시 돌렸다: 1만 회가 모두 통과했다(CAP·EXACT·LIMITED·SMALL·PAIRS 2000회씩). CAP 밖 구성은 울림 수까지 고치기 전과 같다.<br>기본 시드에서 지나간 경로(EXACT 100회): 창 끝 롤백 38, 창 끝까지 닫힘 48, 마감 직전 끊김 15, `TOO_LATE` 27 |
| 모델 자신의 오류(고침) | 넷이다.<br>(1) 울림 창이 끝난 뒤 AlarmManager가 들고 있던 알람을 바꾼 것을 "뺐다"로 봤다.<br>(2) 대사가 바빠 마감 뒤에 끊긴 울림을 끊긴 것으로 셌다.<br>(3) 마감 뒤 시간 초과가 바꾼 알람을 "`SLACK`보다 오래 붙잡음" 예외에서 뺐다.<br>(4) 롤백되거나 유실된 방송을 처리되지 않은 것으로 셌다 |
| 모델이 고치기 전 엔진을 잡는가 | 3차 리뷰 커밋의 엔진(`RECHECK_LAG` 상수만 더함)을 시드 400개로 돌렸다. EXACT 8, SMALL 17, PAIRS 1이 실패했다. 기본 시드에서도 EXACT 4/100, SMALL 2/60이 실패한다.<br>흔적은 리뷰 반례와 같은 계열이다. (1) 끊긴 재개를 1.2초 뒤 다시 열었는데 `SLACK`을 기다리다 가드에 걸렸다. (2) 같은 시각 묶음의 기다림 뒤 가드에 걸렸다. (3) 권한 회수 뒤 부정확 알람의 1분 기다림 |
| 변이(모델 시드 400, 단위 시험) | (M1) 기다림의 끝 없음: 모델이 EXACT 23, SMALL 25, PAIRS 1을 잡았다.<br>(M2) 재확인 시각을 당기지 않음: 모델은 못 잡고 `RingTriggerTest` 셋이 잡았다.<br>(M3) 마감 가드 없음: 모델이 "울림 끝을 넘겨 밂"으로 CAP 6, EXACT 13, SMALL 19, PAIRS 5를 잡았다.<br>(M4) `RECHECK_LAG` 0: 모델이 EXACT 10, SMALL 17, PAIRS 1을 잡았다.<br>(M5) 기다림을 대사 시작 시각으로 판정: 모델은 못 잡고 `aSlowPassJudgesWhetherItMayWaitAsItReachesTheOccurrence`가 잡았다.<br>(M6) 거절된 알람 시계를 취소함(고치기 전 동작): 새 단위 시험이 잡았다.<br>M1~M5는 거절된 알람 시계 수정 전 엔진 기준이다. 끝난 뒤 소스를 원본과 대조했다 |

CI(GitHub Actions): [#121](https://github.com/jjyn0215/larmu/actions/runs/52336674653)(코드 원격 `27deedbb` = 로컬 `37abe156`, 문서 원격 `84fedb64` = 로컬 `312641c3`). 18개 잡이 모두 초록이고 재실행은 없었다. 새 Android 잡에서 `:core:alarm:testDebugUnitTest`가 캐시 없이 실행됐다.

redroid: 이번에는 돌리지 않았다. 바뀐 판정은 울림 창 끝 몇 초와 한도 거절의 경계다. redroid에서는 그 시점을 맞춰 만들 수 없어 단위 시험과 모델 시험으로만 확인했다. 3차 리뷰의 redroid 결과(같은 시각 100개, 묶음 도중 충돌)는 이 변경 전 커밋의 것이다.

### R2 2부 2단계 앞부분 5차 리뷰 수정(마감 가드를 묻기 직전에 다시 읽음, ADR 0038 결정 10), 2026-12-29

바뀐 것(ADR 0038 결정 10, 사용자 결정으로 이 건만):
- 마감 가드를 AlarmManager에 묻기 직전에 그때 시계로 다시 읽는다(원장에 회차를 쓴 뒤). 닫혔으면 묻지 않는다. 새로 묻는 회차에서 아직 받아들여진 요청이 없으면 두 알람의 PendingIntent를 보고, 있는 것과 기록을 그대로 둔다(`KEPT_DUE` `TOO_LATE`, `asking` 필드). 그 뒤의 요청이면 그 요청만 뺀다.
- 모델 시험을 고쳤다.
  - 대사의 원장 쓰기(회차, 예약, 감시 작업의 부팅, 취소, 마감)에 지연을 넣었다. 대개 20ms 안이고, 6%는 1초 안, 2%는 1~7초다.
  - 기기가 바쁜 때를 넣었다. 기한마다 50%는 창 끝 12~26초 전부터, 창 끝 롤백 뒤 다시 열 때의 80%는 그때부터 그 울림의 끝까지다. 그동안 쓰기마다 1~3초 걸리고, 그동안 놓일 알람은 2~4.9초 늦게 온다.
  - 들고 있는 알람 시계 위에 가드가 닫힌 뒤 늦은 울림·재개를 묻지 않는지 직접 확인한다. 기다림의 끝 검사의 "판정한 때"는 그 회차를 원장에 쓰기 시작한 때로 센다.

LXC(자동):

| 항목 | 결과 |
|---|---|
| `:core:alarm:testDebugUnitTest` | 175 통과: 엔진 77, Robolectric 19, `ReservationBudgetTest` 20, `RingTriggerTest` 33, `RingControllerTest` 12, `ReservationModelTest` 5(기본 280회, 16초), `RingPolicyTest` 5, `RingPlayerTest` 2, `RingingNotificationsTest` 2 |
| 새 시험 | 리뷰 반례 그대로다(`theDeadlineGuardIsReadAgainAsAlarmManagerIsAsked`). 07:09:44에 물은 늦은 울림(07:09:49까지 옴)을 AlarmManager가 아직 들고 있다. 07:09:49 대사는 그것을 왔다고 보지만, 원장 쓰기에 3초가 걸려 07:09:52에 다시 본 가드가 닫혀 있어 묻지 않는다. 들고 있던 알람이 07:09:53에 와서 한 번 울린다.<br>고치기 전 엔진(4차 리뷰 커밋)에서는 알람 시계를 다시 물어 실패한다 |
| 바꾼 시험 | 없다 |
| 모델 시험, 고친 엔진(로컬, `LARMU_MODEL_ALL`) | 기본 280회 통과. 구성마다 2000시드(1만 회) 통과(457초) |
| 모델이 고치기 전 엔진을 잡는가 | 4차 리뷰 커밋의 엔진으로 돌렸다. 기본 280회에서 3회 실패한다(EXACT 1/100, SMALL 2/60). 그중 2회는 실제 놓침으로도 잡힌다(끊긴 울림이 마감 전에 재개되지 않음, 기한을 놓침). 구성마다 500시드에서는 18/2500이 실패한다(EXACT 4, SMALL 10, CAP 2, PAIRS 2).<br>흔적은 리뷰 반례 그대로다(SMALL 시드 2000062). 창 끝 롤백 뒤 다시 연 프로세스가 늦은 울림을 물었고(쓰기 2.6초), 그 알람은 06:43:47.098까지 온다. 06:43:48.099 재확인 대사가 왔다고 보고 다시 묻기로 했다. 쓰기에 2.2초 걸려 가드가 닫힌 06:43:50.523에 물었고, 06:43:51.4에 올 알람이 밀렸다. 새 알람은 06:44:00.3에 전달돼 창 끝(06:44:00)을 넘겼다 |
| 모델을 다듬은 과정 | 처음에는 쓰기 지연만 넣었다. 고치기 전 엔진이 기본 시드에서 통과했고, 구성마다 500시드에서 2/2500만 가드 확인 검사로 실패했다.<br>바쁜 때 알람도 늦게 오게 하자 9/2500이 됐다. 그래도 EXACT는 거의 잡지 못했다. 흔적을 보니 강제종료 뒤 모두를 다시 묻는 대사가 바쁜 때와 겹쳐 길어지면 반례 흐름이 끊겼다.<br>그래서 롤백 뒤 다시 열 때부터 바쁜 때를 두고 분포를 다듬었다. 18/2500이 실패하고, 기본 시드에서도 실패한다 |
| 첫 구현과 다른 점 | 처음에는 "요청이 AlarmManager에 갔는가"로 두 알람을 볼지 정했다(이 엔진도 2000시드 1만 회 통과). 거절된 첫 요청 뒤의 요청이 받아들여지면 다른 쪽 옛 알람을 취소하므로, "받아들여진 요청이 있는가"로 바꿨다. 울림 수는 CAP 한 곳만 달라졌다(7807 → 7808) |
| 다시 돌리지 않음 | 변이 시험(4차 리뷰의 M1~M6)은 이번에 다시 돌리지 않았다. 고치기 전 엔진 대조만 했다. 끝난 뒤 소스를 원본과 대조했다 |

CI(GitHub Actions): [#125](https://github.com/jjyn0215/larmu/actions/runs/52458249412)(코드 원격 `115f21ac` = 로컬 `a0382ba4`, 문서 원격 `4ee9d307` = 로컬 `c5efddf3`). 18개 잡이 모두 초록이고 재실행은 없었다. 새 Android 잡에서 `:core:alarm:testDebugUnitTest`가 캐시 없이 실행됐다.

redroid: 이번에도 돌리지 않았다. 바뀐 것은 요청 앞 원장 쓰기가 몇 초 걸려 울림 창 끝 10초에 드는 경계다. redroid에서는 그 시점을 맞춰 만들 수 없어 단위 시험과 모델 시험으로만 확인했다.

### R2 2부 2단계 뒷부분 1(복구 수신기와 주기 대사, ADR 0040), 2026-12-29

앞 단계에서 적지 않은 CI(이 브랜치, `CI` 워크플로):

| 실행 | 커밋 | 결과 |
|---|---|---|
| [#110](https://github.com/jjyn0215/larmu/actions/runs/52283397105) | 원격 `62fb0026`(2-2a 2차 리뷰 수정의 첫 push) | 실패: 새 흐름 시험 `aButtonOfAnEarlierCycleLeavesTheRingThatFollowed`가 스누즈 예약을 쓰기 전에 읽었다(시험의 경쟁). `92258a73`에서 예약을 기다리게 고쳤다. 공용 UI 한 잡은 Maven Central 429 |
| [#112](https://github.com/jjyn0215/larmu/actions/runs/52285426970) | 원격 `d2838ed7`(코드 `1a8a3eaa`, 문서 `74a20fd1`, 시험 `92258a73`) | 18개 잡 모두 초록, 재실행 없음. 새 Android 잡의 `:core:data`·`:core:alarm`·`:feature:ringing`·`:feature:today`·`:app` 시험이 실행됐다 |
| [#117](https://github.com/jjyn0215/larmu/actions/runs/52310946956) | 원격 `e0030843`(3차 리뷰 문서) | 취소(같은 브랜치에 새 push) |
| [#118](https://github.com/jjyn0215/larmu/actions/runs/52311860920) | 원격 `f03692d9`(3차 리뷰 문서 `cb94b877`) | 초록 |
| [#122](https://github.com/jjyn0215/larmu/actions/runs/52338928122) | 원격 `a4da5acd`(4차 리뷰 문서 `165d9f2e`) | 초록 |
| [#126](https://github.com/jjyn0215/larmu/actions/runs/52459746547) | 원격 `3db16717`(5차 리뷰 문서 `9aed18e6`) | 초록. 2-2a 승인 커밋 |

바뀐 것(ADR 0040, 판정은 그대로):
- 복구 수신기 `app.larmu.engine.RecoveryReceiver`: BOOT_COMPLETED, LOCKED_BOOT_COMPLETED, MY_PACKAGE_REPLACED, TIME_SET, TIMEZONE_CHANGED, SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED. 잠금 해제 뒤면 `goAsync` 안에서 `reconcileAll`을 끝까지 돌리고 방송을 마친다. 잠금 해제 전에는 로그만.
- 주기 대사: WorkManager 고유 주기 작업(`larmu.reconcile`, `app.larmu.engine.ReconcileWorker`), 15분, 첫 실행도 15분 뒤, `KEEP`. WorkManager는 첫 잠금 해제 뒤 필요할 때 시작한다.

LXC(자동):

| 항목 | 결과 |
|---|---|
| `:app:testDebugUnitTest` | 17 통과(새 `RecoveryTest` 6) |
| `:core:alarm:testDebugUnitTest` | 175 통과(바뀐 시험 없음). 병합 매니페스트의 WorkManager 시작 초기화가 시험 앱에서도 돈다 |
| 새 시험(`RecoveryTest`) | 복구 방송 다섯이 각각 대사를 끝낸 뒤 방송을 마친다(`goAsync`, 마친 때 `RECONCILED`의 원인 확인). 재부팅(알람·PendingIntent 지움, `BOOT_COMPLETED` 수 +1) 뒤 `BOOT_COMPLETED`가 알람 시계 둘을 다시 묻는다. 잠금 해제 전에는 여섯 방송 모두 `goAsync` 없이 로그만 남기고 대사도 WorkManager도 건드리지 않는다. 받지 않는 방송은 무시. 주기 작업은 하나이고 다시 예약해도 같은 작업이며(첫 실행 지연 15분), 그 지연이 지나면 `PERIODIC` 대사를 한다. 매니페스트: 여섯 방송이 `RecoveryReceiver`(directBootAware, 내보내지 않음)에 닿고 WorkManager 시작 초기화가 빠졌다 |
| 변이 9개 | 모두 시험에 걸림: 대사 전에 방송을 마침, 수신기의 잠금 확인 없앰, 주기 예약의 잠금 확인 없앰, `KEEP` 대신 다시 넣기, 첫 실행 지연 없앰, 시작 초기화 남김, 매니페스트에서 TIME_SET 뺌, 작업이 대사하지 않음, 복구 수신기가 주기 대사를 예약하지 않음. 끝난 뒤 `git checkout`으로 되돌리고 작업 트리가 깨끗한지 확인 |

redroid(에이전트, VM `redroid-gms-intel`, Android 15, 로컬 `c68730eb`를 `-PlarmuNext=true`로 빌드한 디버그 APK, 2026-12-29 15:19~15:36 KST). 로그는 `LarmuEngine` 태그(옛 앱 `app.larmu.debug`의 로그도 같은 태그라 사건 이름으로 가렸다):

| 시나리오 | 결과 |
|---|---|
| 설치 뒤 앱 시작 | `APP_START` 대사, 감시 작업 예약. WorkManager 작업은 자기 네임스페이스(`androidx.work.systemjobscheduler`)의 ID 1000, 첫 실행 +14분 47초. 감시 작업과 따로다 |
| 알람 셋(`LOAD`, 15:26·15:28·15:30 매일) | `DEBUG_LOAD` 대사가 알람 시계 6개를 물었다 |
| 시간대 변경(`cmd alarm set-timezone America/New_York`) | `RECOVERY TIMEZONE_CHANGED` → 대사 `armed 0`(24 ms). AlarmManager의 예약은 같은 순간(`origWhen` 밀리초 그대로, 표시만 01:26) |
| 업데이트(`install -r`) | `RECOVERY PACKAGE_REPLACED` → 대사 `armed 0`, 감시 작업 `STANDING`. 업데이트는 예약과 감시 작업을 지우지 않는다 |
| 재부팅(`docker restart`) | `LOCKED_BOOT` 대사가 6개를 다시 물었다(기록이 앞 부팅의 것, 감시 작업 `UNSET`). redroid는 잠금 암호가 없어 `LOCKED_BOOT_COMPLETED` 때 이미 잠금 해제 상태다. 이어서 `BOOT` 대사 `armed 0`. WorkManager 작업은 재부팅 뒤에도 같은 시각으로 남았다 |
| 재부팅 뒤 트리거 | 15:26:00.021에 트리거, 같은 밀리초 대에 `RING_STARTED`. 대사가 다음 회차(12-31 15:26)를 채웠다 |
| 주기 대사 | 15:35:01에 `PERIODIC` 대사(울리는 셋은 `RINGING_HERE`, `armed 0`, 21 ms). 다음 실행이 +14분 58초로 다시 잡혔다 |
| 정리 | `app.larmu.next.debug` 삭제, 기준 상태(Asia/Seoul, auto_time_zone=1, deviceidle 비활성, 옛 패키지 2개 그대로), `redroid-gms-intel` 중지 |

**예약과 울림 시작 로그까지 본 것이다. 실제 소리·진동은 확인하지 않았다.** 시계 변경(`TIME_SET`)은 redroid에서 하지 않았다: 컨테이너의 시계는 VM 커널 시계라 바꾸면 VM 전체가 바뀐다. 단위 시험으로만 확인했다. 정확 권한 허용 방송은 API 31·32에서만 생긴다(redroid는 API 35, `USE_EXACT_ALARM`). 역시 단위 시험만 했다. 암호 잠금이 있는 기기의 `LOCKED_BOOT_COMPLETED`(로그만)와 그 뒤 `BOOT_COMPLETED`는 사용자 실기기 몫이다(매트릭스 A 부팅).

### R2 2부 2단계 뒷부분 1 첫 리뷰 수정(복구 방송이 대사를 기다리지 않음, 트리거는 받은 때로 판정, ADR 0040 결정 1·5·6), 2026-12-29

앞 push의 CI:

| 실행 | 커밋 | 결과 |
|---|---|---|
| [#129](https://github.com/jjyn0215/larmu/actions/runs/52465724379) | 원격 `a8411ea2`(코드 `c68730eb`, 문서 `02516f44`) | 18개 잡 모두 초록, 재실행 없음. 새 Android 잡의 시험이 모두 실행됐다(캐시 아님) |

반려: 복구 수신기가 `goAsync` 안에서 대사를 끝까지 돌리는 동안, 같은 프로세스의 알람 방송이 방송 대기열에서 기다린다(AlarmManager는 한 프로세스에 트리거를 하나씩 넘긴다). 부팅 대사가 07:09:53에 물은 07:00 늦은 울림이 07:09:58에 와도, 대사가 07:10을 넘겨 끝나면 엔진이 처리한 때로 판정해 울리지 않는다. 부팅 시험은 예약 개수만 봤다.

바뀐 것(예약 판정, 마감 가드, 늦은 울림 창은 그대로):
- 복구 수신기는 대사를 WorkManager 작업(`ReconcileWorker`, 원인 입력, 태그 `larmu.recover`, API 31+ expedited)으로 넘기고, 작업이 적히면 방송을 마친다. WorkManager가 프로세스 안에서 곧바로 돌리고(`GreedyScheduler`) 그 job이 끝날 때까지 프로세스를 붙잡는다. WorkManager가 실패하면 프로세스 안 묶음으로 돈다(`RECOVERY_IN_PROCESS`).
- 트리거는 수신기가 맨 먼저 읽은 받은 때(`receivedAt`)로 판정하고 적는다. 와서 기다리는 트리거가 있으면 새 대사를 시작하지 않는다. 기다려야 하는 트리거는 방송을 먼저 마친다(`TRIGGER_WAITING`).

LXC(자동):

| 항목 | 결과 |
|---|---|
| `:core:alarm:testDebugUnitTest` | 179 통과(`RingTriggerTest` 새 시험 4) |
| `:app:testDebugUnitTest` | 22 통과. 그 뒤 더한 `RingingFlowTest.aTriggerIsJudgedAsOfWhenTheReceiverGotIt`는 `RingingFlowTest`(5)만 다시 돌려 통과. 아래 변이 기준 실행에서 `RecoveryTest` 8, `AlarmReceiverTest` 4, `RingingFlowTest` 5, `RingTriggerTest` 37 통과 |
| `:feature:ringing`·`:feature:today` | 5·4 통과 |
| 새 시험(엔진) | 부팅 대사가 07:09:53에 늦은 울림을 묻고 07:10:05까지 알람 코어를 붙잡는 동안 07:09:58에 온 트리거가 받은 때로 판정돼 울린다(수신기에 기다림을 알림). 그사이 07:09:55에 요청된 재확인 대사는 그 트리거 뒤에 돈다(먼저 돌면 놓침으로 적는다). 수신기가 알린 받은 때로 판정한다. 기다리지 않는 트리거는 기다림을 알리지 않는다 |
| 새 시험(앱) | 복구 방송 다섯이 각각 대사가 알람 코어를 붙잡은 채로 방송을 마치고(`RECOVERY_SCHEDULED`), 그 뒤 대사가 그 원인으로 끝나며 작업 다섯이 모두 `SUCCEEDED`. 복구 작업 요청은 제약·지연 없고 API 31에서 expedited, 30에서 아님. WorkManager 데이터베이스를 닫으면 프로세스 안 묶음으로 대사한다. 대사를 기다려야 하는 트리거는 방송을 먼저 마치고 그 뒤 처리된다. 기다리지 않는 트리거는 처리한 뒤 마친다. 끝에서 끝: 재부팅 뒤 `BOOT_COMPLETED` 대사(WorkManager 작업)가 07:09:53에 늦은 울림을 묻고 07:10:05까지 붙잡는 동안 07:09:58에 온 트리거가 방송을 먼저 마치고 07:09:58로 울린다. 수신기가 읽은 시각 직후 시계가 7초 넘어가도 읽은 시각으로 울린다 |
| 바꾼 시험 | `RecoveryTest`: "대사를 끝낸 뒤 방송을 마친다"를 "대사를 기다리지 않고 마친다"로 바꿨다. 재부팅·주기 시험은 대사를 기다린 뒤 확인한다 |
| 변이 12개 | 모두 시험에 걸림: 처리한 때로 판정, 수신기의 받은 때 무시(엔진), 트리거 우선 없앰, 기다림을 알리지 않음, 늘 알림, 기다릴 때 방송을 붙잡음, 수신기가 받은 때를 넘기지 않음, 복구 수신기가 대사를 기다림, API 31에서 expedited 아님, 30에서도 expedited, 프로세스 안 대체 없앰, 작업이 원인을 무시. 끝난 뒤 저장해 둔 내용으로 되돌리고 작업 트리가 커밋과 같은지 확인 |

redroid(에이전트, VM `redroid-gms-intel`, Android 15, 로컬 `ba6fd566`을 `-PlarmuNext=true`로 빌드한 디버그 APK, 2026-12-29 16:19~16:25 KST):

| 시나리오 | 결과 |
|---|---|
| 알람 600개(`LOAD` 같은 시각 100개 16:24, 나머지 2분 간격) | `DEBUG_LOAD` 대사 2560 ms, 예약 400·대기 800 |
| 16:23:41에 `docker restart`(16:24의 100개는 재부팅 중 지나감) | `RECOVERY LOCKED_BOOT` 16:24:09.824 → `RECOVERY_SCHEDULED` 16:24:10.050, `RECOVERY BOOT` 16:24:10.065 → `RECOVERY_SCHEDULED` 16:24:10.153. 두 방송 모두 작업이 적히자 끝났다(226 ms·88 ms, WorkManager 첫 초기화 포함). 대사는 작업이 돌렸다: `LOCKED_BOOT` 5369 ms(예약 480, 그중 늦은 울림 100을 16:24:13.575~14.151에 물음), 이어서 `BOOT` 1419 ms(예약 0) |
| 늦은 울림 100개의 트리거 | 16:24:18.575~19.657에 100개 모두 왔다. 첫 트리거 1초 뒤 시작한 묶음 대사(16:24:19.6~21.306, 1706 ms)가 알람 코어를 붙잡는 동안 온 46개는 방송을 먼저 마쳤다(`TRIGGER_WAITING`). 그래서 100개 모두 19.657까지 받았다. 고치기 전이면 46개는 대사가 끝난 21.3 뒤에야 닿았을 것이다. 울림 시작(`RING_STARTED`)은 16:24:18.595~21.661에 100개, 회차마다 한 번, 놓침·`NO_RING` 0 |
| 정리 | `app.larmu.next.debug` 삭제, 기준 상태(Asia/Seoul, auto_time_zone=1, deviceidle 비활성, 옛 패키지 2개 그대로), `redroid-gms-intel` 중지 |

**울림 시작 로그까지 본 것이다. 실제 소리·진동은 확인하지 않았다.** 리뷰어의 경로 그대로, 즉 복구 대사가 늦은 울림을 묻고 5초 넘게 더 돌아 그 트리거가 복구 대사 중에 오는 경우는 redroid에서 맞추지 못했다. 이번 실행에서는 늦은 울림을 물은 뒤 1.3초 만에 대사가 끝났다. 그 경로는 단위 시험과 앱 시험(끝에서 끝)으로만 확인했다. redroid에서는 같은 장치, 즉 대사 중에 온 트리거가 방송을 먼저 마치고 받은 때로 판정되는 것을 트리거 묶음 대사로 봤다.

### R2 2부 2단계 뒷부분 1 2차 리뷰 수정(받은 트리거는 처리될 때까지 손에, 울림의 끝은 처리한 때로, ADR 0040 결정 7·8), 2026-12-29

Hard problems에서 고쳤다. 앞 push의 CI:

| 실행 | 커밋 | 결과 |
|---|---|---|
| [#130](https://github.com/jjyn0215/larmu/actions/runs/52472800451) | 원격 `4b7445f3`(코드 `ba6fd566`, 문서 `2ab63fb8`) | 18개 잡 모두 초록 |

반려 3건:
1. 대사가 07:09:57에 알람 코어를 잡고 원장을 읽는 동안 07:09:58에 트리거를 받는다. 대사는 07:10 뒤에 읽은 시계로 그 회차를 놓침으로 적고 마감한다. 뒤에서 트리거가 07:09:58로 판정해도 닫힌 회차라 울리지 않는다.
2. 마감 07:10:00인 cycle의 재개 트리거를 07:09:58에 받아 07:10:05에 처리하면 엔진이 재개를 돌려준다. 컨트롤러는 FGS나 제한 알림부터 부르고 그다음에 0초 타이머를 건다.
3. 함께 기다리던 쌍의 두 트리거가 같은 cycle을 두 번 시작한다. 첫 트리거가 `RingStarted`를 적고 알람 코어를 놓은 뒤 울림 목록에 올리기 전에 두 번째가 들어가기 때문이다. 둘 다 제한 경로면 같은 알림이 두 번 올라 소리가 다시 날 수 있다.

바뀐 것(ADR 0040 결정 7. 예약 판정인 ADR 0038 결정 9·10은 그대로):
- 손(`Arrivals`, 프로세스 메모리, Hilt 싱글턴):
  - 수신기는 트리거를 손에 먼저 넣고 그다음 받은 때를 읽는다.
  - 처리가 끝나면 뺀다. 실패로 끝나도 뺀다.
  - 수신기와 알람 코어가 같은 손을 쓴다.
- 대사는 손에 있는 회차를 그대로 둔다(`LEFT_TO_TRIGGER`):
  - 판정할 때와 AlarmManager에 묻기 직전에 본다.
  - 적지도, 묻지도, 취소하지도 않는다.
  - 그 예약은 남기고, 예산에는 울리고 있는 회차처럼 센다.
  - 대사의 시계는 앞당기지 않는다.
- 울림의 끝은 처리한 때의 시계로 본다:
  - 알람 코어는 적기 전과 적은 뒤에 본다. 끝났으면 `TRIGGER_NO_RING RING_OVER`를 남기고 울림 목록에 올리지 않는다. 그 cycle은 다음 대사가 시간 초과로 적는다.
  - 컨트롤러는 울리기 직전에 다시 본다. 끝났으면 `RING_OVER`를 남기고, 목록에서 먼저 뺀 다음 시간 초과를 적는다.
- 알람 코어가 시작한 울림은 알람 코어를 놓기 전에 울림 목록에 올린다:
  - 같은 cycle의 다음 트리거는 `TRIGGER_ALREADY_RINGING`이 된다.
  - 컨트롤러는 목록에 없는 울림을 울리지 않는다.
  - fail-open 울림은 컨트롤러가 올린다.
- 새 대사는 손이 빌 때까지 기다린다(`lockAfterTriggers`). 지연을 줄이는 몫만 한다.
- 2-2b-2(Direct Boot 사본)의 트리거 경로 경계를 ADR 0040 결정 8에 적었다.

LXC(자동):

| 항목 | 결과 |
|---|---|
| `:core:alarm:testDebugUnitTest` | 184 통과<br>엔진 77, Robolectric 19, `ReservationBudgetTest` 20, `RingTriggerTest` 40, `RingControllerTest` 14, `ReservationModelTest` 5(기본 280회, 17~20초), `RingPolicyTest` 5, `RingPlayerTest` 2, `RingingNotificationsTest` 2 |
| `:app:testDebugUnitTest` | 25 통과<br>`AlarmReceiverTest` 4, `MainActivityTest` 6, `RecoveryTest` 8, `RingingFlowTest` 7 |
| 새 시험(엔진, 리뷰 반례 그대로) | `aPassLeavesAnOccurrenceWhoseTriggerCameToThatTrigger`: 재부팅 뒤 07:09:53에 물은 07:00 늦은 울림이 있다. 새 프로세스의 첫 대사가 07:09:57에 알람 코어를 잡고, 감시 작업 조회로 07:10:01까지 붙잡은 뒤에야 시계를 읽는다. 07:09:58에 온 트리거는 07:09:58로 울리고, 원장에 놓침도 마감도 없다.<br>`aResumedRingOverByTheTimeItsTriggerIsHandledStartsNothing`: 마감 07:10:00인 cycle의 재개 트리거를 07:09:58에 받아 07:10:05에 처리한다. `NoRing(RING_OVER)`를 돌려주고 울림 목록이 비며, 다음 대사가 시간 초과를 적는다.<br>`theOtherAlarmOfAPairHandledRightAfterFindsTheRingRinging`: 쌍의 두 알람이 부팅 대사 뒤에서 함께 기다린다. 시험은 울림을 어디에도 올리지 않는다. 하나는 시작하고 다른 하나는 `AlreadyRinging`이며, `RingStarted`는 하나다 |
| 새 시험(컨트롤러) | `aRingWhoseEndCameWhileItWasRecordedNeverSounds`: 재개 울림을 적는 동안(쓰기마다 1초) 마감이 지난다. 소리가 없고, 울림 목록에 오르지 않고, `TRIGGER_NO_RING RING_OVER`가 남는다. 다음 대사가 시간 초과를 적는다.<br>`aRingWhoseEndComesAsTheControllerGetsItIsOutOfTheRingsBeforeItsEndIsRecorded`: 알람 코어가 목록에 올린 뒤 컨트롤러가 받기 전에 끝이 온다. 소리가 없고 `RING_OVER`가 남는다. 시간 초과를 적는 순간 그 울림은 이미 목록에 없다 |
| 새 시험(앱) | `theReceiverTakesTheTriggerInBeforeItReadsWhenItCame`: 수신기가 시각을 읽는 순간 트리거가 이미 손에 있다.<br>`theReceiverAndTheAlarmCoreShareOneHand`: 손에 트리거가 있는 동안 Hilt가 만든 알람 코어의 대사가 시작하지 않는다. 손이 비면 끝난다 |
| 고치기 전 코드(`2ab63fb8`) | 새 엔진·컨트롤러 시험 5개가 모두 실패한다. `RingTriggerTest`·`RingControllerTest`의 나머지 49개는 통과한다. 앱 시험 2개는 `Arrivals`가 없어 컴파일되지 않는다 |
| 변이 3개 | 모두 시험에 걸린다. 끝난 뒤 저장해 둔 내용으로 되돌리고 대조했다.<br>- 알람 코어가 적은 뒤 끝을 다시 보지 않음: `aRingWhoseEndCameWhileItWasRecordedNeverSounds`<br>- 컨트롤러가 시간 초과를 적은 뒤 목록에서 뺌: `aRingWhoseEndComesAs…`<br>- `Arrivals`가 싱글턴이 아님: 앱 시험 2개 |
| 모델 시험 다시 씀 | 프로세스 안을 동시에 돌린다(가상 시간, 단일 스레드 디스패처). 앱의 울림 컨트롤러, 묶음 대사, 재확인을 그대로 쓴다.<br>- 대사가 원장을 읽고 쓰는 동안 트리거가 닿는다. 읽기·쓰기 지연과 첫 읽기의 데이터베이스 열기가 있다.<br>- 수신기가 트리거를 손에 넣는다. 기다리는 트리거는 방송을 먼저 마치고, 쌍의 두 알람이 함께 기다린다. 앞 트리거가 알람 코어를 넘기면 다음 것이 곧바로 돈다.<br>- 복구 방송(재부팅·업데이트 뒤)이 돈다. WorkManager 작업은 프로세스가 먼저 끝나면 다음 프로세스에서 다시 돈다. 주기 대사는 15분마다 돌고 가끔 늦다.<br>새 검사: 끝난 울림은 울리지 않는다. 제때 받은 트리거는 울린다(끝난 뒤 처리된 재개와, 처리 전에 프로세스와 함께 끝났는데 그때가 창 끝 뒤인 경우는 뺀다) |
| 모델 시험, 고친 엔진(`LARMU_MODEL_ALL`) | 기본 280회 통과. 구성마다 2000시드(1만 회) 통과(451초).<br>EXACT 2000회가 지나간 경로: `LEFT_TO_TRIGGER` 1144, `TRIGGER_NO_RING RING_OVER` 146, 알람 코어 넘김 182, 컨트롤러가 받기 전에 끊긴 울림 7, `TRIGGER_ALREADY_RINGING` 258, 주기 대사 12744, 방송을 먼저 마치고 기다린 트리거 2429, 재확인 8690.<br>PAIRS: `TRIGGER_ALREADY_RINGING` 11328, `LEFT_TO_TRIGGER` 2112 |
| 모델이 고치기 전 엔진을 잡는가 | `2ab63fb8`의 엔진으로 기본 280회 중 40회 실패(EXACT 13/100, PAIRS 14/60, SMALL 7/60, LIMITED 4/30, CAP 2/30). 반려 1은 31회, 2는 4회, 3은 7회에서 잡힌다(겹침 있음). 흔적은 리뷰 반례 그대로다.<br>(1) EXACT 시드 1: 07:16:57.780에 앱을 다시 연다. 07:16:59.032에 07:07 회차 트리거(창 끝 07:17:00)가 닿아 대사 뒤에서 기다린다. 대사가 07:17:01.947에 놓침으로 적고, 트리거는 07:17:02.503에 `TRIGGER_NO_RING NONE`.<br>(2) EXACT 시드 83: 마감 06:50:24.735인 cycle의 재개 트리거가 기기가 바쁜 06:50:22.549에 닿는다. 06:50:26.732에 재개해 소리가 나고, 곧 시간 초과.<br>(3) PAIRS 시드 1000004: 재개 쌍의 두 알람이 06:52:29.221과 .311에 닿아 다른 회차의 묶음 대사 뒤에서 함께 기다린다. 06:52:29.390에 같은 cycle `4565cb38`로 `RING_STARTED`가 두 번 남는다 |
| 모델을 다듬은 과정 | 고친 엔진으로 처음 2000시드씩 돌렸을 때 15회 실패했다. 흔적을 보니 모두 모델 쪽이었다.<br>- 끝이 없는 대사에 가드 몫을 더해 `Long`이 넘쳤다.<br>- 강제종료가 창 끝과 같은 밀리초인 경계였다.<br>- 알람 코어를 넘겨받아 안에서 돌던 코루틴이, 프로세스가 끝난 뒤에도 울림을 시작했다. 모델의 로그와 울림 장치가 프로세스가 살아 있는지 먼저 보게 했다.<br>- 컨트롤러가 받기 전에 프로세스와 함께 끝난 울림을 셈에 넣지 않았다.<br>- 대사의 판정 단계에서 알람을 본 것을 가드를 읽은 때로 셌다. 그 회차를 쓰기 시작한 뒤의 것으로 바꿨다.<br>고친 뒤 0회 |
| 첫 구현과 다른 점 | 처음에는 알람 코어가 적은 뒤에는 끝을 보지 않았고, 컨트롤러가 시간 초과를 적은 뒤에 목록에서 뺐다. 울림을 목록에 먼저 올리게 되자 틈이 생겼다. 끝난 울림이 목록에 남은 채 컨트롤러가 시간 초과를 적으려고 알람 코어를 기다리는 동안, 다른 울림으로 떠 있는 울림 서비스가 그 울림을 울릴 수 있었다. 그래서 둘 다 바꿨다 |
| 다시 돌리지 않음 | 2000시드 실행 뒤 모델의 경로 셈(복구 대사가 첫 실행인지 다시 돈 것인지) 한 줄을 더했다. 난수 순서는 바뀌지 않는다. 그 뒤로는 `:core:alarm` 전체(기본 280회 포함)만 다시 돌렸다. `:feature:*` 시험은 로컬에서 돌리지 않았다(CI) |

CI(GitHub Actions): [#137](https://github.com/jjyn0215/larmu/actions/runs/52494425253)(코드 원격 `d08f97ce` = 로컬 `ba0f6c20`, 문서 원격 `68b7959f` = 로컬 `f4a7b38a`). 18개 잡이 모두 초록이고 재실행은 없었다. 새 Android 잡에서 `:core:logic`·`:core:data`·`:core:alarm`·`:feature:ringing`·`:feature:today`·`:app` 시험이 캐시 없이 실행됐다.

redroid: 돌리지 않았다. 세 반례 모두 알람 코어를 잡은 대사나 느린 쓰기와 트리거가 몇 초 안에 겹치는 경쟁이다. redroid에서는 그 시점을 맞춰 만들 수 없어 단위 시험, 앱 시험, 모델 시험으로만 확인했다.

### R2 2부 2단계 뒷부분 2(Direct Boot 사본, ADR 0041), 2026-12-29

앞 push의 CI:

| 실행 | 커밋 | 결과 |
|---|---|---|
| [#139](https://github.com/jjyn0215/larmu/actions/runs/52497453838) | 원격 `5b5f14a1`(문서 `d0c38b2c`) | 18개 잡 모두 초록 |

바뀐 것(ADR 0041. 예약 판정인 ADR 0038 결정 9·10과 ADR 0040의 손·울림 목록은 그대로):
- 사본: 기기 보호 저장소의 `alarm-direct-boot-v1.json` 하나. 대사가 묻거나 대기로 둔 회차, 울리고 있는 회차, 손에 맡긴 회차의 원장 기록과 예약, 알람마다 울리는 방식. 제목과 규칙은 없다.
- CE 대사가 끝날 때마다 사본을 새로 쓴다. 트리거, 답, 시간 초과는 그 원장 트랜잭션 안에서 사본의 그 회차를 고친다.
- 첫 잠금 해제 전에는 알람 코어가 사본을 원장으로 읽는다(pinned, 같은 판정 코드).
- 잠금 중 복구 방송은 JobScheduler job(`LockedReconcileService`)으로 대사를 넘기고 끝낸다. 알람 수신기는 잠금 중에도 같은 손과 컨트롤러로 넘긴다.
- 잠금 해제 뒤 첫 호출이 알람 코어 안에서 한 트랜잭션으로 합치고, 사본에서 시작한 울림에 제목을 채운다.
- ADR 0040 결정 7의 사실 오류를 문장으로 고쳤다: 손은 회차를 판정할 때와 `apply`(원장에 쓰고 묻기)를 시작할 때 본다. 코드는 그대로다.

LXC(자동):

| 항목 | 결과 |
|---|---|
| `:core:alarm:testDebugUnitTest` | 196 통과(184에서 늘어남)<br>새 `DirectBootTest` 12, `ReservationModelTest` 5(기본 280회, 약 16초) |
| `:app:testDebugUnitTest` | 26 통과<br>`AlarmReceiverTest` 4, `MainActivityTest` 6, `RecoveryTest` 9, `RingingFlowTest` 7 |
| 새 시험(`DirectBootTest`) | 대사가 사본에 남기는 것(제목·규칙 없음, 끈 알람은 빠짐). 잠긴 부팅의 대사가 원장을 읽지 않고 사본의 회차를 묻고, 새 회차를 만들지 않음. 잠금 중 트리거가 제목 없이 울리고, 잠금 해제 뒤 같은 프로세스에서 합쳐져 울림 기록·전달·제목이 돌아오며 이미 선 예약은 다시 묻지 않음. 잠금 중 스누즈. 잠금 중 시간 초과. 다시 합쳐도 두 번 더하지 않음. 사본은 원장보다 뒤처지지 않음. 읽을 수 없는 사본은 빈 사본. 쓸 수 없는 사본은 로그만. 대기 회차도 사본에. 원장보다 앞선 사본은 잠금 중에 그 울림을 한 번 재개. 잠금 중에 건 감시 작업의 부팅이 합쳐져 잠금 해제 뒤의 강제종료(Android 14 이하)를 알아챔 |
| 새·바꾼 시험(`RecoveryTest`) | 잠금 중 복구 방송이 JobScheduler job 하나를 적고(ID, 원인, 서비스, API 31+ expedited) 끝나며 WorkManager는 건드리지 않음. 끝에서 끝: 잠긴 `LOCKED_BOOT` job이 사본의 알람 시계 둘을 묻고, 잠금 해제 뒤 `BOOT` 대사가 합침(예약 2개 옮김, 다시 묻지 않음). 매니페스트: `LockedReconcileService`(directBootAware, 내보내지 않음, `BIND_JOB_SERVICE`), job ID가 WorkManager 범위 밖 |
| 모델 시험(`ReservationModelTest`) | 잠긴 재부팅을 더했다. 재부팅의 60%는 잠금 해제까지 15초~40분 잠겨 있다. 그동안 원장과 알람을 읽으면 실패로 센다. 잠금 중 job이 사본으로 대사하고, 트리거는 같은 손으로 닿으며, 잠금 해제 뒤 `BOOT` 대사가 합친다. 사본 쓰기에도 지연을 넣었다(대개 15 ms 안, 5%는 0.5초 안).<br>새 검사: 재부팅 때, 마지막 CE 대사가 사본을 다 썼으면 아직 울려야 할 회차는 모두 사본에 있다. 잠금 중 놓침은 그 회차가 사본에 없었고, 그 뒤 그 회차를 아는 대사가 제때 오지 않았을 때만 뺀다(이번 실행에서 0회).<br>기본 280회에서 지나간 경로(CAP / EXACT / LIMITED / SMALL / PAIRS): 잠긴 부팅 7 / 15 / 7 / 11 / 10, 잠금 해제 전 대사 20 / 57 / 30 / 39 / 38, 잠금 해제 전 트리거 10 / 32 / 12 / 27 / 40, 잠금 해제 뒤 합치기는 잠긴 부팅 수와 같음, 재부팅 때 사본 확인 9 / 31 / 11 / 15 / 16 |
| 모델 시험, 구성마다 2000시드(`LARMU_MODEL_SEEDS=2000 LARMU_MODEL_ALL=1`) | 1만 회 모두 통과(491초).<br>지나간 경로(CAP / EXACT / LIMITED / SMALL / PAIRS): 잠긴 부팅 349 / 350 / 352 / 371 / 343(모두 잠금 해제 뒤 합쳐짐), 잠금 해제 전 대사 1391 / 1418 / 1414 / 1508 / 2245, 잠금 해제 전 트리거 863 / 897 / 674 / 952 / 2147, 재부팅 때 사본 확인 518 / 564 / 552 / 583 / 569, 손에 트리거가 있는 채 물음 18 / 43 / 28 / 52 / 242. 사본에 없어 잠금 중 놓친 회차로 뺀 경우는 0 |
| 변이 15개 | 모두 시험에 걸린다. 끝난 뒤 소스 해시로 원래 상태인지 대조했다.<br>- 합치기가 사건을 옮기지 않음 / 예약을 옮기지 않음 / 사건을 두 번 옮김<br>- 잠금 중에 원장을 읽음 / pinned로 판정하지 않음 / 잠금 중 쓰기를 `unmerged`로 적지 않음<br>- 트리거가 사본을 고치지 않음 / 답이 사본을 고치지 않음 / 대사가 사본을 쓰지 않음<br>- 사본에서 대기 회차를 뺌 / 울리고 있는 회차와 손의 회차를 뺌<br>- 잠금 중 호출 뒤에도 합친 표시를 남김 / 잠금 중 복구를 로그만 / 합친 뒤 제목을 채우지 않음<br>- 합치기가 감시 작업의 부팅을 빠뜨림: 처음에는 살아남았다. 같은 프로세스가 잠금 해제 뒤 감시 작업을 다시 읽지 않아 이 부팅을 원장에 적는 것은 합치기뿐인데, 이 경로를 보는 시험이 없었다. 시험(`theSentinelScheduledWhileLockedStillTellsAForceStopAfterTheUnlock`)을 더해 잡았다 |
| 구현 중 시험이 찾은 것 | 잠금 해제 뒤 합친 프로세스가 다시 잠금 중 호출을 보면, 그 뒤 잠금 해제 호출이 합치지 않았다(합친 표시가 남음). 기기에서는 생기지 않는 순서(첫 잠금 해제는 부팅마다 한 번)지만, 잠금 중 호출이 표시를 지우게 고쳤다 |
| 다시 돌리지 않음 | 감시 작업 시험을 더한 뒤로는 `DirectBootTest`(12), 그 변이, 2000시드 모델 시험만 돌렸다(시험 하나만 더해 엔진 코드는 같다). `:core:alarm` 전체와 `:app`은 그 전에 돌렸다. `:feature:*` 시험은 로컬에서 돌리지 않았다(CI) |

redroid(에이전트, VM `redroid-gms-intel`, Android 15, `-PlarmuNext` 디버그 APK, 2026-12-29 20:33~20:40):

| 단계 | 결과 |
|---|---|
| 설치하고 처음 열기 | Android 15가 앱을 처음 열 때 `LOCKED_BOOT_COMPLETED`·`BOOT_COMPLETED`를 보냈다. 둘 다 `unlocked: true`로 WorkManager 작업을 적고 끝났다. 첫 대사가 감시 작업을 걸고 사본을 썼다(`DIRECT_BOOT_COPIED entries 0`) |
| 시험용 수신기로 알람 5개(20:37에 3개, 20:39, 20:41) | 알람 시계 10개, `DIRECT_BOOT_COPIED entries 10`. 사본 `/data/user_de/0/app.larmu.next.debug/files/alarm-direct-boot-v1.json`(4296바이트, 권한 600): 회차 10, 예약 10, 알람마다 스누즈 간격·소리·울림 방식. 제목(`Load n`)은 없다 |
| 20:36:36에 `docker restart`(20:37의 3개는 재부팅 중 지나감) | `RECOVERY LOCKED_BOOT unlocked: true`(20:37:04.3) → `RECOVERY_SCHEDULED`. redroid에는 잠금 암호가 없어 잠금 중 job 경로는 돌지 않았다. `LOCKED_BOOT` 대사가 늦은 울림 3개와 계획 10개를 물었다(464 ms, 감시 작업 `UNSET` → 다시 걸기). 합칠 것이 없어 `DIRECT_BOOT_MERGED`는 없다. 이어서 `BOOT` 대사 `armed 0` |
| 늦은 울림 | 20:37:10.5~10.6에 트리거 3개, 회차마다 `RING_STARTED` 한 번(FGS 경로). 포커스 거부 뒤 20:37:13.6에 소리 재생 시작 로그 |
| 재부팅 뒤 정시 트리거 | 20:39:00.003 트리거, 20:39:00.026 `RING_STARTED`. 대사가 다음 회차를 채우고 사본을 다시 썼다(`entries 14`) |
| 정리 | `app.larmu.next.debug` 삭제, 기준 상태(Asia/Seoul, auto_time_zone=1, deviceidle 비활성, 옛 패키지 2개 그대로), `redroid-gms-intel` 중지 |

**울림 시작과 재생 시작 로그까지 본 것이다. 실제 소리·진동은 확인하지 않았다.** 잠금 중 경로(사본으로 판정, 잠금 중 job, 합치기)는 redroid에서 돌지 않는다. 단위 시험, 앱 시험, 모델 시험으로만 확인했다.

매트릭스 A 부팅 행을 에이전트 몫과 사용자 몫으로 나눠 고쳤다(1절). redroid에는 잠금 암호가 없어 잠금 중 경로를 돌릴 수 없다. 실제 잠금 중 울림은 사용자 실기기 몫이다.

### R2 2부 2단계 뒷부분 2 첫 리뷰 수정(깨진 사본 격리, 쓰기를 읽어 확인, ADR 0041 결정 1·2·5), 2026-12-29

앞 push의 CI:

| 실행 | 커밋 | 결과 |
|---|---|---|
| [#143](https://github.com/jjyn0215/larmu/actions/runs/52512800262) | 원격 `ff57af98`(문서 `042309fe`) | 18개 잡 모두 초록. 새 앱 시험은 같은 코드의 #142(취소됨) `android (new app)` 잡이 실제로 돌려 통과했다 |

바뀐 것(예약 판정인 ADR 0038 결정 9·10과 ADR 0040의 손·울림 목록은 그대로):
- 사본을 읽고 바꾸는 과정 전체(JSON, 버전, 사건·예약 변환, 알람 설정)를 한 번에 검사한다. 깨졌으면 빈 사본으로 보고 `alarm-direct-boot-v1.json.broken`으로 옮긴다(`DIRECT_BOOT_QUARANTINED`). 잠금 해제 뒤면 CE 원장으로 복구하고, 잠금 중이면 그 부팅은 잠금 해제까지 울리지 않는다(늦은 울림 창 안이면 그때 울린다).
- 이번에 읽지 못한 것(I/O 오류)은 그 프로세스에서만 빈 사본으로 보고 파일은 그대로 둔다.
- 쓴 뒤 파일을 다시 읽어 쓴 내용과 같은지 본다(`AtomicFile.finishWrite`는 rename 실패를 로그로만 남긴다). 다르면 쓰기 실패로 보고 메모리도 바꾸지 않으므로, 다음 대사가 다시 쓴다.

LXC(자동):

| 항목 | 결과 |
|---|---|
| `:core:alarm:testDebugUnitTest` | 201 통과(196에서 늘어남)<br>`DirectBootTest` 17(새로 5), `ReservationModelTest` 5 |
| `:app:testDebugUnitTest` | 26 통과 |
| 새 시험(`DirectBootTest`) | `cycleId` 없는 `RING_STARTED`가 든 합치지 않은 사본: 격리되고, 잠금 해제 뒤 `BOOT` 대사가 원장으로 다시 묻고 사본을 새로 씀. 첫 잠금 해제 전에 깨진 사본(알람 설정이 바뀌지 않음): 잠금 중 대사는 아무것도 묻지 않고 원장도 읽지 않으며, 잠금 해제 뒤 원장으로 복구. 파일 저장소가 깨진 사본(바뀌지 않는 JSON, 잘린 JSON)을 `.broken`으로 옮기고 다음 쓰기가 씀. rename이 실패한 쓰기는 실패. 끈 직후 교체가 실패한 알람: 옛 파일이 남고 다음 주기 대사가 다시 쓰며, 그 뒤 잠긴 재부팅은 아무것도 묻지 않음. I/O 오류는 격리하지 않음 |
| 모델 시험(`ReservationModelTest`) | 원장 사본의 쓰기가 3% 실패하게 했다(사본이 원장보다 뒤처짐). 잠금 중 쓰기(사본이 원장일 때)에는 넣지 않는다. 그 실패는 쓴 호출의 실패라서다. 재부팅 때 마지막 대사가 쓴 사본의 20%를 깨뜨린다(바뀌지 않는 사건, 사건이 없으면 다른 버전).<br>뒤처진 사본으로 잠긴 재부팅을 하면, 잠금 해제 전에 이미 울린 회차가 다시 울리는 것은 실패로 세지 않는다(ADR 0041 받아들인 것). 격리된 부팅의 잠금 중 놓침은 기존 규칙(사본에 없던 회차)으로 뺀다.<br>기본 280회 통과 |
| 모델 시험, 구성마다 2000시드(`LARMU_MODEL_SEEDS=2000`) | 1만 회 모두 통과(477초).<br>지나간 경로(CAP / EXACT / LIMITED / SMALL / PAIRS): 쓰기 실패 855 / 1592 / 1407 / 1493 / 1660, 재부팅 때 깨진 사본 123 / 131 / 124 / 119 / 125(모두 격리), 잠긴 부팅 349 / 350 / 352 / 371 / 343, 사본에 없어 잠금 중 놓친 회차로 뺀 경우 0 / 135 / 0 / 125 / 96(격리된 부팅), 뒤처진 사본으로 다시 울림 0 / 0 / 1 / 0 / 0 |
| 처음 2000시드에서 걸린 것 | 2건(LIMITED). 둘 다 모델 쪽이었다.<br>- seed 3000419: 잠금 중에 시작한 트리거 대사가 사람이 잠금을 푼 뒤 사본을 쓰다 주입된 실패를 받아 `RECONCILE_FAILED`. 그 쓰기는 사본이 원장일 때의 쓰기라 실패가 맞다. 모델이 잠금 상태가 아니라 쓰는 사본의 종류(`unmerged`)로 주입하도록 고쳤다.<br>- seed 3001052: 스누즈 끝의 트리거가 울림을 시작하며 사본 쓰기가 실패하고 0.3초 뒤 잠긴 재부팅. 사본에는 그 울림이 없어 잠금 중 대사가 늦은 울림으로 한 번 더 울렸다. 받아들인 한계로 ADR 0041에 적고 모델이 이 경우만 뺀다 |
| 변이 6개 | 모두 시험에 걸린다(모델의 주입 조건을 고치기 전에 돌림). 끝난 뒤 소스 해시로 원래 상태인지 대조했다.<br>- 변환을 읽기 예외 처리 밖으로(3건 실패) / 알람 설정 검사를 뺌(1건) / 격리하지 않음(4건)<br>- I/O 오류도 격리(1건) / 쓴 뒤 다시 읽지 않음(2건) / 실패한 교체도 메모리에 반영(2건. 모델은 잡지 못함) |

redroid: 돌리지 않았다. 깨진 사본과 rename 실패는 기기에서 만들 수 없고(rename 실패는 저장소 오류), 잠금 중 경로는 redroid에 잠금 암호가 없어 돌지 않는다.

### R2 2부 2단계 뒷부분 2 2차 리뷰 수정(Hard problems: 사본의 쓰기·읽기·확인·합치기, ADR 0041 결정 1·2·5), 2026-12-29

앞 push의 CI:

| 실행 | 커밋 | 결과 |
|---|---|---|
| [#144](https://github.com/jjyn0215/larmu/actions/runs/52521367876) | 원격 `918a76d2`(문서 `3437699b`) | 18개 잡 모두 초록 |

바뀐 것(예약 판정인 ADR 0038 결정 9·10과 ADR 0040의 손·울림 목록은 그대로):
- 쓰기: 확인되지 않은 쓰기를 교체 안 됨(`CopyNotReplaced`)과 확인 못 함(`CopyNotConfirmed`, 다시 읽기 오류)으로 나눈다. 둘 다 메모리를 되돌리지 않는다.
  - 그 자리에서 세 번까지 쓴다. 그래도 안 되면 `unsynced`로 두고, 재확인으로 5초 뒤, 그다음은 실패가 이어진 시간만큼(1분까지) 뒤에 대사를 걸어 통째로 다시 쓴다.
  - 그 대사가 다른 이유로 실패해도(원장 오류 등) 다음 재시도를 건다.
- 읽기: 입출력 오류(세 번)는 모르는 사본이다. 메모리에 두지 않고, 한 번 읽기 전에는 덮지 않는다. 잠금 중에는 호출이 실패하고(트리거는 fail-open, 대사는 job이나 재시도가 다시 돌림), 잠금 해제 뒤에는 합치기를 미룬다.
- 깨진 사본: 회차 ID 검사를 더했다(버전 0, 초 아래가 있는 시각, 자기 ID가 아닌 회차). 격리한다.
- 합치기: 원장과 맞는 것만 합치고 나머지는 버린다(알람이 원장에 있고, 같은 ID의 원장 회차와 알람·버전·시각이 같아야 함). 원장에 있는 그 회차의 마지막 사건보다 이른 사건은 더하지 않는다. 두 번 이어서 실패하면 사본을 포기한다.

지적별 재현(고치기 전 = `3437699b`의 `AlarmEngine.kt`·`DirectBoot.kt`):

| 지적 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 1 쓰기 실패 직후 재시도 없음 | `aCopyTheStoreDidNotTakeIsWrittenAgainSoon`: 재시도 요청 0건. `aPassThatFailsStillAsksForTheCopyNotTaken`도 실패. 모델에서 받지 않은 쓰기를 2분 안에 다시 쓰지 않은 실행 20회 | 5초 안에 재시도하고, 실패가 이어지면 간격이 1분까지 늘며, 쓰고 나면 멈춘다. 그 뒤 잠긴 재부팅은 끈 알람을 걸지 않는다. 재시도 대사가 실패해도 다시 건다 |
| 2 확인 읽기 실패 뒤 메모리를 되돌림 | `aDismissalTheStoreCouldNotConfirmIsNotUndone`: 잠금 중 끔이 실패. `aWriteThatCouldNotBeConfirmedStandsAndIsWrittenAgain`: 한 번만 씀. 모델에서 답한 울림이 재개된 실행 1회, 쓰기 실패가 호출을 깨뜨린 실행 다수 | 끔이 서고 재개를 걸지 않는다. 다음 프로세스도 끔을 읽는다. 세 번 쓰고, 확인될 때까지 같은 사본도 다시 쓴다 |
| 3 깨진 사본이 복구를 막음 | 외래 키 실패는 재현되지 않았다. 외래 키는 `schedule_version.alarm_id`에만 있고, 합치기의 `ensure`는 회차 표에만 쓴다. 대신 원장에 없는 알람의 회차가 원장에 들어갔다(`aCopiedOccurrenceOfAnAlarmTheLedgerDoesNotHoldIsDroppedAndTheRestMerged`, 모델 3회). 버전 0인 회차는 잠금 중 대사를 실패시켰다(`aCopyWhoseOccurrenceIsNoOccurrenceIsSetAsideAndTheLedgerRecovers`, 모델 2회). 합치기가 실패하면 다음 호출도 실패했다(`aMergeThatKeepsFailingIsGivenUpAndTheLedgerRecovers`) | 원장에 없는 알람의 회차와 그 예약은 버리고(`dropped 2`) 나머지는 합친다. 회차가 아닌 회차는 격리하고 원장으로 복구한다. 두 번 이어서 실패하면 사본을 포기하고 원장으로 계속한다 |
| 4 읽기 오류 뒤 정상 파일을 빈 사본으로 덮음 | `aBrokenCopyIsSetAsideAndOneNotReadIsLeftAsItIs`, `aCopyThatCouldNotBeReadIsNeverWrittenOver`: 잠금 중 대사가 빈 사본으로 성공. 모델에서 읽지 않은 사본을 덮은 실행 99회 | 잠금 중 대사가 실패하고 아무것도 쓰지 않는다. 다음 호출이 다시 읽는다 |

LXC(자동):

| 항목 | 결과 |
|---|---|
| `:core:alarm:testDebugUnitTest` | 209 통과(201에서 늘어남)<br>`DirectBootTest` 25(새로 8, 고침 1), `ReservationModelTest` 5 |
| `:app:testDebugUnitTest` | 26 통과 |
| 고치기 전 코드의 `DirectBootTest` | 새로 쓰거나 고친 9개 모두 실패, 나머지 16개 통과. 재시도 대사 실패를 고치기 직전 엔진에서는 그 시험 1개만 실패 |
| 모델 시험(`ReservationModelTest`) | 사본 저장소의 결함을 넣었다. 저장소가 저절로 실패하거나(실행의 절반, 호출마다 8%까지), 한동안 실패한다(실행의 60%, 1~3구간).<br>- 결함: 교체 안 됨, 확인 못 함(파일은 바뀜), 읽기 오류. 잠긴 부팅의 30%는 부팅 뒤 한동안 읽지 못한다.<br>- 재부팅 때 깨진 사본(20%): 바뀌지 않는 사건, 버전 0, 자기 ID가 아닌 회차, 원장에 없는 알람의 회차(합치지 않은 사본), 회차가 없으면 다른 버전.<br>- 검사: 확인되지 않은 쓰기가 호출을 깨뜨리지 않음, 답한 울림이 되돌아가 재개되지 않음, 받지 않은 쓰기를 실패가 끝난 뒤 2분 안에 다시 씀(프로세스가 사는 동안), 읽지 않은 사본을 덮지 않음, 원장에 없는 알람의 회차가 원장에 들어가지 않음. 호출 실패는 잠금 중 읽기 오류일 때만 허용한다(트리거는 fail-open).<br>- 빼는 것(ADR 0041 받아들인 것): 받지 않은 쓰기를 잠금 중 다음 프로세스나 잠긴 재부팅이 읽은 회차, 잠금 해제 뒤 사본을 읽지 못해 합치지 못한 회차, fail-open 다음의 한 번 더 울림, 잠금 중 그 때를 안 뒤 끝까지 돈 대사가 없는 스누즈.<br>기본 280회 통과 |
| 모델, 고치기 전 엔진(`LARMU_MODEL_ALL`) | 280회 중 113회 실패(CAP 20/30, EXACT 56/100, LIMITED 7/30, SMALL 17/60, PAIRS 13/60)<br>- 읽지 않은 사본을 덮음 99회, 받지 않은 쓰기를 2분 안에 다시 쓰지 않음 20회<br>- 쓰기 실패가 호출을 깨뜨림(대사 6, 트리거 5와 fail-open 5, 답 1, 시간 초과 1, 처리되지 않은 예외 5)<br>- 원장에 없는 알람의 회차가 원장에 들어감 3회, 버전 0 회차로 대사 실패 2회, 답한 울림 재개 1회, 두 번 울림 2회, 제때 받은 트리거가 울리지 않음 1회 |
| 모델, 구성마다 2000시드(`LARMU_MODEL_SEEDS=2000`) | 1만 회 모두 통과(517초).<br>지나간 경로(CAP / EXACT / LIMITED / SMALL / PAIRS):<br>- 읽기 실패 6163 / 6213 / 5335 / 5778 / 6323, 그중 잠금 중 호출 실패 485 / 371 / 349 / 393 / 455(잠금 중 job 다시 돎 294 / 217 / 207 / 229 / 268)<br>- 교체 안 됨 1200 / 1935 / 1897 / 1907 / 2023, 확인 못 함 1147 / 1983 / 1661 / 1673 / 1745, 세 번 다 확인되지 않아 `unsynced` 308 / 508 / 488 / 399 / 478<br>- 재시도 요청 1474 / 1628 / 1454 / 1462 / 1675, 받지 않은 쓰기를 기한 안에 다시 씀 348 / 521 / 542 / 631 / 578<br>- 잠긴 부팅 349 / 350 / 352 / 371 / 343, 재부팅 때 깨진 사본 109 / 113 / 112 / 136 / 136(격리 82 / 90 / 84 / 102 / 107, 원장에 없는 알람의 회차를 합칠 때 버림 27 / 23 / 28 / 34 / 29)<br>- 빼는 경우: 받지 않은 쓰기를 잠금 중에 다시 읽음 10 / 8 / 8 / 8 / 14(그중 다시 울림 0 / 2 / 0 / 1 / 1), 잠금 해제 뒤 사본을 읽지 못해 합치지 못함 0 / 7 / 8 / 4 / 19. fail-open 다음의 한 번 더 울림은 없었다 |
| 처음 2000시드에서 걸린 것 | 7건(EXACT 3, LIMITED 1, SMALL 1, PAIRS 2). 모두 모델 쪽이었다.<br>- 6건: 받지 않은 쓰기의 기한을 교체 안 됨 구간의 끝으로만 셌다. 확인 못 함 구간이 이어지는 동안 엔진은 설계대로 1분 간격으로 다시 썼고, 구간이 끝난 뒤 곧바로 썼다(예: EXACT 672, 07:13:31에 끝나고 07:13:44에 씀). 두 구간을 이어 붙인 끝을 기한으로 고쳤다.<br>- 1건(EXACT 1800): 잠긴 채 스누즈에 답하고, 스누즈 알람을 걸기 전에 대사 중 프로세스가 끝났다. 잠금 해제(07:34)까지 다음 프로세스가 없어 07:23:45 스누즈를 놓쳤다. 잠금 중에는 주기 대사가 없다는 받아들인 한계다. 모델이 잠금 해제 상태(몇 분 안에 다시 엶)를 전제로 둔 3분 규칙을 잠금 중 고장에도 걸어 빼지 못했다. 잠금 중 고장이고 그 때를 안 뒤 끝까지 돈 대사가 없을 때만 3분 규칙을 걸지 않게 고쳤다. ADR 0041에 적었다 |

redroid: 돌리지 않았다. 교체 안 됨, 확인 못 함, 읽기 오류는 저장소 오류라 기기에서 만들 수 없다. 깨진 사본은 파일을 손으로 바꿔야 하며, 잠금 중 경로는 redroid에 잠금 암호가 없어 돌지 않는다.

CI:

| 실행 | 커밋 | 결과 |
|---|---|---|
| [#148](https://github.com/jjyn0215/larmu/actions/runs/52541799662) | 원격 `09a41deb`(코드 `c51a7e13`)·`05bc8a20`(문서 `88c8bd00`) | 18개 잡 모두 초록, 재실행 없음. `android (new app)` 잡에서 `:core:alarm`·`:app` 시험이 캐시 없이 돌았다 |

### R2 2부 2단계 뒷부분 2 3차 리뷰 수정(Hard problems, 좁게: 합치기 전 쓰기 보류, ADR 0041 결정 1·2·5), 2026-12-30

앞 push의 CI:

| 실행 | 커밋 | 결과 |
|---|---|---|
| [#151](https://github.com/jjyn0215/larmu/actions/runs/52544635144) | 원격 `102fa193`(CI 기록 `a2e5054c`) | 18개 잡 모두 초록 |

사용자 결정(2026-12-30): 좁게 고치고 종료 조건을 둔다. 다음 재리뷰는 이 수정만 보고, 그 뒤 나오는 드문 경계는 반려하지 않고 ADR 한계와 남은 이슈로 넘긴다.

바뀐 것(판정인 ADR 0038 결정 9·10과 ADR 0040의 손·울림 목록, 2차 리뷰의 쓰기·읽기·확인 규칙은 그대로):
- 잠금 해제 뒤 `unmerged` 사본을 읽었으면(`awaitsMerge`) 합치거나 포기할 때까지 그 위에 아무것도 쓰지 않는다. 대사 끝의 사본(`replace`)도, 트리거·답·시간 초과의 고쳐 쓰기(`refresh`)도 쓰지 않고 `DIRECT_BOOT_NOT_WRITTEN why=UNMERGED`를 남긴다.
- 쓰기를 미룬 호출은 곧바로 재확인을 건다(`DIRECT_BOOT_RETRY inMs=0 why=UNMERGED`). 묶음 1초 뒤의 대사가 먼저 합치고 사본을 쓴다. 대사가 실패한 경우의 재시도(원장이 실패한 합치기 포함)는 예전처럼 5초~1분 간격이다.
- 파일이 있는데 열리지 않는 `FileNotFoundException`은 읽지 못함(입출력 오류와 같음)이고, 파일이 없을 때만 사본 없음이다. 쓴 뒤 확인 읽기에서 그러면 확인 못 함(`CopyNotConfirmed`)이다.
- ADR 0041의 쓰기 실패 창 "1분 남짓"은 상한이 아니라고 고쳤다. 캐시 앱 동결이면 재시도가 다음 트리거, job, 앱 열기까지 미뤄진다. 코드는 그대로다.

지적별 재현(고치기 전 = `a2e5054c`의 `AlarmEngine.kt`·`DirectBoot.kt`):

| 지적 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 1 같은 대사 안에서 읽기가 회복되면 합치지 않은 사본을 덮음 | `aCopyReadInThePassWhoseMergeCouldNotReadItIsMergedBeforeAnythingIsWrittenOverIt`: 합치기의 읽기 세 번이 실패하고 대사 끝의 읽기가 성공하자, 잠금 중 끔이 든 사본을 원장의 사본으로 덮었다. `aTriggerWhoseMergeCouldNotReadTheCopyWritesNothingOverIt`: 트리거의 고쳐 쓰기도 덮었다. 둘 다 곧바로 건 재확인이 없다. 모델에서 280회 중 11회 실패(CAP 2, EXACT 4, LIMITED 1, SMALL 4), 모두 "합치지 않은 사본을 잠금 해제 뒤 덮음" | 덮지 않고 곧바로 재확인을 건다. 그 대사가 끔을 원장에 합치고, 합치지 않은 대사가 건 늦은 울림을 거둔다. 트리거의 울림은 그 대사가 사본에 쓴다 |
| 2 ADR의 "1분 남짓"이 상한처럼 쓰임 | 문서 | 상한이 아니라고 적고, 동결되면 다음 트리거, job, 앱 열기까지 미뤄진다고 적었다(결정 2, 받아들인 것 두 곳) |
| 남은 이슈 `FileNotFoundException` | `aCopyFileThatDoesNotOpenIsNotReadAndNotNone`: 열리지 않는 파일을 사본 없음으로 읽었다 | 읽지 못함이라 판정하지도 덮지도 않는다. 열리면 그대로 읽는다. 확인 읽기는 확인 못 함이다. `exists()`마저 틀리게 답하는 경우는 받아들인 것에 적었다 |

LXC(자동):

| 항목 | 결과 |
|---|---|
| `:core:alarm:testDebugUnitTest` | 212 통과(209에서 늘어남)<br>`DirectBootTest` 28(새로 3), `ReservationModelTest` 5 |
| `:app:testDebugUnitTest` | 26 통과 |
| 고치기 전 코드의 `DirectBootTest` | 새 3개 모두 실패(둘은 "not written over", 하나는 열리지 않는 파일을 읽음), 나머지 25개 통과 |
| 모델 시험(`ReservationModelTest`) | 잠금 해제 때 사본이 `unmerged`면 40%의 실행에서 그 사본을 메모리에 둔 프로세스가 끝나고, 다음 읽기 3~6번이 실패한다. 합치기의 세 번 다음 읽기가 같은 호출(대사 끝, 트리거·답·시간 초과)이나 그다음 호출에서 성공한다.<br>검사: 잠금 해제 뒤 합치기가 기록되기 전(`DIRECT_BOOT_MERGED`)에는, 저장소에 쓰는 사본이 합치지 않은 사본의 회차와 사건을 모두 지녀야 한다(합치기 끝의 표시 쓰기는 그대로라 통과). 격리되거나 포기한 사본은 보지 않는다.<br>기본 280회 통과 |
| 모델, 고치기 전 엔진(`LARMU_MODEL_ALL`) | 280회 중 11회 실패(CAP 2/30, EXACT 4/100, LIMITED 1/30, SMALL 4/60, PAIRS 0/60). 모두 합치지 않은 사본을 덮은 것이다. 울림 검사는 이 회차를 "잠금 해제 뒤 사본을 읽지 못함"으로 이미 빼므로, 저장소 검사가 잡는다 |
| 모델, 구성마다 2000시드(`LARMU_MODEL_SEEDS=2000`) | 1만 회 모두 통과(489초).<br>지나간 경로(CAP / EXACT / LIMITED / SMALL / PAIRS):<br>- 잠금 해제 때 합치지 않은 사본의 읽기 실패 주입 144 / 133 / 153 / 133 / 139(실패한 읽기 651 / 605 / 686 / 581 / 624)<br>- 합치기를 위해 쓰기를 미루고 곧바로 재확인 93 / 84 / 104 / 101 / 85<br>- 합치기 전 쓰기가 합치지 않은 사본을 지님 361 / 365 / 373 / 392 / 365, 잠금 해제 뒤 합침 353 / 354 / 361 / 384 / 357 |

redroid: 돌리지 않았다. 읽기 실패와 열리지 않는 파일은 저장소 오류라 기기에서 만들 수 없고, 잠금 중 경로는 redroid에 잠금 암호가 없어 돌지 않는다.

CI:

| 실행 | 커밋 | 결과 |
|---|---|---|
| [#152](https://github.com/jjyn0215/larmu/actions/runs/52553293230) | 원격 `2a19c0a0`(코드 `ae232287`)·`6ce9e513`(문서 `45478c24`) | 첫 시도에서 `android (new app)` 잡이 30분 제한에 걸려 취소됐다. `:core:alarm` 시험이 끝난 뒤 `:feature:*` KSP 다음의 컴파일에서 28분 동안 출력이 없었다(로컬에서도 본 KSP 교착과 같은 모양). 그 잡만 다시 돌려 18개 잡 모두 초록. 다시 돈 잡에서 `:core:alarm`·`:app` 시험이 캐시 없이 돌았다 |


### R2 2부 2단계 뒷부분 3(울림 준비 화면, 다시 잠그면 이름을 가림), 2026-12-29

브랜치 `android-r2b-ready`(`android-r2b` `3437699b`에서 갈라짐, ② 수정과 따로). 엔진·사본·판정 코드(`AlarmEngine`, `DirectBoot`, `Arrivals`, `RingController`, 수신기)는 건드리지 않았다.

앞 push의 CI:

| 실행 | 커밋 | 결과 |
|---|---|---|
| [#144](https://github.com/jjyn0215/larmu/actions/runs/52521367876) | 원격 `918a76d2`(문서 `3437699b`) | 18개 잡 모두 초록. 첫 시도에서 `android (new app)`이 30분 제한으로 취소됐다(시험 전, 기능 모듈 3개의 KSP가 시작된 뒤 27분 동안 출력 없음). 그 잡만 다시 돌려 통과했다 |

바뀐 것:
- 울림 준비(`core:alarm` `ready/`, 새 `:feature:readiness`): 정확한 알람, 알림(울림 채널 포함), 전체 화면 알림, 알람 음량, 배터리 최적화와 백그라운드 제한. 정상이 아니면 이유와 `설정 열기`(시스템 화면, 없으면 다음 화면). 아직 묻지 않은 알림 권한은 Android 권한 창을 한 번 띄운다. 앞에 올 때마다 다시 읽는다.
- 오늘: 머리의 방패(늘), 확인할 것이 있을 때만 띠, 저장 스낵바의 `울림 준비 확인`(정확 권한 없이 예약, 예약 실패, 첫 저장에 확인할 것이 있을 때 한 번).
- 울림 화면: 다시 잠그면 이름을 가린다(`rememberHiddenByLock`). 화면이 꺼지는 순간 가리고, 켜질 때·잠금 해제 때·시작할 때·1초마다 다시 읽는다. 전에는 다른 이유로 다시 그릴 때만 잠금을 읽어서 다시 잠가도 이름이 남을 수 있었다.
- 새 계약 문구는 없다. 백그라운드 제한은 배터리 행의 `제한됨`(`rstate.limited`)과 기존 이유(`ready.why.battery`)로 보인다. ja가 shipped라 새 키는 번역 없이 넣을 수 없다(ui-contract 규칙).

LXC(자동, 커밋 `444f20d4`):

| 항목 | 결과 |
|---|---|
| `:core:alarm` `ReadinessTest` | 7 통과. 모두 허용이면 정상, 검사마다 제 상태(음량 0, 배터리 제한됨·확인 필요 포함), 확인할 것은 시안 순서, 읽기가 시스템에 물음(Robolectric), 묻지 않은 알림은 허용 필요이고 물은 뒤 거부면 꺼짐, 울림 채널이 막히면 꺼짐, 저장은 확인할 것이 있을 때 한 번만 제안하고 제한된 예약은 늘 제안 |
| `:feature:readiness` `ReadinessScreenTest` | 7 통과. 모든 검사가 보이고 정상이 아닌 것만 버튼, 꺼진 알림은 필수 표시와 이유, 제한된 배터리는 `Limited`, 저장에서 열면 첫 저장 제목, 검사마다 시스템 화면(먼저 맞는 것부터), 화면이 없으면 다음 화면, 묻지 않은 알림은 권한 창(가짜 `ActivityResultRegistry`). 화면이 하나도 없을 때의 스낵바는 시험하지 않았다 |
| `:feature:today` | 10 통과. `TodayReadinessTest` 4(확인할 것이 있으면 띠와 이름들, 하나면 단수, 모두 정상이면 방패만(낭독 `all good`), 아직 읽지 않았으면 띠 없음. 띠와 방패를 누르면 열림), `NoticeSnackbarTest` 6(버튼 있는 스낵바, 누르면 열고 소비) |
| `:feature:ringing` | 9 통과. 새 `HiddenByLockTest` 4(화면이 꺼지면 바로 가림, 켜지고 잠금이면 계속 가림, 잠금 해제면 보임, 방송 없이도 1초 안에 다시 읽음) |
| `:app` | 새 `AlarmActivityLockTest` 1(울림 화면이 열린 채 다시 잠그면 일반 이름, 잠금 해제하면 이름), `MainActivityTest` 7(정확 권한 없는 저장의 스낵바 버튼이 울림 준비를 엶, 머리의 방패가 열고 닫기가 돌아감) |
| 변이 13개 | 모두 시험에 걸린다. 끝난 뒤 소스 해시로 원래 상태인지 대조했다.<br>- 울림 화면이 잠금을 한 번만 읽음 / 화면 꺼짐에 바로 가리지 않음 / 1초마다 읽지 않음<br>- 제한된 배터리를 확인 필요로 / 알림을 물었다는 기록을 잊음 / 첫 저장 제안을 매번 / 울림 채널을 읽지 않음<br>- 권한 창을 띄우지 않음 / 정확한 알람 화면이 없음 / 다음 화면으로 넘어가지 않음<br>- 띠를 늘 보임 / 스낵바에 버튼이 없음 / 울림 준비 경로를 잇지 않음 |
| 전체 실행(커밋 뒤 한 번 더, `--max-workers=1`) | `:core:alarm` 208(201에서 늘어남), `:app` 28(26에서 늘어남), `:feature:readiness` 7, `:feature:today` 10, `:feature:ringing` 9 모두 통과 |
| 계약 생성물 | `node ui-contract/scripts/android-res.mjs --check` 최신 |

redroid(에이전트, VM `redroid-gms-intel`, Android 15, `-PlarmuNext` 디버그 APK(`444f20d4`), 2026-12-29 22:35~22:44):

| 단계 | 결과 |
|---|---|
| `-g` 없이 설치하고 열기 | 오늘에 띠 `Check 2 alarm settings` / `Notifications, Battery optimization — tap to fix`, 방패는 오류 색, 화면 낭독 `Ring readiness: 2 to check` |
| 방패 → 울림 준비 | 정확한 알람 정상(API 35는 `USE_EXACT_ALARM`), 알림 `Needs permission`(필수), 전체 화면 정상, 음량 정상, 배터리 `Check` |
| 알림 `Open settings` | Android 권한 창(`Allow Larmu to send you notifications?`). 거부하면 행이 `Off`가 되고, 다시 누르면 `AppNotificationSettingsActivity`가 열림 |
| `appops`로 전체 화면 인텐트 거부, 백그라운드 실행 제한 | 앱으로 돌아오자 전체 화면 `Off`, 배터리 `Limited`. 전체 화면 `Open settings`는 앱의 `Full-screen notifications` 화면, 배터리 `Open settings`는 앱 정보 |
| 권한 되돌림, 알림 허용, 배터리 최적화 예외 | 모두 `OK`, 닫으면 오늘의 띠가 없어지고 방패 낭독 `Ring readiness: all good` |
| 알람 음량 0 | 만들 수 없었다. 이 기기의 알람 음량 범위가 1~7이다(`cmd media_session volume --stream 4 --set 0` 거부). 단위 시험으로만 확인했다 |
| 첫 저장(데이터 지운 뒤, 확인할 것 2개) | 스낵바 `Scheduled for Tomorrow 22:38` + `Check ring readiness`, 누르면 제목 `Check ring readiness`의 울림 준비. 같은 기기에서 다음 저장은 버튼 없이 `Scheduled for …`만(한 번만 제안) |
| 다시 잠그기(`locksettings set-pin`으로 임시 PIN) | 시험용 수신기의 `Load 0`(22:42)이 잠금 해제 상태로 울려 울림 화면에 `Load 0`. `KEYCODE_SLEEP` → `KEYCODE_WAKEUP`(키가드 표시)하자 같은 울림 화면에 `Alarm`과 `Unlock to see details`. PIN으로 잠금 해제하자 다시 `Load 0`. 그동안 울림은 이어졌다(스누즈·해제 없음, `VIBRATION_RESTARTED`) |
| 정리 | `끄기`, `locksettings clear`(잠금 없음으로 되돌림), `app.larmu.next.debug` 삭제, 기준 상태(Asia/Seoul, auto_time_zone=1, deviceidle 비활성, 알람 음량 6, 잠금 없음, 옛 패키지 2개 그대로), `redroid-gms-intel` 중지 |

**화면과 로그까지 본 것이다. 실제 소리·진동은 확인하지 않았다.** redroid는 `locksettings set-pin`으로 키가드를 띄울 수 있었다(키가드 위 울림 화면 확인). 파일 기반 암호화로 CE 저장소가 실제로 잠기는지는 보지 않았다.

사용자 실기기 몫: 제조사 화면(삼성 배터리 사용 화면, 앱 정보의 배터리 항목 위치)으로 `설정 열기`가 맞게 가는지, 알람 음량 0이 되는 기기에서 `Off`, 전원 버튼으로 다시 잠갔을 때 이름이 가려지는지(4대).

### R2 2부 2단계 뒷부분 3 첫 리뷰 수정(울림 채널 중요도, 초점을 잃으면 이름을 가림), 2026-12-29

앞 push의 CI:

| 실행 | 커밋 | 결과 |
|---|---|---|
| [#146](https://github.com/jjyn0215/larmu/actions/runs/52533824755) | 원격 `5710b90e`(문서 `8e18bb4c`) | 18개 잡 모두 초록, 다시 돌린 잡 없음. 새 앱 시험은 실제로 돌았다 |

바뀐 것(엔진·사본·판정 코드는 그대로):
- 울림 채널(`alarm_ringing_v1`)의 중요도를 읽는다. 막힘이면 알림 꺼짐, 높음 미만이면 전체 화면 알림 꺼짐(Android는 그 채널의 전체 화면 인텐트를 열지 않는다, 모든 버전). 채널 때문이면 `설정 열기`가 그 채널의 설정 화면(`ACTION_CHANNEL_NOTIFICATION_SETTINGS`)을 먼저 연다. 전체 화면 권한도 없으면 권한 화면이 먼저다.
- 울림 화면: 창이 초점을 잃으면(전원 메뉴, 알림창, 잠금 해제 화면) 바로 이름을 가리고, 초점이 돌아와 잠금을 다시 읽을 때까지 그대로 둔다. 잠금 읽기는 250 ms마다이고, 시작된 상태에서 화면이 켜져 있을 때만 한다(전에는 화면이 꺼져도 1초마다 돌았다).
- 리뷰가 제안한 `KeyguardManager.addKeyguardLockedStateListener`(API 33)는 `SUBSCRIBE_TO_KEYGUARD_LOCKED_STATE` 권한이 있어야 한다. redroid의 `pm list permissions -f`로 보면 보호 수준이 `signature|role|module`이라 일반 앱은 받을 수 없다(API 36.1의 `addDeviceLockedStateListener`도 같은 권한). 그래서 모든 버전에서, 화면이 켜진 채 초점도 그대로인 잠금은 250 ms 안에 가린다.
- 울림 알림: 이미 비공개(`VISIBILITY_PRIVATE`)에 제목 없는 공개 버전이었다(2-2a부터, 옛 앱과 같음). 코드는 바꾸지 않고 시험으로 고정했다. 다만 아래 redroid 결과처럼 기본 설정에서는 잠금 화면에 이름이 보인다.

LXC(자동, 커밋 `5848e26c`):

| 항목 | 결과 |
|---|---|
| `:core:alarm` | 210 통과(208에서 늘어남). `ReadinessTest` 8(막힌 채널은 알림 꺼짐, 기본·낮음·최소는 전체 화면 꺼짐과 채널 원인, 권한도 없으면 권한이 먼저, 앱 알림이 꺼졌으면 채널 원인 아님, 읽기가 중요도를 그대로 읽음), `RingingNotificationsTest` 3(울림 FGS 알림과 제한 알림 모두 비공개, 공개 버전 제목은 일반 이름이고 알람 이름이 없음) |
| `:feature:readiness` | 8 통과. 새 시험: 채널 원인이면 채널 설정 화면(패키지와 채널 ID)이 먼저, 화면에서 누르면 채널 설정, 권한도 없으면 전체 화면 인텐트 화면, 막힌 채널의 알림도 채널 설정 |
| `:feature:ringing` | 12 통과. `HiddenByLockTest` 7: 전원 메뉴가 초점을 가져가면 바로 가리고(그동안 잠금 읽기가 풀었다고 해도), 메뉴만 닫으면 이름, 잠금 모드(초점을 잃은 채 잠김, 초점이 돌아옴)면 가린 채, 잠금 해제하면 이름. 화면을 켠 채 잠기면 한 번의 읽기(250 ms) 안에 가림. 화면이 꺼진 동안과 멈춘 동안은 읽지 않고, 다시 켜지거나 시작하면 바로 읽음. 초점 변화는 `ViewRootImpl.windowFocusChanged`로 시스템과 같게 준다 |
| `:feature:today` 10, `:app` 28 | 모두 통과 |
| 변이 12개 | 모두 시험에 걸린다. 끝난 뒤 소스 해시로 원래 상태인지 대조했다.<br>- 낮은 채널에도 전체 화면 정상 / 낮은 채널을 채널 원인으로 적지 않음 / 막힌 채널을 채널 원인으로 적지 않음 / 설정 열기가 채널을 무시 / 화면이 원인을 넘기지 않음 / 중요도를 읽지 않음<br>- 초점을 잃어도 가리지 않음 / 초점이 돌아와도 잠금을 읽지 않음 / 화면이 꺼져도 읽음 / 멈춰도 읽음 / 1초마다 읽음<br>- 공개 버전 없음(`VISIBILITY_PUBLIC`) |

redroid(에이전트, VM `redroid-gms-intel`, Android 15, `-PlarmuNext` 디버그 APK, 2026-12-29 23:07~23:36):

| 단계 | 결과 |
|---|---|
| 잠금 화면의 울림 알림(고치기 전 APK `444f20d4`, 전체 화면 인텐트 거부, 임시 PIN) | 기본값(`lock_screen_allow_private_notifications=1`, 모든 내용 표시)에서 잠금 화면 알림에 `Load 0` / `Ringing`. 민감한 내용 숨김(`0`)으로 바꾸자 `Alarm` / `Ringing`(공개 버전). 설정은 `1`로 되돌렸다. 앱이 채널에 정한 잠금 화면 공개 범위(`VISIBILITY_PRIVATE`)는 시스템에 `-1000`(재정의 없음)으로 저장돼 있었다(옛 앱 채널) |
| 전원 메뉴와 잠금 모드(이 APK `5848e26c`, 임시 PIN, 울리는 중) | 길게 누르기는 이 기기에서 어시스턴트라 전원+볼륨 올리기(`input keycombination`)로 메뉴를 열었다. `screenrecord` 프레임: 메뉴가 나타나기 시작하는 첫 프레임에 이미 `Alarm`과 `Unlock to see details`. `Lockdown`을 누르자 잠금 화면이 몇 초 보인 뒤 울림 화면이 다시 덮었고 이름은 `Alarm`. PIN으로 풀자 `Load 0`. 그동안 울림은 이어졌다 |
| 울림 채널 `Pop on screen` 끔(중요도 3) | 오늘 띠 `Full-screen alerts — tap to fix`. 울림 준비: 알림 정상, 전체 화면 `Off`. `Open settings`는 그 채널의 설정 화면(`Ringing alarms`, `SubSettings`) |
| 울림 채널 `Show notifications` 끔(중요도 0) | 알림 `Off`(필수), 전체 화면 정상. `Open settings`는 그 채널의 설정 화면 |
| 정리 | 배터리 최적화 예외 해제, 앱 삭제, PIN 지움, 기준 상태(Asia/Seoul, auto_time_zone=1, deviceidle 비활성, 알람 음량 6, 잠금 없음, 잠금 화면 모든 내용 표시, 옛 패키지 2개 그대로), `redroid-gms-intel` 중지 |

**화면과 로그까지 본 것이다. 실제 소리는 확인하지 않았다.**

### R2 2부 2단계 뒷부분 3 2차 리뷰 수정(막힌 채널은 전체 화면도 꺼짐, 울림 알림은 늘 일반 이름), 2026-12-30

CI(직전 수정 커밋):

| run | 커밋 | 결과 |
|---|---|---|
| [#149](https://github.com/jjyn0215/larmu/actions/runs/52542651794) | 원격 `447798b3`(문서 `7fb8af84`) | 18개 잡 모두 초록. 첫 시도에서 `desktop`(checkout에서 40분 멈춰 취소)과 web e2e 1/6(`landing.spec.ts:536`, 전부터 흔들림)이 실패해 그 잡만 다시 돌려 통과. 새 앱 시험은 실제로 돌았다 |

바뀐 것(엔진·사본·판정 코드는 그대로):
- 울림 준비: 전체 화면 인텐트는 알림이 떠야 열린다. 그래서 울림 채널이 막혔거나(중요도 0) 앱 알림이 꺼졌으면 전체 화면 알림도 꺼짐이다(전에는 권한만 있으면 정상). 막힌 채널이면 두 행의 `설정 열기`가 모두 그 채널의 설정 화면을 연다. 앱 알림이 꺼져서 꺼진 전체 화면 알림은 알림 행과 같은 것(아직 묻지 않았으면 권한 창, 그 밖은 앱 알림 설정)을 연다. 전체 화면 권한도 없으면 권한 화면이 먼저다. 중요도 1~3의 동작은 그대로다.
- 울림 알림(사용자 결정, 2026-12-30): 울림 FGS 알림과 제한 알림 모두 잠금 여부와 상관없이 알람 이름을 싣지 않는다. 제목은 늘 일반 이름(`ring.generic`)이고, 알람 이름은 울림 화면에서만 보인다. 이유: Android는 사용자가 잠금 화면에서 민감한 내용을 숨겼을 때만 공개 버전을 쓴다. 기본값(모든 내용 표시)에서는 비공개 알림이 그대로 보이고, 앱이 채널에 정한 잠금 화면 공개 범위는 시스템이 지운다(위 첫 리뷰 수정의 redroid 결과). 비공개와 공개 버전은 그대로 둔다. 알림 문구 포트(`RingingTexts`)에서 알람 이름을 꺼내는 `title()`을 없앴다. 계약 문구는 늘지 않았다(`ring.generic`이 이미 있음).

LXC(자동, 이 수정 커밋):

| 항목 | 결과 |
|---|---|
| `:core:alarm` | 211 통과(210에서 늘어남). `ReadinessTest` 9(막힌 채널은 알림과 전체 화면 꺼짐, 둘 다 채널 원인, 권한도 없으면 권한이 먼저. 새 시험: 앱 알림이 꺼지면 전체 화면도 꺼짐이고 원인은 알림, 권한도 없으면 권한이 먼저), `RingingNotificationsTest` 3(새 시험: 울림 FGS 알림 4가지(1개·여럿, 앞·뒤), 제한 알림 울림 방식 3가지, 자리 알림 모두 제목이 일반 이름이고 extras 전부·티커·버튼·공개 버전 어디에도 알람 이름이 없음. 이름 없는 알람도 같은 제목) |
| `:feature:readiness` | 9 통과. 막힌 채널이면 두 행 모두 꺼짐이고 둘 다 채널 설정 화면. 새 시험: 앱 알림 때문에 꺼진 전체 화면 행은 묻지 않았으면 권한 창, 거부 뒤에는 앱 알림 설정, 권한도 없으면 전체 화면 인텐트 화면 |
| `:feature:ringing` 12, `:feature:today` 10, `:app` 28 | 모두 통과. `RingingFlowTest` 두 시험의 기대를 일반 이름으로 바꿨다(FGS 알림과 제한 알림 제목) |
| 변이 13개 | 모두 시험에 걸린다. 끝난 뒤 소스 해시로 원래 상태인지 대조했다.<br>- 막힌 채널에도 전체 화면 정상 / 앱 알림이 꺼져도 전체 화면 정상 / 막힌 채널을 전체 화면의 채널 원인으로 적지 않음 / 앱 알림이 꺼졌는데 채널 원인으로 적음 / 알림 원인을 적지 않음 / 권한이 없는데 알림 원인으로 적음 / 화면이 알림 원인을 무시<br>- 제목에 알람 이름 / 본문에 알람 이름 / 제한 알림의 보조 문구에 알람 이름 / 공개 버전 본문에 알람 이름 / 긴 본문에 알람 이름 / 공개 버전 없음 |

redroid(에이전트, VM `redroid-gms-intel`, Android 15, `-PlarmuNext` 디버그 APK, 이 수정 커밋과 같은 작업 트리, 2026-12-30 01:24~01:40):

| 단계 | 결과 |
|---|---|
| 잠금 화면의 울림 알림(전체 화면 인텐트 거부, 임시 PIN, 잠금 화면 모든 내용 표시 기본값) | 알람 `Load 0`이 울리자 잠금 화면 알림은 `Alarm` / `Ringing`. `dumpsys notification --noredact`: `android.title=Alarm`, `android.text=Ringing`, `vis=PRIVATE`, 공개 버전도 일반 이름 |
| 잠금 해제 뒤 | 알림창도 `Alarm` / `Ringing`. 울림 화면에는 `Load 0`. `Stop`으로 껐다 |
| 울림 채널 `Show notifications` 끔(중요도 0) | 오늘 띠 `Notifications, Full-screen alerts, Battery optimization — tap to fix`. 울림 준비: 알림 `Off`(필수), 전체 화면 `Off`. 두 행의 `Open settings` 모두 그 채널의 설정 화면(`SubSettings`, `Ringing alarms`) |
| 앱 알림 끔(`pm revoke` 뒤 `user-fixed`) | 알림 `Needs permission`, 전체 화면 `Off`. 전체 화면 행의 `Open settings`는 권한 요청(고정이라 창 없이 거부, 알림 `Off`가 됨), 다시 누르면 앱 알림 설정(`AppNotificationSettingsActivity`) |
| 정리 | 앱 삭제, PIN 지움, 기준 상태(Asia/Seoul, auto_time_zone=1, deviceidle 비활성, 잠금 없음, 잠금 화면 모든 내용 표시, 옛 패키지 2개 그대로), `redroid-gms-intel` 중지 |

**화면과 로그까지 본 것이다. 실제 소리는 확인하지 않았다.**

### R2 2부 2단계 뒷부분 3 2차 리뷰 수정 CI

| run | 커밋 | 결과 |
|---|---|---|
| [#156](https://github.com/jjyn0215/larmu/actions/runs/52564676767) | 원격 `be416a0a`(코드 `cd6f93ce`, 문서 `e3309623`) | 18개 잡 모두 초록, 다시 돌린 잡 없음. 새 앱 시험은 실제로 돌았다 |

### R3-1 인증·기기 등록(ADR 0043), 2026-12-30

바뀐 것: `:core:data`에 계정(세션 저장소, Retrofit·OkHttp API, Google·dev ID 토큰, 로그인·가입·기기 한도·401 처리), 새 `:feature:account`(오늘 머리의 사람 아이콘), 계약 문구 2개(`app.acct.title`, `app.login.noGoogle`, ko·en·ja), CI `android contract (go)`. 알람 엔진·예약·울림 코드는 그대로다.

LXC(자동, 커밋 전 작업 트리):

| 항목 | 결과 |
|---|---|
| `:core:data` | 27 통과(8에서 늘어남) + 계약 시험 7 건너뜀(서버 주소 없음). `AccountRepositoryTest` 11(새 계정 가입 뒤 로그인과 요청 몸체, 기기 한도, 실패 종류, 공급자·서버 없음, `SESSION_REVOKED`로 끝남·갱신 안 함, 401 갱신 한 번 뒤 다시, 사람이 필요한 갱신은 세션 유지, 다른 계정의 갱신 토큰은 안 씀, 갱신 뒤 철회, 옛 토큰의 철회는 아무것도 안 끝냄, 세션 없으면 묻지 않음), `DeviceIdentityTest` 4(설치 키는 밖에서 계산한 SHA-256과 같음, SSAID 없음·상수, 이름 다듬기, 주소 가리기), `PrefsSessionStoreTest` 4(설치 ID 한 번, 다음 프로세스가 세션을 읽음, 끝난 이유는 확인까지, 토큰은 `toString`에 없음), 기존 `AlarmRepositoryTest` 8 |
| `:feature:account` | 8 통과(Google 버튼과 약관 링크, Google Play 서비스 없음, 로그인 중 버튼 꺼짐, dev 로그인, 로그인 상태와 알람 받지 않음, 끝난 이유와 확인, 결과 스낵바는 사라진 뒤 소비, 문구 대응) |
| `:feature:today` 10, `:app` 28 | 모두 통과(오늘 머리에 계정 진입점, 앱 Hilt 그래프) |
| 문구 | `android-res.mjs --check`, `strings.mjs --check` 통과(ja 1676/1676) |


CI(R3-1):

| 항목 | 결과 |
|---|---|
| CI #177(로컬 `da7cadd0`, 원격 `85c98309`) | 23개 잡 중 21개 초록(https://github.com/jjyn0215/larmu/actions/runs/52754559131). `android (new app)` 초록. 새 `android contract (go)`는 Go 서버를 띄워 계약 시험 7개를 실제로 돌렸고 2개가 실패했다. 시험의 가짜 기기들이 같은 설치 키를 써서, 서버가 두 번째부터를 같은 기기의 재설치로 보고 넘겨받았다(서버 V11). 그래서 네 번째 기기가 알람을 받았고, 전체 로그아웃 시험은 `SESSION_REVOKED` 대신 넘겨받기로 끝난 세션의 401을 받아 조용히 갱신했다. 앱 코드가 아니라 시험 결함이다. 기기마다 설치 키를 나누고, 넘겨받기 자체를 확인하는 시험을 더했다(8개). `web e2e 1/6`은 R0 때도 흔들린 `landing.spec.ts:536`(가짜 Google 버튼 5초 대기)이고 웹 코드는 그대로다 |
| CI #178(로컬 `1fcabfa7`, 원격 `6feb86b8`) | 23개 잡 모두 초록, 재실행 없음(https://github.com/jjyn0215/larmu/actions/runs/52756683874). `android contract (go)`: 계약 시험 8개 실행, 건너뜀 0, 실패 0(잡 로그의 XML 확인 줄). `android (new app)`의 `:core:data` 시험은 실제 실행, 다른 모듈은 #177 결과 FROM-CACHE |

### R3-1 첫 리뷰 반영(2026-12-30)

바뀐 것: 백업·기기 간 이전 규칙과 설치 ID 위치·세션 묶기, 로그인 직후 프로필 401 판정, single-flight 갱신과 세대, 사람 없는 갱신을 Firebase 갱신 토큰으로, 계약 시험 오류 몸체 엄격 디코딩, dev 토큰을 debug 소스셋으로(ADR 0043 결정 2·3·6·7·8·10).

LXC(자동):

| 항목 | 결과 |
|---|---|
| `:core:data` | 45 통과 + 계약 시험 8 건너뜀(서버 주소 없음). 새로: `AccountRepositoryTest` 21(11에서: 같은 토큰의 동시 401 다섯이 갱신 하나와 그 실패를 같이 씀, 새 토큰을 같이 씀, 기다리는 사이 세대가 바뀌면 다시 보내지 않고 받은 세션은 서버에서 끝냄, 사람이 필요한 갱신은 세션을 끝내고 더 묻지 않음, 다른 계정 토큰도 끝냄, 답 없는 갱신은 세션 유지, 계정의 403은 이유와 함께 끝냄, 갱신 토큰을 쓰고 바뀐 것을 저장, 로그인 직후 프로필 `SESSION_REVOKED`·`UNAUTHENTICATED`는 저장 안 함, 프로필 답이 없으면 토큰 이름으로 저장, 로그인마다 새 세대), `PrefsSessionStoreTest` 5(설치 ID는 `noBackupFilesDir`, 다른 설치 ID에서 읽힌 세션·끝난 이유는 지움), `FirebaseTokensTest` 4(Robolectric: 로그인 응답의 갱신 토큰, 갱신 요청 모양과 바뀐 갱신 토큰, 400·401·403은 사람 필요·503은 실패·연결 없음, Google 갱신은 갱신 토큰 없거나 다른 계정이면 사람 필요), `ApiResultTest` 3(앱은 모르는 멤버를 무시, 엄격 모드는 `UNREADABLE_RESPONSE`) |
| `:app` | 31 통과(`BackupRulesTest` 3: 병합된 매니페스트의 `allowBackup=false`와 두 규칙, 두 규칙 모두 모든 도메인 제외). `:app:hiltJavaCompileRelease` 통과(release에는 dev 토큰 클래스 없음, 빌드 산출물로 확인) |
| `:feature:account` | 8 통과 |
| 변이 확인 | 9개를 하나씩 넣고 해당 시험 클래스를 돌렸고 모두 실패했다(끝난 뒤 소스 해시 대조): single-flight 없앰, 세대 확인 없앰, 프로필 `SESSION_REVOKED` 무시, 프로필 `UNAUTHENTICATED` 무시, `NeedsUser`에 세션 유지, 바뀐 갱신 토큰 버림, 설치 ID 묶기 없앰, 설치 ID를 `filesDir`로, 엄격 오류 디코딩 무시 |

CI(R3-1 첫 리뷰 반영):

| 항목 | 결과 |
|---|---|
| CI #179(로컬 `f4a378b7`, 원격 `f17f4567`) | 23개 잡 모두 초록, 재실행 없음(https://github.com/jjyn0215/larmu/actions/runs/52762026721). `android contract (go)`: 계약 시험 8개 실행, 건너뜀 0, 실패 0. `android (new app)`의 모든 모듈 시험은 실제 실행(FROM-CACHE 아님) |

### R3-1 두 번째 리뷰 반영(2026-12-31)

바뀐 것: 갱신을 지금 저장된 토큰마다 하나로 묶음(늦게 온 옛 토큰의 401은 돌고 있는 갱신에 합류하고 그 갱신을 밀어내지 않음, 요청을 보낸 뒤에 끝난 실패는 함께 씀), 몸체를 읽지 못한 401은 갱신하지 않음(로그인 직후 프로필도), 계약 시험이 모르는 토큰의 401 그 자체를 엄격하게 단언. 휴대폰 이전 전부 빼기는 사용자 결정(2026-12-31)으로 확정, 코드는 그대로(ADR 0043 결정 2·8, 받아들인 것).

LXC(자동):

| 항목 | 결과 |
|---|---|
| `:core:data` | 49 통과 + 계약 시험 8 건너뜀(서버 주소 없음, 컴파일은 함). 새로 `AccountRepositoryTest` 4(25): tB 갱신 중 늦게 온 tA의 401과 그 뒤 tB의 401이 갱신 하나에 합류하고 그 실패를 같이 씀(갱신 1번), 실패한 갱신이 앞지른 요청은 그 실패를 같이 쓰고 그 뒤 요청은 다시 갱신, 엄격 읽기에서 몸체를 읽지 못한 401은 그대로 돌려주고 갱신 안 함, 로그인 직후 프로필의 읽지 못한 401은 저장 안 함 |
| 변이 확인 | 5개를 하나씩 넣고 `AccountRepositoryTest`를 돌렸고 모두 해당 시험이 실패했다(끝난 뒤 소스 해시 대조): 늦게 온 옛 토큰의 401이 새 갱신을 열어 돌고 있는 갱신을 덮어씀(리뷰의 반례), 옛 토큰의 401이 합류하지 않음, 앞지른 실패를 함께 쓰지 않음, 읽지 못한 401도 갱신, 로그인 직후 프로필 판정을 `unauthenticated`로 되돌림 |
| `:feature:account`, `:app` | 다시 돌리지 않음(바뀐 코드가 `:core:data` 안뿐이고 공개 API는 그대로) |

CI(R3-1 두 번째 리뷰 반영):

| 항목 | 결과 |
|---|---|
| CI #182(로컬 `a7d15d50`, 원격 `63d858f6`) | 23개 잡 중 22개 초록(https://github.com/jjyn0215/larmu/actions/runs/52783277425). `android contract (go)`: 계약 시험 8개 실행, 건너뜀 0, 실패 0. `android (new app)`의 모듈 시험은 실제 실행(`:core:logic`만 FROM-CACHE). `web e2e 1/6`은 세 번 모두 `landing.spec.ts:536`(Google 버튼 5초 대기)에서 실패: 3D 무대가 버튼보다 먼저 시작해 버튼 자리가 대기로 남음, `web-v8`의 `landing.ts` 수정 전 코드. 이 브랜치는 웹을 바꾸지 않음 |

### R3-1 세 번째 리뷰 반영(2026-12-31)

바뀐 것: 갱신을 맡은 호출이 취소되면 실패로 적지 않음(기다리던 호출은 다시 판단, 뒤의 401은 새 갱신), 실패 기록을 토큰마다 두어 늦게 끝난 옛 토큰의 성공이 지금 토큰의 실패를 지우지 않음(ADR 0043 결정 8). 시험용으로 갱신이 결과를 적기 직전에 부르는 `settling` 고리를 둠.

LXC(자동):

| 항목 | 결과 |
|---|---|
| `:core:data` | 52 통과 + 계약 시험 8 건너뜀. 새로 `AccountRepositoryTest` 3(28): 갱신 중 취소 뒤에 온 같은 토큰의 401이 다시 갱신해 성공, 취소된 갱신을 기다리던 호출이 스스로 갱신해 성공, tA 갱신이 tB를 저장하고 결과 적기가 늦는 사이 tB 갱신이 실패하면 늦게 온 tB의 401은 그 실패를 같이 씀(다시 갱신하지 않음). 같은 클래스를 세 번 더 돌려 모두 통과 |
| 고치기 전 코드 | `a7d15d50`의 `AccountRepository`에 `settling` 고리만 더해 돌리면 새 시험 3개가 모두 실패(취소 뒤 401, 기다리던 호출은 401로 끝남, tB 갱신이 3번) |
| 변이 확인 | 3개를 하나씩 넣었고 모두 해당 시험이 실패(끝난 뒤 소스 해시 대조): 취소를 실패로 적음, 취소된 갱신의 대기자가 포기함, 성공이 모든 토큰의 실패 기록을 지움 |

CI(R3-1 세 번째 리뷰 반영):

| 항목 | 결과 |
|---|---|
| CI #187(로컬 `d574ed05`: 수정 `9f151278`·`82788dc8`와 master 합치기, 원격 `adb4fa11`) | 23개 잡 모두 초록, 재실행 없음(https://github.com/jjyn0215/larmu/actions/runs/52927200898). `android contract (go)`: 계약 시험 8개 실행, 건너뜀 0, 실패 0. `android (new app)`의 모듈 시험은 실제 실행(`:core:logic`만 FROM-CACHE). `web e2e 1/6`은 master의 `web-v8` 수정으로 첫 시도에 통과 |

R3-1은 master에 병합됐다(`d186940c`, 2026-12-31).

### R3-2 1단계: 계정 동기화 읽기(2026-12-31, ADR 0044)

바뀐 것: core:logic 본문 11종(서버 `domain.EncodeBody`대로)과 엄격 읽기, `:core:data`의 동기화 DTO·API, 계정 원장(Room `account_*`), 동기화 실행(스냅샷, 페이지, 410, 힌트, 모르는 그룹 멤버십, ACK), `MainActivity`의 시작, 계약 시험 `SyncContractTest`와 CI 스크립트의 SQL 훅, 계약 잡의 Robolectric 캐시.

LXC(자동):

| 항목 | 결과 |
|---|---|
| `:core:logic` | `test` 통과(본문 11종으로 바꾼 뒤 fixture 러너 포함) |
| `:core:data` | 74 통과 + 계약 시험 10 건너뜀(서버 주소 없음, 컴파일은 함). 새로 `AccountLedgerTest` 11(스냅샷 교체와 이 기기 바인딩만, 다른 계정·기기는 원장·ACK를 지움, 정의 리비전 가드와 버전 합치기, 버전 순서 거부, 60분 창 정리, 툼스톤과 그 뒤 이벤트, 종류마다 제 리비전, 남의 참여·다른 기기 바인딩 무시, 효과 처음 것과 먼저 온 철회, 공유 토글, 페이지 한 번에)과 `AccountSyncTest` 11(첫 실행 스냅샷→페이지→ACK, cursor부터 여러 페이지, 410→스냅샷, 힌트 ACK 뒤 스냅샷, 모르는 그룹 멤버십은 ACK 없이 스냅샷, 거부는 이유와 ACK·적용 안 함, ACK 실패는 남기고 계속 읽고 다음 실행에 보냄, 다른 계정의 스냅샷 거부, 세션 없으면 묻지 않음, 엄격 읽기는 모르는 멤버에서 멈추고 앱은 지나감, 영구 거부 묶음 버림) |
| `:app` | `MainActivityTest` 7 통과(시작 트리거가 들어간 뒤) |

계정 알람은 원장에만 있고 울리지 않는다(2단계). 실기기·redroid 확인은 하지 않았다: 서버가 있어야 하고(실기기 B), 1단계는 화면·울림이 바뀌지 않는다.


CI(R3-2 1단계):

| 항목 | 결과 |
|---|---|
| CI #190(로컬 `cb96c28b`: 코드 `ecafd065`·문서, 원격 `820b66cd`) | 23개 잡 모두 초록, 재실행 없음(https://github.com/jjyn0215/larmu/actions/runs/52932876824). `android contract (go)`: "10 tests, 0 skipped, 0 failed"(계정 8, 동기화 2). `android (new app)`의 모듈 시험은 모두 실제 실행 |

### R3-2 1단계 첫 리뷰 반영(2026-12-31, ADR 0044)

바뀐 것: DB 버전 2와 1→2 자동 마이그레이션(버전 1 스키마는 R2 그대로), 응답은 물은 세션의 것만(스냅샷·페이지·410), ACK는 원장 계정의 세션으로만 보내고 지움, 새 세션 epoch에 동기화 다시 시작, 자기 상태의 원격 스누즈 수(Go 투영)와 빈 행 무시, 엄격 읽기는 페이지 전체를 먼저, 계약 시험에 그룹 원격 스누즈.

LXC(자동):

| 항목 | 결과 |
|---|---|
| `:core:data` | 87 통과 + 계약 시험 11 건너뜀(서버 주소 없음, 컴파일은 함, 원격 스누즈를 합친 뒤 10). 새로 `LarmuDatabaseMigrationTest` 1(버전 1 파일에 로컬 알람·버전을 넣고 MigrationTestHelper로 2까지 올려 검증, 앱의 DB 클래스로 열어 그 알람을 읽음), `AccountSyncTest` 8(19): 요청 뒤 세션 epoch가 바뀐 페이지는 버리고 cursor·ACK 그대로, 다른 요청의 갱신 뒤 다시 물은 페이지는 받음(봉투 epoch 2), 다른 세션에 온 스냅샷·410은 반영하지 않음, ACK를 보내는 사이 다른 계정이 로그인하면 지우지 않음, 다른 계정의 실행은 옛 ACK를 보내지 않음, 엄격 읽기는 힌트·모르는 그룹 뒤의 이벤트도 검사. `AccountLedgerTest` 4(15): 원격 스누즈가 스냅샷과 같은 자기 상태(NONE·0·수 1)를 만들고 다시 오면 그대로·다음 것은 수를 올림, 가진 상태(리비전 2)는 수만 오름, 갖지 않은 리비전 3 위의 원격 스누즈는 행을 지어내지 않음, 빈 행은 두지 않음. ACK 큐 시험에 다른 키 경우를 더함 |
| 변이 확인 | 12개를 하나씩 넣었고 모두 해당 시험이 실패(끝난 뒤 소스 해시 대조): 자동 마이그레이션 없음, 페이지를 세션과 상관없이 받음, 페이지를 응답 뒤의 세션으로 검사(고치기 전 동작), 스냅샷·410을 세션과 상관없이 반영, ACK를 세션과 상관없이 지움, 갱신 뒤 다시 물은 답을 거부, 엄격 검사를 이벤트마다(고치기 전 동작), 원격 스누즈 수 없음, 빈 스냅샷 행을 둠, 갖지 않은 상태를 지어냄, 다른 키의 ACK를 보여 줌 |
| `:app` | `MainActivityTest` 7 통과(시작 계기에 세션 epoch를 더한 뒤) |

CI(첫 리뷰 반영):

| 항목 | 결과 |
|---|---|
| CI #191(로컬 `2ddb49bb`, 원격 `b39a3c5d`) | 23개 잡 가운데 22개 초록, `android contract (go)` 실패(https://github.com/jjyn0215/larmu/actions/runs/52937774823). 따로 둔 원격 스누즈 시험은 실제 Go 서버에서 통과(50.5초), 410 시험도 통과. 마지막 수렴 시험의 첫 로그인이 `RATE_LIMITED`: 새 계정 로그인은 `POST /devices` 두 번이라 계정 넷이 31번이 되어 한도 30을 넘음. 원격 스누즈를 수렴 시험의 쓰기에 합쳐 계정 셋(29번)으로 줄임(`40d35468`) |

### R3-2 1단계 두 번째 리뷰 반영(Hard problems, 2026-12-31, ADR 0044 결정 5·8·9, ADR 0043 결정 8 보충)

바뀐 것: 원장의 원격 스누즈 수는 리비전과 따로 받은 것 가운데 가장 큰 값(서버 값의 하한), 수렴은 그 수만 작거나 같음(시험의 `disagreement`), 갱신한 토큰도 곧바로 401이면 세션을 끝냄, 동기화 시작은 앱 앞으로와 새 로그인만(`AccountSync.starts`), 다른 호출의 갱신에 버린 실행은 `sync()` 안에서 한 번 더, 계약 시험에 원격 스누즈를 만료 뒤에 읽기(SQL 훅, 계정 그대로). 고치기 전 마지막 CI는 #192(로컬 `ea37f33d`, 원격 `4263a8a2`, 초록, https://github.com/jjyn0215/larmu/actions/runs/52939738250).

LXC(자동):

| 항목 | 결과 |
|---|---|
| `:core:data` | 96 통과 + 계약 시험 10 건너뜀(서버 주소 없음, 컴파일은 함). 새로 9개. `AccountRepositoryTest` 2: 갱신한 토큰의 401은 세션을 끝내고(`ENDED_UNKNOWN`) 다음 호출은 묻지 않음, 그사이 세션이 넘어갔으면 끝내지 않음. `AccountSyncTest` 4: 다른 호출의 갱신에 버린 페이지는 같은 `sync()`가 다시 물어 받음, 갱신해도 거절되는 세션은 끝나고 다음 동기화는 아무것도 묻지 않음, 시작은 수집할 때의 세션과 새 로그인만(갱신·로그아웃은 시작 안 함), 모든 토큰을 거절하는 서버에서도 시작에 따라 돈 동기화는 한 번·갱신 한 번. `AccountLedgerTest` 2: 어느 리비전의 자기 상태든 수를 올리고 더 새 리비전도 내리지 않음, 만료로 빠진 원격 스누즈는 다음 자기 상태까지 수가 스냅샷보다 작고 수렴함. `RemoteSnoozeCountModelTest` 1(무작위 이력 200개) |
| `:core:logic` | 14 통과. 새로 `RemoteSnoozeLowerBoundTest` 1(무작위 이력 500개×40걸음: 수가 낮아도 상태·다음 울림·울림 시작이 같고, 서버가 허락하는 스누즈는 낮은 쪽도 허락) |
| `:app` | 31 통과(`MainActivityTest` 7 포함, 시작 계기를 바꾼 뒤) |
| 고치기 전 코드 | 제품 코드 셋(`AccountRepository`, `AccountSync`, `AccountLedger`)을 `ea37f33d`로 되돌리고 옛 시작 계기(세대와 epoch가 바뀔 때마다)를 `starts`로 흉내 내어 돌림. `:core:data`의 새 시험 9개 가운데 8개 실패: 갱신한 토큰의 401 뒤에도 세션이 남음(2개), 버린 페이지를 다시 묻지 않고 `SYNC_SESSION_CHANGED`, 시작이 `[g1, g1, g1, g2, g2]`, 모든 토큰을 거절하는 서버에서 동기화 5번(시험의 상한)·갱신이 실행마다, 같은 리비전의 자기 상태가 수를 올리지 않음(0), 만료 뒤의 원장이 다음 자기 상태 뒤에도 스냅샷과 다름, 모델은 시드 34에서 실패. 통과한 하나는 "세션이 넘어갔으면 끝내지 않음"(고친 뒤에도 지켜야 할 경계). `RemoteSnoozeLowerBoundTest`는 core:logic을 바꾸지 않았으므로 고치기 전에도 통과(2단계가 기댈 성질을 고정) |
| 모델 2000 이력 | `LARMU_MODEL_RUNS=2000`: 읽기 13963, 만료로 빠진 원격 스누즈 679, 수가 서버보다 작은 읽기 210, 새롭지 않은 자기 상태가 수를 올림 205, 모두 통과(20초) |

계약 시험의 만료 뒤 읽기는 서버의 동작(만료된 명령을 빼고 cursor를 넘김)과 새 수렴의 뜻을 고정한다. 이 경로에서는 원장이 받는 것이 없어서 고치기 전 원장도 같은 결과를 내므로, 고치기 전 코드에서 실패하는 시험은 아니다(옛 기준인 "완전히 같음"으로 비교하면 고치기 전후 모두 실패한다). 계약 시험은 서버가 있어야 해 CI에서만 돈다. redroid·실기기 확인은 하지 않았다: 화면과 울림이 바뀌지 않고, 두 경로 모두 서버 시각과 401 응답에 달려 있다.

CI(두 번째 리뷰 반영):

| 항목 | 결과 |
|---|---|
| CI #193(로컬 `dc99769b`: 코드 `0db465d0`·문서, 원격 `732b5a59`, 코드는 `b40a2ca5`) | 23개 잡 모두 초록, 재실행 없음(https://github.com/jjyn0215/larmu/actions/runs/52947722812). `android contract (go)`: "10 tests, 0 skipped, 0 failed"(계정 8, 동기화 2: 만료 뒤 읽기를 더한 수렴 시험이 실제 Go 서버에서 건너뛰지 않고 통과). `android (new app)`의 모듈 시험(`:core:logic`, `:core:data`, `:core:alarm`, `:feature:*`, `:app`)은 모두 실제 실행 |

### R3-2 2단계 1부: 계정 알람을 알람 코어로 (2026-12-31, ADR 0045)

R3-2 1단계는 master에 병합(`05a49f8f`)된 뒤 이어 받았다. 바뀐 것: 울릴 계정 알람 선발(서버 `applyStates`), 참여의 스누즈·소리와 `ringableFrom`, 회차 행의 사람·멤버십 epoch(DB 버전 3), 계정 사건의 인박스와 알람 코어의 넘겨받기, 알람 코어 판정의 APPLIED·STALE ACK(대사를 마칠 때까지 잡아 둠), 사본의 사람·사건. 알람 코어의 판정(ADR 0035·0037·0038·0040·0041)은 바꾸지 않았다.

LXC(자동):

| 항목 | 결과 |
|---|---|
| `:core:data` | 119 통과 + 계약 시험 10 건너뜀(서버 주소 없음, 컴파일은 함). 새 시험: `AccountAlarmsTest` 7(개인 알람의 참여 설정과 늦은 경계, 로그아웃·받지 않음·다른 기기 줄, 이 기기 바인딩 끔, 그룹은 참여를 켜고 지금 epoch일 때만, 툼스톤, 쓸 수 없는 설정의 기본값, 읽지 못하는 규칙), `AccountHandoffTest` 8(이 기기 사건 뒤에 쌓이는 확정 상태와 잡힌 APPLIED·풀기, 없는 회차를 계획에서 만들기와 사람·epoch, 동의로 거부된 효과를 한 번만 적고 STALE, 먼저 온 철회, 다른 멤버십의 상태 STALE, 창 밖 회차 `UNKNOWN_OCCURRENCE`, 스냅샷 상태는 ACK 없이 한 번, 원장 주인이 없으면 버림), `MemberEventPayloadsTest` 5(왕복·전체 정밀도·읽지 못하는 payload), `AccountLedgerTest` 2(페이지의 인박스 행과 판정 행, 다른 계정의 인박스 지움). 바꾼 것: `AccountSyncTest`(실제 넘겨받기를 거쳐 APPLIED와 `aggregateRevision`, 오지 않는 요청은 멈추지 않고 10초에 실패), `AccountLedgerTest`(받은 upsert는 잡힌 APPLIED), `LarmuDatabaseMigrationTest`(1→3, 2→3에서 원장·ACK 보존) |
| `:core:alarm` | 229 통과. 새 시험: `AccountRingTest` 6(참여 설정으로 예약·울림과 사람, 경계 전의 지난 회차는 만들지 않음, `takeAccount`는 잠금 아래 넘겨받기 → 대사 → 풀기, 넘겨받기 실패면 풀지 않고 다음은 됨, 같은 ID의 로컬 알람이 이김, 삭제된 계정 알람은 울림만 끝까지), `DirectBootTest` 1(계정 회차가 사람·epoch·사건과 함께 사본을 지나 잠금 중 참여 설정으로 울리고, 잠금 중에는 넘겨받지 않으며 CE를 읽지 않고, 잠금 해제 뒤 버림 없이 합쳐짐). 기존 시험은 `ensure`의 새 인자만 맞춤 |
| `:app` | 31 통과(Hilt 그래프에 `AccountBook`·`AccountCore`) |
| 변이 확인 | 19개를 하나씩 넣었고 모두 해당 시험이 실패(끝난 뒤 소스 해시 대조): 바인딩 무시, 그룹 epoch 무시, 경계를 이른 쪽으로, 동의 무시, 거부된 효과를 적지 않음, 같은 효과를 거듭 적음, 판정 ACK를 잡지 않음, 원장 APPLIED를 잡지 않음, 명령의 판정을 상태로, 먼저 온 철회를 넘기지 않음, payload 시각을 밀리초로, 동기화가 알람 코어를 부르지 않음, `ringableFrom`을 넘기지 않음, 풀지 않음, 넘겨받지 않음, 같은 ID의 계정 알람을 넣음, 합치기가 계정 알람을 버림, 사본에 사람을 담지 않음, 예약 때 사람을 적지 않음. 처음 돌릴 때 "동기화가 알람 코어를 부르지 않음"은 `AccountSyncTest`가 오지 않는 ACK 요청을 끝없이 기다려 멈췄다(시험에 10초 제한을 더함), "같은 ID의 계정 알람을 넣음"은 계획이 같아 살아남았다(계정 쪽 계획을 08:00으로 바꿔 잡음) |

계약 시험은 서버가 있어야 해 CI에서만 돈다. 이번 1부는 계약 시험을 더하지 않았다: 기존 동기화 계약 시험이 실제 넘겨받기를 거쳐 APPLIED·STALE ACK를 Go에 보내고 모두 받아들여지는지 본다. redroid·실기기 확인은 하지 않았다: 계정 알람을 화면에 보이는 것(2부)과 로그인한 시험 서버가 필요하다(실기기 B, dev-insecure 로컬 서버). 예약 성공을 울림으로 보지 않는다.

CI(R3-2 2단계 1부):

| 항목 | 결과 |
|---|---|
| CI #197(로컬 `260bc6ee`: 코드 `1cc21cd3`·문서, 원격 `38907900`) | 23개 잡 가운데 21개 초록(https://github.com/jjyn0215/larmu/actions/runs/52960213486). `android (new app)` 실패: R2 시험 `RecoveryTest`가 부팅 대사 뒤 사본 쓰기를 기다리지 않는 경쟁(원래 있던 것, `8ce10741`에서 고침). `server smoke e2e (kotlin)` 실패: Kotlin 서버 스모크의 시간 초과(이 변경과 무관, 다음 실행 초록) |
| CI #198(로컬 `8ce10741`, 원격 `6952ca3a`) | 23개 잡 모두 초록, 재실행 없음(https://github.com/jjyn0215/larmu/actions/runs/52962407836). `android contract (go)`: "10 tests, 0 skipped, 0 failed". `android (new app)`의 모듈 시험은 실제 실행 |

### R3-2 2단계 1부 첫 리뷰 반영(2026-12-31, ADR 0045)

바뀐 것: 회차의 주인 표시(`OwnerChanged`: 다른 사람이면 처음부터, 같은 사람의 새 epoch면 이어 감, 같은 ID의 로컬 알람이면 계정 사건을 적지 않음), DB 2→3이 계정 cursor를 비워 스냅샷으로 다시 읽음, 알람 코어를 읽는 모든 호출이 먼저 인박스를 넘겨받음, ACK는 서버 이벤트 ID만(철회의 회차 기록 ID는 넘겨받을 때 만듦)과 `ignored` 셈, 계약 시험에 철회 ACK.

LXC(자동):

| 항목 | 결과 |
|---|---|
| `:core:data` | 130 통과 + 계약 시험 10 건너뜀(서버 주소 없음, 컴파일은 함). 새로 11개. `LedgerEntryOwnerTest` 4(같은 사람의 새 epoch로 옮겨 이어 감, 낡은 epoch의 거부된 효과는 거부 그대로·수는 셈, 다른 사람 사건은 빠짐·A→B→A도, 주인과 `supersedes` 규칙). `AccountHandoffTest` 4(같은 ID 로컬 알람의 회차는 계정 사건을 받지 않음·STALE `OTHER_OWNER`, 그룹에 다시 들어오면 새 epoch로 이어 감·낡은 epoch는 `MEMBERSHIP_EPOCH`, 다른 사람의 회차는 처음부터, 철회 하나가 효과 둘을 철회해도 ACK는 서버 이벤트 ID 하나). `AccountSyncTest` 2(철회 ACK를 Go처럼 답하는 서버가 받음, 서버가 무시한 ACK는 지우고 `ignored`로 셈). `MemberEventPayloadsTest` 1(주인 바뀜 왕복). 바꾼 것: `LarmuDatabaseMigrationTest`의 2→3이 cursor를 비우고 원장 주인·자기 상태는 남김 |
| `:core:alarm` | 234 통과. 새로 `AccountRingTest` 5: 재시작한 엔진의 첫 호출이 트리거여도 인박스를 먼저 넘겨받아 해제된 회차를 울리지 않음(답하기·대사도 넘겨받음, 잡힌 ACK는 풀지 않음), 넘겨받기에 실패해도 트리거는 울림, 다른 사람이 가졌던 회차를 이 사람의 상태로 판정(대사와 트리거 모두), 다시 들어온 그룹의 회차를 새 epoch로 이어 감, 계정이 적은 같은 ID 로컬 알람의 회차를 로컬 주인으로 되돌림 |
| `:app` | 31 통과 |
| 변이 확인 | 13개를 하나씩 넣었고 모두 해당 시험이 실패(끝난 뒤 소스 해시 대조). 고치기 전 동작으로 되돌린 것: 같은 ID 로컬 알람 확인 없음, 넘겨받기의 주인 바뀜 없음, 알람 코어의 주인 가져오기 없음(전부·트리거만·대사만), 마이그레이션이 cursor를 남김, 인박스는 동기화의 대사만 넘겨받음, ACK에 "이벤트:효과". 새 규칙의 변이: epoch 옮기기 없음, 다른 사람 사건을 남김, 더 작은 epoch로도 바꿈, 넘겨받기 실패가 트리거를 멈춤, `ignored`를 세지 않음. "epoch 옮기기 없음"은 `AccountHandoffTest`가 잡지 못하고(새 epoch의 해제가 리비전으로 앞섬) `LedgerEntryOwnerTest`가 잡는다 |

계약 시험은 서버가 있어야 해 CI에서만 돈다. 철회 ACK 단계는 같은 계정으로 하므로 로그인 수(29번)는 그대로다. redroid·실기기 확인은 하지 않았다: 화면이 바뀌지 않고, 계정 알람 표시는 2부, 로그인한 시험 서버는 실기기 B에서 쓴다.

### R3-2 2단계 1부 두 번째 리뷰 반영(Hard problems, 2026-12-31, ADR 0045 결정 3·4)

바뀐 것: 종료 표시(`cancelled`·`finalized`)는 주인의 것이라 주인을 바꿀 때 같은 트랜잭션에서 지움(`LedgerStore.changeOwner`), 알람 코어는 그 알람이 아직 울릴 수 있는 회차만 가져옴(`mayRing`: 닫히지 않았고, 다른 사람의 것이면 경계 뒤나 앞으로 올 회차, 나머지의 트리거는 `OTHER_OWNER`), 사본 합치기는 주인이 같을 때만 종료 표시를 옮김, DB 2→3은 표시만 쓰고 알람 코어의 첫 호출이 계정 원장의 자기 상태·효과를 스냅샷과 같은 사건으로 인박스에 넣음(`AccountHandoff.handOver`), 넘겨받기에 실패한 트리거는 그 회차에 기다리는 해제를 쓰지 않고 읽어 따름(`DISMISSAL_WAITING`, 해제가 아니면 원장대로, 읽지 못하면 울림). 고치기 전 마지막 CI는 #200(로컬 `a9352971`, 원격 `75bdb1e4`, 초록, https://github.com/jjyn0215/larmu/actions/runs/52969410557).

LXC(자동):

| 항목 | 결과 |
|---|---|
| `:core:data` | 137 통과 + 계약 시험 10 건너뜀(서버 주소 없음, 컴파일은 함). 새로 `AccountHandoffTest` 7: 다른 사람의 상태가 만든 종료 표시(종료, 툼스톤)는 주인과 함께 지워지고 이 사람의 상태로 다시 판정, 업데이트 뒤 첫 넘겨받기가 계정 원장의 자기 상태·효과를 넣음(해제로 닫힘, 그 뒤 철회된 효과는 철회 뒤에 와서 거부, ACK 없음, 표시 지움, 뒤의 스냅샷은 더하지 않음), 로그아웃 상태로 업데이트했으면 넣지 않고 표시만 지움, 기다리는 사건을 쓰지 않고 차례대로 적용해 해제를 읽음(스누즈는 아님, 그 뒤 확정 해제는 해제), 기다리는 원격 해제는 이 기기가 받을 때만(동의), 다른 사람이 남긴 해제는 이 사람의 회차를 끝내지 않음, 다른 회차의 읽지 못하는 배달이 넘겨받기를 멈춰도 이 회차의 해제는 읽음(이 회차의 것을 읽지 못하면 오류). 바꾼 것: `LarmuDatabaseMigrationTest` 2→3이 넘기기 표시를 씀 |
| `:core:alarm` | 242 통과(`ReservationModelTest` 기본 실행 포함). 새로 `AccountRingTest` 8(하나는 바꿈): 넘겨받기에 실패한 트리거는 기다리는 해제가 끝낸 회차를 울리지 않고 아무것도 적지 않음(첫 리뷰의 "넘겨받기에 실패해도 트리거는 울림"을 대신함), 새 프로세스가 재개할 울림도 같음, 기다리는 것이 해제가 아니거나 읽지 못하면 울림, 넘겨받았으면 따로 읽지 않음, Carol이 해제한 화요일(종료)·수요일 툼스톤이 주인과 함께 지워져 이 사람의 회차가 예약되고 울림(대사 뒤에 온 Carol의 종료도 트리거에서), 이 사람의 경계 전에 온 Carol의 회차는 그대로 Carol의 것으로 두고 늦게 울리지 않으며 트리거는 `OTHER_OWNER`, 새 epoch로 다시 들어오면 자기 상태가 만든 종료를 다시 만들어 울리지 않음. `DirectBootTest` 1: 주인이 바뀌기 전에 쓴 사본의 종료 표시는 합치지 않고 새 주인의 회차는 예약 그대로 |
| `:app` | 31 통과 |
| 고치기 전 코드 | 제품 코드를 `a9352971`로 되돌리고 새 API만 흉내(`dismisses`는 늘 false, 상수)를 넣어 새 시험을 돌림. `:core:data` 8개 가운데 7개 실패: 마이그레이션이 표시를 쓰지 않음, 업데이트 뒤 넘겨받기가 0건(기대 3), 계정 없는 표시가 남음, 다른 사람의 종료가 남아 `[true, true, DUPLICATE_INSTANT]`, 기다리는 해제를 읽지 않음 3개. 통과한 하나는 "다른 사람이 남긴 해제는 이 사람의 회차를 끝내지 않음"(고친 뒤에도 지켜야 할 경계). `AccountRingTest` 18개 가운데 7개 실패: 기다리는 해제가 끝낸 회차를 울림(늦은 울림·재개), Carol의 종료가 남아 주인이 Carol 그대로, 경계 전 Carol의 회차를 이 사람이 가져감, 다시 들어온 사람의 회차 주인이 이전 epoch 그대로. 이 가운데 "해제가 아니면 울림"·"읽지 못하면 울림"은 새로 읽는지 확인하는 부분에서만 실패(울림은 고치기 전에도 같음). "넘겨받았으면 읽지 않음"은 고치기 전에도 통과. 되돌린 뒤 제품 코드는 백업과 바이트 단위로 같음을 확인 |
| 변이 확인 | 2개: 합치기의 주인 확인을 빼면 `DirectBootTest` 새 시험이 실패("Carol's end is not this person's"), `mayRing`의 경계 규칙을 빼면 경계 전 Carol의 회차가 이 사람의 늦은 울림으로 울려 `AccountRingTest`가 실패. 끝난 뒤 되돌림 |

계약 시험은 바꾸지 않았다(로그인 29번 그대로). 세 건 모두 같은 기기의 원장·인박스 상태에 달려 있고, Go가 보내는 사건은 그대로다. redroid·실기기 확인은 하지 않았다: 계정 알람을 화면에 보이는 것은 2부이고, 두 계정의 같은 그룹 회차, 버전 2 설치, 넘겨받기 실패는 기기에서 시점을 맞춰 만들 수 없다.

CI(두 번째 리뷰 반영):

| 항목 | 결과 |
|---|---|
| CI #201(로컬 `84a7e21c`: 코드 `665e7691`·문서, 원격 `2735222e`, 코드는 `b1b1d373`) | 23개 잡 가운데 22개 초록(https://github.com/jjyn0215/larmu/actions/runs/52976718432). `:core:data`·`:core:alarm` 시험은 실제 실행해 통과. `android (new app)` 실패: `:app` `RingingFlowTest.aButtonOfAnEarlierCycleLeavesTheRingThatFollowed`("the ring's buttons go with it"). `RingController.stop`은 울림을 목록에서 뺀 바로 뒤에 버튼과 제한 알림을 취소하는데(다른 스레드), 시험은 목록만 기다리고 곧바로 버튼을 봤다(R2부터 있던 경쟁, 로컬 31 통과). 둘 사이에 200ms를 넣으면 이 시험과 `withoutTheExactPermissionTheRingIsALimitedNotification`이 실패하고, 둘을 함께 기다리게 고친 시험(`1976d1ac`)은 통과(넣은 지연은 뺌) |
| CI #202(로컬 `1976d1ac`, 원격 `ab06fb52`) | 23개 잡 모두 초록, 재실행 없음(https://github.com/jjyn0215/larmu/actions/runs/52978789813). `android (new app)`의 `:app` 시험은 실제 실행, `:core:data`·`:core:alarm`은 #201과 입력이 같아 FROM-CACHE. `android contract (go)`: "10 tests, 0 skipped, 0 failed" |
