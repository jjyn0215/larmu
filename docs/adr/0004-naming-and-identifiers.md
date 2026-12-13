# 0004. 이름 Larmu와 식별자

- 상태: 채택
- 날짜: 2026-10-21(이름), 2026-10-22(rename 범위)

## 맥락

작업명 Let’s alarm(`dev.letsalarm`)은 임시였다. 이름 후보 조사(docs/naming)에서 Larmu를 골랐고, 한글 표기 ‘라무’는 다른 회사의 등록 상표·캐릭터와 겹친다.
저장된 데이터와 이어진 식별자는 바꾸면 깨진다.

## 결정

- 앱 이름은 `Larmu`, 영문 표기만 쓴다(한글 표기 없음).
- Kotlin 패키지는 Android뿐 아니라 shared 전체와 server까지 `app.larmu.*`(전체 rename, 계획서 권장안 “Android만”과 다름).
  applicationId `app.larmu`(debug `app.larmu.debug`), Gradle `rootProject.name` `larmu`.
- 도메인은 `larmu.app`, 초대 링크는 `https://larmu.app/invite#<token>`(토큰은 fragment라 요청과 `Referer`에 실리지 않는다).
- 바꾸면 데이터나 호환이 깨지는 값은 그대로 둔다: 회차 ID UUIDv5 namespace와 `planAlgorithmVersion`, 서버 DB와 Compose 프로젝트 `letsalarm`·`~/letsalarm`,
  Firebase 프로젝트 ID. 애매하면 유지 쪽이다.

## 결과

- 문구는 `{app}` 치환 없이 Larmu로 적는다([0006](0006-ui-contract.md)).
- 운영 경로와 VM의 프로젝트 이름은 옛 이름 그대로라 문서에 두 이름이 함께 나온다.

## 출처

- PRD 개정 6, [worklog](../worklog.md) 「Larmu rename」, docs/m4-m5-plan.md 5.2 D1, docs/naming/
- 첫 커밋 `6099b941`(rename 포함)
