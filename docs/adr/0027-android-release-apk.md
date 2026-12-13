# 0027. Android 릴리스 APK와 서명

- 상태: 채택
- 날짜: 2026-12-01(직접 전달 A안), 2026-12-10(Play 앱 서명 키, 사용자 결정)

## 맥락

Play 공개 전에도 실기기 시험과 지인 배포에 서명된 릴리스 빌드가 필요하다. 서명 키는 공개 저장소에 둘 수 없다.

## 결정

- Play 공개 전에는 서명된 릴리스 APK를 직접 전달한다.
- 서명 키는 저장소 밖에 둔다(`-PlarmuKeystore=<경로>`, 기본 `~/.larmu-secrets/keystore.properties`). 키가 없으면 경고하고 서명 없이 빌드한다. 키 파일은 gitignore의 비밀 구역에 있다.
- R8(축소·난독화)은 꺼 둔다. keep 규칙을 검증하지 않았고, 시험한 APK와 같은 코드로 나가야 한다. `debuggable=false`.
- versionCode는 릴리스마다 1씩 올린다(0.1.0 = 3, 0.2.0 = 4, 0.2.1 = 5, 0.2.2 = 6, 0.2.3 = 7).
- App Links용 `web/public/.well-known/assetlinks.json`에 릴리스 키와 debug 키 지문을 둔다. 키를 바꾸면 이 파일도 바꾼다.
- Play App Signing에는 기존 릴리스 키를 앱 서명 키로 올린다. Google이 새 키를 만들지 않는다(사용자 결정 2026-12-10, docs/play/release-checklist.md 2.2의 A). 첫 출시 전에 콘솔 “키 변경”에서 키 사본을 올린다(PEPK).
- 업로드 키를 앱 서명 키와 따로 둘지는 선택이다(docs/play/release-checklist.md 2.3).

## 결과

- 릴리스 `google-services.json`이 없으면 로그인과 FCM 없는 APK가 된다(빌드 경고).
- Play와 직접 전달 APK가 같은 키라서, 직접 받은 이용자도 Play 업데이트를 받고 `assetlinks.json`과 Firebase 지문을 바꾸지 않는다. 키 사본이 Google에도 가므로 원본은 계속 저장소 밖에 안전하게 보관한다.

## 출처

- [worklog](../worklog.md) 「릴리스 APK(직접 전달, 2026-12-01 A안)」, docs/play/release-checklist.md 2절(앱 서명 키 결정 2026-12-10)
- 커밋 `0c2c5285`(release-a)
