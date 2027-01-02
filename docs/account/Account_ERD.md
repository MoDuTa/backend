# Account ERD

- 담당 · 한일 / 중앙 `central_account` / 전용 계정 `central_account_app` (인프라에서 권한 구성)
- 기준 · [Account 기능명세서](./Account_기능명세서.md) · `b8e2d4a` 및 12/24 회원별 이관 대조·첫 로그인 전환과 보류(D-ACC-62·63·72·74·75·82~84) / [공통 규격](../공통_API·DB규격.md) / [공통 설계](../공통_설계문서.md)
- [실행 SQL](Account_ERD.sql) · 원문 미정 사항과 물리 구현 선택은 검토안이다.

## 1. 전체 그림

실선은 부모 PK 전체가 자식 PK에 포함되는 식별 관계다. 점선은 비식별 관계다. 다른 서비스 ID는 논리 참조로 둔다. 공통 테이블은 5장에서 설명한다.

```mermaid
erDiagram
    account {
        varchar account_id PK
    }
    citizen_profile {
        varchar account_id PK, FK
        varchar role_code FK
        bigint phone_key_version FK
    }
    account ||--o| citizen_profile : "시민"
    phone_key_epoch {
        bigint key_version PK
    }
    phone_key_epoch |o..o{ citizen_profile : "검색버전"
    staff_contact {
        bigint contact_id PK
        varchar account_id FK
        varchar tenant_id FK
        varchar role_code FK
    }
    account ||..o{ staff_contact : "담당자"
    account |o..o{ staff_contact : "관할"
    security_ticket {
        varchar ticket_hash PK
        varchar account_id FK
    }
    account |o..o{ security_ticket : "보안 변경 재인증"
    social_ticket {
        varchar ticket_hash PK
        varchar account_id FK
    }
    account |o..o{ social_ticket : "본인 세션"
    social_link {
        varchar provider PK
        varchar subject_key PK
        varchar account_id FK
    }
    citizen_profile ||..o{ social_link : "소셜"
    staff_request {
        bigint record_id PK
        varchar target_id FK
    }
    account |o..o{ staff_request : "처리대상"
    phone_challenge {
        varchar challenge_id PK
        varchar account_id FK
    }
    account |o..o{ phone_challenge : "인증대상"
    signup_proof {
        varchar proof_hash PK
        varchar account_id FK
    }
    account |o..o{ signup_proof : "신청"
    login_session {
        varchar account_id PK, FK
    }
    account ||--o| login_session : "현재세션"
    withdrawal_request {
        varchar withdrawal_id PK
        varchar account_id FK
    }
    account ||..o{ withdrawal_request : "탈퇴"
    withdrawal_replay {
        bigint replay_no PK
        varchar withdrawal_id FK
    }
    withdrawal_request ||..o{ withdrawal_replay : "재전송"
    withdrawal_result_replay {
        varchar withdrawal_id PK,FK
    }
    withdrawal_request ||--o| withdrawal_result_replay : "자동 재전송 원본"
    withdrawal_replay_region {
        varchar withdrawal_id PK,FK
        varchar tenant_id PK
    }
    withdrawal_result_replay ||--o{ withdrawal_replay_region : "최초 지역별 참조"
    driver_stop_request {
        varchar stop_id PK
        varchar tenant_id FK
        varchar driver_id FK
    }
    account ||..o{ driver_stop_request : "현장계정"
    tenant_followup {
        varchar tenant_id PK
    }
    migration_check {
        varchar check_id PK
        varchar tenant_id FK
        varchar legacy_org_id FK
    }
    migration_agency ||..o{ migration_check : "기한적용"
    migration_source {
        varchar source_id PK
        varchar account_id FK
        bytea phone_cipher
        bytea name_cipher
        bytea birth_date_cipher
        integer retention_years
        varchar retention_final_id
        varchar retention_previous_id
        varchar retention_source_version
    }
    account |o..o{ migration_source : "연결"
    migration_match {
        varchar check_id PK, FK
        varchar source_id PK, FK
        varchar tenant_id FK
        varchar member_ref_hash
    }
    migration_check ||--o{ migration_match : "검사"
    migration_source ||--o{ migration_match : "검사대상"
    migration_receipt {
        varchar request_id PK
        varchar tenant_id FK
        varchar migration_id FK
        varchar source_id FK
        varchar check_id FK
        varchar member_ref_hash
        varchar first_result
        text first_reason
        varchar close_reason
        varchar close_type
        timestamptz closed_at
        varchar rejected_ref_hash
    }
    migration_scope ||..o{ migration_receipt : "등록범위"
    migration_check ||..o{ migration_receipt : "검사판"
    migration_source ||..o{ migration_receipt : "원천"
    migration_request {
        varchar request_id PK
        varchar tenant_id FK
        varchar migration_id FK
        varchar check_id FK
        varchar source_id FK
        varchar previous_request_id FK
        varchar input_hash FK
        varchar account_id FK
        varchar withdrawal_id FK
        varchar pass_receipt_id
        varchar final_result FK
        varchar original_request_id FK
        uuid first_login_event_id
        timestamptz first_login_completed_at
        varchar close_type
        timestamptz closed_at
    }
    migration_match |o..o{ migration_request : "대조"
    migration_request |o..o{ migration_request : "정정"
    account |o..o{ migration_request : "등록"
    withdrawal_request |o..o{ migration_request : "종료"
    migration_request |o..o{ migration_request : "최초결과"
    migration_guidance {
        varchar request_id PK, FK
        varchar tenant_id FK
    }
    migration_request ||--o| migration_guidance : "종료안내"
    migration_scope {
        varchar tenant_id PK, FK
        varchar migration_id PK
        varchar legacy_org_id FK
    }
    guidance_member {
        varchar tenant_id PK, FK
        varchar migration_id PK, FK
        varchar request_id PK, FK
    }
    migration_agency ||..o{ migration_scope : "기관별이관"
    migration_scope ||..o{ migration_request : "요청범위"
    migration_request ||--o| guidance_member : "최신명단"
    cleanup_run {
        varchar run_id PK
    }
    auth_cleanup_retry {
        varchar run_id PK, FK
        varchar target_type PK
        varchar target_hash PK
    }
    cleanup_run ||--o{ auth_cleanup_retry : "인증자료재처리"
    audit_receipt {
        uuid event_id PK
    }
    recovery_code {
        varchar code_id PK
        varchar account_id FK
    }
    citizen_profile ||..o{ recovery_code : "복구"
    driver_stop_submission {
        varchar actor_id PK
        varchar tenant_id PK, FK
        varchar submission_id PK
        varchar driver_id FK
        varchar stop_id FK
    }
    driver_stop_request ||..o{ driver_stop_submission : "제출통합"
    session_sync {
        varchar account_id PK, FK
        bigint record_no PK
    }
    account ||--o{ session_sync : "세션기록"
    used_refresh {
        varchar token_hash PK
        varchar account_id FK
    }
    account ||..o{ used_refresh : "회전기록"
    withdrawal_attempt {
        varchar attempt_id PK
        varchar withdrawal_id FK
        varchar assignment_ref FK
    }
    withdrawal_request ||..o{ withdrawal_attempt : "잠금시도"
    migration_agency {
        varchar tenant_id PK
        varchar legacy_org_id PK
    }
    first_login_application {
        varchar signup_request_id PK
        varchar account_id FK
    }
    account ||..o{ first_login_application : "첫로그인"
    manual_check {
        varchar manual_check_id PK
        varchar withdrawal_id FK
        varchar stop_id FK
        varchar assignee_id FK
    }
    withdrawal_request |o..o{ manual_check : "수동확인"
    driver_stop_request |o..o{ manual_check : "수동확인"
    account |o..o{ manual_check : "배정"
    manual_check |o..o{ withdrawal_attempt : "수동시도"
```

### 관계와 선택성

정방향은 부모 한 건에 대한 자식 수다. 최소 한 건인 경우 생성 트랜잭션이 책임진다. 복합 FK의 선택 컬럼이 NULL이면 링크가 없다. 모든 물리 FK의 삭제 규칙은 RESTRICT다.

| 부모 | 자식 | 정방향 | 역방향 | 형태 | 자식 → 부모 | 목적 |
|---|---|---|---|---|---|---|
| phone_key_epoch | citizen_profile | 0..N | 0..1 | 비식별 | `phone_key_version` → `key_version` | 전국 번호 검색 버전 통일 |
| account | citizen_profile | 0..1 | 1 | 식별 | `account_id,role_code` → `account_id,role_code` | 시민 |
| account | staff_contact | 0..N | 1 | 비식별 | `account_id,role_code` → `account_id,role_code` | 담당자 |
| account | staff_contact | 0..N | 0..1 | 비식별 | `tenant_id,account_id` → `tenant_id,account_id` | 관할 |
| account | security_ticket | 0..N | 0..1 | 비식별 | `account_id` → `account_id` | 재인증 본인 |
| account | social_ticket | 0..N | 0..1 | 비식별 | `account_id` → `account_id` | 연결·해제·탈퇴 재인증 본인 |
| citizen_profile | social_link | 0..N | 1 | 비식별 | `account_id` → `account_id` | 소셜 |
| account | staff_request | 0..N | 0..1 | 비식별 | `target_id` → `account_id` | 처리대상 |
| account | phone_challenge | 0..N | 0..1 | 비식별 | `account_id` → `account_id` | 인증대상 |
| account | signup_proof | 0..N | 0..1 | 비식별 | `account_id` → `account_id` | 신청 |
| account | login_session | 0..1 | 1 | 식별 | `account_id` → `account_id` | 현재세션 |
| account | withdrawal_request | 0..N | 1 | 비식별 | `account_id` → `account_id` | 탈퇴 |
| withdrawal_request | withdrawal_replay | 0..N | 1 | 비식별 | `withdrawal_id` → `withdrawal_id` | 재전송 |
| withdrawal_request | withdrawal_result_replay | 0..1 | 1 | 식별 | `withdrawal_id` → `withdrawal_id` | 자동 재전송 원본 |
| withdrawal_result_replay | withdrawal_replay_region | 0..N | 1 | 식별 | `withdrawal_id` → `withdrawal_id` | 최초 지역별 참조 |
| account | driver_stop_request | 0..N | 1 | 비식별 | `tenant_id,driver_id` → `tenant_id,account_id` | 현장계정 |
| migration_agency | migration_check | 0..N | 1 | 비식별 | `tenant_id,legacy_org_id` → `tenant_id,legacy_org_id` | 기한적용 |
| account | migration_source | 0..N | 0..1 | 비식별 | `account_id` → `account_id` | 연결 |
| migration_check | migration_match | 0..N | 1 | 식별 | `tenant_id,check_id` → `tenant_id,check_id` | 검사 |
| migration_source | migration_match | 0..N | 1 | 식별 | `tenant_id,source_id` → `tenant_id,source_id` | 검사대상 |
| migration_match | migration_request | 0..N | 0..1 | 비식별 | `tenant_id,check_id,source_id,input_hash` → `tenant_id,check_id,source_id,input_hash` | 대조 |
| migration_request | migration_request | 0..N | 0..1 | 비식별 | `tenant_id,previous_request_id` → `tenant_id,request_id` | 정정 |
| account | migration_request | 0..N | 0..1 | 비식별 | `account_id` → `account_id` | 등록 |
| withdrawal_request | migration_request | 0..N | 0..1 | 비식별 | `withdrawal_id` → `withdrawal_id` | 종료 |
| migration_request | migration_request | 0..N | 0..1 | 비식별 | `tenant_id,original_request_id,source_id,account_id,final_result` → `tenant_id,request_id,source_id,account_id,final_result` | 최초결과 |
| migration_request | migration_guidance | 0..1 | 1 | 식별 | `tenant_id,request_id` → `tenant_id,request_id` | 종료안내 |
| migration_agency | migration_scope | 0..N | 1 | 비식별 | `tenant_id,legacy_org_id` → `tenant_id,legacy_org_id` | 승인 기관 |
| migration_scope | migration_receipt | 0..N | 1 | 비식별 | `tenant_id,migration_id` → `tenant_id,migration_id` | 최초 등록 범위 |
| migration_source | migration_receipt | 0..N | 1 | 비식별 | `tenant_id,source_id` → `tenant_id,source_id` | 원천별 중복 요청 |
| migration_check | migration_receipt | 0..N | 1 | 비식별 | `tenant_id,check_id` → `tenant_id,check_id` | 사전 검사 판 |
| migration_scope | migration_request | 0..N | 1 | 비식별 | `tenant_id,migration_id` → `tenant_id,migration_id` | 인수 0건인 범위도 유지 |
| migration_request | guidance_member | 0..1 | 1 | 식별 | `tenant_id,migration_id,request_id` → `tenant_id,migration_id,request_id` | 동일 범위에서 연결 확인한 요청 |
| citizen_profile | recovery_code | 0..N | 1 | 비식별 | `account_id` → `account_id` | 복구 수단 |
| driver_stop_request | driver_stop_submission | 0..N | 1 | 비식별 | `tenant_id,driver_id,stop_id` → `tenant_id,driver_id,stop_id` | 제출통합 |
| account | session_sync | 0..N | 1 | 식별 | `account_id` → `account_id` | 세션기록 |
| account | used_refresh | 0..N | 1 | 비식별 | `account_id` → `account_id` | 회전기록 |
| withdrawal_request | withdrawal_attempt | 0..N | 1 | 비식별 | `withdrawal_id` → `withdrawal_id` | 잠금시도 |
| cleanup_run | auth_cleanup_retry | 0..N | 1 | 식별 | `run_id` → `run_id` | 인증자료재처리 |
| account | first_login_application | 0..N | 1 | 비식별 | `account_id` → `account_id` | 첫로그인 |
| withdrawal_request | manual_check | 0..N | 0..1 | 비식별 | `withdrawal_id` → `withdrawal_id` | 수동확인(탈퇴 미확정·확정 통지 충돌) |
| driver_stop_request | manual_check | 0..N | 0..1 | 비식별 | `stop_id` → `stop_id` | 수동확인(기사 중지 미확정) |
| account | manual_check | 0..N | 0..1 | 비식별 | `assignee_id` → `account_id` | 배정 |
| manual_check | withdrawal_attempt | 0..N | 0..1 | 비식별 | `assignment_ref` → `manual_check_id` | 수동시도 |

## 2. 테이블 목록

| 테이블 | 한 행의 뜻 | 명세 0.2 또는 보조 업무 | 스키마 | 예상 건수 산정 근거 |
|---|---|---|---|---|
| `account` | 로그인 주체 한 명 | 시민계정·관리자계정·배송기사계정 | central_account | 계정 누계와 미완료 가입 |
| `phone_key_epoch` | 전화번호 검색 키의 현재 버전 | 개인정보 보호 정보 | central_account | 전국 1건 |
| `citizen_profile` | 파기할 시민 식별 정보 | 시민계정 | central_account | 탈퇴 전 회원 수 |
| `staff_contact` | 현직 및 교체된 담당자 한 명 | 관리자계정·배송기사계정 | central_account | 교체 수와 현직 수 |
| `security_ticket` | 보안 변경 인가와 증표 | 시민 재인증 | central_account | 최근 10분 발급과 만료 정리 대기 건수 |
| `social_ticket` | 일회용 인가와 증표, 해제 기록 | 소셜 인가와 증표 | central_account | 최근 5분 발급·해제 건수와 만료 정리 대기 건수 |
| `social_link` | 제공자별 로그인 수단 | 시민계정 | central_account | 실제 연결 건수 |
| `staff_request` | 최초 입력 대조 및 확정 결과 | 발급요청·변경요청 | central_account | 발급·변경 요청 수 |
| `phone_challenge` | Octomo 인증 요청 | 전화번호 확인 | central_account | 목적별 시도 수 |
| `signup_proof` | 일회 확인값 한 건 | 가입증표·첫로그인신청 | central_account | 유효 및 정리 전 증표 수 |
| `login_session` | 현재 세션 | 세션 | central_account | 계정당 최대 한 개 |
| `withdrawal_request` | 시민의 탈퇴 시도 | 탈퇴요청 | central_account | 시도 누계 |
| `withdrawal_replay` | 충돌 복구 근거 | 탈퇴요청 | central_account | 재발송 건수 |
| `withdrawal_result_replay` | 탈퇴 결과 자동 재전송 원본과 진행 회차 | 탈퇴요청 | central_account | 저장을 켠 뒤 완료된 요청별 한 건 |
| `withdrawal_replay_region` | 탈퇴 확정의 최초 지역별 대상 | 탈퇴요청 | central_account | 확정 요청별 대상 지역 수 |
| `driver_stop_request` | 기사 한 명의 중지 시도 | 기사중지요청 | central_account | 시도 누계 |
| `tenant_followup` | Tenant 반영 지점 | 지자체후속처리기록 | central_account | 관리 지역 수 |
| `migration_check` | 기관 전체 확정본의 검사 | 기관별사전검사 | central_account | 기관별 확정본 수 |
| `migration_source` | 원천 회원의 고유 참조 | 기관별사전검사·회원이관건 | central_account | 대조 중인 회원 수 |
| `migration_match` | 원천별 중복 검사 | 기관별사전검사 | central_account | 확정본별 회원 수 |
| `migration_receipt` | 검증된 등록 요청 번호 하나 | 회원이관건 | central_account | 중복·보류·거절 포함 등록 요청 수 |
| `migration_request` | 회원별 반영·인수 기록 | 회원이관건·이관지역·종료안내 | central_account | 반영 요청 번호 수 |
| `migration_guidance` | 연결된 미완료 이관의 최소 안내 제안 | 이관지역·종료안내 | central_account | 기한 내 미완료 수 |
| `cleanup_run` | 정리·복구 회차 제안 | 지자체후속처리기록·가입증표 | central_account | 정리 회차 수 |
| `auth_cleanup_retry` | 만료 인증 자료 정리 재처리 대상 | 인증 자료 정리 회차 | central_account | 회차별 미처리 건수 |
| `audit_receipt` | EV-ACC-06 대조 근거 제안 | 작업감사 | central_account | 감사 이벤트 수 |
| `recovery_code` | 일회용 복구 코드 | 시민 계정 | central_account | 발급 건수 |
| `driver_stop_submission` | 제출별 최초 입력과 중지 요청 연결 | 기사중지제출 | central_account | 중지 제출 수 |
| `session_sync` | 계정 기록 순번별 Redis 반영 작업 | 세션반영 | central_account | 세션 변경 수 |
| `used_refresh` | 사용한 리프레시 토큰의 세션 근거 | 토큰회전 | central_account | 미만료 교체 토큰 수 |
| `withdrawal_attempt` | 탈퇴 잠금의 대상별 선점 시도 | 탈퇴확인 | central_account | 요청별 호출 수 |
| `migration_agency` | 기관 최초 검사에서 받은 보관 종료 시각 | 기관보관기한 | central_account | 지역·기관 수 |
| `first_login_application` | 증표 수명과 분리한 첫 로그인 동의 | 첫로그인신청 | central_account | 회원별 신청 수 |
| `manual_check` | 자동 처리로 결론을 내지 못한 요청의 수동 확인 한 건 | 수동확인건 | central_account | 수동 대상 전환·충돌 등록 건수 |
| `migration_scope` | 이관 범위와 최신 종료 안내 명단 | 종료 안내 명단 | central_account | 원래 지역·이관 번호별 한 건 |
| `guidance_member` | 최신 안내 명단에서 연결을 확인한 계정 요청 | 종료 안내 명단 | central_account | 범위별 고유 요청 번호 수 |

### 기능별 연결

