# 공식 Android Emulator 컨테이너 — M2 사전 증거

목적: Direct Boot·PIN 잠금화면·API별 FGS 정책을 공식 에뮬레이터로 확인한다. M0 완료 후 이 항목들은 M2 완료 조건이며,
여기 결과는 **M2 사전 증거**일 뿐 완료 증거가 아니다. 실제 소리/진동 출력과 OEM 동작은 검증하지 않았다.
호스트: 10.0.11.3(Proxmox KVM 게스트, Intel N100 4코어, 7.2GiB, 중첩 VT-x+EPT, Ubuntu 26.04, Docker 29.8.1).
APK: 작업 트리 debug 빌드 스냅샷 `/tmp/letsalarm-emu-apk/use-exact.apk` SHA256 `5e4e64d2…`(리뷰 반영 빌드, Gradle 재실행 없음).

## 1단계 (KVM 가속) — 요약

`emulator -accel-check` → `KVM (version 12) is installed and usable`. API35 google_apis는 에뮬레이터가 게스트 RAM을
2560MB로 강제(`Increasing RAM size to 2560MB`)해 3GiB 상한에서 부팅 중 OOM → 2단계에서 상한 4GiB·redroid 중지로 해결.

## 2단계 결과 (2026-10-15, 사용자 승인: 시험 중 redroid 중지, 4GiB/CPU2, builder prune 1회)

| API(이미지) | 첫 부팅 / 재부팅 | FBE | FGS 타입(진동/소리) | PIN 잠금+화면 OFF FSI | Direct Boot(첫 해제 전) | 잠금 해제 후 |
|---|---|---|---|---|---|---|
| 35 (google_apis r09) | 68s / 50~54s | file·encrypted | 0x400 / 0x402 ✅ | ✅ 울림 Activity가 잠금화면 위 포커스(14.5s) | ✅ LOCKED_BOOT 수신→DE에서 같은 UTC 재예약→잠금 상태 41ms 발화, alarm 경로 FGS 0x400, 화면 켜짐·UI(13.0s)·알림 있음 | ✅ BOOT_COMPLETED·RECONCILE_EMPTY, 중복 울림 0 |
| 34 (r14) | 68~69s / 44s | file·encrypted | 0x400 / 0x402 ✅ | ✅ 11.3s | ✅ 16ms 발화, UI 12.8s, 알림 있음 | ✅ 동일 |
| 33 (r17) | 84s / 53s | file·encrypted | **0 / 0x2 ✅(systemExempted 미사용)** | △ UI 13.2s로 표시, 단 발화 57.7s 지연 | ✅ 3ms 발화, UI 11.5s, 알림 있음 | △ 해제됨, BOOT_COMPLETED 35s 내 미수신(미확인) |
| 29 (r13) | 29s / — | file·encrypted | **0 / 0x2 ✅** | ✗ 미검증(잠금 조건 미성립) | ✗ 미검증(사전 `am start -W` 90s 정지) | — |

- 증거: `evidence/emulator-api{35,34,33,29}-2026-10-15-run*/`(results.json·events.jsonl·스크린샷·keyguard/notification/services 발췌·run.log).
  표의 판정은 마지막 유효 실행 기준: 35=`run3`(+정책은 `run1/run2`), 34=`run3`(+정책 `run1`), 33=단일, 29=`run1`(정책·FBE).
- 화면 켜짐 상태 Direct Boot(API35 `run2`): 재예약·35ms 발화는 통과, UI/알림 판정은 아래 측정 오류로 무효.

### 측정 정정·주의 (판정에 반영)

1. **짧은 울림 시간 오류**: 초기 실행은 울림 6~8초였고 알림/UI를 발화 약 10초 뒤 확인해 "첫 해제 전 알림·UI 없음"으로 보였다.
   중첩 에뮬레이터의 SystemUI가 FSI 표시까지 11~15초 걸려서 생긴 오류다. 울림 60초+울림 중 캡처로 재측정해 정상 표시를 확인했다.
   그 사이 세운 "해제 전 알림 권한 미적용" 가설은 철회한다(`run1`/`run2` 결과는 기록만 남김).
2. **OOM**: 한 컨테이너에서 게스트 재부팅을 2회 하면 4GiB 상한에서 emulator가 OOM 종료됐다(API35 run2, API34 run2).
   이후 API마다 새 컨테이너·재부팅 1회로 운영했다. 가드 하한(가용 1.5GiB)은 한 번도 넘지 않았다(최저 1.77GiB).
