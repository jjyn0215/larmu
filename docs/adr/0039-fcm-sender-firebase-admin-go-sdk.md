# 0039. Go 서버의 FCM 송신은 Firebase Admin Go SDK로 한다

- 상태: 채택
- 날짜: 2026-12-29(사용자 결정, server-go G5 3단계 뒷부분)
- 관련: [0031](0031-native-apps-with-per-platform-logic.md)(서버 Go, "Firebase Admin Go SDK(인증 검증·FCM)"), [0036](0036-firebase-id-token-verifier-stdlib.md)(ID 토큰 검증은 직접 작성, 그 "범위"가 FCM을 G5로 미룸), [server-go-plan](../server-go-plan.md) 2절(Firebase 행)
- 0031을 대체하지 않는다. 0031의 FCM 부분을 그대로 확정하고, 0036이 남긴 FCM 결정을 채운다.

## 맥락

Kotlin 서버는 Firebase Admin Java SDK 9.11.0의 `FirebaseMessaging.send`로 FCM HTTP v1에 보낸다(`server/.../push/Push.kt` `FcmPushSender`, `fcmMessage`). 계획서 2절은 FCM을 "Firebase Admin Go SDK(G5·G6에서 다시 정함)"로 두었다.

G5 3단계 앞부분 보고(2026-12-29)에서 구현 담당은 표준 라이브러리로 직접 쓰는 안을 권했다. FCM 송신은 HTTP v1 요청 하나이고, Java SDK와 같은 재시도·오류 분류·wire를 직접 맞출 수 있으며, ADR 0036의 서비스 계정 토큰 코드를 다시 쓸 수 있고, 의존성이 늘지 않는다는 이유였다. 사용자는 이 설명을 듣고 2026-12-29에 Firebase Admin Go SDK를 골랐다.

## 결정

- `firebase.google.com/go/v4` v4.23.0(2026-11-12, 착수 때 최신)의 `messaging`으로 보낸다. 판은 `go.mod`에 고정한다. 함께 들어오는 의존성(`google.golang.org/api` v0.311.0 등)은 그 SDK가 요구하는 판(MVS)을 그대로 쓴다.
- 자격 증명: ID 토큰 검증과 같은 `FIREBASE_CREDENTIALS_B64`(없으면 `FIREBASE_CREDENTIALS_FILE`) 값을 같은 규칙으로 읽는다(`auth.ParseServiceAccount`, 프로젝트 ID는 `ResolveProjectID`). SDK에는 키를 넘기지 않고 `option.WithHTTPClient`로 HTTP 클라이언트를 넘긴다. 그 transport는 요청마다 `auth.API`를 거친다. `auth.API`는 0036의 서비스 계정 액세스 토큰 코드로 `Authorization`을 붙이고 Java SDK의 재시도·토큰 새로 받기 규칙을 적용한다. 로그인 검증은 0036 그대로다.
- 재시도는 Java SDK 9.11.0과 같은 효과로 맞춘다. Go SDK는 503과 모든 전송 오류를 4번까지 다시 보내고(0초·1초·2초·4초), Java SDK는 503만 다시 보낸다(0.5초·1초·2초·4초, `Retry-After`는 60초 이하일 때만, 전송 오류는 재시도하지 않음). 그래서 Java 규칙은 `auth.API`가 SDK의 첫 시도 안에서 돌리고, 마지막 답이 Go SDK가 다시 보낼 답(503이나 오류)이면 그 보내기의 context를 먼저 끊는다. SDK의 재시도 대기는 그 자리에서 끝나므로 SDK는 정확히 한 번만 시도한다. 워커의 재시도(백오프·outbox)는 Kotlin처럼 SDK 재시도와 따로 돈다.
- 결과 분류(Sent·Retry·Terminal, `tokenInvalid`)는 Kotlin `FcmPushSender`와 Java SDK `MessagingErrorHandler`가 같은 HTTP 답에서 내는 결과를 따른다. 마지막 HTTP 답을 직접 읽어 분류하고, Go SDK가 만든 오류 값은 쓰지 않는다(Go SDK는 오류 본문을 대소문자 구분 없이 읽고 2xx 본문 뒤 내용을 거부하는 등 Java와 다르다). 대응표는 `internal/push/fcm.go`와 `server-go/README.md`에 둔다.
- 보내기마다 워커가 10초 기한을 건다(README 알려진 차이 22 유지).
- 시험: Go 단위 시험(가짜 transport로 wire·재시도 수·분류·기한)과 비교 시험 `push-fcm`. 비교 시험은 두 서버의 운영 송신기를 각자 가짜 FCM에 붙여(Kotlin은 FirebaseApp의 `HttpTransport`, Go는 `auth.API`의 HTTP transport) 같은 메시지와 같은 답에 대해 wire, 요청 수, 분류를 비교한다.

## 대안: 표준 라이브러리로 직접 작성(권했던 안)

- 장점: 요청이 하나라 코드가 작다. 재시도와 분류를 SDK의 재시도를 끄는 장치 없이 바로 Java와 같게 쓸 수 있다. 0036의 토큰 코드를 그대로 쓰고 새 의존성이 없다. 실행 파일이 커지지 않는다.
- 단점: FCM 메시지 형식(Message·AndroidConfig 필드, TTL 표기, 토큰과 FID)과 FCM API 쪽 변경을 우리가 직접 따라가야 한다. 공식 SDK가 아니다.

## 결과

