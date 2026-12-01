# 알람음 후보의 출처와 라이선스

확인일 2026-12-01. 후보 원본은 `candidates/sources/`(받은 그대로, 긴 녹음은 쓰는 구간만 무손실로 잘라 보존), 가공본은 `candidates/prepared/`, 기계가 읽는 같은 내용은 `candidates/manifest.json`이다. 생성과 가공 방법은 [README](README.md), 앱 반영 계획은 [docs/sound-plan.md](../../docs/sound-plan.md).

## 받아들인 라이선스

| 라이선스 | 원문 | 앱에 넣어 재배포 | 표기 의무 |
|---|---|---|---|
| CC0 1.0 | https://creativecommons.org/publicdomain/zero/1.0/legalcode | 가능(권리 포기) | 없음. 출처 표기를 권함 |
| Apache 2.0 | https://www.apache.org/licenses/LICENSE-2.0 | 가능 | 라이선스 사본과 NOTICE를 함께 배포, 바꾼 파일에는 바꿨다는 표시(4조 a, b, d) |

## 후보별

가공 내용(모든 후보 공통): 직류 성분 제거, 길이 정리와 루프 만들기(소절 뒤 무음, 또는 구간 끝을 처음에 교차 페이드), 3 ms 가장자리 페이드, 라우드니스 정규화(-16 LUFS 목표, 트루 피크 -1 dBTP 이하, 리미터 최대 3 dB). EQ, 잡음 제거 없음. Apache 2.0 파일에는 이 내용이 "바꾼 파일" 표시에 해당한다.

