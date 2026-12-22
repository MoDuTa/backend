# backend

모두타 공공자전거 서비스 API

기능명세서, ERD, API 명세서, 디렉터리 설계는 [docs](docs/README.md)에 있습니다. AI 에이전트는 [AGENTS.md](AGENTS.md)를 먼저 읽고, AI 도구를 쓰는 팀원은 [AI 사용 규칙](docs/ai-usage.md)을 따릅니다.

공통 이슈·브랜치·커밋·PR 규칙은 [협업 가이드](https://github.com/MoDuTa/.github/blob/main/CONTRIBUTING.md)를 참고하세요.

## 협업과 검증

- 작업 브랜치 예시: `feat/rental`, `fix/12-return-status`. WBS 번호는 필수가 아닙니다
- PR 제목 예시: `feat: 대여 기능 추가`, `fix(auth): 만료 처리 수정`
- 작업 중 커밋 메시지는 강제 검사하지 않으며, Squash 최종 커밋에는 PR 제목을 사용합니다
- 이슈는 PR 본문에서 연결하고, WBS·Jira 링크는 필요한 경우 참고 정보로 적습니다
