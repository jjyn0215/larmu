# 0043. Android 계정: Google 로그인, 세션 저장, 시험용 Firebase, 계약 시험

- 상태: 채택(R3-1, 병합 2026-12-31). 결정 8 보충, 결정 10의 문장 하나 정정(R3-2 1단계 두 번째 리뷰 → [0044](0044-android-account-sync-read.md) 결정 8: 갱신한 토큰도 곧바로 401이면 세션을 끝냄)
- 날짜: 2026-12-30
- 관련: [0016](0016-android-ringing-policy.md), [0027](0027-android-release-apk.md)(같은 패키지·서명), [0031](0031-native-apps-with-per-platform-logic.md), [0034](0034-android-app-modules.md)(모듈 경계, Retrofit), PRD 개정 18 6·9·10절(FR-003·FR-004, 세션), native-migration-plan 2.2·2.4 R3, server-go `internal/server/accounts.go`·`internal/service/accounts.go`, [android/README.md](../../android/README.md) 계정

## 맥락

- R3는 새 Android 앱을 계정과 서버(2026-12-30부터 Go)에 붙인다. 단계는 R3-1 인증·기기 등록 → R3-2 동기화 읽기 → R3-3 실시간 → R3-4 쓰기·outbox → R3-5 기기 목록·철회 → 실기기 B다. 그룹은 R4.
- 옛 앱(`androidApp`, 동결)은 참고만 하고 의존하거나 복사하지 않는다. 다만 같은 패키지·서명으로 그 위에 업데이트되므로(native-migration-plan 2.2), 서버가 기기를 알아보는 값(설치 키)은 옛 앱과 같게 만들어야 한다.
- 새 앱을 운영 서버에 붙여 배포하는 것은 사용자 실기기 확인 뒤다(server-go-plan 5.1 4, 2026-12-30).
- J2 Pro(LineageOS, Google Play 서비스 없음)는 Google 로그인을 할 수 없다. 로컬 알람은 그대로 써야 한다.

## 결정

1. **Google 로그인은 Credential Manager로 Google ID 토큰을 받고, Identity Toolkit REST(`accounts:signInWithIdp`)로 Firebase ID 토큰으로 바꾼다.** Firebase Auth SDK는 넣지 않는다(오케스트레이터 결정 2026-12-30).
   - `GetGoogleIdOption`의 `serverClientId`는 Firebase 프로젝트의 웹 OAuth 클라이언트(client_type 3)다. Credential Manager는 사람이 로그인을 누를 때만 그 화면(activity) 위에서 돌고, 늘 계정 선택을 띄운다(`filterByAuthorizedAccounts=false`, `autoSelect=false`). 사람 없는 갱신에는 쓰지 않는다(결정 10).
   - Google Play 서비스가 없거나(패키지 확인, `<queries>`) 빌드에 Google 설정이 없으면 로그인을 내놓지 않고 그 이유를 보인다(새 계약 문구 `app.login.noGoogle`). Credential Manager가 공급자 없음을 알려도 같게 본다.
