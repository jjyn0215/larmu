# 0036. Go 서버의 Firebase ID 토큰 검증은 표준 라이브러리로 직접 쓴다

- 상태: 채택
- 날짜: 2026-12-22(사용자 결정, server-go G3 2단계)
- 대체: [0031](0031-native-apps-with-per-platform-logic.md)의 "Firebase Admin Go SDK(인증 검증·FCM)" 가운데 **인증 검증**만. FCM과 계정 삭제 때의 Firebase 사용자 삭제는 대체하지 않는다(아래 "범위").
- 관련: [server-go-plan](../server-go-plan.md) 2절(Firebase 행), [0029](0029-web-sign-in.md)(웹 Google 로그인)

## 맥락

Kotlin 서버는 Firebase Admin Java SDK 9.11.0의 `verifyIdToken(token, checkRevoked = true)`로 ID 토큰을 검증한다. 그 앞에서 클레임의 형식을 직접 검사하고, SDK 오류는 401(토큰 문제)과 503(Google 쪽 장애)으로 나눈다(`server/.../auth/Identity.kt`의 `validateFormat`, `tokenErrorCode`).
0031과 계획서 2절은 Go 서버가 Firebase Admin Go SDK로 같은 일을 한다고 정했다. 그런데 G3에서 확인해 보니 문제가 두 가지 있었다.

- Go SDK는 검사 순서, 오류 분류, 키 캐시, 재시도가 Java SDK와 같다는 보장이 없다. 같게 맞추려면 Go SDK의 내부 구현에 기대야 한다.
- 실제 Google 키 없이 시험하려면 SDK와 에뮬레이터를 써야 하는데, 에뮬레이터 모드는 서명 검사를 건너뛰어 서명 검사를 시험하지 못한다.

사용자가 2026-12-22에 정했다: 표준 라이브러리로 직접 쓴다. 검사는 Java SDK 9.11.0과 같게 한다(RS256, kid, aud, iss, sub, exp, iat, auth_time, 키 캐시의 Cache-Control). checkRevoked는 Identity Toolkit REST로 한다. 시험에서는 키 URL을 바꿔 가짜 JWKS를 쓴다.

## 결정

- `server-go/internal/auth`의 `Firebase` 검증기를 Go 표준 라이브러리(`crypto/rsa`·`crypto/x509`·`encoding/json`·`net/http`)로 쓴다. 외부 의존은 없다.
- 검사 순서와 경계는 Java SDK 9.11.0 소스를 읽고 그대로 따른다.
  1. 형식: Kotlin `validateFormat`, 이어서 SDK가 헤더·페이로드를 정해진 형으로 읽는 단계. 실패하면 401 `INVALID_ID_TOKEN`.
  2. 내용: SDK `checkContents`의 순서대로 kid → alg `RS256` → aud(비어 있지 않고 모두 프로젝트 ID) → iss → sub(1~128 UTF-16 단위) → exp(+300초, 실패하면 `ID_TOKEN_EXPIRED`) → iat(−300초). 이 단계까지는 네트워크를 쓰지 않는다.
  3. 서명: 받아 둔 Google 공개키 전부로 RS256 서명을 확인하고 kid는 보지 않는다. 키를 받지 못하거나 RSA가 아닌 키를 만나면 503 `AUTH_UNAVAILABLE`.
  4. 계정: Identity Toolkit `accounts:lookup`. 사용자가 없으면 401 `INVALID_ID_TOKEN`, 비활성이거나 `validSince`가 iat보다 뒤면 401 `ID_TOKEN_REVOKED`, 그 밖의 실패는 503.
- 공개키는 Google securetoken x509 문서에서 받는다. `Cache-Control`의 `max-age`에서 `Age`를 뺀 시간만큼 두고, 만료 5분 전부터 다시 받는다.
- `accounts:lookup`은 서비스 계정 키로 만든 JWT-bearer 액세스 토큰(Firebase 범위)으로 부른다. 재시도는 SDK 기본값을 따른다: 503에 최대 4회, 401이면 토큰을 새로 받는다, `Retry-After`가 60초를 넘으면 재시도하지 않는다.
- 시험은 시험 안에서 만든 키와 가짜 서버로 한다. 키 URL, 토큰 URL, lookup URL을 바꿔 쓰고, 실제 Google은 부르지 않는다.
- SDK와 같게 만들지 않은 것은 `server-go/README.md` 알려진 차이에 적는다(에뮬레이터 모드, 시간 제한, 자격 증명 종류, 실패한 키 문서의 캐시).

## 범위

이 ADR은 ID 토큰 검증만 정한다. 다음 둘은 0031과 계획서 2절대로 Firebase Admin Go SDK가 기본이고, 각 단계에서 다시 정한다.

- 계정 삭제 때의 Firebase 사용자 삭제(`AuthAdmin.deleteUser`): G6
- FCM 전송: G5

이번에 만든 서비스 계정 액세스 토큰 코드(`internal/auth/serviceaccount.go`)는 두 기능에도 쓸 수 있다.

## 결과

- 검증 동작을 Go 시험으로 고정했다. 401과 503이 갈리는 경계도 시험에 들어 있다.
- 대신 Firebase가 검증 규칙이나 키 URL을 바꾸면 SDK 업데이트로 따라가지 못하고 우리가 직접 고쳐야 한다. Kotlin 서버가 Java SDK를 올릴 때도 이 검증기와 비교해야 한다.
- Kotlin 서버와 Go 서버를 같은 가짜 Google로 돌리는 비교 시험은 하지 않는다. Java SDK는 키 URL을 바꿀 수 없기 때문이다. Go 시험의 기대값은 SDK 소스에서 가져왔다.

## 출처

- Firebase Admin Java SDK 9.11.0 소스: `auth/FirebaseTokenVerifierImpl`, `auth/RevocationCheckDecorator`, `auth/FirebaseUserManager`, `auth/UserRecord`, `auth/internal/AuthErrorHandler`, `auth/internal/GetAccountInfoResponse`, `internal/ApiClientUtils`·`RetryConfig`·`RetryUnsuccessfulResponseHandler`·`RetryInitializer`·`FirebaseRequestInitializer`, `FirebaseOptions`, `FirebaseApp`
- google-api-client 2.7.2: `googleapis/auth/oauth2/GooglePublicKeysManager`
- google-oauth-client 1.36.0: `auth/openidconnect/IdToken`
- google-http-client 2.2.0: `json/webtoken/JsonWebSignature`·`JsonWebToken`, `json/JsonParser`, `util/SecurityUtils`
- google-auth-library 1.52.0: `oauth2/ServiceAccountCredentials`, `oauth2/OAuth2Credentials`, `oauth2/OAuth2Utils`, `http/HttpCredentialsAdapter`
- Kotlin 서버 `server/src/main/kotlin/app/larmu/server/auth/Identity.kt`
- 사용자 결정(2026-12-22, 오케스트레이터 전달)
