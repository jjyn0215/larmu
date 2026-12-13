# 대상 API와 SDK 요건

작성 2026-12-09. 근거: [Target API level requirements for Google Play apps](https://support.google.com/googleplay/android-developer/answer/11926878?hl=en).

## 현재 값(`androidApp/build.gradle.kts`, 0.2.3 APK `aapt2 dump badging`으로 확인)

| 항목 | 값 |
|---|---|
| applicationId | `app.larmu` |
| minSdk | 29(Android 10) |
| targetSdk | 37(Android 17) |
| compileSdk | 37(이 LXC의 `platforms/android-37.0`은 정식판: `CodeName` 비어 있음, `PreviewSdkInt=0`) |
| versionCode / versionName | 7 / 0.2.3(다음 0.2.4는 8) |
| ABI | arm64-v8a, armeabi-v7a, x86, x86_64 |
| AGP / Kotlin | 9.1.1 / 2.4.20 |

## Play 요건과 비교

- 2026-08-31부터 새 앱과 업데이트는 **Android 16(API 36) 이상**을 대상으로 해야 한다(휴대폰 앱 기준, 2026-11-01까지 연장 신청 가능했음). targetSdk 37이므로 **충족**.
- minSdk에는 Play 하한이 없다. minSdk 29는 PRD의 Android 10+ 결정과 같다.
- versionCode 상한 2,100,000,000([Create and set up your app](https://support.google.com/googleplay/android-developer/answer/9859152?hl=en)). 릴리스마다 1씩 올린다(docs/worklog.md, ADR 0027).
- 새 앱은 AAB로만 올린다(APK는 2021년 8월 전에 만든 앱만, [Prepare and roll out a release](https://support.google.com/googleplay/android-developer/answer/9859348?hl=en)). release-checklist.md 3절.

## targetSdk 37에서 Play 쪽으로 볼 것

- Android 14+ 대상이므로 FGS 유형 신고와 FSI 신고가 필요하다(permissions.md).
- Android 17 대상 앱에 생기는 Play 신고(로컬 네트워크 권한 2027-08-25, 위치 2027-01-27)는 해당 권한을 쓰지 않아 없음.
- Play 앱 서명의 양자 내성 하이브리드 서명은 Android 17+ 기기에서 APK 서명 v3.2로 검증된다([Use Play App Signing](https://support.google.com/googleplay/android-developer/answer/9842756?hl=en)). Google 생성 키를 쓰면 지문이 셋이 된다(release-checklist.md 2절).
- 정책 문서에 “Changes are coming” 안내가 있으니 제출 직전에 위 두 문서를 다시 본다(PRD 5.2 “제출 직전에 재확인”).
