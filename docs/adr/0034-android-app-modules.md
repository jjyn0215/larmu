# 0034. 새 Android 앱의 빌드와 모듈 경계

- 상태: 채택, 일부 대체됨(→ [0038](0038-android-ringing.md): 울림 Activity는 `:feature:ringing`)
- 날짜: 2026-12-21(R0)
- 관련: [0031](0031-native-apps-with-per-platform-logic.md)(네이티브 앱, 플랫폼별 로직), [0003](0003-module-boundaries.md)(옛 앱·서버 경계, 동결 모듈에 계속 적용), [0016](0016-android-ringing-policy.md), [0027](0027-android-release-apk.md), [0033](0033-ui-contract-platform-outputs.md)

## 맥락

0031로 Android 앱을 빈 프로젝트에서 새로 쓴다. 계획(native-migration-plan 2.1, D1)은 저장소 최상위 `android/`의 독립 Gradle 빌드와 Now in Android를 1인 규모로 줄인 모듈 구성이다.
0003은 옛 `androidApp`·`shared/*`의 경계라 새 앱의 경계를 따로 정한다(계획 7.1: "`android/` 모듈 경계는 R0 때 새 ADR").

## 결정

- `android/`는 자체 `settings.gradle.kts`, wrapper, 버전 카탈로그(`android/gradle/libs.versions.toml`)를 가진 독립 빌드다. 루트 빌드의 프로젝트(`:shared*`, `:androidApp`)를 의존할 수 없고, 루트의 플래그(`enableAndroid` 등)를 받지 않는다.
  저장소 최상위에서 `android/gradlew -p android …`로 돌린다(CI 잡 `android-next`).
- 모듈과 의존 방향(위에서 아래로만):

  | 모듈 | 종류 | 의존할 수 있는 것 |
  |---|---|---|
  | `:app` | Android 앱: `Application`(Hilt 루트), 내비게이션 그래프, 매니페스트, 서명 | 모든 모듈 |
  | `:feature:*` | 화면 하나씩(경로, 화면, ViewModel). 다른 `:feature:*`는 의존하지 않고 화면 이동은 `:app`의 그래프가 잇는다 | `:core:*` |
  | `:core:alarm` | 예약, 수신기, 울림 FGS·Activity, DE 사본, 복구 | `:core:logic`, `:core:data` |
  | `:core:data` | Room, DataStore, Retrofit, 리포지토리, 옛 앱 데이터 가져오기 | `:core:logic` |
  | `:core:designsystem` | 테마, 토큰, 공용 컴포넌트, 모든 계약 문구(생성물, 0033) | 다른 모듈 없음 |
  | `:core:logic` | **순수 Kotlin/JVM**: 알람 로직과 `shared/fixtures` 러너 | kotlinx-datetime, kotlinx-serialization만. Android SDK 없음(JVM 모듈이라 빌드가 막는다) |

- 표준 스택(0031): Jetpack Compose, Navigation Compose(타입 안전 경로), ViewModel + `StateFlow`, Hilt(KSP), 문자열은 `R.string`. Room·Retrofit·DataStore·WorkManager는 쓰는 단계에서 카탈로그에 더한다.
- Hilt 규칙: `Application`과 Hilt 그래프는 Direct Boot 중(첫 잠금 해제 전)에도 만들어지므로 싱글턴 생성자에서 자격 증명 암호화 저장소(Room, 일반 DataStore)를 열지 않는다. DE 경로가 쓰는 의존은 device-protected 저장소만 쓴다.
- 정체성: release `applicationId app.larmu`와 옛 앱의 릴리스 키(0027, `-PlarmuKeystore`, 기본 `~/.larmu-secrets/keystore.properties`, 저장소 밖), debug는 `.debug` 접미사와 기본 debug 키.
  옛 앱과 나란히 설치할 때만 `-PlarmuNext=true`(`app.larmu.next`). versionCode는 0.3.0 = 100부터(D10). 옛 앱 위 업데이트에 지킬 컴포넌트 이름·채널·예약 식별은 `android/README.md` 목록대로 R5에서 구현한다.
- 버전은 단계 착수 때의 최신 안정판으로 고정하고 근거와 예외를 `android/README.md`의 버전 표에 적는다.

## 결과

- 새 앱이 옛 `shared/*`를 실수로 의존할 길이 없고, 옛 모듈을 지울 때 새 앱 빌드가 흔들리지 않는다. 대신 Gradle 빌드가 둘이라 CI 잡과 카탈로그가 따로다.
- `:core:logic`의 단위 테스트와 fixture 러너는 Robolectric 없이 JVM에서 돈다.
- 기능 모듈 사이 의존 금지와 `:core:designsystem`의 무의존은 지금은 리뷰로 지킨다(자동 검사 없음). 기능 모듈이 늘어 같은 설정이 반복되면 `build-logic` 컨벤션 플러그인으로 묶는다.

## 출처

- [native-migration-plan](../native-migration-plan.md) 2.1~2.3, 7.1, 8절 D1·D10, [Now in Android](https://github.com/android/nowinandroid), [Modularization](https://developer.android.com/topic/modularization)
- [worklog](../worklog.md) 「새 Android 앱 R0」, `android/README.md`
