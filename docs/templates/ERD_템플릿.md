# 서비스명 ERD

> 복사 후 예시 EX를 서비스 코드로 바꾸고 예시 테이블·행과 안내문을 교체합니다. 해당 사항이 없는 장은 이유를 적습니다. [공통 규격](../공통_API·DB규격.md) 7장과 10장을 따릅니다.

- 서비스와 담당 · 서비스명 / 담당자
- 기준 · 기능명세서 상대 링크 / 커밋 해시
- 배포와 소유 범위 · 중앙 또는 지역 / 스키마 / DB 계정

## 1. 전체 그림

같은 스키마의 물리 관계와 PK·FK를 표시합니다. 다른 서비스의 참조 ID는 3장에 원본을 표시합니다.

```mermaid
erDiagram
    example_request ||--o{ example_history : records
    example_request {
        varchar request_id PK
    }
    example_history {
        bigint history_id PK
        varchar request_id FK
    }
```

## 2. 테이블 목록

| 테이블 | 뜻 | 기능명세서 0.2 데이터 | 스키마 | 예상 건수와 근거 |
|---|---|---|---|---|
| example_request | 요청 원본 | 요청 | central_example | 일 요청 수 × 보존 일수 |
| example_history | 상태 변경 이력 | 처리 이력 | central_example | 요청 수 × 평균 전이 수 |

## 3. 테이블 정의

### 3.1 example_request

테이블마다 이 절을 복사합니다. 공통 시각 컬럼과 실제 사용 기능을 포함합니다.

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| request_id | varchar(40) | N | 없음 | 발급한 요청 번호 | F-EX-01 요청 등록 |
| status | varchar(20) | N | 'PENDING' | 현재 상태 | F-EX-01 요청 등록 |
| created_at | timestamptz | N | now() | 생성 시각 | 공통 |
| updated_at | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | pk_example_request | request_id | 요청 식별 | D-EX-01 |
| FK | 해당 시 작성 | 같은 스키마의 부모 키와 삭제 규칙 | 참조 무결성 | 결정 번호 |
| UNIQUE | 해당 시 작성 | 업무 키와 적용 범위 | 동시 중복 방지 | 결정 번호 |
| CHECK | ck_request_status | status IN ('PENDING','DONE') | 허용된 상태만 저장 | D-EX-01 |
| INDEX | ix_request_status | status, created_at | 상태별 시간순 조회 | D-EX-01 |

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| status | PENDING | 처리 중 | R-EX-01 |
| status | DONE | 완료 | R-EX-01 |

## 4. 다른 서비스의 사본

| 사본 테이블 | 원본 서비스·ID | 수신 이벤트·초기 조회 | 버전 컬럼과 비교 범위 | 누락 대조 기능 |
|---|---|---|---|---|
| 작성 | 작성 | 작성 | 작성 | 작성 |

## 5. 공통 테이블

[공통 테이블 정의](../공통_API·DB규격.md#10-공통-테이블)를 참조합니다.

| 테이블 | 사용 여부 | 적용 업무 또는 대체 제약 |
|---|---|---|
| outbox_event | 선택 | 발행 이벤트와 함께 저장하는 업무 |
| processed_event | 선택 | 수신 이벤트 또는 업무별 유일 제약 |
| idempotency_key | 선택 | 변경 API 또는 업무 번호 제약 |

## 6. 보존과 삭제

| 테이블 | 보존 시작점·기간 | 만료·탈퇴·철거 처리 | 근거 |
|---|---|---|---|
| 작성 | 작성 | 작성 | 결정 번호 |

## 7. 미정

| 질문 | 영향받는 테이블·계약 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| 작성 | 작성 | 작성 | 작성 |
