# 모두타 백엔드 설계 문서

모두타는 여러 지자체가 함께 쓰는 공공자전거 서비스입니다. 이 폴더(`docs/`)가 백엔드 설계 문서의 **원본**입니다. 12/22에 예전 문서 저장소에서 옮겨 왔습니다. 문서는 여기서만 고치고, Discord에는 파일 대신 링크를 올립니다.

코드의 폴더 구조와 이름 규칙은 [디렉터리 설계](백엔드_디렉터리_설계.md)에, 여러 서비스에 걸친 결정의 과정은 [결정 기록](결정_기록.md)에 있습니다. 인프라팀에 주는 비밀값, Kafka 권한, 작업 시각은 [인프라 전달 목록](인프라_전달_목록.md)에 있습니다.

## 설계 시작하기

1. [공통 설계 문서](공통_설계문서.md) 3장에서 데이터 소유자를, 10장에서 연동 상대를 확인합니다.
2. [API·DB 공통 규격](공통_API·DB규격.md)의 자료형과 경로를 적용합니다. 기능명세서 0.2에서 ERD를, 0.6과 부록 B.4에서 API·이벤트 목록을 도출합니다.
3. 아래 템플릿을 서비스 폴더에 복사합니다. 계약과 데이터 구조에 영향을 주는 미정 사항을 먼저 정리하고 해당 서비스의 진행 상태와 링크를 갱신합니다.

| 문서 | 파일 이름 | 작성 기준 |
|---|---|---|
| [기능명세서](기능명세서_템플릿.md) | `<Service>_기능명세서.md` | 공통 설계 12장 |
| [ERD와 테이블 정의서](templates/ERD_템플릿.md) | `<Service>_ERD.md` | 공통 규격 7·10장 |
| [API와 Kafka 이벤트](templates/API명세서_템플릿.md) | `<Service>_API명세서.md` | 공통 규격 8장 |

## 서비스별 진행 현황

‘작성됨’은 초안이 있는 상태입니다. 검토 중인 문서는 검토를 마친 뒤 ‘완료’로 바꿉니다. 규성 담당 ERD는 12/19에 초안과 SQL을 함께 만들었고 PostgreSQL 16에서 실행을 확인했습니다. rental은 지역과 중앙의 SQL이 따로입니다. 예측·현장 작업·마일리지의 AI 의존 항목은 각 명세 5.2를 확인합니다.

