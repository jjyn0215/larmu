# UI 계약(단일 출처) — m4-m5-plan P4

Android(`:shared:ui`)와 웹이 같이 쓰는 토큰·문자열. 화면 코드는 이 파일들을 직접 고치지 않고 생성물을 쓴다.

| 파일 | 원본 | 생성물 |
|---|---|---|
| `tokens.json` | `design/final/css/tokens.css`(값), `js/motion.js` SPRINGS, `css/app.css` 블러 반경 | `:shared:ui` `LarmuTokens.kt`(Gradle `:shared:ui:generateUiContract`, 컴파일 때 자동), 웹 `src/generated/tokens.css`(`pnpm -C web gen:tokens`, `build`·`dev` 때 자동) |
| `i18n/{en,ko}.json` | `design/final/js/i18n.js`(추출 스크립트) | Compose MP `values/strings.xml`(en, 기본)·`values-ko/strings.xml`, `LarmuStringArgs.kt`. 웹은 JSON을 직접 import |

규칙
- 키는 i18n.js와 같다(`a.b`). Android 리소스 이름은 `.`·`-`를 `_`로 바꾼다(`res.snack` → `res_snack`, `region.ko-KR` → `region_ko_KR`).
- `{app}`은 추출 때 `appName`(Larmu)으로 바꾼다. 생성기는 `{app}`이 남아 있으면 실패한다.
- 자리표시자 `{name}`은 Compose에서 `%N$s`가 된다. 번호는 en 문장에서 처음 나오는 순서이고 `LarmuStringArgs.order`에 있다(ko는 반복·순서 변경 가능, 이름 집합은 같아야 함).
- 엔진 알림·울림 Activity 문자열은 `androidApp/src/main/res/values*`에 남는다. 생성기는 그 이름과 겹치면 실패한다.
- 문구 추가·변경은 `design/final/js/i18n.js`에 먼저 넣고 추출한다(JSON을 직접 고치면 `--check`가 실패).

명령
```sh
node ui-contract/scripts/extract-i18n.mjs          # i18n.js → i18n/{en,ko}.json
node ui-contract/scripts/extract-i18n.mjs --check  # JSON이 i18n.js 추출 결과와 바이트 단위로 같은지
node ui-contract/scripts/check-tokens.mjs          # tokens.json ↔ tokens.css·motion.js·블러 반경
./gradlew generateUiContract                       # Kotlin·Compose 리소스 생성, 두 번 실행해도 같은 바이트
pnpm -C web test:gen                               # 웹 CSS 생성 결정성·디자인 값·스프링 일치
```
