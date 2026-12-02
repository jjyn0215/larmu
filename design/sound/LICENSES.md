# Larmu 알람음의 출처와 라이선스

확인일 2026-12-01. 채택은 사용자 결정(2026-12-01): CC0 녹음 7개, 기본음과 대체음은 풍경. 원본은 `sources/`(받은 그대로, 긴 녹음은 쓰는 구간만 무손실로 잘라 보존), 앱이 넣는 파일과 기계가 읽는 같은 내용은 `ui-contract/sound/`(`manifest.json`의 `credit`, `provenance`). 가공 방법은 [README](README.md), 앱 반영은 [docs/sound-plan.md](../../docs/sound-plan.md).

## 라이선스

모두 CC0 1.0(https://creativecommons.org/publicdomain/zero/1.0/legalcode). 상업 앱에 넣어 재배포할 수 있고 표기 의무가 없다. 그래도 앱의 '오픈소스 라이선스' 화면에 작성자와 사이트를 적는다.

## 소리별

| Larmu id | 이름 | 원제 | 작성자 | 원본 | 받은 원본 SHA-256 | 가공 |
|---|---|---|---|---|---|---|
| `larmu_wind_chimes` | 풍경(기본) | Cluster Chimes #1 (2687), 175~193초 구간 | Pierre SIBANARCO | [BigSoundBank](https://bigsoundbank.com/cluster-chimes-1-s2687.html) | 전체 `3a7a0f61…5f16ba96`, 구간 `c423be54…c87a985c` | 16초 구간 교차 페이드 루프 |
| `larmu_pendulum_clock` | 괘종시계 | 12 Pendulum Chimes (3362), 처음 18초 | Joseph SARDIN & Axeline T. | [BigSoundBank](https://bigsoundbank.com/12-pendulum-chimes-s3362.html) | 전체 `af0ed56f…143abecc`, 구간 `6e0157df…d5c707e9` | 16초 + 페이드, 0.5초 쉼 |
| `larmu_wind_up_clock` | 태엽 자명종 | Mechanical Alarm Clock, Ringtone #11 (2814) | Joseph SARDIN | [BigSoundBank](https://bigsoundbank.com/mechanical-alarm-clock-ringtone-11-s2814.html) | `fa5c1349…a33c6fb9` | 전체 + 0.6초 쉼, 고역 기울기 |
| `larmu_electronic_alarm` | 전자 알람 | Electronic Alarm (Buzzer) #1 (0035) | Joseph SARDIN | [BigSoundBank](https://bigsoundbank.com/electronic-alarm-buzzer-1-s0035.html) | `1d9c2d5e…422ca880` | 전체 루프, 노이즈 게이트 |
| `larmu_dawn_birds` | 새벽 새소리 | Birds Waking #4 (1906), 250~272초 구간 | Joseph SARDIN | [BigSoundBank](https://bigsoundbank.com/birds-waking-4-s1906.html) | 전체 `1f1f6675…9ca97c78`, 구간 `0eb6d403…85a07389` | 20초 구간 교차 페이드 루프 |
| `larmu_blackbird` | 검은지빠귀 | Common Blackbird #30 (3503) | Le tiroir du fond | [BigSoundBank](https://bigsoundbank.com/common-blackbird-30-s3503.html) | `08536cee…0eb2bee6` | 전체 + 1.4초 쉼 |
| `larmu_steel_drum` | 스틸드럼 | Music Jingles, jingles_STEEL13.ogg | Kenney Vleugels (Kenney.nl) | [Kenney](https://kenney.nl/assets/music-jingles) | `1eddde22…ab83be49` | 전체 + 1.2초 쉼 |

정확한 해시는 `ui-contract/sound/manifest.json`의 `provenance.sourceSha256`, `fullSha256`.

`ui-contract/sound/<id>.ogg`는 같은 가공본을 Ogg Vorbis로 인코딩한 사본이다(라이선스와 표기는 WAV와 같음, 손실 확인은 README).

공통 가공: 직류 성분 제거, 길이 정리와 루프(소절 뒤 무음, 또는 구간 끝을 처음에 동일 전력 교차 페이드), 3 ms 가장자리 페이드, 라우드니스 정규화(-16 LUFS 목표, 트루 피크 -1 dBTP 이하, 리미터 최대 3 dB). 리미터 한도로 풍경은 -17.8, 새벽 새소리는 -16.8 LUFS에 머문다.

추가 가공(2026-12-01 지시 "가능한 만큼 다듬고 기록"):
- **전자 알람**: 원본이 아주 작게 녹음돼(-41 dB RMS) 정규화하면 비프 사이의 잔향과 바닥 잡음이 함께 커졌다. 부드러운 노이즈 게이트를 넣었다: 5 ms 레벨이 상위 1 %보다 20 dB 넘게 낮은 동안 24 dB 줄임(끄지 않음), 3 ms 미리 열고 30 ms 유지, 8 ms에 걸쳐 바뀜. 결과: 비프 사이 레벨 중앙값 -41 → -64 dB, 비프 레벨(90번째 백분위) 그대로 -13 dB.
- **태엽 자명종**: 에너지의 95 %가 6 kHz 위에 몰려 휴대폰 스피커에서 날카로울 수 있다. 5 kHz 위를 옥타브당 -3 dB 기울였다(20 kHz에서 -6 dB, 위상 변화 없음). 결과: 12 kHz 위 비중 21 → 13 %, 4~8 kHz 31 → 43 %. 정규화로 전체 크기는 같다.

### 라이선스 근거

- **BigSoundBank**: [licenses.html](https://bigsoundbank.com/licenses.html) "Creative Commons CC0 1.0 Universal ... Use, including for commercial purposes. Without any restrictions." 각 소리 페이지의 "License CC0 (public domain): Free and royalty-free" 표시를 6개 모두 확인했다. 표기는 의무가 아니며 "Additional sounds: Joseph SARDIN - BigSoundBank.com"을 권한다.
- **Kenney**: 팩 zip 안 `License.txt` "License (Creative Commons Zero, CC0) ... You may use these assets in personal and commercial projects. Credit (Kenney or www.kenney.nl) would be nice but is not mandatory."

## 앱의 '오픈소스 라이선스' 화면에 넣는 표기

앱은 `ui-contract/sound/manifest.json`에서 그린다(소리 이름은 앱 언어, 나머지는 원문).

```
알람음
  풍경: Pierre SIBANARCO, BigSoundBank (CC0)
  괘종시계: Joseph SARDIN & Axeline T., BigSoundBank (CC0)
  태엽 자명종, 전자 알람, 새벽 새소리: Joseph SARDIN, BigSoundBank (CC0)
  검은지빠귀: Le tiroir du fond, BigSoundBank (CC0)
  스틸드럼: Kenney (CC0)
  길이와 음량을 맞추려고 다듬었어요.
```

## 살펴봤지만 쓰지 않은 출처

| 출처 | 라이선스 원문 | 판단 |
|---|---|---|
| AOSP 알람음(Awaken, Rise, Helium, Gallop 등) | Apache 2.0, `platform/frameworks/base` `data/sounds/Android.bp` | 사용 가능하지만 사용자 결정(D11)으로 제외: 표기 의무(전문과 NOTICE), 일부 휴대폰 기본 소리와 같음 |
| Freesound (CC0 필터) | 소리마다 다름(검색: https://freesound.org/search/?q=alarm+clock&f=license%3A%22Creative+Commons+0%22) | 원본 받기에 로그인이 필요하고 미리듣기는 손실 압축. 올린 사람이 남의 소리를 CC0로 올린 경우를 가려낼 수 없어 작성자 녹음 위주인 BigSoundBank를 우선 |
| OpenGameArt (CC0 필터) | 항목마다 다름 | 알람 검색 결과가 게임 경보음과 사이렌 위주 |
| Google Material sound resources | 예전 페이지(material.io/design/sound/sound-resources.html)는 지금 404, 아카이브본에서도 라이선스 문구 확인 불가 | 확인 불가로 제외 |
| Google Assistant(Actions) 사운드 라이브러리 | https://developers.google.com/assistant/tools/sound-library "intended only for use within the Actions you create. Distributing sound files separately ... is not permitted" | Actions 안에서만 허용 |
| Pixabay | https://pixabay.com/service/license-summary/ "You cannot sell or distribute Content ... on a Standalone basis" | 알람음 목록은 원본 그대로의 배포라 '단독 배포'로 볼 여지가 있어 제외 |
| Mixkit | https://mixkit.co/license/#sfxFree "You can't redistribute the Item on its own, as stock, in a tool or template" | 허용 용도에 앱이 없어 제외 |
| Zapsplat | https://www.zapsplat.com/license-type/standard-license/ 무료 회원은 "You must provide clear credit to ZapSplat", 금지 "Redistribute our sounds in any form (e.g., sound libraries, file sharing, apps ...)" | 제외 |
