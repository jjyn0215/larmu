# 0043. Android 계정: Google 로그인, 세션 저장, 시험용 Firebase, 계약 시험

- 상태: 채택(R3-1)
- 날짜: 2026-12-30
- 관련: [0016](0016-android-ringing-policy.md), [0027](0027-android-release-apk.md)(같은 패키지·서명), [0031](0031-native-apps-with-per-platform-logic.md), [0034](0034-android-app-modules.md)(모듈 경계, Retrofit), PRD 개정 18 6·9·10절(FR-003·FR-004, 세션), native-migration-plan 2.2·2.4 R3, server-go `internal/server/accounts.go`·`internal/service/accounts.go`, [android/README.md](../../android/README.md) 계정

## 맥락

- R3는 새 Android 앱을 계정과 서버(2026-12-30부터 Go)에 붙인다. 단계는 R3-1 인증·기기 등록 → R3-2 동기화 읽기 → R3-3 실시간 → R3-4 쓰기·outbox → R3-5 기기 목록·철회 → 실기기 B다. 그룹은 R4.
- 옛 앱(`androidApp`, 동결)은 참고만 하고 의존하거나 복사하지 않는다. 다만 같은 패키지·서명으로 그 위에 업데이트되므로(native-migration-plan 2.2), 서버가 기기를 알아보는 값(설치 키)은 옛 앱과 같게 만들어야 한다.
- 새 앱을 운영 서버에 붙여 배포하는 것은 사용자 실기기 확인 뒤다(server-go-plan 5.1 4, 2026-12-30).
- J2 Pro(LineageOS, Google Play 서비스 없음)는 Google 로그인을 할 수 없다. 로컬 알람은 그대로 써야 한다.

## 결정

1. **Google 로그인은 Credential Manager로 Google ID 토큰을 받고, Identity Toolkit REST(`accounts:signInWithIdp`)로 Firebase ID 토큰으로 바꾼다.** Firebase Auth SDK는 넣지 않는다(오케스트레이터 결정 2026-12-30).
   - `GetGoogleIdOption`의 `serverClientId`는 Firebase 프로젝트의 웹 OAuth 클라이언트(client_type 3)다. 대화형 로그인은 계정 선택을 띄우고, 갱신은 이미 허락한 계정만 자동으로 고른다.
   - 갱신은 같은 계정(`localId`)일 때만 쓴다. 다른 계정의 토큰이면 서버에 보내지 않는다.
   - Google Play 서비스가 없거나(패키지 확인, `<queries>`) 빌드에 Google 설정이 없으면 로그인을 내놓지 않고 그 이유를 보인다(새 계약 문구 `app.login.noGoogle`). Credential Manager가 공급자 없음을 알려도 같게 본다.
2. **세션 토큰은 자격 증명 암호화(CE) 앱 전용 저장소에 둔다.** 백업에서 빼고(`allowBackup=false`), Keystore 암호화는 하지 않으며, 기기 보호(DE) 저장소에는 두지 않는다(오케스트레이터 결정).
   - `SharedPreferences` 하나(`larmu-account`), 쓰기는 동기(`commit`). 처음 쓸 때 연다. 첫 잠금 해제 전에 도는 경로(ADR 0041)는 이것을 읽지 않는다.
   - 설치 ID는 `android-<uuid>`로 한 번 만든다. 세션에는 토큰, 사용자·기기 ID, epoch, 만료, 로그인한 공급자와 그 신원(subject), 표시 이름, 가린 주소, 이 기기가 알람을 받는지를 둔다. 토큰과 전체 주소는 로그에도 `toString`에도 쓰지 않는다.
3. **시험용 Firebase는 기존 `letsalarm-dev` 프로젝트를 쓴다**(사용자 결정 2026-12-30). 새 프로젝트를 만들지 않는다.
   - `app.larmu.next.debug`(필요하면 `app.larmu.next`도) 앱 등록과 디버그 서명 SHA 등록은 실기기 B가 필요할 때 로그인된 Firebase CLI로 한다.
   - `google-services.json`은 `android/app/src/<buildType>/`(.gitignore 비밀 구역 `**/google-services.json`)에 두고, 출력하거나 커밋하지 않는다. 빌드는 `-PlarmuFirebase=true`일 때만 그 파일에서 그 applicationId의 클라이언트를 찾아 웹 클라이언트 ID와 API 키를 `BuildConfig`에 넣는다. 파일이 없으면 경고하고 Google 로그인 없이 빌드한다.
   - Firebase Auth 사용자 목록은 운영과 같다. 시험 계정을 지우거나 바꾸지 않고, 시험 서버에서 계정 삭제(서버의 Firebase 사용자 삭제 경로)를 돌리지 않는다.
   - 그 전까지는 debug 전용 `-PlarmuDevAuth=true`(`dev:<subject>` 토큰, `AUTH_VERIFIER=dev-insecure` 서버에만 통함)와 서버 `PUSH_SENDER=log`로 진행한다. release 빌드는 dev 토큰을 켤 수 없다.
