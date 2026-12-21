# 0025. 데스크톱 클라이언트와 플랫폼 순서

- 상태: 대체됨(→ [0031](0031-native-apps-with-per-platform-logic.md) macOS·화면 공유, [0032](0032-desktop-electron.md) 리눅스·윈도우)
- 날짜: 2026-10-22(로드맵, PRD 개정 6), 2026-12-01(M10 U1~U16), 2026-12-09(넓은 화면 방향)

## 맥락

iOS는 Mac과 기기가 없어 준비가 오래 걸린다. 데스크톱은 같은 Kotlin 코드를 그대로 쓸 수 있다. 처음 만든 데스크톱 앱은 휴대폰 화면을 창에 그대로 띄운 모양이었다.

## 결정

- MVP 뒤 Desktop(M10)을 iOS(M9)보다 먼저 한다. iOS 화면은 SwiftUI, 로직은 KMP 공통.
- 데스크톱은 Compose Desktop, Linux x86_64부터다. Windows는 같은 모듈에 어댑터를 더하는 후속이고 macOS 화면 방식과 arm64는 범위 밖이다.
- 앱이 실행 중이고 PC가 깨어 있을 때만 최선 노력으로 울린다. 정시 SLI 밖이고 깨어나면 Android와 같은 지연 규칙(10분 안 한 번)을 따른다.
- 엔진, 계정, 동기화, 화면 모델, 화면은 Android와 같은 코드다(`shared/engine`, `shared/appcore`, `shared/ui`). 데스크톱 고유는 예약, 울림 창·소리·D-Bus 알림, PKCE loopback 인증과 Secret Service 저장, 상주·트레이·자동 시작이다.
  울리는 중 보고도 Android처럼 한다.
- 아키텍처는 다시 짜지 않고 화면 배치만 창 폭에 따라 둘로 나눈다(좁으면 휴대폰 배치, 넓으면 사이드바와 목록+상세). 디자인 언어는 웹 v4와 맞추고 웹 v4 뒤에 착수한다.
- 데스크톱 패키지 버전은 Android와 따로 세고, 한 번 낸 버전은 다시 쓰지 않는다.

## 결과

- Wayland에서는 울림 창이 앞으로 오지 않을 수 있어 소리와 알림이 1차 신호다. 실기 결과는 docs/m10-linux-verification.md에 LXC 결과와 나눠 적는다.

## 출처

- PRD 개정 6, docs/m10-linux-plan.md, docs/desktop-layout-plan.md, [worklog](../worklog.md) 「M10 Linux 데스크톱」
- 커밋 `db137b57`(m10-desktop), `48cdfa8f`(desktop-fixes), 사용자 결정 2026-12-09(배치 A안)
