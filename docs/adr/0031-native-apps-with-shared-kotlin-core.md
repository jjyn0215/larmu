# 0031. 네이티브 앱과 공유 Kotlin 코어

- 상태: 제안
- 날짜: 2026-12-21
- 대체 예정: [0002](0002-tech-stack.md)(채택 때 `대체됨(→ 0031)`). [0003](0003-module-boundaries.md)·[0006](0006-ui-contract.md)은 전환 단계에서, [0025](0025-desktop-client.md)는 리눅스·윈도우 재검토 결과에서 따로 대체한다.

## 맥락

앱 화면은 Compose Multiplatform으로 Android와 데스크톱이 `shared/ui`를 함께 썼다. 그 대가로 Android 표준에서 벗어난 대체물이 쌓였다:
Compose MP 리소스(script 한정자 없음, 앱별 언어 직접 적용, assets 읽기), 포트 27개, 직접 만든 화면 이동, 데스크톱 JVM에서 도는 UI 테스트.
사용자는 점유율이 높고 사례가 많은 표준 스택을 원하고 이전 비용은 감수한다고 했다(2026-12-21).

한편 알람 계산(회차, 시간대, 스누즈, 복구, reducer, epoch)은 서버와 단말이 한 벌로 써야 한다. 이전 Flutter 앱은 같은 로직을 Dart와 Kotlin 두 벌로 짜다 실패했다(ADR 0002 맥락, PRD 12절).
Google은 비즈니스 로직 공유에 한정해 KMP를 공식 지원하고 Google Docs(iOS 포함)에 쓴다.

## 결정

- 화면은 플랫폼 네이티브로 만든다. Android는 일반 네이티브 Kotlin 앱 + Jetpack Compose, iOS·macOS는 SwiftUI. 웹(React)과 서버(Ktor)는 그대로다.
  리눅스·윈도우 화면 방식은 별도 재검토로 정한다.
- 공통 로직은 계속 Kotlin Multiplatform으로 한 벌만 쓴다(`shared` domain·protocol, `storage`, `client`, 계정·동기화). 서버도 같은 도메인을 쓴다.
  iOS·macOS는 KMP가 만든 XCFramework를 Swift에서 쓴다. Swift 쪽 경계는 Kotlin의 얇은 퍼사드로 좁힌다. `EngineCore` 울림 상태기계를 iOS에서 쓸지는 AlarmKit 스파이크 뒤에 정한다.
- 판정은 `shared/fixtures`와 Kotlin `shared/conformance` 하나로 하고, iOS 대상은 macOS CI의 시뮬레이터에서 같은 러너를 돌린다.
- Android의 로컬 원장은 SQLDelight, 네트워크는 Ktor client를 유지한다(Room·Retrofit으로 바꾸지 않는다). 수동 DI를 유지하고 Hilt는 나중에 UI 계층만 검토한다.
- 알람 핵심(예약, Direct Boot, FGS, 부팅 복구, 원장 스키마)은 전환 중 바꾸지 않는다([0016](0016-android-ringing-policy.md)).
- 문구·토큰의 원본은 계속 `ui-contract/`다. 생성물을 플랫폼 표준 형식(Android `res`, Apple String Catalog, 웹)으로 바꾼다.
- `shared/ui`는 Android가 떼어 간 뒤 데스크톱 전용으로 동결하고, 리눅스·윈도우 재검토 결과에 따라 옮기거나 지운다.
- 단계와 순서는 [native-migration-plan](../native-migration-plan.md) 5절을 따른다(A0 appcore에서 Compose 분리 → A2 Android 떼어 내기, 병행 I0 KMP iOS 컴파일·fixture).

## 결과

- Android는 표준 리소스·테스트·라이브러리 좌표를 쓰게 되고 멀티플랫폼 우회가 사라진다. 대신 Android와 데스크톱 화면이 갈라져 각자 고친다.
- iOS·macOS는 Kotlin/Native 빌드와 Swift 경계를 감수한다. Swift export(Alpha)·SKIE의 버전 지연은 퍼사드로 영향을 줄인다.
- PRD 6.1 "공통 로직 1벌"과 NFR-012(KMP 동일성)는 유지되고, 4·6·10절의 "Compose Multiplatform 공유 UI"는 개정한다(개정 17).
- 되돌림 조건: I0에서 KMP iOS 컴파일·판정이 막히거나 Swift 경계가 감당하기 어려우면 KMP 범위를 순수 도메인으로 줄이거나 Swift 재작성을 다시 검토한다(새 ADR).

## 출처

- 사용자 결정 2026-12-21(TASKS.md「스택 변경」), [native-migration-plan](../native-migration-plan.md)
- PRD 개정 16의 6.1·12절, [0002](0002-tech-stack.md)
- [Android support for KMP (2024-05)](https://android-developers.googleblog.com/2024/05/android-support-for-kotlin-multiplatform-to-share-business-logic-across-mobile-web-server-desktop.html)
