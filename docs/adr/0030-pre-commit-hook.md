# 0030. 커밋 전 훅은 몇 초짜리 검사만

- 상태: 채택
- 날짜: 2026-12-21

## 맥락

무거운 검증은 CI가 한다([0008](0008-ci-on-github-actions.md)). 그 사이 문구·토큰처럼 몇 초면 잡히는 실수는 push 뒤 CI에서야 드러났고,
개인정보와 비밀 파일은 push 도구([0007](0007-public-repo-and-push.md))가 push 때에야 막았다. 경로나 작성자에 든 패턴은 `<redacted>`로 바꿀 수 없어 그때는 로컬 이력을 고쳐야 한다.

## 결정

- 훅은 저장소 안 `tools/hooks/pre-commit`(본문 `precommit.py`)에 둔다. `tools/hooks/install.sh`가 `core.hooksPath=tools/hooks`를 공유 설정에 한 번 넣는다.
  상대 경로라 worktree마다 자기 `tools/hooks`를 돌리고, 훅이 아직 없는 브랜치에서는 아무것도 돌지 않는다.
- 스테이징된 내용(git이 훅에 주는 인덱스)을 본다. 작업 트리는 보지 않고, 저장소에는 아무것도 쓰지 않는다.
- 모든 커밋: 개인정보 패턴(추가된 줄, 새 경로, 작성자·커미터), 비밀 파일(`git add -f`), gitleaks, JSON·Python·셸 문법, 남은 충돌 표시.
  패턴 읽기와 비밀 구역 판정은 `tools/push_check.py` 코드를 그대로 쓴다.
- 경로에 따라서만: 문구(`strings.mjs --check`), 토큰(`check-tokens.mjs`, `check-b2-tokens.mjs`), B2 CSS(`lint-b2.mjs`), fixtures(`reference.py`).
  인덱스에서 필요한 파일만 `/tmp`에 풀어 돌린다. Gradle·vitest·e2e는 넣지 않는다.
- 출력에는 파일 이름과 줄 번호만 낸다. 패턴과 맞은 글은 내지 않고, 경로에 패턴이 있으면 경로도 내지 않는다.
  패턴 파일이 없거나 패턴이 없으면 경고만 하고 통과시킨다(push 도구가 막는다). push 도구가 거부할 파일(권한 등)은 막는다.
- gitleaks는 8.30.1로 고정한다. `get-gitleaks.sh`에 적은 SHA-256(릴리스 체크섬 파일과 대조함)과 맞을 때만 `~/.local/bin`에 설치한다(sudo 없음). 설치돼 있지 않으면 건너뛴다.
  예외 경로는 `.gitguardian.yaml`과 같게 둔다(`.gitleaks.toml`, `tools/hooks/test.sh`가 비교).
- 우회(`git commit --no-verify`)는 AGENTS.md에만 적는다. 사용자가 급할 때만 쓰고, 에이전트는 쓰지 않는다.
- CI는 checks 잡에서 훅 시험(`tools/hooks/test.sh`, gitleaks 포함)만 돌린다. 저장소를 훑는 gitleaks 잡은 두지 않았다
  (공개 저장소는 GitGuardian이 이미 보고, push 뒤 검사는 공개를 막지 못한다. [TASKS.md](../../TASKS.md) 결정 대기).

## 결과

- 평소 커밋은 0.3~0.5초 늘어난다(LXC 측정).
- 새 계약 파일이나 검사 스크립트가 생기면 `precommit.py`의 `TRIGGERS`·`READS`에 더하고 `test.sh`에 경우를 더한다.
- 커밋 메시지는 보지 않는다. push 도구가 메시지의 패턴을 `<redacted>`로 바꾼다.

## 출처

- 사용자 지시 2026-12-21(커밋 전 가벼운 검사), [작업 기록](../worklog.md) 「커밋 전 훅」
