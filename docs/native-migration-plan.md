# 네이티브 전환 계획 (native-migration-plan)

2026-12-21. 사용자 결정: Compose Multiplatform으로 화면을 공유하던 방식을 그만둔다.

- Android: 일반적인 네이티브 Kotlin 앱 + Jetpack Compose
- iOS·macOS: Swift 네이티브(SwiftUI)
- 리눅스·윈도우: 따로 재검토 중(`docs/desktop-platform-review.md`, 브랜치 `desktop-review`). 이 문서는 그 결정에 걸리는 인터페이스만 적는다.
- 웹(React)과 서버(Ktor)는 그대로 둔다.
- 바라는 것: 점유율이 높고 사례가 많은 표준 스택. 이전 비용은 감수한다.

이 문서는 계획이다. 코드는 바꾸지 않았고 빌드도 돌리지 않았다. 표기: **[사실]**은 저장소나 출처로 확인한 것, **[추정]**은 확인하지 않은 판단이다.
결정이 필요한 것은 7절에 모았고, ADR 초안은 [0031](adr/0031-native-apps-with-shared-kotlin-core.md)(상태 "제안")이다.

---

## 0. 요약

1. Android는 이미 Jetpack Compose 위에서 돈다. Compose Multiplatform의 Android 판은 Jetpack Compose 산출물로 이어지기 때문이다. 그래서 Android 전환은 "다시 짜기"가 아니라
   **`shared/ui`를 Android 앱으로 옮기고, 멀티플랫폼 때문에 쓴 대체물(Compose MP 리소스, JetBrains lifecycle, 데스크톱 JVM UI 테스트)을 Android 표준으로 바꾸는 일**이다.
2. 알람 계산 로직은 **KMP로 한 벌 유지(안 a)**를 권장한다. 서버·Android·데스크톱이 지금 같은 코드를 쓰고, iOS·macOS Swift는 KMP 프레임워크로 받는다.
   Google이 "비즈니스 로직은 KMP, 화면은 각 플랫폼 네이티브"를 공식 지원하는 방식이라 사용자가 바라는 표준에도 맞는다. Swift 재작성(안 b)은 이전 Flutter 앱이 실패한 "두 벌" 구조로 돌아간다.
3. 순서: `appcore`에서 Compose 의존 끊기 → Android가 `shared/ui`를 떼어 감 → `shared/ui`는 데스크톱 전용으로 동결 → (병행) KMP의 iOS 컴파일과 fixture 판정을 macOS CI에서 먼저 확인 → iOS 스파이크.
4. 알람 핵심(예약, Direct Boot, FGS, 부팅 복구, SQLDelight 원장)은 어느 단계에서도 건드리지 않는다.

---

## 1. 지금 상태 진단

### 1.1 모듈과 규모 [사실]

줄 수는 2026-12-21 master의 `.kt`(storage는 `.sq`·`.sqm` 포함), 테스트 제외.

| 모듈 | 대상 | 본문 | 하는 일 | 누가 씀 |
|---|---|---|---|---|
| `shared`(domain·protocol) | jvm, android, (ios 선언만) | 4,138 | 회차·시간대·reducer·epoch·프로토콜·`ApiStatus` | 서버, Android, 데스크톱 |
| `shared/fixtures` + `conformance` | 테스트 전용 | JSON 19개, 러너 1,059 | 플랫폼 공통 판정 | `:shared` commonTest, `:server` test |
| `shared/storage` | jvm, android, (ios 선언만) | 3,217 | SQLDelight 원장(마이그레이션 14개) | Android, 데스크톱 |
| `shared/client` | jvm, android, (ios 선언만) | 1,092 | Ktor 클라이언트 | Android, 데스크톱 |
| `shared/engine` | jvm, android | 3,537 | `EngineCore`, 계정·동기화·메시지 처리 | Android, 데스크톱 |
| `shared/appcore` | jvm, android | 1,074 | 엔진·서버 → 화면 포트 구현 | Android, 데스크톱 |
| `shared/ui` | android, desktop(jvm) | 16,935 (+androidMain 471, desktopMain 219) | 화면 20개·상태·토큰·문구·내비게이션 | Android, 데스크톱 |
| `shared/ui` desktopTest | desktop JVM | 13,252 | 화면 동작·스크린샷 테스트 | — |
| `androidApp` main | android | 4,329 | 예약·울림·DE·FGS·수신기·인증·FCM·포트 구현 | — |
| `desktopApp` main | jvm | 5,117 | 데스크톱 포트·예약·울림 창·D-Bus·트레이·패키징 | — |

iOS 대상은 `shared`·`storage`·`client`·`conformance`에 `-PenableIos=true`일 때만 붙고, CI는 모두 `-PenableIos=false`로 돈다(`.github/workflows/ci.yaml`).
**한 번도 iOS로 컴파일된 적이 없다.** `engine`·`appcore`는 iOS 대상이 아예 없고, `engine`의 `RingReporter`는 JVM 전용 `synchronized`를 commonMain에서 쓴다(대상이 JVM 계열뿐이라 지금은 컴파일된다).

### 1.2 `shared/ui`·`shared/appcore`가 Android에서 실제로 도는 방식 [사실]

