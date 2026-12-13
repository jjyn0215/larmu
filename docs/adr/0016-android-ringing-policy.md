# 0016. Android 예약·울림·복구 정책

- 상태: 채택
- 날짜: 2026-10-15(M0), 2026-10-16(M2), 2026-12-02(실기기 수정)

## 맥락

Android는 버전마다 정확 알람 권한과 포그라운드 서비스(FGS) 규칙이 다르다. 권한이 없을 때 우회하면 정책 위반이고, 울린 척하면 사용자가 알람을 믿게 된다.

## 결정

- 정확 알람은 `USE_EXACT_ALARM`(API 33+)과 `SCHEDULE_EXACT_ALARM`(API 32 이하). 정확 권한이 없으면 어떤 모드에서도 FGS를 시작하지 않고 “제한” 알림으로 기록한다.
  무음 오디오 루프 같은 우회는 하지 않는다.
- FGS 타입: API 34+ 진동만은 `systemExempted`, 소리는 `systemExempted|mediaPlayback`. API 29~33은 `systemExempted`를 넘기지 않는다.
- 배터리 최적화 직접 면제 요청(`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`)은 쓰지 않는다(매니페스트 검사).
- 지연 복구: 최초 시각 +10분 안의 미처리 회차는 한 번 늦게 울리고, 그 뒤는 놓침(MISSED), +60분부터 만료(EXPIRED). 복구·부팅 수신기는 예약만 하고 실제 FGS는 알람 트리거에서 시작한다.
- 진동을 먼저 시작하고 오디오 포커스를 3초 재시도한다. 못 받아도 포커스 없이 재생한다(알람을 무음으로 두지 않음).
- 트리거 처리 중 엔진 예외면 한 번 울린다(fail-open). `startForegroundService` 뒤에는 반드시 `startForeground`를 부른다.
- 울림 화면이 앞에 있으면 울림 알림은 헤드업을 띄우지 않고, 전원 버튼으로 화면이 꺼지면 진동을 다시 건다.

## 결과

- 예약 성공과 실제 울림을 구분해 기록한다([0003](0003-module-boundaries.md)). 실제 소리·진동·OEM 동작은 실기기 단계에서 확인한다.

## 출처

- PRD 5.2·6.3, docs/spikes/m0-android-alarm-spike.md
- [worklog](../worklog.md) 「결정/한계」(FGS 타입, 지연 복구, 헤드업, 화면 꺼짐 진동), 「M2 Android 알람 엔진」
