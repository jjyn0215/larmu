# 0002. 기술 스택

- 상태: 대체됨(→ [0031](0031-native-apps-with-per-platform-logic.md))
- 날짜: 2026-10-12

## 맥락

알람 계산(회차, 시간대, 스누즈, 복구)을 서버와 단말이 따로 구현하면 어긋난다. 이전 구현은 같은 로직을 두 언어로 나눠 쓰다 실패했다.
개발과 운영은 한 사람이 하고, 울림은 로컬 예약이라 서버 한 대가 죽어도 알람은 울린다.

## 결정

- 공통 로직은 Kotlin Multiplatform(`shared`)으로 한 벌만 쓴다. 서버도 같은 도메인 코드를 쓴다.
- 앱 화면은 Compose Multiplatform(Android와 Desktop이 `shared/ui`를 함께 쓴다). 예약과 울림은 각 플랫폼 네이티브다
  (Android AlarmManager와 울림 FGS, 데스크톱 프로세스 안 타이머, iOS는 AlarmKit 예정).
- 로컬 원장은 SQLDelight.
- 서버는 Kotlin Ktor 단일 JVM과 Exposed, Flyway, PostgreSQL. 전달 워커도 같은 프로세스다(NOTIFY + `SKIP LOCKED`).
- 웹은 React, TypeScript, Vite. 시각 계산을 하지 않고 서버가 준 투영만 보인다.
- 인증은 Firebase Auth(Google 로그인만), 푸시는 FCM. 그 밖의 Firebase 기능은 쓰지 않는다.
- 운영은 VM 한 대(OCI Ampere A1 `oracle-test3`, 다른 서비스와 공용)의 Docker Compose와 Caddy다.

## 결과

- 서버 런타임에는 로컬 DB 드라이버, UI, 기기 SDK가 들어가지 않는다(검사는 [0003](0003-module-boundaries.md)).
- 단일 VM이라 고가용성은 없다(PRD 6.7). 배포 규칙은 [0009](0009-deployment-principles.md).

## 출처

- PRD 개정 2·3·5(2026-10-12), [worklog](../worklog.md) 머리말과 「구조」
- 첫 커밋 `6099b941`
