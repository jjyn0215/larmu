# 출처(시안 B 모션 버전)

원본 `../b-night/CREDITS.md`와 같고, 아래 ‘모션’ 항목을 더했다.

## 사진

사용하지 않았다. 밤하늘·별·해돋이·지평선은 CSS 그라데이션으로, 로고·아이콘·그룹 별자리 엠블럼은 직접 그린 SVG 경로로 만들었다.

## 폰트

| 파일 | 출처 | 라이선스 |
|---|---|---|
| `../../assets/fonts/PretendardVariable.woff2`(기존 시안 자산을 상대 경로로 참조, 복사하지 않음) | Pretendard 1.3.9 (Kil Hyung-jin) | SIL Open Font License 1.1 — `../../assets/fonts/Pretendard-LICENSE.txt` |

## 참고만 한 자료(저장소에 포함하지 않음)

Mobbin MCP 검색 결과의 저해상도 미리보기로 레이아웃·간격·타이포·인터랙션 패턴만 참고했다. 화면 이미지·로고·상표·일러스트·전용 글꼴·색 값은 복제하지 않았다.

- Hatch Sleep: https://mobbin.com/screens/fa462e6b-fae9-4698-9f94-0fd77d741c79 · https://mobbin.com/screens/291b743a-0fa4-4689-aa21-73ba3e255287 · https://mobbin.com/screens/6a7a3d7c-14fc-44d6-8676-8f7e9c636740 · https://mobbin.com/screens/809b2c58-0ab0-4c69-8448-33a7a697e728
- Pillow: https://mobbin.com/screens/11069d1e-d5c7-422d-b705-4a01d245cf00 · https://mobbin.com/screens/7dada5ea-5d2f-49c7-a52b-081a197be339
- Me+: https://mobbin.com/screens/938e0261-4a82-4665-a98f-1edfa8726fed · https://mobbin.com/screens/cf524f17-bbf9-4bcf-bb91-7664e91a56a1
- TIDE: https://mobbin.com/screens/951a907e-fbcd-4ba4-8e7f-c2ccec28ba5f
- Lumy: https://mobbin.com/screens/e37f48a3-fb38-43c3-86b4-2ba29608408d

## 모션(이 버전에서 추가)

- 코드: `js/motion.js`·`css/motion.css`는 이 시안용으로 새로 썼다. 외부 라이브러리·외부 요청 없음.
  스프링 해석해 표본화 → CSS `linear()`, View Transitions 래퍼, 유령 노드 퇴장 같은 **기법만** 같은 저장소의 브랜드 편
  `../brands/{apple,google,airbnb,duolingo}/js/motion.js`를 참고했다(코드 복사 아님, 방향은 B의 ‘밤에서 아침으로’).
- Mobbin MCP `search_flows`로 흐름의 화면 사이 연결만 봤다(저해상도 정지 미리보기, 이미지 미포함). 속도·탄성 값은 정지 이미지에 없으므로 전부 이 시안에서 정했다.
  - Hatch Sleep: 알람 추가 https://mobbin.com/flows/6f76a77a-1750-4af1-a92a-8359d7ea2e03 · 알람 끄기 https://mobbin.com/flows/8110b2c9-a2ad-467e-a3c0-c020474370f3 · 알람 삭제 https://mobbin.com/flows/3583cf8b-4eee-4ec9-92f3-088d3cbea982
  - Pillow: 새 알람 추가 https://mobbin.com/flows/8262677f-5811-4f31-8958-971035d47519 · 알람 시작 https://mobbin.com/flows/8bbbe49a-d9ab-45ac-89b7-b90e737cc7b3 · Smart Wake-up https://mobbin.com/flows/2d48a704-defd-4541-9b76-c0ff0803c841
- 스크린샷·녹화(`screenshots/`)는 이 시안을 헤드리스 Chrome으로 직접 렌더링한 것이다.