2. **세션 토큰은 자격 증명 암호화(CE) 앱 전용 저장소에 둔다.** 백업과 기기 간 이전에서 빼고, Keystore 암호화는 하지 않으며, 기기 보호(DE) 저장소에는 두지 않는다(오케스트레이터 결정).
   - `SharedPreferences` 하나(`larmu-account`), 쓰기는 동기(`commit`). 처음 쓸 때 연다. 첫 잠금 해제 전에 도는 경로(ADR 0041)는 이것을 읽지 않는다.
   - 세션에는 토큰, 사용자·기기 ID, epoch, 만료, 로그인한 공급자와 그 신원(subject), 표시 이름, 가린 주소, 이 기기가 알람을 받는지, 세대(결정 8), 공급자의 갱신 토큰(결정 10)을 둔다. 두 토큰과 전체 주소는 로그에도 `toString`에도 쓰지 않는다.
   - **백업과 이전(R3-1 첫 리뷰):** Android 12 이상에서 `allowBackup=false`는 클라우드 백업만 막고 기기 간 이전(D2D)은 막지 못한다. 그래서 앱 데이터 전체를 두 경로 모두에서 뺀다. `dataExtractionRules`(API 31+)의 `cloud-backup`과 `device-transfer`, `fullBackupContent`(API 30 이하)에서 모든 도메인(`root`, `file`, `database`, `sharedpref`, `external`, `device_*`)을 뺀다. **사용자 결정(2026-12-31): 휴대폰 이전은 "전부 빼기"로 확정한다.** 대가: 로그인 없이 쓰던 로컬 알람은 새 휴대폰으로 따라가지 않고, 계정 알람은 새 휴대폰에서 로그인하면 서버에서 다시 받는다. 이유: 세션만 빼면 알람 원장(계정 알람 포함)은 새 휴대폰으로 가는데 세션은 없는 어긋난 상태가 되고, 세션과 Firebase 갱신 토큰 말고도 Room·DE 사본·엔진 기록에 이 휴대폰에서만 맞는 상태가 있기 때문이다. 기존 `allowBackup=false`(옛 앱과 같음)의 뜻과도 같다.
   - **설치 ID는 `noBackupFilesDir`의 파일**(`larmu-installation-id`)에 `android-<uuid>`로 한 번 만든다(임시 파일에 쓰고 sync, 이름 바꾸기, 다시 읽어 확인). 이 폴더는 백업과 이전이 아예 싣지 않는다. 세션은 저장할 때의 설치 ID를 함께 적고, 다른 설치 ID에서 읽히면(규칙을 벗어나 복원·복사된 경우) 읽지 않고 지운다(끝난 이유도).
3. **시험용 Firebase는 기존 `letsalarm-dev` 프로젝트를 쓴다**(사용자 결정 2026-12-30). 새 프로젝트를 만들지 않는다.
   - `app.larmu.next.debug`(필요하면 `app.larmu.next`도) 앱 등록과 디버그 서명 SHA 등록은 실기기 B가 필요할 때 로그인된 Firebase CLI로 한다.
   - `google-services.json`은 `android/app/src/<buildType>/`(.gitignore 비밀 구역 `**/google-services.json`)에 두고, 출력하거나 커밋하지 않는다. 빌드는 `-PlarmuFirebase=true`일 때만 그 파일에서 그 applicationId의 클라이언트를 찾아 웹 클라이언트 ID와 API 키를 `BuildConfig`에 넣는다. 파일이 없으면 경고하고 Google 로그인 없이 빌드한다.
   - Firebase Auth 사용자 목록은 운영과 같다. 시험 계정을 지우거나 바꾸지 않고, 시험 서버에서 계정 삭제(서버의 Firebase 사용자 삭제 경로)를 돌리지 않는다.
   - 그 전까지는 debug 전용 `-PlarmuDevAuth=true`(`dev:<subject>` 토큰, `AUTH_VERIFIER=dev-insecure` 서버에만 통함)와 서버 `PUSH_SENDER=log`로 진행한다. release 빌드는 dev 토큰을 켤 수 없고, dev 토큰 코드(`DevIdTokens`, `DevAuthModule`)는 `:core:data`의 debug 소스셋에만 있어 release에는 아예 없다(Hilt `@Multibinds`로 빈 집합). 계약 시험도 그래서 `src/testDebug`에 있다.
