# Notification ERD

- 담당 · 한일 / 중앙 `central_notification` / 전용 계정 `central_notification_app` (인프라에서 권한 구성)
- 기준 · [Notification 기능명세서](./Notification_기능명세서.md) · `837c59e` 및 12/23 시민 계정 보안 알림 변경(D-NTF-51) / [공통 규격](../공통_API·DB규격.md) / [공통 설계](../공통_설계문서.md)
- [실행 SQL](Notification_ERD.sql) · 원문 미정 사항과 물리 구현 선택은 검토안이다.

## 1. 전체 그림

실선은 부모 PK 전체가 자식 PK에 포함되는 식별 관계다. 점선은 비식별 관계다. 다른 서비스 ID는 논리 참조로 둔다. 공통 테이블은 5장에서 설명한다.

```mermaid
erDiagram
    app_preference {
        varchar account_id PK
        text device_id PK
    }
    push_registration {
        text device_id PK, FK
        varchar account_id FK
    }
    app_preference ||..o| push_registration : "기기설정"
    device_cursor ||--o| push_registration : "기기순서"
    session_block {
        varchar account_id PK
        varchar session_id PK
    }
    web_preference {
        varchar account_id PK
    }
    billing_operator {
        varchar account_id PK
    }
    field_assignment {
        varchar tenant_id PK
        varchar task_id PK
        varchar driver_id PK
    }
    billing_assignment {
        varchar task_id PK
    }
    notice {
        varchar notice_id PK
    }
    policy_receipt {
        varchar reservation_id PK
        varchar version_id PK
        bigint change_no PK
        varchar action PK
        varchar notice_id FK
    }
    notice |o..o{ policy_receipt : "게시결과"
    audience_source {
        varchar notice_id PK, FK
        varchar source_service PK
        text scope_key PK
    }
    notice ||--o{ audience_source : "제공범위"
    audience_batch {
        varchar notice_id PK, FK
        varchar source_service PK, FK
        text scope_key PK, FK
        integer batch_no PK
    }
    audience_source ||--o{ audience_batch : "수신묶음"
    audience_member {
        varchar notice_id PK, FK
        varchar account_id PK
        varchar source_service FK
        text scope_key FK
        integer batch_no FK
    }
    audience_batch ||..o{ audience_member : "최초포함"
    send_request {
        varchar request_id PK
        varchar notice_id FK
    }
    notice |o..o{ send_request : "공지원인"
    inbox_item {
        varchar notification_id PK
        varchar request_id FK
        varchar corrects_id FK
    }
    send_request ||..o| inbox_item : "저장"
    inbox_item |o..o{ inbox_item : "정정원본"
    read_receipt {
        varchar notification_id PK, FK
        varchar account_id PK
    }
    inbox_item ||--o{ read_receipt : "열람"
    web_connection {
        varchar connection_id PK
    }
    web_connection |o..o{ delivery : "최초접속"
    delivery {
        varchar delivery_id PK
        varchar request_id FK
        varchar connection_id FK
    }
    send_request ||..o{ delivery : "전달대상"
    delivery_attempt {
        varchar delivery_id PK, FK
        integer attempt_no PK
    }
    delivery ||--o{ delivery_attempt : "시도"
    device_cursor {
        text device_id PK
    }
    account_block {
        varchar account_id PK
    }
```

### 관계와 선택성

정방향은 부모 한 건에 대한 자식 수다. 최소 한 건인 경우 생성 트랜잭션이 책임진다. 복합 FK의 선택 컬럼이 NULL이면 링크가 없다. 모든 물리 FK의 삭제 규칙은 RESTRICT다.

| 부모 | 자식 | 정방향 | 역방향 | 형태 | 자식 → 부모 | 목적 |
|---|---|---|---|---|---|---|
| app_preference | push_registration | 0..1 | 1 | 비식별 | `account_id,device_id` → `account_id,device_id` | 기기설정 |
| device_cursor | push_registration | 0..1 | 1 | 식별 | `device_id` → `device_id` | 기기순서 |
| notice | policy_receipt | 0..N | 0..1 | 비식별 | `notice_id` → `notice_id` | 게시결과 |
| notice | audience_source | 0..N | 1 | 식별 | `notice_id` → `notice_id` | 제공범위 |
| audience_source | audience_batch | 0..N | 1 | 식별 | `notice_id,source_service,scope_key` → `notice_id,source_service,scope_key` | 수신묶음 |
| audience_batch | audience_member | 0..N | 1 | 비식별 | `notice_id,source_service,scope_key,batch_no` → `notice_id,source_service,scope_key,batch_no` | 최초포함 |
| notice | send_request | 0..N | 0..1 | 비식별 | `notice_id` → `notice_id` | 공지원인 |
| send_request | inbox_item | 0..1 | 1 | 비식별 | `request_id` → `request_id` | 저장 |
| inbox_item | inbox_item | 0..N | 0..1 | 비식별 | `corrects_id` → `notification_id` | 정정원본 |
| inbox_item | read_receipt | 0..N | 1 | 식별 | `notification_id` → `notification_id` | 열람 |
| send_request | delivery | 0..N | 1 | 비식별 | `request_id` → `request_id` | 전달대상 |
| delivery | delivery_attempt | 0..N | 1 | 식별 | `delivery_id` → `delivery_id` | 시도 |
| web_connection | delivery | 0..N | 0..1 | 비식별 | `connection_id` → `connection_id` | 팝업은 필수. 다른 채널은 없음 |

## 2. 테이블 목록

| 테이블 | 한 행의 뜻 | 명세 0.2 또는 보조 업무 | 스키마 | 예상 건수 산정 근거 |
|---|---|---|---|---|
| `app_preference` | 앱의 기기별 선택 | 수신설정 | central_notification | 계정·기기 조합 수 |
| `push_registration` | 유효 연결 | 기기등록 | central_notification | 등록 기기 수 |
| `session_block` | 종료 세션의 지연 등록 방지 제안 | 기기등록 | central_notification | 종료 처리 중인 세션 수 |
| `account_block` | 탈퇴 확정 계정의 지연 등록 방지 | 기기등록 | central_notification | 탈퇴 확정 계정 수 |
| `web_preference` | 웹 팝업 설정 | 수신설정 | central_notification | 관리자 개인별 최대 한 건 |
| `billing_operator` | 청구 담당자 사용 여부 | 청구담당자상태사본 | central_notification | 청구 담당 계정 수 |
| `field_assignment` | 현장 작업·기사별 순서 | 업무변경참조 | central_notification | 작업과 기사 조합 수 |
| `billing_assignment` | 청구 업무별 최신 배정 | 업무변경참조 | central_notification | 수신한 업무 수 |
| `notice` | 게시된 원문 한 건 | 공지 | central_notification | 게시·교체한 글 수 |
| `policy_receipt` | 예약별 요청 처리 이력 | 공지처리회신 | central_notification | 게시·내림 요청 누계 |
| `audience_source` | 제공처별 예상 묶음 | 공지대상묶음 | central_notification | 게시별 제공처 수 |
| `audience_batch` | 수신 묶음 확인 | 공지대상묶음 | central_notification | 도착한 묶음 수 |
| `audience_member` | 실제 영향받은 대상의 합집합 | 공지대상묶음 | central_notification | 공지별 고유 대상 수 |
| `send_request` | 원인과 수신 범위별 최초 요청 | 발송요청 | central_notification | 고유 발송 원인·대상 조합 수 |
| `inbox_item` | 수신 범위가 공유하는 표시 한 건 | 개인알림 | central_notification | 경보를 제외한 저장 성공 수 |
| `read_receipt` | 계정별 최초 열람 | 읽음기록 | central_notification | 읽은 계정·알림 쌍 |
| `delivery` | 실제 채널·수신지 단위 전달 | 전달기록 | central_notification | 채널별 시도 대상 수 |
| `delivery_attempt` | 외부 전송 시도 한 회 | 전달기록 | central_notification | 최초 및 재시도 합계 |
| `device_cursor` | 기기별 마지막 유효 등록 순서와 해제 표식(제안) | 기기등록 | central_notification | 최근 등록된 기기 수 |
| `web_connection` | 관리자 웹 최초 접속과 만료 | 웹 접속 | central_notification | 열린 화면과 정리 대기 접속 수 |

### 기능별 연결