4. **실기기 B의 서버는 이 LXC의 Go 서버를 Tailscale 주소(100.73.169.73)에만 열어 쓴다**(사용자 결정). 실기기 B 단계에서만 띄우고 다 쓰면 끈다. 휴대폰의 Tailscale은 사용자가 켠다.
5. **로그인할 때 로컬 알람 옮기기와 로그인 상태의 새 알람은 옛 앱과 같다**(오케스트레이터 결정). FR-003 동의 화면에서 고른 알람만 `POST /imports`로 보내고 서버가 답한 뒤 소유를 옮긴다. 로그인 상태의 새 개인 알람은 로컬로 만든 뒤 가져오기로 보낸다. 구현은 R3-4.
6. **계약 시험은 CI 잡 `android contract (go)`가 Go 서버를 띄워 돌린다**(오케스트레이터 결정).
   - 배포 compose(PostgreSQL, migrate, `compose.server-go.yaml`의 Go 서버)에 서버 포트만 `127.0.0.1:18080`으로 여는 CI 전용 덮개(`.github/ci/android-contract.compose.yaml`)를 얹는다. `AUTH_VERIFIER=dev-insecure`, `PUSH_SENDER=log`.
   - 앱의 실제 Retrofit 클라이언트와 리포지토리(`:core:data`의 `app.larmu.core.data.contract`)로 묻고, 답은 엄격하게 읽는다(`ApiJson.strict`: 앱이 모르는 멤버가 오면 실패). 앱 자체는 모르는 멤버를 무시한다(`ApiJson.app`, 서버가 멤버를 더해도 옛 앱이 동작).
   - 서버 주소는 `-PlarmuContractBaseUrl`로 넘기고, 이것은 시험 작업의 입력(시스템 속성)이라 캐시 결과가 쓰이지 않는다. 주소가 없으면 시험은 건너뛴다. 잡은 계약 시험 결과 XML을 보고 하나도 안 돌았거나 하나라도 건너뛰었거나 실패했으면 실패한다.
   - 서버는 주소마다 10분에 로그인 30번까지 받는다. 시험은 각자 새 subject와 기기마다 다른 설치 키로 23번 쓴다(같은 설치 키의 새 설치는 서버가 같은 기기로 넘겨받으므로, 다른 기기로 셀 시험은 설치 키를 나눈다).

### 함께 정한 것(R3-1 구현)

7. **로그인 흐름**(FR-003·FR-004): `POST /devices`(알람 받기 요청, 이 기기 이름, 설치 키) → 403 `ENROLLMENT_REQUIRED`면 `POST /account/enroll`(정책 판, 이름, 언어·형식·시간대·시계 형식) 뒤 같은 토큰으로 `POST /devices` 다시 → 422 `DEVICE_LIMIT_EXCEEDED`면 알람 받기 없이 로그인(`app.login.notReceiving`). 기존 계정이면 `GET /account/profile`로 계정의 이름과 주소를 읽는다(실패하면 토큰의 것). 403 `ACCOUNT_DELETION_PENDING`은 따로 알린다.
   - 정책 판은 `docs/legal/effective.json`(웹과 같은 원본)을 빌드할 때 읽어 `BuildConfig`에 넣는다.
   - 계정 이름은 Google 이름, 없으면 주소의 앞부분, 없으면 `Larmu`(서버 규칙 1~40자로 다듬음).
   - 설치 키는 옛 앱과 같은 `SHA-256("larmu-install-v1:<패키지>:<SSAID>")`(16진)이다. SSAID가 비었거나 옛 에뮬레이터 상수면 보내지 않는다. 새 설치 ID가 계정의 살아 있는 기기와 같은 설치 키를 가져오면 서버는 그 기기를 넘겨받는다(재설치, 서버 V11: 같은 기기 ID, epoch+1, 한도에 따로 세지 않음). 기기 이름은 `Settings.Global.DEVICE_NAME`, 없으면 `Build.MODEL`을 서버의 기기 이름 규칙에 맞게 다듬는다.
8. **세션의 401**: `SESSION_REVOKED`는 갱신하지 않고 이 기기의 세션을 끝내며 그 이유(`app.ended.*`)를 확인할 때까지 보인다. 그 밖의 401은 사람 없이 한 번 갱신(같은 계정의 ID 토큰으로 `POST /devices`, 알람 받기와 이름은 서버의 것을 그대로)하고 다시 묻는다. 갱신할 수 없으면 세션은 그대로 둔다(다음 호출이나 로그인이 갱신). Android 세션에는 갱신 호출이 없다(`POST /sessions/refresh`는 403 `SESSION_REFRESH_UNSUPPORTED`).
   - 세션 변경은 한 줄로 세운다. 지금 이 기기의 세션이 아닌 토큰에 대한 401은 아무것도 끝내지 않는다.
   - 갱신과 로그인의 `POST /devices`는 서로 끼어들지 않는다(각각 그 기기의 이전 세션을 서버에서 끝낸다). 갱신하는 사이 세션이 끝났으면(다른 호출의 `SESSION_REVOKED`) 갱신으로 받은 세션은 저장하지 않고 서버에서도 끝낸다.
9. **서버 주소**: debug는 `-PlarmuApiBaseUrl`, 없으면 에뮬레이터의 호스트(`http://10.0.2.2:8080/api/v1`)이고 평문 HTTP를 허용한다. release는 `-PlarmuApiBaseUrl`이 없으면 주소가 비어 로그인을 내놓지 않는다(운영 서버에는 실기기 확인 뒤에 붙인다). release는 HTTPS만.

## 받아들인 것

- 갱신으로 받은 세션을 서버에서 끝내는 요청이 실패하면 그 세션은 쓰이지 않은 채 만료(90일)까지 남는다.
- 정책 판이 바뀌어도 이미 가입한 계정에 다시 묻지 않는다(법률 결정 2026-12-03, 재동의 없음). 가입할 때의 판만 서버에 남는다.
- 계정 화면의 dev 로그인 두 낱말(`dev subject`, `dev sign-in`)은 계약 문구가 아니다. release 빌드에는 나타나지 않는다.
- 이 기기 로그아웃, 기기 목록, 철회 이벤트(푸시)는 R3-5, 동기화는 R3-2·R3-3이다. R3-1의 세션 끝은 저장소에서 세션을 지우는 것뿐이다(아직 계정 알람이 없다).
