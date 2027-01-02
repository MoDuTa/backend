# Account 회원 이관 연동

[F-ACC-29 이관 회원 일괄 등록](Account_기능명세서.md#f-acc-29--이관-회원-일괄-등록)과 [API-ACC-61·62](Account_API명세서.md#api-acc-61)의 실행 조건이다. 전화번호·이름·생년월일은 Account 전용 자료에서만 읽는다. 원천과 고객센터의 파일 전달 방식은 연동 협의 전의 구현안이다.

<a id="acc-intake"></a>

## 신규 접수와 배포 복구

[디렉터리 설계 4.4](../백엔드_디렉터리_설계.md)에 따라 새 상태를 읽을 수 있는 판을 먼저 배포한다. `moduta.account.migration.intake-enabled`의 기본값은 `false`다.

1. **접수 전** · 이전 배포가 있으면 접수를 끈 상태로 스키마와 코드를 먼저 배포한다. 두 Pod에서 기존 결과 재확인, 가입 연결, PASS 확인, 만료 처리와 지역별 발행 설정을 검증한다. 이 판을 정상 복귀 대상으로 확보한다.
2. **접수 시작** · 다음 `main` 배포에서 설정을 `true`로 바꾼다. 이전 판이 없는 첫 배포는 검증 후 바로 켤 수 있다. 두 Pod의 설정과 아래 지역별 검증을 모두 확인한 뒤 Integration이 전송을 시작한다.
3. **장애 시** · Integration의 신규 전송을 멈추고 두 Pod에서 접수를 끈다. 스키마와 기존 요청, 보호 키, 발행 목록과 증빙 처리 설정을 유지한다. 접수한 건이 있으면 `WAITING`과 `HELD / PASS_REQUIRED`를 처리할 수 있는 정상 판으로만 복귀한다. 호환되는 판이 없으면 수정 판을 배포한다. 기동 확인만으로 전송을 재개하지 않는다.
4. **재개 전** · 기존 요청 번호·내용과 새 묶음 키로 API-ACC-62를 재확인한다. 가입 또는 고객센터 증빙으로 처리한 결과와 미발행 통지를 대조하고, 만료된 미연결 건이 종료됐는지 확인한다. 원본을 파기한 건에 새 번호를 발급하거나 과거 통지를 새로 만들지 않는다.

접수 중지 중에도 가입과 고객센터 증빙 처리는 계속한다. 가입 확정 중 아웃박스 기록에 실패하면 계정 활성화와 이관 변경도 함께 취소된다. 지역 토픽 설정이나 저장 장애를 복구한 뒤 같은 가입 신청을 다시 제출한다. 이미 기록한 이벤트의 Kafka 전달 지연은 발송기가 재시도한다.

## 지자체 추가

1. 해당 지역의 준비 확인이 `tenant_followup`에 반영됐는지 확인한다. 종료한 지역은 받지 않는다. 최초 개시 시각부터 원천 회원별로 1년 또는 3년을 계산한다.
2. 실제 이관 대상 지자체마다 `moduta.outbox.topics`에 `withdrawal-confirmed-region-{tenantId}`와 `first-login-completed-region-{tenantId}`를 추가한다. `{tenantId}`는 실제 세 자리 지자체 번호로 바꾸고 Account 두 Pod를 차례로 다시 띄운다.
3. 운영 회원의 사전 검사·등록 전에 지자체별로 [지역 통지 시험](Account_API명세서.md#acc-region-topics)을 마친다.
   - 두 토픽이 생성됐는지 확인하고, 배포 대상 Account 두 Pod 각각에서 두 토픽이 발행 목록에 반영됐는지와 쓰기 권한이 있는지 확인한다.
   - 각 Pod에서 운영 자료와 격리한 가상 통지를 실제로 발행해 성공을 확인한다. 탈퇴 확정은 `withdrawal-confirmed-region-{tenantId}`로, 첫 로그인 완료·종전 등록 건 보류 변경·가입 대기 건 불일치 보류는 `first-login-completed-region-{tenantId}`로 보낸다. 자기 지역의 구독·재전송과 타 지역·기존 공용 토픽 접근 차단도 확인한다.
   - 시험 통지를 격리할 수 없으면 발행하지 않는다. 한 항목이라도 실패하거나 확인하지 못하면 운영 이관을 보류한다. [API-ACC-61 이관 회원 사전 검사](Account_API명세서.md#api-acc-61)는 요청을 받은 Pod의 발행 목록에 해당 지역의 두 토픽 중 하나라도 빠지면 503 `ACC_MIGRATION_SOURCE_UNAVAILABLE`로 답한다. 다른 Pod의 설정과 브로커 권한은 별도로 확인한다.
4. 원천 시스템·기존 회원번호·발급 차수로 원천을 구분하고 기관 명단 전체를 사전 검사한다. 가입자와의 대조는 검사를 마친 회원을 API-ACC-62로 등록할 때 수행한다. 지역을 추가하는 것만으로 원천 자료를 읽지 않는다.
5. `WAITING`은 회원 번호 없이 정상 접수된 결과다. 기간을 수신한 뒤 기한 내에 가입 완료와 본인 일치를 확인해야 연결한다. `LINKED`는 연결된 정상 회원이 있다. `HELD`는 회원별 사유를 확인한다. 권리 전송은 지역 서비스 개시와 연결 확인이 모두 끝난 뒤 시작한다.

<a id="acc-retention"></a>

## Integration 전달용 · 회원별 보관 기간

[API-ACC-96 이관 회원 보관 기간 일괄 반영의 전체 필드·HTTP 요청과 응답 예시](Account_API명세서.md#api-acc-96)

1. 종료 확정본을 검증한 뒤 개시 전에 `POST /internal/account/migrations/member-retentions`로 1~100명씩 보낸다. 마감 명단에서 미리 접수한 회원, 추가 등록 회원, 가입 대기와 PASS 보류도 포함한다. API-ACC-62의 입력과 기존 요청 번호는 그대로 둔다.
2. 보관 연수는 마일리지, 실제 종료일이 없는 미사용 이용권, 과거 결제 중 하나라도 있으면 3이고 모두 없으면 1이다. 사용 개시 후 30일처럼 일수만 정해진 미사용권은 포함한다. 실제 종료일이 정해진 미사용권만 있으면 1이다.

| 구분 | 전달할 값과 확인할 결과 |
|---|---|
| 헤더 | `X-Internal-Service: integration`, 지역 `X-Internal-Token`, `X-Tenant-ID`, `X-Request-ID`, `Content-Type: application/json`. `Idempotency-Key` 없음 |
| 묶음 | 등록 때의 `legacyOrgId`·`migrationRef`, 기간을 산정한 확정본의 `sourceVersion`·`finalId`, 직전 판의 `previousId`. 최초 종료 확정본은 마감 명단을, 이후에는 직전 검증 완료 확정본을 가리킨다 |
| `members[]` | 기존 `accountRequestId`, `sourceSystemId`, `legacyMemberId`, 등록 때 보낸 경우만 `issueSeq`, 숫자 `retentionYears` |
| [최초 판 근거](Account_API명세서.md#acc-retention-evidence)(안) | 일반 요청은 두 근거를 생략한다. `emptyRosterEvidence`와 `members[].correctionHistory`를 한 묶음에 함께 보내면 묶음 전체를 HTTP 400 `ACC_INVALID_REQUEST`로 거절한다 |
| 빈 마감 명단 | 처음부터 검사 대상이 0명이라 사전 검사를 요청하지 않았고 첫 종료 확정본에서 새로 등록한 경우에만 묶음에 `emptyRosterEvidence`를 보낸다. 전원 종료·검사 실패·기록 누락은 해당하지 않는다 |
| 마감 명단 정정 | 회원별 `correctionHistory`에 등록 판부터 직전 마감 정정판까지 순서대로 보낸다. 원본은 보존하고 검사 전에 교체한 중간 판만 전송 이력에서 제외하는 방안은 [협의 중](https://github.com/MoDuTa/backend/issues/571#issuecomment-8273419375)이다 |
| `data.members[]` | 요청 번호·원천 참조와 `sourceVersion`·`finalId`·`previousId`·`retentionYears`가 일치하고 `result`가 `APPLIED` 또는 `UNCHANGED`면 수신 확인 완료 |
| 무응답·회원별 응답 누락 | 해당 요청을 같은 내용으로 재확인한다. 직전 성공과 같은 판·값이면 `UNCHANGED`다 |
| 검사 미완료 | 어느 판이든 `HELD / VERSION_NOT_READY`이면 해당 회원의 검사 기록을 확인한다. 검사가 끝나지 않았으면 완료 후 같은 판으로 재시도한다 |
| 최초 판 근거 보완 | 첫 종료 확정본에서 `HELD / VERSION_NOT_READY`이면 빈 명단 또는 정정 이력의 증빙을, `HELD / PREVIOUS_MISMATCH`이면 등록 판과 이력의 직전 번호 연결을 확인한다. 근거를 보완한 뒤 같은 요청 번호·판·연수로 재시도한다 |
| 선행 확정본 누락 | 이후 정정본에서 `HELD / PREVIOUS_MISMATCH`이면 검증 이력과 수신 확인 내역을 대조한다. 늦게 온 과거 판은 버리고 누락된 확정본부터 순서대로 다시 보낸다. 첫 확정본 D가 빠진 채 E가 먼저 도착했다면 D부터 보낸다 |
| 그 밖의 결과 | `HELD / SOURCE_UNAVAILABLE`은 대조 근거나 키를 확인한 뒤 같은 판으로 재시도한다. `REJECTED`는 `reason`을 확인한다. 수신 확인만으로 권리 자료를 전송하지 않는다 |

**정정 예시** · 마감 명단 `M1`에 등록한 건은 `migrationRef=M1`을 유지한다. 최초 종료 확정본은 `finalId=M2`·`previousId=M1`, 다음 정정은 `finalId=M3`·`previousId=M2`다. `M2`에서 추가 등록한 건은 `migrationRef=M2`다. 기간이 바뀌지 않은 대기·보류 건도 판마다 전달한다.

**가입 대기 재대조** · [API-ACC-62 이관 회원 등록](Account_API명세서.md#api-acc-62)의 `data.members[].firstAcceptedAt`은 최초 가입 대기 접수 시각이다. 최초 `WAITING` 접수 후 24시간이 지난 미연결 대기 건은 기존 일일 점검에서 재확인한다. 회원별 요청 번호와 내용은 유지하고 새 묶음 키를 쓴다. 여전히 `WAITING`이거나 가입 확정 때 원천 확인 장애로 `HELD / SOURCE_UNAVAILABLE`이 된 건만 다음 대조에서도 확인한다. 시각이 null이면 수신 시각으로 추정하지 않는다. 만료 여부는 실제 개시 시각과 회원별 기간으로 먼저 판단한다.

**1년 만료** · 일일 점검에서 미연결 건을 [API-ACC-93 이관 회원 종료 요청](Account_API명세서.md#api-acc-93)으로 보낸다. 등록 때와 같은 요청 번호와 원천 참조에 `closeReason`을 `RETENTION_EXPIRED`로 지정한다. account가 먼저 닫았어도 최초 `closeType`·`closedAt`을 돌려준다. 대조한 건의 `CLOSED` 확인 후에만 임시 자료를 파기한다. 무응답·보류·거절은 파기하지 않고 재확인한다.

**3년 만료** · account 자체 종료와 [API-ACC-62 이관 회원 등록](Account_API명세서.md#api-acc-62) 재확인을 유지한다. 같은 회원별 입력과 새 묶음 키로 확인한다. 만료 종료 결과는 `CLOSED / MIGRATION_CLOSED`다. 기한 전에 연결된 건은 통지가 늦어도 파기하지 않는다.


## 가입 대기 뒤 불일치 통지

가입 대기 중이던 두 지역 중 한 곳만 일치하면 일치 지역에는 EV-ACC-12로 회원 번호를 보내고 불일치 지역에는 [EV-ACC-14 가입 대기 건 불일치 보류](Account_API명세서.md#ev-acc-14)로 계정 요청 번호·사유·보류 시각만 보낸다. Integration은 같은 토픽에서 `eventType`으로 구분하고, 불일치 지역의 건에는 회원 번호를 채우지 않는다. 기존 등록 회원의 EV-ACC-13 처리와 구분한다.

통지 누락 시 지역에 저장한 계정 요청 번호와 최초 등록 내용, 새 묶음 키로 API-ACC-62를 재확인한다. 미연결 보류 건은 API-ACC-94 목록에 없다. `firstRequestId`가 있는 보류를 미등록 정정 대상으로 처리하지 않는다.

**[정정 요청](Account_API명세서.md#acc-correction-cases)** · 응답 유실은 같은 키·본문으로 재시도한다. 참조 교환·오타는 원천별 직전 오류와 미등록, 같은 검사 판과 원본 불변을 입증해야 새 키·새 요청 번호·`previousRequestId`로 정정한다. 과거 오류 이력이 없으면 자동 정정하지 않는다. 원본 변경은 기관 전체 새 판 검사부터 진행한다. 늦게 도착한 오류 응답을 정정 결과에 덮어쓰지 않는다. 최초 전송·보류 응답 대조는 [Integration #775](https://github.com/MoDuTa/backend/issues/775)에서 확인할 사항이다.

## 자료와 키

- `moduta.account.migration.bucket`은 전용 버킷 이름, `moduta.account.migration.root`는 버킷을 읽기 전용으로 마운트한 경로다. HTTP 요청은 S3 참조만 전달한다. Account가 직접 네트워크로 객체를 내려받지 않는다. 경로와 원천 식별 규칙은 [Integration 원본 게시·조회 기준](../integration/Integration_API명세서.md#itg-s3-input)을 따른다.
- `manifest.json`의 `legacyOrgId`, `sourceVersion`, `sourceSystemIds`는 사전 검사 요청과 같아야 한다. `members[]`는 `sourceSystemId`, `legacyMemberId`, `issueSeq`(생략 가능), `memberDataRef`, `sha256`(회원 파일 전체 바이트의 소문자 16진수)을 담는다. 같은 묶음의 `records/{UUID}.json`은 같은 원천 식별 세 항목과 `phone`, 선택 항목 `name`·`birthDate`를 담는다. 전화번호 외 두 항목이 모두 비어 있으면 PASS 확인 대상으로 분리한다.
- 기존 암호화·전화번호·이름·생년월일 키 외에 `moduta.account.protection.migration.keys.1`을 별도 32바이트 키의 Base64로 Vault에서 주입한다. 사전 검사 요청과 원천 회원·회원 파일 대조에 쓰므로 재기동·재배포 시 임의로 바꾸지 않는다. 검색 키 교체 시 [ERD의 교체 순서](Account_ERD.md#acc-storage-format)에 따라 열린 대기 건의 대조값도 함께 전환한다.
- `citizen_profile.birth_date_cipher`와 두 생년월일 대조 열은 V202612280957에서 추가됐다. V202612281432는 원천과 검사·요청 자료를 확장한다. 종전 계정을 일괄 변환하거나 생년월일을 추정하지 않는다.
- V202612281550은 `migration_check.request_hash`를 추가한다. Account가 사전 검사 요청을 대조할 때만 쓴다. 종전 검사의 요청 대조값이나 회원별 `migration_match.member_ref_hash`가 비어 있으면 접수를 연 뒤 목록과 회원 원본이 남아 있을 때 같은 판을 다시 검사한다. 기존 입력과 결과가 모두 일치해야 누락된 값을 채운다. 파기된 자료의 대조값은 추정하지 않는다.
- V202612291345는 `migration_check.migration_id`와 원천별 보관 연수·확정본 정보를 추가한다. 기존 회원의 연수는 비워 둔다. 종전 확정본에서 `VERSION_NOT_READY`가 나오면 같은 기관·버전의 [API-ACC-61 사전 검사](Account_API명세서.md#acc-precheck-replay)를 원래 이관 번호와 동일한 요청으로 재확인한다. 요청 대조값이 일치하면 검사 번호를 유지한 채 이관 번호를 채운다. 일부 회원의 대조값이 파기된 판도 요청 대조값이 일치하면 이관 번호만 채우고 409 `ACC_MIGRATION_REPLAY_PURGED`로 답한다. 기존 검사 결과를 유지하고 파기된 회원을 제외한다. 이후 [API-ACC-96](Account_API명세서.md#api-acc-96)으로 누락 판부터 차례로 전달한다. 기관의 최장 기한으로 회원별 연수를 추정하지 않는다.

## Account 전용 S3 회원 원본 파기

- 자료 준비 작업은 S3 목록을 조회하지 않고 게시 기록으로 완료 목록을 다시 알린다. 중앙 Account만 회원 원문을 읽는다. Integration은 참조와 처리 결과만 보관한다.
- [API-ACC-61·62의 회원별 파기 기준](Account_API명세서.md#acc-source-disposal)에 따라 검사·등록 결과를 대조한다. 같은 원문으로 재판정할 필요가 없으면 즉시 파기하며 별도 완료 통지를 기다리지 않는다. 재판정이 남으면 해당 회원의 객체와 필요한 대조 근거만 승인 기한 안에서 유지한다.
- 연동 시험에서는 `WAITING`과 `HELD / PASS_REQUIRED` 접수 후 가상 회원 객체를 지운 상태에서 각각 가입과 고객센터 확인을 마치고, 최초 참조로 결과를 재확인한다. 응답만 유실된 건은 저장 결과로 복구되고, 자료 접근 장애로 접수하지 못한 건은 원문 복구 후에만 판정되는지 확인한다.

**회원 대조값 파기 후 재확인(연동안)** · S3 파일만 지운 경우와 구분한다. 회원 종료로 대조 행을 일부라도 지운 검사 판은 목록이 남아 있어도 [API-ACC-61](Account_API명세서.md#acc-precheck-replay) 재확인에 409 `ACC_MIGRATION_REPLAY_PURGED`를 돌려준다. Integration은 같은 판을 자동 재시도하거나 빈 보류 명단으로 덮어쓰지 않는다. 기존 확정 결과는 유지한다. 미확정이면 후속 등록과 원본 파기를 보류하고 운영 확인을 요청한다. 다른 회원의 기존 요청 결과는 API-ACC-62로 재확인한다.

### 파기 후 재확인 시험

두 지역에 같은 회원 두 명을 서로 반대 순서로 접수하고 파일을 파기한다. 번호 키 교체와 원천 확인 장애 후 두 지역이 동시에 재확인해도 현재 전화번호 대조 키 순서로 회원을 잠그고, 응답은 각 요청의 입력 순서로 돌려주는지 확인한다.

| 시험 | 확인할 결과 |
|---|---|
| [API-ACC-61 사전 검사](Account_API명세서.md#acc-precheck-replay) 완료 뒤 회원 파일과 `manifest.json`을 차례로 지우고 같은 요청을 보낸다. | 두 번 모두 같은 검사 번호와 보류 회원·사유를 받는다. 목록 참조를 바꾸거나 같은 판의 목록에서 회원을 바꾸면 거절된다. |
| 같은 판의 두 회원 중 한 명을 종료한 뒤 목록이 남은 경우와 삭제된 경우에 같은 사전 검사를 재요청한다. | 두 경우 모두 409 `ACC_MIGRATION_REPLAY_PURGED`다. 다른 회원의 기존 등록과 원래 판의 확정 결과를 유지한다. |
| 가입 뒤 한 시간 후에 보관 기간을 받아 대기 건이 처음 연결된다. | 실제 연결 시각이 만료 전인 경우에만 연결한다. API-ACC-62와 EV-ACC-12가 같은 연결 시각을 반환한다. |
| 사전 검사와 등록 사이에 보관 기한이 지난 회원의 등록 결과를 확인한다. 회원 파일을 지우고 새 묶음 키로 [API-ACC-62 회원 등록](Account_API명세서.md#api-acc-62)을 재확인한다. | 최초 응답과 재확인 모두 `CLOSED / MIGRATION_CLOSED`다. |
| 이름·생년월일 불일치로 미등록된 회원의 기존 파일을 지운다. 새 판을 전체 검사한 뒤 새 요청 번호로 직전 보류 요청을 참조한다. | 정상 회원의 대조 항목이 모두 일치하면 한 번만 연결한다. 다른 지자체의 번호나 이미 정정한 과거 요청 번호는 `HELD / REQUEST_CHANGED`로 거절한다. |
| 참조 오타를 보낸 뒤 다른 회원 번호와 자기 직전 오류 번호로 각각 정정한다. | 다른 회원의 번호는 보류한다. 자기 오류 근거와 검사 원본을 검증한 경우에만 등록하고 오류 번호로 안내·인수 성공을 기록하지 않는다. |
| 가입 대기 뒤 불일치한 회원의 기관 정정판을 보내고 기존 소유자의 부분 보류도 따로 정정한다. | 전자는 증빙이 부족하면 계속 보류하고 최초 연결 때 EV-ACC-12를 남긴다. 후자는 같은 소유자의 정정 해제 때만 원 요청에 EV-ACC-13을 남긴다. |
| 마감 명단 등록 뒤 기간을 받기 전에 가입한다. 원본을 지우고 종료 확정본의 보관 연수를 두 번 전달한다. | 최초 가입 대기 시각은 그대로다. 최초 반영에서만 일치한 대기 건을 연결하고 재전송은 `UNCHANGED`다. PASS 보류는 유지한다. |
| 개시 2년 뒤 미연결 원천을 3년에서 1년으로 정정한다. 정각 작업과 API-ACC-93 재요청 뒤 새 묶음 키로 API-ACC-62를 확인한다. | 정정 시점에 파기하고 최초 종료 유형·시각을 다시 돌려준다. 등록 재확인은 `CLOSED / MIGRATION_CLOSED`다. 타 지역의 기한 내 건은 유지한다. |

## 고객센터 PASS 확인

전화번호 단독 원천은 일반 가입 후에도 `PASS_REQUIRED`로 남는다. 상담원은 PASS 본인확인과 해당 과거 원천의 권리 확인을 별도로 마친다. 새 번호 소지 사실만으로 과거 이용권이나 마일리지를 넘길 수 없다.

1. 고객센터가 서명한 확인 결과를 명단과 분리된 읽기 전용 `moduta.account.migration.support-inbox` 아래 `{tenantId}/{요청 번호의 SHA-256 소문자 16진수}.jwt`로 전달하는 방식이다. 발급 시스템에서 승인한 RSA 공개 JWK만 `moduta.account.migration.support-public-jwk`에 설정한다. 수신함이나 공개키 중 하나라도 없으면 보류를 유지한다.
2. RS256 서명과 발급자 `moduta-support`, 수신자 `account-migration`, 회원 번호 `sub`, 일회성 증빙 참조 `jti`, 발급·만료 시각 `iat`·`exp`, `tenantId`, `accountRequestId`, 두 확인 결과 `passVerified`·`ownershipVerified`를 검증한다. 확인 결과는 둘 다 true여야 한다. CI와 PASS 원문을 전달하지 않는다.
3. Account가 수신함을 직접 확인한다. `moduta.scheduler.enabled=false`이면 자동 처리가 중단된다. 고객센터는 완성된 파일만 게시하고 두 Pod에서 같은 파일을 읽을 수 있게 한다. Account는 경로와 서명된 지역·요청 번호를 대조하고, 원 요청이 아직 `HELD / PASS_REQUIRED`이며 현재 인증 번호가 일치하는 정상 회원일 때만 연결한다. 철회·종료·만료, 회원 불일치, 증빙 재사용은 연결하지 않는다.
4. 증빙 한 건마다 보류 해제, 회원 연결, 일회성 증빙 참조 저장, EV-ACC-11과 해당 지역 EV-ACC-12 아웃박스 기록을 한 거래로 처리한다. 같은 증빙을 다시 읽어도 통지를 추가하지 않는다. 처리 중 장애가 나면 다음 실행에서 유효한 증빙을 다시 확인한다. 발급·전달 방식과 만료 파일 회수는 고객센터와 연동 전에 맞춘다.
5. Integration은 고객센터 완료 통지를 따로 받거나 API-ACC-62를 먼저 호출할 필요가 없다. EV-ACC-12의 지역과 계정 요청 번호를 대조해 회원 번호를 채운다. 통지를 놓치면 본인 이관 진행 조회 때 API-ACC-94로 연결된 요청 번호를 찾고, 원래 요청 번호·내용·`memberDataRef`와 새 `Idempotency-Key`로 API-ACC-62를 재확인한다. 지자체 서비스 개시와 정상 회원 연결이 모두 확인된 뒤에만 권리 자료를 전송한다.

**가입 대기 뒤 이름·생년월일 불일치** · 위 전화번호 단독 보류와 달리 API-ACC-62가 기관 전체 정정판을 받을 때 기존 서명 수신함에서 직전 접수 번호의 증빙을 확인한다. 기관 원천의 권리 확인과 PASS가 모두 필요하다. Account는 가입·본인 인증·보류 이후의 유효한 증빙과 현재 프로필을 확인하고 일회성 번호를 새 요청에 저장한다. 원 요청의 최초 접수 시각은 유지한다. EV-ACC-12는 실제 연결 시각과 새 요청 번호로 한 번 기록한다. 증빙 발급 절차와 지역의 직전 번호 대조는 연동 검증이 필요하다.

## 검증

`CitizenSignupIntegrationTest`는 가상 회원 파일과 시험용 서명으로 등록 선행·가입 선행·가입 처리 중 등록, 보관 만료·철회·불일치, 등록 재호출만으로는 PASS 보류가 풀리지 않는지, 두 Pod가 같은 증빙을 처리해도 한 번만 연결하는지, 아웃박스 기록 실패 시 연결도 함께 취소되는지 검증한다. 실제 버킷·PASS 사업자·Kafka 전달은 별도 연동 시험 대상이다.