| 기능 | 이름 | 데이터 연결 |
|---|---|---|
| [F-NTF-01](Notification_기능명세서.md#f-ntf-01--알림-수신-설정) | 알림 수신 설정 | app_preference, push_registration, web_preference, billing_operator, delivery, device_cursor |
| [F-NTF-02](Notification_기능명세서.md#f-ntf-02--내-알림-확인) | 내 알림 확인 | web_preference, billing_operator, field_assignment, billing_assignment, notice, send_request, inbox_item, read_receipt, delivery |
| [F-NTF-03](Notification_기능명세서.md#f-ntf-03--알림-저장-및-전송) | 알림 저장 및 전송 | app_preference, push_registration, session_block, account_block, web_preference, billing_operator, field_assignment, billing_assignment, notice, audience_source, audience_batch, audience_member, send_request, inbox_item, delivery, delivery_attempt, device_cursor, web_connection |
| [F-NTF-04](Notification_기능명세서.md#f-ntf-04--계정-이벤트에-따른-푸시-등록-정리) | 계정 이벤트에 따른 푸시 등록 정리 | app_preference, push_registration, session_block, account_block, delivery, device_cursor |
| [F-NTF-05](Notification_기능명세서.md#f-ntf-05--공지-게시열람삭제) | 공지 게시·열람·삭제 | notice, audience_source, audience_batch, audience_member, send_request, inbox_item, delivery |
| [F-NTF-06](Notification_기능명세서.md#f-ntf-06--약관정책-변경-공지-자동-게시내림) | 약관·정책 변경 공지 자동 게시·내림 | notice, policy_receipt |

## 3. 테이블 정의

¹ 숫자는 F-NTF- 접미사로 해당 데이터의 생성·조회·검증 범위다. ² D는 D-NTF- 접미사다. 결정은 업무 근거이며 물리 제약과 인덱스는 설계안이다. 생성·갱신 시각은 공통 규격 5장, 타입은 7.1을 따른다. 내부 이력 순번은 IDENTITY가 발급한다. 업데이트 시 공통 트리거가 updated_at을 기록한다.
F-NTF-03은 발신 관할을 알림함·읽음·전달·시도에 동일하게 적용한다. 청구 배정은 최신 순서만 반영하고 배정 해제·중지·꺼짐 때 기존 팝업을 닫는다. 재시도 직전 operator_popup_allowed와 실제 접속·권한을 모두 확인한다. F-NTF-06은 예약 단위로 PENDING 회신 기록을 선점하고 게시·내림 뒤 DONE으로 바꾼다. F-NTF-01·04는 세션 종료 표식과 기기 순서를 대조한다. 발송 전 Redis 동기 조회는 없다.

### 3.1 app_preference

앱의 기기별 선택<br>
F-NTF-01 · F-NTF-03 · F-NTF-04<br>
D-NTF-03 · D-NTF-04 · D-NTF-08

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `account_id` PK | varchar(40) | N | 없음 | Account 수신 계정 | 01·03·04 |
| `device_id` PK | text | N | 없음 | 앱 설치 식별값 | 01·03·04 |
| `choice` | varchar(32) | N | 없음 | 앱 수신 선택 | 01·03·04 |
| `os_permission` | varchar(32) | N | 없음 | 최근 OS 권한 | 01·03·04 |
| `revision` | bigint | N | 없음 | 기기 변경 순서 제안 | 01·03·04 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_app_preference` | `PRIMARY KEY (account_id,device_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_app_preference_choice` | `CHECK (choice IN ('UNSET', 'ON', 'OFF'))` | 허용된 코드만 사용 | D 03 · 구현 제안 |
| CHECK | `ck_app_preference_os_permission` | `CHECK (os_permission IN ('UNKNOWN', 'GRANTED', 'DENIED'))` | 허용된 코드만 사용 | D 03 · 구현 제안 |
| CHECK | `ck_app_preference_revision_range` | `CHECK (revision BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| INDEX | `ix_app_preference_device` | `(device_id)` | device_cursor가 없을 때 계정 전환을 포함해 기기별 최대 revision 조회 | D-NTF-03 · API-NTF-01~03 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| choice | UNSET | 미선택 | F 01·03·04 · 저장 코드 제안 |
| choice | ON | 켜짐 | F 01·03·04 · 저장 코드 제안 |
| choice | OFF | 꺼짐 | F 01·03·04 · 저장 코드 제안 |
| os_permission | UNKNOWN | 미확인 | F 01·03·04 · 저장 코드 제안 |
| os_permission | GRANTED | 허용 | F 01·03·04 · 저장 코드 제안 |
| os_permission | DENIED | 차단 | F 01·03·04 · 저장 코드 제안 |

### 3.2 push_registration

유효 연결<br>
F-NTF-01 · F-NTF-03 · F-NTF-04<br>
D-NTF-03 · D-NTF-04 · D-NTF-08 · D-NTF-35 · D-NTF-42

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `device_id` PK·FK | text | N | 없음 | 현재 기기 | 01·03·04 |
| `account_id` FK | varchar(40) | N | 없음 | 현재 계정 | 01·03·04 |
| `session_id` | varchar(40) | N | 없음 | Gateway 검증 세션 | 01·03·04 |
| `absolute_expires_at` | timestamptz | N | 없음 | 세션 절대 만료 | 01·03·04 |
| `token_key` | varchar(64) | N | 없음 | 토큰 중복 검색값 | 01·03·04 |
| `token_cipher` | bytea | N | 없음 | 발송 토큰 암호문 | 01·03·04 |
| `revision` | bigint | N | 없음 | 늦은 갱신 비교값 | 01·03·04 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_push_registration` | `PRIMARY KEY (device_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_push_registration_revision_range` | `CHECK (revision BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| FK | `fk_push_registration_app_preference` | `FOREIGN KEY (account_id,device_id) REFERENCES app_preference (account_id,device_id) ON DELETE RESTRICT` | 기기설정 · 삭제 제한 | D 03 · 관계 제안 |
| UNIQUE | `uq_push_registration_choice` | `UNIQUE (account_id,device_id)` | 현재 설정 한 건당 연결 최대 한 건 | D 03 · 구현 제안 |
| UNIQUE | `uq_push_registration_token` | `UNIQUE (token_key)` | 한 토큰의 동시 연결 방지 | D 08 · 구현 제안 |
| INDEX | `ix_push_registration_session` | `(account_id,session_id)` | 세션 종료·탈퇴 정리 | D 42 · 색인 제안 |
| INDEX | `ix_push_registration_expires` | `(absolute_expires_at)` | 만료 등록 제거 | D 35 · 색인 제안 |
| FK | `fk_push_registration_device_cursor` | `FOREIGN KEY (device_id) REFERENCES device_cursor (device_id) ON DELETE RESTRICT` | 기기순서 · 삭제 제한 | D 03 · 구현 제안 |

### 3.3 session_block

종료 세션의 지연 등록 방지 제안<br>
F-NTF-03 · F-NTF-04<br>
D-NTF-04 · D-NTF-35 · D-NTF-42

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `account_id` PK | varchar(40) | N | 없음 | Account 계정 | 03·04 |
| `session_id` PK | varchar(40) | N | 없음 | EV-ACC-02 종료 세션 | 03·04 |
| `ended_at` | timestamptz | N | 없음 | 종료 확인 | 03·04 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_session_block` | `PRIMARY KEY (account_id,session_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |

**표식 먼저, 등록 삭제는 나중**(F-NTF-04 E2, D-NTF-53) · 세션 종료나 탈퇴 확정을 받으면 ① `session_block`이나 `account_block`에 `INSERT … ON CONFLICT DO NOTHING`을 하고 커밋한다. ② 다음 트랜잭션에서 해당 `push_registration`을 지우고 `processed_event`를 함께 기록한다. ①에서 기록하면 ②가 실패했을 때 재수신이 중복으로 걸러져 등록이 남는다. ②가 실패하면 이벤트를 다시 처리하며 ①은 0행이고 ②만 다시 한다. 푸시 대상을 고를 때와 발송·재시도 직전에 `NOT EXISTS`로 두 표식을 확인하므로, 등록이 아직 남아 있어도 종료된 세션과 탈퇴 계정에는 보내지 않는다. 표식 커밋 전에 이 확인을 통과해 이미 발송을 시작한 푸시는 되돌리지 못하며, NF-NTF-41이 허용하는 한 번에 든다. 그 푸시의 재시도는 표식을 다시 확인하므로 하지 않는다.

### 3.4 web_preference

웹 팝업 설정<br>
F-NTF-01 · F-NTF-02 · F-NTF-03<br>
D-NTF-03 · D-NTF-05 · D-NTF-06 · D-NTF-37

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `account_id` PK | varchar(40) | N | 없음 | Account 관리자 | 01·02·03 |
| `is_popup_enabled` | boolean | N | true | 팝업 켜짐, 행 부재 시에도 켜짐 | 01·02·03 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_web_preference` | `PRIMARY KEY (account_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |

### 3.5 billing_operator

청구 담당자 사용 여부<br>
F-NTF-01 · F-NTF-02 · F-NTF-03<br>
D-NTF-43 · D-NTF-46

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `account_id` PK | varchar(40) | N | 없음 | Account 전용 계정 | 01·02·03 |
| `status` | varchar(32) | N | 없음 | 사용 상태 | 01·02·03 |
| `state_version` | bigint | N | 없음 | 최신 계정 버전 | 01·02·03 |
| `checked_at` | timestamptz | N | 없음 | 대조 시각 | 03 |
| `is_conflicted` | boolean | N | false | 동일 상태 버전의 값이 다르면 대조까지 팝업 차단 | 03 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_billing_operator` | `PRIMARY KEY (account_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_billing_operator_status` | `CHECK (status IN ('ACTIVE', 'STOPPED'))` | 허용된 코드만 사용 | D 46 · 구현 제안 |
| CHECK | `ck_billing_operator_state_version_range` | `CHECK (state_version BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| status | ACTIVE | 사용 | F 01·02·03 · 저장 코드 제안 |
| status | STOPPED | 중지 | F 01·02·03 · 저장 코드 제안 |

### 3.6 field_assignment

현장 작업·기사별 순서<br>
F-NTF-02 · F-NTF-03<br>
D-NTF-38 · D-NTF-43

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `tenant_id` PK | varchar(3) | N | 없음 | 관할 지역 | 02·03 |
| `task_id` PK | varchar(40) | N | 없음 | FieldOps 작업 | 02·03 |
| `driver_id` PK | varchar(40) | N | 없음 | 기사 계정 | 02·03 |
| `assignment_no` | bigint | N | 없음 | 기사별 최신 배정 순서 | 02·03 |
| `action` | varchar(32) | N | 없음 | 업무 변경 | 02·03 |
| `assigned_at` | timestamptz | N | 없음 | 배정 저장 시각 | 02·03 |
| `processed_at` | timestamptz | Y | 없음 | 해제 등 처리 시각 | 02·03 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_field_assignment` | `PRIMARY KEY (tenant_id,task_id,driver_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_field_assignment_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_field_assignment_assignment_no_range` | `CHECK (assignment_no BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_field_assignment_action` | `CHECK (action IN ('ASSIGN', 'RELEASE', 'QUANTITY', 'DESTINATION'))` | 허용된 코드만 사용 | D 38 · 구현 제안 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| action | ASSIGN | 배정 | F 02·03 · 저장 코드 제안 |
| action | RELEASE | 해제 | F 02·03 · 저장 코드 제안 |
| action | QUANTITY | 수량변경 | F 02·03 · 저장 코드 제안 |
| action | DESTINATION | 기사를 유지한 채 목적지만 변경 | D-NTF-49 |

### 3.7 billing_assignment

청구 업무별 최신 배정<br>
F-NTF-02 · F-NTF-03<br>
D-NTF-43 · D-NTF-46

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `task_id` PK | varchar(40) | N | 없음 | Billing 수동 확인 업무 | 02·03 |
| `tenant_id` | varchar(3) | Y | 없음 | 해당 지역 | 02·03 |
| `assignment_no` | bigint | N | 없음 | 최신 업무 변경 순서 | 02·03 |
| `operator_id` | varchar(40) | Y | 없음 | 지정 계정, 해제 시 없음 | 02·03 |
| `assigned_state_version` | bigint | Y | 없음 | 배정 당시 계정 상태 버전 | 03 |
| `assigned_at` | timestamptz | N | 없음 | 변경 시각 | 02·03 |
| `is_pending` | boolean | N | false | 필수 정보가 부족한 신규 배정 | 03 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_billing_assignment` | `PRIMARY KEY (task_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_billing_assignment_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_billing_assignment_assignment_no_range` | `CHECK (assignment_no BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_billing_assignment_assigned_state_version_range` | `CHECK (assigned_state_version BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_billing_assignment_assigned` | `CHECK ((operator_id IS NULL)=(assigned_state_version IS NULL))` | 같은 행의 값·상태 일관성 | D 46 · 검사식 제안 |
| CHECK | `ck_billing_assignment_pending` | `CHECK (NOT is_pending OR (operator_id IS NULL AND assigned_state_version IS NULL))` | 같은 행의 값·상태 일관성 | D 46 · 검사식 제안 |

### 3.8 notice

게시된 원문 한 건<br>
F-NTF-02 · F-NTF-03 · F-NTF-05 · F-NTF-06<br>
D-NTF-18 · D-NTF-19 · D-NTF-20 · D-NTF-21 · D-NTF-41

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `notice_id` PK | varchar(40) | N | 없음 | 게시글 번호 | 02·03·05·06 |
| `tenant_id` | varchar(3) | Y | 없음 | 지역 범위 | 02·03·05·06 |
| `notice_type` | varchar(32) | N | 없음 | 글 분류 | 02·03·05·06 |
| `title` | text | N | 없음 | 제목 | 02·03·05·06 |
| `body` | text | N | 없음 | 공지 본문 | 02·03·05·06 |
| `audience` | jsonb | N | 없음 | 게시 당시 범위·중요 공지 발송 기한 | 02·03·05·06 |
| `posted_at` | timestamptz | N | 없음 | 실제 게시 | 02·03·05·06 |
| `posted_by` | varchar(40) | Y | 없음 | 수동 게시 운영자 | 02·05 |
| `status` | varchar(32) | N | 없음 | 게시 상태 | 02·03·05·06 |
| `removed_at` | timestamptz | Y | 없음 | 게시 종료 | 02·03·05·06 |
| `removed_by` | varchar(40) | Y | 없음 | 직접 내린 운영자 | 02·05 |
| `reservation_id` | varchar(40) | Y | 없음 | Policy 예약 번호 | 02·05·06 |
| `version_id` | varchar(40) | Y | 없음 | Policy 원문 버전 | 02·05·06 |
| `change_no` | bigint | Y | 없음 | Policy 예약 변경 순서 | 02·05·06 |
| `effective_at` | timestamptz | Y | 없음 | 정책 시행 시각 | 02·05·06 |
| `document_ref` | text | Y | 없음 | 원문 참조 | 02·05·06 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_notice` | `PRIMARY KEY (notice_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_notice_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_notice_notice_type` | `CHECK (notice_type IN ('GENERAL', 'IMPORTANT', 'TERMS', 'POLICY'))` | 허용된 코드만 사용 | D 18 · 구현 제안 |
| CHECK | `ck_notice_status` | `CHECK (status IN ('POSTED', 'REMOVED'))` | 허용된 코드만 사용 | D 18 · 구현 제안 |
| CHECK | `ck_notice_change_no_range` | `CHECK (change_no BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_notice_end` | `CHECK ((status='REMOVED')=(removed_at IS NOT NULL) AND removed_at>=posted_at)` | 같은 행의 값·상태 일관성 | D 18 · 검사식 제안 |
| CHECK | `ck_notice_policy` | `CHECK ((notice_type IN ('TERMS','POLICY'))=(reservation_id IS NOT NULL) AND (reservation_id IS NULL OR (version_id IS NOT NULL AND change_no IS NOT NULL AND effective_at IS NOT NULL AND document_ref IS NOT NULL)))` | 같은 행의 값·상태 일관성 | D 18 · 검사식 제안 |
| UNIQUE INDEX | `uq_notice_active` | `(reservation_id) WHERE reservation_id IS NOT NULL AND status='POSTED'` | 예약별 유효 글 최대 한 건 | D 21 · 색인 제안 |
| INDEX | `ix_notice_board` | `(posted_at DESC,notice_id) WHERE status='POSTED'` | 공지 목록, 14일 제한 제외 | D 19 · 색인 제안 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| notice_type | GENERAL | 일반운영 | F 02·03·05·06 · 저장 코드 제안 |
| notice_type | IMPORTANT | 중요운영 | F 02·03·05·06 · 저장 코드 제안 |
| notice_type | TERMS | 약관 | F 02·03·05·06 · 저장 코드 제안 |
| notice_type | POLICY | 정책 | F 02·03·05·06 · 저장 코드 제안 |
| status | POSTED | 게시중 | F 02·03·05·06 · 저장 코드 제안 |
| status | REMOVED | 게시종료 | F 02·03·05·06 · 저장 코드 제안 |

### 3.9 policy_receipt

예약별 요청 처리 이력<br>
F-NTF-06<br>
D-NTF-21 · D-NTF-41

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `reservation_id` PK | varchar(40) | N | 없음 | Policy 대상 예약 | 06 |
| `version_id` PK | varchar(40) | N | 없음 | 요청 원문 버전 | 06 |
| `change_no` PK | bigint | N | 없음 | 예약 안의 변경 순서 | 06 |
| `action` PK | varchar(32) | N | 없음 | 작업 | 06 |
| `tenant_id` | varchar(3) | Y | 없음 | 지역 정책 | 06 |
| `notice_id` FK | varchar(40) | Y | 없음 | 기존 글이 없으면 비움 | 06 |
| `result` | varchar(32) | N | 없음 | 발행 결과 | 06 |
| `processed_at` | timestamptz | Y | 없음 | DONE·IGNORED 최초 처리 시각. 재회신 시 유지 | 06 |
| `replied_at` | timestamptz | Y | 없음 | 비동기 회신 시각 | 06 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_policy_receipt` | `PRIMARY KEY (reservation_id,version_id,change_no,action)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_policy_receipt_change_no_range` | `CHECK (change_no BETWEEN 1 AND 9007199254740991)` | 1부터 시작 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_policy_receipt_action` | `CHECK (action IN ('PUBLISH', 'REPLACE', 'REMOVE'))` | 허용된 코드만 사용 | D 21 · 구현 제안 |
| CHECK | `ck_policy_receipt_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_policy_receipt_result` | `CHECK (result IN ('PENDING', 'DONE', 'IGNORED'))` | 허용된 코드만 사용 | D 21 · 구현 제안 |
| CHECK | `ck_policy_receipt_processed` | `CHECK ((result='PENDING')=(processed_at IS NULL) AND (replied_at IS NULL OR (processed_at IS NOT NULL AND replied_at>=processed_at)))` | 완료 전 회신 차단 | D-NTF-41 |
| FK | `fk_policy_receipt_notice` | `FOREIGN KEY (notice_id) REFERENCES notice (notice_id) ON DELETE RESTRICT` | 게시결과 · 삭제 제한 | D 21 · 관계 제안 |
| INDEX | `ix_policy_receipt_latest` | `(reservation_id,change_no DESC)` | 예약별 역순 차단 | D 41 · 색인 제안 |
| UNIQUE | `uq_policy_receipt_step` | `UNIQUE (reservation_id,change_no)` | 예약의 각 순서에 한 버전·한 작업만 허용 | D 21·41 · F-NTF-06 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| action | PUBLISH | 게시 | F 06 · 저장 코드 제안 |
| action | REPLACE | 교체 | F 06 · 저장 코드 제안 |
| action | REMOVE | 내림 | F 06 · 저장 코드 제안 |
| result | PENDING | 보류 | F 06 · 저장 코드 제안 |
| result | DONE | 완료 | F 06 · 저장 코드 제안 |
| result | IGNORED | 과거요청 | F 06 · 저장 코드 제안 |

### 3.10 audience_source

제공처별 예상 묶음<br>
F-NTF-03 · F-NTF-05<br>
D-NTF-18 · D-NTF-41

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `notice_id` PK·FK | varchar(40) | N | 없음 | 대상 글 | 03·05 |
| `source_service` PK | varchar(64) | N | 없음 | 대상 제공 서비스 | 03·05 |
| `scope_key` PK | text | N | 없음 | 요청한 제공 범위 키 | 03·05 |
| `tenant_id` | varchar(3) | Y | 없음 | 원본 지역 | 03·05 |
| `batch_total` | integer | Y | 없음 | 전체 묶음 수, 미수신은 NULL, 대상 없음은 0 | 03·05 |
| `received_at` | timestamptz | Y | 없음 | 전체 수 또는 0명 회신 | 03·05 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_audience_source` | `PRIMARY KEY (notice_id,source_service,scope_key)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_audience_source_source_service` | `CHECK (source_service ~ '^[A-Z][A-Z0-9_]*$')` | 대문자 업무 코드 | 공통 규격 1·7.1 |
| CHECK | `ck_audience_source_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_audience_source_batch_total_range` | `CHECK (batch_total >= 0)` | 음수 차단 | D 18 · 구현 제안 |
| FK | `fk_audience_source_notice` | `FOREIGN KEY (notice_id) REFERENCES notice (notice_id) ON DELETE RESTRICT` | 제공범위 · 삭제 제한 | D 18 · 관계 제안 |

### 3.11 audience_batch

수신 묶음 확인<br>
F-NTF-03 · F-NTF-05<br>
D-NTF-18 · D-NTF-41

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `notice_id` PK·FK | varchar(40) | N | 없음 | 대상 글 | 03·05 |
| `source_service` PK·FK | varchar(64) | N | 없음 | 대상 제공 서비스 | 03·05 |
| `scope_key` PK·FK | text | N | 없음 | 제공 범위 | 03·05 |
| `tenant_id` | varchar(3) | Y | 없음 | 원본 지역 | 03·05 |
| `batch_no` PK | integer | N | 없음 | 묶음 순번 | 03·05 |
| `payload_hash` | varchar(64) | N | 없음 | 재전달 비교용 | 03·05 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_audience_batch` | `PRIMARY KEY (notice_id,source_service,scope_key,batch_no)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_audience_batch_source_service` | `CHECK (source_service ~ '^[A-Z][A-Z0-9_]*$')` | 대문자 업무 코드 | 공통 규격 1·7.1 |
| CHECK | `ck_audience_batch_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_audience_batch_batch_no_range` | `CHECK (batch_no >= 0)` | 음수 차단 | D 18 · 구현 제안 |
| FK | `fk_audience_batch_audience_source` | `FOREIGN KEY (notice_id,source_service,scope_key) REFERENCES audience_source (notice_id,source_service,scope_key) ON DELETE RESTRICT` | 수신묶음 · 삭제 제한 | D 18 · 관계 제안 |

### 3.12 audience_member

실제 영향받은 대상의 합집합<br>
F-NTF-03 · F-NTF-05<br>
D-NTF-18 · D-NTF-41

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `notice_id` PK·FK | varchar(40) | N | 없음 | 대상 글 | 03·05 |
| `account_id` PK | varchar(40) | N | 없음 | Account 수신자 | 03·05 |
| `tenant_id` | varchar(3) | Y | 없음 | 최초 제공 지역 | 03·05 |
| `source_service` FK | varchar(64) | N | 없음 | 최초 포함 서비스 | 03·05 |
| `scope_key` FK | text | N | 없음 | 최초 제공 범위 | 03·05 |
| `batch_no` FK | integer | N | 없음 | 최초 포함 묶음 | 03·05 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_audience_member` | `PRIMARY KEY (notice_id,account_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_audience_member_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_audience_member_source_service` | `CHECK (source_service ~ '^[A-Z][A-Z0-9_]*$')` | 대문자 업무 코드 | 공통 규격 1·7.1 |
| CHECK | `ck_audience_member_batch_no_range` | `CHECK (batch_no >= 0)` | 음수 차단 | D 18 · 구현 제안 |
| FK | `fk_audience_member_audience_batch` | `FOREIGN KEY (notice_id,source_service,scope_key,batch_no) REFERENCES audience_batch (notice_id,source_service,scope_key,batch_no) ON DELETE RESTRICT` | 최초포함 · 삭제 제한 | D 18 · 관계 제안 |

### 3.13 send_request

원인과 수신 범위별 최초 요청<br>
F-NTF-02 · F-NTF-03 · F-NTF-05<br>
D-NTF-01 · D-NTF-02 · D-NTF-18 · D-NTF-29 · D-NTF-31 · D-NTF-36 · D-NTF-39 · D-NTF-40 · D-NTF-43 · D-NTF-44 · D-NTF-45 · D-NTF-46 · D-NTF-47 · D-NTF-48

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `request_id` PK | varchar(40) | N | 없음 | 내부 요청 키 | 02·03·05 |
| `source_service` | varchar(64) | N | 없음 | 발신 서비스 | 02·03·05 |
| `kind` | varchar(64) | N | 없음 | 업무 알림 코드, 0.6 목록 | 02·03·05 |
| `cause_id` | text | N | 없음 | 원인 키. 발신 원인 그대로 저장하고 관할은 별도 대조 | 02·03·05 |
| `tenant_id` | varchar(3) | Y | 없음 | 지역 범위 | 02·03·05 |
| `target_type` | varchar(32) | N | 없음 | 수신 형태 | 02·03·05 |
| `target_id` | text | N | 없음 | 계정 번호·역할 코드·운영 채널 | 02·03·05 |
| `assignment_no` | bigint | Y | 없음 | 청구 재배정 구분 순번 | 02·03 |
| `notice_id` FK | varchar(40) | Y | 없음 | 중요 공지 | 02·03·05 |
| `business_ref` | text | Y | 없음 | 상세 이동 업무 식별값 | 02·03 |
| `occurred_at` | timestamptz | N | 없음 | 업무 발생 | 02·03·05 |
| `requested_at` | timestamptz | N | 없음 | 최초 요청, 재전송으로 갱신 금지 | 03·05 |
| `priority` | varchar(32) | N | 없음 | 처리 우선순위 | 03·05 |
| `expires_at` | timestamptz | Y | 없음 | 저장·발송 기한, 기한 없는 유형만 비움 | 03·05 |
| `payload` | jsonb | N | 없음 | 최소 표시 변수와 사유. `RETURN_DONE`은 `params.lockReceivedAt`(잠금 결과 최초 수신 시각)을 최상위 키 `lockReceivedAt`에 저장하고 재전송·복구 시 유지. 보안 알림은 변경 종류만 저장. LOGIN_ID_ADDED는 구버전 호환용 | 02·03·05 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

`source_service = 'RENTAL'`이고 `kind = 'RETURN_DONE'`인 요청은 `request_id`로 `inbox_item`과 연결한다. 반납 완료 안내 지연은 `inbox_item.received_at - (send_request.payload->>'lockReceivedAt')::timestamptz`로 계산한다(NF-NTF-05).

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_send_request` | `PRIMARY KEY (request_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_send_request_source_service` | `CHECK (source_service ~ '^[A-Z][A-Z0-9_]*$')` | 대문자 업무 코드 | 공통 규격 1·7.1 |
| CHECK | `ck_send_request_kind` | `CHECK (kind ~ '^[A-Z][A-Z0-9_]*$')` | 대문자 업무 코드 | 공통 규격 1·7.1 |
| CHECK | `ck_send_request_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_send_request_target_type` | `CHECK (target_type IN ('APP', 'WEB_ROLE', 'WEB_OPERATOR', 'OPS'))` | 허용된 코드만 사용 | D 02 · 구현 제안 |
| CHECK | `ck_send_request_assignment_no_range` | `CHECK (assignment_no BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_send_request_priority` | `CHECK (priority IN ('URGENT', 'NORMAL', 'BULK'))` | 허용된 코드만 사용 | D 01 · 구현 제안 |
| CHECK | `ck_send_request_security` | `kind<>'ACCOUNT_SECURITY' OR (source_service='ACCOUNT' AND target_type='APP' AND tenant_id IS NULL AND priority='NORMAL' AND expires_at IS NOT NULL AND expires_at=requested_at+interval '24 hours' AND jsonb_typeof(payload)='object' AND payload ? 'action' AND payload-'action'='{}'::jsonb AND coalesce(payload->>'action','') IN ('SOCIAL_LINKED','SOCIAL_UNLINKED','PHONE_CHANGED','PASSWORD_RESET','ACCOUNT_RECOVERED','RECOVERY_CODE_REISSUED','LOGIN_ID_ADDED','PHONE_DETACHED','MIGRATION_LINKED'))` | `LOGIN_ID_ADDED`는 기존 행 보존과 직전 버전 쓰기에만 허용. 현재 발행 종류는 [Account EV-ACC-11](../account/Account_API명세서.md#ev-acc-11)을 따름 | EV-ACC-11 |
| FK | `fk_send_request_notice` | `FOREIGN KEY (notice_id) REFERENCES notice (notice_id) ON DELETE RESTRICT` | 공지원인 · 삭제 제한 | D 18 · 관계 제안 |
| CHECK | `ck_send_request_bike_ops` | `CHECK (source_service<>'BIKE' OR (target_type='OPS' AND tenant_id IS NOT NULL AND kind IN ('BIK_REPAIR_DELAY','BIK_INVALID_RELEASE','BIK_UNKNOWN_BIKE','BIK_BAD_INTAKE') AND priority='URGENT' AND expires_at IS NOT NULL AND expires_at=requested_at+interval '24 hours'))` | Bike 경보 4종의 운영 채널·긴급도·최초 기한 고정 | D 44 |
| UNIQUE INDEX | `uq_send_request_notice` | `(notice_id,target_id) WHERE notice_id IS NOT NULL AND target_type='APP'` | 중요 공지 계정별 한 건 | R-NTF-03 · D 18 |
| INDEX | `ix_send_request_notice_stop` | `(notice_id) WHERE notice_id IS NOT NULL` | 중요 공지 게시 종료 시 수신 형태와 관계없이 연결된 발송 요청 조회 | R-NTF-06 · F-NTF-05 A2 |
| INDEX | `ix_send_request_target` | `(target_type,target_id,tenant_id,requested_at DESC)` | 역할·관할 또는 개인별 후보 | D 02 · 색인 제안 |
| UNIQUE INDEX | `uq_send_request_app` | `(source_service,kind,cause_id,target_id,(CASE WHEN source_service IN ('RENTAL','REPORT','FIELD_OPS') THEN tenant_id ELSE '000' END)) WHERE target_type='APP'` | 앱 개인의 동일 원인 중복 제거 | R-NTF-03 · D 02 |
| CHECK | `ck_send_request_app_scope` | `CHECK (target_type<>'APP' OR NOT (source_service IN ('RENTAL','REPORT','FIELD_OPS')) OR tenant_id IS NOT NULL)` | 지역 발신에 관할 필수. 중앙 원인 번호는 전역 대조 | D-NTF-49 |
| UNIQUE INDEX | `uq_send_request_role` | `(source_service,kind,cause_id,target_id,coalesce(tenant_id,'000')) WHERE target_type='WEB_ROLE'` | 관할별 역할 알림 한 건 | R-NTF-03 · D 02 |
| UNIQUE INDEX | `uq_send_request_operator` | `(source_service,kind,business_ref,assignment_no,target_id) WHERE target_type='WEB_OPERATOR'` | 업무·배정별 담당자 한 건 | R-NTF-03 · D 46 |
| UNIQUE INDEX | `uq_send_request_ops` | `(source_service,kind,cause_id,target_id,coalesce(tenant_id,'000')) WHERE target_type='OPS'` | 운영 경보 원인별 한 건. 지역이 다르면 같은 원인 문자열도 따로 받음 | R-NTF-03 · D 44 |
| CHECK | `ck_send_request_operator` | `CHECK (target_type<>'WEB_OPERATOR' OR (assignment_no IS NOT NULL AND business_ref IS NOT NULL AND btrim(business_ref)<>'' AND source_service='BILLING'))` | 같은 행의 값·상태 일관성 | D 46 · 검사식 제안 |
| CHECK | `ck_send_request_target` | `CHECK (btrim(target_id)<>'' AND btrim(cause_id)<>'')` | 같은 행의 값·상태 일관성 | D 02 · 검사식 제안 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| target_type | APP | 앱개인 | F 02·03·05 · 저장 코드 제안 |
| target_type | WEB_ROLE | 웹공유 | F 02·03·05 · 저장 코드 제안 |
| target_type | WEB_OPERATOR | 청구담당 | F 02·03·05 · 저장 코드 제안 |
| target_type | OPS | 운영경보 | F 02·03·05 · 저장 코드 제안 |
| priority | URGENT | 즉시 | F 03·05 · 저장 코드 제안 |
| priority | NORMAL | 보통 | F 03·05 · 저장 코드 제안 |
| priority | BULK | 대량 | F 03·05 · 저장 코드 제안 |

#### 중요 공지 발송 중단 색인 생성 실패 시 확인

`V202701021645`는 트랜잭션 밖에서 색인을 만든다. [동시 생성](https://www.postgresql.org/docs/16/sql-createindex.html#SQL-CREATEINDEX-CONCURRENTLY)이 실패하면 무효 색인이 남을 수 있어 `IF NOT EXISTS` 뒤에 정의·상태·설명을 검사한다. 실패하면 배포를 멈추고 Job 로그와 아래 두 조회 결과를 함께 확인한다.

```sql
SELECT version, script, success
FROM central_notification.flyway_schema_history
WHERE version = '202701021645' OR NOT success
ORDER BY installed_rank;

SELECT c.oid, c.relkind, c.reloptions, c.reltablespace, pg_get_userbyid(c.relowner) AS owner,
       i.indrelid::regclass AS target, i.indisvalid, i.indisready, i.indislive,
       pg_get_indexdef(i.indexrelid) AS definition, obj_description(c.oid, 'pg_class') AS description
FROM pg_class c
LEFT JOIN pg_index i ON i.indexrelid = c.oid
WHERE c.oid = to_regclass('central_notification.ix_send_request_notice_stop');
```

1. 5초 잠금 대기의 원인을 확인하고 먼저 해소한다. `send_request`에 쓰는 트랜잭션과 함께 같은 데이터베이스에서 다른 스키마의 테이블만 읽은 장기 트랜잭션도 확인한다. 동시 색인 생성은 두 번째 스캔을 마친 뒤 그 스캔 시작 전의 스냅샷을 아직 유지하는 트랜잭션을 기다린다(`pg_stat_progress_create_index.phase`가 `waiting for old snapshots`인 단계). 다른 Job이나 색인 생성이 진행 중이면 기다린다. 생성 중에도 `indisvalid=false`일 수 있다.
2. 이 판이 이미 성공했거나 다른 실패 이력이 있거나 스크립트가 배포본과 다르면 멈춘다. 대상은 `central_notification.send_request`의 기본 옵션·기본 테이블스페이스를 쓰는 비유일 B-tree `(notice_id) WHERE notice_id IS NOT NULL`이다. 동명 객체의 소유자·종류·대상·정의가 다르거나 기존 설명이 [설계 SQL](Notification_ERD.sql)과 다르면 보존하고 담당자에게 알린다.
3. 객체가 없으면 재시도 때 새로 만든다. 정의가 맞고 `indisvalid`·`indisready`·`indislive`가 모두 참이면 재사용하며 설명이 없을 때만 채운다. 이번 실패로 남은 동일 정의의 무효 색인만 별도 승인 후 OID·정의·상태를 다시 대조하고 트랜잭션 밖에서 `REINDEX INDEX CONCURRENTLY central_notification.ix_send_request_notice_stop`로 복구한다. 출처가 불분명하거나 복구 후 세 상태 중 하나라도 거짓이면 중단한다. 마이그레이션은 삭제나 재색인을 하지 않는다.
4. 이 판의 실패 이력이 있으면 같은 배포본·스키마·마이그레이션 경로(`db/common`, `db/migration`)로 다른 실패나 누락, 체크섬 차이가 없는지 확인한다. 다른 불일치가 없을 때만 별도 승인 후 [Flyway repair](https://documentation.red-gate.com/flyway/reference/commands/repair)로 이력을 복구하고 해당 실패 이력만 제거됐는지 확인한다. 이 작업은 남은 색인을 정리하지 않는다.
5. 실패 이력이 없고 이 판이 미적용이며 색인이 없거나 정상일 때만 Notification Flyway Job을 다시 실행한다. 위 조회로 해당 판의 성공, 색인 정의·설명, 세 상태 값이 모두 참인지 확인한다.

### 3.14 inbox_item

수신 범위가 공유하는 표시 한 건<br>
F-NTF-02 · F-NTF-03 · F-NTF-05<br>
D-NTF-02 · D-NTF-05 · D-NTF-07 · D-NTF-29 · D-NTF-37 · D-NTF-43

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `notification_id` PK | varchar(40) | N | 없음 | 알림 번호 | 02·03·05 |
| `tenant_id` | varchar(3) | Y | 없음 | 지역 범위 | 02·03·05 |
| `request_id` FK | varchar(40) | N | 없음 | 원인·대상 | 02·03·05 |
| `title` | text | N | 없음 | 제목 | 02·03·05 |
| `body` | text | N | 없음 | 내용 | 02·03·05 |
| `received_at` | timestamptz | N | 없음 | 최초 저장 시각 | 02·03·05 |
| `corrects_id` FK | varchar(40) | Y | 없음 | 정정 대상 | 02·03 |
| `marked_at` | timestamptz | Y | 없음 | 정정·재배정·해제 표시 | 02·03 |
| `mark_reason` | text | Y | 없음 | 이력 표시 사유 | 02·03 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_inbox_item` | `PRIMARY KEY (notification_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_inbox_item_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| FK | `fk_inbox_item_send_request` | `FOREIGN KEY (request_id) REFERENCES send_request (request_id) ON DELETE RESTRICT` | 저장 · 삭제 제한 | D 02 · 관계 제안 |
| FK | `fk_inbox_item_inbox_item` | `FOREIGN KEY (corrects_id) REFERENCES inbox_item (notification_id) ON DELETE RESTRICT` | 정정원본 · 삭제 제한 | D 02 · 관계 제안 |
| UNIQUE | `uq_inbox_item_once` | `UNIQUE (request_id)` | 최초 수신 시각 보존 | D 02 · 구현 제안 |
| INDEX | `ix_inbox_item_recent` | `(received_at DESC,notification_id)` | 14일 미만 최신순 | D 07 · 색인 제안 |

### 3.15 read_receipt

계정별 최초 열람<br>
F-NTF-02<br>
D-NTF-05 · D-NTF-07 · D-NTF-37

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `notification_id` PK·FK | varchar(40) | N | 없음 | 알림 | 02 |
| `account_id` PK | varchar(40) | N | 없음 | 열람한 계정 | 02 |
| `tenant_id` | varchar(3) | Y | 없음 | 공유 범위 | 02 |
| `read_at` | timestamptz | N | 없음 | 최초 읽음 | 02 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_read_receipt` | `PRIMARY KEY (notification_id,account_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_read_receipt_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| FK | `fk_read_receipt_inbox_item` | `FOREIGN KEY (notification_id) REFERENCES inbox_item (notification_id) ON DELETE RESTRICT` | 열람 · 삭제 제한 | D 05 · 관계 제안 |

### 3.16 delivery

실제 채널·수신지 단위 전달<br>
F-NTF-01 · F-NTF-02 · F-NTF-03 · F-NTF-04 · F-NTF-05<br>
D-NTF-06 · D-NTF-08 · D-NTF-09 · D-NTF-35 · D-NTF-36 · D-NTF-38 · D-NTF-39 · D-NTF-42 · D-NTF-44 · D-NTF-46

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `delivery_id` PK | varchar(40) | N | 없음 | 전달 키 | 01·02·03·04·05 |
| `request_id` FK | varchar(40) | N | 없음 | 발송 요청 | 01·02·03·04·05 |
| `tenant_id` | varchar(3) | Y | 없음 | 원인 지역 | 01·02·03·04·05 |
| `channel` | varchar(32) | N | 없음 | 전달 수단 | 01·02·03·04·05 |
| `destination_key` | varchar(64) | N | 없음 | 수신 기기·접속·채널 대조값 | 01·03·04 |
| `recipient_id` | varchar(40) | Y | 없음 | 실제 수신 계정, 운영 채널은 비움 | 03 |
| `session_id` | varchar(40) | Y | 없음 | 발송 당시 세션·웹 접속 | 01·03·04 |
| `registration_revision` | bigint | Y | 없음 | 발송 당시 기기 버전 | 01·03·04 |
| `token_key` | varchar(64) | Y | 없음 | 영구 실패 때 현재 토큰과 대조 | 01·03·04 |
| `expires_at` | timestamptz | Y | 없음 | 개별 전달 기한, 저장 기한과 구분 | 03·05 |
| `status` | varchar(32) | N | 없음 | 최근 결과 | 01·02·03·04·05 |
| `next_attempt_at` | timestamptz | Y | 없음 | 신규·재시도 시각 | 03·05 |
| `login_state_version` | bigint | Y | 없음 | Gateway 검증 로그인 당시 상태 버전 | 03 |
| `connection_id` FK | varchar(40) | Y | 없음 | 팝업 최초 접속 번호 | 03 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_delivery` | `PRIMARY KEY (delivery_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| FK | `fk_delivery_web_connection` | `FOREIGN KEY (connection_id) REFERENCES web_connection (connection_id) ON DELETE RESTRICT` | 최초 접속 삭제 제한 | D-NTF-49 |
| CHECK | `ck_delivery_connection` | `CHECK ((channel='POPUP')=(connection_id IS NOT NULL) AND (channel<>'POPUP' OR (session_id IS NOT NULL AND recipient_id IS NOT NULL)))` | 접속·세션·계정 필요 | D-NTF-49 |
| CHECK | `ck_delivery_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_delivery_channel` | `CHECK (channel IN ('PUSH', 'POPUP', 'OPS', 'BACKUP'))` | 허용된 코드만 사용 | D 06 · 구현 제안 |
| CHECK | `ck_delivery_registration_revision_range` | `CHECK (registration_revision BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_delivery_status` | `CHECK (status IN ('PENDING', 'ACCEPTED', 'SKIPPED', 'TEMP_FAILED', 'PERM_FAILED', 'UNKNOWN'))` | 허용된 코드만 사용 | D 06 · 구현 제안 |
| FK | `fk_delivery_send_request` | `FOREIGN KEY (request_id) REFERENCES send_request (request_id) ON DELETE RESTRICT` | 전달대상 · 삭제 제한 | D 06 · 관계 제안 |
| UNIQUE | `uq_delivery_channel` | `UNIQUE (request_id,channel,destination_key)` | 같은 통지 중복 전달 차단 | D 06 · 구현 제안 |
| CHECK | `ck_delivery_retry` | `CHECK (next_attempt_at IS NULL OR (status IN ('PENDING','TEMP_FAILED') AND (expires_at IS NULL OR next_attempt_at<expires_at)))` | 같은 행의 값·상태 일관성 | D 09 · 검사식 제안 |
| INDEX | `ix_delivery_retry` | `(next_attempt_at) WHERE status IN ('PENDING','TEMP_FAILED')` | 재시도 대상 선점 | D 09 · 색인 제안 |
| CHECK | `ck_delivery_login_state_version_range` | `CHECK (login_state_version BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| channel | PUSH | 푸시 | F 01·02·03·04·05 · 저장 코드 제안 |
| channel | POPUP | 팝업 | F 01·02·03·04·05 · 저장 코드 제안 |
| channel | OPS | 운영채널 | F 01·02·03·04·05 · 저장 코드 제안 |
| channel | BACKUP | 긴급보조채널 | F 01·02·03·04·05 · 저장 코드 제안 |
| status | PENDING | 대기 | F 01·02·03·04·05 · 저장 코드 제안 |
| status | ACCEPTED | 수단접수 | F 01·02·03·04·05 · 저장 코드 제안 |
| status | SKIPPED | 생략 | F 01·02·03·04·05 · 저장 코드 제안 |
| status | TEMP_FAILED | 일시실패 | F 01·02·03·04·05 · 저장 코드 제안 |
| status | PERM_FAILED | 영구실패 | F 01·02·03·04·05 · 저장 코드 제안 |
| status | UNKNOWN | 결과불명 | F 01·02·03·04·05 · 저장 코드 제안 |

### 3.17 delivery_attempt

외부 전송 시도 한 회<br>
F-NTF-03<br>
D-NTF-08 · D-NTF-09 · D-NTF-39 · D-NTF-44

웹 팝업은 조회 전에 `cancel_popups`나 `guard_assignment`가 대기·일시 실패 건을 생략할 때도 같은 트랜잭션에서 다음 순번에 한 건을 추가한다. 설정 해제는 `POPUP_OFF`, 배정 변경·해제는 `ASSIGNMENT_CHANGED`, 청구 담당자 중지·버전 변경은 `VERSION_MISMATCH`로 기록한다. 기존 시도는 그대로 둔다.

두 트리거와 같은 계정 버전의 상태 모순으로 팝업을 생략하는 처리(`VERSION_MISMATCH`)는 `UPDATE ... RETURNING`으로 잠근 전달마다 `next_popup_attempt_no`를 호출한다. 이 함수는 `VOLATILE`로 두어 별도 SQL 문장에서 마지막 시도 순번을 읽는다. 그래야 `READ COMMITTED`에서 잠금을 기다리는 동안 커밋된 일시 실패도 다음 순번에 반영된다.

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `delivery_id` PK·FK | varchar(40) | N | 없음 | 대상별 전송 | 03 |
| `attempt_no` PK | integer | N | 없음 | 시도 순번 | 03 |
| `tenant_id` | varchar(3) | Y | 없음 | 원인 지역 | 03 |
| `attempted_at` | timestamptz | N | 없음 | 시작 시각 | 03 |
| `finished_at` | timestamptz | Y | 없음 | 종료 시각 | 03 |
| `result` | varchar(32) | N | 없음 | 시도 결과 | 03 |
| `reason` | text | Y | 없음 | 생략·실패 코드, 토큰 금지 | 03 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_delivery_attempt` | `PRIMARY KEY (delivery_id,attempt_no)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_delivery_attempt_attempt_no_range` | `CHECK (attempt_no >= 0)` | 음수 차단 | D 08 · 구현 제안 |
| CHECK | `ck_delivery_attempt_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_delivery_attempt_result` | `CHECK (result IN ('PENDING', 'ACCEPTED', 'SKIPPED', 'TEMP_FAILED', 'PERM_FAILED', 'UNKNOWN'))` | 허용된 코드만 사용 | D 08 · 구현 제안 |
| FK | `fk_delivery_attempt_delivery` | `FOREIGN KEY (delivery_id) REFERENCES delivery (delivery_id) ON DELETE RESTRICT` | 시도 · 삭제 제한 | D 08 · 관계 제안 |
| CHECK | `ck_delivery_attempt_attempt` | `CHECK (attempt_no>0 AND finished_at>=attempted_at)` | 같은 행의 값·상태 일관성 | D 08 · 검사식 제안 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| result | PENDING | 대기 | F 03 · 저장 코드 제안 |
| result | ACCEPTED | 수단접수 | F 03 · 저장 코드 제안 |
| result | SKIPPED | 생략 | F 03 · 저장 코드 제안 |
| result | TEMP_FAILED | 일시실패 | F 03 · 저장 코드 제안 |
| result | PERM_FAILED | 영구실패 | F 03 · 저장 코드 제안 |
| result | UNKNOWN | 결과불명 | F 03 · 저장 코드 제안 |

### 3.18 device_cursor

기기별 마지막 유효 등록 순서와 해제 표식(제안)<br>
F-NTF-01 · F-NTF-03 · F-NTF-04<br>
D-NTF-04 · D-NTF-35 · D-NTF-42

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `device_id` PK | text | N | 없음 | 앱 기기 식별값 | 01·03·04 |
| `revision` | bigint | N | 없음 | 마지막 수락한 기기 변경 순서 | 01·03·04 |
| `is_revoked` | boolean | N | 없음 | 이전 등록 복원 금지 | 01·03·04 |
| `last_expiry` | timestamptz | N | 없음 | 원래 세션 절대 만료 | 01·03·04 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_device_cursor` | `PRIMARY KEY (device_id)` | 행 식별 | D 04 · 구현 제안 |
| CHECK | `ck_device_cursor_revision_range` | `CHECK (revision BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | D 04 · 구현 제안 |
| INDEX | `ix_device_cursor_expiry` | `(last_expiry) WHERE is_revoked` | 등록 해제 뒤 재처리 기한 검토 | D 04·42 · R-NTF-04 |

### 3.19 account_block

탈퇴 확정 계정의 지연 등록 방지. EV-ACC-04에는 세션 번호가 없어 `session_block`으로는 막지 못하는, 탈퇴 뒤 도착한 옛 세션의 등록 요청을 `guard_device()`가 이 표식으로 거절한다. 등록 삭제보다 먼저 커밋하고 발송 직전에도 확인한다(3.3)<br>
F-NTF-03 · F-NTF-04<br>
R-NTF-04

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `account_id` PK | varchar(40) | N | 없음 | EV-ACC-04 탈퇴 확정 계정 | 03·04 |
| `withdrawn_at` | timestamptz | N | 없음 | 탈퇴 확정 시각 | 03·04 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_account_block` | `PRIMARY KEY (account_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |

### 3.20 web_connection

관리자 웹 화면 접속 한 건. F-NTF-03 알림 저장 및 전송, API-NTF-09·10. 등록과 조회 때 서버가 만료 시각을 계산한다. 같은 접속의 계정·역할·소속·세션·로그인 버전은 변경하지 않는다. 종료·만료 뒤에는 새 번호를 발급한다.

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `connection_id` PK | varchar(40) | N | 없음 | 접속마다 새로 발급한 번호 | 03 |
| `account_id` | varchar(40) | N | 없음 | Gateway가 확인한 관리자 계정 | 03 |
| `session_id` | varchar(40) | N | 없음 | 등록 세션 | 03 |
| `role_code` | varchar(32) | N | 없음 | 접속 당시 역할 | 03 |
| `tenant_id` | varchar(3) | Y | 없음 | 지자체 관리자 소속. 중앙·청구 담당자는 없음 | 03 |
| `login_state_version` | bigint | Y | 없음 | 청구 운영 담당자의 로그인 당시 계정 상태 버전 | 03 |
| `last_seen_at` | timestamptz | N | 없음 | 접속 등록 또는 마지막 유효 조회 시각 | 03 |
| `expires_at` | timestamptz | N | 없음 | 무응답 종료 기준. 이 시각부터 만료 | 03 |
| `closed_at` | timestamptz | Y | 없음 | 접속 종료 시각 | 03 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 03 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 03 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거 |
|---|---|---|---|---|
| PK | `pk_web_connection` | `PRIMARY KEY (connection_id)` | 최초 접속과 권한 범위 검증 | D-NTF-49 |
| CHECK | `ck_web_connection_role` | `CHECK (role_code IN ('CENTRAL_MASTER','CENTRAL_GENERAL','TENANT_MASTER','TENANT_GENERAL','BILLING_OPERATOR'))` | 최초 접속과 권한 범위 검증 | D-NTF-49 |
| CHECK | `ck_web_connection_scope` | `CHECK ((role_code IN ('TENANT_MASTER','TENANT_GENERAL'))=(tenant_id IS NOT NULL) AND (tenant_id IS NULL OR (tenant_id ~ '^[0-9]{3}$' AND tenant_id<>'000')))` | 최초 접속과 권한 범위 검증 | D-NTF-49 |
| CHECK | `ck_web_connection_version` | `CHECK ((role_code='BILLING_OPERATOR')=(login_state_version IS NOT NULL) AND login_state_version BETWEEN 0 AND 9007199254740991)` | 최초 접속과 권한 범위 검증 | D-NTF-49 |
| CHECK | `ck_web_connection_time` | `CHECK (last_seen_at<expires_at AND (closed_at IS NULL OR closed_at>=last_seen_at))` | 최초 접속과 권한 범위 검증 | D-NTF-49 |
| INDEX | `ix_web_connection_active` | `(account_id,expires_at) WHERE closed_at IS NULL` | 저장 시점의 활성 접속 확인 | D-NTF-49 |

## 4. 다른 서비스의 사본

| 저장 위치 | 원본·ID | 수신·초기 조회 | 비교 기준 | 복구 |
|---|---|---|---|---|
| push_registration / session_block | Gateway 세션·Account 계정 | X-Session-ID, X-Session-Absolute-Expires-At, EV-ACC-02·04 | 계정·기기·세션 대조 | 만료·종료 시 차단. 발송 전 Redis 조회 없음 |
| field_assignment | FieldOps 지역 작업·기사 | EV-FOP-03 | 작업·기사별 변경 순서 | 뒤늦은 해제는 해당 기사만 처리 |
| billing_assignment / billing_operator | Billing 업무·Account 담당자 | 배정 변경 및 계정 상태 이벤트 | 업무 순서와 계정 버전 분리 | 상태 대조 후 구버전 팝업 중단 |
| policy_receipt | Policy 예약·버전 | EV-POL-04 | 예약마다 변경 순서 | 보류·미회신 대조(안) |
| web_connection · delivery | Gateway가 확인한 계정·세션 | 접속 등록 및 팝업 조회 | 세션·접속 ID·로그인 버전, 청구 상태와 배정 버전 | 버전 충돌·접속 변경 시 제외 |
| send_request · delivery | Bike EV-COM-01 | ROOT 운영 채널 | `expires_at`은 validUntil, `requested_at`은 그 24시간 전. `occurred_at`은 경보 조건 발생 시각 | guard_destination은 기한 변경과 다른 만료 시각의 전달을 차단. 기한 도달 시 발송 중단. 긴급 보조 채널 전환은 제안 |
| send_request | Tenant EV-COM-01 | TNT_NAME_CONFLICT_REPEATED | 원인은 지자체·정정 정보 변경 번호 | 정정 후 재발만 한 번 처리. 이전 번호의 지연·중복은 tenant가 제외 |
| send_request | Integration EV-ITG-01 | 지자체 MASTER 웹 알림함 | 예외별 한 번 | CHECK_MISMATCH는 원본 정정 필요 확인 전까지 발신 측에서 제외 |

**F-NTF-05 공지 게시·열람·삭제** · 운영 공지의 지역·역할은 `notice.audience`의 `tenantIds`·`roles`에, 중요 공지의 시민 대상 서비스와 발송 기한은 `sources`·`sendValidUntil`에 둔다. 첫 대상 요청은 `audience_source`와 아웃박스에 함께 넣는다. 삭제는 공지 행을 잠그고 남은 전달을 생략하며 `delivery_attempt`에 `NOTICE_REMOVED`를 남긴다. `guard_notice_send`는 공지를 참조하는 발송 요청·알림함 저장·전달 및 새 발송 시도에서 게시 상태를 다시 확인한다. 개인 발송도 공지부터 잠그고 전송 직전에 상태와 기한을 다시 확인한다.

## 5. 공통 테이블

[공통 규격 10장](../공통_API·DB규격.md#10-공통-테이블)에 따른 서비스별 독립 테이블이다. 쓰기 성공과 같은 트랜잭션에 넣는다.

| 테이블 | 사용 | 적용 업무 |
|---|---|---|
| outbox_event | 사용 | EV-NTF-01 정책 처리 결과·EV-NTF-02 중요 공지 대상 요청, 운영 경보 후속 전달. 실제 푸시·팝업 선점은 delivery 사용 |
| processed_event | 사용 | 동일 이벤트 ID 차단. 다른 봉투로 재전송된 건은 업무 키와 버전도 검사 |
| idempotency_key | 사용 | 고유 업무 키가 없는 변경의 확정 응답만 보관. 인증 비밀과 일회 비밀번호는 저장 금지 |

| 수신 또는 변경 | 중복·순서 판정 키 | 재처리 기준 |
|---|---|---|
| EV-RNT-07·EV-BIL-03 / EV-TNT-04·05 | send_request의 서비스·종류·원인·대상·관할 | 실제 중지·종료 안내와 심사·발급 알림을 구분한다. EV-TNT-05는 지자체·배포 작업별 한 번 |
| EV-ACC-02·04 | processed_event와 계정·세션 및 기기 변경 순서 | 해당 등록만 해제, 이후 이전 등록 불가 |
| EV-ACC-11 시민 계정 보안 변경 | send_request의 ACCOUNT_SECURITY와 원인 번호·본인 | 소셜 연결·해제·전화번호 변경·비밀번호 재설정·계정 복구·복구 코드 재발급 확정 때 본인 앱 알림함과 유효 기기에 푸시. 최초 요청부터 24시간 미만, 같은 원인 한 번 |
| EV-POL-04 | policy_receipt 예약·순서와 버전·작업 | 과거 순서는 무시. 같은 순서 미완료만 이어서 처리 |
| EV-BIL-03 / EV-ACC-08 청구 운영 담당자 계정 상태 변경 | billing_assignment.task_id·assignment_no, billing_operator.state_version | 보류 중인 같은 순서 보완 외에는 증가할 때만 반영 |
| EV-FOP-03 | field_assignment 지역·작업·기사별 순서 | 다른 기사의 해제와 구분 |
| EV-COM-01 | send_request 발신 서비스·종류·원인·채널 | 운영 전용, 개인 알림함과 읽음 제외 |

## 6. 보존과 삭제

| 대상 | 보존 기준 | 만료·탈퇴·철거 처리 | 근거 |
|---|---|---|---|
| 알림·읽음 · inbox_item, read_receipt | 최초 저장 후 14일 미만 조회 | 조회 종료와 물리 파기는 별개. 업무와 공지 유지 | D-NTF-07·19 |
| 설정·등록·차단 · app_preference, web_preference, push_registration, session_block | 종료·권한 철회·만료 | 기기 등록만 해제, 탈퇴 시 전체 등록 삭제. 잔여 설정 파기 기한 협의 · 웹 설정은 계정 종료, 기기 등록은 해당 세션 종료 기준으로 구분 | D-NTF-03·04·08·35 |
| 공지·대상·회신 · notice, audience_source, audience_batch, audience_member, policy_receipt | 게시 종료 후 이력 기한 미정 | 게시 종료 시 이후 발송 중단, 이미 저장한 읽음 유지 | D-NTF-19·21·41 |
| 전달·시도·배정 사본 · delivery, delivery_attempt, send_request, field_assignment, billing_assignment, billing_operator | 유형별 유효 기한과 보관 기간 구분 | 도래 즉시 전송 중단. 처리 근거와 최소 식별값 별도 정리 | D-NTF-09·36·43 |
| web_connection | 만료 또는 종료까지 사용 | 대기 팝업을 중단하고 참조하는 전달 기록 정리 후 삭제한다. 접속을 세션 간 이관하지 않는다 | D-NTF-49 |
| session_block / push_registration | 절대 만료 및 늦은 등록 차단 기간 | 종료 표식을 먼저 커밋하고 일치하는 등록은 다음 트랜잭션에서 제거(D-NTF-53). 늦은 등록 거절, 새 세션은 유지. 만료·재처리 경계 재검사 뒤 표식 파기 | D-NTF-35·42 |
| account_block | 탈퇴 확정 뒤 지연 등록·재처리 가능 기간 | 이전 세션에서 온 기기 등록을 차단한다. 재사용 불가 확인 및 개인정보 보존 기준 승인 후 정리한다 | R-NTF-04 |
| read_receipt / inbox_item | 조회 가능 14일과 물리 보관 기한 구분 | 계정별 읽음과 정정 참조를 먼저 정리한 후 원래 알림 파기. 공유 역할 알림의 다른 계정 읽음 유지 | D-NTF-05·07 |
| delivery_attempt → delivery → send_request | 종료·만료 뒤 재처리 창 협의 | 만료 작업을 잠그고 대기 취소. 시도와 전달, 연결 알림함 정리 뒤 요청 파기. 원인 키 파기 후 오래된 재전송은 유효성부터 확인 | D-NTF-09·36 |
| billing_assignment / billing_operator | 종료 후 지연 재전송 대조 기간 | 해제 순서와 상태 버전을 남기고 활성 업무 없음 확인 후 파기. 사본이 없으면 팝업 보류 | D-NTF-46 |
| policy_receipt / audience_member | 회신·복구 기간 | 대상 회원과 묶음부터 제거. 내림 순서를 파기한 뒤 오래된 게시 요청은 원본 재확인 전 보류 | D-NTF-41 |
| outbox_event / processed_event / idempotency_key | 공통 규격 10장 기한은 제안 | 처리 중 행 제외. 재수신 시 업무 키·버전·폐쇄 여부를 다시 검사한다. 확정 응답에서 비밀·단기 자격 제외 | 공통 규격 10장 |
| device_cursor | 세션 만료와 지연 재시도 기간 중 유지(제안) | 등록 해제 시 마지막 순서만 남기고 재등록 시 더 큰 순서만 수락. 기기 참조의 파기 기한은 협의 | D-NTF-04·42 |
| 공통 | 전송 후 7일 · 수신 후 30일 · 멱등 키 24시간 모두 제안 | 만료 배치. 미전송 또는 미해결 건 제외 | 공통 규격 10장 |

## 7. 미정 및 협의 제안

**F-NTF-01 알림 수신 설정 · 기기별 조회 색인 생성 실패 시 복구(#662)**

아래 절차는 `V202701021605`의 `central_notification.ix_app_preference_device`에만 적용한다. [Flyway 전용 Job](../백엔드_디렉터리_설계.md#44-flyway)은 실패 이력이나 무효 색인을 자동으로 정리하지 않는다.

1. 배포를 멈추고 5초 잠금 대기의 원인이 된 쓰기·오래된 스냅샷과 진행 중인 색인 작업이 끝났는지 확인한다. 구조 변경 계정으로 `flyway_schema_history`와 실제 객체를 따로 확인한다.
2. 동명 객체가 없으면 4단계로 간다. 있으면 `pg_get_indexdef`로 3.1의 대상·정의(기본 옵션의 비유일 B-tree, `app_preference (device_id)`)를 대조하고 기존 설명과 `pg_index` 상태를 확인한다. 다른 객체이거나 정의·기존 설명이 다르면 변경을 멈추고 담당자와 확인한다. 정상 색인은 유지하고 4단계로 간다.
3. 이 작업이 남긴 동일 정의의 무효 색인(`indisvalid=false`)임을 확인한 경우에만 별도 승인 후 트랜잭션 밖에서 `REINDEX INDEX CONCURRENTLY central_notification.ix_app_preference_device`로 복구한다. 실패하거나 `indisvalid`·`indisready`·`indislive` 중 하나라도 거짓이면 다음 단계로 넘어가지 않는다.
4. 해당 판의 실패 이력이 있을 때만 다른 실패·누락·체크섬 등 이력 불일치가 없는지 확인하고 별도 승인을 받는다. 같은 배포본·스키마·위치(`db/common`, `db/migration`)로 Flyway `repair`를 실행하고 해당 실패 이력만 제거됐는지 확인한다. `repair`는 색인을 복구하지 않는다.
5. Job을 다시 실행하고 해당 판의 성공 이력, 색인 정의·설명과 세 상태가 모두 참인지 확인한 뒤 배포를 계속한다.

- F-NTF-03 알림 저장 및 전송의 `LOGIN_ID_ADDED`는 DB 호환용이다. 구버전 쓰기와 미처리 통지가 끝나고 보존 중인 해당 행도 없음을 확인한 뒤에만 별도 마이그레이션으로 허용 목록을 줄인다. 현재 알림의 발행·발송 대상에는 추가하지 않는다.

| 검토 사항 | 영향 범위 | 협의 대상 | 시점 |
|---|---|---|---|
| [제안] 대상 묶음 회신·누락 복구 | audience_source, audience_batch | 대상 제공 서비스 | 연동 전 |
| [제안] 발송 유효 시각 누락 처리, 운영 보조 채널 | delivery·운영 경보 | 발신자·인프라 | 발송 시험 전 |
| [제안] 기기 변경 순서·세션 차단 표식 및 개인 자료 보관 | push_registration, session_block | 앱·Account·운영 | 개인정보 검토 전 |
| [제안] 긴급 경보 보조 채널 및 청구 상태 대조 회신 | OPS, billing_operator | 인프라·Account·Billing | 장애 시험 전 |
| [제안] 웹 팝업 조회 주기 5초·무응답 30초 | web_connection, delivery | 웹 | 부하 시험 전 |
| [제안] 계정 전환까지 단조 증가하는 기기별 revision | device_cursor | 앱 | API 확정 전 |
