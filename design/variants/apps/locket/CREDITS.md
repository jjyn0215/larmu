# 출처 (Locket 패턴 편 “Glow”)

이 시안은 **사진을 쓰지 않는다.** 카드·위젯·울림 화면의 ‘하늘’은 모두 CSS 그라데이션과 인라인 SVG 노이즈(data URI)로 직접 그렸고,
사람은 실존 인물 사진 대신 **이니셜 + 추상 그라데이션 아바타**로 표현했다. 새로 내려받은 파일 없음, 외부 요청 0.

## 폰트

| 파일 | 출처 | 라이선스 |
|---|---|---|
| `assets/fonts/PretendardVariable.woff2` | Pretendard (Kil Hyung-jin) — 기존 `design/assets/fonts`에서 복사 | SIL Open Font License 1.1 — `assets/fonts/Pretendard-LICENSE.txt` |

## 직접 만든 것

- 로고 마크(둥근 사각 안의 해 + 해를 감싼 고리), 24px 라인 아이콘 전부(`js/core.js`).
- 하늘 아트 5종(새벽·노을·안개·들판·바다), 해 주위로 퍼지는 동심원 고리, 홈 화면 배경, 첫 시작의 기울어진 휴대폰 그림.
- 아바타 톤 8종(피치·로즈·라일락·스카이·민트·버터·샌드·클레이). 사람 이름은 모두 가상의 이름이다.

## 참고만 한 자료(저장소에 포함하지 않음)

- Mobbin의 Locket iOS 화면 약 50개(+ 온보딩·친구 추가 플로우), BeReal iOS 6개, 위젯 앱(Airbuds Widget·Life Reset·one year·Runbuds) 4개.
  링크는 README ‘패턴 카탈로그’. 이미지는 Mobbin MCP 응답의 저해상도 미리보기로만 봤고 저장소·스크린샷에 넣지 않았다.
- Locket 로고(노란 하트)·Locket 노란색·전용 글꼴·스티커/이모지 일러스트·“Locket/Gold” 명칭, BeReal 워드마크·RealMoji는 쓰지 않았다.
  강조색은 자체 ‘해돋이 엠버’(#FF8A5C, 라이트 #B5451A)이고 셔터 고리는 엠버→로즈 그라데이션이다.
