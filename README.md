# 춘천버스 위젯

춘천 시내버스 도착 정보를 홈 화면 위젯과 지도 앱으로 보는 안드로이드 앱입니다. 갤럭시 워치 앱도 함께 있습니다.

## 설치

[최신 릴리스](https://github.com/Cheongsagwa/Bus_Widget/releases/latest)에서 APK 를 받아 설치합니다.
처음 한 번만 직접 설치하면, 그다음부터는 앱이 새 버전을 알려 주고 앱 안에서 바로 업데이트합니다
(설정 › 앱 정보 › 업데이트). 처음 업데이트할 때 '출처를 알 수 없는 앱' 허용을 한 번 묻습니다.

## 기능

- **홈 화면 위젯** — 정류장 1곳 + 고른 노선. 삼성 One UI 에서는 배경화면 블러, 투명도 4단계(99 · 70 · 35 · 0%).
  가장 투명한 단계에서는 삼성 앱처럼 배경화면 밝기에 맞춰 글자색이 바뀝니다.
- **지도** — 주변 정류장, 정류장별 도착 정보, 노선 경로와 버스 위치. 노선 위 정류장을 누르면 그 정류장으로 이동.
- **시간표** — 기점 시간표와 과거 도착 기록(어제 · 그저께 · 3일 전, 즐겨찾기한 노선만).
- **즐겨찾기** — 정류장 · 노선 · 경로(노선 + 타는 곳 + 내리는 곳). 네이버 로그인으로 기기 간 동기화.
- **승하차 알람** — 버스가 가까워지면 알림, 내릴 정류장이 가까워지면 GPS 로 알림. 음성 안내 · 잠금화면 실시간 알림 · 워치 알림.
- **지역 선택** — 도 → 시 순서로 고릅니다 (TAGO 를 지원하는 도시).

## 빌드

Android Studio 로 이 폴더를 열고 빌드합니다. 키는 프로젝트 최상위 `local.properties` 에 넣습니다 (git 에 올라가지 않음).

| 키 | 용도 |
| --- | --- |
| `tago.service.key` | [공공데이터포털](https://www.data.go.kr) TAGO 버스 API 인증키 |
| `naver.map.client.id` | 네이버 지도 SDK |
| `naver.client.id` · `naver.client.secret` | 네이버 로그인 |
| `sync.url` | 즐겨찾기 동기화 서버 주소 (`sync-server/`) |
| `release.store.file` · `release.store.password` · `release.key.alias` · `release.key.password` | 배포용 서명 |

```bash
./gradlew :app:assembleRelease
```

| 항목 | 값 |
| --- | --- |
| minSdk / targetSdk | 26 / 37 (워치 30 / 36) |
| AGP / Gradle | 9.4.1 / 9.6.0 |
| Kotlin | 2.4.20 (Compose) |

버전은 `version.properties` 한 곳에서만 고칩니다 (폰 · 워치 공통).

## 릴리스

태그 `v<버전>` 으로 GitHub 릴리스를 만들고 배포용 키로 서명한 폰 APK 를 첨부합니다.
앱은 태그가 지금 버전보다 높을 때만 업데이트를 띄웁니다. 첨부 파일 이름은 영문으로 하고,
이름에 `wear` 가 들어간 파일은 워치용으로 보고 건너뜁니다.

## 폴더

| 폴더 | 내용 |
| --- | --- |
| `app/` | 폰 앱 — 구조는 [ARCHITECTURE.md](ARCHITECTURE.md) |
| `wear/` | 갤럭시 워치 앱 |
| `sync-server/` | 즐겨찾기 동기화 · 과거 도착 기록 서버 (Cloudflare Workers) — [README](sync-server/README.md) |
| `HANDOFF.md` | 작업하면서 알게 된 주의할 점 |

## 쓰는 API

국토교통부 TAGO 버스 API(정류장 · 노선 · 도착 · 버스 위치)와 춘천시 BIS. 도시 코드 춘천 32010.
