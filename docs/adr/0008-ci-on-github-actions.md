# 0008. 무거운 검증은 GitHub Actions에서

- 상태: 채택
- 날짜: 2026-12-13

## 맥락

LXC 자원은 늘릴 수 없고 디스크가 자주 찬다. 빌드와 테스트를 메모리 때문에 순차로 돌려 전체 검증이 오래 걸렸다.

## 결정

- 무거운 검증(Gradle 전체, shared UI desktopTest, e2e, docker build, 패키징)은 커밋 → `tools/push-branch.sh <branch>` → `tools/ci-status.sh <branch>` → 초록이면 병합한다.
- `.github/workflows/ci.yaml`이 AGENTS.md 검증 목록 전부를 모든 브랜치 push마다 병렬로 돌린다. `ci-status.sh`는 그 브랜치 그 커밋의 실행만 보고, 종료 0은 `CI`가 돌았고 모두 초록일 때만이다.
- 가벼운 검사(문구·토큰 스크립트, vitest 일부, 단일 테스트 클래스)는 로컬에서 바로 한다.
- 로컬 `larmu-heavy`는 CI에서 못 하는 것(실기기·에뮬레이터 APK, 패키지 설치 시험, 서버 운영 검증)에만 쓴다.
- 데스크톱 패키지는 별도 `package.yaml`(수동, `v*` 태그, `desktopApp`·`deploy/linux-repo` 변경 때).

## 결과

- Gradle 빌드 캐시로 입력이 같은 테스트는 FROM-CACHE로 끝난다. 의심되면 `build_cache=false`로 다시 돌린다.
- 보고에는 CI run 링크와 결과를 로컬 결과와 나눠 적는다. 병합 뒤 원격 작업 브랜치는 `--delete`로 지운다.

## 출처

- AGENTS.md “CI 검증 흐름”, 커밋 `ecf7da69`·`b616898f`·`133c0b2e`