| id | 원제 | 작성자 | 라이선스 | 원본 위치 | 받은 원본 SHA-256 |
|---|---|---|---|---|---|
| `aosp_awaken` | Awaken_OG7_1ch_48k.ogg | The Android Open Source Project | Apache 2.0 | [googlesource](https://android.googlesource.com/platform/frameworks/base/+/1cdfff555f4a21f71ccc978290e2e212e2f8b168/data/sounds/alarms/material/ogg/Awaken_OG7_1ch_48k.ogg) | `369196fb…1e3d51b4` |
| `aosp_rise` | Rise_OG7_1ch_48k.ogg | The Android Open Source Project | Apache 2.0 | [googlesource](https://android.googlesource.com/platform/frameworks/base/+/1cdfff555f4a21f71ccc978290e2e212e2f8b168/data/sounds/alarms/material/ogg/Rise_OG7_1ch_48k.ogg) | `46b050ed…c98d747a` |
| `aosp_gallop` | Gallop_OG7_1ch_48k.ogg | The Android Open Source Project | Apache 2.0 | [googlesource](https://android.googlesource.com/platform/frameworks/base/+/1cdfff555f4a21f71ccc978290e2e212e2f8b168/data/sounds/alarms/material/ogg/Gallop_OG7_1ch_48k.ogg) | `d1b39dee…28a3d589` |
| `aosp_helium` | Helium.ogg | The Android Open Source Project | Apache 2.0 | [googlesource](https://android.googlesource.com/platform/frameworks/base/+/1cdfff555f4a21f71ccc978290e2e212e2f8b168/data/sounds/alarms/ogg/Helium.ogg) | `8c18bb9e…c32550f1` |
| `bsb_mechanical_clock` | Mechanical Alarm Clock, Ringtone #11 (2814) | Joseph SARDIN | CC0 1.0 | [BigSoundBank](https://bigsoundbank.com/mechanical-alarm-clock-ringtone-11-s2814.html) | `fa5c1349…a33c6fb9` |
| `bsb_electronic_alarm` | Electronic Alarm (Buzzer) #1 (0035) | Joseph SARDIN | CC0 1.0 | [BigSoundBank](https://bigsoundbank.com/electronic-alarm-buzzer-1-s0035.html) | `1d9c2d5e…422ca880` |
| `bsb_birds_dawn` | Birds Waking #4 (1906), 250~272초 구간 | Joseph SARDIN | CC0 1.0 | [BigSoundBank](https://bigsoundbank.com/birds-waking-4-s1906.html) | 전체 `1f1f6675…9ca97c78`, 구간 `0eb6d403…85a07389` |
| `bsb_wind_chimes` | Cluster Chimes #1 (2687), 175~193초 구간 | Pierre SIBANARCO | CC0 1.0 | [BigSoundBank](https://bigsoundbank.com/cluster-chimes-1-s2687.html) | 전체 `3a7a0f61…5f16ba96`, 구간 `c423be54…c87a985c` |
| `bsb_pendulum` | 12 Pendulum Chimes (3362), 처음 18초 | Joseph SARDIN & Axeline T. | CC0 1.0 | [BigSoundBank](https://bigsoundbank.com/12-pendulum-chimes-s3362.html) | 전체 `af0ed56f…143abecc`, 구간 `6e0157df…d5c707e9` |
| `bsb_blackbird` | Common Blackbird #30 (3503) | Le tiroir du fond | CC0 1.0 | [BigSoundBank](https://bigsoundbank.com/common-blackbird-30-s3503.html) | `08536cee…0eb2bee6` |
| `kenney_steel` | Music Jingles, jingles_STEEL13.ogg | Kenney Vleugels (Kenney.nl) | CC0 1.0 | [Kenney](https://kenney.nl/assets/music-jingles) | 파일 `1eddde22…ab83be49`, zip `b729ba57…c77197b8` |

전체 해시는 `candidates/manifest.json`(`sourceSha256`, `fullSha256`)에 있다.

### 라이선스 근거

- **AOSP**: `platform/frameworks/base` 커밋 `1cdfff555f4a21f71ccc978290e2e212e2f8b168`의 [data/sounds/Android.bp](https://android.googlesource.com/platform/frameworks/base/+/1cdfff555f4a21f71ccc978290e2e212e2f8b168/data/sounds/Android.bp)가 `default_applicable_licenses: ["Android-Apache-2.0"]`로 이 디렉터리 전체에 Apache 2.0을 적용하고, 저장소 루트에 `MODULE_LICENSE_APACHE2`와 `NOTICE`가 있다. 하위 `alarms/` 디렉터리에는 별도 라이선스 파일이 없다.
- **BigSoundBank**: [licenses.html](https://bigsoundbank.com/licenses.html) "Creative Commons CC0 1.0 Universal ... Use, including for commercial purposes. Without any restrictions." 각 소리 페이지에 "License CC0 (public domain): Free and royalty-free" 표시가 있고, 6개 모두 확인했다. 표기는 의무가 아니며 "Additional sounds: Joseph SARDIN - BigSoundBank.com"을 권한다.
- **Kenney**: zip 안 `License.txt` "License (Creative Commons Zero, CC0) ... You may use these assets in personal and commercial projects. Credit (Kenney or www.kenney.nl) would be nice but is not mandatory."

## 앱에 넣을 표기 문구

채택한 소리만 넣는다. 위치는 계획 문서 '출처 표기' 절(설정의 정보 > 오픈소스 라이선스, 웹의 정보 페이지).

```
알람음
  Awaken, Rise, Gallop, Helium
    The Android Open Source Project, Apache License 2.0
    음량 맞춤과 반복 구간 정리를 위해 바꿨어요.
  태엽 자명종, 전자 알람, 새벽 새소리, 괘종시계: Joseph SARDIN, BigSoundBank.com (CC0)
  풍경: Pierre SIBANARCO, BigSoundBank.com (CC0)
  검은지빠귀: Le tiroir du fond, BigSoundBank.com (CC0)
  스틸드럼: Kenney (www.kenney.nl) (CC0)
```

Apache 2.0 소리를 하나라도 채택하면 같은 화면에 Apache 2.0 전문과 아래 NOTICE를 넣는다(앱이 쓰는 AndroidX, Ktor 같은 Apache 2.0 라이브러리 표기와 한 화면이면 전문은 한 번만).

```
Android Code
Copyright 2005-2008 The Android Open Source Project

This product includes software developed as part of
The Android Open Source Project (http://source.android.com).
```

## 살펴봤지만 쓰지 않은 출처

| 출처 | 라이선스 원문 | 판단 |
|---|---|---|
| Freesound (CC0 필터) | 소리마다 다름(검색: https://freesound.org/search/?q=alarm+clock&f=license%3A%22Creative+Commons+0%22) | CC0 알람시계 소리가 있으나(검색 15건) 원본 받기에 로그인이 필요하고 미리듣기는 손실 압축이다. 올린 사람이 남의 기기 소리를 녹음해 CC0로 올린 경우를 가려낼 수 없어 이번에는 BigSoundBank(작성자 녹음 장비와 날짜 기록)를 우선했다 |
| OpenGameArt (CC0 필터) | 항목마다 다름 | 알람 검색 결과가 게임 경보음과 사이렌 위주라 후보로 고르지 않았다 |
| Google Material sound resources | 예전 페이지(material.io/design/sound/sound-resources.html)는 지금 m2 사이트에서 404, 아카이브본은 스크립트로만 그려져 라이선스 문구를 확인하지 못했다 | 확인 불가로 제외. 알림음 위주이기도 하다 |
| Google Assistant(Actions) 사운드 라이브러리 | https://developers.google.com/assistant/tools/sound-library "intended only for use within the Actions you create. Distributing sound files separately ... is not permitted" | 알람 소리가 있지만 Actions 안에서만 허용이라 제외 |
| Pixabay | https://pixabay.com/service/license-summary/ "You cannot sell or distribute Content ... on a Standalone basis" | 앱 내장은 가능해 보이나 알람음 목록은 사실상 원본 그대로의 배포라 '단독 배포'로 볼 여지가 있다. 기본 제외 |
| Mixkit | https://mixkit.co/license/#sfxFree "You can't redistribute the Item on its own, as stock, in a tool or template" | 허용 용도에 영상, 게임은 있고 앱은 없다. 기본 제외 |
| Zapsplat | https://www.zapsplat.com/license-type/standard-license/ 무료 회원은 "You must provide clear credit to ZapSplat", 금지 "Redistribute our sounds in any form (e.g., sound libraries, file sharing, apps ...)" | 제외 |
