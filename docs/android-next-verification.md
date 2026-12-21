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