- `MainActivity`(`androidApp/src/main/kotlin/app/larmu/MainActivity.kt`)가 `setContent { … LarmuApp(ports, …) }`로 공용 셸을 띄운다. 플랫폼 기능은 `AndroidPlatformPorts`가 포트 27개(`AlarmsPort`, `GroupsPort`, `PermissionPort`, `BackPort`, `GlassCapability` …)로 넘긴다.
- 화면 ViewModel은 JetBrains `lifecycle-viewmodel-compose`(2.9.6)이고, 항목별 `ViewModelStore`·`SavedStateRegistry`·`Lifecycle`은 직접 만든 `NavEntryOwner`가 준다.
- Compose MP의 Android 판은 Jetpack Compose(androidx) 산출물로 이어진다
  ([Compose Multiplatform and Jetpack Compose](https://kotlinlang.org/docs/multiplatform/compose-multiplatform-and-jetpack-compose.html)). 즉 **화면 코드는 이미 Jetpack Compose API로 쓰여 있다.** 다른 것은 아래 대체물이다.
- `appcore`는 `shared/ui`의 포트 인터페이스(`app.larmu.ui.platform.*`)를 엔진·서버로 구현한다. 포트와 모델은 대부분 Compose와 무관하지만(Compose를 import하는 포트 파일은 `GlassCapability` 등 두세 개) 위치가 `shared/ui`라서
  `appcore → ui` 의존이 생겼다. 이 때문에 **iOS가 appcore를 쓰려면 Compose까지 끌려온다.**
- 울림 화면 `AlarmActivity`는 별도 Activity지만 화면 본문 `RingScreen`은 `shared/ui`에 있다.

### 1.3 멀티플랫폼 때문에 생긴 제약 [사실, 출처는 저장소 문서]

| 제약 | 지금 하는 일 | 근거 |
|---|---|---|
| 포트 27개 | Activity 결과 API(파일 저장, 소리 고르기, 알림 권한)를 `suspendCancellableCoroutine`과 포트로 감싸 commonMain에 넘김 | `MainActivity.kt`, `shared/ui/.../platform/Ports.kt` |
| 문자열이 Compose MP 리소스 | `ui-contract` 생성기가 Compose MP `values*/strings.xml`과 `LarmuText`·`LarmuStringArgs`를 만들고 화면은 `UiText.Resource(StringResource)`를 씀 | `ui-contract/README.md` 8행, `shared/ui/.../text/UiText.kt` |
| Compose MP 리소스에 script 한정자 없음 | 중국어를 `values-zh-rCN`·`-rTW` 등 지역으로 흉내, `zh`·`zh-US`는 en으로, 두 중국어를 반드시 함께 공개 | `ui-contract/README.md` 7항, worklog「다국어」 |
| Compose MP 리소스는 Java 로캘을 따름 | 앱별 언어를 `AppLanguage.wrap`·`ProvideAppLanguage`로 직접 적용, API 29~32 직접 처리 | m4-m5-plan R10, `MainActivity.attachBaseContext` |
| 리소스가 assets에서 읽힘 | APK의 Java 리소스 사본 제거, Direct Boot에서 읽히는지 별도 테스트(`ComposeResourcesDirectBootTest`) | worklog「Java 리소스 사본 제거」 |
| 직접 만든 화면 이동 | `Navigator`·`LarmuNavHost`·`NavEntryOwner`·`BackGesture`. 시안의 예측형 뒤로(가장자리 쪽 X±20, 모서리 36, 진행률)를 그리려고 직접 구현 | worklog A1「내비게이션은 직접 구현」, m4-m5-plan O13 |
| 예측형 뒤로·edge-to-edge·블러 | androidMain 포트(`BackPort`, `AndroidWindow`, `AndroidGlassCapability`) | `shared/ui/src/androidMain` |
| UI 테스트가 데스크톱 JVM에서 돎 | `:shared:ui:desktopTest`(Skia, Noto Sans JP 고정, CI 3샤드). Android 렌더링과 다를 수 있어 Robolectric 일부와 실기기로 보충 | AGENTS.md, worklog P5·A6 |
| Material 미사용 | `shared/ui`는 material3를 쓰지 않고 리플만 씀(직접 만든 컴포넌트) | `shared/ui/build.gradle.kts`, desktop-layout-plan 0절 |
| 경계 검사 | `checkUiBoundary`·`checkAppcoreBoundary`·`checkEngineBoundary`·`checkDesktopBoundary`로 `android.*` 누출을 막음 | 각 build.gradle.kts |
| 빌드 플래그 | `enableAndroid`·`enableDesktop`·`enableIos` 조합으로 모듈 포함이 바뀜 | `settings.gradle.kts` |

이 중 **멀티플랫폼을 그만두면 없어지는 것**: 문자열 리소스 우회 셋(한정자, 로캘, assets), 포트 중 UI 쪽(Activity 결과·뒤로·창·블러), 데스크톱 JVM UI 테스트, `checkUiBoundary`, `enableDesktop` 분기.
**그대로 남는 것**: 엔진·계정·동기화의 포트(`engine/Ports.kt`, `SessionStore`, `OutboxStore`). 이것은 멀티플랫폼 때문이 아니라 알람 핵심을 OS 구현과 떼어 시험하려고 둔 것이고 iOS에도 필요하다.

---

## 2. Android 목표 구조

원칙: **알람 핵심(예약, DE, FGS, 부팅 복구, 원장)은 건드리지 않는다.** `androidApp/src/main/kotlin/app/larmu/engine`·`net`의 수신기·서비스·워커와 `shared/storage` 스키마는 파일 이동도 하지 않는다.

| 항목 | 권장 | 근거 |
|---|---|---|
| 모듈 | `:androidApp` 하나에 화면을 옮긴다(패키지 `app.larmu.ui.*` 그대로). 기능별 모듈은 나중에 빌드 시간이 문제될 때 | 화면 20개, 1인 개발. 공식 가이드도 모듈화를 규모에 따라 고르라고 한다([Guide to Android app modularization](https://developer.android.com/topic/modularization)). 패키지를 유지하면 diff가 이동만 남는다 |
| UI | Jetpack Compose(androidx, Compose BOM). Material3는 들이지 않고 지금의 직접 만든 컴포넌트 유지 | 이미 Compose API. 디자인(시안 A, B2 검토 중)이 Material과 다르다 |
| ViewModel | androidx `lifecycle-viewmodel-compose`로 좌표만 바꾼다 | JetBrains 판이 Android에서 androidx로 이어지므로 동작 같음 [추정, A2에서 확인] |
| 화면 이동 | A2에서는 지금 `LarmuNavHost`를 그대로 옮기고, Navigation 3 교체는 별도 단계(A5)에서 예측형 뒤로 모양이 같거나 나을 때만 | Navigation 3는 2025-11 1.0 안정판([Jetpack Navigation 3 is stable](https://android-developers.googleblog.com/2025/11/jetpack-navigation-3-is-stable.html)). 직접 구현은 실기기 버그를 여러 번 고친 상태(worklog 2026-11-29 등)라 옮기면서 바꾸지 않는다 |
| DI | 지금처럼 수동(`AppGraph`, `AndroidNetwork.get`). Hilt는 지금 들이지 않는다(7절 D4) | Hilt는 표준(Now in Android가 씀, [nowinandroid](https://github.com/android/nowinandroid))이지만 이득은 테스트 바인딩 정도이고, 수신기·서비스·DE 쪽에 넣으면 알람 핵심을 건드린다 |
| 로컬 DB | **SQLDelight 유지**. Room으로 바꾸지 않는다 | 원장·CAS·마이그레이션 14개·DE 경로가 실기기 검증됨(ADR 0016, P11). 안 (a)면 iOS도 같은 스키마를 쓴다. Room도 KMP를 지원하지만([Room KMP](https://developer.android.com/kotlin/multiplatform/room)) 바꿀 이득이 이전 위험보다 작다 |
| 네트워크 | **Ktor client(`shared/client`, Android 엔진 OkHttp) 유지**. Retrofit으로 바꾸지 않는다 | `ApiStatus` 판정 하나를 서버·웹 골든과 공유(ADR 0003). 안 (a)면 iOS도 같은 클라이언트. Retrofit은 Android 전용이라 두 벌이 된다 |
| 문자열 | `ui-contract` 생성기가 **Android 표준 `res/values*/strings.xml`**(+`plurals`)을 `androidApp`에 만든다. 화면은 `stringResource(R.string.x)`, 상태는 `UiText.Resource(@StringRes Int)` | script 한정자(`values-b+zh+Hans`)와 앱별 언어(`LocaleManager`·`locales_config`)를 표준대로 쓴다. 원본은 계속 `strings.json` 하나(ADR 0006 원칙 유지). 엔진 문자열 27개는 이미 Android 리소스 |
| 토큰·테마 | `tokens.json` → `LarmuTokens.kt` 생성은 그대로, 출력 위치만 `androidApp`. `LarmuTheme`·`SkyTokens` 유지. Pretendard는 `res/font` | 생성기 규칙·검사(`check-tokens.mjs`)는 바뀌지 않는다 |
| UI 테스트 | desktopTest의 동작 테스트를 **Robolectric + androidx compose ui-test**(`:androidApp:testDebugUnitTest`)로 옮긴다. 스크린샷 시트는 Roborazzi 등으로 따로(7절 D5) | Android 렌더링으로 시험. CI의 shared UI 3샤드가 Android 단위 테스트 잡으로 바뀐다 |
| 경계 검사 | `checkReleaseApkBoundary`(conformance·데스크톱 코드가 APK에 없음)는 유지. `checkUiBoundary`의 Android 부분은 없앤다 | — |
| appcore | 포트 인터페이스·모델을 `shared/ui`에서 `appcore`로 옮겨 **Compose 없는 앱 계층**으로 만든다. Android ViewModel은 이 포트를 리포지토리처럼 쓴다 | 공식 아키텍처 가이드의 데이터 계층(리포지토리)에 해당([Guide to app architecture](https://developer.android.com/topic/architecture)). iOS도 같은 계층을 쓸 수 있다 |

**바꾸지 않는 것과 이유**: SQLDelight, Ktor client, 수동 DI, 직접 만든 내비게이션(A2까지), 직접 만든 컴포넌트, 토큰 생성기, `engine`·`appcore` 로직. 모두 이미 Android 표준 범위 안이거나 iOS와의 공유에 필요하다.
**바꾸는 것**: Compose MP 플러그인·리소스 → AndroidX Compose·Android 리소스, JetBrains lifecycle → androidx, 데스크톱 UI 테스트 → Robolectric, `shared/ui` 의존 제거.

---

## 3. 공유 로직을 어떻게 할지 (핵심 결정)

### 3.1 기준

1. **교훈**: 이전 Flutter 앱은 같은 알람 계산을 Dart와 Kotlin으로 두 벌 짜서 어긋났다(PRD 6.1 표 "클라이언트 이전 안", 12절 "Flutter+네이티브/알림 예약 이중화 폐기", ADR 0002 맥락).
2. **서버 공유**: 서버는 Kotlin이고 `shared` 도메인을 그대로 쓴다. 이것은 어느 안에서도 바뀌지 않는다.
3. **conformance**: `shared/fixtures`(19개)는 플랫폼 공통 입력이고 `shared/conformance`는 Kotlin 러너다(commonTest와 서버 테스트).
4. **사례와 표준성**, **1인 개발의 유지 비용**, **iOS 빌드 환경**(Mac·기기 없음).

### 3.2 세 안

**(a) KMP 유지, Swift가 KMP 프레임워크로 사용**

- 범위: `shared`(domain·protocol) + `storage` + `client` + 계정·동기화(`engine/net`·`sync`)를 iOS·macOS 대상으로 컴파일해 XCFramework 하나(`LarmuCore`)로 낸다.
  `EngineCore`의 울림 상태기계는 AlarmKit이 시스템 UI로 울리므로 그대로 맞지 않을 수 있다 → iOS 스파이크 뒤에 포함 여부를 정한다.
- 사례 [사실]: Google은 2024-05 "비즈니스 로직 공유"에 한정해 KMP를 공식 지원한다고 밝혔고 첫 사례로 Google Docs(Android·iOS·웹)를 들었다
  ([Android Developers Blog 2024-05](https://android-developers.googleblog.com/2024/05/android-support-for-kotlin-multiplatform-to-share-business-logic-across-mobile-web-server-desktop.html)).
  2025-05 글은 iOS Google Docs에서 KMP가 운영 중이라고 적었다([Android Developers Blog 2025-05](https://android-developers.googleblog.com/2025/05/android-kotlin-multiplatform-google-io-kotlinconf-2025.html)).
  JetBrains 사례 목록에도 "로직은 KMP, 화면은 네이티브"인 회사가 많다(Chalk, Fastwork, Baidu 등, [KMP case studies](https://kotlinlang.org/docs/multiplatform/case-studies.html)).
- 위험 [사실]:
  - Swift와의 경계는 지금 Objective-C 헤더다. Swift export는 Kotlin 2.4 계열에서 Alpha다([Swift export](https://kotlinlang.org/docs/native-swift-export.html)).
    suspend 함수는 Swift `async`로 부를 수 있지만([Objective-C interop](https://kotlinlang.org/docs/native-objc-interop.html)) `Flow`·sealed 계층은 어색하다.
  - 이를 메우는 SKIE(Touchlab)는 Kotlin 새 버전 지원이 늦다. 2026-09 기준 2.4.20 지원 PR이 대기 중이었다([SKIE](https://skie.touchlab.co), [kotlinlang Slack](https://slack-chats.kotlinlang.org/t/34424949/any-word-on-when-skie-will-add-support-for-kotlin-2-4-20-off)).
  - JetBrains는 2026-10 KMP 플러그인의 Swift 편집 지원을 접었다(Kotlin/Native 기능은 유지, [JetBrains 블로그](https://blog.jetbrains.com/kotlin/2026/10/discontinuing-swift-language-ide-support-in-the-kotlin-multiplatform-plugin/)). Swift 코드는 Xcode에서 짜면 되므로 영향은 작다 [추정].
  - Kotlin/Native 빌드 시간, 프레임워크 크기, 크래시 스택 해석 [추정: 규모상 감당 가능].
- 대응: SKIE에 기대지 않는다. Kotlin 쪽 `iosMain`에 **Swift가 쓰기 쉬운 얇은 퍼사드**(단순 값 타입, suspend 함수, 콜백 구독 하나)를 두고 Swift 쪽에서 `AsyncStream`으로 감싼다. Swift export가 안정되면 옮긴다.
- 교훈과의 관계: 계산은 한 벌. **conformance는 같은 Kotlin 러너를 iOS 시뮬레이터에서 돌리면 된다**(`iosSimulatorArm64Test`, macOS CI). 새 판정기를 만들 필요가 없다.

**(b) Swift로 다시 작성, fixtures conformance로 동등성 보장**

- 범위: domain 4.1천 줄 + storage 3.2천 줄 + client 1.1천 줄 + 계정·동기화(engine 일부)를 Swift로. 줄 수로 약 1만 줄 안팎 [사실: 위 표 합산, 엔진 포함 여부에 따라 다름].
- 장점: Swift 생태계만으로 끝나 iOS 개발자에게 가장 "보통"이다. Kotlin/Native 빌드와 프레임워크 경계가 없다.
- 위험:
  - **교훈을 정면으로 거스른다.** 서버·Android는 Kotlin, iOS·macOS는 Swift로 같은 계산이 두 벌이 된다. 도메인을 고칠 때마다 두 번 고치고 두 번 리뷰한다.
  - fixtures는 19개 범주의 입력이고 모든 경로를 덮지 못한다. 지금은 "같은 코드"가 보장하는 것을 "같은 시험 통과"로 대신하게 된다.
  - Swift 판정 러너를 새로 만들어야 한다(지금 러너는 Kotlin 1,059줄). 러너 자체가 두 벌이 된다.
  - 시간대: Swift `Foundation.TimeZone`과 kotlinx-datetime의 해석 차이를 fixture로 다 잡아야 한다(PRD 6.3 tzdb 진단). [추정: 대부분 같지만 경계 사례가 생긴다]
- 사례: "공통 로직을 각 플랫폼 언어로 따로 짜는" 방식은 가장 흔하지만, 이 저장소에서는 이미 실패한 방식이다.

**(c) 그 밖의 방식**

| 안 | 내용 | 판단 |
|---|---|---|
| c1. 순수 도메인만 KMP | `shared`(domain·protocol)만 프레임워크로, 원장·네트워크·동기화는 Swift(GRDB 또는 SwiftData, URLSession) | 경계가 가장 단순(순수 함수). 다만 원장·outbox·동기화 규칙(멱등, revision, epoch 적용 순서)이 두 벌이 된다. (a)의 1단계로는 좋다 |
| c2. 서버가 계산하고 앱은 받기만 | 웹처럼 서버 투영만 씀 | 오프라인에서 다음 회차를 계속 계산해야 한다는 NFR-001과 충돌. 기각 |
| c3. Rust·C++ 공통 코어 | 새 언어로 다시 짜서 모든 플랫폼에 FFI | 서버 Kotlin과 또 두 벌, 1인 개발에 과함. 기각 |
| c4. Compose Multiplatform iOS | 화면까지 공유 | 사용자 결정(SwiftUI)과 다름. 범위 밖 |

### 3.3 권장안

**(a)를 단계적으로**: 먼저 c1 범위(domain·protocol)를 iOS로 컴파일하고 fixtures를 iOS 시뮬레이터에서 통과시킨다(5절 I0). 이어서 storage·client·계정 동기화까지 넓히고, `EngineCore`는 AlarmKit 스파이크(I1) 결과로 정한다.

이유:
1. 교훈(두 벌 금지)과 서버 공유를 그대로 지킨다. PRD 6.1의 "공통 로직 1벌"과 NFR-012를 바꾸지 않아도 된다.
2. conformance를 새로 만들지 않고 같은 러너를 iOS에서 돌린다.
3. "비즈니스 로직은 KMP, 화면은 네이티브"는 Google이 공식 지원하는 방식이고 Google Docs 같은 큰 사례가 있다. 사용자가 바라는 "표준"에 맞는다.
4. 위험(Swift 경계)은 퍼사드로 범위를 좁히고, **I0에서 Mac 없이 CI로 먼저 확인**할 수 있다. I0이 실패하거나 경계가 감당 못 할 만큼 거칠면 c1로 줄이거나 (b)를 다시 본다(되돌림 조건).

---

## 4. iOS·macOS 구조

### 4.1 앱 구조 (제안)

| 항목 | 제안 | 비고 |
|---|---|---|
| 프로젝트 | 저장소 최상위 `apple/`에 Xcode 프로젝트 하나, iOS·macOS 두 대상(SwiftUI 공유 코드 + 플랫폼별 파일). 의존은 SPM | macOS는 같은 SwiftUI 코드를 대부분 쓴다 |
| 공통 로직 | Gradle `:shared:apple`(새 모듈, iosArm64·iosSimulatorArm64·macosArm64)이 `LarmuCore.xcframework`를 만들고 Xcode가 로컬 바이너리로 참조 | 퍼사드는 `iosMain`/`appleMain`에만 |
| 화면 | SwiftUI, `@Observable` 화면 모델, `NavigationStack`, Swift Concurrency | iOS 26+(PRD FR-023) |
| 알람(iOS) | AlarmKit(iOS·iPadOS 26+). 계획·회차 ID는 `LarmuCore`, 예약·해제·스누즈는 Swift 어댑터, 시스템 행동은 AppIntent → 원장·outbox | AlarmKit 문서상 대상은 iOS 26, iPadOS 26, Mac Catalyst 26([AlarmKit](https://developer.apple.com/documentation/alarmkit), [WWDC25 230](https://developer.apple.com/videos/play/wwdc2025/230/)) |
| 알람(macOS) | 네이티브 macOS에는 AlarmKit이 없다 [사실, 위 문서 기준]. 데스크톱 원칙(ADR 0025)대로 실행 중·깨어 있을 때 최선 노력: 앱 안 타이머 + UserNotifications + 소리 | Mac Catalyst로 AlarmKit을 쓰는 안은 착수 때 검토(7절 D9) |
| 인증 | Firebase Auth iOS SDK + Google Sign-In(PRD: Google 로그인만). 세션 토큰은 Keychain | 서버 인증 흐름은 그대로 |
| 동기화 | 앞에 있을 때 REST 재조회 + SSE, 백그라운드 연결 없음(PRD 6.2). 푸시는 FCM → APNs, silent push 미수신을 동기화 성공으로 세지 않음(PRD 6.4) | 서버 변경 없음 [추정: APNs 키 등록만] |
| 문구 | `ui-contract` 생성기에 **String Catalog(`.xcstrings`) 출력**을 더한다. 원본은 `strings.json` 하나 | `{이름}` 자리표시자 → `%@` 순서 규칙은 생성기가 정함 |
| 토큰 | `tokens.json` → Swift 상수 파일 생성 | |

### 4.2 빌드와 기기 제약

- **Mac·iPhone이 없다**(PRD 6.5). [사실] 공개 저장소는 GitHub 표준 호스트 러너가 무료이고 macOS 26·Xcode 26 이미지가 2026-02부터 정식이다
  ([GitHub-hosted runners](https://docs.github.com/en/actions/reference/runners/github-hosted-runners), [macOS 26 GA](https://github.blog/changelog/2026-02-26-macos-26-is-now-generally-available-for-github-hosted-runners/)).
  → 컴파일, 시뮬레이터 단위·UI 테스트, fixtures 판정은 CI로 된다.
- 서명·TestFlight 업로드는 Apple 개발자 계정(US$99/년, PRD 5.4)과 인증서·프로비저닝을 GitHub 비밀로 넣어야 한다. 공개 저장소라 비밀 취급과 push 도구 규칙(ADR 0007)을 함께 본다.
- **알람 신뢰성은 시뮬레이터로 승인하지 않는다**(PRD 9.1). iOS 26+ iPhone 1대 또는 TestFlight 실사용 참여자가 필요하다. AlarmKit도 iOS 26.2에서 울리지 않는다는 보고가 있었다([Apple 포럼](https://developer.apple.com/forums/thread/809398)) → 스파이크에서 OS 버전별로 본다.
- macOS 앱의 Developer ID 서명·공증도 같은 계정이다.

### 4.3 착수 시점 (제안)

- **I0(KMP iOS 컴파일·fixture)**: 계정·기기 없이 CI로 된다. 이 계획 채택 직후, Android A 단계와 병행. 안 (a)를 확인하는 단계라 일찍 할수록 좋다.
- **I1(AlarmKit 스파이크)**: Apple 계정 + iPhone 또는 TestFlight 참여자를 확보한 뒤. Android A2가 끝난 뒤를 권장(동시에 두 화면 체계를 벌이지 않음).
- macOS는 iOS I3 뒤. 리눅스·윈도우 재검토 결과와 무관하게 Swift다(사용자 결정).

---

## 5. 이전 단계

모든 단계는 따로 병합한다. 사용자 화면은 단계마다 같거나 나아야 한다. "규모"는 S(1~2일)·M(3~5일)·L(1~2주)·XL(2주+) [추정].
검증은 AGENTS.md CI 흐름(커밋 → `tools/push-branch.sh` → `tools/ci-status.sh`), 실기기는 S24+(A17)·A40(A11)·IMUZ K11(A15)·J2 Pro(A11, GMS 없음)와 redroid.

| 단계 | 내용 | 사용자 화면 | 규모 | 검증 | 되돌리기 |
|---|---|---|---|---|---|
| **N0** | 이 계획·ADR 0031 채택, PRD 개정 17, AGENTS.md 문구 | 변화 없음 | S | 문서 리뷰 | 문서 revert |
| **A0** | 포트 인터페이스·모델(`app.larmu.ui.platform.*` 중 Compose 없는 것)을 `appcore`로 옮김. `appcore → ui`를 `ui → appcore`로 뒤집음. Compose를 쓰는 포트(`GlassCapability`, `BackPort` 등)는 `ui`에 남김. 패키지 이름은 유지하거나 별칭 | 변화 없음 | M | CI 전체(Android 단위, shared UI 3샤드, 데스크톱, e2e), `checkAppcoreBoundary`에 Compose 금지 추가 | revert 한 번(이동만) |
| **A1** | `shared/ui` UI 테스트를 Android 호스트(Robolectric)에서도 돌게 함. 갈라지기 전에 같은 테스트가 Android 렌더링에서 통과하는지 확인 | 변화 없음 | M~L | CI에 새 잡, 실패 테스트 목록을 데스크톱과 대조 | 잡 제거. **[추정] Compose MP `uiTest`의 Android 호스트 실행이 막히면 A2에서 테스트를 직접 옮긴다** |
| **A2** | **Android 떼어 내기.** `shared/ui` commonMain·androidMain을 `androidApp`으로 복사(패키지 유지), Compose MP 플러그인·리소스 → AndroidX Compose BOM·Android 리소스, JetBrains lifecycle → androidx, 생성기에 Android `res` 출력 추가, 테스트를 `androidApp/src/test`로. `androidApp`이 `:shared:ui` 의존 제거 | 같음(픽셀 차이는 글꼴 렌더링 정도) | XL | CI(Android 단위·assembleDebug·계측 APK·APK 경계·언어 검사), redroid 화면 순회, 실기기 4대: 로그인, 편집·저장, 실제 울림(소리·진동), 잠금 화면 울림, 언어 전환(ko·en·ja), 재부팅 뒤 DE 울림, 예측형 뒤로 | 병합 커밋 revert(이전 경로가 아직 살아 있음: `shared/ui`는 그대로) |
| **A3** | 정리: `shared/ui`의 android 대상 제거, `checkUiBoundary` Android 부분·`ComposeResourcesDirectBootTest` 제거, AGENTS.md·CI 잡 이름 갱신, `shared/ui`를 데스크톱 전용으로 표시 | 같음 | S | CI | revert |
| **A4** | Android만의 개선: 중국어 script 한정자(`b+zh+Hans`·`b+zh+Hant`)로 단순화, 앱별 언어를 `LocaleManager`·AppCompat 표준으로 | 나아짐(언어) | M | Robolectric 언어 표, 실기기 API 29·33+ 언어 전환 | revert |
| **A5**(선택) | Navigation 3 교체 검토. 예측형 뒤로·공유 요소·탭 전환이 같거나 나을 때만 병합 | 같거나 나아짐 | L | `NavHostUiTest`·`ShellUiTest` 대응 시험, 실기기 제스처 | 브랜치 폐기 |
| **A6**(선택) | Hilt 도입 검토(UI 계층만, 알람 핵심 제외) | 같음 | M | CI | revert |
| **I0** | `shared`·`storage`·`client`(+`conformance`)의 iosSimulatorArm64·iosArm64·macosArm64 컴파일, `iosSimulatorArm64Test`로 fixtures 판정, macOS CI 잡 추가. JVM 전용 코드(`synchronized` 등)를 공통 코드로 | 없음 | M | macOS 러너 CI 초록, 판정 결과가 JVM과 같음 | 잡 제거, 대상 플래그 끔 |
| **I1** | Apple 계정, AlarmKit 스파이크 1~2주(PRD 6.5 항목) | 없음 | L | 실기기 또는 TestFlight 측정표 | 기록만 남김 |
| **I2** | `:shared:apple` 퍼사드 + `apple/` SwiftUI 뼈대, 로그인, 알람 목록 읽기 | iOS 내부 시험판 | L | macOS CI 빌드·시뮬레이터 테스트 | 폴더 삭제 |
| **I3** | 예약·울림(AlarmKit)·outbox·동기화·그룹 | iOS 베타 | XL | 시뮬레이터 + TestFlight 실기기 매트릭스(PRD 9.1 iOS) | TestFlight 배포 중단 |
| **M1** | macOS 대상(최선 노력 울림) | macOS 베타 | L | macOS CI, 서명·공증 | 배포 중단 |

### 5.1 데스크톱(Compose Desktop)과 `shared/ui`

리눅스·윈도우 재검토가 끝날 때까지:

1. **A0~A1**: `shared/ui`는 지금처럼 Android·데스크톱 공용. 데스크톱 화면 변화 없음.
2. **A2부터 동결**: `shared/ui`는 데스크톱 전용 사본이 된다. Android에서 고친 화면을 데스크톱에 옮겨 적지 않는다. 버그·보안 수정과 서버 API 변화 대응만 한다.
   데스크톱 넓은 배치(W0, desktop-layout-plan)는 재검토 결과까지 멈춘 채로 둔다.
3. **재검토 결과에 따라**:
   - 데스크톱을 Compose Desktop으로 유지 → `shared/ui`를 `desktopApp` 쪽으로 옮기거나 이름을 바꿔 데스크톱 전용 모듈로 확정(ADR로). 넓은 배치를 그 위에서 재개.
   - 웹 기반 데스크톱 등 다른 방식 → `shared/ui`·`desktopApp`과 `appcore`·`engine`의 jvm 데스크톱 쪽 사용처를 지운다. 리눅스 apt·rpm 저장소(ADR 0026)는 새 방식에 맞춰 다시 정한다.

복제(Android와 데스크톱이 각자 화면을 갖는 것)는 A2에서 의도적으로 받아들인다. 같은 화면을 두 플랫폼이 함께 쓰는 것이 이번 결정으로 그만두는 바로 그것이기 때문이다.

### 5.2 리눅스·윈도우 재검토에 걸리는 인터페이스

데스크톱 재검토(`desktop-platform-review`)가 어느 쪽으로 가든 이 계획이 지키는 것:

| 인터페이스 | 이 계획에서의 상태 |
|---|---|
| 서버 API·SSE·QR 로그인(FR-032)·기기 유형 `DESKTOP` | 바뀌지 않음 |
| `shared` domain·storage·client·`engine`·`appcore`의 JVM 대상 | 유지(서버·데스크톱 JVM용). A0 뒤 `appcore`는 Compose 없음 → Compose가 아닌 JVM UI도 쓸 수 있다 |
| `shared/ui` | A2부터 데스크톱 전용·동결. 지울지 옮길지는 재검토가 정함 |
| `ui-contract` 생성기 출력 | Android `res`, 웹, (데스크톱 Compose가 남으면) Compose 리소스, (I2부터) Apple String Catalog |
| macOS | 데스크톱 재검토 범위에서 빠지고 Swift(이 문서 4절) |
| 데스크톱 패키지·저장소(ADR 0026) | 재검토가 정함 |

---

## 6. 문서 개정

### 6.1 ADR

| ADR | 처리 | 시점 |
|---|---|---|
| 0002 기술 스택 | **0031로 대체**("앱 화면은 Compose Multiplatform" 줄과 iOS 계획) | N0 |
| 0003 모듈 경계 | 새 ADR로 대체: `appcore`는 Compose 없음, `shared/ui`는 데스크톱 전용, `androidApp`이 화면을 가짐, `:shared:apple` 추가 | A0(부분), A2·I2에서 최종 |
| 0006 UI 계약 | 새 ADR로 대체: 원본은 그대로, 생성물이 Android `res`·웹·Apple String Catalog(·데스크톱 Compose), "공통 Compose 화면" 줄 삭제 | A2 |
| 0025 데스크톱 | 리눅스·윈도우 재검토 결과 ADR이 대체. "macOS 화면 방식은 범위 밖" → macOS는 0031의 Swift | 재검토 결정 때 |
| 0018 다국어 | 중국어 지역 흉내 규칙을 바꾸면 대체 | A4 |
| 0016 Android 정책 | 바뀌지 않음 | — |

새 ADR 초안: [0031 네이티브 앱과 공유 Kotlin 코어](adr/0031-native-apps-with-shared-kotlin-core.md)(상태 "제안"). 0030은 `precommit` 브랜치(미병합)가 쓰고 있어 0031을 쓴다.
채택 전이라 [ADR 색인](adr/README.md)에는 넣지 않았다. 채택하면 색인에 넣고 0002 상태를 `대체됨(→ 0031)`으로 바꾼다(ADR 0001).

### 6.2 AGENTS.md에서 바뀔 줄 (채택·단계 병합 때 고침, 지금은 고치지 않음)

| 지금 | 바뀐 뒤 | 시점 |
|---|---|---|
| `androidApp: 네이티브 예약/DE/FGS 어댑터와 Android 전용 연동(…). 공통 Compose 화면·상태·토큰은 shared/ui(commonMain, Android·Desktop 공용)에 둔다.` | `androidApp: Android 앱 전체. 예약/DE/FGS 어댑터(알람 핵심, ADR 0016)와 Jetpack Compose 화면·ViewModel·테마·문자열(res, ui-contract 생성물). Boot Receiver는 예약만.` | A2 |
| `shared/ui: 공통 Compose 화면·상태·토큰·문자열(commonMain), … :shared·:shared:storage·:shared:client만 의존 …` | `shared/ui: 데스크톱 전용 Compose 화면(동결, 리눅스·윈도우 재검토까지 버그 수정만). Android는 쓰지 않는다.` | A2~A3 |
| `shared/appcore(M10): … :shared:engine·:shared:ui만 의존(checkAppcoreBoundary).` | `shared/appcore: 화면 포트 인터페이스·모델과 그 구현(엔진·서버 기반). :shared:engine만 의존, Compose·Android SDK 금지(checkAppcoreBoundary).` | A0 |
| `desktopApp(M10): Compose Desktop 앱. …` | 재검토 결과에 따라 | 재검토 |
| (없음) | `shared/apple: iOS·macOS용 XCFramework(LarmuCore)와 Swift 퍼사드(iosMain/appleMain). Swift 앱은 apple/(Xcode, SPM).` | I2 |
| 검증의 `./gradlew :shared:ui:desktopTest` 및 공유 UI·UI 계약 줄(P4·P10) | Android 화면 테스트는 `:androidApp:testDebugUnitTest`. `:shared:ui:desktopTest`는 데스크톱 쪽 검증으로 이동 | A2 |
| CI 흐름의 "shared UI 3샤드" | Android UI 테스트 잡(샤드 수는 그때 정함), macOS 잡(I0) 추가 | A2, I0 |
| `서버만: -PenableAndroid=false -PenableIos=false. iOS는 Mac에서 -PenableIos=true.` | `iOS·macOS 대상은 CI macOS 러너에서 -PenableIos=true` | I0 |

### 6.3 PRD (개정 17로)

| 위치 | 지금 | 고칠 내용 |
|---|---|---|
| 머리말 37행 | "KMP 기반 iOS·PC" | "공통 로직은 KMP, 화면은 플랫폼 네이티브(Android Jetpack Compose, iOS·macOS SwiftUI)" |
| 1절 플랫폼 행(46행) | "화면은 Android·Desktop이 Compose Multiplatform 공유 UI·iOS는 SwiftUI, macOS 화면 방식은 M10 착수 시 결정" | Android Jetpack Compose, iOS·macOS SwiftUI, 리눅스·윈도우는 재검토 중 |
| 4절 139행 | "Compose Multiplatform 공유 UI 모듈로 공유" | 각 플랫폼 네이티브 화면, 공통은 로직·토큰·문구 원본 |
| 4절 158행 | "앱 문구는 Compose 리소스" | "앱 문구는 ui-contract에서 생성한 플랫폼 리소스(Android res, Apple String Catalog)" |
| 6.1 표(244행)·최종 스택(256행) | "KMP+Compose Multiplatform(선정)" | "KMP 공통 로직 + 플랫폼 네이티브 UI(선정)". Compose Multiplatform 화면 공유는 대안 행으로(철회 이유: 표준성, 플랫폼 우회 비용) |
| 6.2 표(264·266행) | "Compose UI/Android Receiver/Swift 브리지" | Swift 브리지는 `LarmuCore` 프레임워크와 퍼사드 |
| 6.5 iOS 행(332행)·Desktop 행(333행) | macOS 화면 방식 미정, Compose Desktop+shared 공유 UI | macOS는 SwiftUI, 리눅스·윈도우는 재검토 결과 |
| 6.5 341행 데스크톱 패키징 | macOS DMG(Compose) | macOS는 Xcode 서명·공증 |
| FR-023·FR-024 | "Compose Desktop 클라이언트" | FR-024를 리눅스·윈도우로 좁히고 macOS를 FR-023 쪽(Apple 앱)으로 |
| NFR-012·9.1 KMP 동일성(531행) | iOS Native 포함 | 그대로(안 a). iOS 시뮬레이터 실행을 macOS CI로 명시 |
| 10절 M4·M9·M10 | "Android·Desktop 공용 Compose 모듈" | Android 전환 단계(A0~A4), iOS I0~I3, macOS M1, 리눅스·윈도우 재검토 |
| 12절 부록 | "KMP shared 도메인+Compose UI" | "KMP shared 도메인+플랫폼 네이티브 UI" |

---

## 7. 사용자 결정이 필요한 항목

| # | 결정 | 선택지 | 권장 | 이유 |
|---|---|---|---|---|
| D1 | 공유 로직 | (a) KMP 유지 / (b) Swift 재작성 / (c1) 순수 도메인만 KMP | **(a), c1 범위부터 단계적으로** | 두 벌 금지 교훈, 서버 공유, 같은 conformance 러너, Google 공식 방식(3절) |
| D2 | 첫 단계 순서 | Android 먼저 / iOS I0 먼저 / 병행 | **A0과 I0 병행**, I1 이후는 A2 뒤 | I0은 CI만으로 되고 D1을 확인한다. 화면 작업 둘을 동시에 벌이지 않는다 |
| D3 | Android 모듈 | 단일 `androidApp` / 기능별 모듈 | **단일**, 빌드 시간이 문제되면 나눔 | 화면 20개, 1인 개발, 이동만 하는 diff |
| D4 | Hilt | 지금 도입 / 나중에 검토 / 안 함 | **나중에 검토(A6, UI 계층만)** | 표준이지만 지금 이득이 작고, 알람 핵심에 넣으면 위험 |
| D5 | Android 화면 테스트 | Robolectric로 옮김 + 스크린샷은 Roborazzi / 스크린샷 없이 동작만 | **Robolectric + Roborazzi(스크린샷은 A2 뒤)** | Android 렌더링으로 시험, 지금의 언어 시트·하늘 캡처 용도를 잇는다 |
| D6 | Navigation | 직접 구현 유지 / Navigation 3 교체 | **A2까지 유지, A5에서 비교 뒤 결정** | 옮기면서 바꾸면 회귀 원인을 못 가린다 |
| D7 | Room·Retrofit | 바꿈 / 유지 | **유지(SQLDelight, Ktor client)** | 검증된 원장, iOS 공유, `ApiStatus` 하나 |
| D8 | `shared/ui` 처리 | A2부터 동결 / 계속 함께 고침 | **A2부터 동결, 재검토 뒤 이동 또는 삭제** | 두 플랫폼 공유를 그만두는 결정과 맞음 |
| D9 | macOS 울림 | 네이티브 macOS + 최선 노력(타이머·알림) / Mac Catalyst + AlarmKit | **네이티브 macOS + 최선 노력, Catalyst는 M1 착수 때 재검토** | AlarmKit은 네이티브 macOS에 없음. 데스크톱 원칙(ADR 0025)과 같음 |
| D10 | Apple 준비 | 지금 계정·테스터 모집 / I0 결과 뒤 | **I0 초록 뒤 계정 가입, 테스터 모집은 그때 시작** | 계정 연회비는 실제로 쓸 때부터 |
| D11 | 데스크톱 넓은 배치(W0) | 재검토까지 멈춤 / 지금 재개 | **멈춤** | 재검토 결과에 따라 버려질 수 있다 |

---

## 출처

저장소: `AGENTS.md`, `docs/adr/0002·0003·0006·0016·0025`, `docs/PRD-SRS.md`(개정 16: 1·4·6·9·10·12절), `docs/m4-m5-plan.md`(A1, P5, O13), `docs/worklog.md`(A1 내비게이션, 다국어, Java 리소스 사본),
`docs/desktop-layout-plan.md` 0절, `ui-contract/README.md`, 각 모듈 `build.gradle.kts`, `settings.gradle.kts`, `.github/workflows/ci.yaml`, `androidApp/.../MainActivity.kt`.

외부(2026-12-21 검색):
- [Compose Multiplatform and Jetpack Compose](https://kotlinlang.org/docs/multiplatform/compose-multiplatform-and-jetpack-compose.html)
- [Android support for KMP (2024-05)](https://android-developers.googleblog.com/2024/05/android-support-for-kotlin-multiplatform-to-share-business-logic-across-mobile-web-server-desktop.html)
- [Android KMP at Google I/O·KotlinConf 2025](https://android-developers.googleblog.com/2025/05/android-kotlin-multiplatform-google-io-kotlinconf-2025.html)
- [KMP case studies](https://kotlinlang.org/docs/multiplatform/case-studies.html)
- [Swift export](https://kotlinlang.org/docs/native-swift-export.html), [Objective-C interop](https://kotlinlang.org/docs/native-objc-interop.html)
- [SKIE](https://skie.touchlab.co), [SKIE 2.4.20 지원 문의(kotlinlang Slack)](https://slack-chats.kotlinlang.org/t/34424949/any-word-on-when-skie-will-add-support-for-kotlin-2-4-20-off)
- [JetBrains: KMP 플러그인 Swift 편집 지원 종료(2026-10)](https://blog.jetbrains.com/kotlin/2026/10/discontinuing-swift-language-ide-support-in-the-kotlin-multiplatform-plugin/)
- [Jetpack Navigation 3 is stable](https://android-developers.googleblog.com/2025/11/jetpack-navigation-3-is-stable.html)
- [Now in Android](https://github.com/android/nowinandroid), [Guide to app architecture](https://developer.android.com/topic/architecture), [Modularization](https://developer.android.com/topic/modularization), [Room KMP](https://developer.android.com/kotlin/multiplatform/room)
- [AlarmKit](https://developer.apple.com/documentation/alarmkit), [WWDC25 230](https://developer.apple.com/videos/play/wwdc2025/230/), [AlarmKit iOS 26.2 보고](https://developer.apple.com/forums/thread/809398)
- [GitHub-hosted runners](https://docs.github.com/en/actions/reference/runners/github-hosted-runners), [macOS 26 GA](https://github.blog/changelog/2026-02-26-macos-26-is-now-generally-available-for-github-hosted-runners/)

확인하지 못한 것: Swift export와 SKIE의 2026-12 현재 정확한 상태(검색 결과가 엇갈림, I0 착수 때 다시 확인), Compose MP `uiTest`를 Android 호스트에서 돌릴 수 있는지(A1), JetBrains lifecycle과 androidx의 동작이 완전히 같은지(A2).
