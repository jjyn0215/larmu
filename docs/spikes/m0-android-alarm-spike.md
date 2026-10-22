# M0 Android 알람 스파이크

기준 PRD-SRS5 §5.2/§6.3/§9.1/§10, FR-002/009/014·NFR-001~003.
예약 ACK·FGS 시작·MediaPlayer `isPlaying`·진동 요청은 **실제 울림(소리/진동) 증거가 아니다**. 미시험은 미검증으로 표기한다.
redroid는 상태/UI·프로토콜 회귀용이며 실제 OEM 전력·음향·FSI·재부팅 검증을 대신하지 않는다(PRD 9.1).

> **M0 완료 처리(2026-10-15 사용자 결정):** 아래 체크리스트의 미검증 항목(실제 소리/진동, 재부팅·Direct Boot, 잠금화면,
> API29~34, OEM, 장시간, 동시 알람, DND/음량0, FSI 설정 토글)은 M2 완료 조건으로 옮겼다(PRD 10절 M2 행).
> 공식 에뮬레이터로 얻은 M2 사전 증거는 [m0-emulator-container.md](m0-emulator-container.md).

## 2026-10-15 재수행 (구현 프로필 교체 후)

- 기기: redroid 15 (API35, x86_64, userdebug `AP3A.240905.015.A2`), adb `10.0.11.3:5555`, 화면 1080×1920, 잠금화면 없음.
- APK: `use-exact`(dev.letsalarm.android.debug, USE_EXACT_ALARM) /
  `schedule-exact`(dev.letsalarm.android.schedule.debug, `-PspikeSchedulePermission=true`, SCHEDULE_EXACT_ALARM만).
  둘 다 `adb install -g`(POST_NOTIFICATIONS 허용). 코드: `androidApp/src/debug`, 정책: `androidApp/src/main/.../engine`.
  APK SHA256(작업 트리 빌드, 커밋 없음): 본 실행 use-exact `58c469f9…`/schedule `60073d22…`,
  보충 use-exact `d8f65062…`/schedule `09c617a9…`(정책 수정·라벨·appop 필드), 오디오 `575abe39…`(포커스 재시도).
- 드라이버: [scripts/redroid_probe.py](scripts/redroid_probe.py). 본 실행 증거 [evidence/redroid-2026-10-15-m0](evidence/redroid-2026-10-15-m0/),
  보충 실행 증거 [evidence/redroid-2026-10-15-m0-followup](evidence/redroid-2026-10-15-m0-followup/)(FSI 진단·Doze 재설계·정책 수정 확인),
  [evidence/redroid-2026-10-15-m0-audio](evidence/redroid-2026-10-15-m0-audio/)(오디오 포커스 재시도 3회).
  `results.json`=스크립트 판정 원본, `events.jsonl`=해당 실행 구간의 앱 JSON 로그, `commands.jsonl`=adb 명령 기록(logcat 폴링 출력 생략), `*-alarm/services/power/notification/audio/focus.txt`=패키지 한정 dumpsys 발췌.
- 이전 구현자의 중단 증거 `evidence/redroid-2026-10-15-interrupted/`는 참고용이며 아래 판정에 쓰지 않았다.
- 시스템 시계는 바꾸지 않았다: 컨테이너가 호스트 커널 시계를 공유해 `cmd alarm set-time`은 Proxmox 호스트 시계를 움직인다.
- 실행 전후 전역 상태(시간대·auto_time_zone·deviceidle·화면·우리 패키지 부재)를 기록/복원했다(`restore.json`). 다른 패키지는 건드리지 않았다.

### 결과 요약

판정은 스크립트 원본(`results.json`)과 검토 판정을 함께 적는다. 검토에서 바꾼 판정은 이유를 남긴다.