| 기능 | 이름 | 데이터 연결 |
|---|---|---|
| [F-ACC-01](Account_기능명세서.md#f-acc-01--시민-전화번호-회원가입) | 시민 전화번호 회원가입 | account, citizen_profile, phone_challenge, recovery_code, signup_proof, session_sync, phone_key_epoch, migration_source, migration_request, migration_match, migration_scope, migration_agency, tenant_followup |
| [F-ACC-02](Account_기능명세서.md#f-acc-02--시민-소셜-로그인) | 시민 소셜 로그인 | account, citizen_profile, social_link, social_ticket, login_session, session_sync, signup_proof(번호 재인증만), audit_receipt, outbox_event |
| [F-ACC-03](Account_기능명세서.md#f-acc-03--로그인) | 로그인 | account, staff_contact, login_session, session_sync |
| [F-ACC-04](Account_기능명세서.md#f-acc-04--토큰-재발급) | 토큰 재발급 | account, login_session, session_sync, used_refresh |
| [F-ACC-05](Account_기능명세서.md#f-acc-05--로그아웃) | 로그아웃 | account, login_session, session_sync, used_refresh |
| [F-ACC-06](Account_기능명세서.md#f-acc-06--시민-비밀번호-재설정) | 시민 비밀번호 재설정 | account, citizen_profile, phone_challenge, recovery_code, session_sync, phone_key_epoch |
| [F-ACC-07](Account_기능명세서.md#f-acc-07--비밀번호-변경) | 비밀번호 변경 | account, login_session, tenant_followup, session_sync |
| [F-ACC-08](Account_기능명세서.md#f-acc-08--시민-내-정보-조회) | 시민 내 정보 조회 | account, citizen_profile, social_link, migration_source, migration_request, migration_guidance, migration_scope, guidance_member |
| [F-ACC-09](Account_기능명세서.md#f-acc-09--시민-회원-탈퇴) | 시민 회원 탈퇴 | account, citizen_profile, social_link, social_ticket, security_ticket, recovery_code, used_refresh, signup_proof, first_login_application, login_session, withdrawal_request, withdrawal_result_replay, withdrawal_replay_region, outbox_event, migration_source, migration_request, migration_receipt, phone_challenge, session_sync, withdrawal_attempt |
| [F-ACC-10](Account_기능명세서.md#f-acc-10--탈퇴-결과-조회) | 탈퇴 결과 조회 | withdrawal_request |
| [F-ACC-11](Account_기능명세서.md#f-acc-11--관리자-계정-발급) | 관리자 계정 발급 | account, staff_contact, staff_request, audit_receipt |
| [F-ACC-12](Account_기능명세서.md#f-acc-12--관리자-계정-조회) | 관리자 계정 조회 | account, staff_contact |
| [F-ACC-13](Account_기능명세서.md#f-acc-13--관리자-계정-변경) | 관리자 계정 변경 | account, staff_contact, staff_request, audit_receipt, session_sync, manual_check |
| [F-ACC-14](Account_기능명세서.md#f-acc-14--배송기사-계정-발급) | 배송기사 계정 발급 | account, staff_contact, staff_request, audit_receipt |
| [F-ACC-15](Account_기능명세서.md#f-acc-15--배송기사-계정-조회) | 배송기사 계정 조회 | account, staff_contact, driver_stop_request |
| [F-ACC-16](Account_기능명세서.md#f-acc-16--배송기사-정보-수정재개재발급) | 배송기사 정보 수정·재개·재발급 | account, staff_contact, staff_request, driver_stop_request, audit_receipt, session_sync |
| [F-ACC-17](Account_기능명세서.md#f-acc-17--배송기사-계정-사용-중지) | 배송기사 계정 사용 중지 | account, driver_stop_request, audit_receipt, driver_stop_submission |
| [F-ACC-18](Account_기능명세서.md#f-acc-18--지자체-master-발급) | 지자체 MASTER 발급 | account, staff_contact, staff_request, tenant_followup, audit_receipt |
| [F-ACC-19](Account_기능명세서.md#f-acc-19--서명-공개키-제공) | 서명 공개키 제공 | 외부 키 관리의 공개키만 제공. 개인키 DB 저장 없음 |
| [F-ACC-20](Account_기능명세서.md#f-acc-20--세션계정-상태-확인) | 세션·계정 상태 확인 | account, login_session, tenant_followup, session_sync |
| [F-ACC-21](Account_기능명세서.md#f-acc-21--지자체-이용자-최소-정보-제공) | 지자체 이용자 최소 정보 제공 | account, citizen_profile |
| [F-ACC-22](Account_기능명세서.md#f-acc-22--사용-중인-배송기사-수-제공) | 사용 중인 배송기사 수 제공 | account |
| [F-ACC-23](Account_기능명세서.md#f-acc-23--지자체-상태-변경-반영) | 지자체 상태 변경 반영 | account, staff_contact, login_session, driver_stop_request, tenant_followup, migration_source, migration_request, migration_guidance, audit_receipt, session_sync, migration_scope, guidance_member |
| [F-ACC-24](Account_기능명세서.md#f-acc-24--미완료-가입만료-자료-정리) | 미완료 가입·만료 자료 정리 | account, citizen_profile, social_link, phone_challenge, signup_proof, withdrawal_request, migration_check, migration_source, migration_match, migration_request, migration_guidance, cleanup_run, auth_cleanup_retry, recovery_code, used_refresh, migration_agency, first_login_application, migration_scope, guidance_member |
| [F-ACC-25](Account_기능명세서.md#f-acc-25--배송기사-계정-중지-결과-재확인) | 배송기사 계정 중지 결과 재확인 | account, driver_stop_request, cleanup_run, driver_stop_submission, manual_check, outbox_event |
| [F-ACC-26](Account_기능명세서.md#f-acc-26--시민-탈퇴-결과-재확인) | 시민 탈퇴 결과 재확인 | account, citizen_profile, social_link, social_ticket, security_ticket, recovery_code, used_refresh, signup_proof, first_login_application, login_session, withdrawal_request, withdrawal_result_replay, withdrawal_replay_region, outbox_event, withdrawal_replay, migration_source, migration_request, migration_receipt, phone_challenge, cleanup_run, audit_receipt, session_sync, withdrawal_attempt, manual_check |
| [F-ACC-27](Account_기능명세서.md#f-acc-27--시민-소셜-계정-연결) | 시민 소셜 계정 연결 | account, social_link, social_ticket, login_session, audit_receipt, outbox_event |
| [F-ACC-28](Account_기능명세서.md#f-acc-28--배송기사-사본-대조용-조회) | 배송기사 사본 대조용 조회 | account, staff_contact, driver_stop_request, session_sync |
| [F-ACC-29](Account_기능명세서.md#f-acc-29--이관-회원-일괄-등록) | 이관 회원 일괄 등록 | account, citizen_profile, migration_check, migration_source, migration_match, migration_receipt, migration_request, migration_guidance, migration_agency, migration_scope, guidance_member, phone_key_epoch, first_login_application, signup_proof, phone_challenge |
| [F-ACC-30](Account_기능명세서.md#f-acc-30--이관-회원-첫-로그인) | 이관 회원 첫 로그인 | account, citizen_profile, phone_challenge, recovery_code, signup_proof, migration_check, migration_source, migration_request, audit_receipt, session_sync, first_login_application, phone_key_epoch, migration_match |
| [F-ACC-31](Account_기능명세서.md#f-acc-31--수동-확인-건-조회배정) | 수동 확인 건 조회·배정 | account, withdrawal_request, driver_stop_request, manual_check, audit_receipt |
| F-ACC-32 | 전화번호 변경 | security_ticket, social_link, citizen_profile, phone_challenge, signup_proof, login_session, migration_request, audit_receipt, phone_key_epoch, account, migration_source, migration_match, first_login_application, session_sync |
| F-ACC-33 | 계정 복구 | security_ticket, citizen_profile, recovery_code, phone_challenge, social_link, login_session, audit_receipt, phone_key_epoch, account, migration_source, migration_request, migration_match, first_login_application, session_sync |
| F-ACC-34 | 복구 코드 재발급 | account, login_session, social_link, security_ticket, recovery_code, audit_receipt, outbox_event, idempotency_key |
| F-ACC-36 | 시민 아이디 찾기 | account, citizen_profile, social_link, phone_challenge, audit_receipt, phone_key_epoch, migration_request, migration_match |

## 3. 테이블 정의

¹ 숫자는 F-ACC- 접미사로 해당 데이터의 생성·조회·검증 범위다. ² D는 D-ACC- 접미사다. 결정은 업무 근거이며 물리 제약과 인덱스는 설계안이다. 생성·갱신 시각은 공통 규격 5장, 타입은 7.1을 따른다. 내부 이력 순번은 IDENTITY가 발급한다. 업데이트 시 공통 트리거가 updated_at을 기록한다.
F-ACC-30은 이전 확인값을 INVALID로 바꾼 뒤 같은 신청을 재사용한다. F-ACC-29는 원천 행을 잠그고 최초 소유자와 결과를 고정한다. F-ACC-26은 10번째 미확정 시 handoff_withdrawal로 활성 자동 시도를 닫고 경보, 수동 확인 건(`manual_check`)과 함께 이관한다. 이후에는 그 건을 배정받은 담당자의 수동 시도만 허용한다(`guard_attempt()`). F-ACC-25는 handoff_driver_stop으로 같은 트랜잭션에서 ROOT 경보와 건을 함께 만든다. 원 요청이 확정·거절로 끝나면 어느 경로든 같은 트랜잭션에서 열린 건을 닫는다(`close_manual_check()`). [공통 API·DB 규격 5장](../공통_API·DB규격.md#5-db와-redis)에 따라 RLS는 사용하지 않는다. 지자체 관리자의 관할 데이터 조회 시 account 애플리케이션이 Gateway가 검증해 전달한 `X-User-Tenant-ID`를 `tenant_id` 조회 조건에 넣는다.

<a id="acc-storage-format"></a>

**저장 형식과 버전 전환** · [Account D-ACC-75~77](Account_기능명세서.md#acc-key-rotation)

| 구분 | 물리 형식과 검증 |
|---|---|
| `*_cipher` | AES-256-GCM. 형식 0x01(1바이트), 키 버전(8바이트 양수, 큰 바이트부터), 키마다 중복 없이 생성한 nonce(12바이트), 암호문(1바이트 이상), 인증 태그(16바이트) 순서다. AAD는 형식·버전과 길이로 구분한 스키마·테이블·PK·컬럼이다. DB는 최소 길이와 형식만 검사하고 Account가 키 버전·태그·AAD를 검증한다. |
| `phone_key`·`identity_key`·`birth_date_key`·`code_hash` | 각각 다른 Vault 키로 계산한 HMAC-SHA256 전체 32바이트를 소문자 16진수 64자로 저장한다. 각 값과 `*_version`을 함께 쓰고 함께 비운다. 본인 대조의 각 UTF-8 요소 길이는 4바이트 큰 바이트 순서로 붙인다. 복구 코드는 같은 방식으로 계정 번호·발급 번호·코드 원문을 결합한다. 키 원문과 복구 원문은 저장하지 않는다. |
| `password_hash` | Argon2id PHC 문자열에 버전, 비용, 비밀번호별 무작위 salt와 검증값을 함께 둔다. 검증된 라이브러리를 사용하고 초기 하한은 메모리 19 MiB·반복 2·병렬도 1로 둔다. 부하 시험 후 조정하며 로그인 성공 시 기존 검증값과 자격 증명 버전이 그대로일 때만 비용을 올린다. 로그인 식별자·회원 번호, JWT 서명 키, 멱등·원본 대조값은 해당 교체 대상에서 제외한다. |

**전화번호 검색 키 교체** · 최초 검색 키는 버전 1이다. 번호 점유를 변경하거나 문자 요청을 만들 때 현재 버전 행을 `FOR SHARE`로 먼저 잠근다. 주입된 키 버전과 일치하지 않으면 쓰지 않는다. 운영 중 버전 행을 삭제하거나 버전 번호를 재사용하지 않는다.

1. 두 Pod의 관련 작업을 멈추고 한 트랜잭션에서 `phone_key_epoch` 한 행을 `FOR UPDATE`로 잠근다. `SET CONSTRAINTS fk_citizen_profile_phone_key_epoch DEFERRED`로 이 FK만 지연한다. 기존 번호 유일 인덱스는 계속 적용한다.
2. 모든 번호 보유 프로필을 잠그고 등록 후보까지 포함해 이전 검색값을 검증한다. 버전 행과 프로필의 검색값·버전을 새 버전으로 갱신한다. 누락 수 0건과 점유 건수를 확인한 뒤 `SET CONSTRAINTS fk_citizen_profile_phone_key_epoch IMMEDIATE`로 검증하고 커밋한다. 실패하면 전부 롤백한다. 이전 키만 주입된 Pod는 재시작 전까지 쓰기를 차단한다. 전환 후 문제가 발생해도 버전 번호를 되돌리지 않고 쓰기를 멈춘 뒤 검증된 상위 버전으로 재전환한다.
3. `phone_challenge`는 발급 당시 키 버전과 검색값을 변경할 수 없다. 제한 시간에 포함되는 각 버전의 번호 검색값으로 합산한다. `migration_match`는 검사 당시 버전을 보존할 수 있어 두 테이블은 현재 버전에 FK를 걸지 않는다. 검사 중에는 버전을 고정하고 완료된 검사에서만 검증을 거쳐 전환한다. 재처리 시 원본 증빙을 확인하고 이전 값과 버전을 조건으로 필요한 대조값을 갱신한다. 같은 프로필로 이관할 원천이 여럿이면 각 검사 행을 검증하고 같은 거래에서 버전을 맞춘다. 하나라도 확인하지 못하면 이전 전체를 취소한다. 기존 검사 판정과 `input_hash`는 유지한다. `guard_migration()`은 이관 자료가 제공한 항목의 버전과 값을 확인한다. 버전이 다르면 판정을 중단하고 재검증한다.
4. 기관에 이름이나 생년월일이 없으면 해당 대조값과 버전을 계속 비워 둔다. 값은 있지만 원문을 다시 읽을 수 없으면 해당 버전 키를 검증 전용으로 유지한다. 회원 입력으로 기관 자료를 채우지 않는다. 확인이 불가능한 경우는 F-ACC-29 E6을 따른다. 재암호화는 PK와 이전 암호문이 일치하는 행에만 적용하며 이미 만료되거나 파기된 값을 되살리지 않는다.

**키별 교체와 장애 처리** · Account 내부 기준이다. 키 배포·복원 시험·폐기 승인 절차는 인프라 협의 제안이다.

- 키는 용도별로 분리하고 서명 키와 공유하지 않는다. 배포 전 Vault에서 두 Pod에 이전·신규 버전을 주입해 시험값으로 확인한다. 준비되지 않은 Pod에서는 해당 업무를 열지 않는다.
- 암호문은 최신 키로 쓰고 이전 키는 읽기에만 사용한다. 수정할 수 없는 인증 문자는 확인·무효·만료 시 삭제한다.
- 전국 전화번호 검색에는 지자체를 섞지 않고 국내 010 숫자 11자리를 사용한다. 이름 대조에는 `PHONE_NAME`·정규화 번호·공백을 뺀 이름을, 생년월일 대조에는 `PHONE_BIRTH_DATE`·정규화 번호·생년월일(`YYYY-MM-DD`)을 순서대로 쓴다. 생년월일만으로 검색하거나 대조값을 만들지 않는다. `CI`는 향후 출처로만 구분한다. 이전 대조값을 다시 해시하지 않는다.
- 이전 복구 키는 남은 코드 검증에만 쓴다. 즉시 폐기가 필요하면 코드를 무효화하고 F-ACC-34로 재발급한다. 유출 의심 키는 차단한다.
- 버전별 잔여 행·인증 한도·이관 증빙·복구 코드·복원용 백업의 의존성을 확인한 뒤 폐기한다. 기록은 용도·버전·건수·결과만 남긴다.

### 3.1 account

로그인 주체 한 명<br>
F-ACC-01 · F-ACC-02 · F-ACC-03 · F-ACC-04 · F-ACC-05 · F-ACC-06 · F-ACC-07 · F-ACC-08 · F-ACC-09 · F-ACC-11 · F-ACC-12 · F-ACC-13 · F-ACC-14 · F-ACC-15 · F-ACC-16 · F-ACC-17 · F-ACC-18 · F-ACC-20 · F-ACC-21 · F-ACC-22 · F-ACC-23 · F-ACC-24 · F-ACC-25 · F-ACC-26 · F-ACC-27 · F-ACC-28 · F-ACC-29 · F-ACC-30<br>
D-ACC-01 · D-ACC-02 · D-ACC-03 · D-ACC-05 · D-ACC-15 · D-ACC-26 · D-ACC-27 · D-ACC-36 · D-ACC-46 · D-ACC-50

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `account_id` PK | varchar(40) | N | 없음 | 시민이면 회원 번호, 직원이면 계정 번호 | 01·02·03·04·05·06·07·08·09·11·12·13·14·15·16·17·18·20·21·22·23·24·25·26·27·28·29·30 |
| `role_code` | varchar(32) | N | 없음 | 고정 유형 | 01·02·03·04·05·06·07·08·09·11·12·13·14·15·16·17·18·20·21·22·23·24·25·26·27·28·29·30 |
| `tenant_id` | varchar(3) | Y | 없음 | Tenant 소속, 중앙·시민은 없음 | 01·02·03·04·05·06·07·08·09·11·12·13·14·15·16·17·18·20·21·22·23·24·25·26·27·28·29·30 |
| `login_id` | text | Y | 없음 | 직원 고정 로그인 ID. 운영 담당자는 account_op_ 또는 billing_op_와 역할별 순번(0001부터). 시민은 시민 아이디(영문 소문자로 시작하는 영문 소문자·숫자 5~20자(안), 소문자로 저장). 첫 로그인 전·탈퇴 계정은 NULL | 01·03·07·11·12·13·14·15·16·18·30·36 |
| `status` | varchar(32) | N | 없음 | 계정 상태 | 01·02·03·04·05·06·07·08·09·11·12·13·14·15·16·17·18·20·21·22·23·24·25·26·27·28·29·30 |
| `password_hash` | text | Y | 없음 | Argon2id PHC 문자열, 시민은 첫 로그인 전·탈퇴 시 없음 | 01·03·06·07·11·13·14·16·18·30 |
| `credential_version` | bigint | N | 1 | 비밀번호 등 자격 변경 순번 | 01·03·06·07·11·13·14·16·18·30 |
| `state_version` | bigint | N | 1 | 계정 전파 버전, 기사 정보 변경 포함 | 03·11·13·14·16·17·20·23·25·28 |
| `session_version` | bigint | N | 0 | 계정별 로그인 세대 | 02·03·04·05·06·07·09·13·16·17·20·23·25·26 |
| `record_no` | bigint | N | 0 | Redis 반영 순서, 로그아웃 뒤에도 유지 | 02·03·04·05·06·07·09·13·16·17·20·23·25·26 |
| `is_change_required` | boolean | N | false | 최초 변경 필요 | 03·07·11·12·13·14·15·16·18 |
| `temporary_expires_at` | timestamptz | Y | 없음 | 임시 비밀번호 만료 | 03·07·11·12·13·14·15·16·18 |
| `stop_reason` | varchar(32) | Y | 없음 | 중지 구분 | 12·13·15·16·17·23·25·28 |
| `joined_at` | timestamptz | Y | 없음 | 정상 가입 시각. 첫 로그인으로 정상 전환할 때 계정 잠금 뒤 정한 확정 시각을 저장(D-ACC-80) | 01·02·08·09·24·26·29·30 |
| `withdrawn_at` | timestamptz | Y | 없음 | 탈퇴 확정 시각 | 01·02·08·09·24·26·29·30 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| CHECK | `ck_account_password_phc` | `CHECK (password_hash IS NULL OR password_hash LIKE '$argon2id$v=19$%')` | Argon2id 형식 접두부. 비용과 salt 검증은 Account 담당 | D-ACC-75~77 |
| PK | `pk_account` | `PRIMARY KEY (account_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_account_role_code` | `CHECK (role_code IN ('CITIZEN', 'ROOT', 'CENTRAL_MASTER', 'CENTRAL_GENERAL', 'TENANT_MASTER', 'TENANT_GENERAL', 'DRIVER', 'BILLING_OPERATOR', 'ACCOUNT_OPERATOR'))` | 허용된 코드만 사용 | D 15 · 구현 제안 |
| CHECK | `ck_account_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_account_status` | `CHECK (status IN ('FIRST_LOGIN', 'JOINING', 'ACTIVE', 'WITHDRAWING', 'WITHDRAWN', 'STOPPING', 'STOPPED'))` | 허용된 코드만 사용 | D 01 · 구현 제안 |
| CHECK | `ck_account_credential_version_range` | `CHECK (credential_version BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_account_state_version_range` | `CHECK (state_version BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_account_session_version_range` | `CHECK (session_version BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_account_record_no_range` | `CHECK (record_no BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_account_stop_reason` | `CHECK (stop_reason IN ('ADMIN', 'TERMINATED'))` | 허용된 코드만 사용 | D 01 · 구현 제안 |
| UNIQUE | `uq_account_area` | `UNIQUE (tenant_id,account_id)` | 기사 요청 관할 대조 | D 02 · 구현 제안 |
| UNIQUE | `uq_account_role` | `UNIQUE (account_id,role_code)` | 역할별 하위 데이터 연결 | D 15 · 구현 제안 |
| UNIQUE INDEX | `uq_account_login` | `(login_id) WHERE login_id IS NOT NULL` | 직원 고정 ID와 시민 아이디를 함께 중복 차단. 시민 아이디는 소문자로 저장해 대소문자 구분 없이 유일. 첫 로그인 전·탈퇴 계정의 NULL은 제외 | D 15 · D-ACC-61 |
| UNIQUE INDEX | `uq_account_master` | `(tenant_id) WHERE role_code='TENANT_MASTER'` | 지자체당 MASTER 한 명 | D 03 · 색인 제안 |
| UNIQUE INDEX | `uq_account_root` | `(role_code) WHERE role_code IN ('ROOT','CENTRAL_MASTER')` | 중앙 단일 계정 | D 26 · 단일 계정 제약 제안 |
| INDEX | `ix_account_list` | `(tenant_id,role_code,status,account_id)` | 관할 관리자·기사 조회 | D 15 · 색인 제안 |
| CHECK | `ck_account_scope` | `CHECK ((role_code IN ('TENANT_MASTER','TENANT_GENERAL','DRIVER'))=(tenant_id IS NOT NULL) AND (role_code='CITIZEN' OR login_id IS NOT NULL))` | 같은 행의 값·상태 일관성 | D 01 · 검사식 제안 |
| CHECK | `ck_account_citizen_login` | `CHECK (role_code<>'CITIZEN' OR ((login_id IS NULL OR login_id ~ '^[a-z][a-z0-9]{4,19}$') AND (login_id IS NULL)=(password_hash IS NULL) AND ((status IN ('FIRST_LOGIN','WITHDRAWN'))=(login_id IS NULL))))` | 시민 아이디 형식(안). 가입 처리 중·정상·탈퇴 처리 중에 아이디와 비밀번호가 모두 필수. 첫 로그인 전·탈퇴는 둘 다 없음 | D-ACC-61·68 |
| CHECK | `ck_account_life` | `CHECK ((role_code='CITIZEN' AND status IN ('FIRST_LOGIN','JOINING','ACTIVE','WITHDRAWING','WITHDRAWN')) OR (role_code<>'CITIZEN' AND (status IN ('ACTIVE','STOPPED') OR (role_code='DRIVER' AND status='STOPPING'))))` | 같은 행의 값·상태 일관성 | D 01 · 검사식 제안 |
| CHECK | `ck_account_stop` | `CHECK ((status='STOPPED')=(stop_reason IS NOT NULL) AND (status='WITHDRAWN')=(withdrawn_at IS NOT NULL))` | 같은 행의 값·상태 일관성 | D 01 · 검사식 제안 |
| CHECK | `ck_account_credentials` | `CHECK ((status NOT IN ('FIRST_LOGIN','WITHDRAWN') OR password_hash IS NULL) AND (role_code<>'CITIZEN' OR (NOT is_change_required AND temporary_expires_at IS NULL)))` | 같은 행의 값·상태 일관성 | D 01 · 검사식 제안 |
| CHECK | `ck_account_single` | `CHECK ((role_code<>'ROOT' OR login_id='root') AND (role_code<>'CENTRAL_MASTER' OR login_id='central_master'))` | 같은 행의 값·상태 일관성 | D 01 · 검사식 제안 |
| CHECK | `ck_account_operator_login` | `CHECK ((role_code<>'ACCOUNT_OPERATOR' OR login_id ~ '^account_op_([0-9]{4}\|[1-9][0-9]{4,28})$') AND (role_code<>'BILLING_OPERATOR' OR login_id ~ '^billing_op_([0-9]{4}\|[1-9][0-9]{4,28})$') AND (role_code NOT IN ('ACCOUNT_OPERATOR','BILLING_OPERATOR') OR login_id NOT IN ('account_op_0000','billing_op_0000')))` | 담당자 역할별 ID 형식 | D-ACC-55 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| role_code | CITIZEN | 시민 | F 01·02·03·04·05·06·07·08·09·11·12·13·14·15·16·17·18·20·21·22·23·24·25·26·27·28·29·30 · 저장 코드 제안 |
| role_code | ROOT | 운영책임자 | F 01·02·03·04·05·06·07·08·09·11·12·13·14·15·16·17·18·20·21·22·23·24·25·26·27·28·29·30 · 저장 코드 제안 |
| role_code | CENTRAL_MASTER | 중앙MASTER | F 01·02·03·04·05·06·07·08·09·11·12·13·14·15·16·17·18·20·21·22·23·24·25·26·27·28·29·30 · 저장 코드 제안 |
| role_code | CENTRAL_GENERAL | 중앙GENERAL | F 01·02·03·04·05·06·07·08·09·11·12·13·14·15·16·17·18·20·21·22·23·24·25·26·27·28·29·30 · 저장 코드 제안 |
| role_code | TENANT_MASTER | 지자체MASTER | F 01·02·03·04·05·06·07·08·09·11·12·13·14·15·16·17·18·20·21·22·23·24·25·26·27·28·29·30 · 저장 코드 제안 |
| role_code | TENANT_GENERAL | 지자체GENERAL | F 01·02·03·04·05·06·07·08·09·11·12·13·14·15·16·17·18·20·21·22·23·24·25·26·27·28·29·30 · 저장 코드 제안 |
| role_code | DRIVER | 배송기사 | F 01·02·03·04·05·06·07·08·09·11·12·13·14·15·16·17·18·20·21·22·23·24·25·26·27·28·29·30 · 저장 코드 제안 |
| role_code | BILLING_OPERATOR | 청구담당자 | F 01·02·03·04·05·06·07·08·09·11·12·13·14·15·16·17·18·20·21·22·23·24·25·26·27·28·29·30 · 저장 코드 제안 |
| role_code | ACCOUNT_OPERATOR | 계정운영담당자 | F 01·02·03·04·05·06·07·08·09·11·12·13·14·15·16·17·18·20·21·22·23·24·25·26·27·28·29·30 · 저장 코드 제안 |
| status | FIRST_LOGIN | 첫로그인전 | F 01·02·03·04·05·06·07·08·09·11·12·13·14·15·16·17·18·20·21·22·23·24·25·26·27·28·29·30 · 저장 코드 제안 |
| status | JOINING | 가입처리중 | F 01·02·03·04·05·06·07·08·09·11·12·13·14·15·16·17·18·20·21·22·23·24·25·26·27·28·29·30 · 저장 코드 제안 |
| status | ACTIVE | 정상또는사용 | F 01·02·03·04·05·06·07·08·09·11·12·13·14·15·16·17·18·20·21·22·23·24·25·26·27·28·29·30 · 저장 코드 제안 |
| status | WITHDRAWING | 탈퇴처리중 | F 01·02·03·04·05·06·07·08·09·11·12·13·14·15·16·17·18·20·21·22·23·24·25·26·27·28·29·30 · 저장 코드 제안 |
| status | WITHDRAWN | 탈퇴 | F 01·02·03·04·05·06·07·08·09·11·12·13·14·15·16·17·18·20·21·22·23·24·25·26·27·28·29·30 · 저장 코드 제안 |
| status | STOPPING | 중지처리중 | F 01·02·03·04·05·06·07·08·09·11·12·13·14·15·16·17·18·20·21·22·23·24·25·26·27·28·29·30 · 저장 코드 제안 |
| status | STOPPED | 사용중지 | F 01·02·03·04·05·06·07·08·09·11·12·13·14·15·16·17·18·20·21·22·23·24·25·26·27·28·29·30 · 저장 코드 제안 |
| stop_reason | ADMIN | 관리자중지 | F 12·13·15·16·17·23·25·28 · 저장 코드 제안 |
| stop_reason | TERMINATED | 운영종료 | F 12·13·15·16·17·23·25·28 · 저장 코드 제안 |

### 3.2 citizen_profile

파기할 시민 식별 정보<br>
F-ACC-01 · F-ACC-02 · F-ACC-06 · F-ACC-08 · F-ACC-09 · F-ACC-21 · F-ACC-24 · F-ACC-26 · F-ACC-29 · F-ACC-30 · F-ACC-32 · F-ACC-33 · F-ACC-36<br>
D-ACC-12 · D-ACC-21 · D-ACC-27 · D-ACC-39 · D-ACC-40 · D-ACC-57 · D-ACC-62 · D-ACC-63 · D-ACC-69 · D-ACC-75 · D-ACC-82~84

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `account_id` PK·FK | varchar(40) | N | 없음 | 회원 | 01·02·06·08·09·21·24·26·29·30 |
| `role_code` FK | varchar(32) | N | 없음 | 하위 유형 검증 | 01·02·06·08·09·21·24·26·29·30 |
| `phone_key` | varchar(64) | Y | 없음 | 010 번호 검색값(HMAC). 첫 로그인 전 이관 계정까지 한 번호에 한 계정 | 01·02·06·08·09·21·24·26·29·30·32·36 |
| `phone_key_version` FK | bigint | Y | 없음 | 전국 전화번호 검색 키 버전. 번호가 떼이면 NULL | 01·02·06·08·09·21·24·26·29·30·32·36 |
| `phone_cipher` | bytea | Y | 없음 | 전화번호 암호문. 번호가 떼이면 NULL | 01·02·06·08·09·21·24·26·29·30·32 |
| `verified_at` | timestamptz | Y | 없음 | 번호 확인 시각. 미확인이어도 저장된 번호는 중복 등록 불가 | 01·02·29·30·32·33 |
| `identity_key` | varchar(64) | Y | 없음 | 정규화 번호와 공백을 뺀 이름의 HMAC. 생년월일은 별도 대조 | 01·02·06·29·30·32·33·36 |
| `identity_key_version` | bigint | Y | 없음 | 이름 대조용 HMAC 키 버전. 대조값이 없으면 NULL | 01·02·06·29·30·32·33·36 |
| `birth_date_key` | varchar(64) | Y | 없음 | 정규화 번호와 생년월일의 HMAC. 번호 분리 시 NULL | 01·02·06·29·30·32·33·36 |
| `birth_date_key_version` | bigint | Y | 없음 | 생년월일 대조용 HMAC 키 버전. 대조값이 없으면 NULL | 01·02·06·29·30·32·33·36 |
| `identity_key_source` | varchar(16) | Y | 없음 | 이름 대조값 출처 PHONE_NAME. CI는 향후 도입 | 01·02·06·29·30·32·33·36 |
| `phone_detached_at` | timestamptz | Y | 없음 | 과거 번호 분리 시각. 가입 거절 시 변경 없음, 재등록 시 NULL | 01·02·03·24·32 |
| `name_cipher` | bytea | Y | 없음 | 회원이 입력한 이름 암호문. 첫 로그인 전에는 비움 | 01·02·08·09·21·24·26·30·32·33 |
| `birth_date_cipher` | bytea | Y | 없음 | 회원이 입력한 생년월일 암호문. 첫 로그인 전·기존 미보완 회원은 NULL | 01·09·24·30·32·33 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| CHECK | `ck_citizen_profile_cipher` | `CHECK ((phone_cipher IS NULL OR (octet_length(phone_cipher) > 37 AND substring(phone_cipher from 1 for 1)=decode('01','hex'))) AND (name_cipher IS NULL OR (octet_length(name_cipher) > 37 AND substring(name_cipher from 1 for 1)=decode('01','hex'))))` | AES-256-GCM 봉투의 형식 번호와 최소 길이 | D-ACC-75~77 |
| CHECK | `ck_citizen_profile_birth_date_cipher` | `CHECK (birth_date_cipher IS NULL OR (octet_length(birth_date_cipher) > 37 AND substring(birth_date_cipher from 1 for 1)=decode('01','hex')))` | 생년월일 암호문의 형식과 최소 길이 | D-ACC-75 |
| CHECK | `ck_citizen_profile_birth_date` | `CHECK ((birth_date_key IS NOT NULL)=(birth_date_cipher IS NOT NULL AND phone_key IS NOT NULL) AND (birth_date_key IS NULL OR (identity_key IS NOT NULL AND name_cipher IS NOT NULL)))` | 생년월일 암호문과 번호가 있으면 이름과 생년월일의 대조값 필요 | D-ACC-62·82 |
| CHECK | `ck_citizen_profile_phone_key_version` | `CHECK ((phone_key IS NULL)=(phone_key_version IS NULL) AND phone_key ~ '^[0-9a-f]{64}$' AND phone_key_version BETWEEN 1 AND 9007199254740991)` | HMAC-SHA256 소문자 16진수와 키 버전 동시 관리 | D-ACC-75~77 |
| CHECK | `ck_citizen_profile_identity_key_version` | `CHECK ((identity_key IS NULL)=(identity_key_version IS NULL) AND identity_key ~ '^[0-9a-f]{64}$' AND identity_key_version BETWEEN 1 AND 9007199254740991)` | HMAC-SHA256 소문자 16진수와 키 버전 동시 관리 | D-ACC-75~77 |
| CHECK | `ck_citizen_profile_birth_date_key_version` | `CHECK ((birth_date_key IS NULL)=(birth_date_key_version IS NULL) AND birth_date_key ~ '^[0-9a-f]{64}$' AND birth_date_key_version BETWEEN 1 AND 9007199254740991)` | 생년월일 대조값과 버전은 함께 저장하거나 함께 비움 | D-ACC-75·82 |
| FK | `fk_citizen_profile_phone_key_epoch` | `FOREIGN KEY (phone_key_version) REFERENCES phone_key_epoch (key_version) ON DELETE RESTRICT DEFERRABLE INITIALLY IMMEDIATE` | 전환 거래에서만 커밋 시점까지 검증 지연 | D-ACC-77 |
| PK | `pk_citizen_profile` | `PRIMARY KEY (account_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_citizen_profile_role_code` | `CHECK (role_code IN ('CITIZEN'))` | 허용된 코드만 사용 | D 12 · 구현 제안 |
| FK | `fk_citizen_profile_account` | `FOREIGN KEY (account_id,role_code) REFERENCES account (account_id,role_code) ON DELETE RESTRICT` | 시민 · 삭제 제한 | D 12 · 관계 제안 |
| CHECK | `ck_citizen_profile_identity_source` | `CHECK (identity_key_source IN ('CI', 'PHONE_NAME'))` | 허용된 코드만 사용 | D-ACC-62 |
| CHECK | `ck_citizen_profile_identity` | `CHECK ((identity_key IS NULL)=(identity_key_source IS NULL))` | 대조값과 출처는 함께 | D-ACC-62 |
| CHECK | `ck_citizen_profile_phone` | `CHECK ((phone_key IS NULL)=(phone_cipher IS NULL) AND (phone_key IS NULL)=(phone_detached_at IS NOT NULL) AND (phone_key IS NOT NULL OR (verified_at IS NULL AND identity_key IS NULL AND birth_date_key IS NULL)))` | 번호가 떼이면 번호·확인 시각과 두 대조값 및 버전을 함께 비움 | D-ACC-63·69·82 |
| UNIQUE INDEX | `uq_citizen_profile_phone` | `(phone_key) WHERE phone_key IS NOT NULL` | 첫 로그인 전·가입 처리 중·정상·탈퇴 처리 중 계정 전체에 전화번호 하나당 한 계정. 인증만으로 기존 번호를 분리하지 않음 | D-ACC-57·63 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| role_code | CITIZEN | 시민 | F 01·02·06·08·09·21·24·26·29·30 · 저장 코드 제안 |
| identity_key_source | PHONE_NAME | 전화번호와 이름 | D-ACC-62 |
| identity_key_source | CI | 본인확인기관 연계정보(PASS 도입 뒤) | D-ACC-62 |

**프로필의 생년월일**(D-ACC-82) · 신규 회원가입과 이관 첫 로그인 확정 때 회원이 입력한 이름·생년월일의 암호문과 두 대조값을 함께 저장한다. 신규 이관 기록은 번호를 점유하지 않는다. 종전 첫 로그인 전 계정만 번호를 점유하고 기관별 이름과 생년월일을 프로필에 합치지 않는다. 생년월일이 없는 기존 회원은 보완 전까지 비밀번호 재설정·아이디 찾기·번호 변경·복구를 중단한다. 이관 건은 기관 자료에 생년월일이 있어 대조가 필요한 경우에 `IDENTITY_INCOMPLETE`로 보류한다. 번호가 바뀌면 기존 회원의 암호문을 검증하고 새 번호로 두 대조값을 다시 계산한다.

### 3.3 staff_contact

현직 및 교체된 담당자 한 명<br>
F-ACC-03 · F-ACC-11 · F-ACC-12 · F-ACC-13 · F-ACC-14 · F-ACC-15 · F-ACC-16 · F-ACC-18 · F-ACC-23 · F-ACC-28<br>
D-ACC-04 · D-ACC-11 · D-ACC-15

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `contact_id` PK | bigint | N | IDENTITY | 이력 키 | 03·11·12·13·14·15·16·18·23·28 |
| `account_id` FK | varchar(40) | N | 없음 | 직원 | 03·11·12·13·14·15·16·18·23·28 |
| `tenant_id` FK | varchar(3) | Y | 없음 | 지역 직원의 관할 | 03·11·12·13·14·15·16·18·23·28 |
| `role_code` FK | varchar(32) | N | 없음 | 직무 | 03·11·12·13·14·15·16·18·23·28 |
| `name_cipher` | bytea | N | 없음 | 이름 암호문 | 03·11·12·13·14·15·16·18·23·28 |
| `phone_cipher` | bytea | Y | 없음 | 기사 연락처 암호문, 중복 허용 | 03·11·12·13·14·15·16·18·23·28 |
| `ended_at` | timestamptz | Y | 없음 | 교체·운영 종료 | 03·11·12·13·14·15·16·18·23·28 |
| `purge_at` | timestamptz | Y | 없음 | 승인된 파기 예정 | 03·11·12·13·14·15·16·18·23·28 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| CHECK | `ck_staff_contact_cipher` | `CHECK ((name_cipher IS NULL OR (octet_length(name_cipher) > 37 AND substring(name_cipher from 1 for 1)=decode('01','hex'))) AND (phone_cipher IS NULL OR (octet_length(phone_cipher) > 37 AND substring(phone_cipher from 1 for 1)=decode('01','hex'))))` | AES-256-GCM 봉투의 형식 번호와 최소 길이 | D-ACC-75~77 |
| PK | `pk_staff_contact` | `PRIMARY KEY (contact_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_staff_contact_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_staff_contact_role_code` | `CHECK (role_code IN ('ROOT', 'CENTRAL_MASTER', 'CENTRAL_GENERAL', 'TENANT_MASTER', 'TENANT_GENERAL', 'DRIVER', 'BILLING_OPERATOR', 'ACCOUNT_OPERATOR'))` | 허용된 코드만 사용 | D 04 · 구현 제안 |
| FK | `fk_staff_contact_account` | `FOREIGN KEY (account_id,role_code) REFERENCES account (account_id,role_code) ON DELETE RESTRICT` | 담당자 · 삭제 제한 | D 04 · 관계 제안 |
| FK | `fk_staff_contact_account_2` | `FOREIGN KEY (tenant_id,account_id) REFERENCES account (tenant_id,account_id) ON DELETE RESTRICT` | 관할 · 삭제 제한 | D 04 · 관계 제안 |
| CHECK | `ck_staff_contact_area` | `CHECK ((role_code IN ('TENANT_MASTER','TENANT_GENERAL','DRIVER'))=(tenant_id IS NOT NULL))` | 같은 행의 값·상태 일관성 | D 04 · 검사식 제안 |
| UNIQUE INDEX | `uq_staff_contact_current` | `(account_id) WHERE ended_at IS NULL` | 현재 담당 한 명 | D 04 · 색인 제안 |
| INDEX | `ix_staff_contact_latest` | `(account_id, contact_id DESC)` | 교체·종료 이력을 포함해 계정별 마지막 담당자 한 명 조회 | D-ACC-88 · F-ACC-12·15 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| role_code | ROOT | 운영책임자 | F 03·11·12·13·14·15·16·18·23·28 · 저장 코드 제안 |
| role_code | CENTRAL_MASTER | 중앙MASTER | F 03·11·12·13·14·15·16·18·23·28 · 저장 코드 제안 |
| role_code | CENTRAL_GENERAL | 중앙GENERAL | F 03·11·12·13·14·15·16·18·23·28 · 저장 코드 제안 |
| role_code | TENANT_MASTER | 지역MASTER | F 03·11·12·13·14·15·16·18·23·28 · 저장 코드 제안 |
| role_code | TENANT_GENERAL | 지역GENERAL | F 03·11·12·13·14·15·16·18·23·28 · 저장 코드 제안 |
| role_code | DRIVER | 기사 | F 03·11·12·13·14·15·16·18·23·28 · 저장 코드 제안 |
| role_code | BILLING_OPERATOR | 청구담당 | F 03·11·12·13·14·15·16·18·23·28 · 저장 코드 제안 |
| role_code | ACCOUNT_OPERATOR | 계정운영담당 | F 03·11·12·13·14·15·16·18·23·28 · 저장 코드 제안 |

### 3.4 social_link

제공자별 로그인 수단<br>
F-ACC-02 · F-ACC-08 · F-ACC-09 · F-ACC-24 · F-ACC-26 · F-ACC-27<br>
D-ACC-12 · D-ACC-27 · D-ACC-35

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `provider` PK | varchar(32) | N | 없음 | 로그인 제공자 | 02·08·09·24·26·27 |
| `subject_key` PK | varchar(64) | N | 없음 | 제공자 식별자 검색값 | 02·08·09·24·26·27 |
| `account_id` FK | varchar(40) | N | 없음 | 연결된 시민. 비밀번호 재확인 후 선택한 제공자 연결만 삭제 | 02·08·09·24·26·27 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_social_link` | `PRIMARY KEY (provider,subject_key)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_social_link_provider` | `CHECK (provider IN ('KAKAO', 'NAVER'))` | 허용된 코드만 사용 | D 35 · 구현 제안 |
| FK | `fk_social_link_citizen_profile` | `FOREIGN KEY (account_id) REFERENCES citizen_profile (account_id) ON DELETE RESTRICT` | 소셜 · 삭제 제한 | D 12 · 관계 제안 |
| UNIQUE | `uq_social_link_provider` | `UNIQUE (account_id,provider)` | 제공자별 연결 중복 방지. 해제 시 본인·해당 제공자 행만 삭제하고 다른 로그인 수단과 세션은 유지 | D 35 · 구현 제안 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| provider | KAKAO | 카카오 | F 02·08·09·24·26·27 · 저장 코드 제안 |
| provider | NAVER | 네이버 | F 02·08·09·24·26·27 · 저장 코드 제안 |

### 3.5 staff_request

최초 입력 대조 및 확정 결과<br>
F-ACC-11 · F-ACC-13 · F-ACC-14 · F-ACC-16 · F-ACC-18<br>
D-ACC-02 · D-ACC-03 · D-ACC-04 · D-ACC-11 · D-ACC-15 · D-ACC-46 · D-ACC-50

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `record_id` PK | bigint | N | IDENTITY | 내부 접수 번호 | 11·13·14·16·18 |
| `action` | varchar(32) | N | 없음 | 처리 종류 | 11·13·14·16·18 |
| `actor_id` | varchar(40) | N | 없음 | 요청자 | 11·13·14·16·18 |
| `tenant_id` | varchar(3) | Y | 없음 | 대상 관할 | 11·13·14·16·18 |
| `request_id` | varchar(40) | N | 없음 | 순번형 발급·변경 요청 번호, 대표 발급은 지자체 번호 | 11·13·14·16·18 |
| `input_hash` | varchar(64) | N | 없음 | 최초 입력 대조값, 비밀번호 제외 | 11·13·14·16·18 |
| `target_id` FK | varchar(40) | Y | 없음 | 발급·변경된 계정 | 11·13·14·16·18 |
| `status` | varchar(32) | N | 없음 | 확정 결과, 임시 비밀번호 보관 금지 | 11·13·14·16·18 |
| `result_code` | text | Y | 없음 | 실패·완료 근거 코드 | 11·13·14·16·18 |
| `function_code` | varchar(12) | N | 없음 | 요청 기능 ID (F-ACC-11·13·14·16·18) | 11·13·14·16·18 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_staff_request` | `PRIMARY KEY (record_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_staff_request_action` | `CHECK (action IN ('ISSUE_ADMIN', 'ISSUE_DRIVER', 'ISSUE_MASTER', 'REPLACE', 'REISSUE', 'STOP', 'RESUME'))` | 허용된 코드만 사용 | D 03 · 구현 제안 |
| CHECK | `ck_staff_request_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_staff_request_status` | `CHECK (status IN ('PENDING', 'DONE', 'REJECTED'))` | 허용된 코드만 사용 | D 03 · 구현 제안 |
| FK | `fk_staff_request_account` | `FOREIGN KEY (target_id) REFERENCES account (account_id) ON DELETE RESTRICT` | 처리대상 · 삭제 제한 | D 03 · 관계 제안 |
| CHECK | `ck_staff_request_master` | `CHECK (action<>'ISSUE_MASTER' OR (tenant_id IS NOT NULL AND request_id=tenant_id))` | 같은 행의 값·상태 일관성 | D 03 · 검사식 제안 |
| CHECK | `ck_staff_request_target` | `CHECK (status<>'DONE' OR target_id IS NOT NULL)` | 같은 행의 값·상태 일관성 | D 03 · 검사식 제안 |
| CHECK | `ck_staff_request_functional` | `CHECK ((function_code='F-ACC-11' AND action='ISSUE_ADMIN') OR (function_code='F-ACC-14' AND action='ISSUE_DRIVER') OR (function_code='F-ACC-18' AND action='ISSUE_MASTER') OR (function_code='F-ACC-13' AND action IN ('REPLACE','REISSUE','STOP','RESUME')) OR (function_code='F-ACC-16' AND action IN ('REISSUE','RESUME','REPLACE')))` | 같은 행의 값·상태 일관성 | D 03 · 검사식 제안 |
| UNIQUE INDEX | `uq_staff_request_issue` | `(function_code,actor_id,coalesce(tenant_id,'000'),request_id) WHERE function_code IN ('F-ACC-11','F-ACC-14','F-ACC-18')` | 발급자와 발급 관할에서 요청 중복 방지 | D 02·03·11 · S4 · 부록 B.1 |
| UNIQUE INDEX | `uq_staff_request_change` | `(function_code,actor_id,request_id) WHERE function_code IN ('F-ACC-13','F-ACC-16')` | 종류나 대상 변경으로 같은 변경 요청을 재사용할 수 없음 | D 04·11 · S6 · 부록 B.1 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| action | ISSUE_ADMIN | 관리자발급 | F 11·13·14·16·18 · 저장 코드 제안 |
| action | ISSUE_DRIVER | 기사발급 | F 11·13·14·16·18 · 저장 코드 제안 |
| action | ISSUE_MASTER | 지역대표발급 | F 11·13·14·16·18 · 저장 코드 제안 |
| action | REPLACE | 교체 | F 11·13·14·16·18 · 저장 코드 제안 |
| action | REISSUE | 재발급 | F 11·13·14·16·18 · 저장 코드 제안 |
| action | STOP | 중지 | F 11·13·14·16·18 · 저장 코드 제안 |
| action | RESUME | 재개 | F 11·13·14·16·18 · 저장 코드 제안 |
| status | PENDING | 처리중 | F 11·13·14·16·18 · 저장 코드 제안 |
| status | DONE | 처리완료 | F 11·13·14·16·18 · 저장 코드 제안 |
| status | REJECTED | 거절 | F 11·13·14·16·18 · 저장 코드 제안 |

### 3.6 phone_challenge

Octomo 인증 요청 및 일회용 확인 · F-ACC-01·06·24·30·32·33·36

| 컬럼 | 형식 | NULL | 기본값 | 의미 | 관련 기능 |
|---|---|---|---|---|---|
| `challenge_id` PK | varchar(40) | N | 없음 | 인증 요청 번호 verificationId. 첫 로그인 전 계정 파기 또는 탈퇴 확정 시 한도 집계용 임의 번호로 교체 | 01·06·24·30·32·33·36 |
| `phone_key` | varchar(64) | N | 없음 | 정규화 전화번호 검색값 | 01·06·24·30·32·33·36 |
| `phone_key_version` | bigint | N | 없음 | 발급 당시 검색 키 버전. 유효 기간과 한도 대조에 사용 | 01·06·24·30·32·33·36 |
| `purpose` | varchar(32) | N | 없음 | 인증 목적(SIGNUP, RESET, FIRST_LOGIN, CHANGE, RECOVERY, FIND_ID) | 01·06·24·30·32·33·36 |
| `account_id` FK | varchar(40) | Y | 없음 | 기존 계정 | 01·06·24·30·32·33·36 |
| `credential_version` | bigint | Y | 없음 | 해당 계정의 자격 버전 | 01·06·24·30·32·33·36 |
| `binding_hash` | varchar(64) | N | 없음 | 흐름·기기·대상 또는 원천 요청 결합값 | 01·06·24·30·32·33·36 |
| `message_cipher` | bytea | Y | 없음 | 문자 본문 암호문. FIND_ID와 RESET은 발신 번호도 함께 암호화하고 확인·무효화·만료 시 제거 | 01·06·24·30·32·33·36 |
| `attempt_count` | integer | N | 0 | 실패 횟수 | 01·06·24·30·32·33·36 |
| `expires_at` | timestamptz | N | 없음 | 요청 5분 후 | 01·06·24·30·32·33·36 |
| `verified_at` | timestamptz | Y | 없음 | 일치 응답 | 01·06·24·30·32·33·36 |
| `used_at` | timestamptz | Y | 없음 | 개별 업무에서 소비 | 01·06·24·30·32·33·36 |
| `invalidated_at` | timestamptz | Y | 없음 | 교체 또는 취소 | 01·06·24·30·32·33·36 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 01·06·24·30·32·33·36 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 01·06·24·30·32·33·36 |
| `installation_cipher` | bytea | Y | 없음 | 발급한 설치 공개키와 절차 식별값의 암호문. 설치 검증을 켠 RESET·FIND_ID·RECOVERY만 사용 | 06·24·33·36 |
| `installation_nonces` | jsonb | Y | 없음 | 접수한 설치 서명 nonce의 요청별 SHA-256 대조값 배열. 만료 정리·계정 분리 시 암호문과 함께 파기 | 06·24·33·36 |

| 구분 | 이름 | 정의 | 목적 | 근거 |
|---|---|---|---|---|
| CHECK | `ck_phone_challenge_installation` | `CHECK ( (installation_cipher IS NULL AND installation_nonces IS NULL) OR (installation_cipher IS NOT NULL AND purpose IN ('RESET','FIND_ID','RECOVERY') AND octet_length(installation_cipher)>37 AND substring(installation_cipher from 1 for 1)=decode('01','hex') AND (installation_nonces IS NULL OR jsonb_typeof(installation_nonces)='array')))` | 설치 검증을 켠 세 목적의 암호문과 nonce 배열만 허용 | R-ACC-04 |
| CHECK | `ck_phone_challenge_cipher` | `CHECK ((message_cipher IS NULL OR (octet_length(message_cipher) > 37 AND substring(message_cipher from 1 for 1)=decode('01','hex'))))` | AES-256-GCM 봉투의 형식 번호와 최소 길이 | D-ACC-75~77 |
| CHECK | `ck_phone_challenge_phone_key_version` | `CHECK (phone_key ~ '^[0-9a-f]{64}$' AND phone_key_version BETWEEN 1 AND 9007199254740991)` | HMAC-SHA256 소문자 16진수와 키 버전 동시 관리 | D-ACC-75~77 |
| PK | `pk_phone_challenge` | `PRIMARY KEY (challenge_id)` | 행 식별 | F-ACC-01·06·24·30·32·33·36 |
| FK | `fk_phone_challenge_account` | `FOREIGN KEY (account_id) REFERENCES account (account_id) ON DELETE RESTRICT` | Octomo 인증 요청 및 일회용 확인 | F-ACC-01·06·24·30·32·33·36 |
| CHECK | `ck_phone_challenge_purpose` | `CHECK (purpose IN ('SIGNUP','RESET','FIRST_LOGIN','CHANGE','RECOVERY','FIND_ID'))` | Octomo 인증 요청 및 일회용 확인 | F-ACC-01·06·24·30·32·33·36 |
| CHECK | `ck_phone_challenge_subject` | `CHECK ((account_id IS NULL)=(credential_version IS NULL) AND (credential_version IS NULL OR credential_version BETWEEN 0 AND 9007199254740991))` | Octomo 인증 요청 및 일회용 확인 | F-ACC-01·06·24·30·32·33·36 |
| CHECK | `ck_phone_challenge_lifetime` | `CHECK (expires_at=created_at+interval '5 minutes' AND attempt_count BETWEEN 0 AND 5 AND (verified_at IS NULL OR (verified_at>=created_at AND verified_at<expires_at AND attempt_count<5)) AND (used_at IS NULL OR (verified_at IS NOT NULL AND used_at>=verified_at AND used_at<expires_at AND invalidated_at IS NULL)) AND (message_cipher IS NOT NULL OR num_nonnulls(verified_at,invalidated_at)>0))` | Octomo 인증 요청 및 일회용 확인 | F-ACC-01·06·24·30·32·33·36 |
| INDEX | `ix_phone_challenge_quota` | `(phone_key_version,phone_key,purpose,created_at)` | 시도 제한 | F-ACC-01·06·24·30·32·33·36 |

trg_challenge_epoch는 발급 시 현재 검색 버전만 허용한다. 인증 목적·기한·대상·검색값과 버전·결합값은 발급 후 고정한다. trg_phone_secret은 실패 5회와 만료 뒤 소비, 사용·무효화 후 재사용을 차단하며 확인·무효화 때 본문을 비운다.

R-ACC-04 설치 검증을 켠 경우에만 요청 발급 때 공개키와 절차 식별값을 함께 암호화한다. 발급 뒤 키를 교체할 수 없다. 문자 확인·최종 요청마다 유효한 서명의 nonce 대조값을 같은 행에 조건부로 한 번만 추가한다. 확인·소비·무효화 뒤에도 최초 5분 안에는 상태 확인과 복구 결과 재조회에 사용한다. 만료 즉시 사용을 막고 만료 조회 또는 F-ACC-24 미완료 가입·만료 자료 정리에서 문자와 함께 파기한다. 계정 분리 시 두 열도 즉시 비운다. 장기 재조회 자료를 따로 두지 않는다.

F-ACC-29 이관 회원 일괄 등록 A1에서 첫 로그인 전 계정을 파기하거나 F-ACC-09 시민 회원 탈퇴·F-ACC-26 시민 탈퇴 결과 재확인에서 탈퇴를 확정할 때 마지막 이관 건과 프로필 정리 후 대상 연결을 끊는다. 탈퇴 때는 같은 회원의 확정 요청도 확인한다. 한도 기간이 지난 행은 삭제한다. 남은 행은 인증 요청 번호를 임의 번호로 바꾸고 계정·자격 버전·본문·시도 및 확인·사용 기록을 지운다. `binding_hash`는 빈 문자열로 바꾸고 무효화해 재사용을 막는다. 번호 검색값·버전·목적·발급 시각으로만 한도를 계산한다. 한국 날짜가 바뀌고 발급 후 60초도 지난 행은 F-ACC-24에서 정리한다.

### 3.7 signup_proof

일회 확인값 한 건<br>
F-ACC-01 · F-ACC-02 · F-ACC-03 · F-ACC-24 · F-ACC-30 · F-ACC-32<br>
D-ACC-12 · D-ACC-20 · D-ACC-28 · D-ACC-40

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `proof_hash` PK | varchar(64) | N | 없음 | 가입 증표, 첫 로그인 확인값 또는 번호 재인증 확인값 검증용 | 01·02·03·24·30·32 |
| `proof_type` | varchar(32) | N | 없음 | 발급 근거(PHONE, FIRST_LOGIN, REPHONE) | 01·02·24·30 |
| `status` | varchar(32) | N | 없음 | 사용 상태 | 01·02·24·30 |
| `subject_key` | varchar(64) | N | 없음 | 검증한 전화번호 대조 | 01·02·24·30 |
| `identity_cipher` | bytea | Y | 없음 | 사용 전 필요한 인증 참조 암호문 | 01·02·24·30 |
| `account_id` FK | varchar(40) | Y | 없음 | 가입 중 또는 이관 대상 회원 | 01·02·24·30 |
| `signup_request_id` | varchar(40) | Y | 없음 | 가입 요청 번호. 첫 로그인 결과는 first_login_application에서 복구 | 01·02·24·30 |
| `flow_id` | varchar(40) | Y | 없음 | 가입 절차 식별값 | 01·02·24·30 |
| `presentation_id` | varchar(40) | Y | 없음 | Policy 제시 목록 | 01·02·24·30 |
| `input_hash` | varchar(64) | Y | 없음 | 최초 신청과 재시도 비교 | 01·02·24·30 |
| `selection` | jsonb | Y | 없음 | 버전·항목별 제출 원본 | 01·02·24·30 |
| `pending_cipher` | bytea | Y | 없음 | 첫 로그인 확정 전 본인이 입력한 이름·생년월일의 임시 암호문. 평문 비밀번호 제외 | 01·02·24·30 |
| `expires_at` | timestamptz | N | 없음 | 사용 기한 | 01·02·24·30 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| CHECK | `ck_signup_proof_cipher` | `CHECK ((identity_cipher IS NULL OR (octet_length(identity_cipher) > 37 AND substring(identity_cipher from 1 for 1)=decode('01','hex'))) AND (pending_cipher IS NULL OR (octet_length(pending_cipher) > 37 AND substring(pending_cipher from 1 for 1)=decode('01','hex'))))` | AES-256-GCM 봉투의 형식 번호와 최소 길이 | D-ACC-75~77 |
| PK | `pk_signup_proof` | `PRIMARY KEY (proof_hash)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_signup_proof_proof_type` | `CHECK (proof_type IN ('PHONE', 'FIRST_LOGIN', 'REPHONE'))` | 허용된 코드만 사용 | D 12 · 구현 제안 |
| CHECK | `ck_signup_proof_status` | `CHECK (status IN ('ISSUED', 'IN_USE', 'USED', 'INVALID'))` | 허용된 코드만 사용 | D 12 · 구현 제안 |
| FK | `fk_signup_proof_account` | `FOREIGN KEY (account_id) REFERENCES account (account_id) ON DELETE RESTRICT` | 신청 · 삭제 제한 | D 12 · 관계 제안 |
| CHECK | `ck_signup_proof_used` | `CHECK (status NOT IN ('IN_USE','USED') OR (account_id IS NOT NULL AND signup_request_id IS NOT NULL AND flow_id IS NOT NULL AND presentation_id IS NOT NULL AND input_hash IS NOT NULL AND selection IS NOT NULL))` | 같은 행의 값·상태 일관성 | D 20 · 검사식 제안 |
| INDEX | `ix_signup_proof_expire` | `(expires_at)` | 만료 정리 | D 20 · 색인 제안 |
| UNIQUE INDEX | `uq_signup_proof_in_use` | `(account_id) WHERE proof_type='FIRST_LOGIN' AND status='IN_USE'` | 회원별 첫 로그인 증표 사용 중복 방지 | D 40 · 색인 제안 |
| CHECK | `ck_signup_proof_owner` | `CHECK (proof_type NOT IN ('FIRST_LOGIN','REPHONE') OR account_id IS NOT NULL)` | 같은 행의 값·상태 일관성 | D 40 · D-ACC-63 |
| UNIQUE INDEX | `uq_signup_proof_request` | `(signup_request_id) WHERE signup_request_id IS NOT NULL AND (proof_type<>'FIRST_LOGIN' OR status<>'INVALID')` | 일반 가입은 완료 결과 포함, 첫 로그인은 폐기 확인값 제외 | D 20·40 · F-ACC-30 A1 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| proof_type | PHONE | 전화번호 | F 01·02·24·30 · 저장 코드 제안 |
| proof_type | FIRST_LOGIN | 이관첫로그인 | F 01·02·24·30 · 저장 코드 제안 |
| proof_type | REPHONE | 번호재인증(번호가 떼인 계정의 로그인 확인 뒤 10분 미만, 1회) | F 02·03·32 · D-ACC-63 |
| status | ISSUED | 발급됨 | F 01·02·24·30 · 저장 코드 제안 |
| status | IN_USE | 사용중 | F 01·02·24·30 · 저장 코드 제안 |
| status | USED | 사용완료 | F 01·02·24·30 · 저장 코드 제안 |
| status | INVALID | 무효 | F 01·02·24·30 · 저장 코드 제안 |

**가입에서 첫 로그인으로 전환**(D-ACC-83) · API-ACC-04 전화번호 회원가입에서 개시된 지역의 유효한 이관 건이 일치하면 `PHONE` 증표를 `INVALID`로 바꾸고 같은 거래에서 기존 회원에게 새 `FIRST_LOGIN` 확인값을 발급한다. 첫 로그인 신청이 있으면 기존 `flow_id`·선택·승인 상태를 유지하고 신청이 없을 때만 `flow_id`를 발급한다. 가입용 선택·비밀번호를 이어받지 않는다. `pending_cipher`는 확인값에 묶어 두고 정상 전환·만료·무효 시 파기한다. 동의 승인만으로 이름·생년월일을 확정하거나 권리를 이전하지 않는다.

### 3.8 login_session

현재 세션<br>
F-ACC-03 · F-ACC-04 · F-ACC-05 · F-ACC-07 · F-ACC-09 · F-ACC-20 · F-ACC-23 · F-ACC-27<br>
D-ACC-01 · D-ACC-09 · D-ACC-34 · D-ACC-36 · D-ACC-46

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `account_id` PK·FK | varchar(40) | N | 없음 | 로그인 주체 | 03·04·05·07·09·20·23·27 |
| `tenant_id` | varchar(3) | Y | 없음 | 지역 직원의 관할 | 03·04·05·07·09·20·23·27 |
| `session_id` | varchar(40) | N | 없음 | Gateway·Notification 전달 키 | 03·04·05·07·09·20·23·27 |
| `session_version` | bigint | N | 없음 | 로그인 당시 세대 | 03·04·05·07·09·20·23·27 |
| `record_no` | bigint | N | 없음 | 갱신·종료 대조 순번 | 03·04·05·07·09·20·23·27 |
| `login_state_version` | bigint | Y | 없음 | 청구 담당자 로그인 당시 상태 버전 | 03·20 |
| `refresh_hash` | varchar(64) | Y | 없음 | 갱신 수단 검증값 | 03·04·05 |
| `login_at` | timestamptz | N | 없음 | 로그인 성공 시각 | 03·04·27 |
| `absolute_expires_at` | timestamptz | N | 없음 | 절대 만료, 토큰 재발급으로 연장 금지 | 03·04·05·07·09·20·23·27 |
| `is_auto_login` | boolean | N | 없음 | 시민 자동 로그인 선택 | 03·04 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_login_session` | `PRIMARY KEY (account_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_login_session_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_login_session_session_version_range` | `CHECK (session_version BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_login_session_record_no_range` | `CHECK (record_no BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_login_session_login_state_version_range` | `CHECK (login_state_version BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| FK | `fk_login_session_account` | `FOREIGN KEY (account_id) REFERENCES account (account_id) ON DELETE RESTRICT` | 현재세션 · 삭제 제한 | D 01 · 관계 제안 |
| UNIQUE | `uq_login_session_session` | `UNIQUE (session_id)` | 세션 단일 계정 귀속 | D 01 · 구현 제안 |
| CHECK | `ck_login_session_expiry` | `CHECK (absolute_expires_at>login_at)` | 같은 행의 값·상태 일관성 | D 34 · 검사식 제안 |
| INDEX | `ix_login_session_expiry` | `(absolute_expires_at)` | 기한 도래 세션 정리 | D 34 · 색인 제안 |

### 3.9 withdrawal_request

시민의 탈퇴 시도<br>
F-ACC-09 · F-ACC-10 · F-ACC-24 · F-ACC-26<br>
D-ACC-14 · D-ACC-17 · D-ACC-25 · D-ACC-32 · D-ACC-33 · D-ACC-38 · D-ACC-45 · D-ACC-47

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `withdrawal_id` PK | varchar(40) | N | 없음 | 탈퇴 요청 번호 | 09·10·24·26 |
| `account_id` FK | varchar(40) | N | 없음 | 회원 | 09·10·24·26 |
| `receipt_hash` | varchar(64) | N | 없음 | 증표 해시만 저장. 접수 전 발급 시각은 서버 검증값 사용(앱 협의안) | 09·10·24 |
| `receipt_expires_at` | timestamptz | N | 없음 | 접수한 탈퇴의 결과 조회 기한. 접수부터 24시간 미만 | 09·10·24 |
| `accepted_at` | timestamptz | N | 없음 | 접수 시각 | 09·10·24·26 |
| `is_forfeit_agreed` | boolean | N | 없음 | 이용권·지연 적립·환불 복구·미완료 이관 소멸 동의 | 09·26 |
| `consent_scope` | text | N | 없음 | 동의 문안 버전 | 09·26 |
| `status` | varchar(32) | N | 없음 | 처리 상태 | 09·10·24·26 |
| `rental_lock` | varchar(32) | N | 없음 | 중앙 Rental 판정 | 09·26 |
| `billing_lock` | varchar(32) | N | 없음 | Billing 판정 | 09·26 |
| `reject_reason` | varchar(32) | Y | 없음 | 원복 시 시민용 rejectCategory | 09·10·26 |
| `confirmed_at` | timestamptz | Y | 없음 | 최초 확정 시각 | 09·10·26 |
| `next_check_at` | timestamptz | Y | 없음 | 후속 확인 | 09·26 |
| `check_count` | integer | N | 0 | 대조 횟수 | 09·26 |
| `first_deadline` | timestamptz | N | 없음 | 접수 확정 기준 첫 확인 마감 | 09·26 |
| `first_retry_at` | timestamptz | N | 없음 | 최초 복구 가능 시각 | 09·26 |
| `manual_at` | timestamptz | Y | 없음 | 수동 확인 대기열 이관 시각 | 26 |
| `alert_event_id` | uuid | Y | 없음 | 이관과 함께 저장한 ROOT 경보 ID | 26 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_withdrawal_request` | `PRIMARY KEY (withdrawal_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_withdrawal_request_status` | `CHECK (status IN ('PENDING', 'CONFIRMED', 'RESTORED'))` | 허용된 코드만 사용 | D 14 · 구현 제안 |
| CHECK | `ck_withdrawal_request_rental_lock` | `CHECK (rental_lock IN ('WAITING', 'APPROVED', 'REJECTED', 'UNKNOWN'))` | 허용된 코드만 사용 | D 25 · 구현 제안 |
| CHECK | `ck_withdrawal_request_billing_lock` | `CHECK (billing_lock IN ('WAITING', 'APPROVED', 'REJECTED', 'UNKNOWN'))` | 허용된 코드만 사용 | D 25 · 구현 제안 |
| CHECK | `ck_withdrawal_request_check_count_range` | `CHECK (check_count >= 0)` | 음수 차단 | D 14 · 구현 제안 |
| FK | `fk_withdrawal_request_account` | `FOREIGN KEY (account_id) REFERENCES account (account_id) ON DELETE RESTRICT` | 탈퇴 · 삭제 제한 | D 14 · 관계 제안 |
| UNIQUE | `uq_withdrawal_request_receipt` | `UNIQUE (receipt_hash)` | 증표별 한 건 접수 | D 17 · 구현 제안 |
| UNIQUE INDEX | `uq_withdrawal_request_ongoing` | `(account_id) WHERE status IN ('PENDING','CONFIRMED')` | 동시 탈퇴 차단 | D 17 · 색인 제안 |
| CHECK | `ck_withdrawal_request_consent` | `CHECK (is_forfeit_agreed)` | 같은 행의 값·상태 일관성 | D 45 · 검사식 제안 |
| CHECK | `ck_withdrawal_request_confirmed` | `CHECK ((status='CONFIRMED')=(confirmed_at IS NOT NULL) AND (status<>'CONFIRMED' OR (rental_lock='APPROVED' AND billing_lock='APPROVED' AND is_forfeit_agreed)))` | 같은 행의 값·상태 일관성 | D 25 · 검사식 제안 |
| CHECK | `ck_withdrawal_request_reason` | `CHECK ((status='RESTORED')=(reject_reason IS NOT NULL))` | 같은 행의 값·상태 일관성 | D 38 · 검사식 제안 |
| CHECK | `ck_withdrawal_request_category` | `CHECK (reject_reason IN ('REQUEST_IN_PROGRESS','RENTAL_IN_PROGRESS','FEE_PENDING','PAYMENT_ARREARS','REFUND_IN_PROGRESS'))` | [API-ACC-26](Account_API명세서.md#api-acc-26)의 원복 사유 4종과 기존 기록 조회용 `REQUEST_IN_PROGRESS`를 허용하도록 제약 유지 | D-ACC-25·55 |
| INDEX | `ix_withdrawal_request_retry` | `(next_check_at) WHERE status='PENDING'` | 미확정 탈퇴 회수 | D 32 · 색인 제안 |
| CHECK | `ck_withdrawal_request_deadline` | `CHECK (first_deadline>=accepted_at AND first_retry_at=first_deadline+interval '2 minutes')` | 같은 행의 값·상태 일관성 | D 14 · 검사식 제안 |
| CHECK | `ck_withdrawal_request_manual` | `CHECK (check_count<=10 AND (manual_at IS NULL)=(alert_event_id IS NULL) AND (manual_at IS NULL OR (check_count=10 AND next_check_at IS NULL)) AND (check_count<10 OR status<>'PENDING' OR manual_at IS NOT NULL))` | 같은 행의 값·상태 일관성 | D 38 · 검사식 제안 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| status | PENDING | 처리중 | F 09·10·24·26 · 저장 코드 제안 |
| status | CONFIRMED | 확정 | F 09·10·24·26 · 저장 코드 제안 |
| status | RESTORED | 거절원복 | F 09·10·24·26 · 저장 코드 제안 |
| rental_lock | WAITING | 확인전 | F 09·26 · 저장 코드 제안 |
| rental_lock | APPROVED | 승인 | F 09·26 · 저장 코드 제안 |
| rental_lock | REJECTED | 거절 | F 09·26 · 저장 코드 제안 |
| rental_lock | UNKNOWN | 미확인 | F 09·26 · 저장 코드 제안 |
| billing_lock | WAITING | 확인전 | F 09·26 · 저장 코드 제안 |
| billing_lock | APPROVED | 승인 | F 09·26 · 저장 코드 제안 |
| billing_lock | REJECTED | 거절 | F 09·26 · 저장 코드 제안 |
| billing_lock | UNKNOWN | 미확인 | F 09·26 · 저장 코드 제안 |

### 3.10 withdrawal_replay

충돌 복구 근거<br>
F-ACC-26<br>
D-ACC-38 · D-ACC-47

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `replay_no` PK | bigint | N | IDENTITY | 이력 순번 | 26 |
| `withdrawal_id` FK | varchar(40) | N | 없음 | 최초 확정 요청 | 26 |
| `operator_id` | varchar(40) | Y | 없음 | 수동 대조한 운영 담당자. 충돌 건(`manual_check`)을 배정받은 계정 | 26 |
| `evidence_ref` | text | N | 없음 | 대조 근거 | 26 |
| `event_id` | uuid | N | 없음 | 재전송 봉투 | 26 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_withdrawal_replay` | `PRIMARY KEY (replay_no)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| FK | `fk_withdrawal_replay_withdrawal_request` | `FOREIGN KEY (withdrawal_id) REFERENCES withdrawal_request (withdrawal_id) ON DELETE RESTRICT` | 재전송 · 삭제 제한 | D 38 · 관계 제안 |
| UNIQUE | `uq_withdrawal_replay_event` | `UNIQUE (event_id)` | 재전송 추적 | D 38 · 구현 제안 |

### 3.11 driver_stop_request

기사 한 명의 중지 시도<br>
F-ACC-15 · F-ACC-16 · F-ACC-17 · F-ACC-23 · F-ACC-25 · F-ACC-28<br>
D-ACC-08 · D-ACC-16 · D-ACC-29 · D-ACC-37 · D-ACC-48

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `stop_id` PK | varchar(40) | N | 없음 | FieldOps와 공유하는 중지 요청 | 15·16·17·23·25·28 |
| `tenant_id` FK | varchar(3) | N | 없음 | 기사 관할 | 15·16·17·23·25·28 |
| `driver_id` FK | varchar(40) | N | 없음 | 기사 계정 | 15·16·17·23·25·28 |
| `actor_id` | varchar(40) | N | 없음 | 요청자 | 15·16·17·23·25·28 |
| `status` | varchar(32) | N | 없음 | 처리 상태 | 15·16·17·23·25·28 |
| `reason` | text | N | 없음 | 관리자 중지 사유 | 15·17·25 |
| `confirmed_reason` | varchar(32) | Y | 없음 | 중지 확정 당시 사유. 현장 승인 ADMIN, 운영 종료로 먼저 확정하면 TERMINATED(D-ACC-88). 기존 확정 건은 최초 갱신 시 현장 승인으로 보존 | 15·23 |
| `result_reason` | varchar(32) | Y | 없음 | 중지 거절로 원복 시 API-FOP-35의 rejectCode | 15·17·25 |
| `load_count` | integer | Y | 없음 | `LOADED`로 거절됐을 때 API-FOP-35가 답한 적재 대수. 재조회와 뒤늦은 거절 통지(EV-ACC-09)에 같은 값을 답함 | 15·17·25 |
| `sent_at` | timestamptz | Y | 없음 | FieldOps 최초 전달 | 17·25 |
| `pending_response_at` | timestamptz | Y | 없음 | API-ACC-40에서 처음 처리 중 응답을 결정한 시각. 뒤늦은 거절 안내 기준 | 17·25 |
| `resumed_at` | timestamptz | Y | 없음 | 재개된 요청 | 16·23·28 |
| `resume_version` | bigint | Y | 없음 | 재개 당시 계정 버전 | 16·23·28 |
| `next_check_at` | timestamptz | Y | 없음 | 다음 재확인 | 17·25 |
| `check_count` | integer | N | 0 | 재확인 횟수 | 17·25 |
| `claim_id` | varchar(40) | Y | 없음 | 선점한 재확인 시도 | 17·25 |
| `claim_until` | timestamptz | Y | 없음 | 시도 기한 | 17·25 |
| `manual_at` | timestamptz | Y | 없음 | 수동 확인 전환 | 17·25 |
| `alert_event_id` | uuid | Y | 없음 | 전환과 함께 저장한 ROOT 경보 ID | 25 |
| `first_deadline` | timestamptz | N | 없음 | 최초 판정 기한 | 17·25 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_driver_stop_request` | `PRIMARY KEY (stop_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_driver_stop_request_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_driver_stop_request_status` | `CHECK (status IN ('PENDING', 'CONFIRMED', 'RESTORED'))` | 허용된 코드만 사용 | D 08 · 구현 제안 |
| CHECK | `ck_driver_stop_request_reason` | `CHECK ((status='RESTORED')=(result_reason IS NOT NULL) AND result_reason IN ('ON_DUTY','LOADED','OTHER_LOCK'))` | 원복 시에만 사유 필수 | D-ACC-55 |
| CHECK | `ck_driver_stop_request_load` | `CHECK ((result_reason IS NOT DISTINCT FROM 'LOADED')=(load_count IS NOT NULL) AND (load_count IS NULL OR load_count >= 1))` | 적재로 거절됐을 때만 적재 대수가 있음 | D-ACC-55 |
| CHECK | `ck_driver_stop_request_resume_version_range` | `CHECK (resume_version BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_driver_stop_request_check_count_range` | `CHECK (check_count >= 0)` | 음수 차단 | D 08 · 구현 제안 |
| CHECK | `ck_driver_stop_request_claim` | `CHECK ((claim_id IS NULL)=(claim_until IS NULL) AND check_count<=10)` | 같은 행의 값·상태 일관성 | D 29 · 검사식 제안 |
| CHECK | `ck_driver_stop_request_manual` | `CHECK ((manual_at IS NULL)=(alert_event_id IS NULL))` | 수동 전환과 ROOT 경보를 함께 남김 | D 52 |
| FK | `fk_driver_stop_request_account` | `FOREIGN KEY (tenant_id,driver_id) REFERENCES account (tenant_id,account_id) ON DELETE RESTRICT` | 현장계정 · 삭제 제한 | D 08 · 관계 제안 |
| UNIQUE INDEX | `uq_driver_stop_request_active` | `(driver_id) WHERE status='PENDING' OR (status='CONFIRMED' AND resumed_at IS NULL)` | 신규 중지 경합 차단 | D 29 · 색인 제안 |
| CHECK | `ck_driver_stop_request_confirmed_reason` | `CHECK (confirmed_reason IS NULL OR (status='CONFIRMED' AND confirmed_reason IN ('ADMIN','TERMINATED')))` | 확정 후 사유 변경은 trg_confirmed_reason으로 차단 | D 88 |
| CHECK | `ck_driver_stop_request_resume` | `CHECK ((resumed_at IS NULL)=(resume_version IS NULL) AND (resumed_at IS NULL OR status='CONFIRMED'))` | 같은 행의 값·상태 일관성 | D 37 · 검사식 제안 |
| INDEX | `ix_driver_stop_request_due` | `(next_check_at) WHERE status='PENDING'` | 미확정 기사 중지 확인 | D 29 · 색인 제안 |
| UNIQUE | `uq_driver_stop_request_area` | `UNIQUE (tenant_id,driver_id,stop_id)` | 제출 관할·기사·요청 일치 | D 08 · 구현 제안 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| status | PENDING | 처리중 | F 15·16·17·23·25·28 · 저장 코드 제안 |
| status | CONFIRMED | 확정 | F 15·16·17·23·25·28 · 저장 코드 제안 |
| status | RESTORED | 거절원복 | F 15·16·17·23·25·28 · 저장 코드 제안 |

### 3.12 tenant_followup

Tenant 반영 지점<br>
F-ACC-07 · F-ACC-18 · F-ACC-20 · F-ACC-23 · F-ACC-29 · F-ACC-30<br>
D-ACC-03 · D-ACC-05 · D-ACC-07 · D-ACC-36 · D-ACC-66 · D-ACC-67 · D-ACC-90

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `tenant_id` PK | varchar(3) | N | 없음 | Tenant 지역 | 07·18·20·23 |
| `applied_no` | bigint | N | 없음 | 마지막 적용 확정 번호 | 07·18·20·23 |
| `latest_no` | bigint | N | 없음 | 예약 포함 최신 번호 | 07·18·20·23 |
| `is_ready_confirmed` | boolean | N | 없음 | 준비 전환 확인 | 07·18·20·23 |
| `ended_at` | timestamptz | Y | 없음 | 실제 종료 시각 | 07·18·20·23 |
| `service_opened_at` | timestamptz | Y | 없음 | 서비스 개시 시각. 첫 활성 적용 확정(EV-TNT-02)의 적용 시각을 한 번만 기록. 누락 시 하루 한 번 API-TNT-29의 `firstActivatedAt`으로만 복구. 이관 첫 로그인 허용과 회원별 보관 만료(개시 + 1년 또는 3년)의 기준 | 23·24·29·30 |
| `pending_work` | jsonb | Y | 없음 | EV-ACC-07 보존·준비 확인·종료 재처리 중 하나. 완료 시 NULL (Account ERD 3.12, D-ACC-90) | 07·18·20·23 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_tenant_followup` | `PRIMARY KEY (tenant_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_tenant_followup_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_tenant_followup_applied_no_range` | `CHECK (applied_no BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_tenant_followup_latest_no_range` | `CHECK (latest_no BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_tenant_followup_sequence` | `CHECK (latest_no>=applied_no)` | 같은 행의 값·상태 일관성 | D 03 · 검사식 제안 |

**`pending_work` · F-ACC-23 지자체 상태 변경 반영(D-ACC-90)**

할 일이 없으면 SQL `NULL`이다. 지자체마다 아래 세 상태 중 하나를 JSON 객체로 둔다. 해당하지 않는 키는 생략한다. 예정 등록·교체·취소는 `latest_no`만 갱신한다.

| 상태 | 시작과 교체 | 완료 |
|---|---|---|
| 준비 통지 보존 | F-ACC-07 비밀번호 변경에서 지자체 MASTER의 최초 변경과 [EV-ACC-07](Account_API명세서.md#ev-acc-07)을 함께 기록한다. | 등록 대기(`REGISTERED`)이면 보존한다. 준비 확인이나 종료 작업을 기록할 때 객체 전체를 교체한다. |
| 준비 확인 | 미종료·준비 미확인 상태에서 더 큰 적용 번호로 `READY`·`ACTIVE`·`PAUSED`를 반영하면 `{"ready":true}`로 교체한다. | 필요한 세션 승격과 함께 `is_ready_confirmed=true`, `pending_work=NULL`로 갱신한다. 이미 확인했으면 새 준비 작업을 만들지 않는다. |
| 종료 처리 | 미종료 상태에서 더 큰 적용 번호로 `ENDED`를 반영하면 `ended_at`을 기록하고 `{"closing":true}`로 교체한다. | 해당 지자체의 MASTER·GENERAL·배송기사 중 중지 사유가 `TERMINATED`가 아닌 계정(NULL 포함)이 0건이고 마감 갱신까지 성공하면 `pending_work=NULL`이 된다. |

**준비 통지 보존 키**

| 키 | JSON 자료형 | 기록·유지 조건 |
|---|---|---|
| `masterAccountId` | 문자열 | 필수. 통지 본문의 지자체 MASTER 계정 번호(`accountId`). 구버전 복구 때도 같은 계정인지 대조한다. |
| `changedAt` | 시각 문자열 | 필수. 보존한 통지의 발생 시각(`occurred_at`). 구버전 원본을 찾을 때 최초 변경 시각을 쓰고, 새 통지로 복구하면 재변경 시각으로 바뀐다. |
| `eventId` | UUID 문자열 | EV-ACC-07 번호. 원본 보존 시 필수. 구버전에서는 `topic`·`payload`와 함께 빠질 수 있다. |
| `topic` | 문자열 | 통지의 실제 발행 토픽. 원본 보존 시 필수. |
| `payload` | 객체 | 통지 본문 전체(`tenantId`, `accountId`, `changedAt`). 원본 보존 시 필수. |
| `reconfirmedAt` | 시각 문자열 | 구버전에서 번호와 원본이 모두 없을 때만 같은 MASTER가 재발급받은 임시 비밀번호를 실제로 변경한 시각을 기록한다. 재발급만으로는 남지 않는다. 원본 또는 새 통지를 보존할 때 제거한다. |

재발급 뒤 다시 변경해도 보존한 통지와 재시도 횟수는 유지한다. API-TNT-29 지자체 최신 상태 확인에서 등록 대기이면 더 큰 적용 번호를 먼저 반영한다. 응답의 적용 번호가 반영 후 `applied_no`와 같으면 같은 통지 번호·토픽·본문·발생 시각으로 다시 보낸다. 아웃박스에서 지워졌어도 보존한 값으로 복원한다.

[구버전 준비 확인 대기 복구](Account_API명세서.md#acc-legacy-ready)에서는 번호가 없으면 재변경 때와 등록 대기 확인 때 지자체·MASTER·최초 변경 시각이 일치하는 아웃박스 원본을 먼저 찾는다. 한 건이면 그 통지를 보존하고, 여러 건이거나 조회 실패면 임의로 발행하지 않는다. 등록 대기 확인 때도 원본이 없고 `reconfirmedAt`이 있으며 같은 지자체 MASTER가 사용 상태이고 최초 변경을 마쳤을 때만 그 시각으로 한 번 새로 발행한다. 발행과 보존은 같은 트랜잭션에서 처리한다.

**준비 확인·종료 처리와 재시도 키**

| 키 | JSON 자료형 | 기록·유지 조건 |
|---|---|---|
| `ready` | 불리언 | 준비 확인 작업에만 `true`. 세션 승격 등이 남으면 유지한다. |
| `closing` | 불리언 | 종료 처리에만 `true`. 계정별로 처리하고 마감할 때까지 유지한다. |
| `attempts` | 정수 | 세 상태의 빠른 자동 재시도 횟수. 최초 통지에는 0을 기록한다. 구버전이나 객체 교체 직후에는 없을 수 있어 0으로 읽는다. 원본 조회 전에 1씩 올리며 최대 10회다. 일일 대조와 수동 요청은 횟수를 올리지 않는다. |
| `alerted` | 불리언 | 종료 자동 재시도 10회 뒤에도 계정이 남으면 ROOT 경보(`ACC_TENANT_FOLLOWUP_FAILED`)를 한 번 아웃박스에 넣으면서 `true`를 기록한다. 준비 대기에는 없다. |
| `manualRetryNo` | 정수 | 경보 뒤 수동 요청이 대기 중일 때만 있다. 대상은 실제 종료 적용 번호(`applied_no`)다. 복구 작업이 번호 일치를 확인하고 이 키만 지운 뒤 한 번 처리한다. |
| `manualRevision` | 정수 | 수동 요청 순번. 첫 요청 전에는 생략하며 0으로 읽는다. 접수마다 1씩 올리고 소비 후에도 유지한다. 종료 마감 시 객체와 함께 없어진다. |

10회 뒤에도 일일 대조는 계속한다. 준비 대기는 등록 대기 확인 시 같은 통지를 다시 보낸다. 경보가 난 종료 건은 일일 대조나 중복 이벤트로 재개하지 않는다.

[수동 재처리 SQL](Account_API명세서.md#acc-close-retry)은 지자체와 종료 적용 번호가 일치하고 `ended_at`이 있으며 `closing=true`, `alerted=true`, `attempts >= 10`인 행에서 대기 요청이 없고 조회한 순번이 같을 때만 접수한다. 소비 후에도 횟수와 경보는 유지한다. 같은 종료 건 한 행에서 `queued`와 `closing`이 모두 NULL이고 `remaining`이 0일 때만 완료다. 실행이 끝나도 `closing`이 남으면 원인 조치 후 최신 순번으로 다시 요청한다. 남은 계정이 0건이면 마감만 다시 한다.

<a id="acc-precheck-storage"></a>

### 3.13 migration_check

기관 전체 확정본의 검사<br>
F-ACC-24 · F-ACC-29 · F-ACC-30<br>
D-ACC-39 · D-ACC-41 · D-ACC-42

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `check_id` PK | varchar(40) | N | 없음 | 검사 참조 | 24·29·30 |
| `tenant_id` FK | varchar(3) | N | 없음 | 원래 지역 | 24·29·30 |
| `legacy_org_id` FK | varchar(40) | N | 없음 | Integration 기관 코드 | 24·29·30 |
| `service_name` | text | N | 없음 | 기존 서비스명 | 24·29 |
| `closure_ref` | text | N | 없음 | 확정 명단 참조(거부 마감일의 확정 명단 또는 종료 시점 최종 자료) | 24·29 |
| `status` | varchar(32) | N | 없음 | 전체 시스템 검사 상황 | 24·29·30 |
| `migration_id` | varchar(40) | Y | 없음 | API-ACC-61에서 검사한 이관 번호. 종전 검사에서 확인하지 못한 경우 NULL. API-ACC-96의 `finalId`와 대조 | 29 |
| `snapshot_version` | varchar(40) | N | 없음 | Integration source_version 원문 | 24·29 |
| `is_replay_purged` | boolean | N | false | 회원 대조값 파기로 전체 검사 결과 재현 불가 | 24·29 |
| `request_hash` | varchar(64) | Y | 없음 | 사전 검사 요청의 HMAC. 원본·목록 파기 후 동일 요청 재확인용. 종전 검사는 NULL | 24·29 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_migration_check` | `PRIMARY KEY (check_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_migration_check_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_migration_check_status` | `CHECK (status IN ('CHECKING', 'DONE', 'FAILED'))` | 허용된 코드만 사용 | D 39 · 구현 제안 |
| UNIQUE | `uq_migration_check_version` | `UNIQUE (tenant_id,legacy_org_id,snapshot_version)` | 기관과 버전별 검사 한 번 | D 39 · 구현 제안 |
| UNIQUE | `uq_migration_check_area` | `UNIQUE (tenant_id,check_id)` | 원천 지역 일치 | D 39 · 구현 제안 |
| CHECK | `ck_migration_check_org` | `CHECK (legacy_org_id ~ '^[A-Z0-9_]{1,40}$')` | 같은 행의 값·상태 일관성 | D 39 · 검사식 제안 |
| CHECK | `ck_migration_check_version` | `CHECK (btrim(snapshot_version)<>'')` | 같은 행의 값·상태 일관성 | D 39 · 검사식 제안 |
| FK | `fk_migration_check_migration_agency` | `FOREIGN KEY (tenant_id,legacy_org_id) REFERENCES migration_agency (tenant_id,legacy_org_id) ON DELETE RESTRICT` | 기한적용 · 삭제 제한 | D 39 · 관계 제안 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| status | CHECKING | 검사중 | F 24·29·30 · 저장 코드 제안 |
| status | DONE | 검사완료 | F 24·29·30 · 저장 코드 제안 |
| status | FAILED | 검사실패 | F 24·29·30 · 저장 코드 제안 |

**사전 검사 재확인** · F-ACC-29 이관 회원 일괄 등록에서 `request_hash`는 지자체와 [API-ACC-61 이관 회원 사전 검사](Account_API명세서.md#acc-precheck-replay) 요청 전체의 HMAC이다. 회원별 `migration_match.member_ref_hash`는 객체 참조를, `migration_match.input_hash`는 참조와 내용 확인값을 대조한다. 회원 대조 행이 삭제되면 `trg_migration_replay_purged`가 해당 판의 `is_replay_purged`를 같은 거래에서 참으로 바꾼다. 검사 완료 상태와 남은 회원의 근거는 보존한다. 재확인 시 파기 표시와 보류 명단을 동일한 DB 스냅샷에서 읽는다. 파기한 판의 재확인은 409 `ACC_MIGRATION_REPLAY_PURGED`로 구분한다(연동안). S3 원본만 파기해 회원별 대조 행이 모두 남아 있으면 검사 결과는 `migration_match.result`와 `migration_source`의 원천 회원 참조로 복원한다. 종전 검사의 대조값은 추정하지 않고 원본으로 다시 검사한 뒤 채운다.

### 3.14 migration_source

원천 회원의 고유 참조. 첫 로그인 전 계정을 파기할 때 종료한 원천의 소유 회원과 기존 회원번호 암호문을 비우고 재반영 방지용 행은 남긴다<br>
F-ACC-08 · F-ACC-09 · F-ACC-23 · F-ACC-24 · F-ACC-26 · F-ACC-29 · F-ACC-30 · F-ACC-32 · F-ACC-33<br>
D-ACC-39 · D-ACC-41 · D-ACC-42 · D-ACC-43 · D-ACC-67 · D-ACC-72 · D-ACC-73 · D-ACC-91

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `source_id` PK | varchar(40) | N | 없음 | 내부 원천 참조 | 08·24·29·30 |
| `tenant_id` | varchar(3) | N | 없음 | 원래 지역 | 08·24·29·30 |
| `source_system_id` | varchar(40) | N | 없음 | Integration 원천 시스템 코드 | 24·29 |
| `legacy_member_key` | varchar(64) | N | 없음 | 기존 회원번호의 대조값 | 24·29 |
| `legacy_member_cipher` | bytea | Y | 없음 | 원천 반환에 필요한 회원번호 암호문. 종료한 원천은 파기 때 NULL | 24·29·32·33 |
| `account_id` FK | varchar(40) | Y | 없음 | 대기·미연결 보류는 NULL. 가입 완료 또는 기관 등록 때 대조한 정상 회원 | 01·08·24·29·30·32 |
| `issue_round` | varchar(40) | Y | 없음 | Integration issue_seq 원문, 미재사용 보장 시 생략 | 24·29 |
| `is_closed` | boolean | N | false | 원천 회원의 재반영 금지 표식 | 09·23·24·26·29 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |
| `phone_cipher` | bytea | Y | 없음 | 기관 정규화 전화번호 암호문. 사전 검사·종전 자료·파기 후 NULL | 01·24·29 |
| `name_cipher` | bytea | Y | 없음 | 기관 회원 이름 암호문. 미제공·종전 자료·파기 후 NULL | 01·24·29 |
| `birth_date_cipher` | bytea | Y | 없음 | 기관 회원 생년월일 암호문. 미제공·종전 자료·파기 후 NULL | 01·24·29 |
| `retention_years` | integer | Y | 없음 | 원천 회원별 보관 연수(1 또는 3). 미수신은 NULL, 연결·만료 판정과 첫 로그인 대조·완료 통지에서 제외 | 01·08·24·29·30·32·33 |
| `retention_final_id` | varchar(40) | Y | 없음 | 보관 기간을 반영한 최신 종료 확정본 이관 번호(finalId) | 29 |
| `retention_previous_id` | varchar(40) | Y | 없음 | 해당 확정본의 직전 이관 번호(previousId). 최초는 마감 명단, 이후는 직전 확정본 | 29 |
| `retention_source_version` | varchar(40) | Y | 없음 | 기간 산정에 사용한 종료 확정본 버전. 등록 판과 다를 수 있음, 미수신은 NULL | 29 |
| `retention_rechecked_at` | timestamptz | Y | 없음 | 종전 첫 로그인 뒤 최초 기간을 반영한 원천의 재대조 시각. 그 밖에는 NULL | 29·30 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| CHECK | `ck_migration_source_retention` | `num_nonnulls(retention_years,retention_final_id,retention_previous_id,retention_source_version) IN (0,4) AND retention_years IN (1,3) AND retention_final_id<>retention_previous_id AND btrim(retention_final_id)<>'' AND btrim(retention_previous_id)<>'' AND btrim(retention_source_version)<>''` | 미수신은 네 값 모두 NULL, 수신하면 함께 저장 | D-ACC-67·91 |
| CHECK | `ck_migration_source_cipher` | `CHECK ((legacy_member_cipher IS NULL OR (octet_length(legacy_member_cipher) > 37 AND substring(legacy_member_cipher from 1 for 1)=decode('01','hex'))))` | AES-256-GCM 봉투의 형식 번호와 최소 길이 | D-ACC-75~77 |
| PK | `pk_migration_source` | `PRIMARY KEY (source_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_migration_source_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| FK | `fk_migration_source_account` | `FOREIGN KEY (account_id) REFERENCES account (account_id) ON DELETE RESTRICT` | 연결 · 삭제 제한 | D 39 · 관계 제안 |
| UNIQUE | `uq_migration_source_scope` | `UNIQUE (tenant_id,source_id)` | 원천 지역 일치 | D 39 · 구현 제안 |
| CHECK | `ck_migration_source_system` | `CHECK (source_system_id ~ '^[A-Z0-9_]{1,40}$')` | 같은 행의 값·상태 일관성 | D 39 · 검사식 제안 |
| CHECK | `ck_migration_source_round` | `CHECK (issue_round IS NULL OR btrim(issue_round)<>'')` | 같은 행의 값·상태 일관성 | D 39 · 검사식 제안 |
| UNIQUE INDEX | `uq_migration_source_issued` | `(tenant_id,source_system_id,legacy_member_key,issue_round) WHERE issue_round IS NOT NULL` | 발급 차수를 포함한 원천 참조 | D 41 · 색인 제안 |
| UNIQUE INDEX | `uq_migration_source_unissued` | `(tenant_id,source_system_id,legacy_member_key) WHERE issue_round IS NULL` | 차수 없는 동일 원천 중복 차단 | D 41 · 색인 제안 |
| CHECK | `ck_migration_source_phone_cipher` | `CHECK (phone_cipher IS NULL OR (octet_length(phone_cipher)>37 AND substring(phone_cipher from 1 for 1)=decode('01','hex')))` | 원천 암호문 형식과 전화번호 유무 확인 | D-ACC-75·85 |
| CHECK | `ck_migration_source_name_cipher` | `CHECK (name_cipher IS NULL OR (octet_length(name_cipher)>37 AND substring(name_cipher from 1 for 1)=decode('01','hex')))` | 원천 암호문 형식과 전화번호 유무 확인 | D-ACC-75·85 |
| CHECK | `ck_migration_source_birth_date_cipher` | `CHECK (birth_date_cipher IS NULL OR (octet_length(birth_date_cipher)>37 AND substring(birth_date_cipher from 1 for 1)=decode('01','hex')))` | 원천 암호문 형식과 전화번호 유무 확인 | D-ACC-75·85 |
| CHECK | `ck_migration_source_contact` | `CHECK (phone_cipher IS NOT NULL OR (name_cipher IS NULL AND birth_date_cipher IS NULL))` | 원천 암호문 형식과 전화번호 유무 확인 | D-ACC-75·85 |

**가입 전 보관** · API-ACC-61은 원천 참조와 판별 대조값을 만든다. API-ACC-62에서 확인한 원천의 정규화 번호와 제공된 이름·생년월일을 `source_id`와 열에 묶어 각각 암호화한다. 종전·사전 검사·파기된 행을 위해 NULL을 허용한다. 열린 신규 대기 건에는 번호 암호문이 필요하다. 계정·프로필을 만들지 않으며, 번호를 점유하지 않는다. 원천을 닫으면 세 암호문을 함께 비운다.

**기간과 정정판**(F-ACC-29 이관 회원 일괄 등록 P5) · [API-ACC-96](Account_API명세서.md#api-acc-96)은 등록 당시 지자체·기관·이관 번호, 요청 번호와 원천 참조를 대조한다. 기간 산정 판은 해당 기관의 `migration_check.migration_id`·`snapshot_version`과 검사 완료 여부로 확인한다. 등록 판과 달라도 등록 입력·대조값은 바꾸지 않는다. 동일 원천의 최초·중복 요청은 한 행의 기간을 공유한다. 원천을 잠근 뒤 동일 판·동일 값은 재사용하고 직전 번호가 마지막으로 반영한 확정본 번호와 같은 정정만 반영한다. 현재·직전 번호는 Integration 판 식별값으로, 최초 등록의 `migration_id`나 회원별 `previous_request_id`를 변경하지 않는다. 미수신 원천의 시작 판은 등록 범위와 API-ACC-61 검사 결과로 대조한다. `guard_migration()`은 이전 판·동일 판의 값 변경과 완료·종료 뒤 변경을 막는다. 정상 계정은 종전 첫 로그인 뒤 미완료 원천의 최초 기간만 예외로 허용한다. 만료 종료 뒤에도 최종 판과 연수는 재요청 대조용으로 남긴다.

**기한 계산** · `migration_deadline()`은 `tenant_followup.service_opened_at`에 한국 시각 기준 달력 연수를 더한다. `migration_link_allowed()`는 연수 미수신이면 거절하고 수신했으면 개시 전 또는 판정 시각이 만료 시각보다 이른 경우만 허용한다. 보류·본인 대조·운영 종료 조건은 별도로 적용한다. 가입, PASS 확인, 첫 로그인, 넘겨받기, 등록 재확인과 정각 정리는 같은 회원별 기한을 쓴다. 기간 정정으로 새 기한에 이미 도달한 미연결 건은 같은 거래에서 닫는다.

### 3.15 migration_match

원천별 중복 검사와 이관 건별 본인 대조<br>
F-ACC-01 · F-ACC-24 · F-ACC-29 · F-ACC-30 · F-ACC-32 · F-ACC-33 · F-ACC-36<br>
D-ACC-39 · D-ACC-41 · D-ACC-42 · D-ACC-62 · D-ACC-72 · D-ACC-82~84

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `check_id` PK·FK | varchar(40) | N | 없음 | 전체 검사 | 24·29 |
| `source_id` PK·FK | varchar(40) | N | 없음 | 원천 회원 | 24·29 |
| `tenant_id` FK | varchar(3) | N | 없음 | 대상 지역 | 24·29 |
| `phone_key` | varchar(64) | Y | 없음 | 기관 전체 정규화 전화번호 비교 | 24·29 |
| `phone_key_version` | bigint | Y | 없음 | 사전 검사 시 적용한 전화번호 검색 키 버전 | 24·29 |
| `identity_key` | varchar(64) | Y | 없음 | 기관의 정규화 번호와 이름의 HMAC. 이름이 없거나 번호 오류면 NULL | 01·24·29·30·32·33·36 |
| `identity_key_version` | bigint | Y | 없음 | 기관 자료의 이름 대조용 HMAC 키 버전 | 01·24·29·30·32·33·36 |
| `birth_date_key` | varchar(64) | Y | 없음 | 기관의 정규화 번호와 생년월일의 HMAC. 생년월일이 없거나 입력 오류면 NULL | 01·24·29·30·32·33·36 |
| `birth_date_key_version` | bigint | Y | 없음 | 기관 자료의 생년월일 대조용 HMAC 키 버전 | 01·24·29·30·32·33·36 |
| `result` | varchar(32) | N | 없음 | 판정 | 24·29 |
| `input_hash` | varchar(64) | N | 없음 | 사전 검사 시 Account가 계산한 회원별 원본 대조값 | 24·29 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |
| `member_ref_hash` | varchar(64) | Y | 없음 | 사전 검사한 회원별 객체 참조의 SHA-256. 원문 파기 뒤 재확인에 사용 | 01·24·29 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| CHECK | `ck_migration_match_phone_key_version` | `CHECK ((phone_key IS NULL)=(phone_key_version IS NULL) AND phone_key ~ '^[0-9a-f]{64}$' AND phone_key_version BETWEEN 1 AND 9007199254740991)` | HMAC-SHA256 소문자 16진수와 키 버전 동시 관리 | D-ACC-75~77 |
| CHECK | `ck_migration_match_identity_key_version` | `CHECK ((identity_key IS NULL)=(identity_key_version IS NULL) AND identity_key ~ '^[0-9a-f]{64}$' AND identity_key_version BETWEEN 1 AND 9007199254740991)` | HMAC-SHA256 소문자 16진수와 키 버전 동시 관리 | D-ACC-75~77 |
| CHECK | `ck_migration_match_birth_date_key_version` | `CHECK ((birth_date_key IS NULL)=(birth_date_key_version IS NULL) AND birth_date_key ~ '^[0-9a-f]{64}$' AND birth_date_key_version BETWEEN 1 AND 9007199254740991)` | 생년월일 대조값과 버전은 함께 저장하거나 함께 비움 | D-ACC-75·82 |
| CHECK | `ck_migration_match_clear_keys` | `CHECK (result<>'CLEAR' OR phone_key IS NOT NULL)` | 기관 자료의 필수 대조값은 전화번호 하나 | D-ACC-82 |
| CHECK | `ck_migration_match_contact` | `CHECK (phone_key IS NOT NULL OR (identity_key IS NULL AND birth_date_key IS NULL))` | 전화번호가 없으면 이름·생년월일 대조값도 비움 | D-ACC-82 |
| PK | `pk_migration_match` | `PRIMARY KEY (check_id,source_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_migration_match_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_migration_match_result` | `CHECK (result IN ('CLEAR', 'DUPLICATE', 'INVALID', 'BIRTH_DATE_INVALID', 'CONFLICT'))` | 이관 회원 한 명의 사전 검사 결과 | D-ACC-41·82 |
| FK | `fk_migration_match_migration_check` | `FOREIGN KEY (tenant_id,check_id) REFERENCES migration_check (tenant_id,check_id) ON DELETE RESTRICT` | 검사 · 삭제 제한 | D 39 · 관계 제안 |
| FK | `fk_migration_match_migration_source` | `FOREIGN KEY (tenant_id,source_id) REFERENCES migration_source (tenant_id,source_id) ON DELETE RESTRICT` | 검사대상 · 삭제 제한 | D 39 · 관계 제안 |
| UNIQUE | `uq_migration_match_scope` | `UNIQUE (tenant_id,check_id,source_id)` | 검사 단위 일치 | D 39 · 구현 제안 |
| INDEX | `ix_migration_match_phone` | `(check_id,phone_key)` | 500명 분할 전 중복 그룹 | D 41 · 색인 제안 |
| UNIQUE | `uq_migration_match_proof` | `UNIQUE (tenant_id,check_id,source_id,input_hash)` | 등록 요청의 원본 일치 | D 42 · 구현 제안 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| result | CLEAR | 정상 | F 24·29 · 저장 코드 제안 |
| result | DUPLICATE | 전화번호중복 | F 24·29 · 등록 전 보류 사유 PHONE_DUPLICATE |
| result | INVALID | 오류 | F 24·29 · 등록 전 보류 사유 PHONE_INVALID |
| result | BIRTH_DATE_INVALID | 기관이 보낸 생년월일 형식·날짜 오류 | F-ACC-29 이관 회원 일괄 등록 · D-ACC-82 |
| result | CONFLICT | 소유자충돌 | F 24·29 · 등록 전 보류 사유 OWNER_CONFLICT |

**회원별 비교 항목**(D-ACC-82) · Account만 기관 원문을 읽는다. 이관 자료에 아래 두 열이 없거나 값이 비면 해당 대조값과 버전을 `NULL`로 둔다. 빈칸과 형식 오류를 구분하고, 항목의 유무와 값은 `input_hash`의 대조 대상에 포함한다. Integration에는 원문·대조값을 반환하지 않는다.

| 이관 자료 | `phone_key` | `identity_key` | `birth_date_key` |
|---|---|---|---|
| 전화번호·이름·생년월일 | 비교 | 비교 | 비교 |
| 전화번호·생년월일 | 비교 | NULL | 비교 |
| 전화번호·이름 | 비교 | 비교 | NULL |
| 전화번호 | 후보 검색만 허용. PASS_REQUIRED | NULL | NULL |

API-ACC-61의 문제 회원은 Integration에서 등록 전에 보류한다. `guard_migration`은 해당 검사로 등록 확정하는 것을 막는다. API-ACC-62의 `CHECK_MISMATCH`는 원본 정정 필요를 확인하기 전에 알림을 요청하지 않는다.

`ix_migration_match_signup`은 CLEAR 건의 전화번호 검색값·버전·지역·원천 순으로 가입 시 대상을 찾는다. 신청자는 시민 프로필의 입력값으로만 검증한다. 전화번호만 일치하는 건은 `migration_identity_result`가 PASS_REQUIRED를 반환한다.

### 3.16 migration_request

회원별 반영·인수 기록. 파기는 행을 지우지 않고 종료 건의 검사 번호·대조값·회원 번호를 비운다(`protect_input()`, `guard_migration()`). 원천 회원 참조와 종료 표시는 남아 같은 원천의 늦은 재반영을 막는다<br>
F-ACC-08 · F-ACC-09 · F-ACC-23 · F-ACC-24 · F-ACC-26 · F-ACC-29 · F-ACC-30<br>
D-ACC-39 · D-ACC-40 · D-ACC-41 · D-ACC-42 · D-ACC-43 · D-ACC-44 · D-ACC-49 · D-ACC-62 · D-ACC-63 · D-ACC-66 · D-ACC-70 · D-ACC-72 · D-ACC-78 · D-ACC-79 · D-ACC-80 · D-ACC-81 · D-ACC-82~84

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `request_id` PK | varchar(40) | N | 없음 | Integration 계정 반영 요청 번호 | 08·09·23·24·26·29·30 |
| `tenant_id` FK | varchar(3) | N | 없음 | 원래 지역 | 08·09·23·24·26·29·30 |
| `migration_id` FK | varchar(40) | N | 없음 | Integration 이관 번호 | 08·09·23·24·26·29·30 |
| `check_id` FK | varchar(40) | Y | 없음 | 미확정 인계·파기 후 비움. 종료 건에서만 비울 수 있고 원천 회원(`source_id`)은 남김 | 24·29 |
| `source_id` FK | varchar(40) | Y | 없음 | 검사 원천 회원 | 08·09·23·24·26·29·30 |
| `previous_request_id` FK | varchar(40) | Y | 없음 | 정정 전 요청 번호. 미등록 또는 등록 뒤 보류된 원천의 정정에 사용 | 24·29 |
| `input_hash` FK | varchar(64) | Y | 없음 | Account 생성 대조값. 종료 뒤 파기 때 비움 | 24·29 |
| `first_result` | varchar(32) | N | 없음 | 최초 접수 결과. WAITING은 가입 대기, CREATED는 종전 계정 생성 | 24·29 |
| `first_reason` | text | Y | 없음 | 최초 등록 판정 사유. 이름 불일치는 NAME_MISMATCH, 생년월일 불일치는 BIRTH_DATE_MISMATCH | 24·29 |
| `status` | varchar(32) | N | 없음 | WAITING 가입 대기, HELD 보류, REGISTERED 연결, CLOSED 종료, RECEIVED 인수 | 08·09·23·24·26·29·30 |
| `account_id` FK | varchar(40) | Y | 없음 | 등록 응답 회원. 종료 뒤 파기 때 비움(행은 남김). 첫 로그인 전 계정의 건을 같은 사람의 정상 계정이 넘겨받으면 그 회원으로 바꿈(F-ACC-32 A3, D-ACC-72) | 08·09·23·24·26·29·30·32 |
| `withdrawal_id` FK | varchar(40) | Y | 없음 | 재반영 방지용 탈퇴 참조. 연결 건과 탈퇴 확정 시 본인 일치한 미연결 보류·가입 대기 건에 기록 | 09·23·24·26·29 |
| `closed_at` | timestamptz | Y | 없음 | 최초 종료 시각. 계정 파기·재요청 때도 유지 | 09·23·24·26·29 |
| `handover_ref` | varchar(40) | Y | 없음 | 중앙 인수 근거 | 23·24·29 |
| `received_at` | timestamptz | Y | 없음 | 인수 확인 시각 | 23·24·29 |
| `last_checked_at` | timestamptz | Y | 없음 | 지역의 마지막 확인 시각 | 29 |
| `unresolved_reason` | varchar(24) | Y | 없음 | 인수 요청의 미확정 사유 | 29 |
| `stored_result` | varchar(16) | Y | 없음 | 인수 당시 저장 결과. 중복 접수는 원천과 검사 판이 일치하는 원 등록의 현재 결과, NONE은 등록 기록 없음 | 29 |
| `final_result` FK | varchar(32) | Y | 없음 | 보류 해제 후에도 돌려줄 확정값 | 24·29 |
| `original_request_id` FK | varchar(40) | Y | 없음 | 다른 요청에서 이미 확정된 최초 결과 참조, 정정 전 번호와 구분 | 24·29 |
| `hold_reason` | varchar(24) | Y | 없음 | 현재 보류 사유. 전화번호 단독은 PASS_REQUIRED, 대조 불일치·불가 또는 종전 번호 오류는 별도 보류 | 01·24·29 |
| `held_at` | timestamptz | Y | 없음 | 보류 시작 시각. 해제·종료 시 NULL | 29 |
| `close_reason` | varchar(24) | Y | 없음 | 종료 요청(API-ACC-93)의 사유(`REFUSED`·`REVOKED`·`LEGACY_LEFT`·`POST_OPEN_REVOKED`·`RETENTION_EXPIRED`, 자체 만료 포함), 또는 지자체 운영 종료 때 첫 로그인 전 계정의 건을 닫은 표시(`TENANT_ENDED`, D-ACC-73). 그 밖의 종료(탈퇴 확정·종전 사유 미상)는 NULL | 23·24·29 |
| `first_login_event_id` | uuid | Y | 없음 | 가입·PASS 확인으로 대기 건을 연결하거나 종전 첫 로그인·넘겨받기 때 발행한 EV-ACC-12 번호. 처음부터 정상 회원에게 연결하면 NULL | 01·29·30·32 |
| `created_at` | timestamptz | N | now() | 생성 시각. 원천별 최초 WAITING 요청의 값은 API-ACC-62 firstAcceptedAt으로 유지 | 29 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |
| `first_login_completed_at` | timestamptz | Y | 없음 | 최초 EV-ACC-12 `completedAt`. 가입·고객센터 확인 후 연결, 종전 정상 전환 또는 넘겨받기 확정 시각. 대기 중이거나 처음부터 정상 계정에 연결한 건은 NULL | 24·29·30·32 |
| `close_type` | varchar(16) | Y | 없음 | API-ACC-93과 자체 만료의 최초 종료 유형. 계정 파기 뒤에도 `closed_at`과 함께 보존. 다른 경로의 종료와 이전 판에서 유형을 남기지 않은 건은 NULL | 24·29 |
| `pass_receipt_id` | varchar(64) | Y | 없음 | 고객센터 PASS와 원천 권리를 확인한 일회성 증빙 번호. 전화번호 단독 보류 또는 가입 대기 뒤 불일치 정정에 사용 | 01·24·29 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_migration_request` | `PRIMARY KEY (request_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_migration_request_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_migration_request_first_result` | `CHECK (first_result IN ('WAITING','LINKED','CREATED','HELD','REJECTED','UNKNOWN'))` | 허용된 코드만 사용 | D 41 · 구현 제안 |
| CHECK | `ck_migration_request_status` | `CHECK (status IN ('WAITING','HELD','REGISTERED','CLOSED','RECEIVED'))` | 허용된 코드만 사용 | D 39 · 구현 제안 |
| FK | `fk_migration_request_migration_match` | `FOREIGN KEY (tenant_id,check_id,source_id,input_hash) REFERENCES migration_match (tenant_id,check_id,source_id,input_hash) ON DELETE RESTRICT` | 대조 · 삭제 제한 | D 39 · 관계 제안 |
| FK | `fk_migration_request_migration_request` | `FOREIGN KEY (tenant_id,previous_request_id) REFERENCES migration_request (tenant_id,request_id) ON DELETE RESTRICT` | 정정 · 삭제 제한 | D 39 · 관계 제안 |
| FK | `fk_migration_request_account` | `FOREIGN KEY (account_id) REFERENCES account (account_id) ON DELETE RESTRICT` | 등록 · 삭제 제한 | D 39 · 관계 제안 |
| FK | `fk_migration_request_withdrawal_request` | `FOREIGN KEY (withdrawal_id) REFERENCES withdrawal_request (withdrawal_id) ON DELETE RESTRICT` | 종료 · 삭제 제한 | D 43 · 관계 제안 |
| UNIQUE | `uq_migration_request_area` | `UNIQUE (tenant_id,request_id)` | 정정·안내 지역 일치 | D 39 · 구현 제안 |
| UNIQUE | `uq_migration_request_scope` | `UNIQUE (tenant_id,migration_id,request_id)` | 명단의 지역·이관 일치 | D 56 |
| FK | `fk_migration_request_migration_scope` | `FOREIGN KEY (tenant_id,migration_id) REFERENCES migration_scope (tenant_id,migration_id) ON DELETE RESTRICT` | 사전 검사의 기관과 대조 | D 56 |
| UNIQUE | `uq_migration_request_handover` | `UNIQUE (handover_ref)` | 요청별 인수 참조 번호 | D 49 |
| CHECK | `ck_migration_request_handover` | `CHECK (num_nonnulls(handover_ref,received_at,last_checked_at,unresolved_reason,stored_result) IN (0,5) AND btrim(handover_ref)<>'')` | 인수 증빙 일괄 기록 | D 49 |
| CHECK | `ck_migration_request_unresolved` | `CHECK (unresolved_reason IN ('NO_RESPONSE','HELD','REF_MISMATCH'))` | 미확정 사유 3종 | D 49 |
| CHECK | `ck_migration_request_snapshot` | `CHECK (stored_result IN ('WAITING','CREATED','LINKED','HELD','REJECTED','CLOSED','NONE') AND (stored_result<>'NONE' OR (first_result='UNKNOWN' AND status IN ('RECEIVED','CLOSED') AND account_id IS NULL AND final_result IS NULL)))` | NONE은 등록 성공 제외 | D 49 |
| CHECK | `ck_migration_request_pair` | `CHECK ((check_id IS NULL OR source_id IS NOT NULL) AND (check_id IS NOT NULL OR source_id IS NULL OR status='CLOSED') AND previous_request_id IS DISTINCT FROM request_id)` | 같은 행의 값·상태 일관성 | D 39 · 검사식 제안 |
| CHECK | `ck_migration_request_result` | `CHECK ((status='CLOSED')=(closed_at IS NOT NULL) AND (status<>'REGISTERED' OR (account_id IS NOT NULL AND source_id IS NOT NULL)) AND (status<>'RECEIVED' OR handover_ref IS NOT NULL))` | 같은 행의 값·상태 일관성 | D 41 · 검사식 제안 |
| INDEX | `ix_migration_request_owner` | `(account_id,tenant_id)` | 본인 지역·탈퇴 시 대상 추출 | D 44 · 색인 제안 |
| CHECK | `ck_migration_request_final_result` | `CHECK (final_result IN ('LINKED', 'CREATED'))` | 허용된 코드만 사용 | D 41 · 구현 제안 |
| CHECK | `ck_migration_request_registered` | `CHECK ((status<>'REGISTERED' OR (final_result IS NOT NULL AND input_hash IS NOT NULL)) AND (final_result IS NULL OR status='CLOSED' OR (account_id IS NOT NULL AND status='REGISTERED')) AND original_request_id IS DISTINCT FROM request_id AND (original_request_id IS NULL OR (final_result IS NOT NULL AND source_id IS NOT NULL)))` | 같은 행의 값·상태 일관성 | D 41 · 검사식 제안 |
| CHECK | `ck_migration_request_original` | `CHECK (check_id IS NULL OR input_hash IS NOT NULL)` | 같은 행의 값·상태 일관성 | D 41 · 검사식 제안 |
| CHECK | `ck_migration_request_first` | `CHECK (first_result NOT IN ('LINKED','CREATED') OR final_result IS NOT DISTINCT FROM first_result)` | 같은 행의 값·상태 일관성 | D 41 · 검사식 제안 |
| UNIQUE | `uq_migration_request_confirmed` | `UNIQUE (tenant_id,request_id,source_id,account_id,final_result)` | 동일 원천의 결과만 재사용 | D 41 · 구현 제안 |
| FK | `fk_migration_request_original` | `FOREIGN KEY (tenant_id,original_request_id,source_id,account_id,final_result) REFERENCES migration_request (tenant_id,request_id,source_id,account_id,final_result) ON DELETE RESTRICT` | 최초결과 · 삭제 제한 | D 41 · 관계 제안 |
| UNIQUE INDEX | `uq_migration_request_primary_result` | `(tenant_id,source_id) WHERE final_result IS NOT NULL AND original_request_id IS NULL` | 원천 회원별 최초 결과 한 건, 종료 이후도 유지 | D 39·41·43 · NF-ACC-06 |
| CHECK | `ck_migration_request_confirmed_origin` | `CHECK (final_result IS NULL OR source_id IS NOT NULL)` | 같은 행의 값·상태 일관성 | D 39 · 구현 제안 |
| CHECK | `ck_migration_request_hold` | `CHECK ((hold_reason IS NULL)=(held_at IS NULL) AND (hold_reason IS NULL OR (status='REGISTERED' AND final_result IN ('CREATED','LINKED') AND first_login_event_id IS NULL AND hold_reason IN ('PHONE_INVALID','NAME_MISMATCH','BIRTH_DATE_MISMATCH')) OR (status='HELD' AND hold_reason IN ('PASS_REQUIRED','NAME_MISMATCH','BIRTH_DATE_MISMATCH','IDENTITY_INCOMPLETE','SOURCE_UNAVAILABLE'))))` | 등록 뒤 보류는 완료 통지와 함께 기록할 수 없음. 보류 사유·시각은 함께 관리 | D-ACC-74·84 |
| CHECK | `ck_migration_request_waiting` | `CHECK ( (status<>'WAITING' OR (check_id IS NOT NULL AND source_id IS NOT NULL AND first_result='WAITING' AND hold_reason IS NULL)) AND (status NOT IN ('HELD','WAITING') OR (account_id IS NULL AND final_result IS NULL)) AND (pass_receipt_id IS NULL OR (btrim(pass_receipt_id)<>'' AND final_result IS NOT DISTINCT FROM 'LINKED' AND (first_reason IS NOT DISTINCT FROM 'PASS_REQUIRED' OR (first_result='WAITING' AND previous_request_id IS NOT NULL AND first_login_completed_at IS NOT NULL)))))` | 계정 없는 대기와 증빙을 검증한 정정 연결을 구분 | D-ACC-85·86 |
| UNIQUE INDEX | `uq_migration_waiting_source` | `(tenant_id,source_id) WHERE status='WAITING' OR (status='HELD' AND hold_reason IS NOT NULL)` | 원천별 가입 대기·미연결 보류 한 건 | D-ACC-85 |
| UNIQUE INDEX | `uq_migration_pass_receipt` | `(pass_receipt_id) WHERE pass_receipt_id IS NOT NULL` | 고객센터 확인 참조 재사용 방지 | D-ACC-86 |
| CHECK | `ck_migration_request_close_reason` | `CHECK (close_reason IN ('REFUSED', 'REVOKED', 'LEGACY_LEFT', 'POST_OPEN_REVOKED', 'RETENTION_EXPIRED', 'TENANT_ENDED') AND (close_reason IS NULL OR status='CLOSED'))` | 종료 요청 사유 5종(자체 만료 포함)과 운영 종료 표시 | D-ACC-70·73·79 |
| CHECK | `ck_migration_request_close_type` | `CHECK (close_type IS NULL OR (status='CLOSED' AND close_reason IS NOT NULL AND close_reason<>'TENANT_ENDED' AND close_type IN ('LINK_CLOSED', 'ACCOUNT_PURGED', 'REQUEST_CLOSED')))` | 새 종료의 유형 필수 여부와 최초 값 불변은 트리거로 검사 | D-ACC-81 |
| CHECK | `ck_migration_request_first_login` | `CHECK ((first_login_event_id IS NULL OR final_result IS NOT NULL) AND (first_login_completed_at IS NULL OR first_login_event_id IS NOT NULL))` | 등록 결과가 있어야 통지 번호를, 통지 번호가 있어야 완료 시각을 기록 | D-ACC-66·78 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| first_result | WAITING | 회원 번호 없는 가입 대기 | D-ACC-85 |
| first_result | LINKED | 기존연결 | F 24·29 · 저장 코드 제안 |
| first_result | CREATED | 종전 계정 생성 | F 24·29 · 저장 코드 제안 |
| first_result | HELD | 보류 | F 24·29 · 저장 코드 제안 |
| first_result | REJECTED | 거절 | F 24·29 · 저장 코드 제안 |
| first_result | UNKNOWN | 인계미확정 | F 24·29 · 저장 코드 제안 |
| status | WAITING | 회원 번호 없는 가입 대기 | D-ACC-85 |
| status | HELD | 보류 | F 08·09·23·24·26·29·30 · 저장 코드 제안 |
| status | REGISTERED | 등록 | F 08·09·23·24·26·29·30 · 저장 코드 제안 |
| status | CLOSED | 종료 | F 08·09·23·24·26·29·30 · 저장 코드 제안 |
| status | RECEIVED | 인수대조중 | F 08·09·23·24·26·29·30 · 저장 코드 제안 |
| final_result | LINKED | 기존연결 | F 24·29 · 저장 코드 제안 |
| final_result | CREATED | 종전 계정 생성 | F 24·29 · 저장 코드 제안 |
| unresolved_reason | NO_RESPONSE | 응답 유실 | F 29 · D 49 |
| unresolved_reason | HELD | 보류 중 종료 | F 29 · D 49 |
| unresolved_reason | REF_MISMATCH | 참조 불일치 | F 29 · D 49 |
| stored_result | WAITING | 회원 번호 없는 가입 대기 | D-ACC-85 |
| stored_result | CREATED | 종전 계정 생성 | F 29 · D 49 |
| stored_result | LINKED | 기존 연결 | F 29 · D 49 |
| stored_result | HELD | 보류 | F 29 · D 49 |
| stored_result | REJECTED | 거절 | F 29 · D 49 |
| stored_result | CLOSED | 종료 | F 29 · D 49 |
| stored_result | NONE | 등록 기록 없음 | F 29 · D 49 |
| hold_reason | PASS_REQUIRED | 전화번호 단독, 고객센터 확인 대기 | D-ACC-86 |
| hold_reason | IDENTITY_INCOMPLETE | 회원 대조 항목 부족 | D-ACC-82 |
| hold_reason | SOURCE_UNAVAILABLE | 대조 근거 확인 불가 | D-ACC-77 |
| hold_reason | PHONE_INVALID | 과거 번호 분리로 원본 정정 대기 | F 29 E9 · D-ACC-63 |
| hold_reason | NAME_MISMATCH | 첫 로그인 확정 때 해당 원천의 이름 불일치 | D-ACC-84 |
| hold_reason | BIRTH_DATE_MISMATCH | 첫 로그인 확정 때 해당 원천의 생년월일 불일치 | D-ACC-84 |
| close_reason | REFUSED | 이전 거부 | F 29 A1 · D-ACC-70 |
| close_reason | REVOKED | 기존 서비스 종료 전 철회 | F 29 A1 · D-ACC-70 |
| close_reason | LEGACY_LEFT | 기존 서비스 탈퇴 | F 29 A1 · D-ACC-70 |
| close_reason | POST_OPEN_REVOKED | 모두타 개시 뒤 첫 로그인 전 이전 철회 | F 29 A1 · D-ACC-70·79 |
| close_reason | RETENTION_EXPIRED | 보관 기한 지남. 자체 만료와 요청 종료에 같은 값 사용 | F 24·29 A1 · D-ACC-67·81 |
| close_reason | TENANT_ENDED | 지자체 운영 종료로 첫 로그인 전 계정의 건을 닫음 | F 23 P1 · D-ACC-73 |
| close_type | LINK_CLOSED | 계정을 유지하고 해당 연결만 종료 | F 29 A1 · D-ACC-81 |
| close_type | ACCOUNT_PURGED | 마지막 열린 건 종료와 함께 첫 로그인 전 계정 파기 | F 29 A1 · D-ACC-81 |
| close_type | REQUEST_CLOSED | 계정 없이 해당 요청만 종료 | F 29 A1 · D-ACC-81 |

`withdrawal_region_refs` 뷰는 `withdrawal_id`·`tenant_id`별 `account_request_ids` 배열을 만든다. 종료된 원천의 `migration_receipt`에만 있는 중복 요청도 원래 지자체와 원천을 함께 대조해 한 번씩 포함한다. 미연결 보류·가입 대기 원천은 탈퇴 확정 시 해당 검사 판과 회원의 본인 대조가 일치할 때만 닫는다. 기간 수신 전에도 회원 번호를 연결하지 않고 `withdrawal_id`를 남긴다(D-ACC-95). 파기 전에 지자체마다 지역 통지 한 건을 저장하고 공통 통지에는 목록을 넣지 않는다(D-ACC-51).

**등록과 재확인**(F-ACC-29 이관 회원 일괄 등록) · 보관 기간 미수신 또는 정상 회원이 없으면 `WAITING`, 전화번호만 있으면 `HELD / PASS_REQUIRED`로 남긴다. `account_id`와 `final_result`는 모두 NULL이다. 같은 번호의 등록과 가입은 같은 트랜잭션 잠금으로 직렬화한다. 지자체별 명단 등록과 F-ACC-01 시민 전화번호 회원가입 확정 시 같은 기준으로 대조한다. 가입 시 종료·만료·보류 건을 제외한다. 연결되면 원천과 요청 모두에 회원 번호를 저장하고 `REGISTERED / LINKED`로 확정한다. 최초 결과는 보존한다. 기관명이나 지자체에 따라 대조 항목을 바꾸지 않는다.

**고객센터 확인** · 고객센터 PASS 확인과 과거 원천의 권리 확인이 모두 끝난 증빙만 해당 요청에 한 번 쓴다. `pass_receipt_id`에 확인 참조만 저장한다. 기간 미수신·실패·취소·재사용·회원 불일치·기한 만료 시 연결하지 않는다. 직접 연결된 건에는 EV-ACC-11을, 가입 대기·PASS 보류 후 연결에는 EV-ACC-11과 해당 지역 EV-ACC-12를 같은 거래에 남긴다.

**가입 대기 뒤 불일치 정정** · 최초 대기의 결과·시각을 유지하고, 원천 권리자 증빙과 현재 본인 대조를 통과하면 새 판의 요청을 기존 접수 번호와 연결한다. 같은 거래에서 새 요청의 대기·연결을 처리하고 실제 완료 시각·통지 번호·일회성 증빙 번호를 남긴다. 원 요청에 남은 현재 보류 사유와 시각만 해제한다. 원 요청과 새 요청의 재확인은 같은 연결을 반환한다.

**종전 계정 호환** · 아래 첫 로그인과 넘겨받기 제약은 전환 전에 회원 번호가 부여된 계정에만 적용한다.

**최초 완료 시각과 재확인**(D-ACC-78) · F-ACC-30 이관 회원 첫 로그인은 계정을 정상으로 바꾼 뒤, F-ACC-32 시민 전화번호 변경 A3은 소유자를 옮긴 뒤 같은 트랜잭션에서 해당 등록 건만 완료 처리한다. `guard_migration_login()`은 열린 등록 건의 소유자가 정상이고 보류가 없을 때만 최초 완료 기록을 받는다. 새 통지에는 번호와 시각이 모두 필요하다. F-ACC-29 이관 회원 일괄 등록 P5에서 기간 수신 뒤 처음 연결한 `WAITING` 건은 해당 거래의 실제 연결 확정 시각으로 만료를 판정하고 그 시각을 저장한다. 가입 시각과 완료 시각이 같아도 대기 건은 같은 검사를 거친다. 완료 시각은 이번 거래 안에서 가입·최초 접수·원천의 기간 반영 이후에 정한다. 가입 당시 원천 확인 장애로 `HELD / SOURCE_UNAVAILABLE`가 됐다가 복구한 건은 당시 보류 시각과 일치하는 가입 확정 시각을 유지한다. 이전 버전에서 통지 번호만 남은 건은 완료 시각을 추정하지 않는다. 기록한 두 값은 재전송·재확인으로 바꾸지 않는다. 종료 후 파기할 때는 함께 비울 수 있다. API-ACC-62 이관 회원 등록 재확인은 해당 원천의 최초 요청(`original_request_id`가 없으면 자기 자신)에서 완료 시각을 읽는다. 가입 대기 뒤 불일치를 정정한 경우에는 직전 대기 번호를 참조해 최초 연결을 확정한 새 요청에서 읽는다. 아웃박스 보존 기간이나 동의 승인 시각에 의존하지 않는다.

**종전 첫 로그인 뒤 최초 기간**(F-ACC-29 이관 회원 일괄 등록 P5) · `late_retention_decision`으로 서비스와 DB가 신청 완료·원천 소유·등록 판·기간 판·미완료를 함께 확인한다. 직접 연결과 넘겨받기는 제외한다. 중복 접수 번호는 같은 지자체·기관·이관·원천·검사 판·자료 참조를 검증한 뒤 원 등록 번호로 대조한다. 자료 참조 오류는 제외한다. 계정·원천·요청 잠금 뒤 실제 재대조 시각을 `retention_rechecked_at`에 한 번 기록한다. 만료 정각부터는 만료 종료, 개시 전 또는 기한 내 일치는 해당 건 완료와 EV-ACC-12, 불일치는 보류만 기록한다. `trg_late_retention`은 같은 시각의 처리 결과 없이 기간만 저장하는 거래를 거절한다. 근거 부족·키 장애는 변경 없이 같은 판으로 재시도한다.

**최초 판 대조**(D-ACC-91) · [API-ACC-96 최초 판 근거](Account_API명세서.md#acc-retention-evidence)를 확인한 경우에만 지연 재대조와 갱신 트리거에 검증 결과를 전달한다. 거래 안에서 지자체·원천·원 등록 요청·등록 판·현재와 직전 번호·버전·연수가 일치해야 한다. 빈 명단은 확정본 검사와 등록 검사가 같아야 하고, 등록 뒤 마감 정정은 같은 기관·원천의 직전 판 검사 완료를 다시 확인한다. 근거 원문은 저장하지 않는다. 검증 결과는 해당 회원 처리 직후 지우며 롤백해도 남지 않는다.

**지연 재대조의 키 교체**(D-ACC-77) · 버전이 달라 `RECHECK_KEYS`이면 현재 프로필 암호문에서 필요한 입력을 읽어 현재 대조값과 검증한다. 전화번호는 같은 번호임을 검증한 검사 행에서만 검색값을 맞추고 이름·생년월일은 프로필 대조값을 기관 버전으로 계산한다. 같은 거래에서 `migration_identity_result`와 완료·보류 제약이 같은 버전으로 검사한 뒤 기존 값과 버전을 복원한다. 전국 전화번호 검색 버전과 다른 지역의 자료는 바꾸지 않는다.

**건별 완료 기한**(D-ACC-80) · F-ACC-30 이관 회원 첫 로그인은 계정 잠금 뒤 `clock_timestamp()`를 한 번 읽어 정상 전환과 함께 `account.joined_at`에 저장한다. `guard_first_login_exit()`은 이 값이 없으면 거절하고, 이 시각까지 개시된 지역에 기한 내 등록 건이 하나 이상 있는지 확인한다. `guard_migration_login()`은 정상 전환 시 `first_login_completed_at`이 해당 가입 시각과 다르면 거절한다. 두 판정 모두 저장 시각을 다시 읽지 않는다. 정상 전환과 넘겨받기 모두 등록 건의 지자체·원천 번호로 `migration_source.retention_years`를 찾아 개시 시각에 더한다. 확정 시각이 만료 시각과 같거나 늦은 미완료 건은 소유자 이전과 완료 처리 전에 만료로 닫는다. `guard_migration_login()`은 운영이 종료된 지역이나 기한에 도달한 건의 새 완료 기록을 거절한다. 개시 전도 기간을 수신한 건만 허용한다. 계정 활성화에는 개시된 지역의 유효한 등록이 별도로 필요하다. 실제 완료 처리에 성공한 요청 번호만 해당 지역 아웃박스에 담는다.

**최초 종료 결과**(D-ACC-81) · 자체 만료와 API-ACC-93으로 함께 닫는 최초·중복 요청마다 `migration_request`와 해당 `migration_receipt`에 `close_reason`·`close_type`·`closed_at`을 저장한다. `guard_migration_login()`은 새 종료에서 유형 누락을 막고 종료 뒤 두 값의 변경을 막는다. 계정 파기 시 회원 번호와 대조값을 비워도 재요청에는 이 두 값을 그대로 돌려준다. 기존에 유형 없이 종료한 건은 현재 계정 상태로 추정하지 않는다.

**만료 종료** · `guard_migration_login()`은 `RETENTION_EXPIRED`에 대해 실제 개시, 현재 원천의 기간과 기한 도달, 미연결 상태를 검사한다. 기한 전 완료·정상 계정 직접 연결은 거절한다. 계정 없는 대기·보류는 `REQUEST_CLOSED`, 종전 첫 로그인 전 계정은 다른 열린 건이 남으면 `LINK_CLOSED`, 마지막이면 `ACCOUNT_PURGED`다. 원천 인적정보를 지우고 재반영을 막는다. API-ACC-62는 `CLOSED / MIGRATION_CLOSED`로, 같은 사유의 API-ACC-93 재요청은 최초 종료 유형·시각으로 답한다.

**미완료 이관 원천 종료 시 대조값 파기** · `purge_unlinked_migration()`은 같은 지자체·원천의 요청과 접수 증빙이 모두 종료된 뒤, 계정이 없거나 아직 첫 로그인 전인 건을 같은 거래에서 정리한다. 정상 전환한 계정은 `retention_rechecked_at`이 있는 미완료 원천이 `RETENTION_EXPIRED`로 닫힐 때만 이 정리를 허용한다. 최초 기간 수신 시점에 이미 만료된 건과 `late_retention_held`가 확인한 재대조 불일치 보류 건을 포함한다. 정정으로 풀린 보류와 완료 건은 제외한다. 종료 요청의 `check_id`·`input_hash`를 먼저 비워 외래 키 참조를 해제하고 `migration_match`의 모든 판과 원천의 기존 회원번호 암호문을 제거한다. 원천별 재반영 방지 참조, `migration_receipt`의 요청 번호·회원 자료 참조 해시와 최초 종료 결과는 유지한다. 다른 원천의 대조값은 지우지 않는다.

**최초 접수 시각** · F-ACC-29 이관 회원 일괄 등록으로 같은 원천을 처음 `WAITING`으로 접수한 원요청의 `created_at`을 사용한다. 중복 요청·재확인 시각과 운영 종료 후 인수 확인 시각(`received_at`)은 쓰지 않는다. 가입 대기 이력이 없거나 근거를 확인할 수 없으면 null이다.

**개시 뒤 철회와 첫 로그인**(D-ACC-70·79) · 계정 → 원천 → 요청 순으로 잠근 뒤 같은 원천의 최초·중복 건을 함께 처리한다. `guard_migration_login()`은 `tenant_followup.service_opened_at`이 있고 운영 종료 전인 지역에서 미연결 대기·보류와 종전 첫 로그인 전 등록 건만 `POST_OPEN_REVOKED`로 닫도록 한다. 정상 전환 또는 넘겨받기가 먼저 커밋됐으면 API-ACC-93 이관 회원 종료 요청을 거절한다. 기존 서비스 종료 전 철회(`REVOKED`)에는 이 제한을 적용하지 않는다. 철회가 먼저 커밋됐으면 그 건은 통지에서 빼고, `guard_first_login_exit()`은 개시된 지역의 유효한 등록 건이 남지 않은 정상 전환을 막는다. 미개시 지역 등 다른 열린 건이 있으면 계정은 남긴다.

<a id="acc-first-login-key-versions"></a>

**첫 로그인 때 대조 키 선택**(D-ACC-77·84) · 인증 단계에서는 이관 건을 변경하지 않는다. 확정 거래에서 계정·원천·요청을 잠그고 만료 건을 닫은 뒤 다음 순서로 처리한다.

1. 보류를 기록하기 전에 `first_login_key_versions()`에 회원 번호와 이름·생년월일의 최신 키 버전을 넘긴다. `registration_match()`로 개시 전과 이번에 보류할 건까지 확인한다. 기간 미수신·종료·기존 보류 건과 운영 종료 지역은 버전 선택에서 뺀다. 각 항목을 제공한 기관의 버전이 하나면 그 버전을, 제공한 기관이 없으면 최신 버전을 쓴다. 같은 항목의 버전이 섞이거나 검증할 수 없으면 R-ACC-16 E1에 따라 중단한다.
2. Account가 확인값에 묶인 회원 입력으로 두 HMAC을 계산해 `citizen_profile`에 각각의 버전과 함께 기록한다. 전화번호 검색 키는 현행 버전을 유지하고 암호문은 최신 키로 쓴다. 예를 들어 서울 이름이 v2로 일치하고 대전 생년월일이 v1로 불일치하면, 이름은 v2, 생년월일은 v1로 보류·정상 전환·완료 검사를 모두 마친다.
3. `guard_migration_login()`이 일치 건의 완료 기록까지 확인한 뒤 같은 거래에서 회원 입력으로 프로필의 이전 버전 대조값만 최신 버전으로 바꾼다. 대전의 `migration_match`에는 불일치한 v1 대조값을 그대로 둔다. 어느 단계든 실패하면 모두 롤백한다.

**첫 로그인 때 일부만 일치하는 경우**(D-ACC-84) · 각 유효 건을 다시 비교해 불일치한 원천의 최초·참조 요청에만 `hold_reason`과 `held_at`을 기록한다. `guard_first_login_exit()`은 개시한 지역에 유효한 일치 건이 있어야 정상 전환을 허용한다. 기간 미수신 건은 본인 대조·완료·부분 보류에서 빼고 해당 건의 첫 로그인 대기를 유지한다. 운영이 종료된 지역은 명단 검증이 아직 끝나지 않았어도 전환 판정에서 뺀다. 미분류 불일치·버전 오류·기존 `PHONE_INVALID` 보류는 전환을 막는다. 하나도 일치하지 않으면 프로필과 이관 건을 바꾸지 않는다. 열린 이관 건이 남아 있으면 첫 로그인 전 계정을 삭제할 수 없다.

**미등록 불일치 정정** · F-ACC-29 이관 회원 일괄 등록 E8에서 새 판의 요청은 동일한 `tenant_id`·`migration_id`·`source_id`의 직전 보류 요청을 `previous_request_id`로 참조한다. 이름·생년월일 불일치로 미등록된 건만 대상이다. 직전 요청의 `hold_reason`·`held_at`을 비우고 새 원천 자료와 판정 결과를 한 거래에서 저장한다. 직전 요청의 최초 결과와 최초 사유는 보존한다.

**종전 첫 로그인 통지와 정정** · 일치한 요청만 EV-ACC-12 이관 회원 첫 로그인 완료에 담고, 불일치한 요청은 EV-ACC-13 이관 건 보류 변경으로 알린다. 지자체·사유별 통지를 같은 거래의 아웃박스에 기록한다. 해당 건은 완료 통지·권리 전송·본인 조회·종료 안내에서 제외한다. API-ACC-62 이관 회원 등록 재확인은 `firstRequestId`를 함께 반환해 미등록 보류와 구분한다. 기관이 정정한 자료로 사전 검사를 다시 통과한 뒤 같은 원천과 회원에 대해 `previous_request_id`와 `original_request_id`를 갖는 새 요청을 먼저 등록한다. `registration_match()`가 정정 검사 결과를 사용하고 최초 입력과 결과는 유지한다. 같은 정정본의 새 요청 번호도 그 결과에 연결해 중복 해제하지 않는다. 현재 프로필과 일치해야 원천의 보류를 함께 해제한다. EV-ACC-13으로 해제를 알리고 정상 계정 연결처럼 처리한다. 첫 로그인 시각을 소급하지 않는다. 과거 번호 분리로 인한 `PHONE_INVALID`는 F-ACC-29 이관 회원 일괄 등록 E9의 번호 정정 절차를 유지한다.

**이관 건 넘겨받기**(F-ACC-32 시민 전화번호 변경 A3, D-ACC-72) · 확정한 건의 회원 번호와 원천의 소유 회원은 바꿀 수 없지만 `guard_migration()`이 한 경우만 연다. 옛 소유자가 첫 로그인 전(`FIRST_LOGIN`) 계정이고, 새 소유자가 정상(`ACTIVE`) 시민이며, 새 소유자의 프로필이 유효한 모든 원천의 전화번호와 제공된 항목에 일치해야 한다. 한 건이라도 다르면 번호 변경·복구 전체를 거절한다. F-ACC-32 시민 전화번호 변경에서는 보관 기간 미수신 등 이전·종료가 불가능한 열린 건이 남으면 기존 소유자와 번호를 유지하고 전체를 거절한다(D-ACC-93). 보류(`hold_reason`)가 걸린 건과 종료한 원천은 옮기지 못한다. 순서는 한 트랜잭션에서 ① 첫 로그인 전 계정의 번호를 비우고 ② 넘겨받는 계정에 새 번호와 이름·생년월일 대조값을 저장한 뒤 ③ 만료된 건을 먼저 닫고 남은 원천의 `migration_source.account_id`를 옮기고 ④ 남은 `REGISTERED` 건의 `account_id`와 `first_login_event_id`·`first_login_completed_at`을 한 문장으로 갱신하며(처음 건과 그것을 가리키는 건이 함께 바뀌어야 `fk_migration_request_original`을 지킴) ⑤ 이전 계정에 남은 종료 원천별로 `CLOSED` 요청의 `account_id`·`check_id`·`input_hash`를 먼저 비워 외래 키 참조를 해제하고 원천의 `account_id`·`legacy_member_cipher`를 비운 뒤 해당 지자체·원천의 모든 `migration_match` 행을 지우고 ⑥ 첫 로그인 전 계정의 `first_login_application`·`signup_proof`·`citizen_profile`·`account` 행을 지운다. 계정 요청은 원천이 이미 새 소유자로 옮겨졌을 때만 따라 옮길 수 있다. 옮긴 건의 대조값은 유지한다. 종료 건도 `first_result`·`final_result`, 원천 참조, 종료 사유·시각과 최초 인수 증빙은 유지한다. 닫는 계정을 나타내는 상태 값은 두지 않는다(첫 로그인 전 계정의 파기와 같게 행을 지움). 소유자가 바뀌는 건은 정상 회원의 기존 가입 시각을 유지하고 넘겨받기 확정 시각으로 판정한다. F-ACC-33 시민 계정 복구도 같다. EV-ACC-12는 실제로 옮긴 건이 있는 지자체에만 ④의 번호와 시각으로 한 건씩 남긴다. 닫은 회원 번호는 이벤트의 `previousUserId`와 감사 기록에만 남긴다.

**운영 종료 때의 종료**(F-ACC-23 P1 5단계, D-ACC-73) · 지자체 운영 종료 뒤 그 범위의 안내 명단 검증(`accept_guidance()`의 `VERIFIED`)을 마치면 미연결 대기·보류와 종전 첫 로그인 전(`FIRST_LOGIN`) 계정의 열린 건을 `CLOSED`·`close_reason = 'TENANT_ENDED'`로 닫는다. `guard_migration()`은 등록된 건의 종료 시 해당 지자체·이관의 기관별 검증과 실제 종료 확정 번호를 대조한다. 계정을 잠근 상태에서 같은 지역의 다른 기관·이관까지 포함해 열린 건이 전혀 없는 첫 로그인 전 계정만 보관 만료 파기와 같은 방식으로 종료 건의 검사 번호·대조값·회원 번호를 비우고 계정을 지운다. `accept_guidance()`는 이 표시로 닫힌 건을 계정을 지운 뒤에도 연결이 확인된 번호로 세어, 이후 명단 버전의 검증이 막히지 않는다. 보관 만료나 탈퇴 확정으로 닫힌 건은 세지 않는다. `visible_migration_notice`는 등록 뒤 보류된 건을 숨긴다. 종료 확정 뒤 다른 지역에서 첫 로그인해 완료 통지가 없는 건은 본인 대조가 확인될 때만 안내한다.

### 3.17 migration_guidance

연결된 미완료 이관의 최소 안내 제안<br>
F-ACC-08 · F-ACC-23 · F-ACC-24 · F-ACC-29<br>
D-ACC-44 · D-ACC-49

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `request_id` PK·FK | varchar(40) | N | 없음 | 연결된 계정 요청 | 08·23·24·29 |
| `tenant_id` FK | varchar(3) | N | 없음 | 원래 지역 | 08·23·24·29 |
| `legacy_org_id` | varchar(40) | N | 없음 | 기존 기관 | 08·23·24·29 |
| `org_name` | text | N | 없음 | 기관명 | 08·23·24·29 |
| `service_name` | text | N | 없음 | 종료 서비스 | 08·23·24·29 |
| `ended_at` | timestamptz | N | 없음 | 종료 시각 | 08·23·24·29 |
| `reason` | text | N | 없음 | 시민 공개 사유 | 08·23·24·29 |
| `contact` | text | N | 없음 | 공식 문의처 | 08·23·24·29 |
| `expires_at` | timestamptz | N | 없음 | 안내 승인 기한 | 08·23·24·29 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |
| `notice_no` | bigint | Y | 없음 | 개인 안내 승인 순번. 종전 미승인 행은 NULL | 08·23 |
| `notice_list_version` | bigint | Y | 없음 | 승인 대상 명단 버전 | 08·23 |
| `notice_end_no` | bigint | Y | 없음 | 승인한 실제 종료 적용 번호 | 08·23 |
| `org_approval_ref` | varchar(40) | Y | 없음 | 기관 승인권자의 승인 근거 번호 | 08·23 |
| `privacy_check_ref` | varchar(40) | Y | 없음 | 개인정보 담당의 대상·기한 확인 근거 번호 | 08·23 |
| `starts_at` | timestamptz | Y | 없음 | 개인 안내 승인 시작 시각 | 08·23 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_migration_guidance` | `PRIMARY KEY (request_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CK | `ck_migration_guidance_notice` | 승인 근거 6개는 전부 비우거나 함께 기록. 양수 순번·버전·적용 번호, 서로 다른 두 근거 번호와 시작 시각 < 종료 시각 | 종전 안내의 승인 추정 금지 | F-ACC-08·23 |
| CHECK | `ck_migration_guidance_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| FK | `fk_migration_guidance_migration_request` | `FOREIGN KEY (tenant_id,request_id) REFERENCES migration_request (tenant_id,request_id) ON DELETE RESTRICT` | 종료안내 · 삭제 제한 | D 44 · 관계 제안 |
| INDEX | `ix_migration_guidance_expiry` | `(expires_at)` | 기한 경과 안내 정리 | D 44 · 색인 제안 |

**개인 안내의 내부 판정** · 운영 중인 API-ACC-21은 빈 목록을 반환한다. 3.30의 `visible_migration_notice`는 명단에서 후보를 찾는 용도다. 시민에게 제공할 수 있는 항목은 별도 `approved_migration_notice`에서 로그인한 회원 번호로 조회한다. 종전 안내 행의 승인 근거는 모두 NULL로 유지한다.

- 명단과 같은 `migration_scope` 행을 잠그고 실제 종료 적용 번호·기관·이관 번호와 검증된 최신 버전을 확인한다. 승인 범위에 없는 번호는 빼고, 승인본의 제출 번호 중 하나라도 대응하지 않으면 전체를 보류한다. 원 등록 하나에 제출 번호가 여러 개여도 안내는 한 건이다.
- 기관 승인과 개인정보 확인을 함께 반영한 순번이 최신 대조를 통과해야 한다. 승인 시작부터 승인 종료·회원별 보관 만료·최신 확인 기한 중 가장 이른 시각 전까지 유효하다. 개시 시각·보관 연수가 없으면 숨긴다. 등록 원천과 현재 회원이 같고 보류·탈퇴가 없어야 하며 완료 통지가 없으면 현재 프로필과 해당 검사 판을 대조한다.
- 철회나 순번 충돌·누락 시 해당 범위의 안내 행을 지우고 명단 증빙은 유지한다. 같은 변경의 재전송으로 확인 기한을 늘리지 않는다. 확인 기한 경과는 정리 작업을 기다리지 않고 조회 조건에서 제외한다.

### 3.18 cleanup_run

정리·복구 회차 제안<br>
F-ACC-24 · F-ACC-25 · F-ACC-26<br>
D-ACC-20 · D-ACC-29 · D-ACC-38

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `run_id` PK | varchar(40) | N | 없음 | 복구할 회차 | 24·25·26 |
| `scope_code` | varchar(32) | N | 없음 | 정리 대상 | 24·25·26 |
| `cutoff_at` | timestamptz | N | 없음 | 도래 기준 시각 | 24·25·26 |
| `remaining_count` | integer | N | 없음 | 미처리 건수 | 24·25·26 |
| `completed_at` | timestamptz | Y | 없음 | 잔존 0건 확인 | 24·25·26 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_cleanup_run` | `PRIMARY KEY (run_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_cleanup_run_scope_code` | `CHECK (scope_code IN ('SIGNUP', 'AUTH', 'MIGRATION', 'SESSION', 'STAFF'))` | 허용된 코드만 사용 | D 20 · 구현 제안 |
| CHECK | `ck_cleanup_run_remaining_count_range` | `CHECK (remaining_count >= 0)` | 음수 차단 | D 20 · 구현 제안 |
| CHECK | `ck_cleanup_run_done` | `CHECK (completed_at IS NULL OR remaining_count=0)` | 같은 행의 값·상태 일관성 | D 20 · 검사식 제안 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| scope_code | SIGNUP | 가입 | F 24·25·26 · 저장 코드 제안 |
| scope_code | AUTH | 인증 | F 24·25·26 · 저장 코드 제안 |
| scope_code | MIGRATION | 이관 | F 24·25·26 · 저장 코드 제안 |
| scope_code | SESSION | 세션 | F 24·25·26 · 저장 코드 제안 |
| scope_code | STAFF | 담당자 | F 24·25·26 · 저장 코드 제안 |

### 3.19 audit_receipt

EV-ACC-06 대조 근거 제안<br>
F-ACC-11 · F-ACC-13 · F-ACC-14 · F-ACC-16 · F-ACC-17 · F-ACC-18 · F-ACC-23 · F-ACC-26 · F-ACC-27 · F-ACC-30<br>
D-ACC-24 · D-ACC-47

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `event_id` PK | uuid | N | 없음 | 최초 봉투 | 11·13·14·16·17·18·23·26·27·30 |
| `tenant_id` | varchar(3) | Y | 없음 | 관할 | 11·13·14·16·17·18·23·26·27·30 |
| `action` | varchar(64) | N | 없음 | 감사 업무 구분 | 11·13·14·16·17·18·23·26·27·30 |
| `actor_id` | varchar(40) | Y | 없음 | 처리 계정 | 11·13·14·16·17·18·23·26·27·30 |
| `target_ref` | text | N | 없음 | 개인정보를 제외한 작업 키 | 11·13·14·16·17·18·23·26·27·30 |
| `confirmed_at` | timestamptz | Y | 없음 | 인프라 수집 확인 | 11·13·14·16·17·18·23·26·27·30 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_audit_receipt` | `PRIMARY KEY (event_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_audit_receipt_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_audit_receipt_action` | `CHECK (action ~ '^[A-Z][A-Z0-9_]*$')` | 대문자 업무 코드 | 공통 규격 1·7.1 |
| INDEX | `ix_audit_receipt_pending` | `(created_at) WHERE confirmed_at IS NULL` | 발신 측 누락 대조 | D 24 · 색인 제안 |

### 3.20 recovery_code

시민 계정별 일회용 복구 코드 · F-ACC-01·06·24·30·32·33·34

| 컬럼 | 형식 | NULL | 기본값 | 의미 | 관련 기능 |
|---|---|---|---|---|---|
| `code_id` PK | varchar(40) | N | 없음 | 발급 번호 | 01·06·24·30·32·33·34 |
| `account_id` FK | varchar(40) | N | 없음 | 시민 계정 | 01·06·24·30·32·33·34 |
| `code_hash` | varchar(64) | Y | 없음 | 128비트 이상 난수 코드의 전용 HMAC-SHA256 검증값 | 01·06·24·30·32·33·34 |
| `code_hash_version` | bigint | Y | 없음 | 복구 전용 HMAC 키 버전. 사용·교체 시 검증값과 함께 파기 | 01·06·24·30·32·33·34 |
| `used_at` | timestamptz | Y | 없음 | 사용 즉시 폐기 | 01·06·24·30·32·33·34 |
| `revoked_at` | timestamptz | Y | 없음 | 교체·탈퇴 폐기 | 01·06·24·30·32·33·34 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 01·06·24·30·32·33·34 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 01·06·24·30·32·33·34 |

| 구분 | 이름 | 정의 | 목적 | 근거 |
|---|---|---|---|---|
| CHECK | `ck_recovery_code_code_hash_version` | `CHECK ((code_hash IS NULL)=(code_hash_version IS NULL) AND code_hash ~ '^[0-9a-f]{64}$' AND code_hash_version BETWEEN 1 AND 9007199254740991)` | HMAC-SHA256 소문자 16진수와 키 버전 동시 관리 | D-ACC-75~77 |
| PK | `pk_recovery_code` | `PRIMARY KEY (code_id)` | 행 식별 | F-ACC-01·06·24·30·32·33·34 |
| FK | `fk_recovery_code_citizen_profile` | `FOREIGN KEY (account_id) REFERENCES citizen_profile (account_id) ON DELETE RESTRICT` | 시민 계정별 일회용 복구 코드 | F-ACC-01·06·24·30·32·33·34 |
| CHECK | `ck_recovery_code_state` | `CHECK (num_nonnulls(used_at,revoked_at)<=1 AND (code_hash IS NOT NULL)=(used_at IS NULL AND revoked_at IS NULL))` | 시민 계정별 일회용 복구 코드 | F-ACC-01·06·24·30·32·33·34 |
| UNIQUE INDEX | `uq_recovery_code_active` | `(account_id) WHERE code_hash IS NOT NULL` | 계정별 유효 코드 한 건 | F-ACC-01·06·24·30·32·33·34 |

trg_recovery_secret은 사용·교체 시 검증값만 폐기하도록 강제한다. 폐기 후 다시 살리지 않고 새 행을 발급한다.

### 3.21 driver_stop_submission

제출별 최초 입력과 중지 요청 연결<br>
F-ACC-17 · F-ACC-25<br>
D-ACC-16 · D-ACC-29 · D-ACC-37

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `actor_id` PK | varchar(40) | N | 없음 | 요청자 | 17·25 |
| `tenant_id` PK·FK | varchar(3) | N | 없음 | 관할 | 17·25 |
| `submission_id` PK | varchar(40) | N | 없음 | 화면 제출 식별값 | 17·25 |
| `driver_id` FK | varchar(40) | N | 없음 | 대상 기사 | 17·25 |
| `stop_id` FK | varchar(40) | N | 없음 | 대표 요청 | 17·25 |
| `input_hash` | varchar(64) | N | 없음 | 기사와 제출 사유의 대조값 | 17·25 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_driver_stop_submission` | `PRIMARY KEY (actor_id,tenant_id,submission_id)` | 행 식별 | 부록 B.1 · 식별 제안 |
| CHECK | `ck_driver_stop_submission_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 부록 B.1 · 구현 제안 |
| FK | `fk_driver_stop_submission_driver_stop_request` | `FOREIGN KEY (tenant_id,driver_id,stop_id) REFERENCES driver_stop_request (tenant_id,driver_id,stop_id) ON DELETE RESTRICT` | 제출통합 · 삭제 제한 | 부록 B.1 · 구현 제안 |
| INDEX | `ix_driver_stop_submission_stop` | `(stop_id)` | 경합 제출 확인 | D 29 · 부록 B.1 |

### 3.22 session_sync

계정 기록 순번별 Redis 반영 작업<br>
F-ACC-01 · F-ACC-02 · F-ACC-03 · F-ACC-04 · F-ACC-05 · F-ACC-06 · F-ACC-07 · F-ACC-09 · F-ACC-13 · F-ACC-16 · F-ACC-20 · F-ACC-23 · F-ACC-26 · F-ACC-28 · F-ACC-30<br>
D-ACC-01 · D-ACC-09 · D-ACC-34 · D-ACC-36

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `account_id` PK·FK | varchar(40) | N | 없음 | 변경 계정 | 01·02·03·04·05·06·07·09·13·16·20·23·26·28·30 |
| `record_no` PK | bigint | N | 없음 | Redis 비교 순번 | 01·02·03·04·05·06·07·09·13·16·20·23·26·28·30 |
| `session_id` | varchar(40) | N | 없음 | 대상 세션 번호 | 01·02·03·04·05·06·07·09·13·16·20·23·26·28·30 |
| `session_version` | bigint | N | 없음 | 대상 버전 | 01·02·03·04·05·06·07·09·13·16·20·23·26·28·30 |
| `operation` | varchar(32) | N | 없음 | 작업 종류 | 01·02·03·04·05·06·07·09·13·16·20·23·26·28·30 |
| `previous_session_id` | varchar(40) | Y | 없음 | 교체로 끝낸 이전 세션 | 01·02·03·04·05·06·07·09·13·16·20·23·26·28·30 |
| `previous_version` | bigint | Y | 없음 | 이전 버전 | 01·02·03·04·05·06·07·09·13·16·20·23·26·28·30 |
| `attempt_count` | integer | N | 0 | 시도 횟수 | 20·23 |
| `attempted_at` | timestamptz | Y | 없음 | 마지막 쓰기 | 20·23 |
| `next_attempt_at` | timestamptz | Y | 없음 | 다음 쓰기 | 20·23 |
| `applied_at` | timestamptz | Y | 없음 | 같은 확정 순번 또는 더 높은 값 확인 | 20·23 |
| `recheck_at` | timestamptz | Y | 없음 | 성공 뒤 재확인 예정 | 20·23 |
| `verified_at` | timestamptz | Y | 없음 | 재확인 완료 | 20·23 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_session_sync` | `PRIMARY KEY (account_id,record_no)` | 행 식별 | 부록 B.1 · 식별 제안 |
| CHECK | `ck_session_sync_record_no_range` | `CHECK (record_no BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 부록 B.1 · 구현 제안 |
| CHECK | `ck_session_sync_session_version_range` | `CHECK (session_version BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 부록 B.1 · 구현 제안 |
| CHECK | `ck_session_sync_operation` | `CHECK (operation IN ('UPSERT', 'END', 'RESTRICT', 'RESTORE'))` | 허용된 코드만 사용 | 부록 B.1 · 구현 제안 |
| CHECK | `ck_session_sync_previous_version_range` | `CHECK (previous_version BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 부록 B.1 · 구현 제안 |
| CHECK | `ck_session_sync_attempt_count_range` | `CHECK (attempt_count >= 0)` | 음수 차단 | 부록 B.1 · 구현 제안 |
| FK | `fk_session_sync_account` | `FOREIGN KEY (account_id) REFERENCES account (account_id) ON DELETE RESTRICT` | 세션기록 · 삭제 제한 | 부록 B.1 · 구현 제안 |
| CHECK | `ck_session_sync_old` | `CHECK ((previous_session_id IS NULL)=(previous_version IS NULL))` | 같은 행의 값·상태 일관성 | 부록 B.1 · 구현 제안 |
| CHECK | `ck_session_sync_retry` | `CHECK ((applied_at IS NULL AND next_attempt_at IS NOT NULL AND verified_at IS NULL AND recheck_at IS NULL) OR (applied_at IS NOT NULL AND next_attempt_at IS NULL AND recheck_at IS NOT NULL AND recheck_at>=applied_at AND (verified_at IS NULL OR verified_at>=recheck_at)))` | 같은 행의 값·상태 일관성 | 부록 B.1 · 구현 제안 |
| INDEX | `ix_session_sync_retry` | `(next_attempt_at) WHERE applied_at IS NULL` | 미반영 재시도 | D 36 · 부록 B.1 |
| INDEX | `ix_session_sync_verify` | `(recheck_at) WHERE verified_at IS NULL` | 성공 후 재확인 | D 36 · 부록 B.1 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| operation | UPSERT | 갱신 | F 01·02·03·04·05·06·07·09·13·16·20·23·26·28·30 · 저장 코드 제안 |
| operation | END | 종료 | F 01·02·03·04·05·06·07·09·13·16·20·23·26·28·30 · 저장 코드 제안 |
| operation | RESTRICT | 제한 | F 01·02·03·04·05·06·07·09·13·16·20·23·26·28·30 · 저장 코드 제안 |
| operation | RESTORE | 복구 | F 01·02·03·04·05·06·07·09·13·16·20·23·26·28·30 · 저장 코드 제안 |

### 3.23 used_refresh

사용한 리프레시 토큰의 세션 근거<br>
F-ACC-04 · F-ACC-05 · F-ACC-24<br>
D-ACC-01 · D-ACC-34 · D-ACC-36

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `token_hash` PK | varchar(64) | N | 없음 | 검증된 이전 토큰 해시 | 04·05·24 |
| `account_id` FK | varchar(40) | N | 없음 | 소유자 | 04·05·24 |
| `session_id` | varchar(40) | N | 없음 | 발행 세션 | 04·05·24 |
| `session_version` | bigint | N | 없음 | 발행 버전 | 04·05·24 |
| `used_at` | timestamptz | N | 없음 | 교체 시각 | 04·05·24 |
| `expires_at` | timestamptz | N | 없음 | 원래 검증 만료 | 04·05·24 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_used_refresh` | `PRIMARY KEY (token_hash)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_used_refresh_session_version_range` | `CHECK (session_version BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_used_refresh_expiry` | `CHECK (expires_at>used_at)` | 같은 행의 값·상태 일관성 | D 34 · 검사식 제안 |
| FK | `fk_used_refresh_account` | `FOREIGN KEY (account_id) REFERENCES account (account_id) ON DELETE RESTRICT` | 회전기록 · 삭제 제한 | D 34 · 관계 제안 |
| INDEX | `ix_used_refresh_expiry` | `(expires_at)` | 만료 정리 | D 34 · 색인 제안 |

### 3.24 withdrawal_attempt

탈퇴 잠금의 대상별 선점 시도<br>
F-ACC-09 · F-ACC-26<br>
D-ACC-17 · D-ACC-25 · D-ACC-32 · D-ACC-38

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `attempt_id` PK | varchar(40) | N | 없음 | 선점 ID | 09·26 |
| `withdrawal_id` FK | varchar(40) | N | 없음 | 탈퇴 요청 | 09·26 |
| `service` | varchar(32) | N | 없음 | 호출 대상 | 09·26 |
| `attempt_no` | integer | N | 없음 | 최초 0, 자동 확인 1~10, 수동 재확인은 10 + 건의 재확인 횟수 | 09·26 |
| `claimed_at` | timestamptz | N | 없음 | 선점 시각 | 09·26 |
| `deadline` | timestamptz | N | 없음 | 시도 기한 | 09·26 |
| `called_at` | timestamptz | Y | 없음 | 외부 호출 직전 기록 | 09·26 |
| `result` | varchar(32) | N | 없음 | 시도 판정 | 09·26 |
| `finished_at` | timestamptz | Y | 없음 | 마감 | 09·26 |
| `operator_id` | varchar(40) | Y | 없음 | 재확인을 실행한 account 운영 담당자. 실행 시점에 그 건을 배정받은 계정(D-ACC-53) | 26 |
| `assignment_ref` FK | varchar(40) | Y | 없음 | 수동 확인 건 번호(`manual_check`) | 26 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_withdrawal_attempt` | `PRIMARY KEY (attempt_id)` | 행 식별 | 부록 B.1 · 식별 제안 |
| CHECK | `ck_withdrawal_attempt_service` | `CHECK (service IN ('RENTAL', 'BILLING'))` | 허용된 코드만 사용 | 부록 B.1 · 구현 제안 |
| CHECK | `ck_withdrawal_attempt_attempt_no_range` | `CHECK (attempt_no >= 0)` | 음수 차단 | 부록 B.1 · 구현 제안 |
| CHECK | `ck_withdrawal_attempt_result` | `CHECK (result IN ('CLAIMED', 'APPROVED', 'REJECTED', 'UNKNOWN', 'EXPIRED'))` | 허용된 코드만 사용 | 부록 B.1 · 구현 제안 |
| FK | `fk_withdrawal_attempt_withdrawal_request` | `FOREIGN KEY (withdrawal_id) REFERENCES withdrawal_request (withdrawal_id) ON DELETE RESTRICT` | 잠금시도 · 삭제 제한 | 부록 B.1 · 구현 제안 |
| UNIQUE | `uq_withdrawal_attempt_sequence` | `UNIQUE (withdrawal_id,service,attempt_no)` | 대상별 시도 식별 | D 17·25·32 · 부록 B.1 |
| UNIQUE INDEX | `uq_withdrawal_attempt_claim` | `(withdrawal_id,service) WHERE result='CLAIMED'` | 동시 선점 방지 | D 25·32 · 부록 B.1 |
| CHECK | `ck_withdrawal_attempt_time` | `CHECK (deadline>claimed_at AND (called_at IS NULL OR (called_at>=claimed_at AND called_at<deadline)) AND (result='CLAIMED')=(finished_at IS NULL) AND (finished_at IS NULL OR finished_at>=coalesce(called_at,claimed_at)) AND (result NOT IN ('APPROVED','REJECTED') OR (called_at IS NOT NULL AND finished_at<deadline)))` | 같은 행의 값·상태 일관성 | 부록 B.1 · 구현 제안 |
| CHECK | `ck_withdrawal_attempt_manual` | `CHECK ((operator_id IS NULL)=(assignment_ref IS NULL) AND (attempt_no>10)=(operator_id IS NOT NULL))` | 같은 행의 값·상태 일관성 | D 17 · 구현 제안 |
| FK | `fk_withdrawal_attempt_manual_check` | `FOREIGN KEY (assignment_ref) REFERENCES manual_check (manual_check_id) ON DELETE RESTRICT` | 수동시도 · 삭제 제한 | D 53 |

수동 시도를 넣을 때 `guard_attempt()`가 `assignment_ref`의 건이 그 탈퇴 요청의 열린 탈퇴 미확정 건이고 `operator_id`가 그 건의 현재 담당자인지 확인한다. 시도를 마감하는 갱신에서는 다시 확인하지 않는다(실행 중 재배정돼도 원 요청의 결과는 반영).

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| service | RENTAL | 대여 | F 09·26 · 저장 코드 제안 |
| service | BILLING | 청구 | F 09·26 · 저장 코드 제안 |
| result | CLAIMED | 선점 | F 09·26 · 저장 코드 제안 |
| result | APPROVED | 허용 | F 09·26 · 저장 코드 제안 |
| result | REJECTED | 거절 | F 09·26 · 저장 코드 제안 |
| result | UNKNOWN | 미확정 | F 09·26 · 저장 코드 제안 |
| result | EXPIRED | 기한경과 | F 09·26 · 저장 코드 제안 |

### 3.25 migration_agency

이관 기관과 최장 보관 기한<br>
F-ACC-24 · F-ACC-29<br>
D-ACC-39 · D-ACC-42 · D-ACC-67

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `tenant_id` PK | varchar(3) | N | 없음 | 원래 지자체 | 24·29 |
| `legacy_org_id` PK | varchar(40) | N | 없음 | 기존 기관 | 24·29 |
| `retention_until` | timestamptz | Y | 없음 | 기관의 최장 기한. 회원별 연결·파기 기한은 `migration_source.retention_years`로 따로 계산한다. 그 지자체의 서비스 개시 시각(`tenant_followup.service_opened_at`) + 3년. 개시 전에는 NULL. 최초 개시 반영 때 `trg_migration_retention`이 미설정 기한을 채우고 한 번 정한 값은 바꾸지 않음(`protect_input()`) | 23·24·29 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_migration_agency` | `PRIMARY KEY (tenant_id,legacy_org_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_migration_agency_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| INDEX | `ix_migration_agency_retention` | `(retention_until)` | 기관 최장 기한 검토 | D 42 · 색인 제안 |

### 3.26 first_login_application

증표 수명과 분리한 첫 로그인 동의<br>
F-ACC-24 · F-ACC-30<br>
D-ACC-20 · D-ACC-40

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `signup_request_id` PK | varchar(40) | N | 없음 | Policy에 전달한 요청 번호 | 24·30 |
| `account_id` FK | varchar(40) | N | 없음 | 이관 회원 | 24·30 |
| `flow_id` | varchar(40) | N | 없음 | 가입 절차 | 30 |
| `presentation_id` | varchar(40) | N | 없음 | 정책 제시 목록 | 30 |
| `input_hash` | varchar(64) | N | 없음 | 동의 입력 대조 | 30 |
| `selection` | jsonb | N | 없음 | 필수·선택 동의 | 30 |
| `status` | varchar(32) | N | 없음 | 결과 | 24·30 |
| `approved_at` | timestamptz | Y | 없음 | 동의 성공 확인 | 24·30 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_first_login_application` | `PRIMARY KEY (signup_request_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_first_login_application_status` | `CHECK (status IN ('IN_PROGRESS', 'APPROVED', 'COMPLETED', 'REJECTED'))` | 허용된 코드만 사용 | D 40 · 구현 제안 |
| FK | `fk_first_login_application_account` | `FOREIGN KEY (account_id) REFERENCES account (account_id) ON DELETE RESTRICT` | 첫로그인 · 삭제 제한 | D 40 · 관계 제안 |
| UNIQUE INDEX | `uq_first_login_application_active` | `(account_id) WHERE status IN ('IN_PROGRESS','APPROVED')` | 회원별 미종료 동의 한 건 | D 40 · 색인 제안 |
| CHECK | `ck_first_login_application_approval` | `CHECK ((status IN ('APPROVED','COMPLETED'))=(approved_at IS NOT NULL))` | 같은 행의 값·상태 일관성 | D 40 · 검사식 제안 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| status | IN_PROGRESS | 진행 | F 24·30 · 저장 코드 제안 |
| status | APPROVED | 승인 | F 24·30 · 저장 코드 제안 |
| status | COMPLETED | 전환 | F 24·30 · 저장 코드 제안 |
| status | REJECTED | 거절 | F 24·30 · 저장 코드 제안 |

### 3.27 (삭제)

원천 요청별 소유 확인 테이블은 12/21에 없앴다(D-ACC-65). 절 번호는 다시 쓰지 않는다. 본인 대조는 `citizen_profile`과 `migration_match`의 `phone_key` 및 기관에 있는 항목별 `identity_key`·`birth_date_key`로 한다.

### 3.28 manual_check

자동 처리로 결론을 내지 못한 요청의 수동 확인 한 건. 종류는 탈퇴 미확정(F-ACC-26 E1), 탈퇴 확정 통지 충돌(F-ACC-26 A1), 기사 중지 미확정(F-ACC-25 E1) 세 가지다<br>
F-ACC-13 · F-ACC-25 · F-ACC-26 · F-ACC-31<br>
D-ACC-47 · D-ACC-50 · D-ACC-52 · D-ACC-53 · D-ACC-54

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `manual_check_id` PK | varchar(40) | N | 없음 | 수동 확인 건 번호 | 25·26·31 |
| `kind` | varchar(32) | N | 없음 | 건 종류 | 25·26·31 |
| `withdrawal_id` FK | varchar(40) | Y | 없음 | 원 요청인 탈퇴 요청. 탈퇴 미확정·확정 통지 충돌 | 26·31 |
| `stop_id` FK | varchar(40) | Y | 없음 | 원 요청인 기사 중지 요청. 기사 중지 미확정 | 25·31 |
| `tenant_id` | varchar(3) | Y | 없음 | 기사 중지 요청의 지자체. 탈퇴 건은 없음 | 25·31 |
| `status` | varchar(32) | N | 'OPEN' | 건 상태 | 13·25·26·31 |
| `close_reason` | varchar(32) | Y | 없음 | 닫힌 사유 | 25·26·31 |
| `note` | varchar(200) | Y | 없음 | 충돌 건을 등록한 ROOT가 적은 경보 참조·사유 | 31 |
| `opened_by` | varchar(40) | Y | 없음 | 충돌 건을 등록한 ROOT 계정. 시스템이 만든 건은 없음 | 31 |
| `assignee_id` FK | varchar(40) | Y | 없음 | 배정받은 account 운영 담당자. 미배정이면 없음 | 13·25·26·31 |
| `assign_seq` | bigint | N | 0 | 배정 변경 순서. 배정·재배정·해제마다 1씩 증가 | 31 |
| `assigned_at` | timestamptz | Y | 없음 | 마지막 배정 변경 시각 | 31 |
| `assigned_by` | varchar(40) | Y | 없음 | 마지막으로 배정을 바꾼 ROOT 계정 | 31 |
| `recheck_count` | integer | N | 0 | 담당자의 재확인 실행·재전송 시도 횟수 | 25·26·31 |
| `last_result` | varchar(32) | Y | 없음 | 마지막 확인 결과 | 25·26·31 |
| `last_checked_at` | timestamptz | Y | 없음 | 마지막 확인 시각 | 25·26·31 |
| `opened_at` | timestamptz | N | 없음 | 건을 연 시각 | 25·26·31 |
| `closed_at` | timestamptz | Y | 없음 | 건을 닫은 시각 | 25·26·31 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_manual_check` | `PRIMARY KEY (manual_check_id)` | 행 식별 | D 52 |
| CHECK | `ck_manual_check_kind` | `CHECK (kind IN ('WITHDRAWAL_UNRESOLVED', 'WITHDRAWAL_CONFLICT', 'DRIVER_STOP_UNRESOLVED'))` | 허용된 코드만 사용 | D 52 |
| CHECK | `ck_manual_check_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_manual_check_status` | `CHECK (status IN ('OPEN', 'CLOSED'))` | 허용된 코드만 사용 | D 52 |
| CHECK | `ck_manual_check_close_reason` | `CHECK (close_reason IN ('CONFIRMED', 'RESTORED', 'REPLAYED'))` | 허용된 코드만 사용 | D 53·54 |
| CHECK | `ck_manual_check_last_result` | `CHECK (last_result IN ('UNKNOWN', 'HELD', 'CONFIRMED', 'RESTORED', 'REPLAYED'))` | 허용된 코드만 사용 | D 53·54 |
| CHECK | `ck_manual_check_assign_seq_range` | `CHECK (assign_seq BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_manual_check_recheck_count_range` | `CHECK (recheck_count >= 0)` | 음수 차단 | D 53 |
| CHECK | `ck_manual_check_origin` | `CHECK ((kind='DRIVER_STOP_UNRESOLVED')=(stop_id IS NOT NULL) AND (kind<>'DRIVER_STOP_UNRESOLVED')=(withdrawal_id IS NOT NULL) AND (stop_id IS NULL)=(tenant_id IS NULL) AND (kind='WITHDRAWAL_CONFLICT')=(opened_by IS NOT NULL))` | 종류마다 원 요청 하나. 충돌 건만 등록자 있음 | D 52·54 |
| CHECK | `ck_manual_check_close` | `CHECK ((status='CLOSED')=(closed_at IS NOT NULL) AND (status='CLOSED')=(close_reason IS NOT NULL) AND (close_reason IS NULL OR (close_reason='REPLAYED')=(kind='WITHDRAWAL_CONFLICT')) AND (closed_at IS NULL OR closed_at>=opened_at))` | 같은 행의 값·상태 일관성 | D 53·54 |
| CHECK | `ck_manual_check_assign` | `CHECK ((assign_seq=0)=(assigned_at IS NULL) AND (assign_seq=0)=(assigned_by IS NULL) AND (assign_seq>0 OR assignee_id IS NULL))` | 배정 기록과 순서 일치 | D 52 |
| CHECK | `ck_manual_check_result` | `CHECK ((last_result IS NULL)=(last_checked_at IS NULL))` | 같은 행의 값·상태 일관성 | D 53 |
| FK | `fk_manual_check_withdrawal_request` | `FOREIGN KEY (withdrawal_id) REFERENCES withdrawal_request (withdrawal_id) ON DELETE RESTRICT` | 수동확인 · 삭제 제한 | D 52 |
| FK | `fk_manual_check_driver_stop_request` | `FOREIGN KEY (stop_id) REFERENCES driver_stop_request (stop_id) ON DELETE RESTRICT` | 수동확인 · 삭제 제한 | D 52 |
| FK | `fk_manual_check_account` | `FOREIGN KEY (assignee_id) REFERENCES account (account_id) ON DELETE RESTRICT` | 배정 · 삭제 제한 | D 50·52 |
| UNIQUE INDEX | `uq_manual_check_open` | `(kind,(coalesce(withdrawal_id,stop_id))) WHERE status='OPEN'` | 종류와 원 요청마다 열린 건 하나. pod 2개의 동시 전환·등록 차단 | D 52 |
| INDEX | `ix_manual_check_assignee` | `(assignee_id,opened_at) WHERE status='OPEN'` | 담당자별 열린 배정 건, 중지 전 남은 건수 | D 50·52 |
| INDEX | `ix_manual_check_queue` | `(opened_at,manual_check_id) WHERE status='OPEN'` | 열린 건 목록과 배정 대기 | D 52 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| kind | WITHDRAWAL_UNRESOLVED | 탈퇴 미확정 | F 26 E1 |
| kind | WITHDRAWAL_CONFLICT | 탈퇴 확정 통지 충돌 | F 26 A1 |
| kind | DRIVER_STOP_UNRESOLVED | 기사 중지 미확정 | F 25 E1 |
| status | OPEN | 열림 | F 31 |
| status | CLOSED | 닫힘 | F 31 |
| close_reason | CONFIRMED | 원 요청 확정 | F 25·26 |
| close_reason | RESTORED | 원 요청 거절 원복 | F 25·26 |
| close_reason | REPLAYED | 같은 확정 통지 재전송 | F 26 A1 |
| last_result | UNKNOWN | 재확인해도 미확정 | F 25·26 |
| last_result | HELD | 근거 불명·불일치로 재전송 보류 | F 26 E2 |
| last_result | CONFIRMED · RESTORED · REPLAYED | 닫힌 사유와 같음 | F 25·26 |

트리거와 함수(SQL)

| 이름 | 하는 일 | 근거 |
|---|---|---|
| `handoff_withdrawal(req, ev, route, body, chk)` | 탈퇴 요청의 수동 대상 전환, ROOT 경보 outbox, 탈퇴 미확정 건 생성을 한 트랜잭션으로 묶음 | F-ACC-26 E1 · D 52 |
| `handoff_driver_stop(stop, ev, route, body, chk)` | 기사 중지 요청의 수동 대상 전환, ROOT 경보 저장, 기사 중지 미확정 건 생성을 한 트랜잭션으로 묶음. 잠근 원 요청의 `tenant_id`를 `manual_check`와 `outbox_event`에 함께 기록해 [EV-COM-01](Account_API명세서.md#ev-com-01) 봉투의 `tenantId`와 본문의 `params.tenantId`가 일치함 | F-ACC-25 E1 · D-ACC-52 |
| `guard_stop_handoff()` | 기사 중지 요청을 수동 대상으로 바꿀 때 같은 요청 번호의 대기 중 ROOT 경보가 outbox에 있어야 함. 전환 시각과 경보 ID는 바꾸지 못함 | F-ACC-25 E1 · D 52 |
| `guard_manual_check()` | 생성: 미배정·순서 0으로만 열고 원 요청 상태를 확인(미확정 건은 수동 대상으로 넘어간 처리 중 요청, 충돌 건은 확정된 탈퇴 요청). 갱신: 닫힌 건과 원 요청 컬럼은 바꾸지 못함. 배정을 바꾸면 순서가 정확히 1 커야 하고 새 담당자는 사용 상태의 `ACCOUNT_OPERATOR`(계정 행을 FOR SHARE로 잡음). 닫기: 미확정 건은 원 요청 결과와 같은 사유, 충돌 건은 담당자의 재전송 기록(`withdrawal_replay`)이 있어야 함 | D 52·53·54 |
| `close_manual_check()` | `withdrawal_request`·`driver_stop_request`의 상태가 처리 중에서 확정·거절로 바뀌면 열린 미확정 건을 같은 트랜잭션에서 닫음. 자동·수동·운영 종료 어느 경로든 같음 | D 53 |
| `guard_operator_stop()` | 열린 건이 배정된 account 운영 담당자의 사용 → 중지 전환을 막음. 배정과 중지가 동시에 와도 계정 행 잠금으로 한쪽만 성공 | F-ACC-13 E10 · D 50 |

- 배정·재배정·해제는 `UPDATE ... WHERE manual_check_id = ? AND status = 'OPEN' AND assign_seq = ?`의 조건부 갱신이다. 0행이면 다른 요청이 먼저 바꾼 것이다. 실행 잠금은 두지 않는다.
- 기사 중지의 재확인 실행은 `driver_stop_request.claim_id`·`claim_until`의 조건부 갱신으로 한 번에 하나만 돌고 `check_count`는 올리지 않는다. 탈퇴의 재확인 실행은 `uq_withdrawal_attempt_claim`이 막는다. 횟수는 `recheck_count`에 센다.
- 닫힌 건의 `assignee_id`는 그대로 남긴다(누가 맡았는지의 이력). 중지 거절과 담당자 목록은 열린 건만 센다.

### 3.29 migration_scope

이관 범위와 최신 종료 안내 명단<br>
F-ACC-08 · F-ACC-23 · F-ACC-24 · F-ACC-29<br>
D-ACC-44 · D-ACC-49 · D-ACC-56

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `tenant_id` PK FK | varchar(3) | N | 없음 | 원래 지자체 | 08·23·24·29 |
| `migration_id` PK | varchar(40) | N | 없음 | 지역 이관 번호 | 08·23·24·29 |
| `legacy_org_id` FK | varchar(40) | N | 없음 | 기존 기관 | 08·23·24·29 |
| `end_applied_no` | bigint | Y | 없음 | 실제 종료 적용 번호 | 08·23·24·29 |
| `list_version` | bigint | Y | 없음 | 최신 수신 버전. 미수신은 NULL | 08·23·24·29 |
| `total_count` | bigint | Y | 없음 | 최신 명단의 전체 고유 건수 | 08·23·24·29 |
| `list_hash` | varchar(64) | Y | 없음 | 정렬한 요청 번호 집합의 대조값 | 08·23·24·29 |
| `list_status` | varchar(16) | N | 'MISSING' | 명단 검증 단계 | 08·23·24·29 |
| `verified_at` | timestamptz | Y | 없음 | 최신 검증 완료 시각 | 08·23·24·29 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |
| `notice_no` | bigint | N | 0 | 순서대로 처리한 개인 안내 변경 순번. 최초 0 | 08·23 |
| `notice_seen_no` | bigint | N | 0 | 확인한 최대 변경 순번. 누락 중에는 안내 차단 | 08·23 |
| `notice_hash` | varchar(64) | Y | 없음 | 마지막 변경 내용 대조값. 미수신·차단 시 NULL | 08·23 |
| `notice_checked_until` | timestamptz | Y | 없음 | 최신 순번 대조의 유효 기한. 미확인·차단 시 NULL | 08·23 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_migration_scope` | `PRIMARY KEY (tenant_id,migration_id)` | 지역 내 이관 범위 식별 | D 56 · 구현 제안 |
| CK | `ck_migration_scope_notice` | 처리 순번은 수신한 최대 순번 이하. 누락 중에는 대조값을 둘 수 없고 최신 확인 기한에는 대조값 필수 | 순번 누락 시 안내 차단 | F-ACC-08·23 |
| FK | `fk_migration_scope_migration_agency` | `FOREIGN KEY (tenant_id,legacy_org_id) REFERENCES migration_agency (tenant_id,legacy_org_id) ON DELETE RESTRICT` | 기관 승인 기한 연결 | D 56 · 구현 제안 |
| CK | `ck_migration_scope_list` | `CHECK (list_status IN ('MISSING','PENDING','VERIFIED','CONFLICT','PURGED') AND (list_status='VERIFIED')=(verified_at IS NOT NULL) AND ((list_status='MISSING' AND num_nonnulls(end_applied_no,list_version,total_count,list_hash)=0) OR (list_status<>'MISSING' AND num_nonnulls(end_applied_no,list_version,total_count)=3 AND end_applied_no BETWEEN 1 AND 9007199254740991 AND list_version BETWEEN 1 AND 9007199254740991 AND total_count>=0 AND ((list_status='PURGED' AND list_hash IS NULL) OR (list_status<>'PURGED' AND list_hash IS NOT NULL AND list_hash ~ '^[0-9a-f]{64}$')))))` | 미수신과 0건 구별. 파기 후 대조값 제거 | D 56 · 구현 제안 |
| CK | `ck_migration_scope_ids` | `CHECK (btrim(migration_id)<>'' AND btrim(legacy_org_id)<>'')` | 빈 범위 금지 | D 56 · 구현 제안 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| list_status | MISSING | 명단 미수신 | D 56 |
| list_status | PENDING | 연결 확인 대기 | D 56 |
| list_status | VERIFIED | 최신 전체 검증 완료(0건 포함) | D 56 |
| list_status | CONFLICT | 내용 충돌, 상위 버전 필요 | D 56 |
| list_status | PURGED | 명단 파기, 과거 요청 재적용 차단 | D 56 |

### 3.30 guidance_member

최신 안내 명단에서 연결을 확인한 계정 요청<br>
F-ACC-08 · F-ACC-23 · F-ACC-24 · F-ACC-29<br>
D-ACC-44 · D-ACC-49 · D-ACC-56

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `tenant_id` PK FK | varchar(3) | N | 없음 | 원래 지자체 | 08·23·24·29 |
| `migration_id` PK FK | varchar(40) | N | 없음 | 지역 이관 번호 | 08·23·24·29 |
| `request_id` PK FK | varchar(40) | N | 없음 | 본인 연결을 확인한 계정 요청 번호. 운영 종료로 닫힌 건은 CREATED·LINKED 이력이 있을 때만 인정 | 08·23·24·29 |
| `submitted_ids` | jsonb | Y | 없음 | 이 등록으로 확인한 제출 번호 배열. 이전 명단의 NULL은 request_id 한 건 | 08·23·24·29 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_guidance_member` | `PRIMARY KEY (tenant_id,migration_id,request_id)` | 현재 명단 중복 방지 | D 56 · 구현 제안 |
| FK | `fk_guidance_member_migration_request` | `FOREIGN KEY (tenant_id,migration_id,request_id) REFERENCES migration_request (tenant_id,migration_id,request_id) ON DELETE RESTRICT` | 동일 지역·이관에 속한 요청만 허용 | D 56 · 구현 제안 |
- API-ACC-61 최초 검사 때 기관과 이관 번호를 고정한다. API-ACC-77은 실제 종료 번호를 먼저 확인하고 같은 스냅숏에서 `handover_scope`와 `handover_proof`를 읽는다. 범위 누락을 0건으로 대체하지 않는다.
- API-ACC-78은 `accept_guidance`로 범위를 잠그고 최신 명단을 전량 교체한다. 운영 종료로 닫힌 건은 확정 연결 이력(`final_result`가 CREATED 또는 LINKED)이 있을 때만 이후 명단에서도 인정한다. 중복 접수는 지자체·기관·이관·원천·검사 판·자료 참조로 유일한 원 등록의 현재 연결이나 운영 종료 근거를 검증한다. 대조값 파기 뒤에는 같은 판·자료 참조를 확인할 양쪽 접수 기록이 필요하다. 자료 참조 오류 접수는 기대값이 일치해도 제외한다. 원 등록당 한 행으로 안내하며 제출 번호와 명단 건수는 별도로 보존한다. 철회·탈퇴·근거 부족, 계정 없이 닫힌 대기·보류 건과 보관 기한에 도달한 첫 로그인 전 건은 제외한다. 만료 처리가 아직 실행되지 않았어도 같은 기준을 적용한다. 연결 미확인은 PENDING, 같은 버전 충돌은 CONFLICT로 커밋한 뒤 응답한다. 이전 버전으로 되돌리지 않는다. 파기 때 대상 행과 대조값을 지우고 PURGED를 남긴다.
- API-ACC-21은 `visible_migration_notice`에서 로그인한 본인의 안내만 읽는다. 최신 검증 완료·실제 종료·본인 연결·미탈퇴·기관 승인 기한을 모두 확인한다. 승인 철회 시 안내 행을 즉시 삭제한다.
  - 이 후보만으로 개인 안내를 허용하지 않는다. 운영 공개 전까지의 제한과 두 승인 근거·최신 순번을 추가로 검증하는 조회는 3.17을 따른다.

### 3.31 phone_key_epoch

전국 회원 공통 검색 버전 · D-ACC-77. 초기화할 때 버전 1을 넣는다. 키 원문은 보관하지 않는다. trg_phone_epoch는 행 삭제와 동일·하위 버전으로의 갱신을 거절한다.

| 컬럼 | 형식 | NULL | 기본값 | 의미 | 관련 기능 |
|---|---|---|---|---|---|
| `key_version` PK | bigint | N | 없음 | 현재 번호 검색 키 버전 | 01·02·06·29·30·32·33·36 |
| `purpose` | varchar(16) | N | 'PHONE' | 전국 공통 검색 | 01·02·06·29·30·32·33·36 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 정의 | 목적 | 근거 |
|---|---|---|---|---|
| PK | `pk_phone_key_epoch` | `PRIMARY KEY (key_version)` | 프로필이 참조하는 버전 | D-ACC-77 |
| CHECK | `ck_phone_key_epoch_version` | `CHECK (key_version BETWEEN 1 AND 9007199254740991)` | 양수 버전 | D-ACC-77 |
| CHECK | `ck_phone_key_epoch_purpose` | `CHECK (purpose='PHONE')` | 검색 용도 고정 | D-ACC-77 |
| UNIQUE | `uq_phone_key_epoch_single` | `UNIQUE (purpose)` | 두 Pod가 동시에 다른 버전으로 쓰지 못하도록 한 행만 허용 | D-ACC-77 |

### 3.32 migration_receipt

F-ACC-29 이관 회원 일괄 등록에서 범위·원천과 검사한 회원 자료 참조를 확인한 요청의 근거를 남긴다. 전송 참조가 다르면 오류 해시를 분리한다. 가입 대기·연결은 `migration_request`로만 판정한다. 같은 원천의 다른 요청 번호와 일시 보류·거절도 API-ACC-93으로 종료할 수 있다. 개인정보 원문과 회원 번호를 두지 않는다.

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 기능 |
|---|---|---|---|---|---|
| `request_id` | varchar(40) | N | 없음 | 중복과 보류·거절을 포함한 계정 요청 번호 | 29 |
| `tenant_id` | varchar(3) | N | 없음 | 등록 지자체 | 29 |
| `migration_id` | varchar(40) | N | 없음 | 등록 당시 이관 번호 | 29 |
| `source_id` | varchar(40) | N | 없음 | 비식별 원천 회원 참조 | 29 |
| `check_id` | varchar(40) | N | 없음 | 최초 요청의 사전 검사 번호 | 29 |
| `member_ref_hash` | varchar(64) | N | 없음 | 회원 자료 참조의 SHA-256. 원문 파기 뒤 재확인에 사용 | 29 |
| `first_result` | varchar(32) | N | 없음 | 최초 응답 결과. 일시 보류는 재판정 가능 | 29 |
| `first_reason` | text, | Y | 없음 | 최초 보류·거절 사유 | 29 |
| `close_reason` | varchar(24), | Y | 없음 | API-ACC-93과 자체 만료의 최초 종료 사유 | 24·29 |
| `close_type` | varchar(16), | Y | 없음 | API-ACC-93과 자체 만료의 최초 종료 유형 | 24·29 |
| `closed_at` | timestamptz, | Y | 없음 | API-ACC-93과 자체 만료의 최초 종료 시각 | 24·29 |
| `rejected_ref_hash` | varchar(64) | Y | 없음 | 잘못 보낸 객체 참조의 SHA-256. 경로를 열지 않고 직전 오류 대조에만 사용 | 29 |

**F-ACC-29 이관 회원 일괄 등록 E2** · `ck_migration_receipt_ref_error`는 `HELD / DATA_REF_MISMATCH`에만 검사한 객체와 다른 전송 참조 해시를 요구한다. 동일 원천의 접수·등록 근거가 없고 해당 판의 원천과 검사 참조를 입증한 경우에만 요청별 오류를 기록한다. 이 행은 가입 대기나 연결이 아니다. 정정이 성립한 거래에서 직전 오류를 `migration_request`에 최초 결과·사유와 검사 대조값으로 남기고 새 요청의 `previous_request_id`로 참조한다. 과거의 누락 근거는 복원하지 않는다.

`pk_migration_receipt`는 요청 번호 하나다. 등록 범위·원천·검사와의 세 외래 키는 지자체를 함께 대조하고 삭제를 제한한다. `ix_migration_receipt_source`는 지자체와 원천으로 함께 닫을 요청을 찾는다. `ck_migration_receipt_closure`는 사유·유형·시각이 모두 비거나 모두 채워지도록 한다. `protect_migration_receipt()`가 최초 종료 결과의 변경을 막는다. API-ACC-93 재시도에서는 최초 결과를 읽는다(D-ACC-81).

F-ACC-29 이관 회원 일괄 등록 P2에서 API-ACC-78로 원 등록이 닫히고 대조값이 파기된 뒤에도 중복 요청의 종료 여부를 확인한다. 원 등록의 접수 기록이 없으면 파기 전 검사 결과와 중복 접수의 회원 자료 참조가 일치할 때만 원 등록의 접수 근거를 보존한다. API-ACC-63은 같은 지자체·이관·원천·검사 판의 두 접수 기록에서 회원 자료 참조 해시가 같고 원 등록의 종료 사유가 `TENANT_ENDED`이면 `CLOSED`로 인수한다. 근거가 부족하거나 다르면 `HELD`로 남긴다. 이미 인수한 결과는 바꾸지 않는다.

### 3.33 social_ticket

F-ACC-02 시민 소셜 로그인, F-ACC-27 시민 소셜 계정 연결 · D-ACC-12·35. 인가 코드·토큰과 제공자 회원 고유번호 원문은 보관하지 않는다.

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 기능 |
|---|---|---|---|---|---|
| `ticket_hash` | varchar(64) | N | 없음 | 인가 번호 또는 증표의 검증값. 해제 기록은 임의 키 | 02·27 |
| `purpose` | varchar(32) | N | 없음 | LOGIN·LINK·WITHDRAWAL 인가, PROOF 탈퇴 증표, UNLINK 해제 기록 | 02·27 |
| `provider` | varchar(32) | N | 없음 | KAKAO 또는 NAVER | 02·27 |
| `account_id` | varchar(40) | Y | 없음 | 연결·해제·탈퇴 재인증 본인 | 02·27 |
| `session_id` | varchar(40) | Y | 없음 | 인가를 시작한 일반 세션 | 02·27 |
| `subject_key` | varchar(64) | Y | 없음 | 제공자 회원 고유번호의 대조값 | 02·27 |
| `linked_at` | timestamptz | Y | 없음 | 탈퇴 재인증 대상 연결의 생성 시각 | 02·27 |
| `expires_at` | timestamptz | N | 없음 | 발급 또는 해제 후 5분 | 02·27 |
| `created_at` | timestamptz | N | clock_timestamp() | 인가 시작·증표 발급 또는 해제 시각 | 02·27 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 02·27 |

- `pk_social_ticket`은 ticket_hash, `fk_social_ticket_account`는 account_id → account.account_id(RESTRICT)다. `ck_social_ticket_provider`는 카카오·네이버만 허용한다.
- `ck_social_ticket_binding`은 LOGIN에 본인·연결 정보가 없고 LINK에는 회원·세션만, WITHDRAWAL·PROOF에는 회원·세션과 연결 대조값·시각이 모두 있도록 한다. UNLINK는 회원과 대조값만 남긴다.
- 만료 정리 `ix_social_ticket_expiry`(expires_at), 본인 인가 취소 `ix_social_ticket_owner`(account_id, provider), 해제 이후 요청인지 확인하는 `ix_social_ticket_unlink`(provider, subject_key, created_at)를 둔다.

### 3.34 security_ticket

F-ACC-32 시민 전화번호 변경, F-ACC-33 시민 계정 복구, F-ACC-34 복구 코드 재발급. 인가 코드·상태값·증표 원문은 저장하지 않는다.

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 기능 |
|---|---|---|---|---|---|
| `ticket_hash` PK | varchar(64) | N | 없음 | 인가 번호 또는 증표 검증값 | 32·33·34 |
| `stage` | varchar(16) | N | 없음 | AUTH 인가, SOCIAL 소셜 증표, REAUTH 본인 증표 | 32·33·34 |
| `purpose` | varchar(16) | N | 없음 | CHANGE·RECOVERY·REISSUE | 32·33·34 |
| `flow_id` | varchar(40) | Y | 없음 | 소셜 재인증 절차 식별값 | 32·33·34 |
| `provider` | varchar(32) | Y | 없음 | KAKAO 또는 NAVER | 32·33·34 |
| `authorization_hash` | varchar(64) | Y | 없음 | 상태값과 복귀 주소를 포함한 인가 URL 대조값 | 32·33·34 |
| `account_id` FK | varchar(40) | Y | 없음 | 증표를 발급받은 시민 | 32·33·34 |
| `credential_version` | bigint | Y | 없음 | 증표 발급 당시 자격 버전 | 32·33·34 |
| `session_id` | varchar(40) | Y | 없음 | 본인 재인증 일반 세션 | 32·33·34 |
| `subject_key` | varchar(64) | Y | 없음 | 기존 소셜 연결 식별자 대조값 | 32·33·34 |
| `linked_at` | timestamptz | Y | 없음 | 기존 소셜 연결 생성 시각 | 32·33·34 |
| `expires_at` | timestamptz | N | 없음 | 인가 5분, 증표 10분 만료 시각 | 32·33·34 |
| `created_at` | timestamptz | N | clock_timestamp() | 인가 시작 또는 증표 발급 시각 | 32·33·34 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 32·33·34 |

- `pk_security_ticket`은 ticket_hash, `fk_security_ticket_account`는 account_id → account.account_id(CASCADE)다. `ck_security_ticket_provider`와 `ck_security_ticket_purpose`는 위 제공자와 목적만 허용한다.
- `ck_security_ticket_binding`은 AUTH에 절차·제공자·인가 URL 대조값만, SOCIAL에 절차·제공자·회원·자격 버전·연결 대조값과 시각을 둔다. REAUTH는 CHANGE·REISSUE만 허용하며 회원·자격 버전·세션에 묶고 소셜로 확인한 경우에만 절차·제공자·연결 대조값과 시각을 함께 둔다.
- 만료 정리 `ix_security_ticket_expiry`(expires_at), 회원별 증표 폐기 `ix_security_ticket_owner`(account_id, purpose, 회원이 있는 행)를 둔다.

### 3.35 auth_cleanup_retry

만료 인증 자료 정리 재처리 대상 · F-ACC-24 미완료 가입·만료 자료 정리 E2 · D-ACC-20

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `run_id` PK, FK | varchar(40) | N | 없음 | 인증 자료 정리 회차 | 24 |
| `target_type` PK | varchar(16) | N | 없음 | MESSAGE 문자, FIRST_LOGIN 첫 로그인 확인값 | 24 |
| `target_hash` PK | varchar(64) | N | 없음 | 회차·종류·원본 행 키의 대조값 | 24 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 정의 | 목적 | 근거 |
|---|---|---|---|---|
| PK | `pk_auth_cleanup_retry` | `PRIMARY KEY (run_id,target_type,target_hash)` | 같은 회차에서 중복 기록 방지 | D-ACC-20 |
| FK | `fk_auth_cleanup_retry_cleanup_run` | `FOREIGN KEY (run_id) REFERENCES cleanup_run (run_id) ON DELETE RESTRICT` | 미처리 회차 보존 | D-ACC-20 |
| CHECK | `ck_auth_cleanup_retry_type` | `target_type IN ('MESSAGE','FIRST_LOGIN')` | 대상 구분 | F-ACC-24 E2 |
| CHECK | `ck_auth_cleanup_retry_hash` | `target_hash ~ '^[0-9a-f]{64}$'` | SHA-256 대조값 형식 | F-ACC-24 E2 |

`AUTH` 회차는 정각마다 한 번 열고 최초 실행 시각을 `cutoff_at`으로 고정한다. 파기 후 남은 행의 키(`challenge_id` 또는 `proof_hash`)를 회차·종류와 함께 해시한다. 재처리 기록이 누락돼도 회차 기준 시각으로 원본을 다시 조회한다. 미처리 기록과 실제 파기 대상이 모두 없을 때만 완료한다.

### 3.36 withdrawal_result_replay

F-ACC-09 시민 회원 탈퇴와 F-ACC-26 시민 탈퇴 결과 재확인에서 결과·최초 아웃박스와 함께 기록한다(D-ACC-38). API-ACC-54 충돌 조치 이력(`withdrawal_replay`)과 분리한다.

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| withdrawal_id | varchar(40) | N | 없음 | 탈퇴 요청 번호 | 09·26 |
| event_type | varchar(60) | N | 없음 | 원복 EV-ACC-03 또는 확정 EV-ACC-04 | 09·26 |
| occurred_at | timestamptz | N | 없음 | 최초 원복 또는 확정 시각 | 09·26 |
| payload | jsonb | N | 없음 | 최초 공통 통지 본문. 지역 참조 제외 | 09·26 |
| last_round | integer | N | 0 | 마지막으로 아웃박스에 넣은 회차. 최초 0, 종료 9 | 26 |
| next_replay_at | timestamptz | Y | 없음 | 다음 재전송 시각. 종료 시 NULL | 09·26 |
| created_at | timestamptz | N | now() | 생성 시각 | 09·26 |
| updated_at | timestamptz | N | now() | 최종 변경 시각 | 09·26 |

| 구분 | 이름 | 정의 | 목적 | 근거 |
|---|---|---|---|---|
| PK | pk_withdrawal_result_replay | withdrawal_id | 한 요청에 진행 행 하나 | D-ACC-38 |
| FK | fk_withdrawal_result_replay_request | withdrawal_id → withdrawal_request, ON DELETE RESTRICT | 원 요청 보존 | D-ACC-38 |
| CHECK | ck_withdrawal_result_replay_payload | 회원·같은 요청 번호, 확정일 때만 최초 확정 시각 | 결과별 공통 본문 제한 | D-ACC-38 |
| CHECK | ck_withdrawal_result_replay_round | 0~9회, 9회에서만 다음 시각 없음 | 회차 범위 | D-ACC-38 |
| INDEX | ix_withdrawal_result_replay_due | (next_replay_at, withdrawal_id) WHERE next_replay_at IS NOT NULL | 도래한 요청 조회 | D-ACC-38 |

### 3.37 withdrawal_replay_region

EV-ACC-04의 최초 지역 통지에서 공통 본문에 없는 값만 남긴다. 재전송 때 `withdrawal_region_refs`를 다시 조회하지 않는다(D-ACC-51).

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| withdrawal_id | varchar(40) | N | 없음 | 탈퇴 요청 번호 | 09·26 |
| tenant_id | varchar(3) | N | 없음 | 최초 발행 대상 지자체 | 09·26 |
| account_request_ids | jsonb | N | 없음 | 해당 지역의 최초 계정 요청 번호 목록과 순서 | 09·26 |
| created_at | timestamptz | N | now() | 생성 시각 | 09·26 |
| updated_at | timestamptz | N | now() | 최종 변경 시각 | 09·26 |

| 구분 | 이름 | 정의 | 목적 | 근거 |
|---|---|---|---|---|
| PK | pk_withdrawal_replay_region | (withdrawal_id, tenant_id) | 지역별 한 건 | D-ACC-51 |
| FK | fk_withdrawal_replay_region_result | withdrawal_id → withdrawal_result_replay, ON DELETE RESTRICT | 공통 원본 보존 | D-ACC-51 |
| CHECK | ck_withdrawal_replay_region_tenant | 000을 제외한 세 자리 숫자 | 지역 한정 | D-ACC-51 |
| CHECK | ck_withdrawal_replay_region_refs | 비어 있지 않은 배열 | 최초 지역별 대상 유지 | D-ACC-51 |

## 4. 다른 서비스의 사본

| 저장 위치 | 원본·ID | 수신·초기 조회 | 비교 기준 | 복구 |
|---|---|---|---|---|
| tenant_followup | Tenant 번호 | EV-TNT-02 적용 확정 및 F-TNT-14 | 최신·현재 적용 번호 분리. 첫 활성 적용 확정의 적용 시각은 서비스 개시 시각으로 한 번만 기록. 하루 한 번 API-TNT-29의 `firstActivatedAt`으로 누락값만 복구(D-TNT-55) | 하루 한 번 및 이상 시 재조회 |
| migration_check / migration_source | 지역 Integration 원천 | F-ACC-29 기관 전체 확정본 | 원래 지역·시스템·회원 대조값·발급 차수 | 기존 요청 번호 재조회 또는 중앙 인수 |
| migration_source | 지역 Integration의 검증 완료 종료 확정본 | API-ACC-96 이관 회원 보관 기간 일괄 반영 | 원천별 현재·직전 이관 번호와 버전·연수 | 미수신은 연결 보류, 기존 번호로 재전송 |
| migration_request | Integration → Account → Tenant 증빙 | API-ACC-63 입력 1~100건 | `request_id`별 인수 여부는 `handover_ref` 유무로 판단. 인수 시 참조 번호·시각·사유·마지막 확인 시각·저장 결과 고정 | `guard_migration`은 종료면 CLOSED, 등록·접수 기록이 없으면 NONE으로 검증한다. 접수만 있는 번호는 RECEIVED 행에 회원·원천을 새로 연결하지 않고 `migration_handover_result`로 같은 원천·검사 판의 원 등록 결과 또는 접수 기록의 보류·거절·종료 결과를 확인한다. NONE은 인수 후에도 미확정으로 추적 |
| migration_request | 지역 integration → Account | API-ACC-94 회원의 계정 요청 번호 조회 | 본인 이관 조회마다 한 번. `account_id`와 `tenant_id`가 일치하는 보류 없는 열린 등록 건만 조회 | 기존 본인 건이 있어도 대조한다. 소유자 변경은 API-ACC-62 이관 회원 등록의 재확인 결과로만 판단한다 |
| migration_scope, guidance_member | 지역 integration → account → tenant | API-ACC-78 명단과 API-ACC-77 증빙 | 안내 버전·건수·검증 여부만 증빙과 별도 회신 | 인수와 명단은 서로 독립. 요청 번호를 시민에게 공개하지 않음 |
| signup_proof | Policy 제시 목록 | F-POL-04·09 | 절차·목록·버전별 입력 | 동일 요청 결과 대조 |
| migration_agency / migration_check / migration_match | Integration 기관과 원천 회원 | F-ACC-29 사전 검사의 회원 자료 참조 | 기관·검사·원천과 사전 검사 요청 대조값, 회원별 입력 해시, 전화번호·이름·생년월일 대조값 및 각각의 키 버전 | 보관 만료는 account가 최초 개시 + 회원별 1년 또는 3년으로 계산. 미확정 인수 후 중앙 대조 |
| first_login_application | Policy 동의 결과 | F-POL-04·09 | 회원·절차·신청·제시 목록 | 증표 만료 후에도 최초 신청으로 대조 |
| driver_stop_submission | FieldOps 처리 결과 | 기사 중지 요청 번호 | 기사와 최초 제출·관할 | 같은 번호 재확인. 재개는 중지 번호와 버전 모두 대조 |
| audit_receipt | 인프라 감사 수집처 | EV-ACC-06 | 이벤트 ID와 확인 시각 | 미확인 재시도와 일일 대조, 보관·연결 제안 |

## 5. 공통 테이블

[공통 규격 10장](../공통_API·DB규격.md#10-공통-테이블)에 따른 서비스별 독립 테이블이다. 쓰기 성공과 같은 트랜잭션에 넣는다.

| 테이블 | 사용 | 적용 업무 |
|---|---|---|
| outbox_event | 사용 | 가입 정리·세션 종료·탈퇴·기사·감사·준비·청구 상태 변경. 탈퇴 재발행은 동일 확정값 사용 |
| processed_event | 사용 | 동일 이벤트 ID 차단. 다른 봉투로 재전송된 건은 업무 키와 버전도 검사 |
| idempotency_key | 사용 | 고유 업무 키가 없는 변경의 확정 응답만 보관. 인증 비밀과 일회 비밀번호는 저장 금지 |

| 수신 또는 변경 | 중복·순서 판정 키 | 재처리 기준 |
|---|---|---|
| EV-TNT-02 | tenant_followup.tenant_id와 latest_no·applied_no | 적용 확정만 권한·종료 후속 처리 |
| EV-ACC-03·04 | withdrawal_result_replay.withdrawal_id와 last_round | F-ACC-26 시민 탈퇴 결과 재확인 4단계에서 도래한 마지막 회차만 조건부 갱신한다. 최초 공통 통지와 해당 지역별 통지를 새 이벤트 번호로 같은 트랜잭션에서 아웃박스에 넣는다. |
| F-ACC-11·13·14·16·18 | staff_request의 발급·변경 유일 키 | 동일 입력만 기존 계정 반환. 비밀번호 재노출 금지 |
| F-ACC-17·25 | driver_stop_submission과 stop_id | 경합 제출을 한 중지 요청에 연결 |
| EV-ACC-12 (안) | 지자체·회원 번호, `migration_request.first_login_event_id`·`first_login_completed_at` | 가입·기간 수신·기관 정정판과 권리 확인 후 대기 건 연결·PASS 확인·정상 전환 또는 이관 건 넘겨받기(F-ACC-32 A3·F-ACC-33)와 같은 트랜잭션에 건별 일치·만료 판정 후 완료 건이 있는 지자체마다 한 건 발행 대기 저장. 놓친 건은 integration이 API-ACC-62 재확인으로 복구 |
| EV-ACC-13 (안) | 지자체·회원 번호, `migration_request.hold_reason`·`held_at` | 첫 로그인 때의 불일치 보류와 원본 정정 후 해제를 지자체·사유별로 같은 거래에 저장. 기존 `PHONE_INVALID` 보류는 재전송과 해제만 허용. 놓친 건은 integration이 API-ACC-62 재확인으로 복구 |
| EV-ACC-11 | 계정·변경 종류·원인 번호 | 감사와 함께 발행 대기. 인증 원문 제외. 소셜 연결·해제 및 이관 연결 포함. 중복 가입 거절은 발행하지 않음 |
| F-ACC-23 P1 | idempotency_key(API-ACC-78, 지역 서비스별)와 migration_scope의 버전·대조값 | 정렬 후 같은 내용은 확정 응답 재사용. 보류만 재판정. 파기 뒤 재노출 금지 |
| F-ACC-29 이관 회원 일괄 등록 P5 | 기존 계정 요청 번호와 원천별 `retention_final_id`·`retention_previous_id` | 같은 판·같은 값 재사용. 직전 판 불일치는 보류하고 같은 판의 다른 값은 거절한다. 등록 입력은 그대로 둔다 |
| F-ACC-29 이관 회원 일괄 등록 | API-ACC-62의 묶음 `Idempotency-Key`와 회원별 `request_id`·`input_hash`·`migration_source` | 같은 원천의 첫 확정은 한 건이며 일시 보류는 재판정한다. 통신 실패 재시도는 같은 키. 최신 상태 확인·묶음 재구성은 새 키로 하고 회원별 번호와 내용은 유지한다. API-ACC-93은 등록 때의 요청 번호로 최초 종료 유형과 시각을 재조회한다 |
| F-ACC-26 | withdrawal_id와 attempt_id·deadline | 수동 시도는 operator_id·assignment_ref(수동 확인 건 번호)로 구분. 경보는 EV-COM-01 |
| F-ACC-31 배정 | manual_check_id와 assign_seq | 기대 순서가 맞을 때만 조건부 갱신. 같은 요청이 다시 오면 현재 배정을 답함 |
| F-ACC-25·26 재확인 실행 | idempotency_key(API-ACC-75)와 원 요청의 선점 | 확정·거절 결과만 고정. 미확정은 저장하지 않고 같은 키로 다시 실행 |
| F-ACC-31 충돌 건 등록 | uq_manual_check_open | 열린 건이 있으면 그 건을 답함 |

## 6. 보존과 삭제

| 대상 | 보존 기준 | 만료·탈퇴·철거 처리 | 근거 |
|---|---|---|---|
| `phone_key_epoch` 및 대조값 버전 | 전국 현재 버전 한 행, 개별 버전은 대상 값과 같은 기한 | 활성 버전은 거래로 교체한다. 이전 키 폐기는 잔여 참조와 복원 대상 검증 후 진행한다. | D-ACC-77 |
| social_ticket | 발급·해제 후 5분 미만 | 인가·증표는 한 번만 소비한다. 해제 시 본인·해당 제공자의 인가와 증표를 즉시 지운다. 진행 중인 콜백 대조를 위해 해제 기록은 만료까지 둔다. 다음 발급 때 만료분을 나눠 삭제한다. | D-ACC-12·35 |
| 시민 프로필·소셜·세션·가입 자료 · citizen_profile, social_link, login_session, phone_challenge, signup_proof | 탈퇴 확정 즉시, 미완료 일반 가입 24시간 정리 | 이름·생년월일 암호문과 대조값·버전, 로그인 자료, 인증·세션과 임시 자격 삭제 후 탈퇴 표식 유지. 첫 로그인 전 계정은 보관 만료(지자체 서비스 개시 + 회원별 1년 또는 3년) 대조. 전화번호가 떼인 정상 계정은 정리 대상이 아니고 탈퇴 절차로만 닫음(D-ACC-69) | D-ACC-20·27·42·67·69 |
| 회원 이관·안내·중복 근거 · migration_source, migration_agency, migration_guidance, migration_request, migration_receipt, migration_match, migration_check | 미연결 인적정보는 지자체 최초 개시 + 회원별 1년 또는 3년. 기관의 `retention_until`은 최장 기한. 개시 전에는 만료 없음 | 파기 직전 재확인에는 건별 완료 시각을 반환한다. API-ACC-93과 자체 만료는 같은 원천의 요청들을 함께 닫고 최초 종료 결과를 보존한다. 운영 종료 뒤 안내 명단 검증이 지연돼도 회원별 기한에 도달하면 자체 만료한다. 만료 시 원천 인적정보를 파기하고, 운영 종료 시에는 명단 검증을 마친 해당 범위의 미연결 대기·보류 및 종전 첫 로그인 전 등록 건을 닫고 원천의 세 암호문 제거. 전체 열린 건이 0건인 첫 로그인 전 계정만 파기하고 비식별 종료 기록 유지. 탈퇴 때 지역별 요청 번호 확정 후 개인정보·대조 근거 제거. 안내 만료 후 기관 공고와 로그인 후 일반 공지로 보완(협의 제안) | D-ACC-42~45·49·67·70·73 |
| 인증 자료 정리 · auth_cleanup_retry | 해당 회차의 파기 대상이 남아 있는 동안 | 파기 또는 대상 제외 확인 시 대조값 삭제 | D-ACC-20 |
| 직원·복구·감사 · staff_contact, staff_request, cleanup_run, audit_receipt | 현재 담당자는 유지, 그 외 기간 미정 | 종료·교체 연락처만 승인 후 파기. ROOT 복구는 별도 운영 절차 | D-ACC-15·18·24 |
| 탈퇴·기사 요청과 결과 증표 · withdrawal_request, driver_stop_request | 결과 조회는 접수 후 24시간 미만, 기록 기한 미정 | 증표 조회 차단과 업무 증빙 보존을 분리 | D-ACC-17·29·47 |
| session_sync / used_refresh | 반영 재확인 완료와 토큰 검증 만료를 각각 적용 | 원래 세션 제거 후에도 재처리 근거 유지. 만료 해시와 검증 완료 작업만 잠금 후 삭제 | D-ACC-34·36 |
| signup_proof / first_login_application | 증표 만료와 신청 확정 분리 | 미승인 일반 가입은 정리 통지 기록 후 임시 암호문 파기. 이관 승인 결과는 복원 가능 기간 유지. 이름·생년월일 임시 암호문은 전환·만료·무효 시 삭제 | D-ACC-20·40 |
| security_ticket | 소비·만료·연결 해제·계정 삭제 | 소비 즉시 삭제하고 발급 시 만료분을 정리한다. 재발급 시 같은 회원의 남은 재발급 증표도 삭제 | F-ACC-32~34 |
| phone_challenge / recovery_code | 요청 5분·교체·사용·탈퇴 | 본문은 확인·만료 때 제거하고 한도 정산 후 요청 정리. 복구 코드는 사용·교체 시 검증값 폐기, 탈퇴 시 프로필보다 먼저 삭제 | D-ACC-58 |
| driver_stop_submission / driver_stop_request | 관할이 접수 가능한 기간 | 재개 후에도 제출 근거 유지. 폐쇄 후 증빙 승인 시 매핑부터 삭제 | 부록 B.1 |
| withdrawal_attempt / withdrawal_replay / manual_check | 미확정·분쟁·수동 복구 중 유지. 닫힌 수동 확인 건은 원 요청과 같은 기한까지 두고 원 요청과 함께 정리(D-ACC-52) | 원복·확정 이벤트 및 충돌 대조 후 시도와 재전송 기록부터 정리. 지연 응답은 재개 금지 | D-ACC-38·47 |
| withdrawal_result_replay / withdrawal_replay_region | 원본 보존·파기 기준 미정. 합의 전 운영 저장과 재전송 모두 끔 | 9회 종료는 다음 회차만 중단한다. 기존 자료 소급 저장·자동 파기 없음 | D-ACC-38·51 |
| guidance_member·migration_guidance → migration_request → migration_match | 보관 만료(개시 + 회원별 1년 또는 3년), 임의 연장 금지 | 안내부터 닫고 원본 참조의 자식부터 파기. 검사와 원천은 다른 참조 확인 후 제거. 늦은 원문은 폐쇄된 기관·검사에서 재등록 금지 | D-ACC-42·44·49 |
| outbox_event / processed_event / idempotency_key | 공통 규격 10장 기한은 제안 | 처리 중 행 제외. 재수신 시 업무 키·버전·폐쇄 여부를 다시 검사한다. 확정 응답에서 비밀·단기 자격 제외 | 공통 규격 10장 |
| account / login_session | 탈퇴 확정과 세션 종료 | 세션과 개인정보 제거 뒤 계정은 최소 비식별 키·확정 상태만 유지한다. 새 계정으로 과거 이력을 연결하지 않는다. 보관 근거와 기한 협의 | D-ACC-27·38 |
| tenant_followup | 종료 후 계정 차단 및 인계 대조까지 유지 | 종료 확정 번호를 유지해 이전 통지에 의한 권한 복원을 막는다. 파기 후 사본이 없으면 F-TNT-14로 먼저 확인한다. 구체적인 기간은 협의한다. | D-ACC-05·07 |
| 공통 | 전송 후 7일 · 수신 후 30일 · 멱등 키 24시간 모두 제안 | 만료 배치. 미전송 또는 미해결 건 제외 | 공통 규격 10장 |

## 7. 미정 및 협의 제안

- [integration·인프라 협의 제안] EV-ACC-12·13(안)의 지역별 접근 통제와 놓친 통지의 API-ACC-62 재확인. 타 서비스 테이블에는 FK를 두지 않는다.
- 12/21 변경: 원천 소유 확인 테이블과 `citizen_profile`의 분쟁 표시, `migration_check`의 이관 방식 컬럼을 없앴다(D-ACC-65, Integration D-ITG-47). 기능명세서에 분쟁 상태와 지자체별 이관 방식이 남아 있지 않기 때문이다.

| 검토 사항 | 영향 범위 | 협의 대상 | 시점 |
|---|---|---|---|
| [제안] 서비스별 Vault 접근 권한·배포 순서·비상 중지와 백업 복원 시험, 공통 규격의 저장 형식과 마스킹 범위 | D-ACC-75~77 · 개인정보와 키 버전 | 인프라·공통 설계 담당 | 최초 배포·교체 전 |
| [제안] 원천 대조값 규격·증빙 조회·명단 전송의 대량 처리와 기관별 안내 기한·종료 증빙 보관 기간(첫 로그인 전 계정 파기 조건은 D-ACC-67·73 확정) | migration_* | Integration·개인정보 담당 | 이관 전 |
| [안] 시민 아이디 형식(`ck_account_citizen_login`의 5~20자)과 탈퇴 계정의 아이디를 비워 다시 쓸 수 있게 두는 것 | account | 규성, 앱 | 앱 연동 전 |
| PASS(CI) 도입 때 `identity_key`의 유일 제약과 기존 `PHONE_NAME` 값의 전환 방법 | citizen_profile, migration_match | 규성 | PASS 도입 결정 때 |
| [제안] 감사 수집 연결·직원 파기 | audit_receipt·staff_contact | 인프라 | 권한 및 보존 검토 전 |
| [제안] 서명키 저장소와 긴급 폐기 운영 절차. Gateway의 5분 갱신과 장애 시 24시간 미만 사용은 확정 | F-ACC-19, D-ACC-19 | 인프라 | 키 배포 전 |
| [제안] 공통 설계 10.4로 확정된 타 지역 탈퇴 정보 접근 차단을 위한 지역별 토픽 권한 설정과 검증 방법 | F-ACC-29·EV-ACC-04 | 인프라팀 | 연동 시험 전 |
| [제안] Redis 재시도 간격·복구 시험 환경. 필드명과 원본 확인 표시가 있을 때 요청별 조회는 확정 | session_sync, F-ACC-20, D-GWY-24 | 인프라 | 장애 시험 전 |
| [제안] 운영 계정 권한과 운영 경보 키. 수동 처리 배정은 `manual_check`로 확정(D-ACC-52) | 계정 관할 테이블·운영 경보 | 인프라·운영·Notification | 운영 배포 전 |

### 마지막 담당자 조회 색인 검증 (#368, 12/29)

F-ACC-12 관리자 계정 조회와 F-ACC-15 배송기사 계정 조회에 `ix_staff_contact_latest`를 사용한다. 현직만 담는 `uq_staff_contact_current`는 그대로 두어 중복 등록을 막는다. 마지막 행이 열람 대상인지 판정하는 조건은 바꾸지 않는다(D-ACC-88).

PostgreSQL 16.16에서 지자체 50곳에 각각 기사 100명과 MASTER 한 명을 두었다. 각 MASTER의 이전 담당자 한 명을 추가하고 050의 운영을 종료했다(담당자 5,100행). `VACUUM ANALYZE` 후 복제한 두 DB에서 색인 유무만 달리했다. `StaffRow.SELECT`와 `FROM`에 `ListStaff`의 최신 발급순 조건을 적용했다(이름 검색 없음, size 100, LIMIT 101). 두 목록 모두 반환한 값과 순서가 같았다.

| SQL | 색인 전 → 후 실행 시간 | 전체 shared hit | 담당자 조회 계획 또는 쓰기 비용 |
|---|---|---|---|
| API-ACC-34 · 001 기사 100명 | 39.444 → 0.659 ms | 13,505 → 305 | Seq Scan과 정렬 100회 → Index Scan 100회 |
| API-ACC-44 · 중앙 GENERAL이 보는 지자체 MASTER 50명 | 22.405 → 0.497 ms | 6,802 → 202 | Seq Scan과 정렬 50회 → Index Scan 50회 |
| 새 기사 연락처 100건 일괄 INSERT | 7.104 → 7.472 ms | 655 → 845 | WAL 41,267 → 50,962 바이트 |

`EXPLAIN (ANALYZE, BUFFERS)`로 두 번 예열한 뒤 11회 중 실행 시간이 중앙값인 계획을 기록했다. INSERT는 미리 만든 계정에 대해 매회 롤백하고 WAL도 측정했다. 색인 352 KiB와 추가 쓰기 비용이 들지만 목록에서 계정마다 담당자 전체를 읽고 정렬하는 비용이 사라져 채택했다. 실행 시간은 로컬 DB 기준이다.

같은 합성 데이터에 새 마이그레이션을 적용하기 전후로 별도 측정한 `psql` 응답 시간 중앙값은 기사 47.605 → 1.815 ms, MASTER 30.041 → 1.740 ms였다. 로컬 빌드 완료 후 두 번 예열하고 11회 측정했다. HTTP 처리와 복호화 시간은 포함하지 않는다.