4. **실기기 B의 서버는 이 LXC의 Go 서버를 Tailscale 주소(100.73.169.73)에만 열어 쓴다**(사용자 결정). 실기기 B 단계에서만 띄우고 다 쓰면 끈다. 휴대폰의 Tailscale은 사용자가 켠다.
5. **로그인할 때 로컬 알람 옮기기와 로그인 상태의 새 알람은 옛 앱과 같다**(오케스트레이터 결정). FR-003 동의 화면에서 고른 알람만 `POST /imports`로 보내고 서버가 답한 뒤 소유를 옮긴다. 로그인 상태의 새 개인 알람은 로컬로 만든 뒤 가져오기로 보낸다. 구현은 R3-4.
6. **계약 시험은 CI 잡 `android contract (go)`가 Go 서버를 띄워 돌린다**(오케스트레이터 결정).
   - 배포 compose(PostgreSQL, migrate, `compose.server-go.yaml`의 Go 서버)에 서버 포트만 `127.0.0.1:18080`으로 여는 CI 전용 덮개(`.github/ci/android-contract.compose.yaml`)를 얹는다. `AUTH_VERIFIER=dev-insecure`, `PUSH_SENDER=log`.
   - 앱의 실제 Retrofit 클라이언트와 리포지토리(`:core:data`의 `app.larmu.core.data.contract`)로 묻고, 답은 오류 몸체까지 엄격하게 읽는다(`ApiJson.strict`: 앱이 모르는 멤버가 오면 `UNREADABLE_RESPONSE`라 단언이 실패). 앱 자체는 모르는 멤버를 무시한다(`ApiJson.app`, 서버가 멤버를 더해도 옛 앱이 동작). 오류 몸체를 읽는 방식은 `apiCall(errors)`와 `AccountRepository(errors)`로 고른다.
   - 서버 주소는 `-PlarmuContractBaseUrl`로 넘기고, 이것은 시험 작업의 입력(시스템 속성)이라 캐시 결과가 쓰이지 않는다. 주소가 없으면 시험은 건너뛴다. 잡은 계약 시험 결과 XML을 보고 하나도 안 돌았거나 하나라도 건너뛰었거나 실패했으면 실패한다.
   - 서버는 주소마다 10분에 로그인 30번까지 받는다. 시험은 각자 새 subject와 기기마다 다른 설치 키로 23번 쓴다(같은 설치 키의 새 설치는 서버가 같은 기기로 넘겨받으므로, 다른 기기로 셀 시험은 설치 키를 나눈다).

### 함께 정한 것(R3-1 구현)

7. **로그인 흐름**(FR-003·FR-004): `POST /devices`(알람 받기 요청, 이 기기 이름, 설치 키) → 403 `ENROLLMENT_REQUIRED`면 `POST /account/enroll`(정책 판, 이름, 언어·형식·시간대·시계 형식) 뒤 같은 토큰으로 `POST /devices` 다시 → 422 `DEVICE_LIMIT_EXCEEDED`면 알람 받기 없이 로그인(`app.login.notReceiving`). 기존 계정이면 새 세션으로 `GET /account/profile`을 읽은 **뒤에** 세션을 저장한다. 그 401은 다른 호출과 같게 판정한다(R3-1 첫 리뷰): `SESSION_REVOKED`면 저장하지 않고 이 기기의 세션을 그 이유로 끝내며, 그 밖의 401이면 저장하지 않는다. 답이 없으면(연결 없음, 5xx) 세션은 유효하니 저장하고 이름·주소는 토큰의 것을 쓴다. 로그인마다 새 세대를 만든다. 403 `ACCOUNT_DELETION_PENDING`은 따로 알린다.
   - 정책 판은 `docs/legal/effective.json`(웹과 같은 원본)을 빌드할 때 읽어 `BuildConfig`에 넣는다.
   - 계정 이름은 Google 이름, 없으면 주소의 앞부분, 없으면 `Larmu`(서버 규칙 1~40자로 다듬음).
   - 설치 키는 옛 앱과 같은 `SHA-256("larmu-install-v1:<패키지>:<SSAID>")`(16진)이다. SSAID가 비었거나 옛 에뮬레이터 상수면 보내지 않는다. 새 설치 ID가 계정의 살아 있는 기기와 같은 설치 키를 가져오면 서버는 그 기기를 넘겨받는다(재설치, 서버 V11: 같은 기기 ID, epoch+1, 한도에 따로 세지 않음). 기기 이름은 `Settings.Global.DEVICE_NAME`, 없으면 `Build.MODEL`을 서버의 기기 이름 규칙에 맞게 다듬는다.