| 항목 | 케이스(증거 접두어) | 스크립트 | 검토 판정 | 핵심 관측 |
|---|---|---|---|---|
| 설치/정확 권한 | setup-use-exact | PASS | **통과**(재판정) | 스크립트가 logcat에 남은 이전 실행 STATUS를 읽은 버그. 이번 실행 첫 STATUS(1792053365115)로 재확인: API35 exact=true·USE_EXACT_ALARM granted. 버그는 스크립트에서 수정 |
| setAlarmClock 정시 | exact-foreground-1~3, exact-background-1~3 | PASS×6 | **통과** | 발화 오차 0~2ms(6회), FGS 시작 계획 대비 12~21ms. `exactAllowReason=policy_permission`, Alarm clock showIntent 확인 |
| 진동 전용 FGS | 위 6건, policy-label-background | PASS | **통과**(redroid) | `types=0x400` systemExempted, 실행 중 wake lock 보유→종료 후 해제. 진동 하드웨어 없음(`hasVibrator=false`) → 실제 진동 **미검증** |
| 소리 FGS 조합 | sound-foreground-dismiss, sound-background-screen-off(audio) | PASS | **통과**(redroid) | `types=0x402` systemExempted\|mediaPlayback, USAGE_ALARM 플레이어 started·포커스 스택 등록, DISMISS 시 audio/focus/진동/wake lock 해제. 실제 소리 **미검증** |
| 백그라운드 오디오 포커스 | sound-background-screen-off(followup→audio) | FAIL→PASS | **발견·대응** | API35 백그라운드 시작 직후 `requestAudioFocus`=FAILED(재시도 없음). 100ms 재시도 시 3회 모두 4번째(시작 후 ~310ms) 획득, 오디오 시작 계획 대비 340~366ms |
| foreground UI 전환 | exact-foreground-1~3 | PASS | **통과** | 앱 활성 시 내부 전환으로 SpikeAlarmActivity 표시, Back은 소비하고 timeout까지 울림 유지 |
| 백그라운드 heads-up | exact-background-1~3 | PASS | **통과** | 화면 켜짐·잠금 없음에서는 FSI Activity 미실행, heads-up 알림만(스크린샷) |
| 화면 OFF + FSI 허용 | screen-off-fsi-allowed | PASS | **통과** | FSI로 울림 Activity 실행·화면 켜짐(Awake), 스크린샷 |
| FSI 거부(appops) | screen-off-fsi-denied, fsi-denied-foreground, fsi-appop-diagnostic | FAIL×2, OBSERVED | **동작 통과·진단 미검증** | 거부 시 화면 OFF 유지·전체 화면 미실행, foreground 내부 전환은 동작. 그러나 shell `appops set <pkg> USE_FULL_SCREEN_INTENT deny`(package mode, uid mode=allow 유지) 뒤에도 `canUseFullScreenIntent()`·raw appop 모두 허용 보고(새 프로세스 포함). 실제 설정 토글의 진단 반영은 실기기 확인 필요 |
| 알림 거부 | notifications-denied-background | PASS | **통과** | POST_NOTIFICATIONS 회수 상태에서도 FGS 시작, notifications=false 보고 → 제한 진단 필요 |
| Doze | doze-force-idle, doze-idle-then-schedule | FAIL, PASS | **통과**(보충) | 1시간 이내 alarm clock이 있으면 `min_time_to_alarm=1h` 때문에 force-idle이 INACTIVE에서 멈춤(알람 보호 동작). deep IDLE 선진입 후 예약하면 IDLE 유지→3ms 오차 발화 |
| 시간대 변경 | timezone-change | PASS | **통과** | TIMEZONE_CHANGED가 exported=false receiver에 전달, LA로 바뀌어도 고정 Asia/Seoul 기준 같은 UTC로 재등록·2ms 오차 발화, Seoul 복원 |
| TIME_SET | timezone-change | PASS | **미검증**(실제 수신) | shell의 TIME_SET 송신은 `Permission Denial`. 앱 내부 시뮬레이션 대사만 같은 UTC 유지 확인. 시계 변경은 호스트 시계 영향으로 시험 안 함 |
| MY_PACKAGE_REPLACED | package-replaced | FAIL | **통과**(재판정) | `dumpsys alarm`이 같은 `Alarm{47c02d2}`를 "Next wake from idle"에 중복 출력한 것을 2개로 센 판정 버그. 실제 OS 알람 1개·발화 1회·STALE 없음. 스크립트는 고유 ID로 수정 |
| 프로세스 종료 근사 | stop-app-process-kill | PASS | **통과**(근사) | `am stop-app` 후 프로세스 없음·예약 유지·191ms 지연 발화. OEM LMK/최근앱 스와이프는 미검증 |
| force-stop | force-stop | PASS | **통과** | 예약 제거·미발화(예상된 제한). 재실행 시 Android15가 LOCKED_BOOT_COMPLETED/BOOT_COMPLETED 전달, 대사 3회에도 같은 PendingIntent로 지연 울림 1회 |
| 정확 권한 없음 | sched-denied-vibrate, sched-denied-sound(-policy), sched-denied-forced-system-exempted | PASS, OBSERVED, PASS | **통과**·정책 수정 | 신규 설치 기본 exact=false → setAndAllowWhileIdle fallback. inexact 발화에서 mediaPlayback FGS도 `ForegroundServiceStartNotAllowedException`, systemExempted는 `SecurityException`. 정책을 "정확 권한 없으면 모든 모드 FGS 없음·제한 알림"으로 변경 후 재확인 PASS |
| 권한 허용 전환 | sched-grant | PASS | **통과** | appops allow → SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED 수신 → setAlarmClock 재등록 → systemExempted |
| 권한 회수 | sched-revoke-pending | PASS | **통과** | 회수 즉시 앱 프로세스 종료·OS 알람 제거·회수 중 미발화. 재실행(stopped-state 해제 브로드캐스트 포함) 시 inexact 지연 울림→제한 알림 |
| 10분 timeout | timeout-10min | PASS | **통과** | 600,054ms 후 TIMEOUT, 서비스·wake lock·알림 정리 |
| 10분 초과 누락 | sched-missed | PASS | **통과** | 계획 후 663,711ms 재실행 → MISSED 기록, 지연 울림 없음 |

