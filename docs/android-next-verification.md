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
| A 부팅 | 재부팅 뒤 잠금 해제 전 울림(DE), 해제 뒤 대사, 재부팅 중 지난 회차 | 컨테이너·에뮬레이터 재시작 뒤 `LOCKED_BOOT_COMPLETED`·`BOOT_COMPLETED` 로그, 지난 회차의 지연 울림·놓침 판정(시계 조작) | 실제 암호 잠금 상태(FBE)에서 잠금 해제 전 울림, 4대 |
| A 시간대·시계 | 시간대 수동 변경, 시계 앞뒤로, DST 경계 | `cmd alarm set-timezone`·시계 설정 뒤 대사 로그와 예약 시각(IANA 계획대로, 중복·누락 없음) | 설정 앱에서 바꾼 뒤 같은 확인, 4대 |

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