8. **세션의 401**: `SESSION_REVOKED`는 갱신하지 않고 이 기기의 세션을 끝내며 그 이유(`app.ended.*`)를 확인할 때까지 보인다. 그 밖의 401은 사람 없이 갱신(결정 10의 같은 계정 ID 토큰으로 `POST /devices`, 알람 받기와 이름은 서버의 것을 그대로)하고 다시 묻는다. Android 세션에는 갱신 호출이 없다(`POST /sessions/refresh`는 403 `SESSION_REFRESH_UNSUPPORTED`).
   - **한 번만, 결과는 함께(R3-1 첫 리뷰):** 같은 토큰으로 401을 받은 호출들은 갱신 하나를 함께 기다리고 그 결과를 같이 쓴다(single-flight). 그 갱신이 실패하면 기다리던 호출들은 다시 시도하지 않고 처음의 401을 돌려준다. 갱신이 끝난 뒤의 새 401은 새 갱신을 연다. 호출 하나는 갱신을 많아야 한 번 거친다.
   - **갱신은 지금 쓰는 토큰마다 하나(R3-1 두 번째 리뷰):** 401을 받은 요청의 토큰이 아니라 지금 저장된 토큰을 기준으로 묶는다. 지금 토큰의 갱신이 돌고 있으면, 늦게 온 옛 토큰의 401도 거기에 합류한다(돌고 있는 갱신은 끝날 때까지 바뀌지 않는다). 돌고 있는 것이 없고 지금 토큰이 그 요청의 토큰보다 새것이면(이미 갱신됨) 새 갱신 없이 지금 토큰으로 다시 묻는다. 지금 토큰의 갱신이 그 요청을 보낸 뒤에 실패했으면 그 실패를 함께 쓰고 다시 갱신하지 않는다. 그 실패보다 나중에 보낸 요청의 401만 새 갱신을 연다.
   - **취소는 실패가 아니다, 실패 기록은 토큰마다(R3-1 세 번째 리뷰):** 갱신을 맡은 호출이 취소되면 아무것도 적지 않고 진행 중인 항목만 지운다. 그 갱신을 기다리던 호출은 처음부터 다시 판단하고(새 갱신을 열 수 있음), 뒤에 온 401도 새 갱신을 연다. 실패 기록은 토큰마다 두어, 끝난 갱신은 자기 토큰의 기록만 지우거나 쓴다(늦게 끝난 옛 토큰의 성공이 지금 토큰의 실패를 지우지 않음). 지금 쓰지 않는 토큰의 기록은 지운다(많아야 하나).
   - **읽지 못한 401은 갱신하지 않는다(R3-1 두 번째 리뷰):** 오류 몸체를 읽지 못한 401(`UNREADABLE_RESPONSE`, 엄격 읽기에서 모르는 멤버)은 그 답을 그대로 돌려주고 갱신하지 않는다. 로그인 직후 프로필의 401도 같다. 그래서 계약 시험에서 몸체가 계약과 다른 401이 갱신 뒤의 성공에 가려지지 않는다. 앱의 느슨한 읽기에서는 401 몸체를 읽지 못하면 `HTTP_401`이 되어 지금처럼 갱신한다.
   - **세대:** 세션마다 세대(`generation`, 로그인마다 새 UUID, 갱신은 유지)를 둔다. 기다리는 사이 세대가 바뀌었으면(로그아웃 뒤 다시 로그인 등) 옛 요청을 새 토큰으로 보내지 않고 401 `SESSION_CHANGED`로 끝낸다. 세션이 없어졌으면 처음의 401을 돌려준다.
   - **갱신할 수 없을 때:** 사람이 있어야만 되는 경우(결정 10의 `NeedsUser`, 그 공급자가 이 빌드에 없음, 갱신 토큰의 계정이 다름, 서버가 403 `ENROLLMENT_REQUIRED`·`GOOGLE_SIGN_IN_REQUIRED`·`ACCOUNT_DELETION_PENDING`)는 이 기기의 세션을 끝내고 다시 로그인하라고 보인다(`app.ended.unknown`, 삭제 중이면 `app.ended.accountDeleted`). 그 뒤 호출은 서버에 묻지 않는다. 답이 없을 때(연결 없음, 5xx, 429)는 세션을 그대로 두고 처음의 401을 돌려준다(다음 호출이 다시 갱신).
   - **갱신한 토큰도 곧바로 401이면 끝낸다**(R3-2 1단계 두 번째 리뷰, ADR 0044 결정 8에서 더함): 갱신 뒤 다시 물은 답이 401이면(`SESSION_REVOKED`가 아니고, 엄격 읽기에서 몸체를 읽지 못한 것도 아님) 갱신할 수 없을 때처럼 세션을 끝낸다(`app.ended.unknown`). 다시 갱신해도 같은 답일 것이고, "호출 하나에 많아야 한 번"은 호출마다 새로 세므로 새 호출이 이어지는 한 갱신이 되풀이된다. 그 토큰이 이미 지금 세션이 아니면 아무것도 끝내지 않는다(아래 줄).
   - 세션 변경은 한 줄로 세운다. 지금 이 기기의 세션이 아닌 토큰에 대한 401은 아무것도 끝내지 않는다.
   - 갱신과 로그인의 `POST /devices`는 서로 끼어들지 않는다(각각 그 기기의 이전 세션을 서버에서 끝낸다). 갱신하는 사이 세션이 끝났거나 세대가 바뀌었으면 갱신으로 받은 세션은 저장하지 않고 서버에서도 끝낸다.