### 확정한 실패 계약·설계 결정

1. **FGS 타입**(`RingingPolicy`, 단위 테스트): API34+ 진동 systemExempted, 소리 systemExempted|mediaPlayback,
   API29~33은 systemExempted 미전달. **정확 알람 권한이 없으면 어떤 모드도 FGS를 시작하지 않고** 제한 알림·준비 상태 "제한"으로 기록한다.
   초안의 "소리 모드 mediaPlayback 단독 fallback" 가설은 redroid에서 거부되어 폐기했다. 무음 오디오 루프는 쓰지 않는다.
2. **오디오 포커스**: 백그라운드 알람 트리거에서는 진동을 즉시 시작하고, 포커스는 짧게 재시도한다(spike 100ms×최대 20회).
   최종 실패는 AUDIO_FOCUS_DENIED로 기록·제한 안내한다. M2 엔진은 재시도 상한/타이머를 정시 KPI(5초) 안에서 확정한다.
3. **복구 대사**(shared `RecoveryPolicy`): 미처리 회차는 계획+10분까지 1회 지연 울림, 이후 MISSED, 계획+60분부터 EXPIRED(리뷰 반영, 스파이크 실행 뒤 추가).
   처리된 ID는 다시 울리지 않는다.
   복구 Receiver는 예약만 하고 FGS는 알람 트리거에서 시작한다. AlarmManager 최소 futurity(약 5초) 때문에 지연 울림은 대사 후 약 5초 뒤다.
