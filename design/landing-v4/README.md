# 랜딩 v4: B2 디자인 시스템과 아침 하늘 (2026-12-09)

사용자 결정(랜딩 개선 항목 중 1번만): 랜딩의 컨트롤을 웹 v4 B2 디자인 시스템과 같게 하고, 라이트 모드를 히어로부터 푸터까지 아침 하늘로 다시 그린다. 다크는 지금 밤하늘 그대로. 구현 설명과 B2와 다르게 한 것은 [web/src/site/landing/README.md](../../web/src/site/landing/README.md) “B2 디자인 시스템”, “라이트 모드 = 아침 하늘”.

## 도구

| 파일 | 하는 일 |
| --- | --- |
| `tools/capture.mjs` | 빌드된 `web/dist`를 정적 서버로 띄운 뒤 1440·1024·390 × 라이트/다크 × ko/ja, 스크롤 위치 11곳(히어로, 각 장, 다운로드, 질문, 푸터)을 찍는다. 모션과 3D를 켠 채로 찍는다 |
| `tools/sheet.py` | 위 캡처를 조합별 연락 시트로 묶는다. 폴더 둘을 주면 전후를 위아래로 붙인다 |
| `tools/screens.py` | `shared/ui` `LandingShots`의 PNG를 위 1600px로 잘라 `screens/*-light.webp`로 쓰고, 포스터용 시제품 사본에도 넣는다 |

```sh
# 캡처 (dist는 미리 빌드: pnpm -C web build:release, 가짜 VITE_GOOGLE_CLIENT_ID 가능)
(cd web/dist && python3 -m http.server 8767 --bind 127.0.0.1) &
larmu-heavy node design/landing-v4/tools/capture.mjs --base http://127.0.0.1:8767 --out ~/device-runs/landing-v4/after
python3 design/landing-v4/tools/sheet.py ~/device-runs/landing-v4/after ~/device-runs/landing-v4/before
```

## 라이트 포스터 렌더

포스터는 시제품 `design/web-v3/landing-motion/claude3`의 3D 장면에서 렌더한다(운영 `stage.ts`와 키프레임이 같다). 시제품 폴더를 바꾸지 않으려고 저장소 밖 사본에서 했다.

1. 시제품 폴더를 임시 폴더에 복사하고 `node_modules`를 `web/node_modules`로 링크한다(three 0.187.0, lenis 1.3.30, vite 6.3.5로 버전이 같다). `sky-tokens.mjs`와 `vite.config.js`의 `ui-contract`, `design/final` 상대 경로, `scripts/posters.mjs`의 Playwright 경로를 저장소 절대 경로로 바꾼다.
2. `tools/screens.py <LARMU_SHOTS> web/src/site/landing/screens <사본>/src/screens`로 라이트 화면을 넣는다(`ring-group`은 시제품의 `ring.webp`).
3. 사본에서 `vite build`, `vite preview --port 4319`, `node scripts/posters.mjs`(larmu-heavy). 나온 `src/posters/*.webp`를 `web/src/site/landing/posters/<이름>-light.webp`로 옮긴다. `ch8`(휴대폰 뒷면)은 화면이 없어 하나만 쓴다. `posters.css`의 위치 값은 화면과 무관해 그대로인지 확인만 한다.

## 캡처 위치

`~/device-runs/landing-v4/`: `before/`(master `61ef9c3d` 빌드), `after/`, `sheets/`(전후 시트, `sheet-<언어>-<모드>-<폭>.png`).