| 서비스 | 담당 | 기능명세서 | ERD | API 명세서 |
|---|---|---|---|---|
| payment | 규성 | [작성됨](payment/Payment_기능명세서.md) | [검토 중](payment/Payment_ERD.md) · [SQL](payment/Payment_ERD.sql) | [초안](payment/Payment_API명세서.md) |
| billing | 규성 | [작성됨](billing/Billing_기능명세서.md) | [검토 중](billing/Billing_ERD.md) · [SQL](billing/Billing_ERD.sql) | [초안](billing/Billing_API명세서.md) |
| rental | 규성 | [작성됨](rental/Rent_기능명세서.md) | [검토 중](rental/Rent_ERD.md) · [SQL](rental/Rent_ERD.sql) · [중앙 SQL](rental/Rent_Central_ERD.sql) | [초안](rental/Rent_API명세서.md) |
| mileage | 창일 | [작성됨](mileage/Mileage_기능명세서.md) | [검토 중](mileage/Mileage_ERD.md) · [SQL](mileage/Mileage_ERD.sql) | [초안](mileage/Mileage_API명세서.md) |
| settlement | 규성 | [작성됨](settlement/Settlement_기능명세서.md) | [검토 중](settlement/Settlement_ERD.md) · [SQL](settlement/Settlement_ERD.sql) | [초안](settlement/Settlement_API명세서.md) |
| report | 창일 | [작성됨](report/Report_기능명세서.md) | [검토 중](report/Report_ERD.md) · [SQL](report/Report_ERD.sql) | [초안](report/Report_API명세서.md) |
| field-ops | 예림 | [작성됨](field-ops/FieldOps_기능명세서.md) | [검토 중](field-ops/FieldOps_ERD.md) · [SQL](field-ops/FieldOps_ERD.sql) | [초안](field-ops/FieldOps_API명세서.md) |
| statistics | 예림 | [작성됨](statistics/Statistics_기능명세서.md) | [검토 중](statistics/Statistics_ERD.md) · [SQL](statistics/Statistics_ERD.sql) | [초안](statistics/Statistics_API명세서.md) |
| gateway | 한일 | [작성됨](gateway/Gateway_기능명세서.md) | 해당 없음(DB 없음) | [초안](gateway/Gateway_API명세서.md) |
| simulator | 규성 | [작성됨](simulator/Simulator_기능명세서.md) | [검토 중](simulator/Simulator_ERD.md) · [SQL](simulator/Simulator_ERD.sql) | [초안](simulator/Simulator_API명세서.md) |
| prediction | 규성 | [작성됨](prediction/Prediction_기능명세서.md) | [검토 중](prediction/Prediction_ERD.md) · [SQL](prediction/Prediction_ERD.sql) | [초안](prediction/Prediction_API명세서.md) |
| account | 한일 | [작성됨](account/Account_기능명세서.md) | [작성됨](account/Account_ERD.md) · [SQL](account/Account_ERD.sql) | [초안](account/Account_API명세서.md) |
| tenant | 한일 | [작성됨](tenant/Tenant_기능명세서.md) | [작성됨](tenant/Tenant_ERD.md) · [SQL](tenant/Tenant_ERD.sql) | [초안](tenant/Tenant_API명세서.md) |
| policy | 한일 | [작성됨](policy/Policy_기능명세서.md) | [작성됨](policy/Policy_ERD.md) · [SQL](policy/Policy_ERD.sql) | [초안](policy/Policy_API명세서.md) |
| notification | 한일 | [작성됨](notification/Notification_기능명세서.md) | [작성됨](notification/Notification_ERD.md) · [SQL](notification/Notification_ERD.sql) | [초안](notification/Notification_API명세서.md) |
| bike | 환우 | [작성됨](bike/Bike_기능명세서.md) | [작성됨](bike/Bike_ERD.md) · [SQL](bike/Bike_ERD.sql) | [작성됨](bike/Bike_API명세서.md) |
| station | 환우 | [작성됨](station/Station_기능명세서.md) | [작성됨](station/Station_ERD.md) · [SQL](station/Station_ERD.sql) | [작성됨](station/Station_API명세서.md) |
| integration | 환우 | [작성됨](integration/Integration_기능명세서.md) | [작성됨](integration/Integration_ERD.md) · [SQL](integration/Integration_ERD.sql) | [작성됨](integration/Integration_API명세서.md) |

## 고치는 규칙

| 고칠 문서 | 방법 |
|---|---|
| 내 서비스의 명세 | PR을 올리고 승인 1명을 받아 반영 |
| 다른 사람의 명세 | 고치지 않고 담당자에게 요청 |
| 공통 문서 2개와 템플릿 | PR을 올리고 4명 모두의 확인을 받은 뒤 반영 |

### GitHub 웹에서 고치는 방법

1. 문서를 열고 오른쪽 위의 연필 모양을 누릅니다.
2. 내용을 고치고 **Commit changes**를 누릅니다.
3. 무엇을 바꿨는지 한 줄로 적습니다. 예: `docs(station): 비콘 확인 방법 수정`
4. **Create a new branch**를 골라 `develop`으로 PR을 만듭니다. PR 제목도 3번 형식으로 적습니다.

Gateway 명세나 API 명세서의 호출자를 고쳤으면 저장소 맨 위에서 `python3 scripts/check-gateway-roles.py`를 돌립니다.

예를 들어 결제 API는 `docs/payment/Payment_API명세서.md`에 작성합니다.

## 올리지 않는 것

비밀번호, 토큰, 인증 키, `.mcp.json`, `.env`는 올리지 않습니다. 실수로 올렸으면 파일을 지우는 것만으로는 부족하니 **그 키를 바로 새로 발급**합니다.