4. **재등록 멱등성**: 회차 ID data URI+고정 requestCode의 immutable PendingIntent 재등록으로 중복 대사(boot 2종+APP_START)에도 OS 알람 1개.
5. **Android 15 stopped state**: force-stop/정확 권한 회수 후 사용자가 재실행하면 LOCKED_BOOT_COMPLETED/BOOT_COMPLETED가 앱에 다시 온다.
   부팅 Receiver가 "실제 부팅"이라고 가정하지 않도록 M2 원장 대사는 멱등이어야 한다.
6. **진단**: POST_NOTIFICATIONS 거부·FSI 거부에서도 FGS는 시작되므로 준비 상태 화면이 별도로 경고해야 한다.
   FSI는 `canUseFullScreenIntent()`만으로 충분한지 실기기 설정 토글로 재확인한다(redroid shell appops와 불일치).

### 체크리스트

- [x] setAlarmClock 우선, 회차별 immutable PendingIntent, Receiver 원장 재검사·중복 방지 (redroid API35)
- [x] API34+ systemExempted 적격(정확 권한 有)/부적격(無, SecurityException), 실제 오디오 때만 mediaPlayback 조합 (redroid API35)
- [x] 10분 timeout·DISMISS 시 진동/오디오/포커스/wake lock/알림 정리 (redroid)
- [x] FSI 허용/거부 동작, 화면 OFF, 백그라운드 heads-up, foreground 내부 UI, 알림 권한 거부 (redroid; 잠금화면 없음)
- [x] Doze deep IDLE 중 alarm clock 발화 (redroid force-idle)
- [x] 시간대 변경 재대사·같은 UTC 유지, MY_PACKAGE_REPLACED, force-stop, 정확 권한 회수/재허용·fallback, 10분 지연/누락 경계 (redroid)
- [ ] **미검증** 실제 소리 출력·실제 진동(redroid에 진동기 없음, 오디오는 출력 확인 불가)
- [ ] **미검증** 실제 재부팅·LOCKED_BOOT_COMPLETED 후 Direct Boot 잠금 상태 울림·USER_UNLOCKED 병합(redroid 재부팅 불가)
- [ ] **미검증** 실제 TIME_SET/수동 시각 전진·후진(호스트 시계 공유)
- [ ] **미검증** 잠금화면(keyguard) 위 FSI·showWhenLocked(redroid 잠금 없음)
- [ ] **미검증** API29/31/32/33/34·최신 안정 OS, SCHEDULE_EXACT_ALARM(maxSdk32) 실제 사용자 승인 흐름
- [ ] **미검증** Pixel/Samsung/Xiaomi/OPPO/OnePlus 절전·자동시작·최근앱 스와이프·OEM kill, 장시간(2주·1만 회)
- [ ] **미검증** 동일 시각 여러 알람(스파이크는 단일 probe), DND·알람 음량 0, 채널 차단, 모드 전환 중 울림, Doze+inexact 지연
- [ ] **미검증** FSI 설정 토글과 `canUseFullScreenIntent()` 일치(실기기)
- [ ] RecoveryReceiver exported=false로 BOOT_COMPLETED/LOCKED_BOOT_COMPLETED/TIME_SET 실제 수신(삼성 등 OEM 포함).
  redroid에서는 TIMEZONE_CHANGED·MY_PACKAGE_REPLACED·SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED·stopped-state 해제 boot 2종 수신만 확인.

실패 계약: 미적격/권한 부족은 제한 사유와 fallback 상태를 기록하고 알람을 성공으로 표시하지 않는다.
실기기 증거 없이 진동 FGS/Direct Boot/OEM 게이트 완료를 선언하지 않는다.

## 기록 양식(실기기)

기기/OEM/모델, OS/API, 빌드/해시, 권한/채널/FSI/DND/음량, 소리/진동 모드,
예정UTC·관측 소리/진동 시작UTC·오차, 종료/중복 여부, FR/NFR, logcat/영상 링크를 기록한다.