9. **서버 주소**: debug는 `-PlarmuApiBaseUrl`, 없으면 에뮬레이터의 호스트(`http://10.0.2.2:8080/api/v1`)이고 평문 HTTP를 허용한다. release는 `-PlarmuApiBaseUrl`이 없으면 주소가 비어 로그인을 내놓지 않는다(운영 서버에는 실기기 확인 뒤에 붙인다). release는 HTTPS만.
10. **사람 없는 갱신은 Firebase 갱신 토큰으로 한다**(R3-1 첫 리뷰, 결정 1을 넓힘). Google 로그인(`accounts:signInWithIdp`)이 함께 주는 Firebase 갱신 토큰을 세션에 두고(결정 2의 저장소), 갱신 때 `securetoken.googleapis.com/v1/token`(Firebase SDK가 부르는 REST, `grant_type=refresh_token`)으로 새 Firebase ID 토큰을 받는다. 답이 준 새 갱신 토큰으로 바꿔 둔다. 화면이 없고, 그 Firebase 계정의 것만 나온다(`user_id`가 다르면 쓰지 않음).
    - **Credential Manager를 쓰지 않는 까닭:** 리뷰는 `filterByAuthorizedAccounts(true)`와 `autoSelect(true)`에 로그인한 계정을 지정하는 방식을 권했다. 그러나 `GetGoogleIdOption`(googleid 1.2.1)에는 계정을 지정할 길이 없다(공개 메서드는 `setServerClientId`, `setNonce`, `setFilterByAuthorizedAccounts`, `setAutoSelectEnabled`, `setHostedDomainFilter`, `setClaims`, `setRequestVerifiedPhoneNumber`, `associateLinkedAccounts`뿐). nonce는 응답을 요청에 묶을 뿐 계정을 고르지 않는다. 허락한 계정이 둘 이상이면 자동 선택이 되지 않아 고르는 화면이 뜨고, activity 없이 부르면 그 화면이 다른 앱 위에 뜰 수 있다. 데스크톱(M10 L8)도 같은 까닭으로 갱신 토큰을 쓴다.
    - 갱신 토큰이 없거나(dev 세션 말고는 Google 로그인이 늘 준다), 빌드에 API 키가 없거나, Firebase가 400·401·403(취소됨, 만료, 계정 사용 중지·삭제, 비밀번호 변경 등)으로 거절하면 `NeedsUser`이고 결정 8대로 세션을 끝낸다. 5xx·연결 없음은 그대로 둔다. 호출 하나는 갱신을 많아야 한 번 거치고, `NeedsUser` 뒤에는 세션이 없다. (정정, R3-2 1단계 두 번째 리뷰: 처음에는 "갱신이 무한히 되풀이되는 길은 없다"고 적었으나, 갱신은 성공하고 새 토큰이 곧바로 401인 서버에서는 새 호출마다 갱신이 되풀이될 수 있었다. 이제 그 경우 세션을 끝낸다, 결정 8.)
    - 서버의 `POST /devices`는 ID 토큰의 `auth_time`이 오래됐는지 보지 않는다(최근 로그인은 `POST /sessions/reauth`만 본다). 갱신한 ID 토큰의 `auth_time`은 처음 Google 로그인 때다.