3. **지연 발화**: API33/29는 첫 부팅 직후 부하 구간에서 14.6s/19.6s/57.7s 지연이 있었고, 재부팅 뒤 Direct Boot 발화는 3ms였다.
   중첩 KVM·2코어 부하 영향으로 보며 정시 KPI(실기기) 근거로 쓰지 않는다.
4. **API29**: 이미지 기본값이 잠금화면 비활성(`locksettings get-disabled`=true)이었다. `set-disabled false`를 추가해 재시도했지만
   SLEEP 뒤 잠금 상태가 확인되지 않았고, Direct Boot 사전 `am start -W`가 90초 동안 끝나지 않아 잠금/Direct Boot는 미검증으로 남겼다.
5. FSI 표시 11~15초와 API33/29 지연은 에뮬레이터 성능 수치이며, 실제 단말의 5초 KPI와 비교하지 않는다.

### M2로 넘길 확인 사항

- API29~32 잠금/Direct Boot(실기기 또는 하네스 수정), API33 해제 후 BOOT_COMPLETED/USER_UNLOCKED 지연·대사(main RecoveryReceiver의 USER_UNLOCKED 경로 포함).
- 실제 소리·진동, OEM 절전, 잠금 상태 FSI 표시 시간(실기기), 동시 알람.

## 자원·정리

| 항목 | 시작 전(redroid 실행) | 시험 중 최저 | 끝(redroid 재시작) |
|---|---|---|---|
| VM MemAvailable | 5.32GiB | 1.77GiB(API34 OOM 직전), 가드 미발동 | 4.84GiB |
| 루트 디스크 여유 | 12GiB(빌드 캐시 7.16GB 포함) → prune 후 16GiB | 10.1GiB; API33 압축 해제 직후 7.5GiB에서 가드가 즉시 중단 | 16GiB |

- `docker builder prune -af` 1회(이번 빌드 캐시 12건, 모두 11:31~11:33 UTC 생성분만 존재). 다른 prune 없음.
- API33 `system.img`는 압축 해제 시 0 블록 포함 8.1GB → `fallocate --dig-holes`로 실점유 2.9GB(SHA1 동일)로 줄인 뒤 재개.
- 남김: `letsalarm-emu:api35-google_apis-r09` 7.24GB(+`debian:bookworm-slim` 116MB), `~/letsalarm-emu`(스크립트·가드 로그).
  API34/33/29 시스템 이미지는 시험 후 삭제. 시험 컨테이너 0개, 5557 리스닝 없음.
- redroid: 11:48 UTC 중지(SIGTERM 무시로 30초 후 종료) → 13:24 UTC 재시작. Asia/Seoul·auto_time_zone=1·deviceidle 비활성·Awake·우리 패키지/알람 0 확인.

## 재현

파일: [emulator/](emulator/) (`Dockerfile`, `api35.ini`, `config.ini`, `entrypoint.sh`, `run-api.sh`, `start-api.sh`, `fetch-sysimg.sh`, `guard.sh`, `smoke.sh`),
프로브: [scripts/emulator_probe.py](scripts/emulator_probe.py)(redroid_probe.Probe 재사용).

```bash
# 호스트(test, docker 그룹): ~/letsalarm-emu 에 emulator/ 내용 복사 후
docker build -t letsalarm-emu:api35-google_apis-r09 ~/letsalarm-emu        # 1회
~/letsalarm-emu/fetch-sysimg.sh 34 x86_64-34_r14.zip e0f6c9a0691aa27bd597d0deb1bcfdc943ac8ca7   # 35는 이미지에 포함
EMU_RAM_MB=2048 ~/letsalarm-emu/start-api.sh 34      # 4GiB/2CPU, 10.0.11.3:5557(LAN 전용), guard 동반
# LXC: 컨테이너당 재부팅 1회 이하
python3 -I docs/spikes/scripts/emulator_probe.py <out> /tmp/letsalarm-emu-apk 34 <start-epoch-ms> lock,off
docker stop letsalarm-emu-api34 && docker rm letsalarm-emu-api34 && rm -rf ~/letsalarm-emu/sysimg/android-34
```

시스템 이미지(Google sys-img2-3.xml, 2026-10-15): 34 `x86_64-34_r14.zip`, 33 `x86_64-33_r17.zip`(`2b96f5bd…`),
29 `x86_64-29_r13.zip`(`50c2953a…`). 모두 android-sdk-license.
