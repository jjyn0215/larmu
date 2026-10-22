# 시안 D 모션 출처

원본 `d-minimal/CREDITS.md`와 같고, 모션 버전에서 아래 “모션 참고”를 더했다.

## 사진·일러스트

없음. 이 시안은 사진과 일러스트를 쓰지 않는다(무채색 + 강조색 하나, 큰 숫자가 시각 중심).
`assets/`에는 폰트만 있다.

## 폰트

| 파일 | 출처 | 라이선스 |
|---|---|---|
| `assets/fonts/PretendardVariable.woff2` | Pretendard 1.3.9 (Kil Hyung-jin). 저장소의 `design/assets/fonts/`(npm `pretendard@1.3.9` 배포본)에서 그대로 복사 | SIL Open Font License 1.1 — `assets/fonts/Pretendard-LICENSE.txt` |

얇은 숫자(weight 200)는 Pretendard Variable의 가변 굵기로 만든다. 외부 폰트 요청은 없다.

## 참고만 한 자료(저장소에 넣지 않음)

Mobbin MCP 검색 결과의 저해상도 미리보기를 패턴 파악용으로만 봤다. 이미지·로고·상표·고유 일러스트·전용 글꼴·색 값은
복제하지 않았고, 저장소와 `screenshots/`에 Mobbin 이미지는 없다.

- Eight Sleep — Alarms 목록, Add Alarm, 알람 설정 온보딩: https://mobbin.com/screens/466c29db-6ae9-49dc-ad07-add0c6d8080b ,
  https://mobbin.com/screens/bdd23822-22dd-46e9-b89b-af8ad23cf338 , https://mobbin.com/screens/ea481b36-cdf9-4f59-821f-ea665a872832
  (사용자가 준 링크: https://mobbin.com/screens/f1464e5a-cfed-4785-9aa5-06aabe8c9c26 , https://mobbin.com/screens/7d33922a-3104-451c-b15b-999724f11c5c)
- Luma — 세그먼트 탭 + 날짜 헤더 리스트, 게스트 상태 목록: https://mobbin.com/screens/f959fe82-8c3e-4bc0-9ad1-6a289eac3845 ,
  https://mobbin.com/screens/e02a3aa3-e02c-4019-82cf-163fa8b1eafd (사용자 링크: https://mobbin.com/screens/874762b7-06b1-4eb0-b657-94b4cb4f14b3)
- Apple Health — 수면 일정 카드(소형 대문자 라벨 + 큰 시각 2열): https://mobbin.com/screens/066a88ad-920c-4456-b25d-8882769ac385 ,
  https://mobbin.com/screens/4da02ed5-3850-4fc4-bb15-82c1f1dab034
- TIDE — 울림 화면(큰 시각, 위아래 두 버튼): https://mobbin.com/screens/951a907e-fbcd-4ba4-8e7f-c2ccec28ba5f
- Hex / Devin — 웹 설정형 사이드바(대문자 그룹 라벨) + 일정 표: https://mobbin.com/screens/4dd8eeaa-c09e-487f-8fd4-9b6fe5164c23 ,
  https://mobbin.com/screens/7f287d36-9f3a-43bb-904e-247c03db83e6

## 모션 참고(저장소에 넣지 않음)

Mobbin MCP `search_flows`로 흐름의 화면 간 연결만 다시 봤다. Mobbin은 정지 이미지이므로 속도·탄성·지연 값은 이 시안이 정했다.
이미지·로고·색 값은 복제하지 않았고 `screenshots/`·`screenshots/motion/`에는 이 시안을 직접 렌더한 것만 있다.

- Eight Sleep — Adding an alarm: https://mobbin.com/flows/b5a02295-7e7c-4820-8715-0a6499430606
- Eight Sleep — Editing a sleep session: https://mobbin.com/flows/eb5ab049-7353-42b8-9e6f-b8571e1e948a
- Luma — Events: https://mobbin.com/flows/c586de98-8652-4177-a130-dfaf01fce50d
- Luma — Switching to map view: https://mobbin.com/flows/3bcf5bf0-c1ff-4058-a696-e094876caaf5

구현 기법(스프링 해석해 → CSS `linear()`, View Transitions 종류 분기·그룹 `overflow: clip`, WAAPI 잔상)은 저장소의
`design/variants/brands/{apple,google,airbnb}/js/motion.js`를 참고해 새로 작성했다(코드 복사 없음, 외부 라이브러리 없음).
