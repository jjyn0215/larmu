# Play 데이터 보안(Data safety) 양식 답안 초안

작성 2026-12-09, 기준 master `61ef9c3d`(Android 0.2.3). 대상은 **Android 앱(app.larmu)** 하나다. 웹 공개 페이지의 Cloudflare 웹 분석은 앱이 보내는 것이 아니라 양식 범위 밖이다.
판단의 근거는 처리방침(`docs/legal/privacy-ko.md`, 이하 “방침”), 매니페스트, 0.2.3 릴리스 APK(`aapt2 dump permissions`), 서버 스키마 기록(docs/legal/README “사실 근거”)이다.

공식 정의(인용은 [Provide information for Google Play's Data safety section](https://support.google.com/googleplay/android-developer/answer/10787469?hl=en)):

- 수집(collect): 앱이 기기 밖으로 보내는 것. 앱 안의 SDK가 보내는 것도 포함한다. 기기 안에서만 처리하는 것은 신고하지 않는다.
- 공유(share): 제3자에게 넘기는 것. **서비스 제공자**(개발자를 대신해 지시대로 처리하는 곳), 법적 의무, 이용자가 시작한 행동은 공유가 아니다.
- 선택(optional): 모든 이용자가 그 데이터 없이 앱을 쓸 수 있을 때. 공식 예: “로그인하지 않고도 앱을 쓸 수 있을 때 로그인한 사람에게서만 모으는 데이터”.
- 일시 처리(ephemeral): 메모리에만 두고 요청을 처리하는 동안만 쓰는 것. 양식에는 적되 스토어에는 보이지 않는다.

Larmu는 로그인 없이 개인 알람을 쓸 수 있고(방침 2절 “로그인하지 않고 쓸 때”), 서버로 가는 데이터는 모두 로그인 뒤에만 생긴다. 그래서 아래 모든 유형을 **선택**으로 신고한다. 이 판단은 “로그인 전에는 아무것도 보내지 않는다”는 전제에 기댄다. 코드와 SDK로는 확인했고(7절, 2026-12-09), 실기기 실측은 남았다(7.3 방법).

## 1. 첫 화면(데이터 수집 및 보안)

| 질문 | 답 | 근거 |
|---|---|---|
| 필수 사용자 데이터 유형을 수집하거나 공유하나요? | 예 | 로그인하면 계정, 기기, 알람과 그룹 데이터를 서버로 보냄 |
| 수집한 모든 사용자 데이터가 전송 중 암호화되나요? | 예 | 릴리스는 `https://larmu.app/api/v1`만 쓰고 평문 HTTP를 막음(`ALLOW_CLEARTEXT=false`, 평문 허용 매니페스트는 debug에만). Firebase 인증과 FCM은 TLS(방침 7절). Cloudflare는 TLS를 풀어 서버로 다시 암호화해 보냄(방침 7절) |
| 계정을 만드는 방법 | OAuth(Google 로그인)만 | 아이디와 비밀번호 없음(PRD Google 단독 로그인) |
| 계정 삭제를 요청할 웹 링크 | `https://larmu.app/en/support/#delete`(4절) | |
| 계정을 지우지 않고 일부 데이터 삭제를 요청할 수 있나요? | 예 | 알람 삭제, 그룹 나가기(0.2.4에서 혼자 남은 그룹 삭제), 기기 제거, 응답 공유 끄기(방침 8절 “처리 정지와 동의 철회”) |

## 2. 데이터 유형별 답

“공유”는 모든 행에서 **아니요**다. 받는 곳이 Google(Firebase 인증, FCM), Cloudflare(접속 전달), Oracle(서버 호스팅)뿐이고 셋 다 운영자를 대신해 처리하는 서비스 제공자다(방침 5절 “제3자에게 제공하지 않습니다”, 6절 위탁). 같은 그룹 멤버에게 이름과 응답이 보이는 것은 이용자가 그룹에 들어가고 공유를 켠 행동이라 공유가 아니다(위 정의의 “User-initiated action”).
“일시 처리” 열이 아니요인 것은 서버 DB에 저장하기 때문이다.

| Play 유형 | 수집 | 무엇(실제 항목) | 목적 | 필수/선택 | 일시 처리 |
|---|---|---|---|---|---|
| 개인 정보 > 이름 | 예 | Google 계정 이름에서 온 표시 이름(바꿀 수 있음) | 앱 기능, 계정 관리 | 선택 | 아니요 |
| 개인 정보 > 이메일 주소 | 예 | Google 계정 이메일 | 계정 관리, 앱 기능(본인 확인), 개발자 커뮤니케이션(중요한 방침 변경을 이메일로 알릴 수 있음, 방침 15절) | 선택 | 아니요 |
| 개인 정보 > 사용자 ID | 예 | Firebase 사용자 ID, 서버 계정 내부 번호 | 계정 관리, 앱 기능, 사기 방지와 보안(감사 기록은 변환한 값) | 선택 | 아니요 |
| 앱 활동 > 기타 사용자 제작 콘텐츠 | 예 | 알람 이름, 시각, 반복, 시간대, 알람음 선택, 그룹 이름과 색, 초대 링크 | 앱 기능 | 선택 | 아니요 |
| 앱 활동 > 기타 작업 | 예 | 해제와 스누즈와 그 시각, 원격 해제와 스누즈 기록, 울림 시작과 정지(울리는 동안 20초마다 상태), 알람 맞춤 확인, 알림 받음 확인, 그룹 참여와 응답 공유 설정 | 앱 기능 | 선택 | 아니요 |
| 앱 정보 및 성능 > 진단 | 예 | 운영체제 버전, 앱 버전, 알람 엔진과 시간대 데이터 버전, 울림 정지 이유(실패 포함) | 앱 기능 | 선택 | 아니요 |
| 기기 또는 기타 ID | 예 | 설치 ID(앱이 만든 무작위 값), Firebase 설치 ID(FCM 알림 주소, 서버는 암호화해 저장), 재설치 판별 값(SSAID를 기기 안에서 변환한 값을 서버가 계정별로 한 번 더 변환), 기기 이름(휴대폰에 설정한 이름이나 모델명) | 앱 기능(여러 기기 동기화, 알림 전달, 기기 목록), 사기 방지와 보안(같은 휴대폰 재설치 판별) | 선택 | 아니요 |

신고하지 않는 유형과 이유:

| 유형 | 이유 |
|---|---|
| 위치(대략, 정확) | 위치 권한 없음. 서버는 IP를 요청 횟수 제한용으로 메모리에만 두고 위치를 추정하지 않는다(방침 2절 보안 기록). Firebase 인증이 받는 로그인 IP는 서비스 제공자 처리이고 위치 추정 용도가 아니다 |
| 사진과 동영상 | 카메라는 PC 로그인 QR을 읽을 때만 쓰고 프레임을 기기 안에서 해석한다. 사진을 저장하거나 보내지 않는다(방침 10절, 매니페스트 주석). 서버로 가는 것은 QR 안의 일회용 토큰뿐이다 |
| 오디오, 파일, 캘린더, 연락처, 메시지, 건강, 금융, 웹 기록, 설치된 앱, 검색 기록 | 접근하지 않음(방침 2절 “수집하지 않습니다” 목록). 휴대폰 소리 고르기(시스템 벨소리 선택)는 기기 안 설정으로 서버에 가지 않는다(docs/worklog.md 울림 방식, `device_alarm_setting`은 서버로 보내지 않음) |
| 개인 정보 > 그 밖의 정보(생년월일, 주소, 전화번호 등) | 묻지 않음. 연령도 묻지 않음(PRD 개정 9) |
| 비정상 종료 로그 | Crashlytics 등 오류 보고 SDK가 없다(`libs.versions.toml`, `androidApp/build.gradle.kts`에 없음). Play Console의 Android vitals는 Google이 기기에서 모으는 것으로 앱이 보내는 것이 아니다 |
| 광고 ID | `AD_ID` 권한과 광고 SDK가 없다(0.2.3 APK 권한 목록) |
| 앱 상호작용(화면 방문, 누른 곳) | 화면 분석을 보내지 않는다(Analytics 없음, `build.gradle.kts` 주석 “no Analytics”) |

## 3. 보안 관행

| 항목 | 답 |
|---|---|
| 전송 중 암호화 | 예(1절) |
| 데이터 삭제 요청 방법 제공 | 예(4절) |
| 가족 정책 준수 약속 배지 | 해당 없음(아동 대상 아님, content-rating.md 대상 연령) |
| 독립 보안 검토(MASA) | 아니요 |

## 4. 계정 삭제 경로

Play 요건: 앱 안에서 삭제하는 경로와, 앱 없이 삭제를 요청할 수 있는 웹 링크가 둘 다 있어야 한다. 웹 링크는 오류 없이 열리고, 삭제 요청 경로가 눈에 잘 띄고, 스토어에 보이는 앱 이름이나 개발자 이름을 가리켜야 하며, 앱을 다시 받게 해서는 안 된다([account deletion requirements](https://support.google.com/googleplay/android-developer/answer/13327111?hl=en)).

| 경로 | 지금 | 판단 |
|---|---|---|
| 앱 안 | 설정 > 내 데이터 > 계정 삭제(Google 재인증 뒤, `set.title` > `data.title` > `data.deleteAccount`) | 충족 |
| 웹(로그인) | `https://larmu.app/account`(웹 메뉴 “계정”, `web.nav.acct`) > 계정 삭제(`DeletePanel`) | 앱 없이 됨. 로그인 뒤 화면이라 아래 공개 안내가 따로 있다 |
| 웹(공개 안내) | 지원 페이지의 “Larmu 계정 삭제” 절 `#delete`(브랜치 `play-fixes`, **웹 배포 전**): 앱 경로, 웹 경로(`/account` 링크), 로그인할 수 없을 때 이메일, 바로 막히는 것, 7일, 남는 것(그룹, 보안 기록 90일, 백업 30일). ko `/support/#delete`, en `/en/support/#delete`, ja `/ja/support/#delete`. 방침 8절 `#rights`에도 같은 방법이 표로 있다 | 충족(배포 뒤) |

콘솔의 “계정 삭제 URL”: **`https://larmu.app/en/support/#delete`**. 심사자가 읽기 쉬운 en이고 사이트의 x-default도 en이다. 페이지 위 언어 메뉴로 ko, ja로 바뀐다(ko 원문을 넣고 싶다면 `https://larmu.app/support/#delete`도 같은 내용). 제목에 앱 이름(“Delete your Larmu account”)이 있고, 앱을 다시 받게 하지 않는다. `play-fixes` 웹 배포 전에 제출해야 한다면 `https://larmu.app/en/privacy/#rights`를 임시로 쓴다.

삭제 범위 설명(콘솔의 “삭제되는 데이터, 보관되는 데이터” 칸에 쓸 문장, 방침 4절 “계정을 삭제하면”에서):

- ko: `계정을 삭제하면 바로 모든 로그인과 기기 접근을 막고, 서버의 계정 정보, 알람, 기기, 기록을 보통 몇 분 안에, 늦어도 7일 안에 지웁니다. 그룹 알람과 그룹은 남은 멤버를 위해 남기되 삭제한 사람의 작성자 표시, 응답, 참여 기록은 지웁니다. 보안 기록과 삭제 기록은 90일, 백업은 최대 30일 뒤 지워집니다. 이름과 이메일이 없는 빈 계정 기록은 삭제가 되돌려지지 않게 남깁니다.`
- en: `Deleting your account blocks all sign-ins and devices at once and deletes your account details, alarms, devices and records from the server, usually within minutes and at most within 7 days. Group alarms and groups stay for the remaining members, but your authorship, responses and participation are removed. Security and deletion records are deleted after 90 days, and backups within 30 days. An empty account record without your name or email is kept so the deletion cannot be undone.`

## 5. 방침 문장과 양식 답 대응표

| 방침(ko) 문장 또는 항목 | 양식 답 |
|---|---|
| 2절 “로그인하지 않고 쓸 때 … 운영자가 처리하는 개인정보는 없습니다” | 모든 유형 “선택” |
| 2절 계정(필수): Google 계정 식별자(Firebase 사용자 ID), 이메일 주소, 이름 | 사용자 ID, 이메일 주소, 이름 |
| 2절 계정 설정: 화면 언어, 날짜 형식, 시간대, 12/24시간, 약관 버전, 플랜, 가입 시각 | 별도 Play 유형 없음. 계정 관리 데이터로 보고 따로 신고하지 않음(판단). 시간대가 위치로 읽힐 여지는 없다고 봄 |
| 2절 기기(필수): 설치 ID, 기기 종류, 기기 이름, 운영체제 버전, 앱 버전, 엔진과 시간대 데이터 버전, 알람 받기 설정, 알림 주소(Firebase 설치 ID), 재설치 판별 값, 마지막 접속 시각 | 기기 또는 기타 ID(ID와 이름), 진단(버전), 기타 작업(받기 설정) |
| 2절 로그인 세션: 세션 토큰(변환한 값), 시각 | 인증 수단이라 별도 유형 없음(판단). 사용자 ID 행의 계정 관리로 포괄 |
| 2절 알람과 그룹: 알람 이름, 시각, 반복 … 그룹 이름과 색, 멤버와 역할, 초대 링크 | 기타 사용자 제작 콘텐츠 |
| 2절 울림과 응답 기록: 해제와 스누즈, 원격 행동, 울림 시작과 정지(20초마다), 맞춤 확인, 알림 받음 확인 | 기타 작업 |
| 2절 PC 로그인(QR): PC의 설치 ID, 이름, 버전, PC IP 변환 값, 승인한 휴대폰과 계정 | Android 앱이 보내는 것은 승인 결과와 이 휴대폰. PC 정보는 PC 앱이 보내므로 이 양식 밖(판단). 승인 행동은 기타 작업 |
| 2절 내보내기와 삭제 요청 | 기타 작업(요청 기록). 삭제 경로는 4절 |
| 2절 보안 기록: 감사 기록(변환 값), IP(서버 메모리에만) | 사용자 ID의 “사기 방지와 보안”. IP는 메모리에만 두고 위치를 추정하지 않아 위치 유형 아님 |
| 2절 이전 앱 계정만: 만 16세 자기 확인 기록 | 지금 앱은 보내지 않음. 신고하지 않음 |
| 2절 다른 곳의 처리: Firebase 인증(프로필 사진 주소, 로그인 IP), FCM(설치 ID, 알림 내용), Cloudflare(IP, 요청) | 서비스 제공자 처리라 “공유” 아님. 수집 항목은 위 행에 포함 |
| 2절 “생년월일, 위치, 연락처, 사진, 마이크, 광고 ID, 결제 정보를 수집하지 않습니다” | 해당 유형 모두 “수집 안 함” |
| 2절 SSAID 문단 | 기기 또는 기타 ID(변환 값만 감) |
| 1절 “광고, 개인정보 판매, 프로파일링 … 쓰지 않습니다” | 목적에 광고, 맞춤 설정 없음 |
| 5절 “제3자에게 제공하지 않습니다” | 공유 없음 |
| 6절 위탁(Google, Cloudflare, Oracle) | 서비스 제공자 |
| 7절 “암호화된 네트워크(TLS)로 전송” | 전송 중 암호화 예 |
| 8절 열람과 내보내기, 정정, 삭제, 처리 정지 | 삭제 요청 방법 예, 일부 데이터 삭제 예 |
| 10절 카메라 “사진을 저장하거나 보내지 않음” | 사진과 동영상 수집 안 함 |
| 15절 “이메일로도 알립니다” | 이메일 목적에 개발자 커뮤니케이션 |

## 6. 불일치와 확인할 것

| # | 내용 | 영향 | 제안 |
|---|---|---|---|
| D1 | “로그인 전에는 아무것도 보내지 않는다” | 나간다면 “선택” 판단과 방침 2절 “로그인하지 않고 쓸 때” 문장이 둘 다 틀린다 | **코드로 확인: 보내지 않는다**(7절). 고칠 코드 없음. 실기기 실측만 남음(7.3) |
| D2 | 공개 계정 삭제 안내 페이지가 없다(4절) | 삭제 URL 심사 반려 가능성 | **고침**(`play-fixes`): `/support/#delete`(ko, en, ja). 웹 배포 필요 |
| D3 | 앱 문구 `data.retention` “운영 로그는 14일 뒤 지워져요”가 방침 4절에 없다(방침은 운영 로그에 개인정보를 남기지 않는다고만 함) | 양식에는 영향 없음. 앱과 방침의 표현 차이 | **사실 아님 → 앱 문구 고침**(`play-fixes`). 운영 컨테이너 로그는 기간이 아니라 크기로 돈다(`deploy/compose.oracle.yaml`의 다섯 서비스 모두 `json-file`, `max-size: 10m`, `max-file: 3`). 14일은 PRD 6절 표 “운영 로그 14일 … 설계”의 목표였고 구현되지 않았다. 새 문구는 방침과 같은 사실만: ko “기록은 30일 뒤 지워지고, 운영 로그에는 개인정보를 남기지 않아요. 계정 삭제는 7일 안에 서버에서 지워요.”(en, ja 같은 뜻, 시안 스냅숏도). 사용자 결정(2026-12-09)으로 크기 기준 유지, PRD 개정 15와 방침 4절(로그 크기 상한, docs/legal/README D 반영, 다음 웹 배포일 시행)도 같은 사실로 맞춤 |
| D4 | 0.2.3 APK에 `USE_BIOMETRIC`, `USE_FINGERPRINT`가 들어 있다(androidx.biometric 1.1.0, androidx.credentials 경유). 앱은 쓰지 않고 방침 10절 목록에도 없다 | 데이터 수집은 아님. 권한 목록과 방침이 다름 | **고침**(`play-fixes`, permissions.md P1). 다음 APK부터 빠지고 방침과 맞는다 |
| D5 | 기기 이름은 휴대폰에 사람이 정한 이름(예: 사람 이름이 든 이름)일 수 있다. 방침 2절은 적고 있다 | “기기 또는 기타 ID”로 신고하면 충분하다고 봄(판단) | 그대로 |
| D6 | 이메일의 “개발자 커뮤니케이션” 목적은 방침 15절의 가능성(중요한 변경을 이메일로 알림)에 기댄다. 실제로 메일을 보낸 적은 없다 | 빼도 되지만 넣는 쪽이 보수적 | **결정(사용자, 2026-12-09): 그대로 둔다.** 이메일 목적에 “개발자 커뮤니케이션”을 신고한다(2절 표) |
| D7 | 0.2.4 그룹 삭제는 방침보다 일찍 지우는 변경이다(docs/legal/README C, 필수 개정 아님) | 양식 변경 없음 | 방침 작업(legal 브랜치)에서 함께. 이 브랜치는 건드리지 않음 |
| D8 | 웹 QR 로그인(0.2.4 승인 화면)은 승인하는 휴대폰의 행동만 보낸다. 새 데이터 유형은 없다고 본다 | 양식 변경 없음 | **코드로 확인**: 휴대폰의 승인 본문은 PC 로그인과 같은 `PairingApprove(qrToken, code, alarmEnabled)`이고 `web-qr` 브랜치도 바꾸지 않는다(웹이 보내는 `WebPairingCreate.deviceName`은 브라우저 쪽, 이 양식 밖). 0.2.4 병합 뒤 실기기 요청 한 번 보기는 그대로 |

## 7. D1: 로그인 전 네트워크(코드 확인 2026-12-09, `play-fixes`)

결론: 로그인 전 Android 앱 프로세스는 Firebase, Google, Larmu 서버 어디에도 요청을 보내지 않는다. 고칠 코드는 없었고, 이 상태가 깨지지 않게 APK 검사를 더했다. 실기기 실측은 7.3으로 따로 한다.

### 7.1 Firebase(0.2.3과 같은 구성: firebase-messaging 26.0.1, firebase-installations 20.0.0, firebase-common 23.0.0, firebase-datatransport 21.0.0)

| 확인한 것 | 결과 | 근거 |
|---|---|---|
| Firebase 초기화 시점 | 앱 시작 때 `FirebaseInitProvider`가 `FirebaseApp`을 만든다(google-services 플러그인 없이 리소스만, `androidApp/build.gradle.kts`). 초기화 자체는 네트워크를 쓰지 않는다 | 0.2.3 APK 병합 매니페스트 |
| 시작 때 바로 만들어지는 것 | `FirebaseMessaging` 하나(`FirebaseMessagingRegistrar`의 `alwaysEager()`). 생성자에서 토큰 동기화(`startSyncIfNecessary`)와 토픽 동기화는 `isAutoInitEnabled()`가 참일 때만 돈다 | 26.0.1 `classes.jar` 바이트코드(`javap`) |
| FCM 자동 초기화 | `isAutoInitEnabled()`는 앱 설정 `com.google.firebase.messaging`의 `auto_init`이 있으면 그 값, 없으면 매니페스트 `firebase_messaging_auto_init_enabled`(false). 앱은 로그인 때만 켜고 `register()`, 계정이 끝나면 끄고 `unregister()`(`net/Push.kt` `FirebasePushChannel`). 로그인한 적 없는 설치는 끝까지 false | 같은 바이트코드, `Push.kt`, `AndroidAccountPort.kt`, `MainActivity.kt`(세션 없으면 `PushRegistration.start()`가 바로 돌아감) |
| Firebase 설치 ID(Installations) | 시작 때 만들어지지 않고(registrar에 eager 없음) `FirebaseMessaging`이 FID 리스너만 등록한다(집합에 넣기만 함). FID 발급 요청은 `register()`나 `getToken()` 때만 나간다 | 20.0.0 바이트코드 |
| heartbeat | 기기 안에만 기록하고 Firebase 요청의 헤더로만 실린다. 로그인 전에는 실릴 요청이 없다 | firebase-common 동작 |
| Analytics, Crashlytics, Performance, Sessions | 들어 있지 않다(병합 매니페스트의 Firebase 구성요소는 messaging, installations, common, datatransport뿐) | 0.2.3 APK `ComponentDiscoveryService` 메타데이터 |
| datatransport(Firelog) | FCM의 전달 지표 기록용. 메시지를 받거나 알림을 열 때만 기록하고, BigQuery 내보내기(`delivery_metrics_exported_to_big_query_enabled`)는 꺼져 있다 | 26.0.1 `MessagingAnalytics`, `shouldRetainProxyNotifications` |
| 프록시 알림 | 시작 때 `NotificationManager.setNotificationDelegate`(시스템 호출, 기기 안)만 한다. Play 서비스로 IPC를 보내는 보관 설정은 Analytics나 BigQuery 내보내기가 있을 때만이라 일어나지 않는다. 네트워크가 아니다 | 26.0.1 `ProxyNotificationInitializer`, `FirebaseMessaging.initializeProxyNotifications` |

### 7.2 Google 로그인과 Larmu 서버

- Google 로그인(Credential Manager, `GetGoogleIdOption`)은 이용자가 “Google로 시작”을 누를 때만 부른다(`net/IdTokens.kt`의 `getCredential` 한 곳, `prepareGetCredential` 없음). 그 뒤 `identitytoolkit.googleapis.com`(Firebase 인증)도 같은 흐름 안에서만.
- Larmu 서버 요청은 모두 세션이 있을 때만이다: `sync()`, `flush()`, 울림 보고(`RingReports`), 대기열(`ActionSend`), FCM 주소 올리기(`PushRegistration.upload`)가 세션이 없으면 바로 돌아간다. 시작 때 도는 `account.align()`은 기기 안 원장만 맞춘다.
- 앱이 연 외부 링크(방침, 지원)는 이용자가 눌러 브라우저가 여는 것이라 앱의 수집이 아니다.

회귀 방지: `check<Variant>PlayManifest`(`assemble<Variant>`, `bundle<Variant>` 뒤에 돎, Play에 올리는 `bundleRelease` 포함)가 병합 매니페스트를 XML로 읽어 `firebase_messaging_auto_init_enabled=false`와 생체 권한 없음을 확인한다(어긋나면 빌드 실패).

### 7.3 실측 방법(사용자 실기기, 또는 redroid)

준비: Firebase가 든 빌드(릴리스 또는 `google-services.json`이 있는 debug). 앱을 지우고 새로 설치하거나 `adb shell pm clear app.larmu`.

방법 A(루트 없는 실기기, 권장): PCAPdroid(F-Droid 또는 Play)에서 대상 앱을 Larmu로 골라 기록을 시작한다(TLS 해독 불필요, 연결과 호스트 이름만 본다).
방법 B(adb, 바이트 수): 앱 UID를 `adb shell dumpsys package app.larmu | grep userId=`로 얻고, 시나리오 앞뒤로 `adb shell dumpsys netstats detail`에서 그 `uid=`의 `rb`/`tb`(받은/보낸 바이트)를 비교한다. 0에서 늘지 않으면 통과.
방법 C(redroid, 루트): `adb shell tcpdump -i any -w /data/local/tmp/pre.pcap`(tcpdump가 있을 때) 뒤 Wireshark에서 앱 UID 연결이나 DNS 질의를 본다.

시나리오(로그인 버튼은 누르지 않는다):

1. 첫 실행, 첫 화면들을 넘긴다. 알림과 정확 알람 권한을 허용한다.
2. 개인 알람을 1~2분 뒤로 만들고 울리게 한 뒤 끈다(스누즈 한 번 포함).
3. 설정의 화면들(내 데이터, 소리 고르기, 언어)을 열어 본다. 정책 링크는 누르지 않는다(브라우저가 연다).
4. 재부팅하고 잠금을 푼 뒤 앱을 연다. 10분 둔다(WorkManager, datatransport 예약이 있다면 이 사이에 돈다).

판정: 1~4 동안 Larmu 앱의 연결이 0건이면 D1 통과(방침 2절과 양식 “선택” 그대로). 비교용으로 이어서 “Google로 시작”을 누르면 그때부터 `identitytoolkit.googleapis.com`, `larmu.app`, `firebaseinstallations.googleapis.com`이 보여야 한다(FCM 등록 자체는 Play 서비스 프로세스가 보내므로 앱 기록에는 안 보일 수 있다). Play 서비스(`com.google.android.gms`)가 따로 보내는 것은 기기 전체의 것이라 앱의 수집이 아니다.
