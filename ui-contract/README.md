# UI 계약(단일 출처) — m4-m5-plan P4

Android(`:shared:ui`)와 웹이 같이 쓰는 토큰·문자열. 화면 코드는 생성물을 쓰고, 값은 이 폴더에서만 고친다.

| 파일 | 원본 | 생성물 |
|---|---|---|
| `tokens.json` | `design/final/css/tokens.css`(값), `js/motion.js` SPRINGS, `css/app.css` 블러 반경 | `:shared:ui` `LarmuTokens.kt`(Gradle `:shared:ui:generateUiContract`, 컴파일 때 자동), 웹 `src/generated/tokens.css`(`pnpm -C web gen:tokens`, `build`·`dev` 때 자동) |
| `i18n/strings.json` | **이 파일이 원본**(2026-10-23부터). 키 → `{ "ko": …, "en": … }` | Compose MP `values/strings.xml`(en, 기본)·`values-ko/strings.xml`, `LarmuStringArgs.kt`. 웹은 JSON을 직접 import |

`strings.json`을 ko/en 짝 한 파일로 한 이유: 한 언어만 추가·수정하면 같은 줄에서 바로 보이고(두 파일이 따로 어긋나지 않음), 키당 한 줄·키 정렬이라 Android·웹 작업이 동시에 키를 더해도 diff와 병합이 한 줄 단위다. 정렬·한 줄 형식이 아니면 `--check`가 실패한다.

`design/final/js/i18n.js`는 **시안 기준 스냅샷으로 얼렸다**. 검사는 “i18n.js의 키가 모두 계약에 있고 ko/en 값이 같다”이고(`{app}` → Larmu), 시안에 없는 키를 계약에만 더하는 것은 허용한다.

## 문구 추가·변경 절차(M4·M5 에이전트)

1. 쓰기 권한: `ui-contract/**`는 Android 에이전트만 고친다(m4-m5-plan 2.2). 웹 에이전트는 필요한 키·ko/en 문구·자리표시자를 보고에 적어 오케스트레이터에 넘기고, Android 쪽이 다음 커밋 지점에 한꺼번에 넣는다.
2. 키 이름: `영역.이름`(글자·숫자, 구분은 `.`·`-`만, `_` 금지). 플랫폼 하나만 쓰는 새 키는 `web.*`·`app.*`, 둘 다 쓰면 `common.*` 또는 화면 영역 접두. 서버 오류 문구는 서버 `messageKey`와 같은 키.
3. 값: ko·en 둘 다 쓴다. 문장은 통째로 키 하나, 바뀌는 값은 `{이름}`(두 언어의 이름 집합이 같아야 함, 순서·반복은 달라도 됨). 앱 이름은 `Larmu`로 직접 쓴다(`{app}` 금지). `%1$s` 같은 문자열을 그대로 쓰지 않는다.
4. 시안 키(i18n.js에 있는 키)의 문구는 바꾸지 않는다. 바꾸거나 지워야 하면 디자인 변경으로 보고, 오케스트레이터 결정 뒤 i18n.js 스냅샷과 같은 커밋에서 고친다.
5. 엔진 알림·울림 Activity 문자열은 `androidApp/src/main/res/values*`에 둔다. 계약 키의 리소스 이름(`.`·`-` → `_`)이 그 이름과 겹치면 검사가 실패한다.
6. 정렬·검사·생성:
   ```sh
   node ui-contract/scripts/strings.mjs --format   # 정렬·한 줄 형식으로 다시 쓰고 검사
   node ui-contract/scripts/strings.mjs --check    # 형식, ko/en·자리표시자·{app}·괄호, 엔진 이름 충돌, 시안 포함
   ./gradlew :shared:ui:desktopTest                # 생성기 검사 + 모든 문자열 ko/en 왕복
   pnpm -C web test:gen
   ```
7. Compose에서 `{이름}`은 `%N$s`가 되고, N은 en 문장에 처음 나오는 순서다(`LarmuStringArgs.order`). 호출할 때 이 순서로 넘긴다.

## 규칙

- Android 리소스 이름은 `.`·`-`를 `_`로 바꾼다(`res.snack` → `res_snack`, `region.ko-KR` → `region_ko_KR`). 대소문자만 다른 충돌도 실패.
- 생성기(Gradle)와 `strings.mjs`는 같은 규칙을 검사한다: ko/en 누락, 자리표시자 이름 집합 차이, `{app}`, 짝 없는 중괄호, 리터럴 `%N$s`, 리소스 이름 충돌, 엔진 strings.xml 이름 충돌.
- 토큰: `tokens.json` 값은 디자인 원본과 같아야 한다. 디자인을 바꾸면 tokens.css와 tokens.json을 함께 고친다.

## 명령

```sh
node ui-contract/scripts/strings.mjs --check     # 문구 계약
node ui-contract/scripts/check-tokens.mjs        # tokens.json ↔ tokens.css(블록·값·@property)·motion.js·블러 반경
./gradlew generateUiContract                     # Kotlin·Compose 리소스 생성, 두 번 실행해도 같은 바이트
pnpm -C web test:gen                             # 웹 CSS 생성 결정성·디자인 값·스프링 일치, strings.json 규칙
```