- 메시지 형식은 SDK가 맡는다(Message·AndroidConfig JSON, TTL 표기, 토큰·FID 선택).
- 대신 SDK의 자체 재시도를 끄는 장치가 SDK의 동작(RoundTrip이 돌려준 오류와 context 취소가 재시도 대기를 끝낸다)에 기댄다. SDK를 올릴 때는 `TestFCMClassify`(요청 수·대기 수)와 비교 시험 `push-fcm`을 다시 확인한다.
- 실행 파일이 커진다. SDK의 최상위 패키지(`firebase.NewApp`이 있는 곳)가 Firestore·Storage 클라이언트를 함께 링크하기 때문이다. `messaging.NewClient`는 내부 패키지의 설정 타입을 받아 밖에서 부를 수 없다. 측정값(2026-12-29, amd64, `-trimpath -ldflags='-s -w'`): 14.1MB → 40.5MB. `go.mod`의 간접 의존성도 크게 는다.
- 검증기와 FCM의 액세스 토큰 캐시가 따로다(Kotlin은 `GoogleCredentials` 하나를 함께 쓴다). 토큰을 받는 횟수만 다르다.
- 0036의 "범위"가 G5로 미룬 FCM은 이 ADR로 정해졌다. 계정 삭제 때의 Firebase 사용자 삭제는 G6에서 정한다.

## 덧붙임: 계정 삭제 (2026-12-29, G6 2단계)

계정 삭제 때의 Firebase 사용자 삭제(`FirebaseAuthAdmin.deleteUser`, `Identity.kt:186`)도 같은 SDK의 `auth` 클라이언트 `DeleteUser`로 한다(오케스트레이터 전달, 2026-12-29: 따로 사용자 결정을 받지 않는 기본값). 새 모듈은 없다(`golang.org/x/oauth2`가 간접에서 직접 의존으로 바뀐다).

- 장치는 FCM과 같다. SDK의 HTTP transport(`auth.SDKTransport`, FCM 것을 `internal/auth`로 옮겨 함께 씀)가 요청마다 `auth.API`를 거쳐 Java SDK의 재시도(503, 401이면 토큰 새로 받기)를 한 번 돌리고, Go SDK의 재시도는 context를 끊어 막는다.
- 자격 증명: 검증기의 `accounts:lookup`과 같은 `auth.API`(같은 액세스 토큰 캐시, 요청마다 20초)를 쓴다. Kotlin에서 검증기와 삭제가 FirebaseApp 하나를 쓰는 것과 같다. SDK에는 쓰지 않는 token source를 함께 넘긴다. 그러지 않으면 auth 클라이언트가 만들어질 때 기본 자격 증명(ADC)을 찾고 GCE 메타데이터 서버를 찾는다(`TestFirebaseAdminLooksForNoCredentials`). `FIREBASE_AUTH_EMULATOR_HOST`가 있으면 SDK가 우리 transport를 건너뛰므로 만들기를 거부한다.
- 결과: `FirebaseAuthAdmin`이 같은 답에서 내는 결과를 따른다. 지워졌거나 이미 없으면(`USER_NOT_FOUND`) 성공, 그 밖은 실패이고 다음 정기 작업에서 다시 한다. 마지막 HTTP 답을 Java SDK처럼 직접 읽는다(2xx는 Jackson의 `GenericJson` 읽기, 오류 답은 `AuthErrorHandler`가 멤버 순서대로 읽다 멈춘 데까지의 `error.message`). Go SDK가 만든 오류 값은 SDK가 아무것도 보내지 않았을 때만 쓴다. 대응표는 `internal/auth/admin.go`와 `server-go/README.md`에 둔다.
- 시험: Go 단위 시험(wire, 답마다의 결과·요청 수·대기·토큰 새로 받기)과 비교 시험 `auth-deletion`(두 서버의 운영 삭제기를 각자 가짜 Identity Toolkit에 붙여 wire, 요청 수, 작업 결과를 비교).
- SDK를 올릴 때는 `TestFirebaseAdminDeleteUser`·`TestFirebaseAdminLooksForNoCredentials`와 `auth-deletion`도 다시 확인한다. 위 결과의 "계정 삭제 때의 Firebase 사용자 삭제는 G6에서 정한다"는 이 덧붙임으로 정해졌다.

## 출처

- Firebase Admin Go SDK v4.23.0 소스: `firebase.go`, `messaging/messaging.go`·`messaging_utils.go`, `internal/http_client.go`(`WithDefaultRetryConfig`, `retryNetworkAndHTTPErrors`, `waitForRetry`)
- Firebase Admin Java SDK 9.11.0 바이트코드: `messaging/FirebaseMessagingClientImpl`, `messaging/internal/MessagingErrorHandler`·`MessagingServiceErrorResponse`, `internal/ApiClientUtils`(`DEFAULT_RETRY_CONFIG`), `internal/RetryConfig`·`RetryHandlerDecorator`·`RetryUnsuccessfulResponseHandler`·`ErrorHandlingHttpClient`
- google-auth-library 1.52.0 `http/HttpCredentialsAdapter`
- Kotlin 서버 `server/src/main/kotlin/app/larmu/server/push/Push.kt`, `worker/Worker.kt`
- 사용자 결정(2026-12-29, 오케스트레이터 전달)
- 덧붙임: Go SDK v4.23.0 `auth/auth.go`(`NewClient`), `auth/user_mgt.go`(`DeleteUser`), google.golang.org/api v0.311.0 `internal/creds.go`, Java SDK 9.11.0 바이트코드 `auth/FirebaseUserManager`, `auth/internal/AuthHttpClient`·`AuthErrorHandler`, `internal/ErrorHandlingHttpClient`, `internal/ApiClientUtils`(`JacksonFactory`), Kotlin `auth/Identity.kt` `FirebaseAuthAdmin`, `service/Rights.kt` `processDeletions`
