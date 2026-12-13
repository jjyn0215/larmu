# 0001. 결정은 ADR로, 기록은 작업 기록으로, 할 일은 TASKS.md로

- 상태: 채택
- 날짜: 2026-12-14

## 맥락

README가 1,130줄로 커지면서 작업 기록과 “문서와 다른 결정”이 한곳에 섞였다. 지금 유효한 결정과 이미 뒤집힌 결정을 가려 읽기 어려웠고,
여러 에이전트(Claude, Codex, Gemini)가 같은 저장소 규칙을 읽어야 한다.

## 결정

- 지금 유효한 결정은 `docs/adr/NNNN-<slug>.md`에 짧은 MADR(상태, 날짜, 맥락, 결정, 결과, 출처)로 쓴다. 색인은 [README](README.md).
- 결정을 바꿀 때는 기존 ADR 본문을 고치지 않고 새 ADR을 쓴다. 기존 ADR은 상태만 `대체됨(→ NNNN)`으로 바꾼다. 조용히 뒤집지 않는다.
- 이미 뒤집힌 결정은 ADR로 만들지 않고 작업 기록에만 남긴다.
- PRD가 기준이다. ADR은 PRD와 다르게 정한 것, PRD가 정하지 않은 것, 저장소 운영 규칙과 그 이유를 담는다. 규칙 문구의 원본은 AGENTS.md다.
- 작업 기록(시간순)은 [`docs/worklog.md`](../worklog.md), 결정 대기·진행 중·사용자 할 일은 저장소 최상위 [`TASKS.md`](../../TASKS.md), 릴리스는 [`CHANGELOG.md`](../../CHANGELOG.md).
- 에이전트 지침은 AGENTS.md 하나다. 루트가 허브이고 하위 폴더의 AGENTS.md(`web/`, `desktopApp/`)가 그 폴더 안에서 더 구체적이다. CLAUDE.md·GEMINI.md는 만들지 않는다(쓰는 도구들이 AGENTS.md를 읽는다).

## 결과

- README는 사람이 처음 읽는 짧은 소개가 되었다. 옛 본문은 순서와 날짜 그대로 `docs/worklog.md`로 옮겼다.
- 새 결정이 나면 ADR, 작업 기록, TASKS.md를 함께 고친다(AGENTS.md 규칙).

## 출처

- 사용자 결정 2026-12-14(유효한 결정만 ADR로, 권장안 (1)), `TASKS.md`로 이동과 `docs/worklog.md` 이름(같은 날 사용자 결정)
- 브랜치 `docs-structure`
