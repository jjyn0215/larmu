# 0026. Linux 배포: 서명한 apt·rpm 자체 저장소

- 상태: 채택
- 날짜: 2026-12-09

## 맥락

AppImage는 시스템에 등록되지 않고 시스템 업데이트에도 나오지 않는다. 알람 앱은 옛 버전이 남으면 위험하다.

## 결정

- 주력은 `https://larmu.app/apt`와 `https://larmu.app/rpm` 자체 저장소이고 GPG RSA 4096 키 하나로 서명한다.
- 첫 설치 패키지(deb, rpm)가 저장소와 키를 설치당 한 번 등록하고 제거 때 지운다. 사용자가 지운 설정은 업그레이드 때 되살리지 않는다.
- 앱은 패키지 설치본에서만 하루 한 번 `/updates/linux.json`을 읽어 “새 버전이 있어요”를 보인다.
- AppImage는 저장소를 쓰지 못하는 배포판을 위한 보조다.
- 서명 비밀 키는 LXC `~/.larmu-signing/`에만 둔다(git과 VM에 두지 않음, 백업은 사용자 몫). 저장소에는 최근 3개 버전을 둔다. 한 번 낸 버전은 다시 쓰지 않는다.

## 결과

- 저장소 반영은 `deploy/linux-repo/publish.sh`와 `vm-sync.sh`, 검증은 `test-publish.sh`와 `check-clients.sh`(desktopApp/AGENTS.md).
- 첫 운영 배포는 2026-12-09(데스크톱 0.1.1, deploy/README.md 운영 기록 (15)).

## 출처

- docs/m10-linux-plan.md 6.1, deploy/README.md “Linux 저장소”, [worklog](../worklog.md) 「M10 Linux 데스크톱」의 저장소 항목
- 커밋 `8aba48d6`(linux-repo), `72da5faf`(0.1.1)