## 받아들인 것

- 갱신으로 받은 세션을 서버에서 끝내는 요청이 실패하면 그 세션은 쓰이지 않은 채 만료(90일)까지 남는다.
- Firebase 갱신 토큰은 오래 사는 비밀이다. 이것만 있으면 이 계정의 ID 토큰을 만들어 다른 설치로도 로그인할 수 있고, 기기별로 거둘 수 없다(Firebase에서 그 사용자의 갱신 토큰을 모두 취소해야 함). 세션 토큰과 같은 곳(CE 앱 전용, 백업·이전 제외, 설치 ID에 묶임)에 두고 Keystore 암호화는 하지 않는다(결정 2와 같은 판단). 루팅된 기기나 앱 데이터를 빼낼 수 있는 공격은 막지 못한다.
- 갱신을 끝내 받을 수 없으면 세션을 끝낸다. 그 사이 서버 쪽 기기 줄은 남는다(이 기기 로그아웃 요청은 보내지 않는다, 이미 401인 세션이라 보낼 수도 없다). 다시 로그인하면 같은 설치 ID로 같은 기기 줄을 쓴다.
- 기기 간 이전에서 앱 데이터를 모두 빼므로, 새 휴대폰으로 옮겨도 로컬 알람은 따라가지 않는다(옛 앱은 `allowBackup=false`만 있어 Android 12+ 이전에서 데이터가 따라갔다). 계정 알람은 새 휴대폰에서 로그인하면 동기화로 온다.
- 갱신을 맡은 호출이 연달아 취소되면 기다리던 호출의 재판단도 그만큼 되풀이된다(R3-1 세 번째 리뷰 남은 이슈). 기다리는 요청 자체는 취소할 수 있다.
- 복원된 세션을 설치 ID로 가려내는 것은 규칙이 빠뜨린 경우를 위한 두 번째 방어다. `noBackupFilesDir`까지 옮기는 도구(루트 백업 등)에는 효과가 없다.
- 설치 ID를 `noBackupFilesDir`로 옮기기 전의 시험 빌드(R3-1 첫 리뷰 전)에서 올리면 설치 ID를 새로 만들어 다시 로그인해야 한다. 옮기는 코드는 두지 않는다(출시 전 시험 빌드뿐). 설치 키가 있으면 서버가 같은 기기 줄을 넘겨받고, 설치 키가 없는 기기(SSAID가 비었거나 옛 에뮬레이터 상수)는 재설치마다 새 기기 줄이 된다. 옛 0.2.x 앱의 설치 ID를 넘겨받는 일은 R5다(native-migration-plan 2.2).
- 정책 판이 바뀌어도 이미 가입한 계정에 다시 묻지 않는다(법률 결정 2026-12-03, 재동의 없음). 가입할 때의 판만 서버에 남는다.
- 계정 화면의 dev 로그인 두 낱말(`dev subject`, `dev sign-in`)은 계약 문구가 아니다. release 빌드에는 나타나지 않는다.
- 이 기기 로그아웃, 기기 목록, 철회 이벤트(푸시)는 R3-5, 동기화는 R3-2·R3-3이다. R3-1의 세션 끝은 저장소에서 세션을 지우는 것뿐이다(아직 계정 알람이 없다).
