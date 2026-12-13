# Play 출시 체크리스트

작성 2026-12-09, 앱 서명 키 결정(2.2) 2026-12-10. 앱 Larmu(`app.larmu`), 지금 0.2.3(versionCode 7), 다음 0.2.4(versionCode 8: 그룹 나가기와 삭제, 웹 QR 승인 화면).
콘솔 작업과 업로드는 사용자가 한다. 에이전트 몫(빌드, 검증, 문서와 코드 수정)은 “(에이전트)”로 표시했다.

공식 근거:

- 계정: [Get started with Play Console](https://support.google.com/googleplay/android-developer/answer/6112435?hl=en), [Choose a developer account type](https://support.google.com/googleplay/android-developer/answer/13634885?hl=en)
- 테스트: [App testing requirements for new personal developer accounts](https://support.google.com/googleplay/android-developer/answer/14151465?hl=en)
- 앱 만들기와 출시: [Create and set up your app](https://support.google.com/googleplay/android-developer/answer/9859152?hl=en), [Prepare and roll out a release](https://support.google.com/googleplay/android-developer/answer/9859348?hl=en)
- 서명: [Use Play App Signing](https://support.google.com/googleplay/android-developer/answer/9842756?hl=en)
- 앱 밖 배포 개발자 확인: [Android developer verification](https://developer.android.com/developer-verification/guides)

## 1. 트랙 순서와 테스트 요건

2023-11-13 뒤에 만든 **개인** 개발자 계정은 프로덕션 전에 비공개 테스트를 해야 한다.

| 단계 | 요건(공식) | Larmu |
|---|---|---|
| 내부 테스트 | 요건 없음. 앱 설정을 마치기 전에도 됨. 보통 몇 초 안에 배포 | 첫 AAB로 서명, 설치, Google 로그인, FCM, App Links를 확인 |
| 비공개 테스트 | 앱 설정(대시보드 작업)을 마쳐야 시작 가능 | **12명 이상이 14일 연속 참여(opt-in)**. 빠졌다 다시 들어오면 연속 기간이 다시 셈(PRD 10절). 여유 있게 15~20명 모집 제안 |
| 프로덕션 접근 신청 | 대시보드에서 신청. 테스트, 앱, 준비 상태 질문에 답하고 받은 피드백을 요약 | 피드백 기록을 테스트 기간 내내 남긴다(콘솔 “테스트 피드백”, 문의 메일) |
| 공개 테스트 | 프로덕션 접근을 얻은 뒤 | 선택 |
| 프로덕션 | 승인 뒤. 기간 충족만으로 자동 승인되지 않음 | 국가: Play 제공 국가 전체(PRD 1절, 법무 결정 8: EEA, 영국 포함) |

- [ ] 개발자 계정 종류가 개인이고 생성일이 2023-11-13 뒤인지 확인(뒤면 위 요건 적용)
- [ ] 개인 계정 신원 확인(법적 이름의 정부 신분증, 카드), 연락처 확인
- [ ] Play Console 모바일 앱으로 Android 기기 접근 확인(개인 계정, 게시 전 필수)
- [ ] 테스터 12명 이상 모집(Google 계정, 약관상 계정 기능은 만 16세 이상). 14일 동안 빠지지 말아 달라고 미리 알림
- [ ] 테스터 안내문: 설치 링크, 해 볼 것(개인 알람, 1분 시험, 그룹 만들기와 초대, 참여, 웹 관리), 피드백 경로(Play 비공개 피드백, 문의 메일)

## 2. 서명

### 2.1 지금 상태

- 릴리스 키: `~/.larmu-secrets/keystore.properties`가 가리키는 키스토어(저장소 밖, gitignore). 0.2.3 APK 서명은 RSA 4096, 인증서 SHA-256 `31:29:69:DD:…:9C:01`(apksigner로 확인). 이 키로 0.1.0~0.2.3 APK를 직접 나눠 줬다(docs/worklog.md “릴리스 APK”).
- 이 지문은 `web/public/.well-known/assetlinks.json`의 `app.larmu`에 있다(App Links `/invite`, `/pair`). 운영 `https://larmu.app/.well-known/assetlinks.json` 200.
- Google 로그인(Credential Manager)과 FCM은 Firebase 프로젝트의 Android 앱 `app.larmu`에 등록된 서명 지문에 기대는 것으로 안다(**확인 필요**: Firebase 콘솔의 등록 지문 목록).
- 재설치 판별 값(`DeviceIdentity.installKey`)은 SSAID 기반이고 SSAID는 서명 키마다 다르다. 서명 키가 바뀌면 같은 휴대폰도 새 기기로 보인다(기능 영향은 작음).

### 2.2 앱 서명 키: A로 결정 (사용자 결정 2026-12-10)

새 앱은 기본으로 Google이 만든 키(양자 내성 하이브리드: 고전 키 2개 + PQC 키 1개, 지문 3개)로 등록된다. 공개 테스트나 프로덕션에 출시하기 **전에** “키 변경”에서 자기 키 사본을 올릴 수 있다(PEPK).

| | A. 지금 릴리스 키를 Play 앱 서명 키로 올림(결정) | B. Google 생성 키(기본값, 택하지 않음) |
|---|---|---|
| 직접 받은 APK 이용자 | Play 업데이트를 그대로 받음 | 서명이 달라 업데이트 불가. 지우고 다시 설치(로그인 안 한 알람은 잃음) |
| assetlinks.json | 그대로 | Play 지문 3개를 더해 웹 배포 |
| Firebase, Google 로그인 | 그대로 | Play 지문(SHA-1, SHA-256)을 Firebase와 OAuth에 등록 |
| 키 보관 | 키 사본이 Google에도 감. 원본은 계속 안전하게 보관 | Google이 관리. 잃어버릴 위험 없음 |
| 양자 내성 서명(Android 17+) | 자기 키로도 되는지 **확인 필요** | 됨 |
| 앱 밖 배포(개발자 확인 2026-09 일부 국가, 2027 전 세계) | 같은 키로 Play와 APK를 함께 낼 수 있음 | APK 직접 배포를 계속하면 다른 키가 됨. Play에서 받은 범용 APK를 쓸 수는 있음 |

결정은 A다(2026-12-10): Play App Signing에 지금 릴리스 키를 앱 서명 키로 올린다. Google이 새 키를 만들지 않는다. 이미 실사용자에게 같은 키 APK가 나가 있고, App Links와 로그인 설정을 바꾸지 않아도 된다. 표의 B 열은 비교로만 남긴다(B였다면 2.4의 지문 등록을 모두 해야 했다).

### 2.3 업로드 키(선택)

업로드 키를 앱 서명 키와 따로 둘지는 선택이다. 따로 두지 않으면 지금 릴리스 키로 AAB에 서명해 올린다(업로드 키 = 앱 서명 키). 따로 두면(공식 권장) 아래를 한다.

- [ ] (에이전트, 사용자 승인 뒤) 새 업로드 키스토어를 만든다: RSA 2048 이상(4096 제안), `~/.larmu-secrets/` 아래, 600 권한, 비밀번호는 출력하지 않음. 앱 서명 키와 다른 키(공식 권장).
- [ ] 업로드 키용 properties 파일을 따로 만든다(예: `~/.larmu-secrets/upload-keystore.properties`, 같은 네 키 `storeFile`, `storePassword`, `keyAlias`, `keyPassword`). 빌드는 `-PlarmuKeystore=`로 고른다(build.gradle.kts 그대로).
- [ ] 키스토어 두 개(앱 서명 키 원본, 업로드 키)를 LXC 밖에도 백업한다(리눅스 저장소 서명 키와 같은 원칙). 업로드 키를 따로 두지 않아도 앱 서명 키 원본은 백업한다.
- [ ] 콘솔: 업로드 키 인증서 등록(A안에서 앱 서명 키 사본을 올리면서, 또는 첫 AAB 서명 키가 업로드 키로 등록됨). 업로드 키를 잃으면 콘솔에서 재설정을 요청할 수 있다.

### 2.4 지문 일치 확인 절차

1. 콘솔 > 앱 무결성(Play 앱 서명) 화면에서 **앱 서명 키 인증서**의 SHA-256과 SHA-1을 적는다.
2. A안: SHA-256이 `31:29:69:DD:BB:26:4E:50:37:EC:8D:EA:ED:BF:01:A8:11:5F:EB:4F:77:44:CD:AC:42:DA:6C:22:BD:A6:9C:01`과 같은지 본다(assetlinks.json 값). 다르면 출시하지 않는다.
   (참고, B안은 택하지 않음) B안이었다면: 지문 3개를 `assetlinks.json`의 `app.larmu` `sha256_cert_fingerprints` 배열에 더하고(기존 값은 직접 받은 APK용으로 남김) 웹을 배포한다. Firebase의 Android 앱에 SHA-1, SHA-256을 더한다.
3. 공개 확인: `https://digitalassetlinks.googleapis.com/v1/statements:list?source.web.site=https://larmu.app&relation=delegate_permission/common.handle_all_urls`에 새 지문이 보인다.
4. 내부 테스트 트랙에서 받은 앱을 설치하고 `adb shell pm get-app-links app.larmu`에서 `larmu.app`이 `verified`인지 본다. `https://larmu.app/invite#…` 링크가 앱으로 열리는지 본다.
5. 같은 설치에서 Google 로그인과 FCM(다른 기기에서 알람을 바꿔 바로 반영되는지)을 확인한다.

## 3. AAB 빌드

AGP의 `bundleRelease`가 있고, 빌드 뒤 `checkReleaseBundleLanguages`(출시 언어 문자열만 들었는지)가 자동으로 돈다(build.gradle.kts). 지금까지는 APK만 만들었다.

```bash
# (에이전트) larmu-heavy 대기열로, 깨끗한 master 작업 트리에서. 업로드 키로 서명(따로 두지 않으면 -PlarmuKeystore 줄 없이 기본 릴리스 키로).
ANDROID_HOME=$HOME/android-sdk larmu-heavy ./gradlew :androidApp:bundleRelease --max-workers=2 \
  -PlarmuKeystore=$HOME/.larmu-secrets/upload-keystore.properties
# → androidApp/build/outputs/bundle/release/androidApp-release.aab
keytool -printcert -jarfile androidApp/build/outputs/bundle/release/androidApp-release.aab   # 업로드 키 인증서인지
```

- [ ] `androidApp/src/release/google-services.json`(gitignore)이 있어 “no app.larmu entry” 경고가 없는지
- [ ] `checkReleaseBundleLanguages`가 ko, en(기본), ja만 담았다고 로그를 남기는지
- [ ] versionCode가 이전보다 큰지(0.2.4는 8). 한 번 올린 versionCode는 다시 못 쓴다
- [ ] 로컬 설치 시험이 필요하면 bundletool로 범용 APK를 만들어 본다(이 LXC에 bundletool 없음, 필요할 때 설치). Play가 실제로 주는 것은 내부 테스트나 내부 앱 공유로 확인
- [ ] AAB와 sha256을 `~/larmu-apks/`에 APK와 같은 규칙의 이름으로 둔다
- R8은 꺼져 있다(docs/worklog.md, ADR 0027). 크기 한도 문제는 없을 것으로 보지만(0.2.3 APK 50.6MB, ABI 4종) 콘솔이 보여 주는 다운로드 크기를 본다

## 4. 제출 전 고칠 것(앱, 웹, 문서)

| # | 할 일 | 담당 | 출처 |
|---|---|---|---|
| F1 | 로그인 전 네트워크 요청이 없는지 실측(새 설치). 코드 확인은 끝남(`play-fixes`) | 사용자(실기기) | data-safety.md 7.3 |
| F2 | 공개 계정 삭제 안내(`/support/#delete`) 웹 배포. 코드는 `play-fixes` | 배포 승인 | data-safety.md 4절 |
| F3 | `USE_BIOMETRIC`, `USE_FINGERPRINT` 제거(`play-fixes`), Google 로그인 실기기 재확인 | 사용자(실기기) | permissions.md P1 |
| F4 | 앱 문구 “운영 로그 14일”과 방침 4절 맞추기. 앱 문구를 고침(`play-fixes`) | 끝 | data-safety.md D3 |
| F5 | README(지금 docs/worklog.md)의 App Links 문장(`/invite` 하나) 고치기(`play-fixes`) | 끝 | permissions.md P2 |
| F6 | 앱 아이콘 512, 그래픽 이미지 1024×500, 스크린숏(언어별 6장) | 사용자(시드와 캡처는 에이전트 가능) | screenshots.md |
| F7 | 스크린숏용 시드 스크립트(로컬 스택) | 에이전트 | screenshots.md 2절 |
| F8 | FGS와 FSI 영상 촬영, 비공개 링크 | 사용자(실기기) | permissions.md 4절 |
| F9 | 심사용 Google 계정 2개와 그룹 “Larmu Review” 준비 | 사용자 | screenshots.md 5절 |

## 5. 사용자 콘솔 작업

### 계정과 앱 만들기

- [ ] 개발자 계정 생성 또는 확인(US$25 1회, 18세 이상, 신원 확인, 기기 확인)
- [ ] 앱 만들기: 앱 이름 `Larmu - Group alarms`(en-US 기본), 기본 언어 en-US, 앱(게임 아님), 무료, 개발자 프로그램 정책과 미국 수출법 선언
- [ ] 패키지 이름은 첫 AAB가 정한다: `app.larmu`(바꾸거나 다시 쓸 수 없음)

### 서명

- [ ] 첫 출시 전에 Play 앱 서명 > 키 변경 > 지금 릴리스 키의 사본 제공(PEPK 안내대로, 2.2 결정 A)
- [ ] 업로드 키 인증서 등록 확인(따로 둘 때는 그 키, 아니면 릴리스 키)
- [ ] 2.4 지문 확인 절차

### 스토어 등록정보(listing.md)

- [ ] 기본 등록정보 en-US: 이름, 짧은 설명, 전체 설명
- [ ] 번역 추가: ko-KR, ja-JP(listing.json 그대로)
- [ ] 앱 아이콘, 그래픽 이미지, 휴대폰 스크린숏(언어별)
- [ ] 카테고리(도구 제안), 태그(최대 5개)
- [ ] 연락처 이메일(`web/src/operator.json`), 웹사이트 `https://larmu.app/`

### 앱 콘텐츠(content-rating.md, data-safety.md, permissions.md)

- [ ] 개인정보처리방침 URL
- [ ] 앱 액세스: 심사용 로그인 정보와 안내(screenshots.md 5절)
- [ ] 광고: 없음
- [ ] 콘텐츠 등급 설문(IARC)
- [ ] 타깃층: 13~15, 16~17, 18+ / 아동 대상 아님
- [ ] 데이터 보안 양식(계정 삭제 URL 포함)
- [ ] 광고 ID: 사용 안 함
- [ ] 정부, 금융, 건강, 뉴스: 해당 없음
- [ ] 정확 알람 신고(`USE_EXACT_ALARM`)
- [ ] 전체 화면 인텐트 신고(알람)
- [ ] 포그라운드 서비스 신고(systemExempted, mediaPlayback, 영상 링크)
- [ ] 첫 AAB 업로드 뒤 “조치 필요” 탭에 새 항목이 없는지

### 트랙

- [ ] 내부 테스트: 테스터 목록(본인과 시험 기기 계정), AAB 업로드, 출시 노트(ko, en, ja), 2.4 확인
- [ ] 사전 출시 보고서 결과 확인(로그인 화면에서 멈추는 것은 정상, 비정상 종료와 접근성 경고만 본다)
- [ ] 비공개 테스트: 트랙 만들기, 국가, 테스터 12명 이상(이메일 목록 또는 Google 그룹), 참여 링크 배포, 14일 연속 참여 확인
- [ ] 테스트 기간 피드백 기록과 수정 빌드(versionCode 올림)
- [ ] 프로덕션 접근 신청(질문 답변, 피드백 요약)
- [ ] 승인 뒤 프로덕션: 국가 전체, 단계적 출시 비율(예: 20%에서 시작) 선택

### 출시 뒤

- [ ] 스토어 등록 문구 변경은 listing.json 먼저, 그다음 콘솔
- [ ] 직접 배포 APK를 계속할지 정한다(A안이면 같은 키로 가능). 앱 밖 배포는 개발자 확인 제도(2026-09 브라질, 인도네시아, 싱가포르, 태국, 2027 전 세계)에 따라 패키지 등록이 필요할 수 있다. Play 계정으로 확인을 마치면 Play 앱은 자동 등록된다고 안내돼 있다(**확인 필요**: 직접 배포 APK가 같은 등록으로 덮이는지)
- [ ] 방침 대기 개정(docs/legal/README B, C)과 데이터 보안 양식을 함께 고친다
