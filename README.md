# backend

모두타 공공자전거 서비스 API

기능명세서, ERD, API 명세서, 디렉터리 설계는 [docs](docs/README.md)에 있습니다. AI 에이전트는 [AGENTS.md](AGENTS.md)를 먼저 읽고, AI 도구를 쓰는 팀원은 [AI 사용 규칙](docs/ai-usage.md)을 따릅니다.

공통 이슈·브랜치·커밋·PR 규칙은 [협업 가이드](https://github.com/MoDuTa/.github/blob/main/CONTRIBUTING.md)를 참고하세요.

## 로컬 실행

JDK 21과 Docker가 필요합니다. Gradle은 저장소의 `./gradlew`를 씁니다.

```bash
docker compose -f local/compose.yaml up -d
./gradlew :services:billing:bootRun
./gradlew :services:rental-regional:bootRun --args='--moduta.tenant-id=002'
```

- 서비스마다 포트는 [local/local.yaml](local/local.yaml)에 있습니다. 지역 서비스는 지자체 번호를 주지 않으면 `001`로 뜹니다.
- 필요한 서비스만 띄우면 됩니다. 테이블은 서비스가 뜰 때 자기 스키마에 만들어집니다.
- 서비스를 바로 부르려면 내부 토큰을 함께 보냅니다. 없으면 401입니다. 로컬 토큰은 [local/local.yaml](local/local.yaml)에 있습니다.
  `curl localhost:8205/me/... -H 'X-Internal-Service: gateway' -H 'X-Internal-Token: local-gateway-central' -H 'X-User-ID: ...' -H 'X-User-Role: CITIZEN'`
- 배포에서는 테이블을 Flyway 전용 Job이 만듭니다([디렉터리 설계](docs/백엔드_디렉터리_설계.md) 4.4). `local/init-schemas.sql`이 바뀌면 로컬 DB를 비우고 다시 띄워야 계정이 새로 만들어집니다.
- 로컬 DB를 비우려면 `docker compose -f local/compose.yaml down -v`를 돌립니다.

| 하려는 일 | 명령 |
|---|---|
| 서식 맞추기 | `./gradlew spotlessApply` |
| 빠른 시험(Docker 없이) | `./gradlew :services:billing:test` |
| PR 전 전체 확인(Docker 필요) | `./gradlew check` |
| Flyway 파일 이름과 순서 | `python3 scripts/check-flyway-files.py` |

## 협업과 검증

- 작업 브랜치 예시: `feat/rental`, `fix/12-return-status`. WBS 번호는 필수가 아닙니다
- PR 제목 예시: `feat: 대여 기능 추가`, `fix(auth): 만료 처리 수정`
- 작업 중 커밋 메시지는 강제 검사하지 않으며, Squash 최종 커밋에는 PR 제목을 사용합니다
- 이슈는 PR 본문에서 연결하고, WBS·Jira 링크는 필요한 경우 참고 정보로 적습니다
