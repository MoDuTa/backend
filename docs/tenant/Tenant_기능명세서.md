# 지자체(tenant) 서비스 기능명세서

- 작성: 2026-12-09 · 수정: 2026-12-21 · 담당 서비스: tenant([지자체](#tnt-tenant)) · 작성자: 규성
- 상태: 초안. 팀 확인이 필요한 것은 5장
- 기준 문서: [공통 설계 문서 초안](../공통_설계문서.md), [기능명세서 템플릿](../기능명세서_템플릿.md). 요구 ID는 기존 명세의 연결을 유지하고 적용 범위가 불분명한 항목은 5.2에서 확인합니다.
- 표기: "(안)"은 작성자 제안값, "(확인 필요)"는 다른 서비스나 팀 결정에 달린 값
- 용어는 [부록 A 용어집](#tnt-glossary)의 이름 하나로만 씁니다. 본문에서 연결된 용어를 누르면 해당 설명으로 이동합니다. 기술 용어는 [부록 B.5 구현 용어](#tnt-implementation)에서 볼 수 있습니다.

---

## 0장. 개요

### 0.1 서비스 범위

**배포 위치**: 중앙 서비스. tenant는 모든 [지자체](#tnt-tenant)의 번호, 기본 정보, 상태와 [작업 이력](#tnt-official-records)을 관리합니다. 지역 서비스는 각자 배포된 [지자체](#tnt-tenant)의 업무를 처리합니다.

**맡는 것**
- [지자체](#tnt-tenant) 등록, 번호 부여, 지역 서비스 배포 요청과 결과 반영
- 배포 완료 후 [중앙 MASTER](#tnt-central-roles)의 [지자체 MASTER](#tnt-tenant-master) 발급 요청과 결과 기록
- 준비 전환, [활성화·재개 요청](#tnt-activation-request)의 [점검](#tnt-readiness-check)과 처리, [운영 중지](#tnt-tenant-status), [운영 종료](#tnt-tenant-status), [정리 확인](#tnt-cleanup)
- 관리자용 [지자체](#tnt-tenant)·요청 조회, 시민 앱의 [선택 목록](#tnt-selection-list)과 [지도용 목록](#tnt-map-list)
- [Redis](#tnt-redis) 상태 갱신·복구, 다른 서비스의 최신 상태 확인과 기본 정보 대조 지원, 후속 처리를 위한 [이벤트](#tnt-events-notifications) 발행

**맡지 않는 것**

| 대상 | 맡는 곳 |
|---|---|
| [지자체 MASTER](#tnt-tenant-master)·[지자체 GENERAL](#tnt-tenant-general)·[배송기사](#tnt-delivery-driver) 계정, 비밀번호, [임시 비밀번호](#tnt-temp-password) 재발급, [지자체 MASTER](#tnt-tenant-master) 교체, [운영 종료](#tnt-tenant-status) 때 계정 중지 | account |
| 운영 정책·이용권 상품, [지자체](#tnt-tenant) 생성 때 기본 정책 최초 생성 | policy |
| [데이터셋](#tnt-dataset) 수집·접수·검증·반영, 기존 기관 앱의 마감 명단·[종료 확정본](#tnt-final-snapshot) 검증, 계정 사전 등록과 회원 이관 | integration |
| 대여소·[고정 비콘](#tnt-fixed-beacon)·자전거 등록과 관리 | station, bike |
| 대여·반납, [운영 종료](#tnt-tenant-status) [지자체](#tnt-tenant)의 이용 내역 조회 | rental |
| 이용권 구매·미납, 결제 | billing, payment |
| 정산, 통계, 마일리지 | settlement, statistics, mileage |
| 사람에게 보내는 [알림](#tnt-events-notifications) 발송 | notification |
| 지역 서비스 배포·연결 확인, 복구, 자원 철거 | 인프라 팀 |
| 지역별 요청 전달 | [gateway](#tnt-gateway) |
| [현장 작업](#tnt-field-task) 정리, 신고 정리 | field-ops, report |
| 전국 지자체 목록 표시와 선택한 한 지역의 대여소·재고 조회 | 시민 앱, 지역 station |

- [중앙](#tnt-central)(행정안전부)은 [지자체](#tnt-tenant)로 두지 않습니다. [중앙 관리자](#tnt-central-admin)는 역할로만 구분합니다
- [공문](#tnt-official-records) 접수와 [지자체](#tnt-tenant)와의 협의는 시스템 밖([온나라](#tnt-onnara))에서 끝납니다. tenant는 [공문](#tnt-official-records) 문서번호와 접수일만 기록합니다. 본문의 '[공문](#tnt-official-records)을 붙인다'는 이 두 값을 그 작업의 [작업 이력](#tnt-official-records)에 남긴다는 뜻입니다
- 모든 [지자체](#tnt-tenant)는 [데이터셋](#tnt-dataset)으로 운영을 시작하는 [가상 지자체](#tnt-virtual-tenant)입니다
- 등록·발급·활성화는 서로 다른 작업입니다. 지역 서비스가 배포돼도 [최초 비밀번호 변경](#tnt-first-password-change)과 활성화 절차를 거쳐야 시민이 이용할 수 있습니다.

### 0.2 주요 데이터

괄호는 그 항목을 쓰는 기능입니다(F-TNT- 뒤 번호, S는 공통 흐름). [판정값](#tnt-decision-flags), [대기 요청](#tnt-pending-request) 여부와 가능한 작업은 원본을 기준으로 계산합니다.

| 데이터 | 뜻 | 주요 항목(쓰는 기능) |
|---|---|---|
| [지자체](#tnt-tenant) | 서비스에 등록한 한 [지자체](#tnt-tenant)의 운영 기록 | [지자체 번호](#tnt-tenant-number)·등록 시각(01), 이름·[지도 영역](#tnt-map-bounds)(01·07·10), [공식 지자체 코드](#tnt-official-code)(01·07), [지자체 상태](#tnt-tenant-status)(01·04·11·19), [상태 사유](#tnt-status-reason)(04·19), 종료 유형·[운영 종료](#tnt-tenant-status) 시각(14·19), [정리 완료](#tnt-cleanup) 시각(12·19), [기준 버전](#tnt-baseline-version)(05·06·07·08·16), [상태 변경 번호](#tnt-status-change-number)(01·04·05·06·11·12·13·14·18~20), [정보 변경 번호](#tnt-info-change-number)(01·07·15) |
| [운영 변경 예정](#tnt-plan) | 지자체별 유효한 중지 또는 종료 예약 한 건 | 대상 상태·적용 시각·사유·공문·요청자·교체 또는 취소 대상 번호(05·06·08·14·19) |
| [적용 이력](#tnt-applied) | 중앙 tenant가 지자체 번호별로 유지하는 실제 상태 변경 기록 | 지자체 번호·직전 및 현재 적용 번호·실제 적용 시각·상태(01·04·11·12·14·18·19). 처음으로 활성이 된 적용의 실제 적용 시각이 [서비스 개시 시각](#tnt-service-start)(04·14) |
| 사본 저장 확인 | 지역 rental이 EV-RNT-13으로 회신한 사본 저장 여부 | 지자체 번호·상태 변경 번호·회신 여부(20) |
| 지역 서비스 배포 | 해당 번호로 요청한 배포, 처리 결과와 장애 해소·중단 기록 | [지자체 번호](#tnt-tenant-number)·[배포 작업](#tnt-deployment-job)·[배포 상태](#tnt-deployment)(01·08·16·17·19), 결과 확인 시각과 실패 사유(08·17), 작업별 첫 통지에 담긴 장애 해소 시각(17)과 중단 요청 시각(17·19) |
| 철거 전 계정 검증 | 원래 지역의 실제 종료 건별 인수·안내 명단 대조 결과 | 기관·이관 번호, 인수 건수, 명단 버전·건수, 두 검증 결과와 증빙 참조(12). 회원 원문·요청 번호 목록 제외 |
| 철거 전 이관 결과 증빙 | 원래 지역·실제 종료 건의 이용권, 과거 대여, 마일리지 이관·정정, 기존 서비스 결제 이관의 마지막 조회 결과 | 업무별 검증 시도·시각·결과와 증빙 참조(12). 계정 인수·안내 명단과 분리. 운영 종료로 닫힌 ‘미전송 종료’는 건수만 증빙에 기록(D-TNT-56) |
| 배포 중단 시도 | 배포 작업의 요청별 최초 회신 | 작업 번호·요청 이벤트 번호·요청 시각·결과·사유·확인 시각(19) |
| 중앙 rental 인수 검증 확인 | 실제 종료 건별 마지막 정상 확인과 최근 갱신 상태 | 검증 차수·건수·권한별 결과·전환·무효화, 현재 회원 연결과 시민 조회 가능 여부, 확인 시각(12) |
| Gateway 검증 증빙 | 실제 종료 건·증빙 번호별 검증과 무효화 | 지자체·종료 적용 번호·유형·차수(미배포 제외)·독립 관측과 미배포 참조·증빙 번호·두 Pod 결과·최종 확인 시각·무효화 사유와 시각(12) |
| 철거 승인 이력 | 같은 철거 작업의 최초 승인과 재승인 | 작업 번호·증빙 참조·승인 순서와 시각(12) |
| 대표 계정 발급 | tenant가 확인한 [지자체 MASTER](#tnt-tenant-master) 발급 결과 | [지자체 번호](#tnt-tenant-number)·[발급 상태](#tnt-issuance-status)(01·08·11·16) |
| [활성화·재개 요청](#tnt-activation-request) | [지자체 MASTER](#tnt-tenant-master)가 활성을 요청한 기록과 처리 결과. 동시에 대기할 수 있는 요청은 [지자체](#tnt-tenant)당 최대 1건 | 요청 번호(03), [지자체 번호](#tnt-tenant-number)(03), 종류(03), 요청 상태(03·04·19), 요청 사유(03), [제출 때 점검](#tnt-request-checks) 결과(03, 최초 활성화 시 전환 준비 결과·사유 포함), 제출과 수락 각각의 정책 원본 차수·확정 버전(전환 지역 최초 활성화, 03·04·08·09), 요청자(03), 제출 시각(03), 처리자(03·04·19), 처리 시각(03·04·19), 반려 사유(04) |
| [작업 이력](#tnt-official-records) | [지자체](#tnt-tenant)에 대한 작업 기록. 상세 화면에 보이고 [감사 기록](#tnt-audit-log)과 이어짐 | [지자체 번호](#tnt-tenant-number), 작업, 이전 값·새 값, 사유, [공문](#tnt-official-records), 처리 주체, 시각(01·03~07·11·12·15·16·17·19·20), 철거 작업 번호·완료 확인 시각(12·15, 안) |
| [공문](#tnt-official-records) | 작업의 근거가 된 [공문](#tnt-official-records). [작업 이력](#tnt-official-records) 한 건에 딸림 | 문서번호, 접수일(01·04~07) |

- **상태 사유**: [운영 중지](#tnt-tenant-status)·[운영 종료](#tnt-tenant-status)의 사유와 처리 역할. 활성으로 바뀌면 비움
- **종료 유형**: 준비 전환 이력이 없으면 [등록 취소](#tnt-cancel-registration), 있으면 일반 [운영 종료](#tnt-tenant-status). 둘 다 [지자체 상태](#tnt-tenant-status)는 [운영 종료](#tnt-tenant-status)
- **서비스 개시 시각**은 F-TNT-04의 최초 활성화 수락이 실제로 적용된 시각입니다. 따로 저장하지 않고 [적용 이력](#tnt-applied)에서 처음으로 활성이 된 적용의 실제 적용 시각을 씁니다. 재개로 다시 활성이 돼도 바뀌지 않습니다(D-TNT-55).
- **운영 종료 시각**은 F-TNT-19가 종료를 실제로 확정한 시각입니다. 예약 접수·정리 완료 시각과 기존 기관 앱의 서비스 종료일을 구분합니다.
- **지도 영역**: 대여소를 포함하는 남서·북동 좌표. 선택한 [지자체](#tnt-tenant)로 지도를 이동하는 데 사용(F-TNT-10)
- **정리 완료 시각**: F-TNT-12의 확인을 마친 시각. 철거 시각과 구분
- **작업 이력**: 등록, 배포 요청·결과, 발급·재요청, 준비 전환, 요청 제출·취소·수락·반려·무효, 중지·종료 예정 등록·교체·취소와 적용 확정, [정리 완료](#tnt-cleanup), 정보 수정을 기록합니다. 준비 전환과 최초 활성화 이력은 해당 [지자체 번호](#tnt-tenant-number)의 [작업 이력](#tnt-official-records)에서 확인합니다.

### 0.3 상태

**지자체 상태**

| 상태 | 뜻 |
|---|---|
| [등록 대기](#tnt-tenant-status) | 등록 후 배포와 계정 발급을 거쳐 F-TNT-11이 [최초 비밀번호 변경](#tnt-first-password-change) [이벤트](#tnt-events-notifications)를 처리하기 전까지 |
| 준비 | [지자체 MASTER](#tnt-tenant-master)가 정책·[자산](#tnt-assets)·계정을 준비하는 중. 시민에게 보이지 않음 |
| 활성 | 시민 앱에서 대여소 조회, 이용권 구매, 대여를 할 수 있음 |
| [운영 중지](#tnt-tenant-status) | 신규 이용을 잠시 막음. 진행 중 대여의 반납, 미납 결제, 환불, 정산은 계속 |
| [운영 종료](#tnt-tenant-status) | 해당 번호의 운영이 끝남. 기존 대여의 반납, 미납 결제, 환불, 정산은 계속함. [정리 완료](#tnt-cleanup) 후 새 번호로 등록 가능 |

| 전환 | 누가 | 기능 |
|---|---|---|
| (없음) → [등록 대기](#tnt-tenant-status) | [중앙 MASTER](#tnt-central-roles) | F-TNT-01 |
| [등록 대기](#tnt-tenant-status) → 준비 | 시스템이 해당 [지자체 MASTER](#tnt-tenant-master)의 [최초 비밀번호 변경](#tnt-first-password-change) [이벤트](#tnt-events-notifications)를 처리한 때 | F-TNT-11 |
| 준비 → 활성, [운영 중지](#tnt-tenant-status) → 활성 | [지자체 MASTER](#tnt-tenant-master) 요청 → [중앙 MASTER](#tnt-central-roles) 수락 | F-TNT-03, F-TNT-04 |
| 활성 → [운영 중지](#tnt-tenant-status) | [지자체 MASTER](#tnt-tenant-master), [중앙 MASTER](#tnt-central-roles) 예약 → 시스템 적용 | F-TNT-05·19 |
| [등록 대기](#tnt-tenant-status)·준비·활성·[운영 중지](#tnt-tenant-status) → [운영 종료](#tnt-tenant-status) | [중앙 MASTER](#tnt-central-roles) 예약 → 시스템 적용 | F-TNT-06·19 |

예정 등록·교체·취소는 현재 상태를 바꾸지 않습니다. 아래 전이는 적용이 확정된 시점입니다. [등록 취소](#tnt-cancel-registration)는 준비 이력 없이 **종료를 적용**한 결과이며, 종료 예정 자체를 취소하면 기존 상태를 유지합니다.

```mermaid
stateDiagram-v2
    state "등록 대기" as P
    state "준비" as R
    state "활성" as A
    state "운영 중지" as S
    state "운영 종료" as T
    [*] --> P: 지자체 등록(F-TNT-01)
    P --> R: 최초 비밀번호 변경 이벤트 처리(F-TNT-11)
    R --> A: 활성화 요청·수락(F-TNT-03·04)
    A --> S: 운영 중지(F-TNT-19)
    S --> A: 재개 요청·수락(F-TNT-03·04)
    P --> T: 등록 취소 및 즉시 정리 완료(F-TNT-19·12)
    R --> T: 운영 종료(F-TNT-19)
    A --> T: 운영 종료(F-TNT-19)
    S --> T: 운영 종료(F-TNT-19)
```

**활성화·재개 요청 상태**

| 상태 | 뜻 |
|---|---|
| 대기 | 제출됐고 아직 처리되지 않음 |
| 수락 | [중앙 MASTER](#tnt-central-roles)가 수락해 [지자체](#tnt-tenant)가 활성이 됨 |
| 반려 | [중앙 MASTER](#tnt-central-roles)가 반려함 |
| 취소 | [지자체 MASTER](#tnt-tenant-master)가 거둠 |
| 무효 | 대기 중에 [지자체](#tnt-tenant)가 [운영 종료](#tnt-tenant-status)됨 |

```mermaid
stateDiagram-v2
    state "대기" as W
    state "수락" as Y
    state "반려" as N
    state "취소" as C
    state "무효" as X
    [*] --> W: 제출(F-TNT-03)
    W --> Y: 수락(F-TNT-04)
    W --> N: 반려(F-TNT-04)
    W --> C: 취소(F-TNT-03)
    W --> X: 운영 종료(F-TNT-19)
```

**배포 상태(안)**

| 상태 | 판단 기준 | 발급 |
|---|---|---|
| [결과 대기](#tnt-deployment) | 배포를 요청했고 유효한 결과를 아직 확인하지 못함 | 보류 |
| 실패 | 현재 [배포 작업](#tnt-deployment-job)의 실패를 확인함 | 보류 |
| 완료 | 해당 번호의 정상 실행과 연결을 확인함 | [등록 대기](#tnt-tenant-status)에서 [발급 상태](#tnt-issuance-status)에 따라 허용 |

```mermaid
stateDiagram-v2
    state "결과 대기" as W
    state "실패" as F
    state "완료" as C
    [*] --> W: 배포 요청(F-TNT-01)
    W --> F: 실패 확인(F-TNT-17)
    W --> C: 성공 확인(F-TNT-17)
    F --> W: 같은 작업의 실패와 장애 해소를 모두 확인하고 차단 사유가 없을 때만 새 작업 요청(F-TNT-17)
```

[운영 종료](#tnt-tenant-status) 시 배포 이력은 보존하되 발급을 차단합니다. 결과 통지가 늦어져도 종료된 [지자체](#tnt-tenant)를 다시 열지 않습니다.

**발급 상태**

| 상태 | 뜻 | [등록 대기](#tnt-tenant-status)·배포 완료 시 [중앙 MASTER](#tnt-central-roles)의 다음 작업 |
|---|---|---|
| [미발급](#tnt-issuance-status) | 아직 요청하지 않았거나 최초 요청이 명확히 거절됨 | 담당자 이름을 확인하고 발급 |
| [발급 결과 미확인](#tnt-issuance-status) | 발급을 요청했지만 계정 생성 여부를 알 수 없음 | 발급 결과 확인 및 재요청 |
| [발급됨](#tnt-issuance-status) | 신규 생성, 기존 계정 또는 [최초 비밀번호 변경](#tnt-first-password-change)을 확인함 | 필요하면 account에서 [임시 비밀번호](#tnt-temp-password) 재발급 |

```mermaid
stateDiagram-v2
    state "미발급" as N
    state "발급 결과 미확인" as U
    state "발급됨" as Y
    [*] --> N: 등록(F-TNT-01)
    N --> U: 결과 불명(F-TNT-16)
    N --> Y: 발급 확인(F-TNT-16) 또는 최초 변경 확인(F-TNT-11)
    U --> Y: 재요청으로 확인(F-TNT-16) 또는 최초 변경 확인(F-TNT-11)
    U --> U: 재요청 결과도 불명(F-TNT-16)
```

[발급 상태](#tnt-issuance-status)는 발급 사실만 나타냅니다. 계정의 현재 사용 가능 여부는 account가 관리합니다. 상세 조회 실패로 [발급 상태](#tnt-issuance-status)를 변경하지 않습니다.

### 0.4 업무 규칙

**R-TNT-01 지자체 상태별 판정값**

tenant가 원본에서 아래 7개 [판정값](#tnt-decision-flags)을 계산합니다. F-TNT-10의 목록, F-TNT-13의 [Redis](#tnt-redis) 갱신, F-TNT-14의 최신 상태 확인에 아래 표를 적용합니다. 단, F-TNT-14는 자산 등록 가능 여부에 적용 시각이 지난 유효한 종료 예정도 반영합니다. [운영 종료](#tnt-tenant-status) 시 지도 노출에는 해당 번호의 최초 활성화 이력과 [정리 완료](#tnt-cleanup) 여부도 사용합니다.

| [판정값](#tnt-decision-flags) | 쓰는 곳 | [등록 대기](#tnt-tenant-status) | 준비 | 활성 | [운영 중지](#tnt-tenant-status) | [운영 종료](#tnt-tenant-status) |
|---|---|---|---|---|---|---|
| [선택 목록](#tnt-selection-list) 노출 | tenant(F-TNT-10), policy(신규 정책 동의 대상) | 아니오 | 아니오 | 예 | 아니오 | 아니오 |
| 지도 노출 | tenant(F-TNT-10), station | 아니오 | 아니오 | 예 | 예(반납만 가능) | 활성화 이력이 있고 [정리 완료](#tnt-cleanup) 전일 때만 예(반납만 가능) |
| 이용권 구매 가능 | billing | 아니오 | 아니오 | 예 | 아니오 | 아니오 |
| 대여 시작 가능 | rental | 아니오 | 아니오 | 예 | 아니오 | 아니오 |
| 정책 저장 가능(정책·상품 등록·변경·취소) | policy | 아니오 | 예 | 예 | 예 | 아니오 |
| 계정 관리 가능([지자체 GENERAL](#tnt-tenant-general)·[배송기사](#tnt-delivery-driver) 발급·수정·재개·재발급, 직접 중지 제외) | account | 아니오 | 예 | 예 | 예 | 아니오 |
| [자산](#tnt-assets) 등록 가능([데이터셋](#tnt-dataset)·비콘 파일 접수, 대여소·자전거·[고정 비콘](#tnt-fixed-beacon) 등록) | integration, station, bike | 아니오 | 예 | 예 | 예 | 아니오 |

- 지도 노출과 개별 대여소의 반납 가능 여부를 구분합니다. [운영 중지](#tnt-tenant-status)·[운영 종료](#tnt-tenant-status)로 대여소 자체의 반납 조건을 바꾸지 않습니다.
- 반납·임시잠금 해제·미납 결제는 [지자체 상태](#tnt-tenant-status)를 확인하지 않습니다. 환불·정산도 계속합니다. [배송기사](#tnt-delivery-driver)의 [현장 작업](#tnt-field-task)은 [배송기사](#tnt-delivery-driver) 인증 범위에서 처리하며 준비 단계에서 첫 거치가 가능합니다.
- 대여 사전 조회·승인은 지역 rental이, 이용권 화면 안내·주문 생성은 billing이 각자 보관한 사본으로 [최종 판정](#tnt-final-decision)합니다. 유효한 중지·종료 [예정](#tnt-plan)의 적용 시각부터 새 대여와 주문을 막습니다. 종료 예정 시각부터는 F-TNT-14의 자산 등록 가능 판정도 ‘아니오’입니다. 그 전에 승인한 대여와 생성한 주문은 유지합니다(공통 설계 8장).
- [등록 대기](#tnt-tenant-status)의 [지자체 MASTER](#tnt-tenant-master) 최초 발급·재요청은 F-TNT-16에서 별도로 판단합니다. 준비 전환 전후의 관리 권한은 F-TNT-11을 따릅니다.

**R-TNT-02 점검 항목**

최초 활성화와 재개 모두 공통 5개 항목을 점검합니다. 최초 활성화 때는 지역 integration에 전환 대상 여부도 확인합니다. 전환 지역은 [이관 준비 완료](#tnt-migration-ready)를 포함한 6개 항목이 모두 필수입니다. ‘대상 없음’이 명시된 경우에만 6번째 항목을 제외합니다(S1, D-TNT-42). 6번째 항목은 제출 때와 수락 때 요구 수준이 다릅니다(D-TNT-54).

기존 서비스의 정책을 옮기는 경우 운영 정책 항목 안에서 최신 이관 확정도 확인합니다. 운영 정책과 판매 상품은 계속 별도로 판정합니다. 이관 초안은 준비 단계에 처리하며, 회원별 권리 저장(이용권·마일리지·대여 이력)과 첫 로그인은 활성화 점검에 포함하지 않습니다.

| 항목 | 기준 | 준비하는 사람 | 묻는 곳 |
|---|---|---|---|
| 운영 정책 | 시행 중인 운영 정책이 있음. 전환 지역 최초 활성화는 최신 이관 차수 확정도 필수 | [지자체 MASTER](#tnt-tenant-master) | policy F-POL-10 |
| 이용권 상품 | 판매 중인 이용권 상품이 1~20개 | [지자체 MASTER](#tnt-tenant-master) | policy F-POL-10 |
| 대여소 | [고정 비콘](#tnt-fixed-beacon)이 현재 1개 이상 설치된 운영 대여소가 1곳 이상 | [지자체 MASTER](#tnt-tenant-master)(대여소 등록과 비콘 설치 매핑 제출) | station F-STN-07 |
| 자전거 | 위 대여소 중 [대여 가능 자전거](#tnt-available-bike)가 1대 이상인 곳이 1곳 이상 | [지자체 MASTER](#tnt-tenant-master)(자전거 등록), [배송기사](#tnt-delivery-driver)(대여소에 거치) | station F-STN-07(rental의 대여소별 재고 사본) |
| [배송기사](#tnt-delivery-driver) | 해당 [지자체](#tnt-tenant)의 사용 중인 [배송기사](#tnt-delivery-driver) 계정이 1개 이상 | [지자체 MASTER](#tnt-tenant-master) | account F-ACC-22 |
| [이관 준비 완료](#tnt-migration-ready)(전환 지역의 최초 활성화에 필수) | 제출 때는 계정 사전 등록 완료까지, 수락 때는 계정 등록·종료 요청 결과 수신·권리 자료 검증과 보관까지(확정, S1·D-TNT-54) | 기존 기관(마감 명단·[종료 확정본](#tnt-final-snapshot) 제공), integration(검증·계정 등록 요청·보관) | integration F-ITG-08 |

station은 비콘이 설치된 운영 대여소 수와 그중 [대여 가능 자전거](#tnt-available-bike)가 있는 대여소 수를 반환합니다. 한 곳에 [고정 비콘](#tnt-fixed-beacon)이 여러 개여도 한 곳으로 셉니다. tenant는 첫 번째 수로 반납 준비를, 두 번째 수로 자전거 준비를 각각 판정합니다. 별도의 반납 준비 여부 값은 받지 않습니다.

| 항목 | 실제로 세는 것 | 미충족 예 | 충족 예 |
|---|---|---|---|
| 대여소 | [고정 비콘](#tnt-fixed-beacon)이 설치된 운영 대여소 수 | 운영 중이지만 비콘을 설치한 곳이 0곳 | 운영 중인 한 곳에 비콘 2개 설치 → 1곳 |
| 자전거 | 위 대여소 중 시민이 지금 빌릴 수 있는 자전거가 있는 곳의 수 | 비콘을 설치한 운영 대여소 1곳에 [대여 가능 자전거](#tnt-available-bike)가 0대면 대여소만 충족 | 그곳에 1대를 거치해 바로 빌릴 수 있으면 두 항목 모두 충족 |
| [배송기사](#tnt-delivery-driver) | 해당 번호에 소속된 사용 중인 [배송기사](#tnt-delivery-driver) 계정 수 | 발급한 2개가 모두 중지돼 0개 | 근무 시작 전이라도 사용 중인 계정이 1개 |

- 비콘이 설치된 운영 대여소의 재고를 모두 확인해 대여 가능한 지점이 0곳이면 자전거 항목은 미충족입니다. 대여 가능한 지점을 1곳도 확인하지 못했고 재고 누락이나 갱신 지연이 있으면 자전거 항목만 확인 불가입니다. 대여 가능한 지점을 이미 1곳 이상 확인했다면 다른 지점의 지연과 관계없이 충족입니다. 비콘이 설치된 운영 대여소 자체를 집계할 수 없을 때는 두 항목 모두 확인 불가입니다(F-STN-07 E1).
- 적용 항목마다 충족 / 미충족 / 확인 불가로 판정합니다. 5초 안에 응답이 없거나 집계에 실패하면 해당 항목은 확인 불가입니다. 대상 [지자체](#tnt-tenant)를 찾지 못한 경우도 같습니다(예를 들어 account가 해당 번호를 모르면 [배송기사](#tnt-delivery-driver) 0명으로 처리하지 않음, F-ACC-22). 미충족이나 확인 불가가 하나라도 있으면 전체는 미통과입니다.
- [점검](#tnt-readiness-check) 통과는 '기술적으로 준비됨'이라는 뜻입니다. 활성으로 바꾸는 것은 [중앙 MASTER](#tnt-central-roles)의 수락입니다

**R-TNT-03 역할별 허용 작업**

| 작업 | [중앙 MASTER](#tnt-central-roles) | [중앙 GENERAL](#tnt-central-roles) | [지자체 MASTER](#tnt-tenant-master) | [지자체 GENERAL](#tnt-tenant-general) | [ROOT](#tnt-root) | 시민(비로그인 포함) |
|---|---|---|---|---|---|---|
| [지자체](#tnt-tenant) 등록, [지자체 MASTER](#tnt-tenant-master) 발급·재요청, [운영 종료](#tnt-tenant-status), 정보 수정 | 예 | 아니오 | 아니오 | 아니오 | 아니오 | 아니오 |
| 요청 수락·반려 | 예 | 아니오 | 아니오 | 아니오 | 아니오 | 아니오 |
| [운영 중지](#tnt-tenant-status) | 예(모든 [지자체](#tnt-tenant)) | 아니오 | 예([소속 지자체](#tnt-home-tenant)) | 아니오 | 아니오 | 아니오 |
| 요청 제출·취소, 미리 [점검](#tnt-readiness-check) | 아니오 | 아니오 | 예([소속 지자체](#tnt-home-tenant)) | 아니오 | 아니오 | 아니오 |
| [지자체](#tnt-tenant) 목록 | 예 | 예 | 아니오 | 아니오 | 아니오 | 아니오 |
| [지자체](#tnt-tenant) 상세, 요청 목록·상세 | 예 | 예 | 예([소속 지자체](#tnt-home-tenant)) | 예([소속 지자체](#tnt-home-tenant)) | 아니오 | 아니오 |
| [지자체](#tnt-tenant) [선택 목록](#tnt-selection-list)·[지도용 목록](#tnt-map-list) | 예 | 예 | 예 | 예 | 예 | 예 |

- [지자체 관리자](#tnt-tenant-admin)에게는 [소속 지자체](#tnt-home-tenant)의 관리 정보만 제공합니다. [지자체 MASTER](#tnt-tenant-master)가 업무를 시작할 수 있는 시점은 F-TNT-11을 따릅니다.
- [지자체 관리자](#tnt-tenant-admin) 중에서는 [지자체 MASTER](#tnt-tenant-master)만 하는 작업: [활성화·재개 요청](#tnt-activation-request), [운영 중지](#tnt-tenant-status)(위 표), [지자체 GENERAL](#tnt-tenant-general) 생성, [배송기사](#tnt-delivery-driver) 계정 발급·관리(account), 자동 접수 결과 확인, 자산 등록·회원 이관 예외 확인과 정정 근거 등록(integration F-ITG-02·12). 그 밖의 [지자체](#tnt-tenant) 업무는 [지자체 GENERAL](#tnt-tenant-general)도 합니다
- 준비 전환 시 지역 integration이 [데이터셋](#tnt-dataset)·비콘 파일을 자동 수집·접수하고 재시도합니다. 지자체 MASTER가 파일을 직접 제출하거나 재개하지 않습니다(공통 설계 1.1, D-ITG-23).
- 운영 종료 확정 후 중앙 MASTER가 운송 중 자전거의 인계 증빙을 확인하고 남은 신고를 처리합니다(F-TNT-06).
- [ROOT](#tnt-root)는 인프라 복구와 [운영 경보](#tnt-ops-notification) 확인을 담당합니다. tenant에서 직접 등록·배포 완료 처리·계정 발급을 할 수 없습니다.

**R-TNT-04 지자체 번호**
- [지자체 번호](#tnt-tenant-number)는 001~999를 등록 순서대로 부여합니다. 899 발급 시 잔여 100개로 [ROOT](#tnt-root) 경보를 요청하고(안), 999까지 발급하면 추가 등록을 거절합니다. 000은 쓰지 않습니다. [자전거 식별번호](#tnt-bike-id)와 대여 번호의 앞 3자리입니다. 이름이나 [공식 지자체 코드](#tnt-official-code)가 바뀌어도 번호는 유지합니다.
- [등록 취소](#tnt-cancel-registration)나 [운영 종료](#tnt-tenant-status) 후에도 발급한 번호는 재사용하지 않습니다. [정리 완료](#tnt-cleanup) 후 같은 행정기관이 등록하면 새 번호를 부여합니다. 철거 완료를 기다리지 않으며 이전 번호와 자동 연결하거나 계정·정책·[자산](#tnt-assets)을 승계하지 않습니다.

| 가람시 001의 상황 | 처리 | [지자체 번호](#tnt-tenant-number)와 계정 |
|---|---|---|
| [운영 중지](#tnt-tenant-status) 후 [재개 요청](#tnt-activation-request) 수락 | F-TNT-03·04 | 001과 기존 계정 유지 |
| [운영 종료](#tnt-tenant-status) 후 정리 중 | 신규 등록 보류 | 001의 남은 업무 정리 |
| [정리 완료](#tnt-cleanup) 후 다시 등록 | F-TNT-01 | 예를 들어 015를 새로 부여하고 배포 후 F-TNT-16으로 발급 |

**R-TNT-05 변경 기록**
- [지자체](#tnt-tenant)를 바꾸거나 [활성화·재개 요청](#tnt-activation-request)을 처리하는 모든 작업은 [작업 이력](#tnt-official-records)을 자기 [DB](#tnt-db)에 남깁니다. 이 이력이 tenant의 [감사 기록](#tnt-audit-log)이고 [이벤트](#tnt-events-notifications)로 따로 보내지 않습니다
- [공문](#tnt-official-records)을 받는 작업은 [공문](#tnt-official-records)을 그 [작업 이력](#tnt-official-records)에 붙입니다
- 처리 주체는 사람이면 계정 번호와 역할, [이벤트](#tnt-events-notifications)·스케줄이면 시스템입니다

**R-TNT-06 변경 대상과 동시 수정 확인**
- 관리자가 지정한 대상 [지자체](#tnt-tenant)나 요청이 없으면 거절하고 대상을 다시 확인하도록 안내합니다.
- 관리자 웹은 F-TNT-08에서 받은 [기준 버전](#tnt-baseline-version)을 정보 수정·[운영 중지](#tnt-tenant-status)·[운영 종료](#tnt-tenant-status)·발급 요청에 자동으로 보냅니다. 먼저 저장한 변경이 있으면 덮어쓰지 않고 “다른 변경이 먼저 저장되었습니다. 최신 상세를 확인한 뒤 다시 시도해 주세요.”라고 안내합니다. 같은 관리자가 탭 두 개를 열었을 때도 적용합니다.

**R-TNT-07 이름과 공식 지자체 코드 중복 검사**

- 신규 등록 또는 이름·[공식 지자체 코드](#tnt-official-code) 수정 시 입력하거나 변경한 항목을 현재 대상 외의 기록과 대조합니다. [정리 완료](#tnt-cleanup) 전인 다른 기록과 이름 또는 [공식 지자체 코드](#tnt-official-code)가 하나라도 같으면 거절합니다. [정리 완료](#tnt-cleanup) 기록과도 일치할 때 이 거절이 우선합니다.
- [정리 완료](#tnt-cleanup) 기록만 일치하면 기존 번호·이름·[공식 지자체 코드](#tnt-official-code)와 입력값을 대조해 보여 줍니다. [중앙 MASTER](#tnt-central-roles)가 등록 [공문](#tnt-official-records) 또는 수정 근거와 비교해 확인하고 저장합니다. 저장 직전 다시 검사하고 비교 대상이 바뀌면 새 결과를 확인합니다.

**R-TNT-08 중지·종료 예정과 적용**

아래 협의안은 구현·시험 기준으로 사용합니다. 운영 기준은 5.2에서 협의합니다.

- **동시 예약과 관리 권한(제안)** · 지자체마다 유효한 [예정](#tnt-plan)은 한 건만 둡니다. 해당 중지·종료를 예약할 권한이 있는 관리자가 같은 종류의 예정을 교체·취소할 때 기존 예약 번호와 기준 버전을 함께 확인합니다. 다른 종류로 바꾸려면 기존 예정을 취소한 뒤 새로 등록합니다.
- **운영 협의안** · 중앙 MASTER는 사유와 공문 근거를 남기고 지자체가 등록한 중지 예정도 변경할 수 있다. 지자체 MASTER는 자기 지역의 지자체 MASTER가 등록한 중지 예정만 교체·취소한다. 중앙 조치를 지역에서 해제할 수 없도록 현재 예약의 등록 주체를 확인한다. 종료 예정은 중앙 전용이다.
- ‘즉시’는 서버 접수 시각에서 30초 뒤입니다. 시각 지정과 교체도 접수부터 최소 30초를 둡니다(안). 더 이른 시각은 거절하고 가장 빠른 시각을 안내합니다. 기존 적용 시각 **전**에 저장을 마친 교체·취소만 인정합니다. 교체는 한 번에 처리하며 기존 시각에는 실행하지 않습니다.
- 예약 번호는 그 예약을 등록하거나 교체한 변경 번호입니다. 예약만으로 현재 상태·현재 적용 번호·대기 요청·계정·정책을 바꾸지 않습니다. 적용 시각에는 F-TNT-19가 유효한 예약만 확정합니다. 활성화·재개는 F-TNT-04 수락 시 바로 적용합니다.
- [상태 변경 번호](#tnt-status-change-number)는 지자체마다 1부터 시작합니다. 예정 등록·교체·취소와 실제 적용 때마다 최신 변경 번호를 올리고, 실제 상태가 바뀔 때만 그 번호를 현재 적용 번호로 기록합니다. 정리 완료로 지도 판정만 바뀌면 최신 변경 번호만 올립니다. 재전송·재조회는 번호를 올리지 않습니다. 정보 변경 번호와 화면의 기준 버전은 별개입니다.

| 예시 | 현재 상태 | 유효한 예정 | 현재 적용 번호 | 최신 변경 번호 |
|---|---|---|---|---|
| 활성 확정 | 활성 | 없음 | 10 | 10 |
| 종료 예약 | 활성 | 14시 종료 | 10 | 11 |
| 시각 교체 | 활성 | 15시 종료 | 10 | 12 |
| 15시 종료 확정 | 운영 종료 | 없음 | 13 | 13 |
| 정리 완료로 지도에서 제외 | 운영 종료 | 없음 | 13 | 14 |


### 0.5 기준값

| 값 | 기준 | 기능 |
|---|---|---|
| [지자체 번호](#tnt-tenant-number) | 누적 999건. 잔여 100개 최초 도달 시 [ROOT](#tnt-root) 경보(안) | F-TNT-01 |
| [점검](#tnt-readiness-check) 응답 대기 | 최초 활성화의 전환 준비 조회를 포함해 항목별 5초, 전체 6초 이내 | S1 |
| 전환 지역 서비스 개시 목표 | 기존 서비스 거래 마감(종료일 22:00(안)) 다음 날 04:00(안). 자동 적용은 없고 [중앙 MASTER](#tnt-central-roles)가 수락한 시각에 개시한다. 그때까지 이관 준비 완료가 아니면 개시를 미룸. 미뤄도 tenant는 알림을 만들지 않음 | F-TNT-04, D-TNT-54·57 |
| 중지·종료 최소 대기 | 접수 후 30초(안). 직접 지정·교체 포함. 전달 보장 시간과 구분 | F-TNT-05·06·19 |
| 상태 사본 대조 | rental·billing·mileage·statistics·prediction·field-ops·report·bike·station·integration·account·policy가 하루 1회 대조. statistics·field-ops·mileage는 빠진 [적용 이력](#tnt-applied)만 추가 조회 | F-TNT-14·18 |
| 정책 종료 대조 | policy가 종료 미확인 번호를 하루 한 번 대조하고 이상 시 즉시 확인 | F-TNT-14·15 |
| 심사·발급 가능 알림 | EV-TNT-04·05는 최초 요청부터 24시간 미만. 재시도는 최초 기한 유지 | F-TNT-03·04·17 |
| ROOT 경보(제안) | 미등록 번호·자동 복구 불가 확정 즉시, 잔여 100개 최초 도달 시, 유효한 예정은 적용 시각, 다른 변경은 최초 발행 후 5분까지 회신이 없을 때 | F-TNT-01·11·20 |
| 적용 확정 발행 시간 | 유효한 중지·종료 예정 시각부터 [Kafka](#tnt-kafka) 최초 발행 성공 확인까지 정상 환경 [p99](#tnt-p99) 5초 이내(안) | F-TNT-19, NF-TNT-09 |
| 지역 rental의 확정 지연 확인 | 적용 시각에서 5분(안) 경과 후 첫 점검에 확정·교체·취소가 모두 없으면 원본 확인 | F-TNT-14, F-RNT-28 |
| 중앙 rental 확인 기록 | 한국 날짜가 같고 마지막 정상 확인 후 10분 이내(경계 포함). 미래 시각은 보류 | F-TNT-12 정리 확인 |
| 철거 결과 재요청 대기 | 연동 시험에서 요청 후 30분(안). [EV-TNT-08](Tenant_API명세서.md#ev-tnt-08) 재전송은 직전 발송 성공부터 계산한다. 운영값은 실측 후 정한다. | F-TNT-12 정리 확인 |
| [정리 확인](#tnt-cleanup) | 등록 취소 확정 시 즉시, 준비 이력이 있으면 기본 매일 02:00(KST). 마감 증빙 재조회 시각은 별도 설정 | F-TNT-12·19 |
| [Redis](#tnt-redis) 반영 시간 | 정상 환경 [p99](#tnt-p99) 5초 이내(안) | F-TNT-13 |
| [Redis](#tnt-redis) 전체 갱신 주기 | 1분(안) | F-TNT-13 |
| [Redis](#tnt-redis) 지자체 상태 만료 시간 | 지자체별로 마지막 저장 또는 갱신부터 180초(안) | F-TNT-13 |
| 기본 정보 대조 주기 | 사본을 가진 서비스가 하루 1회 호출 | F-TNT-15 |

### 0.6 연동

공통 설계 7·8·10장 기준입니다. ☐는 상대 담당자의 확인이 남은 항목입니다. ☑는 해당 행에서 담당자가 확인한 범위에만 해당하며 추가 연동 제안은 포함하지 않습니다. 제안한 호출 범위와 배포·[알림](#tnt-events-notifications) 방식은 [5.2](#tnt-open)에서 협의합니다.

**보내는 이벤트**([Kafka](#tnt-kafka))

| ID | [이벤트](#tnt-events-notifications) | 발생 시점 | 받는 서비스 → 하는 일 | 상대 확인 |
|---|---|---|---|---|
| EV-TNT-01 | [지자체](#tnt-tenant) 생성 | F-TNT-01 등록 저장 후 | policy → 번호별 기본 정책 최초 1회 생성(F-POL-11), statistics → [지자체](#tnt-tenant) 추가 | ☑ |
| EV-TNT-02 | 지자체 상태 변경 | F-TNT-05·06 예정 등록·교체·취소, F-TNT-04·11·19 적용 확정 | 지역 rental → 대여 판정·안내, billing → 구매 판정·이용권 안내, account·policy → 준비·종료 처리, field-ops·report → 종료 정리, bike·station·integration → 아래 표, mileage → 적립 판정, statistics·field-ops → 활성 기간, prediction → 예측 대상 갱신 | ☑ |
| EV-TNT-03 | [지자체 이름](#tnt-tenant) 등 기본 정보 변경 | F-TNT-07 변경 저장 후. 이름 충돌 복구 시 원본을 유지한 정정본 발행(D-TNT-48) | policy·station·statistics·billing → [지자체 번호](#tnt-tenant-number)별 이름과 [정보 변경 번호](#tnt-info-change-number) 반영 | 변경 ☑ · 정정 ☑ |
| EV-TNT-04 | 관리자 [알림](#tnt-events-notifications) 요청 | F-TNT-03 제출, F-TNT-04 수락·반려 | notification → 제출은 [중앙 MASTER](#tnt-central-roles), 처리 결과는 해당 [지자체 MASTER](#tnt-tenant-master)의 관리자 [알림](#tnt-events-notifications)함에 전달 | ☑ |
| EV-TNT-05(공통 설계 제안) | 지자체 MASTER 발급 가능 | F-TNT-17 현재 배포의 최초 성공 확인과 보류 건 재검사 후 등록 대기·미발급 | notification → 중앙 MASTER 웹 알림함만. 지자체·배포 작업별 한 번, 최초 요청 후 24시간 | ☑ |
| EV-TNT-06 | 지역 서비스 배포·철거 요청 | F-TNT-01·17의 새 배포 작업 또는 F-TNT-12의 최초 철거 승인과 작업을 저장할 때 | 인프라 → 같은 작업 한 번만 실행 | ☑ |
| [EV-TNT-07](Tenant_API명세서.md#deployment-cancellation) | 배포 중단 요청 | F-TNT-19 등록 취소 시 현재 대기 중인 배포 차단 | 인프라 → 배포보다 먼저 도착해도 차단을 유지하고 요청별 최초 결과 회신 | 계약 ☑ · Tenant 발행 구현 · 실연동 ☐ |
| EV-TNT-08 | 철거 결과 재전송 요청 | F-TNT-12 결과 미수신 시 기존 철거 작업 지정 | 인프라 → 저장한 결과만 재전송 | Tenant 모의 검증, 실연동 전 |
| EV-COM-01 | 운영 경보 요청 | F-TNT-11 미등록 번호, F-TNT-01 번호 부족·F-TNT-20 저장 미확인·자동 복구 불가·정정본 반영 후 이름 충돌 재발 | notification → 원인당 한 번 ROOT 기본 운영 채널. 기본 채널 장애 시 긴급 건만 보조 채널로 전환(안) | 이름 재발 경보 ☑ · 보조 채널 ☐ |

**EV-TNT-02 지자체 상태 변경 전달 기준(공통 설계 8장)**

[지자체 번호](#tnt-tenant-number), 변경 종류, [상태 변경 번호](#tnt-status-change-number), 현재 적용 번호와 아래 내용을 보냅니다. 예정 등록·교체는 적용 시각 전에 보냅니다. 수신 서비스는 예정을 최신 변경 번호로, 현재 상태를 현재 적용 번호로 따로 비교해 각각 더 클 때만 반영합니다. 그래서 다음 예정보다 늦게 도착한 적용 확정도 버리지 않습니다.

| 변경 종류 | 전달할 내용 | 처리 |
|---|---|---|
| 예정 등록 | 예약 번호·예정 상태·해당 상태의 판정값 7개·적용 시각 | 해당 번호의 예약 저장 |
| 예정 교체 | 대체할 예약 번호·새 예약 번호·새 예정 상태·판정값·새 적용 시각 | 이전 예약을 새 예약으로 한 번에 교체 |
| 예정 취소 | 취소 대상 예약 번호·유지할 현재 상태와 판정값 | 해당 예약만 해제. 다음 예약을 지우지 않음 |
| 적용 확정 | 실제 상태·판정값·실제 적용 시각·직전 적용 번호, 예약 적용이면 그 예약 번호, 남은 유효 예정 | 확정한 상태와 이력 갱신. 종료는 실제 종료 시각 전달 |

- 예정 등록·교체·취소는 현재 상태를 바꾸지 않습니다. 지역 rental과 billing은 유효한 예정 시각부터 새 대여와 주문을 막습니다. 자산 등록은 F-TNT-14가 유효한 종료 예정 시각부터 제한합니다. 늦게 받은 교체·취소는 대상 예약만 바꾸거나 지우고 즉시 다시 판정합니다. 교체·취소만을 이유로 원본을 다시 조회하지 않습니다. 새 예정 시각이 이미 지났다면 차단을 유지합니다.
- 현재 상태 변경과 알림·적립 대상 제외·세션 종료·활성 기간 기록은 적용 확정에 담긴 실제 적용 시각을 기준으로 합니다. 놓친 확정을 원본으로 복구할 때도 같은 업무를 한 번만 처리합니다.
- 변경을 주기적으로 재발행하지 않습니다. 발행 실패와 지역 rental의 저장 미확인 건만 같은 번호로 다시 보냅니다. 저장 회신은 지역 rental만 보냅니다. 같은 변경을 다시 받으면 사본은 유지하고 회신만 반복합니다. F-TNT-12에서 지도 노출만 바뀌면 EV-TNT-02를 보내지 않습니다.

- [알림](#tnt-events-notifications)은 공통 설계 10.3에 따라 종류, 수신 대상, 업무 발생 시각, 발송 유효 시각, 급한 정도, 원인 번호, 문구에 쓸 값, 업무 번호를 담아 요청합니다. 중앙·[지자체 관리자](#tnt-tenant-admin)는 역할과 대상 [지자체](#tnt-tenant)로 지정합니다. [ROOT](#tnt-root)는 별도 수신 명단을 넣지 않습니다.
- 제출 시 [지자체](#tnt-tenant)와 요청 종류, 수락·반려 시 결과와 입력된 반려 사유를 알립니다. [운영 종료](#tnt-tenant-status)로 무효가 된 요청은 별도 알리지 않습니다. 시민 [알림](#tnt-events-notifications)은 이용권 보유자를 아는 billing과 대여 중인 시민을 아는 rental이 요청합니다.

**EV-TNT-02 지역 서비스별 적용 확정 후 처리**

자전거·대여소·비콘 등록은 사본으로 판정하지 않습니다. 공통 설계 8장에 따라 원본 변경 직전 F-TNT-14로 확인합니다. 운영 중지 중에도 등록할 수 있습니다. 유효한 운영 종료 예정 시각부터 신규 저장·전송을 막고, 실제 종료 후의 정리는 적용 확정에 따라 수행합니다.

| 수신 서비스와 기능 | 준비·활성(재개 포함) | [운영 중지](#tnt-tenant-status) | [운영 종료](#tnt-tenant-status)([등록 취소](#tnt-cancel-registration) 포함) | 상대 확인 |
|---|---|---|---|---|
| bike · F-BIK-10 | 변경 번호 기록, 등록 계속 | 등록 계속 | 추가 등록과 대기 행 시작 차단. 저장된 자전거·식별번호와 진행 중이던 쓰기의 결과 보존 | ☑ |
| station · F-STN-12 | 변경 번호 기록, 등록 계속 | 대여소·비콘 등록 계속 | 미저장 등록 중단. 저장 이력과 개별 대여소 운영 상태 유지 | ☑ |
| integration · F-ITG-05 | 준비 전환 시 F-ITG-06 수집을 한 번 시작하고 마감 명단 검증 뒤 계정을 미리 등록. 최초 활성 적용 확정의 실제 적용 시각을 서비스 개시 시각으로 기록하고 그 뒤 권리 자료 전송 조건을 확인(정상 계정 연결 건은 바로, 나머지는 첫 로그인 뒤) | [자산](#tnt-assets) 등록 계속, 회원 자료 전송 보류 | 전송·재전송 차단, 이미 보낸 [자산](#tnt-assets)은 F-ITG-14로 결과만 확인. 임시 회원 본문 삭제 | ☑ |

종료한 지자체의 기록을 늦은 준비·활성 통지로 다시 열지 않습니다. 001의 종료는 새 번호 015의 작업에 영향을 주지 않습니다.

**받는 이벤트**([Kafka](#tnt-kafka))

| [이벤트](#tnt-events-notifications) | 보내는 서비스 | 처리하는 기능 | 상대 확인 |
|---|---|---|---|
| EV-ACC-07 [지자체 MASTER](#tnt-tenant-master) [최초 비밀번호 변경](#tnt-first-password-change) | account | F-TNT-11 [지자체 번호](#tnt-tenant-number)로 준비 전환. 같은 번호의 중복 전환은 생략 | ☑ |
| EV-INF-01 지역 [배포 작업](#tnt-deployment-job)·철거 결과(12/22 인프라팀과 정함) | 인프라 | F-TNT-17 [배포 작업](#tnt-deployment-job) 대조와 결과 반영, F-TNT-12 철거 완료 확인 | ☑ |
| [EV-INF-02 배포 장애 해소 통지](Tenant_API명세서.md#deployment-recovered) | 인프라 | F-TNT-17 지역 서비스 배포 결과 반영. 실패보다 먼저 와도 해당 작업에 보관 | ☑ |
| EV-INF-03 배포 중단 결과 | 인프라 | F-TNT-19 지자체·배포 작업·중단 요청 번호별 최초 회신 기록 | 계약 ☑ · Tenant 수신·저장 구현 · 실연동 ☐ |
| [EV-INF-04 Gateway 경로 검증 완료](Tenant_API명세서.md#gateway-evidence) | 인프라 | F-TNT-12 정리 확인. 현재 종료 건의 증빙 번호별로 두 Pod의 유형별 결과·독립 관측 참조·최종 확인 시각을 저장한다. 철거 승인은 별도 작업에서 독립 관측 자료를 대조한 뒤 처리한다. | Tenant 수신·저장 구현, 모의 계약 검증. 독립 관측 자료 전달·두 Pod 실환경 검증 전 |
| [EV-INF-05 Gateway 경로 검증 무효화](Tenant_API명세서.md#gateway-evidence) | 인프라 | F-TNT-12 정리 확인. 해당 증빙만 승인 대상에서 제외한다. 무효화가 먼저 와도 사유와 시각을 보존하고 뒤늦은 완료로 복원하지 않는다. | Tenant 수신·무효화 구현, 모의 계약 검증. 인프라 실연동 전 |
| EV-RNT-13 지자체 상태 저장 회신 | 지역 rental | F-TNT-20 지역 대여 사본 저장 확인. 지자체 번호와 저장한 상태 변경 번호가 일치한 건만 재전송 종료 | ☑ |
| EV-STN-03 이름 사본 충돌 통지 | 지역 station F-STN-12 E4 | F-TNT-15 대조에서 같은 정보 변경 번호의 이름 불일치를 확인하면 해당 번호로 정정 필요 여부를 확인(D-TNT-48) | ☑ |

**다른 서비스에 묻거나 요청하는 것**([Feign](#tnt-feign))

| 받는 서비스 | 무엇을 | 쓰는 기능 | 응답이 없을 때 | 상대 확인 |
|---|---|---|---|---|
| account | [지자체 MASTER](#tnt-tenant-master) 계정 생성 또는 기존 계정 확인(F-ACC-18) | F-TNT-16 | [발급 결과 미확인](#tnt-issuance-status), 상세에서 재요청 | ☑ |
| policy | 시행 중인 운영 정책, 최신 이관 상태·원본 차수·확정 버전, 판매 중인 이용권 상품 수(F-POL-10, 시행 예정 제외) | S1 | 해당 항목 확인 불가 | ☑ |
| 지역 station | [고정 비콘](#tnt-fixed-beacon)이 설치된 운영 대여소 수와 그중 [대여 가능 자전거](#tnt-available-bike)가 있는 대여소 수(F-STN-07) | S1 | 운영 지점 집계 실패 시 두 항목 모두 확인 불가. 재고 누락·지연 시 대여 가능 지점을 확인하지 못하면 자전거 항목만 확인 불가 | ☑ |
| 지역 integration | [지자체 번호](#tnt-tenant-number)로 F-ITG-08의 이관 준비 결과·사유(남은 단계)만 직접 조회(API-ITG-08) | S1 최초 활성화 제출·수락 직전 각각 1회(공통 설계 10.1). 제출 직전은 계정 사전 등록 완료까지, 수락 직전은 이관 준비 완료를 요구(D-TNT-54). 미리 점검·대기 상세는 참고용, 재개는 생략 | 확인 불가로 미통과. 제출 전에는 요청을 만들지 않고 수락 전에는 대기 유지 | ☑ 직접 조회 · ☑ 요구 수준(사유 값 이름은 안) |
| account | 사용 중인 [배송기사](#tnt-delivery-driver) 계정 수(F-ACC-22, 중지 처리 중·사용 중지 제외) | S1 | 해당 항목 확인 불가 | ☑ |
| 중앙 rental(F-RNT-34 중앙 이용 내역 반영) | [API-RNT-55 인수 검증 결과 조회](../rental/Rent_API명세서.md#api-rnt-55) | F-TNT-12 정리 확인의 Gateway 검증 준비, 승인·재승인 직전과 확인 기록 갱신 | 확인할 수 없으면 철거 보류 | ☑ |
| 지역 rental(F-RNT-29) | 실제 종료 확정 번호를 보내 현재 적용 번호·종료 반영 여부·정리 전 남은 대여 수 확인 | F-TNT-12 정리 확인 | 해당 지자체 보류, 다음 날 재확인 | ☑ |
| 지역 field-ops(F-FOP-10) | 실제 종료 확정 번호를 보내 현재 적용 번호·종료 반영 여부·잔여 현장 작업 수 확인 | F-TNT-12 정리 확인 | 해당 지자체 보류, 다음 날 재확인 | ☑ |
| 지역 report(F-RPT-08) | 실제 종료 확정 번호를 보내 현재 적용 번호·종료 반영 여부·미종결 신고 수·접수 확인 중 신고 수 확인 | F-TNT-12 정리 확인 | 해당 지자체 보류, 다음 날 재확인 | ☑ |
| statistics(F-STT-04) | 이전 지자체 번호로 대여 통계의 마감 날짜까지 대조 완료 여부 조회 | F-TNT-12 정리 확인의 철거 전 마감 대조 증빙 | 완료 증빙 없이 철거 보류, 다음 날 재확인. 정리 완료와 신규 등록은 기다리지 않음 | ☑ |
| mileage(F-MIL-12) | 이전 지자체 번호로 마일리지 적립의 마감 날짜까지 대조 완료 여부 조회 | F-TNT-12 정리 확인의 철거 전 마감 대조 증빙 | 위와 같음 | ☑ |
| 지역 integration(F-ITG-11) | 미인수까지 포함한 계정 인수 대상과 지역 재검증 시각, 안내 명단 검증 결과 조회 | F-TNT-12 경로 전환 전 | 불완전하면 전환·철거 보류 | 조회 규격 제안 |
| account(F-ACC-29 P3) | 인수 당시 증빙과 별도 안내 명단 검증 결과 조회(API-ACC-77) | F-TNT-12 경로 전환 전 | 위와 같음 | 조회 규격 제안 |
| 지역 integration(F-ITG-11) | 기존 서비스 결제 이관(`PAYMENT_HISTORY`)을 포함한 업무별 미확정 요청 번호 목록과 전체 건수, 운영 종료로 닫은 ‘미전송 종료’ 건수 확인(D-TNT-56) | F-TNT-12 경로 전환 전 | 미수신을 0건으로 보지 않음 | [API-ITG-10](../integration/Integration_API명세서.md#api-itg-10) 목록·건수 전달 규격 제안 |
| billing(F-BIL-23) | 이용권 승계 저장 결과 직접 조회([API-BIL-25](../billing/Billing_API명세서.md#api-bil-25)) | F-TNT-12 정리 완료 후 경로 전환 전 | 응답 불완전 시 전환·철거 보류 | 직접 조회 ☑ · 100건 상한 제안 |
| mileage(F-MIL-13) | 마일리지 최초 이관·정정 저장 결과 직접 조회([API-MIL-14](../mileage/Mileage_API명세서.md#api-mil-14)) | F-TNT-12 정리 완료 후 경로 전환 전 | 응답 불완전 시 전환·철거 보류 | 직접 조회 ☑ · 100건 상한 제안 |
| 지역 rental(F-RNT-35) | 과거 대여 저장 결과 직접 조회([API-RNT-45](../rental/Rent_API명세서.md#api-rnt-45)) | F-TNT-12 정리 완료 후 경로 전환 전 | 응답 불완전 시 전환·철거 보류 | 직접 조회 ☑ · 100건 상한 제안 |
| payment(F-PAY-10) | 기존 서비스 결제 저장 결과 직접 조회([API-PAY-16](../payment/Payment_API명세서.md#api-pay-16)) | F-TNT-12 정리 완료 후 경로 전환 전, 철거 뒤 필요 시 | 철거 전 응답 불완전 시 전환·철거 보류. 철거 뒤에는 당시 증빙 유지 | 철거 전 직접 조회·철거 뒤 추가 조회 ☑ · 100건 상한은 제안 |

**다른 서비스에 답하는 것**([Feign](#tnt-feign))

| 부르는 서비스 | 무엇을 | 답하는 기능 | 상대 확인 |
|---|---|---|---|
| 지역 rental·billing·mileage·statistics·지역 prediction·지역 field-ops·지역 report(F-RPT-08) | 하루 1회 상태 사본 대조. 사본 누락 시 해당 지자체만 복구 | F-TNT-14 최신 상태 확인 | ☑ |
| 지역 bike(F-BIK-10)·station(F-STN-12)·integration(F-ITG-15) | 하루 1회 현재 적용 번호·최신 변경 번호 대조 및 사본 누락 복구. integration은 같은 대조에서 빠진 서비스 개시 시각을 채움 | F-TNT-14 최신 상태 확인 | ☑ · 서비스 개시 시각은 ☐ |
| 지역 rental | 예정 시각에서 5분(안)이 지나도 적용 확정·교체·취소가 모두 없을 때 지연 확인(F-RNT-28) | F-TNT-14 최신 상태 확인 | ☑ |
| 지역 rental·field-ops·report | 정리 확인에서 종료 미반영 응답 후 해당 지역을 일일 대조와 별도로 복구 | F-TNT-14 최신 상태 확인 | ☑ |
| statistics·지역 field-ops·mileage | 누락된 실제 상태 변경 구간 복원 | F-TNT-18 실제 상태 변경 이력 제공 | ☑ |
| 상태를 참고하는 서비스 | [Redis](#tnt-redis)에 값이 없거나 모순되거나 조회에 실패할 때 원본 확인 | F-TNT-14 | ☑ |
| policy(공통 설계 10.1) | 가입·이관 첫 로그인 동의 목록용 활성 [지자체](#tnt-tenant) 전체 번호·이름과 전체 건수(F-POL-04) | F-TNT-10 | ☐ |
| policy | 정책·상품 저장 및 이관 확정 직전, 기본 정책 누락 후보, 종료 미확인 번호 일일 대조 및 이상 시 즉시 확인 | F-TNT-14 | ☑ |
| account | GENERAL·배송기사 발급·수정·재개·재발급 직전 확인, 준비·종료 통지 누락 복구와 빠진 서비스 개시 시각 보충을 위한 하루 1회 대조(F-ACC-23) | F-TNT-14 | ☑ · 서비스 개시 시각은 ☐ |
| 지역 bike·station | 직접 등록 전 해당 서비스가 한 번 확인 | F-TNT-14 | ☑ |
| 지역 integration | 일괄 등록의 신규 접수·자동 반영·재시도 직전 및 관리자 정정 근거 접수 시 각각 1회 확인 | F-TNT-14 | ☑ |
| policy·statistics·billing·지역 station | 하루 한 번 기본 정보 대조. statistics·billing은 상태 대조 대상도 확인. station은 철거 전까지 자기 번호만 조회 | F-TNT-15 지자체 기본 정보 목록 조회 | 대조·station 범위 ☑ · 중앙 종료 지역 범위 ☐ |

**지자체 상태 확인**

| 기능 | 방식 | 허용하는 상태 또는 하는 일 | 상대 확인 |
|---|---|---|---|
| 지도 사전 조회 | [Redis](#tnt-redis)(F-TNT-13), 누락·모순·장애 시 [Feign](#tnt-feign)(F-TNT-14) | R-TNT-01의 해당 [판정값](#tnt-decision-flags) 참고 | ☑ |
| 대여 사전 조회·신규 대여 승인 | 지역 rental 자체 사본 | 유효한 예정 시각부터 신규 대여 차단. 이전에 승인한 대여 유지. 사본이 없을 때만 먼저 복구 | ☑ |
| 이용권 구매 가능 여부 확인·구매 요청·선택 지자체 안내 | billing 자체 사본 | 주문 생성 직전에 구매 가능 여부 재판정. 적용 시각부터 새 주문 차단, 이전 주문은 기존 결제 기한 유지. 세 요청 중 어느 하나에서든 지자체 상태 사본 누락을 확인하면 재시도를 안내하고 응답과 별도로 해당 지자체만 복구(F-TNT-14 지자체 최신 상태 확인) | ☑ |
| 정책·상품 저장 및 계정 변경(직접 중지 제외) | [Feign](#tnt-feign)(F-TNT-14) | 준비·활성·[운영 중지](#tnt-tenant-status)이고 해당 [판정값](#tnt-decision-flags)이 예일 때만 허용. 무응답·[판정값](#tnt-decision-flags) 누락·모순 시 저장·변경 거절 및 재시도 안내 | ☑ |
| 관리자에 의한 직접 계정 중지 | tenant 조회 생략 | account가 권한·관할과 상태를 확인. [배송기사](#tnt-delivery-driver)는 field-ops [현장 작업](#tnt-field-task) 확인 유지 | ☑ |
| 자산 등록 | Feign(F-TNT-14) | 준비·활성·운영 중지 중 등록 가능일 때만 허용. 직접 등록·신규 일괄 접수·관리자 요청는 확인 실패 시 거절하고, 이미 접수한 자동 작업은 전송을 보류하고 재확인 | ☑ |
| 예정 사전 전달·적용 확정 | Kafka(EV-TNT-02) | 현재 상태와 후속 처리는 적용 확정 기준. 유효한 중지·종료 예정 시각부터 사본으로 새 대여·주문을 막고, 종료 예정 시각부터 F-TNT-14로 자산 등록도 막음 | ☑ |
| 반납·임시잠금 해제·미납 결제 | 조회 생략 | tenant 장애 중에도 처리 | ☑ |

**배포와 철거 연동**

| 시점 | 주고받는 내용 | 실패하거나 결과를 모를 때 | 상대 확인 |
|---|---|---|---|
| F-TNT-01 → 인프라 | 새 [지자체 번호](#tnt-tenant-number)의 지역 서비스 배포 요청(EV-TNT-06) | 등록 유지, 발급 보류 | ☑ |
| 인프라 → F-TNT-17 | [Kafka](#tnt-kafka)로 배포 결과(EV-INF-01)와 장애 해소 통지를 따로 받음 | 어느 쪽이 먼저 와도 같은 작업의 실패·해소가 모두 확인되면 한 번만 재배포한다. 결과 전달만 실패하면 기존 작업 결과만 재전송한다 | ☑ |
| F-TNT-17 → notification | [중앙 MASTER](#tnt-central-roles)에게 발급 가능 [알림](#tnt-events-notifications) 요청(EV-TNT-05) | 배포 결과 유지, 상세에서 발급 가능 | ☑ |
| F-TNT-19 운영 중지·종료 예정 적용 ↔ 인프라 | 등록 취소 시 대기 중인 배포의 중단을 EV-TNT-07로 요청 | EV-INF-03의 최초 결과를 요청별로 기록한다. 미회신은 중단 실패로 보지 않는다 | Tenant 요청·결과 처리 구현, 인프라 실연동 전 |
| F-TNT-12 정리 확인 ↔ 인프라 | 철거는 EV-TNT-06으로 요청하고 미회신 시 EV-TNT-08로 기존 작업의 결과만 다시 요청 | EV-INF-01로 철거 결과를 한 번만 반영한다. 결과를 다시 요청해도 철거를 반복하지 않는다 | Tenant 모의 검증, 인프라 실연동 전 |
| 인프라 → F-TNT-17·12 | 실행·재시도 전 [API-TNT-33 배포 유효성 확인](Tenant_API명세서.md#api-tnt-33), Gateway 검증·재검증 전 [API-TNT-35 Gateway 검증 상태 조회](Tenant_API명세서.md#api-tnt-35), 삭제 전 API-TNT-35와 [API-TNT-34 철거 승인 확인](Tenant_API명세서.md#api-tnt-34) 순서 | 불일치·무응답·오류·자체 차단 시 보류하고 매번 새로 조회 | Tenant에서 세 조회 모두 구현 완료. 인프라 실연동 전(배포 유효성 확인 [#245](https://github.com/MoDuTa/backend/issues/245), 철거 승인 확인 [#262](https://github.com/MoDuTa/backend/issues/262), Gateway 검증 상태 조회 [#474](https://github.com/MoDuTa/backend/issues/474)) |

---

## 1장. 기능 목록

| ID | 기능 | 행위자 | 상태 변화 | 요구 ID |
|---|---|---|---|---|
| F-TNT-01 | [지자체](#tnt-tenant) 등록 | [중앙 MASTER](#tnt-central-roles) | (없음) → [등록 대기](#tnt-tenant-status) | RQ-077, RQ-081 |
| F-TNT-03 | [활성화·재개 요청](#tnt-activation-request) | [지자체 MASTER](#tnt-tenant-master) | 요청 없음 → 대기, 대기 → 취소 | RQ-078 |
| F-TNT-04 | [활성화·재개 요청](#tnt-activation-request) 처리 | [중앙 MASTER](#tnt-central-roles) | 준비·[운영 중지](#tnt-tenant-status) → 활성, 대기 → 수락·반려 | RQ-078 |
| F-TNT-05 | [운영 중지](#tnt-tenant-status) 예정 관리 | [지자체 MASTER](#tnt-tenant-master), [중앙 MASTER](#tnt-central-roles) | 예정 등록·교체·취소, 현재 상태 유지 | RQ-078 |
| F-TNT-06 | [운영 종료](#tnt-tenant-status) 예정 관리 | [중앙 MASTER](#tnt-central-roles) | 예정 등록·교체·취소, 현재 상태 유지 | RQ-078 |
| F-TNT-07 | [지자체](#tnt-tenant) 정보 수정 | [중앙 MASTER](#tnt-central-roles) | 없음 | (확인 필요) |
| F-TNT-08 | [지자체](#tnt-tenant) 목록·상세(관리자) | [중앙 관리자](#tnt-central-admin), [지자체 관리자](#tnt-tenant-admin) | 없음 | RQ-061 |
| F-TNT-09 | [활성화·재개 요청](#tnt-activation-request) 목록·상세 | [중앙 관리자](#tnt-central-admin), [지자체 관리자](#tnt-tenant-admin) | 없음 | RQ-078 |
| F-TNT-10 | [지자체](#tnt-tenant) [선택 목록](#tnt-selection-list)·[지도용 목록](#tnt-map-list) | 시민(비로그인 포함), policy | 없음 | RQ-010, RQ-011(확인 필요) |
| F-TNT-11 | 준비 전환(내부) | 시스템 | [등록 대기](#tnt-tenant-status) → 준비 | RQ-077 |
| F-TNT-12 | [정리 확인](#tnt-cleanup)(내부) | 시스템 | [정리 완료](#tnt-cleanup) 시각 기록 | (확인 필요) |
| F-TNT-13 | [Redis](#tnt-redis) [지자체 상태](#tnt-tenant-status) 갱신·복구(내부) | 시스템 | [Redis](#tnt-redis)에 최신 상태와 [판정값](#tnt-decision-flags) 반영 | RQ-102(적용 확인 필요) |
| F-TNT-14 | [지자체](#tnt-tenant) 최신 상태 확인(내부) | 호출 서비스 | 없음 | (확인 필요) |
| F-TNT-15 | [지자체](#tnt-tenant) 기본 정보 목록 조회(내부) | 사본 보유 서비스 | 없음 | (확인 필요) |
| F-TNT-16 | [지자체 MASTER](#tnt-tenant-master) 계정 발급 | [중앙 MASTER](#tnt-central-roles) | [발급 상태](#tnt-issuance-status) 변경, [등록 대기](#tnt-tenant-status) 유지 | (확인 필요) |
| F-TNT-17 | 지역 서비스 배포 결과 반영(내부) | 인프라, 시스템 | 배포 결과 기록, [지자체 상태](#tnt-tenant-status) 유지 | (확인 필요) |
| F-TNT-18 | 실제 상태 변경 이력 제공(내부) | 호출 서비스 | 없음 | (확인 필요) |
| F-TNT-19 | 운영 중지·종료 예정 적용(내부) | 시스템 | 활성 → 중지 또는 종료 전 상태 → 종료, 종료 시 대기 요청 무효 | RQ-078 |
| F-TNT-20 | 지역 대여 사본 저장 확인(내부) | 시스템, 지역 rental | 미확인 → 확인 | (확인 필요) |

**공통 흐름**: S1 [점검](#tnt-readiness-check)(F-TNT-03·04·09)

**가람시의 운영 흐름**

| 상황 | 처리 순서 | 결과 |
|---|---|---|
| 신규 등록 | F-TNT-01 등록 → F-TNT-17 배포 완료 확인 → F-TNT-08 상세 → F-TNT-16 직접 발급 → F-TNT-11 [최초 비밀번호 변경](#tnt-first-password-change) [이벤트](#tnt-events-notifications) 처리 | 001 준비 |
| 첫 운영 | F-TNT-03 [활성화 요청](#tnt-activation-request) → F-TNT-04 재[점검](#tnt-readiness-check)과 수락 확정 | 001 활성 |
| 재개 | F-TNT-05 예약 → F-TNT-19 [운영 중지](#tnt-tenant-status) → F-TNT-03 [재개 요청](#tnt-activation-request) → F-TNT-04 재[점검](#tnt-readiness-check)과 수락 확정 | 001 활성, 기존 계정 유지 |
| [등록 취소](#tnt-cancel-registration) | 준비 전 F-TNT-06 예약 → F-TNT-19 종료 → F-TNT-12 즉시 [정리 완료](#tnt-cleanup) | 기존 번호 종료, 지도 숨김 |
| [운영 종료](#tnt-tenant-status) 후 신규 등록 | F-TNT-06 예약 → F-TNT-19 종료 → F-TNT-12 [정리 완료](#tnt-cleanup) → F-TNT-01 신규 등록 | 001은 종료 유지, 새 번호 015는 [등록 대기](#tnt-tenant-status) |

---

## 2장. 업무 기능

[사전 조건](#tnt-use-case-conditions)은 업무를 시작하기 위한 조건이고, [사후 조건](#tnt-use-case-conditions)은 업무를 마친 뒤의 상태입니다. 기본 흐름은 성공하는 경로, 대안 흐름(A)은 갈라지는 정상 경로, 후속 흐름(P)은 다른 행위자나 다른 시점에 이어지는 경로, 예외 흐름(E)은 실패하는 경로입니다. 괄호의 숫자는 그 흐름이 시작되는 단계입니다. 공통 흐름(S)은 여러 카드가 함께 쓰는 하위 흐름이고, 카드에서는 "S1 실행"으로 가리킵니다. 입력 표의 흐름 조건은 그 값에 따라 흐름이 갈리는 조건이고, 3장의 시작 계기는 내부 기능을 시작하게 하는 것(다른 서비스의 호출, [이벤트](#tnt-events-notifications) 수신, 스케줄)입니다.

### S1 · 점검(공통 흐름)

**쓰는 기능**: F-TNT-03(A1 미리 [점검](#tnt-readiness-check), 2 [제출 때 점검](#tnt-request-checks)), F-TNT-04(3 [수락 때 점검](#tnt-request-checks)), F-TNT-09([대기 요청](#tnt-pending-request) 상세의 지금 기준 [점검](#tnt-readiness-check))

**행위자**: 시스템(F-TNT-03·04·09에서 실행)

**입력**: 대상 [지자체 번호](#tnt-tenant-number)

**흐름**
1. 시스템이 [지자체 상태](#tnt-tenant-status)로 요청 종류를 정한다. 준비이면 최초 활성화, [운영 중지](#tnt-tenant-status)이면 재개다. 두 경우 모두 R-TNT-02의 공통 5개 항목을 고른다.
2. policy·station·account에 동시에 묻는다. 최초 활성화 때는 같은 [지자체 번호](#tnt-tenant-number)로 해당 지역 integration의 F-ITG-08 전환 준비 결과도 동시에 직접 조회한다. 재개 때는 이 조회를 생략한다. 항목마다 최대 5초, 전체 6초 이내에 응답한다(NF-TNT-08).
3. station의 두 수량을 각각 1곳 기준으로 판정한다. 최초 활성화에서 integration이 ‘대상 없음’을 명시한 경우에만 [이관 준비 완료](#tnt-migration-ready) 항목을 제외한다. 공통 항목은 R-TNT-02를 따르고 전환 준비는 아래 표에 따라 판정한다. 미리 점검과 제출 때는 제출 수준, 대기 요청 상세와 수락 때는 개시 수준으로 판정한다(D-TNT-54).
4. 적용 항목이 모두 충족이면 통과, 하나라도 미충족·확인 불가이면 미통과로 판정한다. 항목별 결과와 사유, 다음 행동을 돌려준다. S1은 [지자체](#tnt-tenant)와 요청 상태를 바꾸지 않는다.

**최초 활성화 시 이관 준비 확인**

지자체 MASTER의 최초 활성화 요청 제출 직전과 중앙 MASTER의 수락 직전에 tenant가 각각 한 번씩 직접 조회한다(API-ITG-08). 지역 integration은 F-ITG-08 기관별 자료 표준화와 임시 보관에서 해당 지역의 최신 결과와 사유(남은 단계)만 반환한다. 이 조회 중에는 다른 서비스를 부르거나 회원 원문을 전달하지 않는다. tenant는 시각을 보고 판정하지 않고 integration이 답한 지금의 결과만 쓴다.

기존 서비스를 전환하는 지역의 순서는 Integration D-ITG-22·49를 따른다. 거부 마감일(기존 서비스 종료 7일 전(안))의 마감 명단으로 지자체가 준비 상태일 때 계정을 미리 등록하고, 종료일 22:00(안) 거래 마감 뒤의 종료 확정본으로 추가 등록·종료 요청과 권리 자료의 검증·보관을 마친 뒤에야 최초 활성 전환(서비스 개시)을 할 수 있다. 제출 직전에는 종료 확정본이 아직 없을 수 있으므로 두 시점의 요구 수준을 아래처럼 나눈다(D-TNT-54, 12/22 확정. 사유 값 이름과 시각 수치는 안).

| 요구 수준 | 쓰는 시점 | 충족으로 보는 F-ITG-08 응답 |
|---|---|---|
| 제출 수준: 계정 사전 등록 완료 | 미리 점검(F-TNT-03 A1), 제출 때 점검(F-TNT-03 2) | ‘준비 완료’(`READY`), 또는 ‘확인 중’(`CHECKING`)이면서 남은 단계가 ‘종료 확정본 대기’(`ROSTER_ONLY`(안))인 경우. 마감 명단 검증과 대상 회원 전원의 계정 사전 등록 결과 수신이 끝났다는 뜻이다 |
| 개시 수준: 이관 준비 완료 | 대기 요청 상세(F-TNT-09 2), 수락 때 점검(F-TNT-04 3) | ‘준비 완료’(`READY`)만. 계정 등록(추가 등록 포함)·빠진 회원의 종료 요청 결과 수신, 이용권·마일리지·완료 대여 이력의 검증과 보관, 최신 정책 초안 접수 확인이 모두 끝났다는 뜻이다 |

아래 표의 ‘충족’은 그 시점의 요구 수준을 채웠다는 뜻이다.

| F-ITG-08 응답 | tenant 판정 | 다음 행동 |
|---|---|---|
| 대상 없음 명시 | 적용 제외 | 공통 5개 항목으로 판정 |
| 모든 전환 대상 기관이 ‘준비 완료’ | 충족(두 수준 모두) | 공통 5개 항목도 충족하면 통과 |
| ‘확인 중’이고 남은 단계가 ‘종료 확정본 대기’ | 제출 수준은 충족, 개시 수준은 미충족 | 제출은 받는다. 수락은 하지 않고 남은 단계를 보여 준다. 종료 확정본 처리가 끝난 뒤 다시 [점검](#tnt-readiness-check) |
| 그 밖의 ‘확인 중’(준비본만 도착, 계정 사전 등록 중, 종료 확정본 검증 중, 추가 등록·종료 요청 결과 대기, 권리 자료 보관 미완료, 정책 초안 접수 미확인) | 미충족 | integration이 준 남은 단계를 보여 주고 끝난 뒤 다시 [점검](#tnt-readiness-check) |
| 한 곳이라도 ‘보류’ | 미충족 | 필수 파일 누락·거래 미마감·건수나 합계 불일치 등 해당 기관의 사유를 확인하고 다시 [점검](#tnt-readiness-check) |
| 무응답·대상 불명·판단할 수 없는 결과 | 확인 불가 | 미통과로 안내하고 연동 상태 확인 후 다시 [점검](#tnt-readiness-check) |

- 회원이 0명인 기관도 0건으로 마감한 근거가 필요하다. 전체 마감·건수·합계 검증을 통과했다면 전화번호 오류·이름 불일치·기관 자료 안 번호 중복·가입이나 탈퇴 처리 중처럼 결과를 받은 회원 개별 보류는 지역의 활성화를 막지 않는다. 응답을 받지 못한 계정 등록·종료 요청이 남아 있으면 integration이 ‘준비 완료’로 답하지 않는다.
- 계정 등록(F-ITG-09)은 활성 전에 준비 상태에서 한다. 이용권·마일리지·완료 대여 이력은 서비스 개시 뒤, 회원의 첫 로그인이 끝난 뒤에 integration이 보낸다(이미 모두타 회원인 연결 건은 개시 뒤 바로, D-ITG-50). 회원별 권리 저장이나 첫 로그인은 활성화 조건에서 제외한다.
- 준비 완료가 아니면 수락하지 않는다. 요청은 대기로 두고 integration이 준 남은 단계를 사유로 보여 준다(F-TNT-04 E2). 서비스 개시 시각의 적용과 미루는 절차는 F-TNT-04 ‘전환 지역의 서비스 개시 시각’을 따른다.

**운영 정책 항목의 이관 판정** · [Policy F-POL-10](../policy/Policy_API명세서.md#api-pol-17)의 같은 시점 응답으로 판정한다. 정책 원문과 상품 변환 자료는 tenant가 보관하지 않는다.

| 상황 | 운영 정책 항목 | 다음 행동 |
|---|---|---|
| 대상 없음이 명시된 최초 활성화 또는 운영 재개 | 시행 중 정책 유무만 확인 | 이관 검증 생략. 판매 상품 수는 별도 확인 |
| 전환 지역, 시행 중 정책 있음, 최신 차수 확정과 확정 버전 확인 | 충족 | 나머지 항목 점검. 확정 뒤 일반 변경이 있었다면 판매 수는 현재 버전 기준 |
| 전환 지역, 기본 정책만 있고 최신 초안 미수신·미확정 또는 정정본 검토 중 | 미충족 | 지역 자료 전송 확인 후 관할 관리자가 [F-POL-17](../policy/Policy_기능명세서.md#pol-import-review)에서 확정 |
| 시행 중 정책 없음 | 미충족 | 기본 정책 생성·복구 확인 |
| 전환 대상 불명, 응답 누락·모순, 확정 근거 불완전 | 확인 불가 | 연동·근거 확인 후 다시 점검. 이전 통과 기록으로 대체 금지 |

- 최초 활성화 때 전환 대상 여부는 integration만 판단한다. 초안이 없다는 이유로 전환 대상이 없다고 추정하지 않는다. 이관 준비가 확인 중·보류이면 정책만 충족해도 활성화하지 않는다. 이전 모두타 번호의 정책·동의 이력을 재사용하지 않는다.

**항목별 결과의 뜻**(예: 이용권 상품 항목. policy에 판매 중인 이용권 상품 수를 물음)

| 결과 | 뜻 | 이용권 상품 예 | [지자체 MASTER](#tnt-tenant-master)가 할 일 |
|---|---|---|---|
| 충족 | 묻는 곳이 답했고 기준을 채움 | 현재 판매 중인 상품이 1~20개 | 없음 |
| 미충족 | 응답이 기준 범위를 벗어남 | 판매 중 0개 또는 21개 이상 | 판매 상품을 1~20개로 조정한 뒤 다시 [점검](#tnt-readiness-check) |
| 확인 불가 | 응답이 없거나 대상 [지자체](#tnt-tenant)를 찾지 못함 | 5초 안에 policy의 답이 없거나 대상 번호를 모름 | 대상 번호와 연동 상태를 확인하고 다시 [점검](#tnt-readiness-check) |

**점검 시점과 결과의 쓰임**

최초 활성화의 [제출 때 점검](#tnt-request-checks)과 [수락 때 점검](#tnt-request-checks)은 이전 조회 결과를 재사용하지 않는다(D-TNT-08·42). 미리 [점검](#tnt-readiness-check)과 [대기 요청](#tnt-pending-request) 상세의 조회는 참고용이다. 재개는 네 시점 모두 공통 5개만 [점검](#tnt-readiness-check)한다.

| 시점 | 기능 | 결과의 쓰임 |
|---|---|---|
| 미리 [점검](#tnt-readiness-check) | F-TNT-03 A1 | 지금 준비 상황만 보여 줌. 요청을 만들지 않음 |
| [제출 때 점검](#tnt-request-checks)(필수) | F-TNT-03 2 | 통과해야 [대기 요청](#tnt-pending-request)을 만들고, 결과를 요청에 함께 저장. 전환 지역의 6번째 항목은 제출 수준(계정 사전 등록 완료) |
| [대기 요청](#tnt-pending-request) 상세 | F-TNT-09 2 | 지금 준비 상황만 보여 줌. 요청 상태는 그대로 |
| [수락 때 점검](#tnt-request-checks)(필수) | F-TNT-04 3 | 상세에서 통과했어도 [중앙 MASTER](#tnt-central-roles)가 수락을 누르면 다시 [점검](#tnt-readiness-check). 통과해야 활성. 전환 지역의 6번째 항목은 개시 수준(이관 준비 완료) |

**예외 흐름**
- **E1**(1): [지자체](#tnt-tenant)가 준비·[운영 중지](#tnt-tenant-status)가 아님 → 거절. 현재 상태 안내

**출력**: 통과 여부, 항목별 결과(항목, 결과, 사유, 묻는 곳, 다음 행동), 최초 활성화 시 전환 대상 여부와 적용 제외 사유(해당 시), 전환 지역이면 integration이 준 남은 단계(제출 수준만 충족한 경우 포함), [점검](#tnt-readiness-check) 시각

**시퀀스**

```mermaid
sequenceDiagram
    participant T as tenant
    participant P as policy
    participant S as station
    participant A as account
    participant I as integration
    alt 준비·운영 중지가 아닌 상태
        T->>T: E1 현재 상태 안내 후 거절, 점검 서비스 호출 생략
    else 준비 또는 운영 중지
        T->>T: 1. 공통 5개와 요청 종류 확인
        par 2. 동시에 묻기(항목마다 5초)
            T->>P: 현재 정책·판매 수·최신 이관 차수와 확정 결과
        and
            T->>S: F-STN-07 대여소·자전거 점검
            S-->>T: 고정 비콘 설치 운영 지점 수와 그중 대여 가능 지점 수(집계 불가 항목은 확인 불가)
        and
            T->>A: 사용 중인 배송기사
        and
            opt 최초 활성화만
                T->>I: F-ITG-08 해당 지자체의 이관 준비 결과 직접 조회
                I-->>T: 대상 없음·준비 완료·확인 중·보류 및 사유(남은 단계)
            end
        end
        T->>T: 3. 공통 5개 판정, station의 두 수량은 각각 1곳 이상
        opt 최초 활성화
            alt 대상 없음 명시
                T->>T: 공통 5개만 적용
            else 모든 전환 기관 준비 완료
                T->>T: 이관 준비 완료 충족. 운영 정책은 최신 이관 확정 근거까지 판정
            else 확인 중이고 남은 단계가 종료 확정본 대기
                T->>T: 제출 수준만 충족(미리 점검·제출). 상세·수락은 미충족
            else 그 밖의 확인 중 또는 보류
                T->>T: 미충족
            else 무응답 또는 판단 불가
                T->>T: 확인 불가
            end
        end
        T->>T: 4. 적용 항목 모두 충족 시 통과, 그 외 미통과
    end
```

---

### F-TNT-01 · 지자체 등록

**개요**: [중앙 MASTER](#tnt-central-roles)가 참여 [공문](#tnt-official-records)을 확인한 [지자체](#tnt-tenant)에 새 번호를 부여하고 지역 서비스 배포를 요청한다.

**행위자**: [중앙 MASTER](#tnt-central-roles)(주), 인프라(보조)

**배포 인계** · 최초 배포 작업과 EV-TNT-06을 함께 저장한다. 인프라는 실행·재시도 직전에 F-TNT-17에서 현재 작업을 확인한다. 배포 완료 뒤에도 등록 대기를 유지하며 준비 전환은 F-TNT-11을 따른다.

**사전 조건**: [중앙 MASTER](#tnt-central-roles)가 [온나라](#tnt-onnara)에서 참여 [공문](#tnt-official-records)을 확인함

**사후 조건**: 새 번호에 [등록 대기](#tnt-tenant-status)·[미발급](#tnt-issuance-status)으로 저장하고 [배포 상태](#tnt-deployment)를 [결과 대기](#tnt-deployment)로 둔다. 배포 결과를 기다리는 동안 등록은 유지한다.

**입력**

| 항목 | 필수 | 흐름 조건 |
|---|---|---|
| [공식 지자체 코드](#tnt-official-code) | 필수 | 일치 기록이 있으면 R-TNT-07 적용 |
| [지자체 이름](#tnt-tenant) | 필수 | 일치 기록이 있으면 R-TNT-07 적용 |
| [지도 영역](#tnt-map-bounds) | 필수 | |
| [공문](#tnt-official-records) 문서번호·접수일 | 필수 | |

**기본 흐름**
1. [중앙 MASTER](#tnt-central-roles)가 [지자체](#tnt-tenant) 정보와 [공문](#tnt-official-records)을 입력한다. 담당자 이름은 F-TNT-16에서 입력한다.
2. 시스템이 이름과 [공식 지자체 코드](#tnt-official-code)로 일치 기록을 찾는다.
3. 저장 직전에 중복을 다시 검사하고 다음 번호를 부여한다. [지자체](#tnt-tenant)·등록 [공문](#tnt-official-records)·[작업 이력](#tnt-official-records)을 저장한다.
4. 시스템이 EV-TNT-01을 발행하고 F-TNT-13으로 초기 상태를 반영한다. 인프라에 EV-TNT-06으로 새 번호의 배포를 요청한다.
5. [중앙 MASTER](#tnt-central-roles)에게 [지자체 번호](#tnt-tenant-number)와 등록 완료, [배포 상태](#tnt-deployment)를 안내한다.

**대안 흐름**
- **A1. 과거 기록 대조**(2·3, [정리 완료](#tnt-cleanup) 기록만 일치하고 대조가 필요할 때)
  1. 시스템이 일치한 모든 기록과 아래 차이를 표시한다.
  2. [중앙 MASTER](#tnt-central-roles)가 [공문](#tnt-official-records)과 대조한다. 수정하면 1로, 확인하면 3으로 간다. 취소하면 저장 없이 끝난다.

| 일치 범위 | 안내 |
|---|---|
| 이름과 코드 모두 일치 | 이전 번호는 종료 상태로 보존되며 새 번호로 등록됨 |
| 이름만 일치 | 기존 코드와 입력 코드의 차이 강조 |
| 코드만 일치 | 기존 이름과 입력 이름의 차이 강조 |
| 서로 다른 기록에 각각 일치 | 기록별 번호와 일치·불일치 항목을 각각 표시 |

**후속 흐름**
- **P1. 배포 결과 도착**(4 이후, 인프라가 [Kafka](#tnt-kafka)로 결과를 전달한 때) → F-TNT-17로 이어진다.
- **P2. 번호 부족 경보(안)**(3 이후, 899 발급으로 잔여 100개 최초 도달) → EV-COM-01로 [ROOT](#tnt-root)에게 경보를 한 번 요청한다. 등록은 계속한다.

**예외 흐름**
- **E1**(2·3): [정리 완료](#tnt-cleanup) 전인 다른 [지자체](#tnt-tenant)와 하나라도 일치 → 겹치는 기록을 안내하고 거절한다. 종료 후 정리 중이면 [정리 완료](#tnt-cleanup)가 필요함을 알린다.
- **E2**(4): 배포 요청 실패 또는 전달 여부 불명 → 등록은 유지하고 [배포 작업](#tnt-deployment-job) 확인을 인프라에 요청한다(안). 발급을 보류하고 5에서 현재 상황을 안내한다.
- **E3**(3): 999까지 발급함 → 추가 등록을 거절하고 [ROOT](#tnt-root) 확인을 안내한다.

**유스케이스 흐름도**(파랑: 기본 흐름, 초록: 대안 흐름, 회색 점선: 후속 흐름, 빨강: 예외 흐름)

```mermaid
flowchart TD
    classDef main fill:#E8F0FE,stroke:#3B6FD8,color:#1a1a1a
    classDef alt fill:#E6F4EA,stroke:#2E8B57,color:#1a1a1a
    classDef post fill:#F1F3F4,stroke:#80868B,stroke-dasharray:4 3,color:#1a1a1a
    classDef exc fill:#FCE8E6,stroke:#D93025,color:#1a1a1a
    classDef done fill:#3B6FD8,stroke:#3B6FD8,color:#ffffff

    B1["1. 정보와 공문 입력"]:::main
    B2["2. 이름·공식 코드 대조"]:::main
    B3["3. 재검사 후 새 번호와 등록 기록 저장"]:::main
    B4["4. 생성 이벤트·Redis 갱신·배포 요청"]:::main
    B5["5. 등록 결과와 배포 상태 안내"]:::main
    subgraph A1["A1. 정리 완료 기록만 일치"]
        A11["A1-1. 과거 기록별 차이 표시"]:::alt
        A12["A1-2. 공문과 대조"]:::alt
    end
    subgraph P1["P1. 배포 결과 도착"]
        P11["P1-1. F-TNT-17로 연결"]:::post
    end
    subgraph P2["P2. 잔여 100개 최초 도달"]
        P21["P2-1. ROOT 경보 요청(안)"]:::post
    end
    E1["E1. 중복 거절"]:::exc
    E2["E2. 등록 유지·발급 보류"]:::exc
    E3["E3. 번호 소진으로 거절"]:::exc
    Stop(["저장 취소"]):::done
    OK(["등록 대기·미발급"]):::done
    B1 --> B2
    B2 -->|"중복"| E1
    B2 -->|"과거 기록"| A11
    A11 --> A12
    A12 -->|"수정"| B1
    A12 -->|"취소"| Stop
    A12 -->|"확인"| B3
    B2 -->|"일치 없음"| B3
    B3 -->|"중복"| E1
    B3 -->|"대조 대상 변경"| A11
    B3 -->|"번호 소진"| E3
    B3 -.->|"899 발급"| P21
    B3 --> B4 --> B5 --> OK
    B4 -->|"전달 실패·불명"| E2
    E2 --> B5
    B4 -.->|"결과 수신"| P11
```

**출력**: 새 [지자체 번호](#tnt-tenant-number), [지자체 상태](#tnt-tenant-status), [배포 상태](#tnt-deployment), [발급 상태](#tnt-issuance-status)

**요구사항**: RQ-077, RQ-081

**업무 규칙**: R-TNT-03, R-TNT-04, R-TNT-05, R-TNT-07

**연동**: EV-TNT-01, EV-COM-01(안), EV-TNT-06

**결정**: D-TNT-02, D-TNT-03, D-TNT-18, D-TNT-33, D-TNT-34

**미정**: 배포 요청·번호 부족 경보 연동과 공식 지자체 코드의 표준 명칭·확인 원본([5.2 제안](#tnt-open))

---

### F-TNT-03 · 활성화·재개 요청

**개요**: [지자체 MASTER](#tnt-tenant-master)가 준비를 마쳤거나 [운영 중지](#tnt-tenant-status) 사유가 풀렸을 때 활성을 요청한다. 시스템은 제출할 때 [점검](#tnt-readiness-check)하고, 통과해야 접수한다.

**행위자**: [지자체 MASTER](#tnt-tenant-master)(주), S1의 묻는 곳(보조, [점검](#tnt-readiness-check))

**사전 조건**: 로그인한 [지자체 MASTER](#tnt-tenant-master)이고 [소속 지자체](#tnt-home-tenant)가 대상. account가 해당 [지자체](#tnt-tenant)의 준비 전환을 확인했음(F-TNT-11 권한 표). 작업마다 시작 조건이 다르다

| 작업 | 시작 조건 | 요청 사유 |
|---|---|---|
| 미리 [점검](#tnt-readiness-check)(A1) | 준비 또는 [운영 중지](#tnt-tenant-status)이고 [대기 요청](#tnt-pending-request)이 없음 | 넣지 않음 |
| 요청 제출(기본 흐름) | 준비이면 활성화, [운영 중지](#tnt-tenant-status)이면 재개. [대기 요청](#tnt-pending-request)이 없음 | 필수. 기본 흐름 1에서 입력 |
| 요청 취소(A2) | [대기 요청](#tnt-pending-request)이 있음. 그 요청을 열어 취소 | 넣지 않음 |

**사후 조건**
- 제출: [대기 요청](#tnt-pending-request)이 생기고 [중앙 MASTER](#tnt-central-roles)에게 [알림](#tnt-events-notifications)을 요청함
- 취소: 요청이 취소되고 [지자체 상태](#tnt-tenant-status)는 그대로

**입력**

| 항목 | 필수 |
|---|---|
| 요청 사유 | 제출 때 필수 |

**기본 흐름**
1. [지자체 MASTER](#tnt-tenant-master)가 요청 사유를 입력하고 요청한다. 종류는 [지자체 상태](#tnt-tenant-status)로 정해진다(준비 → 활성화, [운영 중지](#tnt-tenant-status) → 재개)
2. 시스템이 요청 제출 직전에 S1을 새로 실행한다. 최초 활성화는 지역 integration의 F-ITG-08에서 이관 준비 결과를 직접 조회하고 제출 수준(계정 사전 등록 완료, D-TNT-54)으로 판정한다. 종료 확정본이 아직 없어도 계정 사전 등록이 끝났으면 제출할 수 있다. 미리 [점검](#tnt-readiness-check)한 결과로 대신하지 않는다. 재개는 공통 5개만 점검한다.
3. 통과하면 시스템이 [대기 요청](#tnt-pending-request)을 만들고 [제출 때 점검](#tnt-request-checks) 결과를 함께 저장한다. 전환 지역이면 제출 시 확인한 정책 원본 차수와 확정 버전, integration이 준 사유(남은 단계)도 기록한다.
4. 시스템이 [중앙 MASTER](#tnt-central-roles)에게 [알림](#tnt-events-notifications)을 요청한다. 처리는 F-TNT-04로 이어진다

**대안 흐름**
- **A1. 미리 점검**(1 전, 시작 조건: 준비·[운영 중지](#tnt-tenant-status)이고 [대기 요청](#tnt-pending-request) 없음)
  1. [지자체 MASTER](#tnt-tenant-master)가 S1만 실행해 지금 준비 상황을 항목별로 본다. 요청은 만들지 않고, 여기서 끝내도 된다. 제출하려면 기본 흐름 1로 가고, 제출 때 S1을 다시 실행한다
- **A2. 취소**(4 뒤, 시작 조건: [대기 요청](#tnt-pending-request)이 있음)
  1. [지자체 MASTER](#tnt-tenant-master)가 [대기 요청](#tnt-pending-request)을 열어 거둔다
  2. 시스템이 요청을 취소로 바꾼다 → 끝

**예외 흐름**
- **E1**(1, A1-1): [지자체](#tnt-tenant)가 준비·[운영 중지](#tnt-tenant-status)가 아님 → 거절. 현재 상태 안내
- **E2**(1, A1-1): [대기 요청](#tnt-pending-request)이 이미 있음 → 거절. [대기 요청](#tnt-pending-request) 확인·취소 안내
- **E3**(2): S1 미통과 → 요청을 만들지 않음(반려와 다름). 항목별 사유와 준비할 곳 안내. 전환 지역의 계정 사전 등록이 끝나지 않았으면 integration이 준 남은 단계를 보여 준다. 준비한 뒤 다시 제출(F-TNT-04 '요청 처리 결과와 다음 행동')
- **E4**(A2-1): 요청이 이미 처리됨 → 거절. 현재 요청 상태 안내
- **E5**(3): 접수할 때 [지자체 상태](#tnt-tenant-status)가 바뀐 것을 확인함([운영 종료](#tnt-tenant-status) 등) → 접수하지 않음. 현재 상태 안내

**유스케이스 흐름도**(파랑: 기본 흐름, 초록: 대안 흐름, 회색 점선: 후속 흐름, 빨강: 예외 흐름)

```mermaid
flowchart TD
    classDef main fill:#E8F0FE,stroke:#3B6FD8,color:#1a1a1a
    classDef alt fill:#E6F4EA,stroke:#2E8B57,color:#1a1a1a
    classDef post fill:#F1F3F4,stroke:#80868B,stroke-dasharray:4 3,color:#1a1a1a
    classDef exc fill:#FCE8E6,stroke:#D93025,color:#1a1a1a
    classDef done fill:#3B6FD8,stroke:#3B6FD8,color:#ffffff

    B1["1. 요청 사유 입력, 요청"]:::main
    B2["2. 제출 직전 S1 실행<br/>최초 활성화 전환 여부 조회·대상이면 계정 사전 등록 완료와 정책 이관 확정 확인"]:::main
    B3["3. 대기 요청 생성, 점검 결과 저장"]:::main
    B4["4. 중앙 MASTER 알림 요청"]:::main
    E12["E1·E2 거절: 상태 안 맞음, 대기 요청 있음"]:::exc
    E3["E3 요청 안 만듦: S1 미통과"]:::exc
    E4["E4 거절: 이미 처리됨"]:::exc
    E5["E5 접수 안 함: 접수할 때 상태 바뀐 것 확인"]:::exc
    subgraph A1["A1. 미리 점검 (대기 요청 없음)"]
        A11["A1-1. S1만 실행해 지금 상황 확인"]:::alt
    end
    subgraph A2["A2. 취소 (대기 요청)"]
        A21["A2-1. 지자체 MASTER가 거둠"]:::alt
        A22["A2-2. 요청 취소"]:::alt
    end
    OK(["대기 요청 → F-TNT-04"]):::done

    A11 -->|"점검만 종료"| Checked(["현재 결과 확인"]):::done
    A11 -->|"제출할 때"| B1
    A11 -->|"상태 안 맞음·대기 요청 있음"| E12
    B1 -->|"상태 안 맞음·대기 요청 있음"| E12
    B1 --> B2
    B2 -->|"미통과"| E3
    B3 -->|"상태 바뀜"| E5
    B2 -->|"통과"| B3 --> B4 --> OK
    OK -->|"거둘 때"| A21
    A21 -->|"이미 처리됨"| E4
    A21 --> A22
```

**출력**: [점검](#tnt-readiness-check) 결과(항목, 결과, 사유, 묻는 곳), 요청 번호와 요청 상태

**요구사항**: RQ-078

**업무 규칙**: R-TNT-02, R-TNT-03, R-TNT-05

**연동**: S1(최초 활성화 시 지역 integration F-ITG-08 전환 준비 조회), EV-TNT-04

**결정**: D-TNT-08, D-TNT-09, D-TNT-16, D-TNT-19, D-TNT-22, D-TNT-26, D-TNT-42, D-TNT-54

---

### F-TNT-04 · 활성화·재개 요청 처리

**개요**: [중앙 MASTER](#tnt-central-roles)가 [대기 요청](#tnt-pending-request)과 [점검](#tnt-readiness-check) 결과를 확인하고 수락하거나 반려한다. 수락을 선택하면 시스템이 다시 [점검](#tnt-readiness-check)한다.

**행위자**: [중앙 MASTER](#tnt-central-roles)(주), S1의 묻는 곳(보조, [점검](#tnt-readiness-check))

**사전 조건**: 로그인한 [중앙 MASTER](#tnt-central-roles). [대기 요청](#tnt-pending-request)이 있음

**사후 조건**
- 수락: [지자체](#tnt-tenant) 활성, [상태 사유](#tnt-status-reason) 비움, 요청 수락, [지자체 MASTER](#tnt-tenant-master)에게 [알림](#tnt-events-notifications) 요청
- 반려: 요청 반려, [지자체 상태](#tnt-tenant-status) 그대로, [지자체 MASTER](#tnt-tenant-master)에게 [알림](#tnt-events-notifications) 요청

**입력**

| 항목 | 필수 | 흐름 조건 |
|---|---|---|
| 처리 | 필수 | 수락이면 기본 흐름, 반려면 A1 |
| [공문](#tnt-official-records) 문서번호·접수일 | 선택(수락 때) | 넣었을 때만 [작업 이력](#tnt-official-records)에 남김 |
| 반려 사유 | 선택(반려 때) | 넣었을 때만 [지자체 MASTER](#tnt-tenant-master) [알림](#tnt-events-notifications)에 담음 |

**기본 흐름**
1. [중앙 MASTER](#tnt-central-roles)가 요청 목록·상세(F-TNT-09)에서 [지자체](#tnt-tenant), 종류, 요청 사유, [제출 때 점검](#tnt-request-checks) 결과, 지금 기준 [점검](#tnt-readiness-check) 결과를 확인한다
2. [중앙 MASTER](#tnt-central-roles)가 수락한다. 수락을 눌렀다고 바로 활성이 되지는 않는다
3. 시스템이 수락 직전에 S1을 다시 실행한다. 최초 활성화는 지역 integration의 F-ITG-08에서 이관 준비 결과를 다시 직접 조회하고 개시 수준([이관 준비 완료](#tnt-migration-ready))으로 판정한다. 제출·상세 때의 통과 결과로 대체하지 않는다. 재개는 공통 5개만 [점검](#tnt-readiness-check)한다.
   - 원본이 정정되면 최신 차수를 다시 확인한다. 미확정, 제출보다 낮은 차수 또는 같은 차수의 다른 확정 버전은 E2다. 새 차수가 확정되고 S1이 통과하면 같은 요청에서 수락할 수 있다. 수락 시점의 전환 판정과 이관 근거를 제출 기록과 구분해 4에서 함께 저장한다.
4. 통과하고 그사이 [지자체](#tnt-tenant)와 요청이 바뀌지 않았을 때만, 시스템이 [지자체](#tnt-tenant) 활성과 요청 수락을 30초 대기 없이 즉시 함께 저장하고 [상태 사유](#tnt-status-reason)를 비운다. 수락 [공문](#tnt-official-records)을 넣었으면 [작업 이력](#tnt-official-records)에 붙인다
5. F-TNT-13으로 현재 상태를 갱신하고 EV-TNT-02 적용 확정과 EV-TNT-04 결과 알림 요청을 보낸다. 사본 갱신 전에는 신규 대여와 이용권 구매가 일시 거절될 수 있다. 최초 활성화이면 이 적용 확정의 실제 적용 시각이 [서비스 개시 시각](#tnt-service-start)이고, account(F-ACC-23)와 지역 integration이 이 값으로 이관 회원의 첫 로그인 허용과 3년 보관 기한을 정한다(D-ACC-67, D-ITG-51).

**대안 흐름**
- **A1. 반려**(2 대신, [중앙 MASTER](#tnt-central-roles)가 반려를 선택한 때)
  1. [중앙 MASTER](#tnt-central-roles)가 반려한다. 반려 사유는 넣지 않아도 된다
  2. 대기 상태를 다시 확인해 반려로 바꾸고 EV-TNT-04로 [알림](#tnt-events-notifications)을 요청한다. [지자체 상태](#tnt-tenant-status)는 그대로 두고 끝낸다.

**예외 흐름**
- **E1**(2, A1-1·2): 요청이 이미 처리됨(수락·반려·취소·무효) → 거절. 현재 요청 상태 안내
- **E2**(3): [수락 때 점검](#tnt-request-checks) 미통과 → 수락하지 않고 요청은 대기로 둠(반려가 아님). 항목별 사유 안내. 전환 지역의 이관 준비가 끝나지 않았으면 integration이 준 남은 단계(종료 확정본 대기, 종료 확정본 검증 중, 계정 등록·종료 요청 결과 대기 등)를 보여 준다. 원인을 해결한 뒤 같은 요청에서 다시 수락할 수 있음
- **E3**(4): 그사이 [지자체](#tnt-tenant)나 요청이 바뀜 → 거절. 새로 고쳐 실제 결과를 확인한 뒤 다시

**요청 처리 결과와 다음 행동**

| 상황 | 요청 상태 | [지자체 상태](#tnt-tenant-status) | 다음 행동 |
|---|---|---|---|
| [제출 때 점검](#tnt-request-checks) 미통과(F-TNT-03 E3) | 요청을 만들지 않음 | 그대로 | [지자체 MASTER](#tnt-tenant-master)가 빠진 항목을 준비하고 다시 제출 |
| [수락 때 점검](#tnt-request-checks) 미통과(E2) | 대기 그대로 | 그대로 | 원인을 해결한 뒤 [중앙 MASTER](#tnt-central-roles)가 같은 요청에서 다시 수락. 전환 지역은 이관 준비 완료까지 개시를 미룸 |
| 반려(A1) | 반려로 끝남 | 그대로 | [지자체 MASTER](#tnt-tenant-master)가 결과를 보고 필요하면 새 요청 제출 |
| 다른 관리자가 먼저 처리함(E1·E3) | 먼저 처리된 결과 | 먼저 처리된 결과 | 새로 고쳐 실제 결과 확인 |
| 수락 성공 | 수락 | 활성 | 이때부터 시민 신규 이용 허용 |

**전환 지역의 서비스 개시 시각**(D-TNT-54) · 활성화는 예정으로 걸 수 없고 수락이 통과한 때 즉시 적용한다(D-TNT-45). 따라서 서비스 개시 시각은 [중앙 MASTER](#tnt-central-roles)가 수락한 시각이다.

1. [지자체 MASTER](#tnt-tenant-master)는 계정 사전 등록이 끝난 뒤 미리 요청을 제출해 [대기 요청](#tnt-pending-request)으로 둔다(F-TNT-03).
2. [중앙 MASTER](#tnt-central-roles)는 기존 서비스 거래 마감(종료일 22:00(안)) 다음 날 04:00(안)에 대기 요청 상세(F-TNT-09)에서 지금 결과가 준비 완료인지 보고 수락한다. 그보다 먼저 눌러도 integration이 준비 완료를 답하기 전이면 E2로 수락되지 않는다.
3. 04:00(안)에 준비 완료가 아니면 수락하지 않고 개시를 미룬다. 요청은 대기로 남고, integration의 처리가 끝난 뒤 같은 요청에서 다시 수락한다. 미룬 동안 지자체는 준비 상태이고 시민 신규 이용과 이관 회원의 첫 로그인은 열리지 않는다.

개시를 미루는 데 새 상태나 주기 작업을 두지 않는다. 개시는 사람의 수락으로만 적용하고, 정한 시각에 자동으로 개시하는 기능(활성화 예정)은 만들지 않는다(D-TNT-54). 개시를 미뤘을 때 시민과 기존 기관에 알리는 일은 기존 기관의 공고에 맡기고 tenant는 알림을 만들지 않는다(D-TNT-57).

예: 처음 운영을 시작하는 [지자체](#tnt-tenant)의 활성화. [운영 중지](#tnt-tenant-status)에서 재개하는 요청도 같은 순서이고, 수락 전까지 [지자체 상태](#tnt-tenant-status)는 [운영 중지](#tnt-tenant-status)로 남는다.

| 어디까지 진행했나 | [지자체 상태](#tnt-tenant-status) | 요청 상태 | 다음 행동 |
|---|---|---|---|
| 미리 [점검](#tnt-readiness-check)만 통과 | 준비 | 없음 | [지자체 MASTER](#tnt-tenant-master)가 사유를 넣고 제출 |
| [제출 때 점검](#tnt-request-checks) 통과 | 준비 | 대기 | [중앙 MASTER](#tnt-central-roles)가 요청을 검토 |
| [수락 때 점검](#tnt-request-checks) 미통과 | 준비 | 대기 | 문제를 해결한 뒤 같은 요청에서 다시 수락 |
| [수락 때 점검](#tnt-request-checks) 통과, 저장 | 활성 | 수락 | 시민 신규 이용 시작 |

**유스케이스 흐름도**(파랑: 기본 흐름, 초록: 대안 흐름, 회색 점선: 후속 흐름, 빨강: 예외 흐름)

```mermaid
flowchart TD
    classDef main fill:#E8F0FE,stroke:#3B6FD8,color:#1a1a1a
    classDef alt fill:#E6F4EA,stroke:#2E8B57,color:#1a1a1a
    classDef post fill:#F1F3F4,stroke:#80868B,stroke-dasharray:4 3,color:#1a1a1a
    classDef exc fill:#FCE8E6,stroke:#D93025,color:#1a1a1a
    classDef done fill:#3B6FD8,stroke:#3B6FD8,color:#ffffff

    B1["1. 요청 확인(F-TNT-09)"]:::main
    B2["2. 수락 선택(공문 선택 입력)"]:::main
    B3["3. 수락 직전 S1 재실행<br/>전환 여부·이관 준비 완료·최신 이관 확정 재확인(최초 활성화)"]:::main
    B4["4. 변경 없으면 활성·수락 확정, 입력된 공문만 기록"]:::main
    B5["5. Redis 갱신, 상태 변경 이벤트와 알림 요청"]:::main
    E1["E1 거절: 이미 처리됨"]:::exc
    E2["E2 수락 안 함, 대기 유지"]:::exc
    E3["E3 거절: 다른 변경이 먼저"]:::exc
    subgraph A1["A1. 반려 (2 대신)"]
        A11["A1-1. 반려(사유 선택)"]:::alt
        A12["A1-2. 요청 반려, 알림 요청"]:::alt
    end
    OK(["활성"]):::done

    B1 --> B2
    B1 -->|"반려"| A11
    B2 -->|"이미 처리됨"| E1
    A11 -->|"이미 처리됨"| E1
    A11 --> A12
    A12 -->|"이미 처리됨"| E1
    B2 --> B3
    B3 -->|"미통과"| E2
    B3 -->|"통과"| B4
    B4 -->|"다른 변경이 먼저"| E3
    B4 --> B5 --> OK
```

**출력**: 요청 상태, 수락 뒤 [지자체 상태](#tnt-tenant-status), [수락 때 점검](#tnt-request-checks) 결과

**요구사항**: RQ-078

**업무 규칙**: R-TNT-01, R-TNT-02, R-TNT-03, R-TNT-05

**연동**: S1(최초 활성화 시 지역 integration F-ITG-08 전환 준비 재조회), EV-TNT-02, EV-TNT-04, F-TNT-13·20

**결정**: D-TNT-08, D-TNT-09, D-TNT-10, D-TNT-19, D-TNT-22, D-TNT-26, D-TNT-42, D-TNT-54, D-TNT-55, D-TNT-57

---

### F-TNT-05 · 운영 중지 예정 관리

**개요**: 운영 중지 시각을 지정하고 적용 전에 교체하거나 취소한다. 기존 대여 반납·미납 납부·환불·정산은 계속된다.

**행위자**: 소속 지자체 MASTER 또는 중앙 MASTER

**사전 조건**: 활성 지자체. 교체·취소는 유효한 중지 예정이 있어야 한다.

**사후 조건**: 예약과 작업 이력만 변경한다. 실제 중지 뒤에는 중지한 역할에 관계없이 F-TNT-03으로 재개를 요청한다.

**입력**

| 항목 | 필수 | 흐름 조건 |
|---|---|---|
| 작업·사유 | 필수 | 등록·교체·취소 시 중앙 MASTER만 공문 문서번호·접수일 필수 |
| 적용 시각 | 등록·교체 | 즉시 또는 시각 지정(R-TNT-08) |
| 기준 버전·대상 예약 번호 | 웹이 자동 전송 | 예약 번호는 교체·취소에만 필요 |

**기본 흐름**

1. 관리자가 중지 작업과 사유·근거를 입력한다. 등록·교체 시 적용 시각을 선택한다.
2. 시스템이 대상과 권한(교체·취소 시 R-TNT-08 등록 주체 확인안 포함), 입력값, 기준 버전, 기존 예약과 시각을 확인한다.
3. 새 예약과 작업 이력을 저장하고 EV-TNT-02 예정 등록을 보낸다. 현재 상태와 적용 시각을 안내한다.

**대안 흐름**

- **A1. 교체**(2, 유효한 예약의 시각 변경)
  1. 교체 이력을 남기고 기존 예약을 대체한다. 새 시각과 이전 번호를 담은 예정 교체 한 건을 보낸다. 새 시각을 안내하고 P1로 이어진다.
- **A2. 취소**(2, 유효한 예약 취소)
  1. 해당 예약만 해제하고 작업 이력을 남긴다. 더 큰 번호로 예정 취소를 알리고 현재 상태를 안내한 뒤 끝낸다.

**후속 흐름**

- **P1. 적용**(3 또는 A1 이후, 유효한 적용 시각 도래)
   1. 지역 rental과 billing은 각자 사본으로 신규 대여·주문을 차단한다. 이전에 승인된 대여와 생성된 주문은 유지한다. tenant는 F-TNT-19에서 유효한 예약을 적용한다.

**예외 흐름**

- **E1**(2): 활성 아님, 중앙 MASTER 공문 누락 또는 중앙 중지 예정을 지자체에서 변경하려는 경우(운영 협의안) → 저장하지 않고 사유를 안내한다.
- **E2**(2): 최소 대기 미달 → 가능한 첫 시각을 안내한다. 기존 예약은 유지한다.
- **E3**(2): 버전·예약 충돌 또는 적용 시각 도래 → 변경을 거절하고 F-TNT-08에서 최신 결과를 확인하도록 안내한다.

**유스케이스 흐름도**

```mermaid
flowchart TD
    classDef main fill:#E8F0FE,stroke:#3B6FD8,color:#1a1a1a
    classDef alt fill:#E6F4EA,stroke:#2E8B57,color:#1a1a1a
    classDef post fill:#F1F3F4,stroke:#80868B,stroke-dasharray:4 3,color:#1a1a1a
    classDef exc fill:#FCE8E6,stroke:#D93025,color:#1a1a1a
    classDef done fill:#3B6FD8,stroke:#3B6FD8,color:#ffffff
    B1["1. 작업과 근거 입력"]:::main --> B2["2. 상태·권한·근거·버전·시각 확인"]:::main
    B2 -->|"신규"| B3["3. 중지 예정 저장·사전 통지"]:::main
    subgraph A1["A1. 유효한 예약의 시각 변경"]
        A11["A1-1. 한 건으로 교체 통지"]:::alt
    end
    subgraph A2["A2. 유효한 예약 취소"]
        A21["A2-1. 예약 해제·취소 통지"]:::alt
    end
    subgraph P1["P1. 유효한 예약의 적용 시각 도래"]
        P11["P1-1. 신규 대여·주문 차단, F-TNT-19 예정 적용"]:::post
    end
    B2 -->|"교체"| A11
    B2 -->|"취소"| A21
    B2 -->|"대상·권한·입력 오류"| E1["E1. 거절"]:::exc
    B2 -->|"최소 대기 미달"| E2["E2. 가능한 시각 안내"]:::exc
    B2 -->|"충돌·시각 도래"| E3["E3. 최신 결과 확인"]:::exc
    B3 --> OK(["현재 상태 유지·예정 안내"]):::done
    A11 --> OK
    A21 --> EndCancel(["현재 상태 유지·취소 안내"]):::done
    OK -.->|"유효한 예약의 시각 도래"| P11
```

**출력**: 현재 상태, 예약 번호와 적용 시각 또는 취소 결과, 중지 영향과 재개 방법

**요구사항**: RQ-078

**업무 규칙**: R-TNT-01, R-TNT-03, R-TNT-05, R-TNT-06, R-TNT-08

**연동**: EV-TNT-02, F-TNT-19·20

**결정**: D-TNT-11·16·20·31, D-TNT-45·46

**미정**: 최소 대기시간·교체 권한·미확인 경보 기준·구매 사전 안내(5.2 제안)


---

### F-TNT-06 · 운영 종료 예정 관리

**개요**: 운영 종료 시각을 지정하고 적용 전에 교체하거나 취소한다. 준비 이력에 따른 등록 취소 여부는 실제 적용 때 결정한다.

**행위자**: 중앙 MASTER

**사전 조건**: 지자체가 등록 대기·준비·활성·운영 중지 중 하나. 교체·취소는 유효한 종료 예정이 있어야 한다.

**사후 조건**: 예약과 작업 이력만 변경한다. 대기 요청과 기존 계정을 유지한다.

**입력**

| 항목 | 필수 | 흐름 조건 |
|---|---|---|
| 작업·사유·공문 문서번호와 접수일 | 필수 | 등록·교체·취소 모두 |
| [확인 문구](#tnt-confirmation-text) | 필수 | 대상 지자체 번호와 일치 |
| 적용 시각 | 등록·교체 | 즉시 또는 시각 지정(R-TNT-08) |
| 기준 버전·대상 예약 번호 | 웹이 자동 전송 | 예약 번호는 교체·취소에만 필요 |

**기본 흐름**

1. 관리자가 종료 작업과 사유·근거를 입력한다. 등록·교체 시 적용 시각을 선택한다.
2. 시스템이 대상과 권한, 입력값, 기준 버전, 기존 예약과 시각을 확인한다.
3. 새 예약과 작업 이력을 저장하고 EV-TNT-02 예정 등록을 보낸다. 현재 상태와 적용 시각을 안내한다.

**대안 흐름**

- **A1. 교체**(2, 유효한 예약의 시각 변경)
  1. 교체 이력을 남기고 기존 예약을 대체한다. 새 시각과 이전 번호를 담은 예정 교체 한 건을 보낸다. 새 시각을 안내하고 P1로 이어진다.
- **A2. 취소**(2, 유효한 예약 취소)
  1. 해당 예약만 해제하고 작업 이력을 남긴다. 더 큰 번호로 예정 취소를 알리고 현재 상태를 안내한 뒤 끝낸다.

**후속 흐름**

- **P1. 적용**(3 또는 A1 이후, 유효한 적용 시각 도래)
   1. 지역 rental과 billing은 각자 사본으로 신규 대여·주문을 차단한다. 이전에 승인된 대여와 생성된 주문은 유지한다. tenant는 F-TNT-19에서 유효한 예약을 적용한다.

**예외 흐름**

- **E1**(2): 이미 종료했거나 공문 누락·확인 문구 불일치 → 저장하지 않고 사유를 안내한다.
- **E2**(2): 최소 대기 미달 → 가능한 첫 시각을 안내한다. 기존 예약은 유지한다.
- **E3**(2): 버전·예약 충돌 또는 적용 시각 도래 → 변경을 거절하고 F-TNT-08에서 최신 결과를 확인하도록 안내한다.

**유스케이스 흐름도**

```mermaid
flowchart TD
    classDef main fill:#E8F0FE,stroke:#3B6FD8,color:#1a1a1a
    classDef alt fill:#E6F4EA,stroke:#2E8B57,color:#1a1a1a
    classDef post fill:#F1F3F4,stroke:#80868B,stroke-dasharray:4 3,color:#1a1a1a
    classDef exc fill:#FCE8E6,stroke:#D93025,color:#1a1a1a
    classDef done fill:#3B6FD8,stroke:#3B6FD8,color:#ffffff
    B1["1. 작업과 근거 입력"]:::main --> B2["2. 상태·근거·버전·시각 확인"]:::main
    B2 -->|"신규"| B3["3. 종료 예정 저장·사전 통지"]:::main
    subgraph A1["A1. 유효한 예약의 시각 변경"]
        A11["A1-1. 한 건으로 교체 통지"]:::alt
    end
    subgraph A2["A2. 유효한 예약 취소"]
        A21["A2-1. 예약 해제·취소 통지"]:::alt
    end
    subgraph P1["P1. 유효한 예약의 적용 시각 도래"]
        P11["P1-1. 신규 대여·주문 차단, F-TNT-19 예정 적용"]:::post
    end
    B2 -->|"교체"| A11
    B2 -->|"취소"| A21
    B2 -->|"대상·입력 오류"| E1["E1. 거절"]:::exc
    B2 -->|"최소 대기 미달"| E2["E2. 가능한 시각 안내"]:::exc
    B2 -->|"충돌·시각 도래"| E3["E3. 최신 결과 확인"]:::exc
    B3 --> OK(["현재 상태 유지·예정 안내"]):::done
    A11 --> OK
    A21 --> EndCancel(["현재 상태 유지·취소 안내"]):::done
    OK -.->|"유효한 예약의 시각 도래"| P11
```

**출력**: 현재 상태, 예약 번호와 적용 시각 또는 취소 결과, 종료·정리 영향

**요구사항**: RQ-078

**업무 규칙**: R-TNT-01, R-TNT-03, R-TNT-05, R-TNT-06, R-TNT-08

**연동**: EV-TNT-02, F-TNT-19·20

**결정**: D-TNT-03·12·17·25·28·35·44, D-TNT-45·46

**미정**: 최소 대기시간·교체 권한·미확인 경보 기준·구매 사전 안내(5.2 제안)

**운영 종료 후 담당과 처리 시점**

| 담당 | 처리 | 적용 기준 |
|---|---|---|
| tenant, 지역 rental, billing | tenant가 예정과 확정을 구분해 통지. 지역 rental과 billing은 각자 사본으로 새 대여·주문 차단. 기존 대여의 반납과 기존 주문 결제, 미납 납부·환불은 계속 처리 | 공통 설계 8장, D-BIL-20·22 |
| account | 실제 종료 확정 반영 시 해당 번호의 [지자체 관리자](#tnt-tenant-admin)·[배송기사](#tnt-delivery-driver) 계정 중지와 기존 세션 종료. 반영 전에는 로그인 가능성이 있음 | 계정·세션 중지는 확정, 반영 시간 목표는 협의 |
| policy | 실제 종료 시각과 같거나 늦게 시행하도록 정한 예약은 이미 시행으로 표시돼도 정정하고 해당 공지만 내림 요청. 이전 시행 이력·확정 거래 보존 | F-POL-16, 사본 정정은 협의 |
| bike·station·integration | 새 등록과 전송·재전송 차단. 기존 자산은 결과만 확인하고 회원 임시 본문은 정리. 뒤늦은 회원 응답은 근거만 유지 | F-ITG-14·15 |
| integration·account·billing·mileage·rental·payment | account만 미확정 계정 등록을 인수한다. 이용권·마일리지·과거 대여·기존 서비스 결제는 F-ITG-11 대조 후 tenant가 저장 결과를 직접 재조회한다. 첫 로그인 대기로 권리 자료를 보내지 않은 회원의 보관 자료는 종료 적용 확정 때 integration이 ‘미전송 종료’로 닫고 파기하며 tenant는 건수만 받는다(D-TNT-56). 미완료 회원 안내 대상은 별도 명단으로 전달(전송 규격 제안) | F-TNT-12·F-ITG-11. 계정 미연결·파기 시 기존 기관 공고로 문의처 안내, 일반 공지는 로그인 후 보완(F-ACC-08·F-NTF-05 연동 제안) |
| field-ops·rental, [중앙 MASTER](#tnt-central-roles) | 종료 예정 중에는 기사에게 하차·입고만 안내하고 취소 시 안내를 거둠. 종료 적용 확정 후 신규 운송을 막고 중앙 MASTER가 인계 증빙 확인 | FieldOps F-FOP-10·D-FOP-09. 인계 증빙과 정상 하차·고장 입고 반영을 모두 확인할 때까지 잔여 수량에 포함 |
| report, [중앙 MASTER](#tnt-central-roles) | 운영 종료를 이유로 남은 신고를 자동 종결하지 않음. 종료 확정 후 중앙 MASTER가 Gateway를 거쳐 지역 report에서 미종결 신고를 처리하고 후속 조치 완료를 확인 | D-GWY-11·R-RPT-01. 중앙 GENERAL은 집계만 조회. 철거 뒤 지역 전달 금지 |
| [중앙 MASTER](#tnt-central-roles), rental | [결과 확인 중](#tnt-pending-result)인 대여 처리, 신고에 따른 보정과 요금 반영 | 남은 대여 수는 지역 rental이 판단 |
| billing, 지역 rental | 실제 적용 확정 후 이용권 보유자·대여 중 시민에게 각각 안내 요청 | 공통 설계 8장. 구매 전 안내는 5.2 제안 |
| mileage | 적용 확정의 실제 적용 시각을 기준으로 적립 대상을 판정. 예정만으로 지급을 보류하지 않음 | 하루 한 번 F-TNT-14로 사본 대조, 적용 이력 누락은 F-TNT-18로 복구 |
| tenant, station | 활성화 이력이 있는 지역만 [정리 완료](#tnt-cleanup) 전까지 반납만 가능으로 표시 | R-TNT-01, [지도용 목록](#tnt-map-list) 연동(F-STN-01) |
| 서비스 담당자, 인프라 | F-TNT-12에서 계정 인수·이관 결과·유형별 경로 검증 및 인프라 최종 확인 후 지역 서비스와 전용 [스키마](#tnt-schema) 철거 | 경로 전환 순서 확정(D-GWY-19) · Gateway 결과는 EV-INF-04·05, 철거 결과는 EV-INF-01 |

---

### F-TNT-07 · 지자체 정보 수정

**개요**: [중앙 MASTER](#tnt-central-roles)가 [지자체 이름](#tnt-tenant), [공식 지자체 코드](#tnt-official-code), [지도 영역](#tnt-map-bounds)을 고친다. [지자체 번호](#tnt-tenant-number)는 바꾸지 않는다.

**행위자**: [중앙 MASTER](#tnt-central-roles)

**사전 조건**: 로그인한 [중앙 MASTER](#tnt-central-roles). [지자체](#tnt-tenant)가 [운영 종료](#tnt-tenant-status)가 아님

**사후 조건**: 실제로 달라진 항목만 변경한다. [지자체 번호](#tnt-tenant-number)는 유지한다.

**입력**

| 항목 | 필수 | 흐름 조건 |
|---|---|---|
| 새 이름 | 선택 | R-TNT-07에 따라 A2 또는 E2 |
| 새 [지도 영역](#tnt-map-bounds) | 선택 | |
| 새 [공식 지자체 코드](#tnt-official-code) | 선택 | R-TNT-07에 따라 A2 또는 E2 |
| 사유 | 선택 | |
| [공문](#tnt-official-records) 문서번호·접수일 | 선택 | |
| [기준 버전](#tnt-baseline-version) | 필수(관리자 웹이 자동으로 보냄) | 지금 [지자체](#tnt-tenant) 버전과 다르면 거절(E3) |

[기준 버전](#tnt-baseline-version)은 상세(F-TNT-08)를 열 때 받은 [지자체](#tnt-tenant) 버전, 곧 그 정보가 몇 번째 변경본인지 나타내는 번호입니다. 화면을 연 뒤 다른 관리자가 저장한 값을 모르고 덮어쓰지 않으려고 저장 요청에 함께 보냅니다.

**기본 흐름**
1. [중앙 MASTER](#tnt-central-roles)가 새 값을 입력하고 저장한다. 관리자 웹이 [기준 버전](#tnt-baseline-version)을 함께 보낸다
2. 시스템이 [기준 버전](#tnt-baseline-version)을 확인한다. 이름 또는 [공식 지자체 코드](#tnt-official-code)가 달라질 때는 R-TNT-07을 적용한다. 변경 내용과 [작업 이력](#tnt-official-records)을 저장한다. [기준 버전](#tnt-baseline-version)을 갱신한다.
3. [정보 변경 번호](#tnt-info-change-number)를 1 올리고 EV-TNT-03을 보낸다. [지도 영역](#tnt-map-bounds) 변경은 다음 F-TNT-10 목록 조회부터 반영한다.

**대안 흐름**
- **A1. 바꿀 값 없음**(2, 시작 조건: 새 값이 지금 값과 같음): 변화 없이 끝난다. station의 이름 사본 충돌은 관리자 수정과 분리해 D-TNT-48의 정정 절차로 처리한다.
- **A2. 과거 기록 대조**(2, 변경하려는 이름이나 코드가 [정리 완료](#tnt-cleanup) 기록에만 일치): F-TNT-01 A1의 비교표로 확인한다. 수정하면 1로, 확인하면 2의 저장 직전 재검사로 간다. 취소하면 저장 없이 끝낸다.

**예외 흐름**
- **E1**(1): [지자체](#tnt-tenant)가 [운영 종료](#tnt-tenant-status) → 거절
- **E2**(2): [정리 완료](#tnt-cleanup) 전인 다른 [지자체](#tnt-tenant)와 새 이름 또는 [공식 지자체 코드](#tnt-official-code)가 같음 → 거절. 겹치는 기록 안내
- **E3**(2): [기준 버전](#tnt-baseline-version)이 지금 버전과 다름(화면을 연 뒤 다른 관리자가 먼저 저장) → 이번 수정은 저장하지 않음. 최신 상세를 다시 열어 바뀐 내용을 확인한 뒤 필요한 수정만 다시

**유스케이스 흐름도**(파랑: 기본 흐름, 초록: 대안 흐름, 회색 점선: 후속 흐름, 빨강: 예외 흐름)

```mermaid
flowchart TD
    classDef main fill:#E8F0FE,stroke:#3B6FD8,color:#1a1a1a
    classDef alt fill:#E6F4EA,stroke:#2E8B57,color:#1a1a1a
    classDef post fill:#F1F3F4,stroke:#80868B,stroke-dasharray:4 3,color:#1a1a1a
    classDef exc fill:#FCE8E6,stroke:#D93025,color:#1a1a1a
    classDef done fill:#3B6FD8,stroke:#3B6FD8,color:#ffffff

    B1["1. 새 값 입력과 기준 버전 전송"]:::main
    B2["2. 버전·중복 검사 후 변경 기록"]:::main
    B3["3. 정보 변경 번호 갱신과 이벤트 발행"]:::main
    subgraph A1["A1. 변경 없음"]
        A11["A1-1. 그대로 종료"]:::alt
    end
    subgraph A2["A2. 정리 완료 기록만 일치"]
        A21["A2-1. 과거 기록과 대조"]:::alt
    end
    E1["E1. 운영 종료"]:::exc
    E2["E2. 중복 거절"]:::exc
    E3["E3. 기준 버전 다름"]:::exc
    Stop(["수정 취소"]):::done
    OK(["수정됨"]):::done
    B1 --> B2 --> B3 --> OK
    B1 -->|"운영 종료"| E1
    B2 -->|"중복"| E2
    B2 -->|"버전 충돌"| E3
    B2 -->|"같은 값"| A11
    B2 -->|"대조 필요"| A21
    A21 -->|"수정"| B1
    A21 -->|"확인"| B2
    A21 -->|"취소"| Stop
```

**출력**: 저장된 이름·[공식 지자체 코드](#tnt-official-code)·[지도 영역](#tnt-map-bounds)

**요구사항**: (확인 필요)

**업무 규칙**: R-TNT-03, R-TNT-04, R-TNT-05, R-TNT-06, R-TNT-07

**연동**: EV-TNT-03

**결정**: D-TNT-02, D-TNT-18, D-TNT-48

**미정**: 행정구역 개편 시 공식 코드 확인 방법과 지도 갱신 범위([5.2 제안](#tnt-open))

---

### F-TNT-08 · 지자체 목록·상세(관리자)

**개요**: [중앙 관리자](#tnt-central-admin)는 전체 [지자체](#tnt-tenant)를 목록과 상세로 보고, [지자체 관리자](#tnt-tenant-admin)는 [소속 지자체](#tnt-home-tenant) 상세를 본다.

**행위자**: [중앙 관리자](#tnt-central-admin), [지자체 관리자](#tnt-tenant-admin)

**사전 조건**: 로그인한 관리자. [지자체 관리자](#tnt-tenant-admin)는 [소속 지자체](#tnt-home-tenant)만

**기본 흐름**
1. [중앙 관리자](#tnt-central-admin)가 목록에서 조건으로 [지자체](#tnt-tenant)를 찾는다
2. 대상의 상세를 열면 tenant가 기본 정보와 [기준 버전](#tnt-baseline-version)을 돌려준다. [지자체 관리자](#tnt-tenant-admin)는 [소속 지자체](#tnt-home-tenant) 상세를 바로 연다.
3. 관리자 웹은 [지자체 번호](#tnt-tenant-number)로 account(F-ACC-12)에 [지자체 MASTER](#tnt-tenant-master) 정보를 별도로 조회한다. tenant의 상세 조회는 account를 호출하지 않는다.

**보여 주는 것**

| 화면 | 내용 |
|---|---|
| 목록 | [지자체 번호](#tnt-tenant-number), [공식 지자체 코드](#tnt-official-code), 이름, 등록 시각, [지자체 상태](#tnt-tenant-status), [배포 상태](#tnt-deployment), [발급 상태](#tnt-issuance-status), [대기 요청](#tnt-pending-request)과 [정리 완료](#tnt-cleanup) 여부. 상태·대기 여부로 거르고 이름·번호·코드로 검색 |
| 상세 | 기본 정보와 [기준 버전](#tnt-baseline-version), 등록 [공문](#tnt-official-records), [상태 사유](#tnt-status-reason), 종료 유형, [판정값](#tnt-decision-flags), 배포 결과와 실패 사유, [발급 상태](#tnt-issuance-status), [대기 요청](#tnt-pending-request), [정리 완료](#tnt-cleanup) 시각, [작업 이력](#tnt-official-records), 현재 가능한 작업, 유효한 예정 상태·시각·예약 번호, 현재 적용 번호와 최신 변경 번호 |

- [지자체 MASTER](#tnt-tenant-master)의 [고정 로그인 ID](#tnt-login-id)와 담당자 이름은 tenant 응답에 없습니다. 관리자 웹이 기본 흐름 3에서 account 결과에 따라 아래처럼 보여 줍니다

| account 조회 결과 | 화면 표시 |
|---|---|
| 해당 번호의 [지자체 MASTER](#tnt-tenant-master)가 있음 | [고정 로그인 ID](#tnt-login-id)와 담당자 이름 |
| 해당 번호의 계정이 없음 | 표시할 정보 없음 |
| 응답 없음 | 담당자 정보 확인 불가 |

- 단순 조회는 [발급 상태](#tnt-issuance-status)를 바꾸지 않습니다. [발급 결과 미확인](#tnt-issuance-status) 중 account에서 기존 ID가 보여도 상태 복구는 F-TNT-16 또는 F-TNT-11에서 처리합니다. [중앙 MASTER](#tnt-central-roles)는 배포 완료·[등록 대기](#tnt-tenant-status)일 때 [미발급](#tnt-issuance-status)이면 발급을, [발급 결과 미확인](#tnt-issuance-status)이면 결과 확인 및 재요청을 선택합니다(F-TNT-16). [발급됨](#tnt-issuance-status) 또는 [운영 종료](#tnt-tenant-status)이면 두 작업을 제공하지 않습니다.
- 관리자 웹은 변경 요청에 [기준 버전](#tnt-baseline-version)을 함께 보냅니다(R-TNT-06).

**예외 흐름**
- **E1**(2): [지자체 관리자](#tnt-tenant-admin)가 다른 [지자체](#tnt-tenant) 상세를 보려 함 → 거절

**요구사항**: RQ-061

**업무 규칙**: R-TNT-01, R-TNT-03, R-TNT-06

---

### F-TNT-09 · 활성화·재개 요청 목록·상세

**개요**: [중앙 관리자](#tnt-central-admin)는 모든 [지자체](#tnt-tenant)의 [활성화·재개 요청](#tnt-activation-request)을, [지자체 관리자](#tnt-tenant-admin)는 [소속 지자체](#tnt-home-tenant)의 요청을 본다. [중앙 MASTER](#tnt-central-roles)는 여기서 처리할 요청을 고른다(F-TNT-04).

**행위자**: [중앙 관리자](#tnt-central-admin), [지자체 관리자](#tnt-tenant-admin)

**사전 조건**: 로그인한 관리자. [지자체 관리자](#tnt-tenant-admin)는 [소속 지자체](#tnt-home-tenant)만

**기본 흐름**
1. 관리자가 요청 목록을 연다. 기본은 [대기 요청](#tnt-pending-request)이 먼저, 제출 시각이 오래된 순이다
2. [대기 요청](#tnt-pending-request) 상세에서는 제출 때 저장한 결과와 지금 S1을 실행한 결과를 나란히 보여 준다. 최초 활성화는 지역 integration의 F-ITG-08에서 전환 준비 결과도 참고용으로 조회해 개시 수준(이관 준비 완료)으로 보여 주고, 재개는 공통 5개만 [점검](#tnt-readiness-check)한다. 준비 완료가 아니면 integration이 준 남은 단계를 함께 보여 준다. 지금 결과는 요청 상태를 바꾸지 않는다. 수락 직전 F-TNT-04에서 다시 [점검](#tnt-readiness-check)한다.

**보여 주는 것**

| 화면 | 내용 |
|---|---|
| 목록 | [지자체 번호](#tnt-tenant-number)·이름, 종류(활성화·재개), 요청 상태, 요청 사유, 제출 시각, 처리 시각. 요청 상태·종류·[지자체](#tnt-tenant)로 거름 |
| 상세 | 목록 내용, 요청자, [제출 때 점검](#tnt-request-checks) 결과, 지금 기준 [점검](#tnt-readiness-check) 결과(대기일 때), 처리자, 반려 사유, 수락 [공문](#tnt-official-records) |

**예외 흐름**
- **E1**(2): [지자체 관리자](#tnt-tenant-admin)가 다른 [지자체](#tnt-tenant)의 요청을 보려 함 → 거절

**요구사항**: RQ-078

**업무 규칙**: R-TNT-02, R-TNT-03

**연동**: S1([대기 요청](#tnt-pending-request) 상세만, 최초 활성화는 지역 integration F-ITG-08 전환 준비 결과 참고)

**결정**: D-TNT-08, D-TNT-09, D-TNT-42, D-TNT-54

**미정**: 공통 설계 10.1에 대기 상세의 참고용 조회를 명시하는 방안([5.2 제안](#tnt-open))

---

### F-TNT-10 · 지자체 선택 목록·지도용 목록

**개요**: 시민 앱에 선택 가능한 [지자체](#tnt-tenant)와 지도에서 조회할 [지자체](#tnt-tenant)를 용도별로 제공한다. 앱은 로그인 없이 조회할 수 있다. policy에는 가입 동의 대상인 활성 [지자체](#tnt-tenant) 전체를 제공한다.

**행위자**: 시민, 시민 앱, policy(F-POL-04)

**사전 조건**: 앱은 없음. 내부 조회는 policy의 서비스 호출만 허용한다.

**기본 흐름**
1. 앱이 선택용 또는 지도용으로 목록을 요청한다. policy는 가입·이관 첫 로그인 동의 목록을 만들 때 선택용 기준으로 한 번에 요청한다.
2. tenant가 원본으로 R-TNT-01을 적용해 해당 목록을 이름순으로 제공한다.

**보여 주는 것**

| 용도 | 포함 조건 | 제공 정보 |
|---|---|---|
| 선택용 | 활성 | [지자체 번호](#tnt-tenant-number)·이름·[지도 영역](#tnt-map-bounds) |
| 지도용 | 활성, [운영 중지](#tnt-tenant-status), 해당 번호로 활성화한 이력이 있고 [정리 완료](#tnt-cleanup) 전인 [운영 종료](#tnt-tenant-status) 지역 | [지자체 번호](#tnt-tenant-number)·이름·[지도 영역](#tnt-map-bounds) |
| policy 내부 조회 | 활성 전체(선택용과 동일) | [지자체 번호](#tnt-tenant-number)·이름, 전체 건수 |

**통합 지도 연동**

- [지도용 목록](#tnt-map-list)에는 반납 전용 지역도 포함한다(F-STN-01·D-STN-03). tenant는 지역의 노출 여부를 정하고, station은 개별 대여소에서 실제로 반납할 수 있는지 판단한다.
- 전국 화면에서는 지도용 목록만 받는다. 시민이 지자체 한 곳을 고르면 앱이 해당 영역으로 이동하고 Gateway를 거쳐 그 지역의 station만 조회한다. 다른 지역을 보려면 목록에서 다시 선택한다. 대여소 지도·이름 검색은 F-STN-01에서 처리한다.
- Gateway가 410(`GWY_TENANT_REMOVED`)으로 철거를 알리면 해당 번호의 station 요청을 중단한다. 과거 이용 내역은 이전 번호로 중앙 rental에서 조회한다. 미등록이나 일시 장애·무응답을 철거로 간주하지 않는다. 일시 장애면 기존 표시를 유지하고 재시도를 안내한다(D-GWY-14, D-STN-12).
- **앱 처리(제안)** · 철거된 번호의 지도 표시·대여소·검색 결과·선택 상태만 즉시 지운 뒤 [지도용 목록](#tnt-map-list)을 자동으로 다시 받는다. 기존 001과 같은 이름으로 재등록된 015는 지우지 않는다. 다른 지역을 임의로 선택하거나 대신 조회하지 않는다.

| 가람시의 상태 | 선택용 | 지도용 | 지역 이용 안내 |
|---|---|---|---|
| [등록 대기](#tnt-tenant-status)·준비 | 제외 | 제외 | 없음 |
| 활성 | 포함 | 포함 | 대여소별 이용 조건 |
| [운영 중지](#tnt-tenant-status) | 제외 | 포함 | 반납만 가능 |
| 최초 활성화 전 종료 | 제외 | 제외 | 없음 |
| 활성화 이력이 있는 [운영 종료](#tnt-tenant-status), 정리 중 | 제외 | 포함 | 반납만 가능 |
| [정리 완료](#tnt-cleanup) | 제외 | 제외 | 없음 |

**예외 흐름**
- **E1**(2): 원본 조회 실패 → 일부 목록이나 빈 목록으로 대체하지 않고 재시도를 안내한다. 조건에 맞는 지역이 실제로 없으면 빈 목록으로 성공한다.
- **E2**(2): policy가 받은 목록에 번호가 중복되거나 전체 건수와 중복 없는 [지자체 번호](#tnt-tenant-number) 수가 다르거나 이름이 빠짐 → 가입 제시 목록을 발급하지 않고 재조회를 안내한다. 정상 응답이 0건이면 플랫폼 약관만 제시한다. 동의 제출 시 F-POL-09는 저장된 목록을 사용하고 tenant를 다시 호출하지 않는다.
- **E3**(지도용 목록 갱신, 제안): 철거 확인 뒤 목록 갱신 실패 또는 이전 응답 지연 도착 → 철거 번호는 계속 숨기고 다른 지역은 기존 표시를 유지한다. 다음 정상 조회에서 갱신한다. 철거 번호의 station에는 재요청하지 않는다.

**요구사항**: RQ-010, RQ-011(확인 필요)

**업무 규칙**: R-TNT-01, R-TNT-03

**연동**: policy(F-POL-04, 내부 [Feign](#tnt-feign) 조회), Gateway D-GWY-14 철거 응답, station F-STN-01 시민 지도 조회

**결정**: D-TNT-11, D-TNT-28, D-TNT-29, D-TNT-43, D-TNT-50(안)

**미정**: 앱의 철거 지역 표시 제거·목록 갱신과 안내 문구([5.2 제안](#tnt-open))

---

### F-TNT-16 · 지자체 MASTER 계정 발급

**개요**: [중앙 MASTER](#tnt-central-roles)가 배포 완료 후 [지자체](#tnt-tenant) 상세에서 직접 발급한다. 등록과 배포 성공만으로는 계정을 만들지 않는다.

**행위자**: [중앙 MASTER](#tnt-central-roles)(주), account(보조)

**사전 조건**: 해당 번호가 [등록 대기](#tnt-tenant-status)이며 배포 완료. 최초 발급은 [미발급](#tnt-issuance-status), 재요청은 [발급 결과 미확인](#tnt-issuance-status)일 때 가능하다.

**사후 조건**: 발급 결과를 [작업 이력](#tnt-official-records)에 남긴다. 계정이 발급돼도 F-TNT-11이 실행되기 전까지 [등록 대기](#tnt-tenant-status)를 유지한다.

**입력**

| 항목 | 필수 | 출처 |
|---|---|---|
| 담당자 이름 | 필수 | [중앙 MASTER](#tnt-central-roles)가 발급·재요청 시 입력 |
| [지자체 번호](#tnt-tenant-number)·[기준 버전](#tnt-baseline-version) | 필수 | F-TNT-08 상세에서 자동 전달 |
| 요청한 [중앙 MASTER](#tnt-central-roles) | 필수 | 로그인한 요청자 정보에서 확인 |

**기본 흐름**
1. [중앙 MASTER](#tnt-central-roles)가 상세에서 계정 발급을 선택하고 담당자 이름을 입력한다.
2. 시스템이 [기준 버전](#tnt-baseline-version)과 발급 조건을 다시 확인한다. account(F-ACC-18)에 [지자체 번호](#tnt-tenant-number), 담당자 이름, 요청자를 보내 계정 생성을 요청한다.
3. 발급 결과를 반영하기 전에 해당 [지자체](#tnt-tenant)가 계속 [등록 대기](#tnt-tenant-status)인지 확인한다. 신규 생성이 확인되면 [발급됨](#tnt-issuance-status)으로 기록하고 [고정 로그인 ID](#tnt-login-id)와 [임시 비밀번호](#tnt-temp-password)를 한 번만 표시한다. tenant는 [임시 비밀번호](#tnt-temp-password)를 저장하지 않는다.

**대안 흐름**
- **A1. 발급 결과 확인 및 재요청**(1 대신, [발급 결과 미확인](#tnt-issuance-status)): [중앙 MASTER](#tnt-central-roles)에게 계정이 없으면 새로 생성될 수 있음을 알린다. 담당자 이름을 입력해 재요청하면 2로 간다.
- **A2. 기존 계정 확인**(3, 미종료 상태에서 기존 계정 확인): [발급됨](#tnt-issuance-status)으로 기록하고 기존 ID와 비밀번호 재발급 방법을 안내한 뒤 끝낸다. 담당자 이름을 바꾸지 않는다.

**결과와 다음 행동**

| 결과 | [발급 상태](#tnt-issuance-status) | [중앙 MASTER](#tnt-central-roles)의 다음 행동 |
|---|---|---|
| 신규 생성 | [발급됨](#tnt-issuance-status) | ID와 [임시 비밀번호](#tnt-temp-password)를 담당자에게 별도 전달 |
| 기존 계정 | [발급됨](#tnt-issuance-status) | ID 확인 후 필요하면 account에서 [임시 비밀번호](#tnt-temp-password) 재발급 |
| 생성 여부 불명 | [발급 결과 미확인](#tnt-issuance-status) | 상세에서 A1 실행 |
| 최초 요청의 입력 거절 | [미발급](#tnt-issuance-status) | 이름을 고쳐 다시 발급 |
| [운영 종료](#tnt-tenant-status) | 기존 값 유지 | 기존 ID·비밀번호 표시 및 재요청 중단, 최신 상세 확인 |

**후속 흐름**
- **P1. 최초 비밀번호 변경**(account가 EV-ACC-07을 보낸 때) → F-TNT-11로 이어진다. 발급 응답이 유실됐어도 유효한 [이벤트](#tnt-events-notifications)를 처리한다.

**예외 흐름**
- **E1**(2·3): 배포 미완료, [등록 대기](#tnt-tenant-status)가 아님, [발급됨](#tnt-issuance-status) 또는 버전 충돌 → 발급을 중단하고 최신 상세를 안내한다. 발급 도중 [운영 종료](#tnt-tenant-status)가 확인되면 기존 ID나 비밀번호를 노출하거나 재요청하지 않는다. account는 종료 반영 후 같은 번호의 발급과 기존 ID 반환을 차단한다. 진행 중인 발급이 늦게 완료돼도 해당 계정과 세션을 중지한다.
- **E2**(2): 담당자 이름이 거절됨 → 이름 수정을 안내한다. 이전 요청의 결과가 여전히 불명확하면 [발급 결과 미확인](#tnt-issuance-status)을 유지한다.
- **E3**(2): 응답 유실·서버 오류로 생성 여부 불명 → “[지자체](#tnt-tenant) 등록 완료 · 대표 계정 발급 여부 확인 필요”와 상세 연결을 제공한다. 이미 확인한 [발급됨](#tnt-issuance-status)을 늦은 실패로 되돌리지 않는다.

**유스케이스 흐름도**(파랑: 기본 흐름, 초록: 대안 흐름, 회색 점선: 후속 흐름, 빨강: 예외 흐름)

```mermaid
flowchart TD
    classDef main fill:#E8F0FE,stroke:#3B6FD8,color:#1a1a1a
    classDef alt fill:#E6F4EA,stroke:#2E8B57,color:#1a1a1a
    classDef post fill:#F1F3F4,stroke:#80868B,stroke-dasharray:4 3,color:#1a1a1a
    classDef exc fill:#FCE8E6,stroke:#D93025,color:#1a1a1a
    classDef done fill:#3B6FD8,stroke:#3B6FD8,color:#ffffff

    B1["1. 담당자 이름 입력"]:::main
    B2["2. 조건 재확인과 account 발급 요청"]:::main
    B3["3. 종료 여부 확인, 신규 발급 시 ID와 임시 비밀번호 1회 표시"]:::main
    subgraph A1["A1. 발급 결과 미확인"]
        A11["A1-1. 신규 생성 가능성 확인 후 재요청"]:::alt
    end
    subgraph A2["A2. 기존 계정 있음"]
        A21["A2-1. 발급됨 저장, ID와 재발급 안내"]:::alt
    end
    subgraph P1["P1. 최초 비밀번호 변경 이벤트 수신"]
        P11["P1-1. F-TNT-11에서 준비 전환 확인"]:::post
    end
    E1["E1. 조건 불충족·종료·충돌"]:::exc
    E2["E2. 이름 수정 안내"]:::exc
    E3["E3. 발급 결과 미확인, 상세 연결"]:::exc
    OK(["발급됨"]):::done
    B1 --> B2
    A11 --> B2
    B2 -->|"응답 확인"| B3
    B3 -->|"신규 생성"| OK
    B3 -->|"미종료·기존 계정"| A21 --> OK
    B2 -->|"조건 불충족"| E1
    B3 -->|"그사이 운영 종료"| E1
    B2 -->|"이름 거절"| E2
    B2 -->|"응답 불명"| E3
    E3 -.->|"중앙 MASTER가 재요청"| A11
    OK -.->|"EV-ACC-07"| P11
    E3 -.->|"유효한 EV-ACC-07"| P11
```

**출력**: [발급 상태](#tnt-issuance-status), 확인된 로그인 ID, 신규 생성 시에만 [임시 비밀번호](#tnt-temp-password)

**요구사항**: (확인 필요)

**업무 규칙**: R-TNT-03, R-TNT-05, R-TNT-06

**연동**: account F-ACC-18([Feign](#tnt-feign)). 운영 종료를 반영한 번호는 기존 ID도 반환하지 않는다. 미종료 번호만 기존 계정을 대조한다. 같은 [지자체 번호](#tnt-tenant-number)로 동시에 요청해도 한 계정만 만들며 기존 계정은 이름 변경 없이 [고정 로그인 ID](#tnt-login-id)만 반환한다.

**결정**: D-TNT-05, D-TNT-06, D-TNT-36

**미정**: 발급 완료 직전 종료 여부 재검사 시점([5.2 제안](#tnt-open))

---

## 3장. 내부 기능

### F-TNT-11 · 준비 전환

**개요**: [최초 비밀번호 변경](#tnt-first-password-change) [이벤트](#tnt-events-notifications)를 처리한 시점에 해당 번호의 [지자체](#tnt-tenant)를 [등록 대기](#tnt-tenant-status)에서 준비로 바꾼다.

**행위자**: 시스템

**시작 계기**: account의 EV-ACC-07 수신

**흐름**
1. 시스템이 EV-ACC-07의 [지자체 번호](#tnt-tenant-number)와 해당 [지자체 MASTER](#tnt-tenant-master)의 [최초 비밀번호 변경](#tnt-first-password-change) 사실을 확인한다.
2. 배포가 완료된 [등록 대기](#tnt-tenant-status) [지자체](#tnt-tenant)를 준비로 바꾸고 [작업 이력](#tnt-official-records)을 남긴다. [발급 상태](#tnt-issuance-status)가 [미발급](#tnt-issuance-status) 또는 [발급 결과 미확인](#tnt-issuance-status)이면 [발급됨](#tnt-issuance-status)으로 바로잡는다.
3. F-TNT-13으로 변경을 반영하고 EV-TNT-02 적용 확정을 보낸다. account가 해당 번호의 준비 전환을 확인한다.

**최초 비밀번호 변경 뒤 지자체 MASTER가 할 수 있는 일**(account에서 권한 확인)

| 시점 | [지자체 상태](#tnt-tenant-status) | [지자체 MASTER](#tnt-tenant-master)가 할 수 있는 일 |
|---|---|---|
| 비밀번호를 바꾼 뒤, tenant가 [이벤트](#tnt-events-notifications)를 처리하기 전 | [등록 대기](#tnt-tenant-status) | 본인 로그아웃, 같은 로그인의 토큰 갱신 |
| tenant가 준비로 바꿨고, account가 아직 준비 전환을 확인하기 전 | 준비 | 본인 로그아웃, 같은 로그인의 토큰 갱신 |
| account가 해당 [지자체](#tnt-tenant)의 준비 전환을 확인함 | 준비 | 유효한 로그인에서 다음 요청부터 일반 관리 업무 |

- 첫 로그인에서는 [임시 비밀번호](#tnt-temp-password)를 변경합니다. 다시 로그인해도 준비 확인 전의 제한은 풀리지 않습니다. 다른 번호의 [이벤트](#tnt-events-notifications)는 이 [지자체](#tnt-tenant)의 권한을 열지 않습니다.
- account F-ACC-23은 준비 확인 대기 건을 별도 작업으로 F-TNT-14에 재확인한다. 최초 변경을 마쳤는데 [등록 대기](#tnt-tenant-status)이면 EV-ACC-07을 다시 보낸다. 준비·활성·[운영 중지](#tnt-tenant-status)이면 준비를 확인하고 [운영 종료](#tnt-tenant-status)이면 계정과 세션을 중지한다. 무응답이면 제한을 유지한다. F-TNT-13의 [Redis](#tnt-redis) 갱신은 [이벤트](#tnt-events-notifications)를 다시 발행하지 않는다.

**예외 흐름**
- **E1**(2): [등록 대기](#tnt-tenant-status)인데 배포 완료를 확인할 수 없음 → 전환을 보류한다. F-TNT-17에서 배포 완료를 확인하면 보류한 [이벤트](#tnt-events-notifications)를 1부터 다시 검사한다. 그사이 [운영 종료](#tnt-tenant-status)된 번호는 E2를 따른다(안).
- **E2**(1): [지자체](#tnt-tenant)가 [등록 대기](#tnt-tenant-status)가 아님(이미 처리한 [이벤트](#tnt-events-notifications) 포함) → 반영하지 않음
- **E3**(1): 없는 [지자체 번호](#tnt-tenant-number) → 반영하지 않고 [ROOT](#tnt-root)에게 [운영 경보](#tnt-ops-notification) 요청

**요구사항**: RQ-077

**연동**: EV-ACC-07, EV-TNT-02, EV-COM-01, F-TNT-13·20

**결정**: D-TNT-04, D-TNT-21

**미정**: 배포 확인 전 최초 비밀번호 변경 통지의 보류와 재검사([5.2 제안](#tnt-open))

---

### F-TNT-12 · 정리 확인

**개요**: 남은 업무를 확인해 [정리 완료](#tnt-cleanup) 시각을 기록한다. 정산 완료와 실제 인프라 철거는 별도로 관리한다.

**행위자**: 시스템, 지역 rental·field-ops·report. 철거 전 마감 대조 증빙은 statistics·mileage에 묻는다. 철거 검증에는 integration·account·billing·mileage·지역 rental·payment·인프라 담당자가 참여한다(증빙 전달 방식은 안)

**시작 계기**: F-TNT-19 등록 취소 확정 시 즉시, 그 밖에는 기본 매일 02:00(KST)에 정리 여부를 확인한다(`moduta.tenant.cleanup-check-cron`). 정리 완료 후 마감 증빙을 기다리는 건은 `moduta.tenant.cutoff-verification-cron`으로 따로 조회한다. 정리 완료 시각을 덮어쓰지 않는다. 증빙이 바뀌면 철거 조건을 재검증한다.

**로컬 격리 시험** · 1/14 14시 서울 종료 → 16시 정리 확인 → 17시 지역 rental의 완료 시각 반영 → 1/15 09시 statistics·mileage 대조 시작 → 11시 증빙 재조회 → 오후 인수 검증과 경로 전환 순서다(KST). 실제 완료일 기준으로 판단한다. 선행 작업 미완료·조회 실패 시 보류하고 D-TNT-51의 다음 날 재확인을 유지한다. 공용 환경에 시험 시각을 적용하지 않는다.

**흐름**
1. 해당 번호가 [운영 종료](#tnt-tenant-status)이고 [정리 완료](#tnt-cleanup) 시각이 비어 있는지 확인한다. [등록 취소](#tnt-cancel-registration)는 즉시 처리하며 정기 작업은 이미 처리한 건을 제외한다.
2. 해당 번호의 준비 이력을 확인해 A1 또는 A2에 따라 남은 업무를 판단한다.
   - **A1. 준비 이력 없음**: 대여·[현장 작업](#tnt-field-task)·신고를 각각 0건으로 보고 즉시 3으로 간다.
   - **A2. 준비 이력 있음**: 최초 활성화 전이라도 지역 rental(F-RNT-29)·field-ops(F-FOP-10)·report(F-RPT-08)에 지자체 번호와 실제 종료 확정 번호를 동시에 보낸다. 각 서비스가 현재 적용 번호·종료 반영 여부·잔여 수량을 반환한다. 현재 적용 번호가 요청한 번호보다 작으면 미반영이다. 예정 저장 회신이나 최신 변경 번호만으로는 종료 반영을 인정하지 않는다.
3. A1이거나 A2에서 세 곳 모두 현재 적용 번호가 요청한 종료 확정 번호 이상이고 종료 반영 여부가 ‘예’이며 잔여 수량이 각각 0건이면 정리 완료 시각과 작업 이력을 저장한다. 같은 이름·공식 지자체 코드로 F-TNT-01의 과거 기록 대조를 거쳐 신규 등록할 수 있다.
4. 지도 노출이 바뀌면 최신 변경 번호만 올리고 F-TNT-13으로 반영한다. 현재 적용 번호를 유지하며 EV-TNT-02를 다시 발행하지 않는다. 등록 취소는 F-TNT-19에서 최종값을 한 번만 반영한다.

| 확인 대상 | 묻는 곳 | 남은 업무 |
|---|---|---|
| [정리 전 남은 대여](#tnt-remaining-rentals) | 지역 rental | 남은 대여·요청의 판정은 rental이 담당. [결과 확인 중](#tnt-pending-result) 처리, [도난 전환](#tnt-theft-transition)과 신고에 따른 요금 반영 등 |
| 진행 중 현장 작업 | 지역 field-ops | 업무 중 세션, 진행·예정 작업, 미확정 스캔, 미정리 자전거의 합계. 트럭에서 내렸어도 중앙 MASTER의 인계 증빙 확인과 rental의 정상 하차 또는 고장 입고 반영이 모두 끝날 때까지 집계 |
| 미처리 신고 | 지역 report | 접수·처리 중인 미종결 신고와 접수 확인 중인 신고의 합계. 확인 중 신고는 report가 따로 답한다(Report D-RPT-24) |

**예외 흐름**

응답이 없거나 판단할 수 없는 항목이 있으면 다른 항목의 수량과 관계없이 완료를 보류한다. 확인하지 못한 수량을 0건으로 처리하지 않는다. 종료 반영이 늦은 서비스는 먼저 미반영으로 답하고, 응답과 별도로 F-TNT-14 최신 상태 확인을 통해 사본을 복구한다.

| A2의 확인 결과 | 처리 | 다음 행동 |
|---|---|---|
| 세 곳 모두 현재 적용 번호가 종료 확정 번호 이상·반영 완료·각각 0건 | 3으로 진행 | 완료 시각 기록 |
| 세 곳 모두 종료를 반영했고 하나라도 남은 업무 있음(E1) | 완료 보류 | 담당 업무 처리 후 다음 날 재확인 |
| 현재 적용 번호가 종료 확정 번호보다 작거나 미반영(0건 포함)(E2) | 완료 보류 | 해당 서비스가 원본 대조 후 복구, tenant는 다음 날 재확인 |
| 무응답·오류·필수 값 누락·확인 불가(E3) | 해당 번호만 보류 | 다른 지역은 계속 처리하고 다음 날 재확인 |

**유스케이스 흐름도**(파랑: 기본 흐름, 초록: 대안 흐름, 회색 점선: 후속 흐름, 빨강: 예외 흐름)

```mermaid
flowchart TD
    classDef main fill:#E8F0FE,stroke:#3B6FD8,color:#1a1a1a
    classDef alt fill:#E6F4EA,stroke:#2E8B57,color:#1a1a1a
    classDef post fill:#F1F3F4,stroke:#80868B,stroke-dasharray:4 3,color:#1a1a1a
    classDef exc fill:#FCE8E6,stroke:#D93025,color:#1a1a1a
    classDef done fill:#3B6FD8,stroke:#3B6FD8,color:#ffffff
    subgraph A1["A1. 준비 이력 없음"]
        A11["A1-1. 즉시 세 항목을 0건으로 간주"]:::alt
    end
    subgraph A2["A2. 준비 이력 있음"]
        A21["A2-1. 세 곳의 현재 적용 번호·반영 여부·잔여 수량 확인"]:::alt
    end
    B1["1. 운영 종료·정리 미완료 확인"]:::main --> B2["2. 준비 이력으로 수량 조회 여부 결정"]:::main
    B2 -->|"등록 취소"| A11 --> B3["3. 정리 완료 기록, 신규 등록 허용"]:::main
    B2 -->|"일반 종료"| A21
    A21 -->|"모두 번호 충족·반영 완료·각각 0건"| B3
    A21 -->|"모두 번호 충족·반영 완료·잔여 있음"| E1["E1. 남은 업무"]:::exc --> Hold(["보류, 다음 날 재확인"]):::done
    A21 -->|"번호 미달 또는 미반영"| E2["E2. 번호 미달·미반영, 응답 후 별도 복구"]:::exc --> Hold
    A21 -->|"조회 실패·필수 값 누락"| E3["E3. 확인 불가"]:::exc --> Hold
    B3 --> B4["4. 지도 숨김 유지 또는 갱신"]:::main --> OK(["정리 완료"]):::done
```

**정리 완료 이후 지역 서비스 철거 절차** · 정리 완료만으로는 철거할 수 없다. 인프라 담당자는 원본과 검증 결과를 최종 확인하고 tenant는 전달된 증빙과 자체 조건으로 승인한다(D-TNT-49·60).

| 순서 | 담당 | 조건과 조치 |
|---|---|---|
| 1. [정리 완료](#tnt-cleanup) | tenant | 지도에서 제외하고 신규 등록 허용. 이전 번호로 남은 배포·철거 작업을 따로 추적 |
| 2. 대조·인계·보존 확인 | tenant·업무 서비스 담당자 | 정리 완료 후 tenant가 계정 인수와 최신 안내 명단을 각각 대조하고, 이용권·마일리지·과거 대여·기존 서비스 결제의 미확정 이관 건을 직접 조회해 마지막 결과를 남긴다. 이후 이전 번호로 필수 기록과 아래 유형별 근거를 확인한다. 아래 두 가지 마감 대조와 철거 전 검증 결과를 자동 검증 자료 및 수동 근거와 함께 인프라 담당자에게 전달한다. |
| 3. 경로 전환 | 지역 rental·tenant·인프라 | 배포한 지역은 중앙 인수 검증 후 [API-RNT-54](../rental/Rent_API명세서.md#api-rnt-54)로 전환을 기록하고 tenant가 API-RNT-55로 확인한다. 인프라는 API-TNT-35에서 유형을 확인하고 두 Gateway에 지역 차단을 순차 반영해 [두 Pod별 조회](../gateway/Gateway_API명세서.md#gateway-checks)를 검증한다. 한쪽이라도 실패하면 철거를 멈추고 원본과 서비스를 유지한다. |
| 4. 승인 | 인프라·tenant | 담당자가 최종 확인한 EV-INF-04와 현재 종료 건·유형별 근거(배포 지역은 중앙 rental 재확인)·독립 관측·전체 선행 조건을 대조한다. 같은 종료 건의 최초 승인, 철거 작업 하나와 EV-TNT-06 발행 기록을 같은 트랜잭션에 저장한다. |
| 5. 철거 | 인프라 | 삭제 직전 API-TNT-35 → API-TNT-34 → 최신 증빙·실제 두 Pod 순으로 다시 대조한다. 해당 번호의 지역 서비스와 전용 스키마만 철거한다. 공용 RDS·중앙 데이터·타 지역 자원과 이전 번호는 유지한다. |

<a id="tnt-gateway-proof"></a>

**Gateway 검증 유형** · [API-TNT-35 Gateway 검증 상태 조회](Tenant_API명세서.md#api-tnt-35)의 다섯 유형을 구분한다. 실제 응답만으로 유형을 정하지 않는다.

- 배포한 지역은 [API-RNT-55](../rental/Rent_API명세서.md#api-rnt-55)의 현재 종료 건·실제 차수·유효한 인수 검증과 전환을 확인한다. 시민이 볼 본인 이력이 있으면 `WITH_HISTORY`로 중앙 상세 200을 확인한다. 원본과 인수가 모두 0건이면 `ZERO_HISTORY`, 실제 이력이 모두 탈퇴 회원 것이면 `WITHDRAWN_ONLY`, 회원과 연결된 건이 모두 1년을 넘겼으면 `EXPIRED_ONLY`다. 세 경우의 예상 404는 중앙 rental의 처리 기록과 함께 경로 전달만 입증한다.
- `NEVER_DEPLOYED`는 등록 취소가 확정되고 별도 미배포 증빙이 있을 때만 적용한다. 전체 배포·중단 작업 및 결과, GitOps·동기화 이력, 지역 자원 생성·실행과 전용 스키마·마이그레이션 이력을 대조한다. 진행·대기 작업, 과거 배포·일부 자원 생성, 모순되는 저장 회신이나 이력 누락이 있으면 미배포로 통과시키지 않는다. 현재 Pod 부재·중단 요청·Rental 기록 없음만으로 판정하지 않는다. 저장 회신 추적 종료를 철거 조건으로 추가하지 않는다.
- 미배포는 API-RNT-52~54를 생략하고 차수·전환 기록을 만들지 않는다. 계정 인수·안내 명단, 미확정 이관 결과, 마감 대조의 [대체 증빙은 협의 중](#tnt-open)이다. 미배포만으로 이 확인을 생략하지 않는다. 해당 번호의 지역 차단을 유지하고 중앙 rental이 실제 처리한 미전환 409를 확인한다. 모든 유형에서 두 Pod 각각의 지역 상세 410·전달 0건, 다른 지자체의 정상 처리·혼입 없음과 독립적으로 관측한 UID·승인 설정을 확인한다. 확인할 수 없으면 보류한다.
- [#375](https://github.com/MoDuTa/backend/issues/375) 협의안은 `WAITING`인 배포에 `CANCELLED`가 와도 실행 전 차단과 독립 미배포 이력을 모두 입증해야 대기 예외로 인정하는 것이다. 실제 중단도 같은 결과로 회신하므로 합의와 별도 증빙 전달 전에는 미배포 철거를 보류한다. 배포 결과를 임의로 바꾸지 않는다.
- 검증 준비와 최초 승인·재승인 직전에 각각 API-RNT-55를 별도 호출해 새로 확인한다. 미배포는 대신 별도 증빙의 유효성을 확인한다. 철거 관련 두 GET은 tenant DB만 읽는다. 필요한 Rental 기록이 한국 날짜 기준 당일이고 확인 후 10분 이내여야 한다. 기록이 없거나 만료됐거나 최근 Rental 확인에 실패했으면 보류하고 응답을 마친 뒤 갱신한다. 단순 만료·조회 실패만으로 증빙이나 차수를 무효화하지 않는다.

**격리 시험의 증빙 재확인** · [수집 절차](Tenant_API명세서.md#7-미정)에 따라 조회 전환을 아직 확인하지 못한 정기 실행에서는 최신 검증이 통과하고 인계 참조·범위·계정 증빙·이관 목록이 모두 같을 때만 인계·계정의 기존 확인 시각을 유지한다. 변경·실패·누락은 새로 기록하며 지자체 지정 실행은 전량 재검증한다.

- 보존 확인은 계정·이관 자료를 두 번째로 전량 조회해 대조를 마칠 때까지 대기로 둔다. 그 사이 독립 관측이 일치해도 철거를 승인하지 않는다.
- 현재 인계·계정·이관은 대상별 최신 시도가 통과하고 확인 시각이 조회 전환 시각과 같거나 빨라야 한다. 전환 뒤 재대조한 결과는 전환 전 통과 이력과 새 Gateway 증빙이 있어도 보류한다. 보존은 [정리 완료부터 인프라 최종 확인까지](Tenant_ERD.md#314-teardown_approval)의 최신 시도를 대조한다.
- 전환 확인 뒤 철거 작업 생성 전까지는 마감이 미완료인 경우에만 다음 날 정기 회차나 지정 실행에서 두 마감을 다시 묻는다. 두 마감이 모두 확인되기 전에는 철거를 보류한다. 보존 확인만 실패한 채 전환을 확인하면 양쪽 마감이 통과해도 보존을 다시 묻지 않고 최초 승인을 보류한다.
- 최초 승인 전에 전환을 되돌리는 경우 두 Gateway의 지역 전달을 먼저 복구하고 [API-RNT-54](../rental/Rent_API명세서.md#api-rnt-54)로 기존 차수를 무효화한다. tenant는 원복을 확인한 뒤 보존 근거를 다시 수집한다. 새 차수로 검증·전환하고 새 Gateway 증빙과 독립 관측까지 대조해야 최초 승인할 수 있다. 삭제 전에 증빙이 무효화된 결과 대기(`WAITING`) 작업은 아래 **증빙 변경과 결과 복구**에 따라 같은 작업에 명시적 재승인을 받아야 한다(D-TNT-60).

**중앙 rental 인수 검증 확인**(D-RNT-203·212, 공통 설계 10.1)

- 정리 완료된 이전 지자체의 실제 종료 적용 번호를 고정한다. 중앙 조회 전환을 기록한 뒤 Gateway 검증을 준비할 때 [인수 검증 결과](Tenant_API명세서.md#tnt-rental-check)를 처음 확인한다. Gateway 증빙이나 철거 승인을 기다리지 않는다. 승인·재승인 직전에는 기한이 남았어도 다시 확인한다.
- 해당 종료 건의 검증 통과·전환·미무효화를 확인한 뒤 검증 당시의 권한별 결과와 현재 회원 연결·시민 조회 가능 여부를 대조한다. 날짜 경과만으로는 차수를 바꾸지 않는다. 검증 뒤 마지막 연결이 사라졌으면 기존 차수로 진행하지 않고 원복과 새 차수 검증·전환을 확인한다.
- 단순 만료나 장애는 증빙·차수를 무효화하지 않는다. 확인 중이거나 실패하면 이전 정상 결과로 진행하지 않는다. 갱신이 끝나도 기존 작업을 자동 재승인하지 않는다. 유효한 별도 미배포 증빙을 대조한 경우에만 확인을 생략하고 가상 차수를 만들지 않는다.

**증빙 변경과 결과 복구**

- 계획된 변경·원복 전 또는 Pod 교체·시민 조회 가능 상태 변경 감지 즉시 인프라가 기존 증빙을 무효화하고 EV-INF-05를 보낸다. 통지 실패·실제 상태 불명 시 삭제를 보류한다. tenant는 무효화가 먼저 도착해도 기록한다. 같은 증빙의 뒤늦은 완료는 무시하며 다른 증빙에는 적용하지 않는다.
- 회원 탈퇴·1년 경과로 기존 검증 건을 더 볼 수 없으면 해당 증빙만 무효화한다(`HISTORY_ACCESS_CHANGED`). 회원과 연결된 건이 남으면 유효한 차수·전환을 유지하고 두 Pod를 재검증한다. 남은 연결이 모두 1년을 넘겼으면 `EXPIRED_ONLY`로 검증한다. 마지막 연결이 끊기면 두 Pod의 지역 전달 복구를 확인한 뒤 기존 차수를 무효화하고 새 차수로 인수 검증·전환한다. 지역 복구는 조회 가능한 본인 상세 200, 볼 상세가 없으면 지역 rental이 처리한 예상 404로 확인한다. 미배포는 차단을 유지한다.
- 삭제 전 보류 시 작업 번호와 결과 대기 상태를 유지한다. 새 증빙을 받아도 자동 승인하지 않는다. 같은 작업에 명시적 재승인 이력을 추가하고 나머지 조건까지 다시 확인한다. 새 작업과 EV-TNT-06은 만들지 않는다.
- 현재 대기 중인 철거 작업과 번호·지자체·작업 종류가 일치하는 EV-INF-01만 한 번 반영한다. 미회신 시 EV-TNT-08로 결과만 요청한다. 기록이 불명확하면 담당자가 실자원과 작업 이력을 대조한다.
- 철거 실패 확정(`TEARDOWN`의 `FAILED`) 후에는 최초 결과와 지자체 배포 차단을 유지한다. 인프라 담당자가 실제로 삭제된 자원과 남은 자원을 작업 이력과 대조한다. [복구 절차](#tnt-open)를 합의하기 전에는 추가 삭제를 보류한다. `WAITING`으로 되돌리거나 새 철거 작업을 만들지 않는다.

**마감 대조 증빙(확정)**

| 완료를 확인할 업무 | 원본과 마감일 | 확인 기준 |
|---|---|---|
| 마일리지 적립 | Rental F-RNT-32 · 정리 완료일 | Mileage F-MIL-12의 누락·정정 대조 완료 |
| 대여 통계 | Rental F-RNT-32 · 정리 완료일 | Statistics F-STT-04의 대여 대조 완료 |

두 업무 모두 실제 정리 완료일(KST)을 마감일로 삼아 당일과 그 이전의 미처리 날짜까지 대조를 마쳐야 한다. tenant는 정리 완료 뒤 이전 지자체 번호로 mileage와 statistics에 각각 묻는다. 마감일이 일치하고 대조를 마친 경우에만 완료 증빙을 남긴다. 한 건이라도 누락되거나 마감 표시만 받았거나 무응답으로 대조에서 제외된 경우, 마감일이 다르거나 조회에 실패한 경우에는 철거를 보류하고 다음 날 다시 묻는다(D-TNT-51). 정리 완료와 신규 등록은 이 검증을 기다리지 않는다. 인프라 담당자는 두 Gateway Pod의 검증을 마친 뒤 모은 증빙을 최종 확인한다. `infra-deployer`가 [EV-INF-04](Tenant_API명세서.md#gateway-evidence)로 검증 결과를 전달한다.

- 이전 번호로 유형별 중앙 상세 응답을 확인한다. 배포한 지역은 원본의 남은 보존 기간을 승계하며 종료 적용 번호·검증 차수별 대조 및 권한별 조회 결과를 남긴다(D-RNT-153). 대여·반납 장소와 시각, 요금·정정 이력, 신고·처리 결과, 미납·환불·정산, 통계 등 업무에 필요한 기록의 위치와 보존 기간은 5.2에서 협의한다. 중앙 tenant의 적용 이력은 철거 후에도 유지하며 보존 기간은 상세 설계에서 정한다(부록 B.3).
- 검증 누락·인계 실패·조회 실패 또는 검증 뒤 변경 시 재검증이 끝날 때까지 다음 단계 진행을 보류하고 원본과 필요한 서비스를 유지한다. 가람시 001의 철거가 끝나지 않아도 015의 등록·배포는 가능하다. 001 작업으로 015의 서비스와 [스키마](#tnt-schema)가 바뀌면 안 된다.
- 운영 종료만으로 단말 수신을 멈추지 않는다. 실제 철거 후 도착한 단말 기록은 수신·중앙 이관·신규 번호 전달을 하지 않는다(공통 설계 9장, Rent D-RNT-138).
- **회원 이관 대조(F-ITG-11)** · 지역 integration은 종료 전 전송한 미확정 건에 한해 원래 지자체 번호와 요청 번호 목록으로 지역 rental F-RNT-35(과거 대여), billing F-BIL-23(이용권), mileage F-MIL-13(잔액·정정 구분)의 저장 결과만 조회한다. 계정 재조회와 원 요청 재전송은 하지 않는다. 기존 서비스 결제도 운영 종료 뒤에는 신규 전송·재전송 없이 저장 결과만 확인하고, 미확정 건의 반영 요청 번호를 tenant에 넘긴다. 자산은 F-ITG-14에서 별도 확인한다.
- ‘없음’은 조회 시점에 기록이 없다는 뜻이다. 누락·무응답·상충·처리 중·정정 보류와 구분해 미확정 사유를 남긴다. 미완료 마일리지 이관분은 탈퇴 시 소멸 동의에 포함한다.
- **미전송 종료**(D-TNT-56) · 개시 뒤 첫 로그인을 하지 않아 이용권·마일리지·완료 대여 이력을 한 번도 보내지 않은 회원의 보관 자료는, 운영 종료 적용 확정 때 지역 integration이 ‘미전송 종료’로 닫고 파기한다. 보낸 요청이 없으므로 미확정 인계와 저장 결과 직접 조회(API-BIL-25, API-MIL-14, API-RNT-45)의 대상이 아니고 미확정 요청 번호 목록에도 넣지 않는다. 이 건들은 정리 완료와 철거를 막지 않는다. tenant는 integration이 준 기관·이관별 ‘미전송 종료’ 건수만 철거 전 이관 결과 증빙에 기록하고 회원·요청 번호는 받지 않는다. 건수는 API-ITG-10의 `scopes[].tenantEndedUnsentCount`(안)로 받고, 응답을 받지 못하면 미확정 목록과 같게 0건으로 보지 않는다. 이 회원들은 아래 종료 안내 대상의 ‘미전송’에 들어간다.
- **계정 인수** · 운영 종료 확정 시 신규 이관·재전송을 막고 확인을 시작한다. 중앙 account만 미확정 계정 등록을 인수한다. 이관 번호와 계정 요청 번호로 자체 기록의 원천 회원 참조를 대조하고 요청별 인수 여부·인수 참조 번호·인수 시각을 회신한다(F-ACC-29, API-ACC-63).
- **종료 안내 대상** · integration이 연결된 미완료 회원의 계정 요청 번호를 기관·이관별로 account에 별도 전달한다(F-ACC-23 P1, API-ACC-78 제안). 사전 등록 후 첫 로그인 전이라도 미전송·정정 보류 등 미완료 건이 있으면 포함하고 완료·미연결·탈퇴 확정은 제외한다. account는 최신 명단 검증 후 기관 승인 범위와 기한 안에서만 본인에게 안내한다. 인수와 이관 완료를 구분한다.
- **경로 전환 전 계정 검증** · tenant가 계정 인수 증빙과 시민 안내 명단을 따로 대조한다(공통 설계 10.1·10.4, 조회·명단 전달 규격은 제안).
  - 계정 인수는 integration이 API-ACC-63으로 1~100건씩 요청한다. tenant는 원래 지자체와 실제 종료 적용 번호로 [지역 integration 증빙](../integration/Integration_API명세서.md#itg-proof-api)과 [중앙 account 증빙](../account/Account_API명세서.md#api-acc-77)을 각각 직접 조회한다. 재등록·인수 재실행은 하지 않는다.
  - 양쪽의 기관·이관 범위, 대상 건수와 중복 없는 계정 요청 번호 집합, 건별 인수 참조·시각이 일치해야 한다. 미인수·검증 대기도 대상에 포함한다. 지역 검증 시각은 인수 시각 이상이어야 한다. account의 인수 여부가 참이고 인수 당시 저장 결과가 [API-ACC-63](../account/Account_API명세서.md#api-acc-63)의 7종 중 하나여야 한다. 가입 대기(`WAITING`)와 기록 없음(`NONE`)도 증빙이 맞으면 인수 건수에 포함하되 계정 등록·회원 이관 성공으로 세지 않는다.
  - 양쪽 모두 같은 범위에 명시한 0건과 빈 목록만 인정한다. 인수가 0건이어도 해당 범위의 최신 안내 명단 버전·건수가 일치하고 양쪽 검증이 완료되어야 한다. 무응답·불완전·누락·중복·불일치·근거 변경 시 해당 지역 경로 전환과 철거를 보류하고 다시 검증한다.
- **경로 전환 전 이관 결과 검증** · 계정 인수 건수가 0건이어도 확인한다. 정리 완료와 F-ITG-11 대조가 끝나면 지역 integration이 종료 전에 전송했으나 저장 결과가 미확정인 건의 요청 번호를 tenant에 넘긴다. tenant는 Gateway 경로를 바꾸기 전에 다음 네 API로 저장 결과를 직접 조회한다. 인수 API를 추가하거나 원 요청을 재실행하지 않는다.
  1. 원래 지자체와 실제 종료 적용 번호로 대상을 고정한다. integration이 기관·이관·업무별 목록 버전, 전체 건수와 중복 없는 요청 번호를 제공하는 방식은 제안이다. 명시적 0건은 빈 목록을 확인하고 조회를 생략한다. 미수신·불완전한 목록은 보류한다.
  2. 이용권은 [API-BIL-25](../billing/Billing_API명세서.md#api-bil-25), 마일리지 최초 이관과 정정은 각각 [API-MIL-14](../mileage/Mileage_API명세서.md#api-mil-14), 과거 대여는 지역 [API-RNT-45](../rental/Rent_API명세서.md#api-rnt-45), 기존 서비스 결제는 반영 요청 번호로 [API-PAY-16](../payment/Payment_API명세서.md#api-pay-16)에 요청한다. 내부 호출자는 `tenant`다. 업무별 1~100건씩 나누는 안으로, 요청한 번호마다 정확히 한 건의 응답이 있어야 한다.
  3. 증빙에는 원래 지자체·실제 종료 적용 번호, 기관·이관, 서비스·업무, 목록 버전·건수, 요청 번호별 마지막 결과 코드와 조회 시각을 남긴다. 회원 원문과 상세 응답은 제외한다. [호출·증빙 규격](Tenant_API명세서.md#tnt-migration-readback)에 따라 결제의 `NONE`은 조회 시점에 해당 지자체·반영 요청 번호로 저장 기록이 없다는 뜻으로만 남긴다. 다른 번호로 저장된 결제도 있으므로 최종 미저장으로 확정하지 않는다. 무응답이나 번호 누락은 조회 실패로 처리한다. 증빙 검증 통과와 이관 성공은 별도로 집계한다.
  4. 응답 누락·중복·범위 불일치·조회 실패·증빙 변경은 해당 지역의 전환과 철거를 보류한다. 변경된 범위를 다시 대조하고 최신 검증 시도로 판정한다. 철거 후에는 지역 rental을 호출할 수 없으므로 보존한 증빙과 중앙의 과거 대여 상세를 사용한다. 중앙 billing·mileage는 철거 뒤에도 원래 지역 번호로 조회할 수 있다.
  5. 철거 뒤에도 tenant는 원래 지자체 번호와 철거 때 확인한 반영 요청 번호로만 API-PAY-16을 추가 조회할 수 있다(Payment D-PAY-30). 결과가 달라지거나 조회에 실패해도 철거 당시 `READBACK` 증빙은 그대로 둔다.

```mermaid
flowchart TD
    classDef main fill:#E8F0FE,stroke:#3B6FD8,color:#1a1a1a
    classDef exc fill:#FCE8E6,stroke:#D93025,color:#1a1a1a
    classDef done fill:#3B6FD8,stroke:#3B6FD8,color:#ffffff
    A["1. 정리 완료·지도 제외·인계 대상 확정"]:::main --> B["2. 지역 integration과 중앙 account 각각 조회"]:::main
    B --> V{"인수 증빙 일치 및 최신 안내 명단 양쪽 검증 완료?"}
    V -->|"아니요·불명"| D
    V -->|"예·명시적 0건 포함"| R["2. 미확정 목록 확인 후 tenant가 billing·mileage·지역 rental·payment 직접 조회"]:::main
    R --> T{"요청별 마지막 결과 증빙 완전 또는 명시적 0건?"}
    T -->|"아니요·변경"| D
    T -->|"예"| M["2. 마감 대조 2종·보존·유형별 근거 확인"]:::main
    M -->|"누락·실패·변경"| D["검증 보류·원본과 서비스 유지"]:::exc -.->|"복구 후 재검증"| B
    M -->|"배포"| G["3. 중앙 전환 기록 후 API-RNT-55 확인"]:::main
    G -->|"확인 불가"| D
    G -->|"확인"| Vfy["API-TNT-35 유형 확인"]:::main
    M -->|"등록 취소·미배포 입증"| Vfy
    Vfy -->|"불명·만료"| D
    Vfy -->|"유효"| C["지역 차단 순차 적용·두 Pod 개별 검증"]:::main
    C -->|"누락·실패·변경"| D
    C -->|"인프라 최종 확인"| E["4. 중앙 rental 또는 미배포 증빙과 독립 관측 재확인·최초 승인·철거 요청"]:::main
    E --> Q{"삭제 직전 API-TNT-35 → 34 → 최신 증빙·두 Pod 일치?"}
    Q -->|"예"| F(["5. 해당 지역만 철거·결과 회신"]):::done
    Q -->|"증빙 무효"| Recheck["삭제 보류·재검증·동일 작업 재승인"]:::exc --> Q
    Q -->|"결과 확인 불가"| H["작업 유지·조건 해소 후 새 조회"]:::exc --> Q
    E -->|"보완"| D
```

**요구사항**: (확인 필요)

**결정**: D-TNT-12, D-TNT-17, D-TNT-25, D-TNT-28, D-TNT-35, D-TNT-49(계정 조회·명단 전송 규격과 결과 조회 상한은 제안), D-TNT-51, D-TNT-56, D-TNT-60

**미정**: 지역 증빙·미확정 목록·‘미전송 종료’ 건수 전달 규격과 조회당 100건 상한, 한 번도 전송하지 않은 기존 서비스 결제의 ‘미전송 종료’ 포함 여부, 원본 보관 세부 사항과 결과 재요청 대기 시간, 독립 관측·미배포 증빙 전달과 부분 배포 처리, 미배포 지역의 철거 선행 증빙 대체 조건, 첫 Gateway 검증 전 비교할 증빙이 없을 때의 응답, 철거 실패 확정 후 복구 절차([5.2](#tnt-open))

---

### F-TNT-13 · Redis 지자체 상태 갱신·복구

**개요**: tenant만 [Redis](#tnt-redis)의 [지자체 상태](#tnt-tenant-status)를 갱신한다. 다른 서비스는 참고용으로 읽는다.

**행위자**: 시스템

**시작 계기**: F-TNT-01 등록, F-TNT-04·11·19 상태 변경, F-TNT-12 지도 노출 변경, 1분 주기 전체 갱신(안)

**흐름**
1. 실제 적용 직후에는 해당 지자체를, 정기 작업에서는 전체를 대상으로 삼는다. 현재 상태와 판정값 7개, 현재 적용 번호와 최신 변경 번호를 원본에서 읽는다. 미래 상태를 현재 값으로 쓰지 않는다.
2. 해당 번호의 [Redis](#tnt-redis) 값을 즉시 갱신한다. 최신 값보다 오래된 변경은 적용하지 않는다.
3. 정기 작업에서 기존 값을 일괄 삭제하지 않고 누락·불일치한 값을 복구한다. 원본이 그대로면 [상태 변경 번호](#tnt-status-change-number)를 올리지 않는다. 원본의 두 번호와 값이 모두 일치하면 만료 시간만 갱신한다(안). tenant가 멈추면 각 키는 마지막 저장 또는 갱신부터 180초 후 만료한다(안).

**예외 흐름**
- **E1**(1·2): 갱신 실패 → 원본의 업무 결과를 유지하고 실패 건을 제한된 횟수만큼 다시 시도한다. 계속 실패하면 해당 건을 기록하고 다음 정기 작업에서 복구한다. 횟수와 간격은 상세 설계에서 정한다.
- **E2**(3): 일부 지역만 실패 → 나머지는 계속 처리한다. 전체 유실 시에도 원본으로 다시 채운다. 지도 등에서 참고하는 [Redis](#tnt-redis) 값이 없거나 읽을 수 없으면 F-TNT-14 지자체 최신 상태 확인으로 원본을 조회한다.
  - [API-TNT-29 지자체 최신 상태 확인](Tenant_API명세서.md#api-tnt-29)도 실패하면 station은 해당 지역의 지도를, policy는 지자체 정책과 이용권 판매 안내를 보여 주지 못한다. 지자체 상태가 필요 없는 공통 약관은 계속 조회할 수 있다.
  - 이때 integration은 조회 권한이 있는 자기 지역의 자산 처리 결과와 ‘지자체 상태 확인 불가’만 표시한다. 등록·정정은 허용하지 않는다.
- **E3**(2): 운영 재개 뒤 이전 [운영 중지](#tnt-tenant-status)의 재시도가 도착 → 최신 활성을 유지한다. 갱신·복구로 업무 [이벤트](#tnt-events-notifications)나 [알림](#tnt-events-notifications)을 다시 발행하지 않는다.

**요구사항**: RQ-102(적용 확인 필요)

**결정**: D-TNT-14, D-TNT-24, D-TNT-30, D-TNT-37

**미정**: 전체 갱신 주기, 키 만료 시간과 반영 지연 측정 기준([5.2 제안](#tnt-open))

---

### F-TNT-14 · 지자체 최신 상태 확인

**개요**: 지자체 번호로 원본의 현재 상태와 [판정값](#tnt-decision-flags) 7개를 반환한다. 현재 적용 번호·실제 적용 시각, 최신 변경 번호, 유효한 예정 상태·판정값·적용 시각·예약 번호(없으면 없음)를 함께 제공한다. 운영 종료 시 실제 종료 시각을 포함하고, 정리 완료 뒤에는 정리 완료 시각도 포함한다(지역 rental의 대조 마감에 씀, Rent D-RNT-144). 한 번이라도 활성이 된 지자체는 [서비스 개시 시각](#tnt-service-start)(최초 활성 전환의 실제 적용 시각)도 포함하고, 아직 활성이 된 적이 없으면 비운다(D-TNT-55). 예정이 없을 때는 예정 상태·시각을 임의로 채우지 않는다. 복구 시 대상 예약 번호의 교체·취소·적용 여부를 구분한다.

**자산 등록 판정** · 현재 상태가 준비·활성·운영 중지이고, 적용 시각에 도달한 유효한 종료 예정이 없을 때만 등록 가능으로 답한다. 예를 들어 14시 종료 예정이 유효하면 14시부터 실제 상태가 활성이어도 등록은 불가하다. 이는 현재 상태와 현재 적용 번호를 바꾸지 않는다. 종료 예정이 교체·취소되면 대상 예약의 제한만 제거하고 새 예정과 현재 상태로 다시 계산한다. 실제 종료 후에는 등록할 수 없다.

**행위자**: 지역 rental·field-ops·report·prediction, billing, mileage, statistics, policy, account, 자산을 등록하거나 상태를 참고하는 서비스

**시작 계기**: 관리자 저장·등록 직전 확인, 사본 대조·복구 또는 참고값 누락·모순·장애. 대여·구매는 자체 사본으로 판정하며, 사본이 있으면 판정 중에 tenant나 Redis를 호출하지 않는다.

**사본 대조 기준**

- 지역 rental·billing·mileage·statistics·지역 prediction·지역 field-ops·지역 report·지역 bike·지역 station·지역 integration은 하루 한 번 자기 범위의 현재 적용 번호와 최신 변경 번호를 사본과 비교한다. billing·statistics는 F-TNT-15 지자체 기본 정보 목록 조회로 대상 번호를 확인한다.
- policy는 하루 한 번 F-TNT-15 목록과 기존 번호를 합쳐 종료 미확인 번호를 확인한다. 목록 누락만으로 종료를 판단하지 않는다.
- 사본이 없거나 번호가 다르면 해당 지자체의 현재 상태와 유효한 예정을 원본에 맞춘다. 실제 적용 이력이 빠졌으면 statistics·field-ops·mileage는 F-TNT-18로 빠진 구간만 복구한다. 늦게 도착한 응답으로 더 최신인 사본을 덮어쓰지 않는다.

**제공 범위**

| 쓰임 | 쓰는 서비스 | 받는 값 | 기준 |
|---|---|---|---|
| 구매 사본 대조·복구 | billing F-BIL-22 4단계 | 위 공통 응답 | 하루 1회 대조. 이와 별개로 API-BIL-01 구매 가능 여부 확인·API-BIL-02 구매 요청·API-BIL-04 선택 지자체 안내에서 상태 사본 누락을 확인하면 응답과 별도로 [API-TNT-29 지자체 최신 상태 확인](Tenant_API명세서.md#api-tnt-29)으로 해당 지자체만 한 번 조회. 같은 지자체를 다시 묻는 간격은 [Billing 0.5 기준값](../billing/Billing_기능명세서.md#05-기준값)의 pod별 제안값을 따름(D-BIL-61) |
| 대여 사본 대조·복구 | 지역 rental F-RNT-26·28 | 위 공통 응답 | 하루 1회 대조. 사본이 없는 경우에만 먼저 복구한 뒤 같은 요청을 판정한다. 저장 후 EV-RNT-13 회신 |
| 적용 확정 지연 확인 | 지역 rental F-RNT-28 | 위 공통 응답 | 예정 시각에서 5분(안)이 지나도 확정·교체·취소가 모두 없으면 첫 점검에 한 번 조회. 늦은 교체·취소를 받으면 예정만 갱신하고 별도 조회 없이 다시 판정 |
| 종료 미반영 복구 | 지역 rental·field-ops·report(F-RPT-08) | 위 공통 응답 | 세 서비스 모두 하루 1회 상태를 대조한다. F-TNT-12 정리 확인에서 종료 미반영으로 응답한 뒤에는 일일 대조와 별도로 해당 지자체를 조회한다. |
| 자산 등록 제한 재확인 | 지역 bike·station·integration | 대상 예약 처리 결과와 자산 등록 가능 여부 | 예약 결과가 불분명하면 원본으로 확인한다. 취소·교체만으로 무조건 허용하지 않는다. |
| 자산 서비스 상태 사본 대조 | 지역 bike F-BIK-10·station F-STN-12·integration F-ITG-15 | 위 공통 응답 | 하루 1회 현재 적용 번호와 최신 변경 번호를 대조해 누락을 복구한다. 등록 직전 확인은 별도로 유지한다. |
| 서비스 개시 시각 보충 | account F-ACC-23, 지역 integration F-ITG-15 | 서비스 개시 시각 | EV-TNT-02 활성 적용 확정을 놓쳐 서비스 개시 시각이 빈 지자체만 위 하루 1회 대조에서 채운다. 이 값은 바뀌지 않으므로 이미 기록한 값은 덮어쓰지 않는다. 이관 회원 첫 로그인 허용과 3년 보관 기한에 쓴다(D-ACC-67, D-ITG-51) |
| 적용 이력 복구 | statistics·지역 field-ops·mileage | 위 공통 응답 | 직전 적용 번호 불일치 또는 하루 1회 대조에서 빠진 적용 이력을 확인하면 F-TNT-18로 복구 |
| 마일리지 상태 대조 | mileage F-MIL-05 | 위 공통 응답 | 적용 확정만 반영하고 하루 1회 대조. 사본이 없는 지역은 원본으로 복구 |
| 예측 대상 확인 | 지역 prediction F-PRD-04·07 | 위 공통 응답 | 적용 확정으로 예측 대상을 갱신하고 하루 한 번 대조한다. 사본에 없는 지역은 별도 확인 |
| 운영 정책·상품 등록·변경·취소 | policy F-POL-07·08 | 위 공통 응답 | 저장 직전 1회. 준비·활성·[운영 중지](#tnt-tenant-status)이고 정책 저장 가능이 ‘예’ |
| 이관 정책 확정 | policy F-POL-17 | 위 공통 응답 | 확정 직전 1회. 준비 상태·정책 저장 가능·초안 준비 적용 번호 일치 필수. 내부 초안 접수 중 연쇄 호출 없음 |
| 정책 원본 수집·전송(제안) | 지역 integration | 위 공통 응답 | 자기 지역 준비 상태와 적용 번호 확인 후 별도로 policy에 초안 전송. 불명확하면 전송을 보류한다 |
| [지자체 GENERAL](#tnt-tenant-general)·[배송기사](#tnt-delivery-driver) 발급·수정(담당자 교체 포함)·재개·재발급 | account F-ACC-11·13·14·16 | 위 공통 응답 | 새 변경 직전 1회. 준비·활성·[운영 중지](#tnt-tenant-status)이고 계정 관리 가능이 ‘예’ |
| 자전거·대여소 직접 등록 | bike 또는 station | 위 공통 응답 | 준비·활성·[운영 중지](#tnt-tenant-status)이고 [자산](#tnt-assets) 등록 가능이 ‘예’ |
| [데이터셋](#tnt-dataset)·비콘 파일 일괄 등록 | integration만 | 위 공통 응답 | 준비·활성·[운영 중지](#tnt-tenant-status)이고 [자산](#tnt-assets) 등록 가능이 ‘예’ |
| 참고 조회 대체 | [Redis](#tnt-redis)를 참고하는 서비스 | 위 공통 응답 | 해당 업무 [판정값](#tnt-decision-flags) 사용 |
| 준비 확인·종료 누락 복구 | account F-ACC-23 | 위 공통 응답 | 미확인 건과 종료 통지 누락 가능성이 있는 번호를 하루 1회 대조. 종료된 계정은 복원하지 않음 |
| 기본 정책 누락 복구 | policy F-POL-16 | 위 공통 응답 | F-TNT-15 대조 후 정책 이력이 없는 후보만 확인. 상태·[판정값](#tnt-decision-flags)이 일치하는 [등록 대기](#tnt-tenant-status)·준비만 최초 생성 |
| 종료 통지 복구 | policy F-POL-16 | 현재 상태·현재 적용 번호·실제 종료 시각 | 하루 1회 대조. 종료 정보 누락·모순, Redis 장애 또는 예정 시각 후 미확정 시 즉시 재확인. 수신 시각으로 대체하지 않음 |

- 관리자 저장·등록 업무를 처음 받은 서비스가 해당 [지자체 번호](#tnt-tenant-number)로 한 번 확인한다. [Redis](#tnt-redis)에 남은 값이나 상태 변경 [이벤트](#tnt-events-notifications)만으로 새 등록을 허용하지 않는다.
- F-TNT-16의 최초 발급·재요청은 tenant에서 직접 확인한다. 기본 정책 생성과 종료에 따른 계정 자동 중지는 [이벤트](#tnt-events-notifications)로 처리한다. 반납·임시잠금 해제·미납 결제에는 호출하지 않는다.
- 관리자의 직접 계정 중지는 tenant 장애 중에도 account가 권한·관할·계정 상태와 종료 기록을 확인해 처리한다. [배송기사](#tnt-delivery-driver) 중지는 F-ACC-17의 [현장 작업](#tnt-field-task) 확인을 유지한다. 기존 요청의 결과 조회에도 새 변경 판정을 반복하지 않는다.
- tenant는 원본만 조회하며 이 호출 안에서 다른 서비스를 다시 부르지 않는다.
- 지역 rental의 사본 부재 시 최초 복구를 제외하고 사본 대조·복구는 대여·구매 판정과 분리한다. 응답이나 이벤트에 없는 번호를 만들지 않는다. 운영 중지는 정책 예약 시행을 막지 않으며 실제 종료와 시행 시각이 같으면 종료를 우선한다.

**자산 등록 확인과 복구**

| 작업 | F-TNT-14 호출 주체와 시점 | 필수 확인 실패 시 처리(E2) |
|---|---|---|
| 자전거 직접 등록 | bike가 식별번호 발급 전 1회(F-BIK-01) | 번호 발급·저장 없이 거절하고 재시도 안내 |
| 대여소 직접 등록 | station이 저장 전 1회(F-STN-03) | 저장 없이 거절하고 재시도 안내 |
| 일괄 등록 신규 접수 | integration이 파일 접수 전 1회 | 접수 거절 및 재시도 안내. 자동 재확인 대상으로 등록하지 않음 |
| 관리자 요청(정정 근거 등록 등) | integration이 요청 접수 시 1회 | 요청 거절 및 재시도 안내. 자동 재개 여부는 integration이 판단 |
| 이미 접수한 자동 반영 작업 | integration이 실제 반영 또는 자동 재시도 직전 1회 | 전송 보류. 기존 진행 내역을 유지하고 F-ITG-15에서 재확인 |

- F-BIK-07과 F-STN-05·10은 자기 [지자체 번호](#tnt-tenant-number)와 자체 종료 차단 기록을 확인한다. 같은 일괄 작업에서 하위 서비스나 묶음·행마다 F-TNT-14를 다시 호출하지 않는다.
- integration은 F-ITG-15에서 상태와 등록 가능 여부를 다시 확인해 허용된 경우에만 남은 작업을 진행한다.
- 운영 종료가 확인되면 전송·재전송을 중단한다. 이미 보낸 자산만 F-ITG-14에서 결과를 확인한다. 회원 자료는 F-TNT-12의 철거 전 계정 인수와 이관 결과 직접 조회 절차을 따른다.

**예외 흐름**
- **E1**: 번호가 없거나 지역의 조회 범위를 벗어남 → 제공을 거절한다. 호출자는 해당 응답을 근거로 업무를 허용하지 않는다.
- **E2**: 원본 확인 실패·무응답·판정값 누락·모순 → 직접 등록·신규 접수·관리자 요청 등 필수 확인 요청은 거절하고 재시도를 안내한다. 기접수 자동 작업은 전송을 보류하고 재확인한다. 유효한 종료 예정으로 인한 등록 제한은 정상 응답이다.
- **E3**: 복구에 필요한 상태·번호·실제 적용 시각을 확인할 수 없음 → 기존 사본과 제한을 유지한다. 확정 지연 확인에 무응답이면 지역 rental은 신규 대여 차단을 유지하고 다음 점검에 다시 묻는다. 사본이 없어 최초 복구도 실패하면 대여를 거절하고 재시도를 안내한다. 정기 대조가 실패하면 기존 사본을 유지한 채 해당 서비스의 대조 절차에 따라 재시도한다.

**이용권 구매 판정 예시**(billing F-BIL-01·02·03·18·22, payment F-PAY-01)

구매 화면과 주문 생성 직전 모두 billing의 사본을 사용한다. 상품이 보였어도 주문 생성 시점의 사본으로 다시 판정한다.

| 상황 | 판정 기준 | 처리 |
|---|---|---|
| 현재 활성이고, 중지·종료 예정이 없거나 그 시각이 아직 오지 않음 | 사본의 구매 가능 값 | 다른 조건도 충족하면 주문 생성 |
| 상품 표시 후 예정 시각 도래 또는 중지·종료 확정 | 확정이 늦어도 유효한 예정 시각부터 제한 | 새 주문을 만들지 않고 사유 안내 |
| [API-BIL-01 구매 가능 여부 확인](../billing/Billing_API명세서.md#api-bil-01)에서 상태 사본 누락 | 주문에 필요한 변경 순서를 받을 수 없음 | 구매 요청까지 가지 않아도 응답과 별도로 복구 시작 |
| [API-BIL-02 구매 요청](../billing/Billing_API명세서.md#api-bil-02)에서 상태 사본 누락 | 자격·변경 순서·판매 여부 확인에서 먼저 끝난 요청은 복구 대상에서 제외 | 새 주문·결제를 만들지 않고 응답과 별도로 복구 시작 |
| [API-BIL-04 선택 지자체 안내](../billing/Billing_API명세서.md#api-bil-04)에서 상태 사본 누락 | 구매·대여 가능 여부를 확정할 수 없음 | 응답과 별도로 복구 시작 |
| 적용 시각 전에 만든 주문 | payment 결제 생성 후 3분간 승인 요청 가능 | 기한 연장 없이 기존 결제 절차 유지. 이미 승인 중이면 결과까지 확인 |

상태 사본이 누락된 세 경우 모두 billing은 복구를 기다리지 않고 503 `BIL_TENANT_COPY_MISSING`으로 재시도를 안내한다. 해당 지자체의 현재 상태와 유효한 예정을 사본에 반영한 뒤 다음 요청에서 다시 판정한다. tenant가 응답하지 않거나 미등록 지자체라고 답하면 사본을 그대로 둔다(Billing D-BIL-61).

결제가 성공하면 billing이 이용권을 발급한다. 사용 전을 포함한 만료 전 발급분과 환불 중 이용권은 실제 중지·종료 적용 확정 후 안내 대상이다. 만료된 발급분, 환불 완료·소멸 건은 제외한다. 환불은 기존 기준을 따른다. F-BIL-18의 발급 뒤 요청과 F-BIL-22의 대량 요청은 지자체·현재 적용 번호·회원별 한 번만 처리한다. 구매 전 예정 안내는 5.2에서 협의한다.

**요구사항**: (확인 필요)

**결정**: D-TNT-14, D-TNT-24, D-TNT-38, D-TNT-41, D-TNT-44, D-TNT-45·46·47, D-TNT-55

**미정**: 지역 rental 확정 지연 확인 시간, tenant 가용성 검증(5.2 제안)

---

### F-TNT-15 · 지자체 기본 정보 목록 조회

**개요**: 허용 범위 전체의 [지자체 번호](#tnt-tenant-number)·이름·[정보 변경 번호](#tnt-info-change-number)를 한 번에 제공한다. 호출자는 EV-TNT-03으로 받은 이름 사본을 대조한다. billing·statistics는 이 목록으로 F-TNT-14에서 대조할 지자체를 찾는다.\
**행위자**: statistics, billing, policy, 지역 station(자기 지역만, 중앙 서비스의 종료 지역 포함 범위는 협의)\
**시작 계기**: 사본을 가진 서비스가 하루 한 번 [Feign](#tnt-feign)으로 요청

**제공 범위**

| 쓰임 | 쓰는 서비스 | 받는 값 | 기준 |
|---|---|---|---|
| 중앙 기본 정보 대조 | policy·statistics·billing | [지자체 번호](#tnt-tenant-number), 이름, [정보 변경 번호](#tnt-info-change-number) | 업무에 필요한 전체 범위. 과거 내역에 필요한 종료 지역 포함(안) |
| 지역 기본 정보 대조 | station | 같은 세 항목 | 운영 종료·정리 완료 후에도 철거 전까지 자기 지자체 번호만 허용한다. 지도 노출과 자산 등록 판정은 바꾸지 않는다. 같은 이름으로 재등록한 새 번호는 제외한다 |

tenant는 [공식 지자체 코드](#tnt-official-code)·[지도 영역](#tnt-map-bounds)·[지자체 상태](#tnt-tenant-status)·[판정값](#tnt-decision-flags)·[운영 종료](#tnt-tenant-status) 시각을 이 응답에 포함하지 않는다. 호출자가 누락된 사본을 채우고 더 큰 [정보 변경 번호](#tnt-info-change-number)만 반영한다. 대조 중 더 최신 [이벤트](#tnt-events-notifications)가 도착하면 그 값을 유지한다.

**예외 흐름**
- **E1**: station이 다른 지역이나 철거된 번호를 요청 → 거절한다. 정리 완료·경로 전환만으로 철거됐다고 판단하지 않는다. 실제 철거 여부는 인프라의 완료 회신으로 확인한다(안).
- **E2**: 전체 조회 실패·무응답 → 일부 결과를 전체로 간주하지 않는다. 호출자는 기존 사본을 유지하고 다음 대조에서 다시 확인한다.
- **E3**(이름 충돌): station은 같은 [정보 변경 번호](#tnt-info-change-number)에 이름이 다르면 기존 사본을 유지하고 충돌을 기록한다. 일일 대조에서 원본과의 불일치가 확인되면 지자체 번호와 충돌 당시 정보 변경 번호를 EV-STN-03으로 tenant에 비동기 통지한다(F-STN-12 E4). 조회 자체로 정정본을 발행하지 않는다.
  1. tenant가 발신 station의 관할과 원본의 정보 변경 번호를 확인한다. 다른 지역이나 이미 철거한 번호의 통지는 거절한다. 충돌 당시 번호가 현재 번호와 다르거나 이미 처리한 통지이면 정정본을 발행하지 않는다. 원본 오류가 의심되면 발행을 보류하고 담당자가 확인한다.
  2. 최초 충돌이 확인되면 해당 번호의 이름·코드·지도 영역을 그대로 두고 현재 번호가 충돌 당시와 같을 때만 정보 변경 번호를 1 올려 EV-TNT-03을 한 번 발행한다. 정정 표시 필드를 보내지 않는다. 사유와 이력을 남긴다. 운영 종료 후 철거 전에도 이 복구만 허용한다. 상태 변경 번호·운영 상태·지도 노출은 유지한다.
  3. 정정본을 반영한 뒤에도 같은 충돌이 반복되면 자동 발행을 중단하고 EV-COM-01로 ROOT에 지자체·정정 정보 변경 번호별 한 번만 알린다. 이전 번호의 지연·중복 통지는 반복 충돌에서 제외한다.

**요구사항**: (확인 필요)

**결정**: D-TNT-30, D-TNT-39, D-TNT-48

**연동**: station F-STN-12 지자체 상태·정보 변경 반영, EV-STN-03 충돌 통지, EV-TNT-03 기본 정보 변경, 재발 시 EV-COM-01 운영 경보

**미정**: 중앙 서비스의 종료 지역 조회 범위, 공통 이벤트 표에 충돌 통지·종료 후 정정 예외 반영([5.2 제안](#tnt-open))

---

### F-TNT-17 · 지역 서비스 배포 결과 반영

**개요**: 최초 배포와 재배포 모두 현재 대기 중인 작업의 결과만 한 번 반영한다. 배포 완료 시 [중앙 MASTER](#tnt-central-roles)가 F-TNT-16을 실행할 수 있게 한다.

**행위자**: 시스템, 인프라

**시작 계기**
- 배포 결과 반영은 인프라가 [Kafka](#tnt-kafka)로 보낸 EV-INF-01 배포 결과를 받으면 1부터 시작한다. 철거 결과는 F-TNT-12 정리 확인에서 처리한다.
- 인프라가 장애 해소를 확인해 보낸 통지는 E3에서 처리한다. 배포 결과보다 먼저 올 수 있다(D-TNT-58).

**실행 전 확인** · 인프라가 실행·재시도 직전에 API-TNT-33으로 조회한다. 현재 대기 중인 배포만 허용한다. 중단 요청·등록 취소·운영 종료·철거 대상이면 차단한다. 유효한 종료 예정 시각이 지났으면 적용 처리 전에도 배포하지 않는다. 인프라도 중단은 해당 작업, 철거는 해당 지자체 전체의 차단 기록을 확인한다. 철거 실패·완료 후에도 유지하며 실제 GitOps 반영까지 같은 지자체의 작업 순서를 제어한다. 지역 7개 서비스의 실행·설정·DB 연결과 두 Gateway의 전달을 확인한 뒤 결과를 통지한다.

**흐름**
1. [지자체 번호](#tnt-tenant-number)와 작업 번호가 현재 [배포 작업](#tnt-deployment-job)과 일치하고 작업 종류가 배포이며 [결과 대기](#tnt-deployment) 상태인지 확인한다. [운영 종료](#tnt-tenant-status) 여부도 확인한다.
2. 해당 번호의 지역 rental·station·bike·integration·field-ops·report·prediction 7개 모두 정상 실행되고 해당 지역 설정, 필요한 [DB](#tnt-db) 연결과 Gateway 두 인스턴스의 요청 경로가 정상인지 인프라의 결과로 확인한다(D-TNT-33). [자산](#tnt-assets) 등록과 예측 결과 생성은 배포 완료 조건에서 제외한다.
3. 성공과 실패 모두 기록 직전에 1의 조건을 다시 확인한다. 현재 대기 작업에만 결과와 확인 시각을 한 번 기록한다. 실패하면 E3을 따른다. 배포 결과 자체로는 [지자체 상태](#tnt-tenant-status)나 [발급 상태](#tnt-issuance-status)를 바꾸지 않는다.
4. 배포 확인 전에 수신한 [최초 비밀번호 변경](#tnt-first-password-change) [이벤트](#tnt-events-notifications)가 보류 중이면 F-TNT-11에서 다시 검사한다(안). [등록 대기](#tnt-tenant-status)·[미발급](#tnt-issuance-status)이면 5로 간다. 이미 준비로 전환됐거나 [발급됨](#tnt-issuance-status)·[운영 종료](#tnt-tenant-status)이면 [알림](#tnt-events-notifications) 없이 끝낸다.
5. 지자체 번호·배포 작업 번호별로 EV-TNT-05를 한 번 요청한다(D-TNT-52). notification은 최초 요청 후 24시간이 되기 전까지 중앙 MASTER의 웹 알림함에만 저장한다. 열 때 F-TNT-08에서 최신 상태를 확인하고 가능하면 중앙 MASTER가 F-TNT-16을 직접 실행한다. 알림 지연·실패·기한 만료는 배포 완료와 직접 발급에 영향을 주지 않는다.

**예외 흐름**
- **E1**(1·3): 없는 번호, 다른 번호 또는 과거 작업의 결과 → 현재 작업에 반영하지 않는다. 이미 반영한 결과를 다시 받으면 상태 변경과 [알림](#tnt-events-notifications) 요청을 반복하지 않는다.
- **E2**(1·3): [운영 종료](#tnt-tenant-status) 후 성공 통지 → 발급과 [알림](#tnt-events-notifications)을 차단한다. 기존 번호의 남은 자원 확인에만 사용한다.
- **E3**(2·3): 배포 실패 또는 결과 미확인 → 발급을 보류한다.
  - **배포 실패** · 실패 사유를 남긴다. 같은 지자체·작업의 장애 해소 통지가 이미 있으면 즉시 재배포 조건을 검사한다. 없으면 발급을 보류하고 통지를 기다린다. 실패 결과를 다시 받는 것만으로는 재배포하지 않는다.
  - **장애 해소** · 현재 배포 작업의 결과가 대기 또는 실패일 때에만 첫 EV-INF-02에 담긴 장애 해소 시각(`recoveredAt`)을 기록한다. 중복 통지로 이 시각을 바꾸지 않는다. 결과 대기이면 그대로 기다린다. 완료된 작업, 다른 지자체와 이전 작업의 통지는 무시한다.
  - **재배포** · 등록 대기이고 현재 작업이 해당 실패 건이며 중단 요청·등록 취소·운영 종료·철거 대상이 아닐 때만 새 작업 번호를 발급한다. 종료 예정 시각이 지났거나 철거 검증을 시작했으면 재배포하지 않는다. 이전 실패 근거는 유지하고 현재 작업을 결과 대기로 교체하면서 EV-TNT-06을 한 번만 요청한다. 이후 이전 작업의 통지가 오면 E1을 따른다.
  - **결과 미확인** · 현재 작업을 결과 대기로 유지한다. 결과 전달만 실패한 경우 인프라가 기존 작업 번호와 저장한 결과로 EV-INF-01만 다시 보낸다. 배포를 반복하지 않고 1부터 대조한다.
- **E4**(5): [알림](#tnt-events-notifications)만 실패 → 완료 기록을 유지하고 상세에서 직접 발급할 수 있다(안).

**유스케이스 흐름도**(파랑: 기본 흐름, 초록: 대안 흐름, 회색 점선: 후속 흐름, 빨강: 예외 흐름)

```mermaid
flowchart TD
    classDef main fill:#E8F0FE,stroke:#3B6FD8,color:#1a1a1a
    classDef alt fill:#E6F4EA,stroke:#2E8B57,color:#1a1a1a
    classDef post fill:#F1F3F4,stroke:#80868B,stroke-dasharray:4 3,color:#1a1a1a
    classDef exc fill:#FCE8E6,stroke:#D93025,color:#1a1a1a
    classDef done fill:#3B6FD8,stroke:#3B6FD8,color:#ffffff

    B1["1. 지자체·현재 대기 작업·종류·종료 여부 대조"]:::main
    B2["2. 지역 서비스 7개와 Gateway 양쪽 확인"]:::main
    B3["3. 현재 대기 작업의 결과를 한 번만 기록"]:::main
    B4["4. 보류 이벤트 재검사 후 발급 조건 확인(안)"]:::main
    E1["E1. 불일치·중복 무시"]:::exc
    E2["E2. 종료된 번호의 자원만 확인"]:::exc
    E3["E3. 배포 실패 시 발급 보류"]:::exc
    E4["E4. 완료 기록 유지"]:::exc
    OK(["상세에서 직접 발급 가능"]):::done
    B1 -->|"불일치·중복"| E1
    B1 -->|"운영 종료"| E2
    Wait(["결과 대기 · 발급 보류"]):::done
    Wait -.->|"EV-INF-01 수신"| B1
    Wait -.->|"결과 전달만 실패"| Replay["인프라가 기존 작업 번호로 저장한 결과만 재전송"]:::post
    Replay --> B1
    B1 -->|"현재 작업의 결과"| B2
    B2 -->|"성공 또는 실패 확인"| B3
    B3 -->|"실패 사유 기록"| E3
    Wait -.->|"해소 통지가 먼저 도착"| Early["해당 작업에 최초 통지만 기록"]:::post
    Early --> Wait
    E3 -->|"해소 미확인"| Hold(["실패 유지 · 발급 보류"]):::done
    Hold -.->|"같은 작업의 해소 통지 수신·기록"| Check["현재 작업·실패·재배포 차단 사유 재확인"]:::post
    E3 -->|"해소 통지 보관 중"| Check
    Check -->|"작업 불일치·중단·등록 취소·종료·철거"| Stop(["재배포 요청 없음"]):::done
    Check -->|"현재 실패 작업 · 차단 없음"| Retry["Tenant가 새 작업 번호로 재배포 요청 · EV-TNT-06"]:::post
    Retry --> Wait
    B3 -->|"성공"| B4
    B4 -->|"등록 대기·미발급"| B5["5. EV-TNT-05 중앙 웹 알림함만 · 최초 요청 후 24시간 미만"]:::main
    B4 -->|"이미 준비 전환·발급됨 또는 운영 종료"| Skip(["추가 발급 안내 없음"]):::done
    B5 -->|"알림 요청 성공"| OK
    B3 -->|"작업 변경·중복"| E1
    B3 -->|"그사이 운영 종료"| E2
    B5 -->|"알림 실패"| E4
    E4 --> OK
```

**요구사항**: (확인 필요)

**연동**: 인프라 배포 결과 수신(EV-INF-01), 장애 해소 통지 수신(EV-INF-02, D-TNT-58), 재배포 요청(EV-TNT-06), F-TNT-11, EV-TNT-05(D-TNT-52)

**결정**: D-TNT-33, D-TNT-40, D-TNT-58, D-TNT-59

**연동 시험**: EV-INF-02는 [공통 설계 10장](../공통_설계문서.md)에 반영했다. 인프라 권한 적용과 실제 통지·내부 조회 시험은 별도다.

---

### F-TNT-18 · 실제 상태 변경 이력 제공

**개요**: 중앙 tenant가 기존 [적용 이력](#tnt-applied)을 지자체 번호별로 유지하고 누락된 구간만 제공한다. 운영 종료와 지역 서비스·전용 스키마 철거 후에도 기존 번호로 필요한 이력을 조회할 수 있다. 활성 운영일은 호출 서비스가 계산한다.

**행위자**: statistics, 지역 field-ops, mileage

**시작 계기**: 적용 확정의 직전 적용 번호와 사본의 현재 적용 번호가 다르거나 하루 1회 대조에서 누락을 발견했을 때 지자체 번호와 마지막으로 연속 확인한 적용 번호 또는 필요한 기간으로 요청

**제공 범위**

| 쓰임 | 쓰는 서비스 | 받는 값 | 기준 |
|---|---|---|---|
| 적용 이력 복원 | statistics F-STT-03·04, field-ops F-FOP-11, mileage F-MIL-05·12 | 직전 적용 번호·적용 번호·실제 시각·상태 | 마지막 연속 확인 번호 이후 실제 전이만 순서대로 제공 |

예정 등록·교체·취소와 지도만 바뀐 기록은 제외한다. 최초 사본이 없으면 등록부터 대조한다. 번호 간격만으로 누락을 판단하지 않는다. 예를 들어 10까지 확인한 뒤 직전 적용 번호가 12인 재개 13을 받으면 현재는 활성으로 갱신하되 12까지 복구한 뒤 13까지 연속 확인한 것으로 기록한다.

**예외 흐름**

- **E1**: 권한 밖의 지역·범위 → 제공 거절.
- **E2**: 이력 누락·확인 불가 → 불완전한 구간을 알린다. 호출자는 영향받은 집계·적립을 확정하지 않고 다시 확인한다. 과거 응답으로 현재 상태를 되돌리지 않는다.

**요구사항**: (확인 필요)

**결정**: D-TNT-47

**미정**: 미완료 적립 대조와 통계 재산출에 필요한 이력을 유지한다. 구체적인 보존 기간은 상세 설계에서 결정한다(부록 B.3).

---

### F-TNT-19 · 운영 중지·종료 예정 적용

**개요**: 유효한 예정의 적용 시각에 실제 상태를 확정한다. 예정 등록 시점의 준비 이력과 달라졌다면 적용할 때의 이력을 기준으로 한다.

**행위자**: 시스템

**시작 계기**: F-TNT-05·06에서 지정한 시각 도래 또는 재시작 후 기한이 지난 미처리 예약 발견

**흐름**

1. 지자체 번호·예약 번호·시각을 현재 유효한 예정과 대조한다. 수신 확인이 없어도 진행한다.
2. 현재 상태와 준비 이력을 다시 확인하고 아래 분기별 결과를 정한다. 실제 적용 시각·상태·새 적용 번호를 [적용 이력](#tnt-applied)에 남긴다. 예약의 사유·역할이 담긴 작업 이력과 EV-TNT-02 적용 확정 발행 기록을 함께 저장하고 예약을 닫는다. 공문은 예약 이력에 연결한다.
3. F-TNT-13 Redis 갱신과 EV-TNT-02 적용 확정 발행을 독립적으로 처리한다. 발행 시간은 유효한 예정 시각부터 [Kafka](#tnt-kafka) 최초 발행 성공 확인까지 측정한다(NF-TNT-09, 안). 지역 rental의 저장 회신은 F-TNT-20에서 별도로 확인한다.

| 분기 | 확정 시 처리 | 다음 업무 |
|---|---|---|
| 중지 | 활성에서 운영 중지로 전환. 신규 선택·구매·동의 제한, 지도에 반납만 가능 표시 | F-TNT-03 재개 가능. 정리·철거 없음 |
| 일반 종료 | 준비 이력이 있으면 종료 유형·실제 종료 시각 저장, 대기 요청 무효화. 신규 발급·이용 차단 | F-TNT-06 담당별 후속 처리와 매일 02시 F-TNT-12 |
| 등록 취소 | 준비 이력이 없으면 종료와 동시에 F-TNT-12로 즉시 정리 완료. 지도 숨김 | 지자체 행을 잠근 상태에서 현재 배포 작업이 결과 대기인지 다시 확인한다. 첫 중단 요청 시각과 요청별 이력, EV-TNT-07 발행 기록을 같은 트랜잭션에 저장한다. 중단 요청만으로 자원을 삭제하지 않는다. 이미 발급한 계정도 종료 처리 |

**예외 흐름**

- **E1**(1): 교체·취소·이미 적용된 예약 → 상태 변경과 후속 통지를 반복하지 않는다.
- **E2**(2): 동시 변경 → 다시 읽고 유효한 변경만 처리한다. 결과 불명 시 복구한다. 예정 시각만으로 확정을 추정하지 않는다.
- **E3**(3): 발행 실패 → 확정 결과를 유지하고 같은 번호로 다시 발행한다. Redis 갱신은 F-TNT-13에서 따로 복구한다. 발행 성공 후 저장 회신이 없으면 F-TNT-20을 따른다. 이미 승인된 대여와 생성된 주문은 취소하지 않는다.
- **E4**(등록 취소): 배포 중단 실패·결과 불명 → 종료·정리 완료 유지. 실제 생성 자원은 인프라가 확인하고 F-TNT-12 보존 검증 뒤 철거한다. EV-TNT-07의 지자체·배포 작업·요청 이벤트 번호로 EV-INF-03의 최초 결과·사유·확인 시각을 보존한다. 이후 배포가 완료돼도 같은 요청의 결과는 바뀌지 않는다. 중단 실패 후 별도 시도만 새 이벤트 번호를 쓰고 배포 결과는 EV-INF-01로 따로 받는다.

[중단 결과](Tenant_API명세서.md#deployment-cancellation)만으로 지역 rental 미배포를 확정하거나 F-TNT-20 저장 회신 추적을 종료하지 않는다.

| EV-INF-03 결과 | 등록 취소 후 확인할 일 |
|---|---|
| `CANCELLED` | 실행 전 차단 또는 실제 중단 확인. 미배포 여부는 별도 증빙으로 확인한다. |
| `ALREADY_COMPLETED` | 미배포 예외를 적용하지 않는다. 배포 완료 기록은 EV-INF-01로만 남긴다. |
| `ALREADY_FAILED` | 배포 실패 전 일부 자원이 생성됐을 수 있어 전체 작업 이력과 자원 생성 기록을 확인한다. |
| `CANCEL_FAILED` 또는 미회신 | 회신 추적과 재배포 차단을 유지한다. 중단 실패와 미회신을 구별한다. |

**유스케이스 흐름도**

```mermaid
flowchart TD


    B1["1. 유효한 예약과 적용 시각 대조"]:::main
    B1 -->|"교체·취소·처리 완료"| E1["E1. 중복 처리 생략"]:::exc
    B1 -->|"적용 대상"| B2["2. 상태·준비 이력 확인과 실제 적용"]:::main
    B2 -->|"동시 변경"| E2["E2. 최신 예약 재확인"]:::exc
    E2 -.-> B1
    B2 -->|"중지"| Stop["2. 중지, 기존 반납 유지"]:::main
    B2 -->|"종료·준비 이력 있음"| Close["2. 종료, 대기 요청 무효"]:::main
    B2 -->|"종료·준비 이력 없음"| Cancel["2. 등록 취소와 즉시 정리 완료"]:::main
    Cancel -.->|"진행 중인 배포"| Halt["중단 요청 후 대상 작업과 요청 번호로 회신 대조"]:::post
    Halt -.->|"중단 실패·결과 불명"| E4["E4. 종료 유지·남은 자원 확인"]:::exc
    Stop --> B3["3. Redis 갱신과 적용 확정 발행을 독립 처리"]:::main
    Close --> B3
    Cancel --> B3
    B3 -->|"발행 실패"| E3["E3. 확정 유지·같은 번호로 재발행"]:::exc
    B3 -.->|"발행 성공"| Ack["3. F-TNT-20 지역 대여 사본 저장 확인"]:::post
    E3 -.->|"재발행 성공"| Ack
    Close -.->|"일반 종료"| Check["3. 매일 F-TNT-12 정리 확인"]:::post
    B3 --> Done(["상태 확정 유지"]):::done
```

**요구사항**: RQ-078

**연동**: F-TNT-12·13·20, EV-TNT-02, [배포 중단 요청과 결과](Tenant_API명세서.md#deployment-cancellation)

**결정**: D-TNT-11·17·25·28·30·45·46·59

**미정**: 적용 확정 발행 목표와 부하 검증, 지역 rental의 확정 지연 확인 시간([5.2 제안](#tnt-open))

---

### F-TNT-20 · 지역 대여 사본 저장 확인

**개요**: 지역 rental의 사본 저장 여부를 확인한다. 실제 종료 반영이나 정리 완료를 뜻하지 않는다.

**행위자**: 시스템, 지역 rental

**시작 계기**: EV-TNT-02 지자체 상태 변경 발행, EV-RNT-13 지자체 상태 저장 회신 수신 또는 미확인 건 점검

**흐름**

1. 지역 rental에 보낸 예정 등록·교체·취소·적용 확정마다 [지자체 번호](#tnt-tenant-number)와 [상태 변경 번호](#tnt-status-change-number)로 저장 여부를 추적한다.
2. 지역 rental은 F-RNT-28 지자체 상태 변경 반영 또는 F-RNT-26 사본 갱신·대조에서 사본을 저장할 때 지자체 번호와 저장한 상태 변경 번호를 담아 EV-RNT-13으로 회신한다. 이미 저장한 번호를 다시 받으면 업무를 반복하지 않고 회신만 다시 보낸다.
3. 두 번호가 일치하는 미확인 건만 확인으로 바꾸고 재전송을 멈춘다. 회신까지 원본을 보존하고 해당 지역의 미확인 건만 같은 번호와 내용으로 다시 보낸다. 연동 시험에서는 1분마다 다시 보내고 경보 뒤에도 회신이 올 때까지 계속한다. 중복 회신이나 추적 대상이 아닌 번호는 다른 건에 반영하지 않는다.

**예외 흐름**

- **E1**(2): 다른 번호·과거 회신 → 해당 번호 외의 확인 상태를 바꾸지 않는다.
- **E2**(3): 유효한 예정은 적용 시각까지, 그 밖의 상태 변경은 최초 발행 후 5분까지 저장 회신이 없으면 EV-COM-01로 ROOT에 원인당 한 번 경보를 요청한다(안). 자동 복구 불가 확정은 즉시 알린다. 발행 자체가 `FAILED`로 끝나면 [공통 규격](../공통_API·DB규격.md) 10장에 따라 운영자가 원인을 고친 뒤 재전송한다. 상태 적용은 미루지 않으며 회신 유실 여부와 지역별 복구를 계속 확인한다.

**요구사항**: (확인 필요)

**연동**: EV-TNT-02 지자체 상태 변경, EV-RNT-13 지자체 상태 저장 회신, EV-COM-01 운영 경보 요청(발행 조건 제안)

**결정**: D-TNT-46

**미정**: 장기 미확인 기준과 ROOT 경보 조건([5.2 제안](#tnt-open))

---

## 4장. 비기능 요구

| ID | 요구 | 기준 | 관련 기능 | 요구 ID |
|---|---|---|---|---|
| NF-TNT-01 | 상태 반영 시간 | 정상 환경에서 평상시와 예상 최대 부하를 구분해 원본 상태·[판정값](#tnt-decision-flags) 저장부터 [Redis](#tnt-redis) 반영까지 [p99](#tnt-p99) 5초 이내(안). 앱 새로고침과 [Kafka](#tnt-kafka) 후속 업무 완료 시간은 별도 | F-TNT-13 | RQ-108 |
| NF-TNT-02 | 상태 일치와 복구 | 제한된 재시도와 1분 주기 전체 갱신(안). 장애 해소 후 갱신 성공 시 누락·불일치 0건, 이전 값으로 역전 0건. 주기는 복구 완료 보장 시간과 구분 | F-TNT-13 | (확인 필요) |
| NF-TNT-03 | 중복·동시 변경 방지 | [지자체 번호](#tnt-tenant-number) 재사용 0건, 정리 미완료 기록 사이 이름·코드 중복 0건, 동시에 대기할 수 있는 [활성화·재개 요청](#tnt-activation-request)은 [지자체](#tnt-tenant)당 최대 1건, 기존 변경 덮어쓰기 0건 | F-TNT-01·03~07·16·19 | (확인 필요) |
| NF-TNT-04 | 감사 | [지자체](#tnt-tenant) 변경 작업의 [감사 기록](#tnt-audit-log) 누락 0건 | 모든 변경 기능 | RQ-105 |
| NF-TNT-05 | 테넌트 격리 | 관할 밖 관리 정보 조회·변경 성공 0건. 예를 들어 001 관리자는 015의 공개 [지도용 목록](#tnt-map-list)을 볼 수 있지만 015의 관리 상세·요청·[작업 이력](#tnt-official-records)은 볼 수 없음 | 모든 기능 | RQ-061, RQ-102 |
| NF-TNT-06 | [지자체](#tnt-tenant) 추가 확장성 | 지역별 설정과 배포로 등록하며 [지자체](#tnt-tenant) 추가를 위한 공통 서비스 코드 변경 0건(안) | F-TNT-01·17 | RQ-081 |
| NF-TNT-07 | 종료 후 업무 보존 | [중앙](#tnt-central) [지자체](#tnt-tenant) 기록 삭제·번호 재사용 0건. 지역 철거로 인한 중앙 [적용 이력](#tnt-applied) 유실 0건. 종료만을 이유로 기존 대여 반납·미납 결제를 차단한 건수 0건. 결제사 장애 등 별도 원인은 제외. 지역 자원은 F-TNT-12 보존 검증 후 철거(안) | F-TNT-06·12·18·19 | (확인 필요) |
| NF-TNT-08 | [점검](#tnt-readiness-check) 응답 | [점검](#tnt-readiness-check) 전체 응답 6초 이내 | S1 | RQ-108 |
| NF-TNT-09 | 중지·종료 적용 확정 발행 시간 | 정상 환경에서 평상시와 예상 최대 부하를 나눠 유효한 예정 시각부터 EV-TNT-02 적용 확정의 [Kafka](#tnt-kafka) 최초 발행 성공 확인까지 [p99](#tnt-p99) 5초 이내(안). 예약 실행 지연을 포함하고 미발행 건도 별도 확인. Redis 갱신·사본 저장·후속 처리 시간은 분리 | F-TNT-19 | (확인 필요) |
| NF-TNT-10 | 발급 안내(안) | 동일 작업 성공을 두 번 받아도 등록 대기·미발급이면 웹 알림 1건, 팝업 0건. 기한 이후 최초 저장 0건. 알림 실패 시 직접 발급 가능 | F-TNT-17 | (확인 필요) |
| NF-TNT-11 | 철거 검증(확인 방식은 안) | 마감 대조 2종(마일리지 적립·대여 통계)·계정 인수와 미확정 이관 결과 직접 조회·미완료 회원 안내 대상 전달·중앙 상세 조회·지역 전달 차단 중 한 항목이라도 미확인이면 철거 0건. 장기 무응답으로 대조에서 제외된 경우도 동일하다. 인수 0건이어도 명단 미수신·버전 불일치·같은 건수의 다른 요청 번호·지역 검증 시각 역전은 통과 0건. 이관 결과 누락·중복·타 지역 혼입 시 전환 0건, 기록 없음의 성공 집계 0건, 철거 뒤 지역 rental 호출 0건. 운영 종료 뒤 기존 서비스 결제 신규 전송·재전송 0건, 결제 조회 무응답을 `NONE`으로 기록한 건 0건. 이전 번호로 유형별 중앙 응답과 실제 처리 확인, 새 번호 영향 0건 | F-TNT-12 | (확인 필요) |
| NF-TNT-12 | 이름 충돌 복구 | 운영 종료·정리 완료 후 철거 전 자기 번호 조회 성공, 다른 지역·철거 후 조회 거절. 동일 충돌 통지 2회에 정보 변경 번호 증가 1회, 상태 변경 0회. 이전 번호의 지연·중복 통지로 경보 0회. 정정 반영 후 재발 시 추가 정정 0회·ROOT 경보 1회 | F-TNT-15 | (확인 필요) |
| NF-TNT-13 | 철거 지역 표시(앱 연동안) | 001 철거 뒤 목록 갱신 실패·과거 응답 도착 시 001 재표시·지역 재요청 0회, 같은 이름의 015와 다른 지역 표시 유지 | F-TNT-10 | RQ-011(확인 필요) |
| NF-TNT-14 | 정책 이관 점검 | 기본 정책·상품 1개만 있어도 전환 초안 미확정이면 통과 0건. 제출 후 정정 시 수락 보류, 최신 확정 뒤 동일 요청 재검증. 비전환·재개 추가 차단 0건 | F-TNT-03·04·09 | (확인 필요) |

---

## 5장. 결정과 미정

### 5.1 결정 목록

상태는 확정(팀 결정), 안(작성자 제안), 확인 필요(다른 서비스 또는 팀 협의)로 구분합니다. 사용하지 않는 결정 번호는 다른 주제에 재사용하지 않습니다.

| ID | 항목 | 결정 | 상태 |
|---|---|---|---|
| D-TNT-01 | [지자체](#tnt-tenant) 구성 | 모든 [지자체](#tnt-tenant)는 [데이터셋](#tnt-dataset)으로 시작하는 [가상 지자체](#tnt-virtual-tenant). [지자체](#tnt-tenant) 유형·서비스 단계는 두지 않음 | 확정 |
| D-TNT-02 | [지자체 번호](#tnt-tenant-number) | 플랫폼이 붙이는 [지자체 번호](#tnt-tenant-number)('001'). [공식 지자체 코드](#tnt-official-code)는 개편 때 바뀔 수 있어 속성으로만 둠 | 확정 |
| D-TNT-03 | 종료 후 등록 | 기존 기록을 보존하고 [정리 완료](#tnt-cleanup) 후 새 번호로 신규 등록함. 과거 계정·정책·[자산](#tnt-assets)은 승계하지 않음 | 확정 |
| D-TNT-04 | 준비 전환 | 해당 번호의 [지자체 MASTER](#tnt-tenant-master) [최초 비밀번호 변경](#tnt-first-password-change) [이벤트](#tnt-events-notifications) 처리 시 준비로 전환 | 확정 |
| D-TNT-05 | 발급 순서 | 지역 서비스 배포 완료 후 [지자체 MASTER](#tnt-tenant-master) 계정을 발급함 | 확정 |
| D-TNT-06 | [임시 비밀번호](#tnt-temp-password) 전달 | [중앙 MASTER](#tnt-central-roles) 화면에 1회 표시, tenant는 저장하지 않음, [공문](#tnt-official-records)에 넣지 않음 | 확정 |
| D-TNT-08 | 요청 [점검](#tnt-readiness-check) 시점 | 접수와 수락을 정하는 필수 [점검](#tnt-readiness-check)은 제출 때와 수락 때 두 번. 최초 활성화의 추가 항목은 D-TNT-42 참조. 미리 [점검](#tnt-readiness-check)과 [대기 요청](#tnt-pending-request) 상세의 [점검](#tnt-readiness-check)은 지금 상황을 보여 주기만 함 | 확정 |
| D-TNT-09 | 공통 [점검](#tnt-readiness-check) 5개 | 운영 정책, 판매 중인 이용권 상품 1~20개, 대여소, 자전거, 사용 중인 [배송기사](#tnt-delivery-driver) 계정 1개 이상. [지자체](#tnt-tenant)별 결제 설정은 없음([중앙](#tnt-central) [PG](#tnt-pg)) | 확정 |
| D-TNT-10 | 요청 처리 입력 | 반려 사유와 수락 [공문](#tnt-official-records)은 선택. 협의는 [온나라](#tnt-onnara)에서 끝난다고 봄 | 확정 |
| D-TNT-11 | [운영 중지](#tnt-tenant-status)·종료 | [선택 목록](#tnt-selection-list)·구매·신규 정책 동의에서 제외. 중지 시 지도에는 반납만 가능으로 표시. 종료 후 표시는 D-TNT-28 적용 | 확정 |
| D-TNT-12 | [정리 완료](#tnt-cleanup) 조건 | rental이 정한 [정리 전 남은 대여](#tnt-remaining-rentals) 0건, 진행 중 [현장 작업](#tnt-field-task) 0건, report 미처리 신고 0건. 남은 대여의 기준은 rental이 정함. 정산 완료는 조건이 아님 | 확정 |
| D-TNT-14 | 상태 판정 | 대여는 지역 rental, 이용권 구매는 billing의 사본으로 판정한다. 지도 참고는 Redis, 관리자 필수 확인은 Feign, 후속 처리는 Kafka를 사용한다(12/18 변경). | 확정 |
| D-TNT-16 | [지자체 관리자](#tnt-tenant-admin) 중에서는 [지자체 MASTER](#tnt-tenant-master)만 하는 작업 | [활성화·재개 요청](#tnt-activation-request), [운영 중지](#tnt-tenant-status), [지자체 GENERAL](#tnt-tenant-general) 생성, [배송기사](#tnt-delivery-driver) 계정 발급·관리, 자동 접수 결과 확인, 자산 등록·회원 이관 예외 확인과 정정 근거 등록. 파일 수집·접수·재시도는 지역 integration이 자동 처리(공통 설계 1.1, D-ITG-23). [운영 중지](#tnt-tenant-status)는 [중앙 MASTER](#tnt-central-roles)도 함(R-TNT-03) | 확정 |
| D-TNT-17 | 종료 후 업무 | F-TNT-06의 담당별 처리와 역할을 적용함. 계정과 세션은 account의 종료 반영 시 중지하며 [정리 완료](#tnt-cleanup)와 분리. 정책·상품 예약 취소는 D-TNT-44 적용 | 확정 |
| D-TNT-18 | 이름과 [공식 지자체 코드](#tnt-official-code) | 정리 미완료 기록과 일부라도 겹치면 거절. [정리 완료](#tnt-cleanup) 기록만 일치하면 과거 기록 대조 후 저장 | 확정 |
| D-TNT-19 | 대여소·자전거 [점검](#tnt-readiness-check) | tenant가 대여소·자전거 항목을 각각 1곳 이상 기준으로 판정. 자전거는 등록 대수 대신 실제 대여 가능 지점 수로 판단(R-TNT-02, F-STN-07, 집계 방식은 D-TNT-26) | 확정 |
| D-TNT-20 | [알림](#tnt-events-notifications) 받는 사람 | 받는 사람을 아는 서비스가 [알림](#tnt-events-notifications)을 요청함([운영 중지](#tnt-tenant-status)·[운영 종료](#tnt-tenant-status) 시민 [알림](#tnt-events-notifications)은 billing·rental) | 확정(Rent D-RNT-56, Billing D-BIL-13) |
| D-TNT-21 | [지자체 MASTER](#tnt-tenant-master) 식별 | [지자체 번호](#tnt-tenant-number)로 발급과 준비 전환을 확인하고 계정 원본은 account가 관리함 | 확정 |
| D-TNT-22 | 관리자 [알림](#tnt-events-notifications) | 제출·수락·반려는 EV-TNT-04, 수락에 따른 활성 전환은 EV-TNT-02로 별도 전달 | 확정 |
| D-TNT-24 | 상태 확인 실패 | 지도 참고값 누락·모순·장애 시 원본 조회. 필수 확인 실패 시 직접 등록·신규 접수·관리자 요청 등은 거절하고 재시도 안내. 기접수 자동 작업만 전송 보류 후 재확인. 반납·임시잠금 해제·미납 결제는 허용 | 확정 |
| D-TNT-25 | [등록 취소](#tnt-cancel-registration) | 준비 이력이 없으면 종료와 동시에 수량 조회 없이 [정리 완료](#tnt-cleanup). 준비 이력이 있으면 매일 02시 세 항목 확인 | 확정 |
| D-TNT-26 | [고정 비콘](#tnt-fixed-beacon) 집계 | station이 [고정 비콘](#tnt-fixed-beacon)이 설치된 운영 대여소 수와 그중 [대여 가능 자전거](#tnt-available-bike)가 있는 대여소 수를 제공. 비콘이 여러 개여도 한 곳으로 집계. 대여 가능 지점을 확인하지 못하고 재고 누락·지연이 있으면 자전거 항목만 확인 불가. 운영 지점 집계 실패 시 두 항목 모두 확인 불가(F-STN-07 E1) | 확정 |
| D-TNT-27 | [현장 작업](#tnt-field-task)과 [지자체 상태](#tnt-tenant-status) | [배송기사](#tnt-delivery-driver)의 [현장 작업](#tnt-field-task)(거치·수거 등)에는 [판정값](#tnt-decision-flags)을 두지 않고 [배송기사](#tnt-delivery-driver) 인증 범위로 허용. 준비 상태에서도 첫 거치 가능 | 확정 |
| D-TNT-28 | [운영 종료](#tnt-tenant-status) 후 지도 | 해당 번호로 활성화된 이력이 있고 [정리 완료](#tnt-cleanup) 전일 때만 반납만 가능으로 표시 | 확정 |
| D-TNT-29 | 지도 영역 | 전국에서는 목록만 제공하고 선택한 지자체 한 곳의 지도 이동·대여소 조회에 사용(F-STN-01) | 확정 |
| D-TNT-30 | 변경 순서 | 등록 시 상태·정보 번호를 각각 1로 시작. R-TNT-08에 따라 최신 변경과 현재 적용을 구분. 기본 정보 수정 시 정보 변경 번호만 증가. 원본 유지 정정은 D-TNT-48 참조 | 확정 |
| D-TNT-31 | [운영 중지](#tnt-tenant-status) [공문](#tnt-official-records) | [중앙 MASTER](#tnt-central-roles)가 [운영 중지](#tnt-tenant-status)할 때 [공문](#tnt-official-records) 필수. [지자체 MASTER](#tnt-tenant-master)가 스스로 중지할 때는 사유만 | 확정 |
| D-TNT-33 | 지역 배포 | 등록 직후 EV-TNT-06으로 배포를 요청하고 7개 지역 서비스의 정상 실행·DB 연결과 Gateway 두 인스턴스의 경로 전달을 인프라에서 확인한 뒤 EV-INF-01로 받음(12/22 변경) | 확정 |
| D-TNT-34 | 번호 부족 | 잔여 100개 최초 도달 시 EV-COM-01로 [ROOT](#tnt-root)에게 한 번 알리고 소진 시 추가 등록 거절 | 안 |
| D-TNT-35 | 보존과 철거 | 업무 [정리 완료](#tnt-cleanup) 후 필요한 이력의 조회를 검증한 뒤 해당 번호의 지역 서비스·전용 [스키마](#tnt-schema)만 철거 | 마감 대조·경로 검증 순서 확정, 증빙 조회 규격 제안 |
| D-TNT-36 | 직접 발급 | [중앙 MASTER](#tnt-central-roles)가 [등록 대기](#tnt-tenant-status)·배포 완료 상태에서 직접 발급. 결과가 불확실하면 같은 번호로 재요청 | 확정 |
| D-TNT-37 | [Redis](#tnt-redis) 갱신 | 변경 직후 갱신, 제한된 재시도, 1분 주기 전체 갱신. 정상 반영 목표 [p99](#tnt-p99) 5초 | 안 |
| D-TNT-38 | 최신 상태 확인 | 현재 상태와 판정값 7개, 유효한 예정, 현재 적용 번호와 최신 변경 번호 제공. 정책·상품 저장과 계정 변경 직전 확인, 직접 중지 제외. 유효한 종료 예정 시각부터 자산 등록 제한. 직접 등록은 bike·station, 일괄은 integration만 작업별 1회 | 확정 |
| D-TNT-39 | 기본 정보 대조 | 하루 한 번 허용 범위 전체의 번호·이름·[정보 변경 번호](#tnt-info-change-number)를 제공 | 확정 |
| D-TNT-40 | 배포 결과 | [Kafka](#tnt-kafka)로 받은 현재 작업 결과만 반영하고 발급 조건이 맞을 때 EV-TNT-05로 한 번만 [알림](#tnt-events-notifications) 요청 | 발급 안내 내부 확정 · 결과 수신은 EV-INF-01로 확정(12/22 변경) |
| D-TNT-41 | tenant 가용성 | 복제본 2개 이상을 서로 다른 워커에 배치하고 한 대 중단 시 F-TNT-14 응답을 검증 | 확인 필요 |
| D-TNT-42 | 최초 활성화의 전환 준비 | 제출·수락 직전에 tenant가 지역 integration의 F-ITG-08을 각각 직접 조회한다. ‘대상 없음’이면 공통 5개, 전환 지역은 [이관 준비 완료](#tnt-migration-ready)(계정 등록, 종료 요청 결과 수신, 권리 자료 검증과 보관)까지 6개 필수. 이관 준비가 끝나야 최초 활성 전환을 수락한다(D-ITG-49). 시점별 요구 수준은 D-TNT-54. 무응답·대상 불명은 미통과. 재개는 조회 생략 (12/21 변경) | 확정(공통 설계 10.1) |
| D-TNT-43 | 가입 동의 대상 | F-TNT-10에서 policy에 활성 전체 번호·이름과 전체 건수 제공. 정상 0건과 불완전 응답 구분 | 확정(공통 설계 10.1) |
| D-TNT-44 | 정책 예약 종료 | 실제 종료 시각과 같거나 늦게 시행하도록 정한 예약의 취소·오표시 정정. EV-TNT-02와 F-TNT-14로 실제 운영 종료 시각과 현재 적용 번호 제공 | 확정 |
| D-TNT-45 | 적용 시점 | 중지·종료는 예약, 활성화·재개는 수락 직전 재점검 후 즉시 적용 | 공통 8장. 직접 예약 포함 최소 30초는 제안 |
| D-TNT-46 | 변경 전달 | 예정 등록·교체·취소와 적용 확정을 구분한다. EV-RNT-13 저장 회신과 세 서비스의 실제 종료 반영 확인은 별개다(12/18 변경). | 확정 |
| D-TNT-47 | 누락 복구 | 중앙의 실제 적용 이력으로 statistics·field-ops·mileage의 누락 구간을 복구한다. 지역 철거 후에도 기존 번호로 조회하며 보존 기간은 상세 설계에서 정한다(12/18 변경). | 확정 |
| D-TNT-48 | 지역 이름 사본 대조·정정 | station은 철거 전까지 자기 번호만 대조한다. 최초 이름 충돌은 tenant가 더 높은 정보 변경 번호로 자동 정정하고 정정 반영 후 재발하면 자동 발행을 중단해 ROOT에 알린다 | 확정 |
| D-TNT-49 | 철거 전 증빙 | 계정 인수와 안내 명단은 integration·account 양쪽에서 대조한다. 경로 전환 전 tenant는 integration이 넘긴 미확정 요청 번호로 billing·mileage·지역 rental·payment에서 마지막 저장 결과를 직접 조회해 증빙으로 남긴다. 운영 종료 뒤 기존 서비스 결제는 신규 전송·재전송 없이 API-PAY-16으로만 확인한다. 두 Gateway 검증 후 인프라 담당자가 최종 확인한다 (12/30 변경) | 직접 조회·인수 구분 확정(공통 설계 10.1·10.4, 결제 이관은 12/30 협의) · 계정 조회와 명단 전달 규격, 미확정 목록 전달 형식·조회당 100건 상한·보존 방식 제안 |
| D-TNT-50 | 철거 지역 표시 | 앱은 철거 번호만 즉시 지우고 지도용 목록을 자동 갱신한다. 갱신 실패나 지연 응답으로 철거 번호를 다시 표시하지 않는다 | 앱 연동안 |
| D-TNT-51 | 철거 전 마감 대조 증빙 조회 | 정리 완료 뒤 tenant가 이전 지자체 번호로 mileage(F-MIL-12 적립 대조)와 statistics(F-STT-04 일 1회 실제 기록 대조 · 보정)에 마일리지 적립과 대여 통계 두 건의 완료 여부를 직접 묻는다. 두 건의 최신 증빙에서 마감일이 각각 실제 정리 완료일(KST)과 일치하고 그날까지 대조를 마쳤을 때만 통과한다. 누락·마감 표시만 수신·무응답 제외·마감일 불일치·조회 실패 시 철거를 보류하고 다음 날 다시 묻는다(Rent D-RNT-144, Statistics D-STT-18, Mileage D-MIL-44) (12/31 변경) | 확정 |
| D-TNT-52 | 심사·발급 안내 | EV-TNT-04·05는 최초 요청부터 24시간 미만에만 저장한다. EV-TNT-05는 현재 배포 최초 성공 후 보류 건 재검사를 마치고 등록 대기·미발급이면 작업별 한 번 중앙 MASTER 웹 알림함으로만 요청한다. 배포 처리와 발행 대기 기록은 같은 트랜잭션이다. 알림 전달 실패로 발급을 막지 않는다 | 내부 확정 · 공통 설계 표기 제안 |
| D-TNT-53 | 기존 서비스 정책 이관 | 공통 5개·전환 최초 6개 유지. 전환 지역 최초 활성화에서 최신 이관 확정 근거를 운영 정책 항목에 포함하고 제출·수락 때 각각 기록한다 | 내부 확정 · 지역 원본 전달 보장은 협의 |
| D-TNT-54 | 이관 준비의 시점별 요구 수준과 서비스 개시 | 전환 지역의 6번째 항목을 제출 직전에는 계정 사전 등록 완료(API-ITG-08 `READY`, 또는 `CHECKING`·`ROSTER_ONLY`)까지, 수락 직전에는 이관 준비 완료(`READY`)로 본다. 준비 미완료면 수락하지 않고 integration이 준 남은 단계를 보여 준다. 서비스 개시 시각은 중앙 MASTER가 수락한 시각이고 목표는 거래 마감 다음 날 04:00(안)이다. 그때 준비 완료가 아니면 요청을 대기로 둔 채 개시를 미루고 같은 요청에서 다시 수락한다. 개시는 사람의 수락으로만 적용하고 정한 시각의 자동 개시(활성화 예정), 새 상태, 새 주기 작업은 두지 않는다. 시각 수치(22:00, 04:00)와 integration의 사유 값 이름(`ROSTER_ONLY`·`REGISTERING`)은 안으로 둔다 (12/22 변경) | 확정 |
| D-TNT-55 | 서비스 개시 시각 제공 | F-TNT-14 지자체 최신 상태 확인의 응답에 최초 활성 전환의 실제 적용 시각을 더한다. 적용 이력에서 처음으로 활성이 된 적용의 시각이고 재개로 바뀌지 않는다. EV-TNT-02 활성 적용 확정을 놓친 account와 지역 integration이 하루 한 번 대조에서 채운다(D-ACC-67, D-ITG-51) (12/21) | 확정 |
| D-TNT-56 | 운영 종료 때의 미전송 권리 자료 | 운영 종료가 개시 뒤 3년보다 먼저 오면, 종료 적용 확정 때 지역 integration이 첫 로그인 대기로 권리 자료(이용권·마일리지·완료 대여 이력)를 보내지 않은 회원의 보관 자료를 ‘미전송 종료’로 닫고 파기한다. 이 건들은 철거 전 미확정 인계와 저장 결과 직접 조회(API-BIL-25, API-MIL-14, API-RNT-45)의 대상이 아니고 F-TNT-12 정리 확인의 정리 완료와 철거를 막지 않는다. tenant는 integration이 준 건수만 철거 전 이관 결과 증빙에 기록한다. 이 회원들은 운영 종료 안내 명단의 ‘미전송’에 포함된다 (12/22) | 확정 · 건수 전달 항목은 제안 |
| D-TNT-57 | 개시를 미뤘을 때의 안내 | 전환 지역의 서비스 개시를 미뤄도 tenant는 알림을 만들지 않는다. 시민과 기존 기관에 대한 안내는 기존 기관의 공고에 맡긴다. 새 이벤트와 알림 요청을 두지 않는다 (12/22) | 확정 |
| D-TNT-58 | 배포 실패와 장애 해소의 순서 | 지자체·현재 배포 작업별로 두 통지를 따로 기록한다. 둘 다 확인한 등록 대기 작업만 중단·등록 취소·운영 종료·철거 여부를 다시 확인하고 차단 사유가 없으면 새 번호로 한 번 재배포한다. 결과만 유실되면 기존 번호를 유지한다 | 확정 |
| D-TNT-59 | 배포 실행과 중단 | 실행 직전 현재 작업을 대조하고, 등록 취소 시 각 중단 요청의 최초 회신을 유지한다. 새 시도만 새 요청 번호를 쓴다(12/29). | 확정 |
| D-TNT-60 | 철거 실행 승인 | 동일 종료 건의 작업 한 건에 증빙별 승인 이력을 남긴다. 무효화 뒤에는 새 증빙과 명시적 재승인이 필요하다. 다섯 유형별 근거와 독립 관측을 대조하고 삭제 직전 검증 상태와 승인을 순서대로 확인한다. 미회신 시 결과만 요청한다(12/31 변경). | 확정 |

<a id="tnt-open" name="tnt-open"></a>
### 5.2 미정

아래 표에는 협의할 주제마다 tenant가 추천하는 방안을 하나씩 적었습니다. 협의가 필요한 내용은 모두 제안 단계입니다. 담당자가 마지막 열의 내용을 확인하면 합의한 기준을 0.6과 해당 기능에 반영하고 이 표에서 정리합니다. 공통 설계 변경은 4인 합의 후 반영합니다.

#### 상태 변경과 서비스별 후속 처리(팀 협의 제안)

| 협의 대상과 기능 | 추천 방안(안) | 추천 이유 | 확인할 내용 |
|---|---|---|---|
| 인프라·운영 · F-TNT-19 운영 중지·종료 예정 적용, D-TNT-59 | 현재 배포가 대기 중이고 마지막 중단 요청에 중단 실패(`CANCEL_FAILED`) 회신이 온 경우에만 승인된 운영 절차로 새 시도를 시작한다 | 미회신 중에 새 번호를 발급하면 같은 배포에 여러 중단 요청이 겹친다. 같은 요청의 재전송에는 기존 이벤트 번호를 쓴다 | 새 시도를 시작할 담당자와 승인·실행 절차는 미정이다 |
| 인프라·운영 · F-TNT-19 운영 중지·종료 예정 적용, EV-TNT-07 | 미회신 요청의 `outbox_event` 원본은 해당 요청의 EV-INF-03을 기록하거나 운영 담당자가 확인을 마쳐 추적을 종료할 때까지 보존한다 | 공통 정리로 발송 원본이 먼저 삭제되면 요청 이력만으로는 같은 이벤트 번호로 다시 보낼 수 없다 | 원본 보존 여부와 종료 조건, 장기 미회신의 확인 책임자와 처리 기한은 미정이다 |
| integration·공통 설계 · S1, D-TNT-53 | 준비 단계의 정책 원본 정정 시 최신 차수가 policy에 접수될 때까지 지역의 전환 준비 완료를 보류하는 안 | 정정본 미전송을 이전 확정으로 통과시키지 않기 위해 | 공통 설계 10.1의 결과·사유만 반환하는 계약을 유지한다. 전달 중 동시 점검까지 차단하려면 두 응답의 원본 차수 비교가 필요한지 별도 협의한다. 합의 전 API-ITG-08에 신규 필드를 요구하지 않는다 |
| 공통 설계·운영 · F-TNT-05·06·19 | 직접 예약·교체도 최소 30초. 같은 종류의 권한과 등록 주체를 확인한 뒤 교체·취소하며 다른 종류는 취소 후 새로 등록 | 서로 다른 예정의 동시 실행 방지 | 중앙 조치는 지역에서 교체·취소하지 않는 안, 기존 공문 요건의 교체·취소 적용, 실제 전달·반영 시간. Redis p99 5초는 Kafka 보장이 아님 |
| 인프라·rental · F-TNT-19 예정 적용, F-TNT-14 최신 상태 확인 | NF-TNT-09 발행 목표 p99 5초와 F-RNT-28의 확정 지연 확인 5분을 구분해 검증 | 발행 지연과 수신 지연 구분 | 평상시·예상 최대 부하의 표본 수, 건별 지연·미발행, 확정·교체·취소 미수신 시 최초 조회 시점 |
| rental·notification·인프라 · F-TNT-20 | 예정은 적용 시각, 그 외 변경은 최초 발행 후 5분 미회신 시 원인별 한 번, 자동 복구 불가 확정은 즉시 경보 | 상태 적용과 지역 복구 유지 | [인프라팀 협의 제안] 기본 채널 장애 시 ROOT 긴급 경보만 보조 채널로 전환하고 중복 방지 |
| billing·프론트 · F-BIL-02·18 | 구매 전 예정 시각과 사용 제한 가능성 표시 | 기존 결제 유효시간·환불 기준 유지 | 구매 전 문구와 노출 위치 |
| statistics·field-ops·mileage·인프라 · F-TNT-18 실제 상태 변경 이력 제공 | 등록부터 최초 활성화 복원, 중간·마지막 변경 누락 복구와 철거 후 이전 번호 조회를 검증 | 복구에 필요한 기간 산정 | F-STT-03·04, F-FOP-11, F-MIL-05·12의 복구 범위를 근거로 상세 설계에서 보존 기간 결정 |


#### 배포·운영·알림

| 협의 대상과 기능 | 추천 방안(안) | 추천 이유 | 확인할 내용 |
|---|---|---|---|
| 인프라 · F-TNT-12·17 | 세 조회는 3초 제한, 동일 요청 내 자동 재시도 0회 | 이전 응답 재사용 방지 | 실연동 후 Rental 갱신 대기 등 별도 재조회 간격·횟수와 서버 간 시계 오차, 철거 소요 시간 측정 후 결과 재요청 대기 시간 확정 |
| 인프라 · F-TNT-17·19 | 호출자와 이벤트 번호는 공통 규격 3.2·공통 설계 10장에 반영 | 실제 접근과 계약 구분 | 전용 토큰·해시 배포와 Kafka 권한 적용, 중단 결과별 실패 사유 처리와 실연동 검증 |
| 환우 님(station·integration), 한일 님(tenant·policy), 인프라팀 · F-TNT-13 Redis 지자체 상태 갱신·복구 | 원본 대조에 성공한 상태 사본은 180초 후 만료(안) | 전체 갱신 주기 1분(안)의 세 배로, 일시 실패를 견디면서 오래된 값의 사용 시간을 제한 | 만료 뒤 원본 조회가 성공할 때와 실패할 때의 화면을 확인하고 갱신 주기와 만료 시간을 정한다. 늦은 재시도로 과거 값이 복원되지 않는지도 확인한다. |
| 인프라 · F-TNT-17 | 지역 서비스 7개 모두 해당 [지자체](#tnt-tenant)에서 정상 실행되고 필요한 [DB](#tnt-db)와 요청 경로가 연결되면 완료로 본다. | 다른 지역 연결이나 초기 설정 불가를 발급 전에 발견한다. | 초기 데이터가 없는 상태에서 서비스별로 확인할 항목 |
| 인프라 · F-TNT-14 | tenant 복제본을 2개 이상 서로 다른 워커에 배치한다. | 워커 한 대가 멈춰도 필수 상태 확인을 계속할 수 있다. | 워커 한 대 중단 시 F-TNT-14 응답 성공과 남은 처리 용량 |
| 인프라·수신 서비스 · NF-TNT-01·02 | 평상시와 예상 최대 부하를 나눠 [Redis](#tnt-redis) 갱신 [p99](#tnt-p99) 5초 목표와 1분 전체 갱신 주기를 검증한다. [Kafka](#tnt-kafka) 후속 업무는 각 수신 팀이 별도로 측정한다. | 상태 반영 지연과 계정·세션 중지 등 후속 처리 지연을 구별한다. | 측정 기간·표본 수·부하와 업무별 완료 시점 및 목표 |
| 공통 설계·notification·인프라 · F-TNT-01·17 | EV-TNT-05는 최초 요청 후 24시간, 같은 지자체·배포 작업별 한 번. 잔여 100개 최초 도달은 EV-COM-01 | 업무 안내와 운영 경보 구분 | 공통 설계의 제안 표기 갱신과 경보 채널 |
| 인프라·[gateway](#tnt-gateway)·account·bike·rental · R-TNT-04 | 899 발급 경보가 오면 번호를 해석하는 서비스와 QR의 영향 범위를 조사하고 전환 시험 일정을 잡는다. 검증 전에는 3자리와 재사용 금지를 유지한다. | 기존 자전거·대여 번호로 올바른 지역을 찾을 수 있는지 먼저 검증한다. | 999 소진 전 전환 검증 일정과 담당자 |

#### 계정·업무 승인·기본 정보

| 협의 대상과 기능 | 추천 방안(안) | 추천 이유 | 확인할 내용 |
|---|---|---|---|
| account·인프라 · F-TNT-11·16·17 | account는 발급 완료 직전에 종료 여부를 다시 검사한다. tenant는 배포 확인 전에 받은 [최초 비밀번호 변경](#tnt-first-password-change) [이벤트](#tnt-events-notifications)를 보류했다가 완료 확인 후 다시 검사한다. | 처리 순서가 뒤바뀌어도 종료된 권한이 열리거나 정상 준비 전환이 누락되지 않는다. | 발급 완료 직전 종료 여부 재검사와 보류 [이벤트](#tnt-events-notifications) 복구 책임 |
| policy·notification · 종료에 따른 공지 정정 | 취소·정정이 필요한 공지만 대상으로 처리 완료를 회신하고 미확인 건만 다시 요청 | 이전 시행 이력과 확정 거래 보존 | 공지 완료 회신 방법과 재요청 기준 |
| policy·statistics·billing · F-TNT-15 | 중앙은 과거 내역에 필요한 종료 지역을 포함한다 | 이전 기록 보존 | 중앙 서비스별 종료 지역 포함 범위 |

#### 활성화 점검·통합 지도

| 협의 대상과 기능 | 추천 방안(안) | 추천 이유 | 확인할 내용 |
|---|---|---|---|
| integration · S1, F-TNT-03·04 | [integration과 맞출 것] 요구 수준은 확정이다(D-TNT-54). 남은 단계의 사유 값 이름 `ROSTER_ONLY`·`REGISTERING`(안)을 integration과 맞춘다. | 제출 때는 종료 확정본이 없을 수 있고, 개시는 계정 등록과 권리 자료 보관이 끝난 뒤여야 한다(D-ITG-49). | API-ITG-08이 계정 사전 등록 결과를 모두 받기 전에는 `ROSTER_ONLY`가 아니라 `REGISTERING`을 답하는지(사유 순서), `ROSTER_ONLY`·`REGISTERING` 값 확정. 종료 확정본 검증 중·추가 등록 결과 대기 때의 제출은 지금 받지 않는다 |
| 기획 운영 · F-TNT-04 | 거래 마감은 종료일 22:00(안), 서비스 개시 목표는 다음 날 04:00(안)으로 둔다. | 활성화는 즉시 적용만 있고(D-TNT-45) 새 주기 작업을 만들지 않기 위해 | 두 시각 수치만 남았다. 사람 수락 유지와 자동 개시를 만들지 않는 것(D-TNT-54), 미뤘을 때의 안내를 기존 기관 공고에 맡기는 것(D-TNT-57)은 확정 |
| account·integration · F-TNT-14 | [연동 시험] 누락된 개시 시각만 하루 한 번 복구하는 기준은 확정(D-TNT-55). | 3년 보관 기한의 기준 시각을 원본과 맞추기 위해 | Account F-ACC-23, Integration F-ITG-15에서 첫 활성 누락 후 재개해도 최초 시각이 유지되는지 검증 |
| 공통 설계 담당 · S1 | 미리 [점검](#tnt-readiness-check)과 대기 상세의 참고용 조회도 공통 설계 10.1에 별도로 명시한다. | 제출·수락 직전의 필수 조회와 화면 안내를 구분한다. | 참고용 조회의 명시 여부만 협의. 제출·수락 직전의 직접 조회는 확정(D-TNT-42) |
| gateway·station·프론트 · F-TNT-10·12 | 철거 확정 시 해당 번호만 즉시 제거한 뒤 지도용 목록 자동 갱신. 갱신 실패 시 나머지 표시 유지 | 일시 장애와 철거 구분, 재등록 지역 보호 | 앱의 표시 제거·재노출 방지와 안내 문구. 지역 재시도 금지·이용 내역 중앙 조회는 확정(D-GWY-14) |

#### 운영 종료·보존·철거

| 협의 대상과 기능 | 추천 방안(안) | 추천 이유 | 확인할 내용 |
|---|---|---|---|
| 인프라 · F-TNT-12 | 철거 실패 확정 후 실제 삭제 범위와 기존 작업 이력을 대조한다. | 중복 삭제와 지연된 결과의 오반영 방지 | 삭제 전 실패·일부 삭제·상태 불명에 따른 복구 방법과 승인 근거를 [#384](https://github.com/MoDuTa/backend/issues/384)에서 인프라와 협의하고 [#262](https://github.com/MoDuTa/backend/issues/262)에서 확정 |
| [인프라와 맞출 것] F-TNT-12 정리 확인 | 등록 취소와 전체 작업·자원 이력으로 미배포를 입증한다. 일부 자원 생성 시 미배포 예외를 적용하지 않는다. | 미배포와 불완전 배포 구분 | [#375](https://github.com/MoDuTa/backend/issues/375)의 실행 전 취소·대기 예외, 미배포 증빙 전달·모순 통지 방식과 부분 배포 잔여 자원의 철거 승인 근거. 확인 전 보류 |
| [인프라와 맞출 것] F-TNT-12 정리 확인 | 독립 관측 대조와 같은 작업의 명시적 재승인을 Tenant의 별도 실행으로 분리한다(안). | 외부 호출 권한을 늘리지 않고 이전 승인의 자동 재사용 방지 | 관측 자료 전달 경로와 작업 실행 권한. 합의 전 운영 비활성 |
| [rental·인프라와 맞출 것] F-TNT-12 정리 확인 | 전환 뒤 인계·계정·이관 재대조와 보존 재확인의 인정 조건을 정할 때까지 기존 보류를 유지한다. | [Rental 의견](https://github.com/MoDuTa/backend/issues/835#issuecomment-8301873629)은 보존 근거가 그대로이고 조회만 일시 실패하면 같은 차수로 진행하고, 대여 원본이 바뀌거나 동일성을 확인할 수 없으면 원복 뒤 새 차수로 검증·전환하는 것이다. | [#835](https://github.com/MoDuTa/backend/issues/835)에서 변경 범위별 재대조 기준과 보존 재확인 뒤 인프라 최종 확인·독립 관측을 새로 받는 순서(안)를 협의한다. |
| integration·account·rental·mileage·statistics·인프라 · F-TNT-12 | 미배포와 각 업무의 대상 부재를 모두 입증한 경우에만 계정 인수·안내 명단, 미확정 이관 결과, 마감 대조에 대체 증빙을 허용한다(안). | 미수신을 0건이나 마감 대조 완료로 오인하지 않도록 함 | 미배포 예외 적용 전에 업무별 입증 자료와 대체 범위를 협의한다. 합의 전에는 철거를 보류한다. |
| 인프라 · F-TNT-12 | 첫 Gateway 검증 전 Rental 정상 확인과 유형 판정을 마치고 비교할 기존 증빙만 없으면 `historyAccessChanged=false`, `affectedEvidenceId=null`로 응답한다(안). | 유형 미판정 시 변경 여부가 null인 경우와 구분 | [API-TNT-35](Tenant_API명세서.md#api-tnt-35)의 응답과 검증 시작 조건은 인프라 합의 전까지 미정 |
| 인프라·Gateway · F-TNT-12 | 검증 원본은 인프라가 관리하며 tenant는 EV-INF-04·05를 대조 | 두 Pod와 실제 처리 증빙 보존 | 별도 관측 권한·결과 수집 절차·원본 저장 주체·접근 범위·보존 기간 |
| integration·account·billing·mileage·지역 rental·payment · F-TNT-12 | 지역 증빙 조회와 계정 안내 명단은 분리한다. integration이 업무별 미확정 요청 번호와 목록 버전·건수를 제공하고 tenant가 종류별 100건씩 직접 조회하는 안 | 전환 전 누락·중복과 원 요청 재실행 방지 | 지역 조회 규격, API-ACC-77·78 분할, 미확정 목록 전달 형식과 조회 상한, ‘미전송 종료’ 건수의 전달 항목(D-TNT-56), 증빙 보존 기한·접근 권한 |
| [integration과 맞출 것] F-TNT-12 정리 확인 | 운영 종료 전 한 번도 전송하지 않은 기존 서비스 결제는 미확정 목록에서 빼고 건수만 남기는 안 | 보낸 요청 번호가 없는 건과 전송 후 응답만 잃은 건을 구분한다 | ‘미전송 종료’에 결제를 포함할지와 건수 집계 기준(D-TNT-56, Integration D-ITG-55) |
| 인프라 · F-TNT-12 | 정리 확인과 마감 대조 증빙 재조회 시각 분리 | 실제 완료 확인 후 전환 | 증빙 재조회 기본 시각, 구현 후 설정 키·서비스별 소요 시간 확인 |

#### 공식 지자체 코드와 요구사항 근거

요구사항 담당자가 아래 항목별로 **기준 문서의 버전·조항과 적용 범위**를 확인해 기능 목록과 카드에 함께 반영하는 방안을 제안합니다. 근거를 찾지 못한 값은 ‘확인 필요’로 유지합니다.

| 대상 | 확인할 내용 |
|---|---|
| F-TNT-01·07 | 10자리(안) [공식 지자체 코드](#tnt-official-code)의 표준 명칭, 대조할 원본과 행정구역 개편 시 확인 방법 |
| RQ-011 | F-TNT-10의 [지도용 목록](#tnt-map-list)과 지역 station의 대여소 조회 중 적용 범위 |
| RQ-102 | [Redis](#tnt-redis) 갱신·복구로 변경한 F-TNT-13에 계속 적용되는지 여부 |
| F-TNT-07·12·14·15·16·17·18·20, NF-TNT-02·03·07 | 항목별 요구 ID 또는 요구사항 보강 필요 여부 |

---

<a id="tnt-glossary" name="tnt-glossary"></a>

## 부록 A. 용어집

| 용어 | 뜻 |
|---|---|
| <a id="tnt-tenant" name="tnt-tenant"></a>지자체 | 공공자전거 서비스를 운영하는 시·군 단위 주체. 멀티테넌트 구조의 테넌트 |
| <a id="tnt-virtual-tenant" name="tnt-virtual-tenant"></a>가상 지자체 | 시연을 위해 만든 도시. [데이터셋](#tnt-dataset)으로 대여소·자전거를 등록해 운영을 시작함 |
| <a id="tnt-dataset" name="tnt-dataset"></a>데이터셋 | [지자체](#tnt-tenant) 운영에 필요한 대여소·자전거 데이터 파일. 지역 integration이 자동 수집·접수·검증·반영 |
| <a id="tnt-available-bike" name="tnt-available-bike"></a>대여 가능 자전거 | 대여소에 거치돼 시민이 바로 빌릴 수 있는 자전거(rental 이용 상태 대기 + bike 운영 상태 운영 + rental에 공개키 사본 보유). 공개키 사본이 없으면 제외(D-RNT-136). 대여소별 수는 rental이 정하고 station이 사본으로 가짐(R-TNT-02) |
| <a id="tnt-central" name="tnt-central"></a>중앙 | 행정안전부. 역할([중앙 MASTER](#tnt-central-roles)·[중앙 GENERAL](#tnt-central-roles))로만 구분 |
| <a id="tnt-central-roles" name="tnt-central-roles"></a>중앙 MASTER · 중앙 GENERAL | 행정안전부 관리자. MASTER는 [지자체](#tnt-tenant)를 바꾸고, GENERAL은 조회만 함 |
| <a id="tnt-central-admin" name="tnt-central-admin"></a>중앙 관리자 | [중앙 MASTER](#tnt-central-roles)와 [중앙 GENERAL](#tnt-central-roles) |
| <a id="tnt-tenant-master" name="tnt-tenant-master"></a>지자체 MASTER | [지자체](#tnt-tenant)당 1명인 [지자체](#tnt-tenant) 대표 관리자 계정. [지자체 GENERAL](#tnt-tenant-general)을 만들 수 있음 |
| <a id="tnt-tenant-general" name="tnt-tenant-general"></a>지자체 GENERAL | [지자체 MASTER](#tnt-tenant-master)가 만든 [지자체 관리자](#tnt-tenant-admin) 계정 |
| <a id="tnt-tenant-admin" name="tnt-tenant-admin"></a>지자체 관리자 | [지자체 MASTER](#tnt-tenant-master)와 [지자체 GENERAL](#tnt-tenant-general) |
| <a id="tnt-delivery-driver" name="tnt-delivery-driver"></a>배송기사 | [지자체](#tnt-tenant)에 속해 재배치·회수를 하는 작업자 계정 |
| <a id="tnt-root" name="tnt-root"></a>ROOT | 플랫폼 유지·보수와 인프라를 맡는 우리 팀. [지자체](#tnt-tenant) 운영에는 개입하지 않음 |
| <a id="tnt-home-tenant" name="tnt-home-tenant"></a>소속 지자체 | 로그인한 관리자가 관할하는 [지자체](#tnt-tenant) |
| <a id="tnt-gateway" name="tnt-gateway"></a>Gateway | 앱과 관리자 웹의 요청을 받아 로그인과 역할을 확인하고 해당 서비스로 전달하는 공통 진입점 |
| <a id="tnt-tenant-number" name="tnt-tenant-number"></a>지자체 번호 | [공통 설계 4장](../공통_설계문서.md#4-공통-용어) 참조. tenant가 F-TNT-01에서 001~999 범위로 발급한다. 같은 기관을 다시 등록할 때도 새 번호를 쓴다. |
| <a id="tnt-fixed-beacon" name="tnt-fixed-beacon"></a>고정 비콘 | 대여소에 설치해 반납 위치를 확인하는 장치. station에 현재 설치 기록이 있는 운영 대여소만 준비 [점검](#tnt-readiness-check)에 포함 |
| <a id="tnt-final-snapshot" name="tnt-final-snapshot"></a>종료 확정본 | 기존 기관 앱에서 거래 마감(종료일 22:00(안)) 뒤 마지막 반납·사용·환불·소멸까지 반영한 마감 자료. 전환 지역은 최초 활성화 전에 지역 integration이 검증하고 권리 자료를 보관한다. [지자체](#tnt-tenant)의 [운영 종료](#tnt-tenant-status)와 구분 |
| <a id="tnt-migration-ready" name="tnt-migration-ready"></a>이관 준비 완료 | 전환 지역에서 계정 등록(사전 등록과 추가 등록), 빠진 회원의 종료 요청 결과 수신, [종료 확정본](#tnt-final-snapshot)의 검증과 권리 자료 보관, 최신 정책 초안 접수 확인이 모두 끝난 상태. 지역 integration이 F-ITG-08에서 판정해 ‘준비 완료’로 답한다. 회원 개별 보류, 회원별 권리 저장, 첫 로그인은 포함하지 않는다(D-ITG-49) |
| <a id="tnt-service-start" name="tnt-service-start"></a>서비스 개시 시각 | 그 [지자체](#tnt-tenant)가 처음으로 활성이 된 적용의 실제 적용 시각. 재개로 바뀌지 않는다. account와 지역 integration이 이관 회원의 첫 로그인 허용과 3년 보관 기한에 쓴다 |
| <a id="tnt-map-bounds" name="tnt-map-bounds"></a>지도 영역 | 대여소 범위를 덮는 남서·북동 좌표의 사각형. 앱이 선택한 한 지역으로 지도를 이동할 때 사용 |
| <a id="tnt-official-code" name="tnt-official-code"></a>공식 지자체 코드 | 행정기관을 대조하는 명칭·원천·자릿수를 확인할 코드(10자리 제안). 플랫폼 번호와 별개이며 개편 시 바뀔 수 있음. 표준은 확인 필요 |
| <a id="tnt-bike-id" name="tnt-bike-id"></a>자전거 식별번호 | [공통 설계 4장](../공통_설계문서.md#4-공통-용어) 참조. 번호 소진에 대비해 QR과 기존 자전거의 지역 식별 방식을 함께 점검한다(R-TNT-04). |
| <a id="tnt-tenant-status" name="tnt-tenant-status"></a>지자체 상태 | 등록 대기, 준비, 활성, 운영 중지, 운영 종료(0.3) |
| <a id="tnt-status-reason" name="tnt-status-reason"></a>상태 사유 | [운영 중지](#tnt-tenant-status)·[운영 종료](#tnt-tenant-status)의 사유와 그 작업을 한 역할 |
| <a id="tnt-cancel-registration" name="tnt-cancel-registration"></a>등록 취소 | 준비 이력 없이 [운영 종료](#tnt-tenant-status)한 경우의 종료 유형. F-TNT-19에서 즉시 [정리 완료](#tnt-cleanup) |
| <a id="tnt-deployment" name="tnt-deployment"></a>배포 상태 | 현재 지역 서비스 [배포 작업](#tnt-deployment-job)의 결과 대기·실패·완료를 구분하는 값(안) |
| <a id="tnt-deployment-job" name="tnt-deployment-job"></a>배포 작업 | 해당 [지자체 번호](#tnt-tenant-number)로 요청한 배포 한 건. 실패 결과와 해소 통지를 대조하는 기준. 재배포는 새 번호를 사용 |
| <a id="tnt-map-list" name="tnt-map-list"></a>지도용 목록 | 반납 전용 지역도 포함하는 전국 목록. 앱은 선택한 한 지역의 대여소만 조회한다(F-TNT-10) |
| <a id="tnt-baseline-version" name="tnt-baseline-version"></a>기준 버전 | 관리자 웹이 상세를 열 때 받은 변경 기준. 저장할 때 최신 버전과 비교해 다른 변경을 덮어쓰지 않도록 함 |
| <a id="tnt-temp-password" name="tnt-temp-password"></a>임시 비밀번호 | account가 발급하는 첫 로그인용 비밀번호. [중앙 MASTER](#tnt-central-roles) 화면에 1회만 표시 |
| <a id="tnt-login-id" name="tnt-login-id"></a>고정 로그인 ID | account가 [지자체 MASTER](#tnt-tenant-master)에게 발급하는 로그인 ID. 기존 계정 확인 시 같은 ID를 안내 |
| <a id="tnt-first-password-change" name="tnt-first-password-change"></a>최초 비밀번호 변경 | [지자체 MASTER](#tnt-tenant-master)가 [임시 비밀번호](#tnt-temp-password)를 처음 바꾼 것. [등록 대기](#tnt-tenant-status) → 준비의 기준 |
| <a id="tnt-issuance-status" name="tnt-issuance-status"></a>발급 상태 | tenant가 확인한 [지자체 MASTER](#tnt-tenant-master) 발급 결과. 미발급 / 발급 결과 미확인 / 발급됨 |
| <a id="tnt-activation-request" name="tnt-activation-request"></a>활성화·재개 요청 | [지자체 MASTER](#tnt-tenant-master)가 활성화(준비 → 활성)나 재개([운영 중지](#tnt-tenant-status) → 활성)를 [중앙 MASTER](#tnt-central-roles)에게 요청하는 것 |
| <a id="tnt-pending-request" name="tnt-pending-request"></a>대기 요청 | 아직 처리되지 않은 [활성화·재개 요청](#tnt-activation-request). 동시에 대기할 수 있는 요청은 [지자체](#tnt-tenant)당 최대 1건(요청이 없으면 0건). [지자체 상태](#tnt-tenant-status)의 '[등록 대기](#tnt-tenant-status)'와 다름 |
| <a id="tnt-readiness-check" name="tnt-readiness-check"></a>점검 | 활성화·재개 전에 서비스를 열 준비가 됐는지 다른 곳에 묻는 확인(R-TNT-02, S1) |
| <a id="tnt-request-checks" name="tnt-request-checks"></a>제출 때 점검 · 수락 때 점검 | 요청을 제출할 때와 [중앙 MASTER](#tnt-central-roles)가 수락할 때 각각 하는 [점검](#tnt-readiness-check) |
| <a id="tnt-decision-flags" name="tnt-decision-flags"></a>판정값 | tenant가 계산하는 7개 예·아니오 값. 지도 노출에는 활성화 이력과 [정리 완료](#tnt-cleanup) 여부도 반영 |
| <a id="tnt-final-decision" name="tnt-final-decision"></a>최종 판정 | 대여 승인과 구매 주문 생성 직전에 각각 지역 rental과 billing이 자체 사본의 현재 상태와 유효한 예정으로 허용 여부를 확인하는 것 |
| <a id="tnt-info-copy" name="tnt-info-copy"></a>기본 정보 사본 | 이름을 사용하는 서비스가 [지자체 번호](#tnt-tenant-number)별로 보유한 이름과 [정보 변경 번호](#tnt-info-change-number). F-TNT-15로 대조 |
| <a id="tnt-selection-list" name="tnt-selection-list"></a>선택 목록 | 시민 앱에서 [지자체](#tnt-tenant)를 고르는 목록(F-TNT-10) |
| <a id="tnt-cleanup" name="tnt-cleanup"></a>정리 확인 · 정리 완료 | 남은 업무를 확인하는 절차와 등록 취소 또는 세 서비스의 종료 반영과 잔여 업무 0건을 확인해 기록한 결과. 새 번호 등록이 가능해지며 철거와는 구분 |
| <a id="tnt-remaining-rentals" name="tnt-remaining-rentals"></a>정리 전 남은 대여 | [정리 완료](#tnt-cleanup) 전에 rental이 끝내야 하는 대여 요청·대여. 기준과 그 수를 줄이는 처리는 rental이 정함(Rent F-RNT-29). tenant는 현재 적용 번호·종료 반영 여부와 잔여 수량을 함께 확인(F-TNT-12) |
| <a id="tnt-assets" name="tnt-assets"></a>자산 | [지자체](#tnt-tenant)의 대여소·자전거·[고정 비콘](#tnt-fixed-beacon) |
| <a id="tnt-report-handling" name="tnt-report-handling"></a>신고 처리 | 시민이 report에 낸 잠금 해제 실패·반납 확인 실패 신고를 관리자가 report에서 확인하고, rental이 신고 번호로 대여를 바로잡는 처리(반납 보정 포함, Rent F-RNT-07) |
| <a id="tnt-pending-result" name="tnt-pending-result"></a>결과 확인 중 | 해제 대기인 대여 요청이 일정 시간 안에 잠금 해제 결과를 받지 못했을 때 붙는 표시(rental). 상태가 아니라 표시이고, 관리자가 확인해 끝낼 수 있음(결과 확인 중 처리) |
| <a id="tnt-theft-transition" name="tnt-theft-transition"></a>도난 전환 | 이용 시간이 끝나고 기준 시간이 지나도 반납되지 않은 대여를 도난으로 끝내는 rental 처리. 반납 확인 실패 신고 기간(도난 전환 뒤 7일) 안에는 신고로 바로잡을 수 있음 |
| <a id="tnt-field-task" name="tnt-field-task"></a>현장 작업 | [배송기사](#tnt-delivery-driver)가 하는 재배치·회수 작업(field-ops) |
| <a id="tnt-ops-notification" name="tnt-ops-notification"></a>운영 경보 | notification이 이상 징후 등을 [ROOT](#tnt-root)에게 전달하는 [알림](#tnt-events-notifications)(EV-COM-01) |
| <a id="tnt-plan" name="tnt-plan"></a>운영 변경 예정 | 적용 시각이 정해졌지만 아직 확정되지 않은 중지·종료 예약 |
| <a id="tnt-status-change-number" name="tnt-status-change-number"></a>상태 변경 번호 | 예약과 실제 적용을 포함해 지자체별로 매긴 변경 순서. 가장 큰 값이 최신 변경 번호 |
| <a id="tnt-applied" name="tnt-applied"></a>적용 이력 | 상태가 실제 바뀐 시각과 번호의 기록. 마지막이 현재 적용 번호, 그 바로 앞이 직전 적용 번호 |
| <a id="tnt-info-change-number" name="tnt-info-change-number"></a>정보 변경 번호 | [지자체](#tnt-tenant)마다 이름·[공식 지자체 코드](#tnt-official-code)·[지도 영역](#tnt-map-bounds)을 바꿀 때 1씩 오르는 번호. 원본 유지 정정본도 한 번 증가(D-TNT-48). EV-TNT-03에 담겨 받는 쪽이 더 큰 번호만 반영함 |
| <a id="tnt-confirmation-text" name="tnt-confirmation-text"></a>확인 문구 | [운영 종료](#tnt-tenant-status)처럼 되돌리기 어려운 작업 전에 다시 입력받는 [지자체 번호](#tnt-tenant-number) |
| <a id="tnt-onnara" name="tnt-onnara"></a>온나라 | 행정기관 전자문서 시스템. [지자체](#tnt-tenant)와의 [공문](#tnt-official-records) 협의는 여기서 끝나고 tenant에는 문서번호와 접수일만 남김 |
| <a id="tnt-pg" name="tnt-pg"></a>PG | 결제 대행사. 플랫폼 전체가 [중앙](#tnt-central)의 PG 하나로 결제를 받음 |
| <a id="tnt-audit-log" name="tnt-audit-log"></a>감사 기록 | 누가 언제 무엇을 바꿨는지 남기는 기록. tenant는 자기 [DB](#tnt-db)의 [작업 이력](#tnt-official-records)이 이 역할을 함 |
| <a id="tnt-official-records" name="tnt-official-records"></a>공문 · 작업 이력 | 작업의 근거 공문(작업 이력에 딸림) · [지자체](#tnt-tenant)에 대한 작업과 이전·새 값의 기록. '공문을 붙인다'는 공문의 문서번호와 접수일을 그 작업 이력에 남긴다는 뜻 |
| <a id="tnt-events-notifications" name="tnt-events-notifications"></a>이벤트 · 알림 | [공통 설계 4장](../공통_설계문서.md#4-공통-용어) 참조. 운영 종료는 EV-TNT-02로 전달한다. 대여 중인 시민에게 보낼 알림은 지역 rental이 요청한다. |
| <a id="tnt-use-case-conditions" name="tnt-use-case-conditions"></a>사전 조건 · 사후 조건 | 기능을 시작할 수 있는 상태 · 기능이 끝난 뒤의 상태 |
| <a id="tnt-p99" name="tnt-p99"></a>p99 | 처리 시간을 짧은 순으로 정렬한 99번째 백분위수. p99 5초 이내는 측정 건의 99% 이상을 5초 안에 처리하는 목표 |

## 부록 B. 설계 메모(다른 문서로 옮길 것)

### B.1 처리 규칙(→ 상세 설계)
- [지자체](#tnt-tenant) 행은 [조건부 갱신](#tnt-conditional-update)(현재 상태가 기대값이고 버전이 [기준 버전](#tnt-baseline-version)과 같을 때만)으로 바꾸고 버전을 1 올립니다. 0건이면 '다른 변경이 먼저 반영됨'
- [기준 버전](#tnt-baseline-version): 관리자 요청은 화면에서 조회한 [지자체](#tnt-tenant) 버전, 시스템 처리는 같은 처리에서 읽은 버전
- 같은 트랜잭션에 [작업 이력](#tnt-official-records), [공문](#tnt-official-records), 요청 갱신, [아웃박스](#tnt-event-delivery) [이벤트](#tnt-events-notifications)를 기록합니다
- [지자체 번호](#tnt-tenant-number) 발급기: 마지막 번호를 담은 한 행을 등록 트랜잭션에서 잠그고 1 올림
- [지자체 MASTER](#tnt-tenant-master) 생성은 [지자체 번호](#tnt-tenant-number)를 기준으로 중복 생성을 막고 기존 계정이면 [고정 로그인 ID](#tnt-login-id)만 반환하도록 account와 [멱등 키](#tnt-idempotency-key) 적용 방식을 협의합니다.
- [대기 요청](#tnt-pending-request) 1건: ([지자체 번호](#tnt-tenant-number), 요청 상태 = 대기)에 고유 조건

### B.2 이벤트 전달(→ 상세 설계)
- EV-TNT-02는 [지자체 번호](#tnt-tenant-number)와 [상태 변경 번호](#tnt-status-change-number), EV-TNT-03은 [지자체 번호](#tnt-tenant-number)와 [정보 변경 번호](#tnt-info-change-number)로 순서와 중복을 구분합니다. 배포 결과는 [지자체 번호](#tnt-tenant-number)와 [배포 작업](#tnt-deployment-job)으로 따로 확인합니다.
- Gateway의 410(GWY_TENANT_REMOVED)만 철거로 처리합니다. 400(번호 누락·형식 오류), 404(미등록), 일시 장애와 무응답은 철거 근거가 아닙니다(D-GWY-14).
- [Redis](#tnt-redis) 갱신 재시도와 [이벤트](#tnt-events-notifications) 발행 재시도를 분리합니다. 상태 갱신의 횟수·간격, [아웃박스](#tnt-event-delivery) 재처리와 [DLQ](#tnt-event-delivery) 기준은 상세 설계에서 정합니다.

### B.3 데이터 격리·저장(→ 상세 설계·ERD)
- 중앙 tenant의 [지자체](#tnt-tenant) 기록과 지역 서비스의 전용 [스키마](#tnt-schema)를 구분합니다. 다른 서비스의 [DB](#tnt-db)는 직접 읽지 않습니다. 공용 [RDS](#tnt-rds)와 중앙·타 지역 데이터는 지역 철거 대상에서 제외하는 안을 협의합니다.
- 중앙 tenant의 적용 이력은 기존 지자체 번호로 유지합니다. Statistics·FieldOps·Mileage의 복구 범위와 지역 철거 후 조회 요건을 확인해 상세 설계에서 구체적인 보존 기간을 정합니다.

### B.4 기능과 API 대응(→ API 명세서)

| 기능 | API(안) |
|---|---|
| F-TNT-01 | [지자체](#tnt-tenant) 등록과 중복 기록 대조 |
| F-TNT-03 | [점검](#tnt-readiness-check) 실행, 요청 제출, 요청 취소 |
| F-TNT-04 | 요청 수락, 요청 반려 |
| F-TNT-05 | [운영 중지](#tnt-tenant-status) 예정 등록·교체·취소 |
| F-TNT-06 | [운영 종료](#tnt-tenant-status) 예정 등록·교체·취소 |
| F-TNT-07 | [지자체](#tnt-tenant) 정보 수정 |
| F-TNT-08 | [지자체](#tnt-tenant) 목록, [지자체](#tnt-tenant) 상세 |
| F-TNT-09 | 요청 목록, 요청 상세 |
| F-TNT-10 | 선택용·[지도용 목록](#tnt-map-list), policy용 활성 전체 조회 |
| F-TNT-11 | [최초 비밀번호 변경](#tnt-first-password-change) [이벤트](#tnt-events-notifications) 수신 |
| F-TNT-12 | [등록 취소](#tnt-cancel-registration) 시 조회 생략, 정기 작업에서 지역별 남은 업무 조회, 정리 완료 뒤 statistics·mileage의 마감 대조 완료 조회와 이용권·마일리지·과거 대여·기존 서비스 결제의 미확정 이관 결과 조회, Gateway 증빙·철거 승인 대조와 결과 재요청 |
| F-TNT-13 | 상태 변경과 정기 작업에서 [Redis](#tnt-redis) 갱신 |
| F-TNT-14 | [지자체](#tnt-tenant) 최신 상태 확인 |
| F-TNT-15 | 기본 정보 대조용 목록 조회 |
| F-TNT-16 | [지자체 MASTER](#tnt-tenant-master) 발급·재요청 |
| F-TNT-17 | 인프라 배포 결과 수신(EV-INF-01), 장애 해소 통지 수신(EV-INF-02, D-TNT-58), 재배포 요청(EV-TNT-06) |
| F-TNT-18 | 실제 상태 변경 이력 제공 |
| F-TNT-19 | 예약 시각 도래 시 내부 처리, 등록 취소 시 배포 중단 요청과 결과 대조 |
| F-TNT-20 | 지역 대여 사본 저장 확인(EV-RNT-13) |

<a id="tnt-implementation" name="tnt-implementation"></a>

### B.5 구현 용어

| 용어 | 뜻 |
|---|---|
| <a id="tnt-conditional-update" name="tnt-conditional-update"></a>조건부 갱신 | 현재 상태와 버전이 기대값일 때만 바꾸는 [DB](#tnt-db) 갱신 |
| <a id="tnt-idempotency-key" name="tnt-idempotency-key"></a>멱등 키 | 같은 요청을 여러 번 보내도 한 번만 처리되게 하는 키 |
| <a id="tnt-event-delivery" name="tnt-event-delivery"></a>아웃박스 · DLQ | [이벤트](#tnt-events-notifications)를 데이터와 같은 트랜잭션에 기록했다가 발행하는 방식 · 처리에 계속 실패한 [이벤트](#tnt-events-notifications)를 모으는 곳 |
| <a id="tnt-redis" name="tnt-redis"></a>Redis | [지자체 상태](#tnt-tenant-status)와 [판정값](#tnt-decision-flags)을 참고하기 위한 공용 저장소. tenant만 해당 값을 갱신 |
| <a id="tnt-feign" name="tnt-feign"></a>Feign | [공통 설계 4장](../공통_설계문서.md#4-공통-용어) 참조. F-TNT-14의 관리자 필수 확인과 서비스별 사본 복구에 사용한다. |
| <a id="tnt-kafka" name="tnt-kafka"></a>Kafka | 상태 변경 이후 별도로 처리할 업무를 [이벤트](#tnt-events-notifications)로 전달하는 방식 |
| <a id="tnt-db" name="tnt-db"></a>DB | 서비스가 원본 데이터를 저장하고 조회하는 데이터베이스 |
| <a id="tnt-rds" name="tnt-rds"></a>RDS | [중앙](#tnt-central)과 지역 서비스가 이용하는 공용 데이터베이스 인프라 |
| <a id="tnt-schema" name="tnt-schema"></a>스키마 | [DB](#tnt-db) 안에서 서비스별 데이터를 구분하는 단위. 지역 전용 스키마의 철거는 보존 검증 후 협의 |
