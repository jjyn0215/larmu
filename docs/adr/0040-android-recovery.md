# 0040. Android 복구: 복구 방송과 주기 대사는 같은 대사를 부른다

- 상태: 채택(R2 2부 2단계 뒷부분 1, 리뷰 대기). Direct Boot 사본(2-2b-2)은 이 ADR에 결정을 더한다
- 날짜: 2026-12-29
- 관련: [0016](0016-android-ringing-policy.md), [0034](0034-android-app-modules.md)(Hilt 규칙: 잠금 해제 전 자격 증명 저장소 금지), [0037](0037-android-reservation-budget.md)(대기 회차, 여유 20), [0038](0038-android-ringing.md)(결정 3 묶음 대사, 결정 10 판정·재확인), PRD 6.3.6·6.3.7·6.3.9, native-migration-plan 2.2(옛 이름)·2.3(DI), [android/README.md](../../android/README.md) 복구

## 맥락

- 2-2a까지 대사는 편집, 앱 시작, 트리거, 답, 재확인에서만 돈다. 트리거가 오지 않으면 대기 회차(ADR 0037)를 채우거나, 프로세스와 함께 사라진 재확인(ADR 0038 결정 10)과 끊긴 울림의 재개를 다시 물을 기회가 없다.
- 재부팅은 모든 예약을 지운다. 업데이트, 시계·시간대 변경, 정확 권한 허용은 예약을 다시 봐야 할 때다(PRD 6.3.6).
- WorkManager는 데이터베이스를 자격 증명 암호화 저장소에 둔다. 기본 초기화(`androidx.startup`)는 프로세스 시작 때 돌아서, 첫 잠금 해제 전에 프로세스가 뜨면(Direct Boot 수신기) 그것을 열려고 한다.

## 결정

1. **복구 수신기 `app.larmu.engine.RecoveryReceiver`(옛 이름, directBootAware, 내보내지 않음)가 복구 방송을 받는다.**
   - `BOOT_COMPLETED`(잠금 해제 뒤 옴), `LOCKED_BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, `TIME_SET`, `TIMEZONE_CHANGED`, `SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED`(API 31+, 허용될 때만 옴. 회수는 프로세스를 끝내고 아무것도 알리지 않는다).
   - 잠금 해제 뒤면 `goAsync` 안에서 `AlarmEngine.reconcileAll(원인)`을 끝까지 돌리고 방송을 마친다. 그다음 주기 대사가 예약돼 있는지 본다(결정 2).
     묶음(`Reconciles`, 1초 뒤)을 쓰지 않는다. 방송이 끝나면 프로세스가 곧 끝날 수 있어서, 대사가 끝나기 전에 방송을 마치면 그 대사를 잃는다.
   - 수신기는 예약만 한다(PRD 6.3.7). 지금 울려야 할 회차는 대사가 늦은 울림이나 재개로 묻고, 그 트리거가 울림 FGS를 시작한다. Android 15는 `BOOT_COMPLETED` 수신기가 `mediaPlayback` FGS를 시작하지 못하게 한다.
   - 첫 잠금 해제 전에는 로그만 남긴다(`RECOVERY_LOCKED`). Direct Boot 사본은 2-2b-2에서 더한다.
   - `USER_UNLOCKED`는 실행 중 등록한 수신기에만 오고 매니페스트 수신기에는 오지 않는다. 그래서 넣지 않는다. 옛 앱 매니페스트에는 있었다. 재부팅 뒤 잠금 해제는 `BOOT_COMPLETED`가 알린다.
2. **주기 대사는 WorkManager 고유 주기 작업 하나다.**
   - 고유 이름 `larmu.reconcile`, 작업 클래스 `app.larmu.engine.ReconcileWorker`. 둘 다 옛 앱 이름이라 옛 앱이 남긴 작업도 이 작업으로 돈다.
   - 15분마다(PRD 6.3.6의 최소). 첫 실행도 15분 뒤다. 예약하는 쪽(앱 시작, 복구 방송)이 방금 대사를 했다.
   - 이미 있으면 그대로 둔다(`KEEP`). 다음 실행 시각이 앱을 열 때마다 밀리지 않는다.
   - 대사가 실패하면 WorkManager 백오프로 다시 한다.
   - OS가 늦출 수 있다(Doze, 대기 버킷). 정시는 맡지 않는다. 트리거가 없을 때 대기 회차, 끊긴 울림의 재개, 프로세스와 함께 사라진 재확인을 채우는 몫이다.
3. **WorkManager는 첫 잠금 해제 뒤 필요할 때 시작한다.**
   - 매니페스트에서 시작 초기화(`androidx.work.WorkManagerInitializer`)를 뺀다. `LarmuApp`이 `Configuration.Provider`로 설정을 준다: Hilt 작업 팩토리(`HiltWorkerFactory`), JobScheduler ID 범위 1000~99999.
   - 잠금 해제 전에는 WorkManager를 부르지 않는다(`PeriodicReconciles.ensure`가 먼저 본다).
   - ID 범위는 감시 작업(`AlarmSentinelService`, ID `0x4C41524D`, 강제종료 감지)과 겹치지 않게 둔다. API 34+는 WorkManager가 자기 네임스페이스(`androidx.work.systemjobscheduler`)도 쓴다(redroid에서 ID 1000 확인).
   - WorkManager는 API 29에서 강제종료를 알려고 알람 하나(10년 뒤)를 둔다. ADR 0037의 여유(500 − 480 = 20) 안이다. API 30+는 프로세스 종료 사유를 읽어서 알람을 두지 않는다.
4. **판정은 바꾸지 않는다.** 새로 대사를 부르는 곳은 모두 `reconcileAll`이고, 예약 교체·재요청 판정(ADR 0038 결정 9·10)과 예산(ADR 0037)을 그대로 거친다.

## 받아들인 것

- **주기 대사는 늦을 수 있다.** Doze와 대기 버킷이 몇 시간까지 미룰 수 있다. 그 사이 대기 회차는 트리거, 앱 시작, 복구 방송이 채운다. 대기 회차는 서 있는 회차보다 늦으므로(ADR 0037) 앞 트리거의 대사가 먼저 돈다.
- **업데이트는 예약과 감시 작업을 지우지 않는다.** `MY_PACKAGE_REPLACED` 대사는 서 있는 것을 다시 묻지 않는다(redroid에서 `armed 0`, 감시 작업 `STANDING`).
- **WorkManager가 프로세스 시작 때 하던 일(강제종료 뒤 작업 다시 예약)은 첫 `WorkManager.getInstance` 때 한다.** 앱 시작과 복구 방송이 부른다. 강제종료 뒤에는 앱을 다시 열어야 하므로(PRD 6.3.10) 같다.
- **첫 잠금 해제 전 트리거와 `LOCKED_BOOT_COMPLETED`는 아직 로그만 남긴다.** 2-2b-2에서 고친다.
- **쌍 예약(API 31·32)의 예산:** ADR 0038 "받아들인 것"대로 두 알람이 모두 온 뒤에도 울림이 끝날 때까지 1을 센다. 더 세는 쪽이라 한도를 넘지 않는다. 고치려면 알람별 전달 기록(스키마, 트리거 extra)과 예산 셈(`keptCount`)을 바꿔야 해서, 판정을 바꾸지 않는다는 이 단계 범위 밖이다(결정 대기).
