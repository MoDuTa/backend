# Account 로컬 Octomo 설정

Account의 `local` 프로필은 실행 폴더의 `.env`에서 `OCTOMO_API_KEY`를 읽습니다. Gradle의 `:services:account:bootRun`은 `services/account`에서 실행됩니다.

1. `services/account/.env.example`을 같은 폴더의 `.env`로 복사합니다. 기존 파일이 있으면 그 파일에서 값만 수정합니다.
2. `OCTOMO_API_KEY=` 뒤에 발급받은 키를 따옴표와 공백 없이 입력하고 저장합니다. 같은 이름의 프로세스 환경 변수가 있으면 환경 변수가 우선합니다.
3. [저장소의 로컬 실행 안내](../../README.md)에 따라 공통 인프라를 준비하고 저장소 루트에서 Account를 시작하거나 재시작합니다.

```powershell
.\gradlew.bat :services:account:bootRun
```

IDE나 JAR로 직접 실행할 때는 작업 폴더를 `services/account`로 두고 `local` 프로필과 공통 로컬 설정을 적용합니다. 전용 Postman 실행 도구를 쓰는 경우에는 도구 폴더의 `.env`를 사용합니다. API 키는 Postman 요청 본문이나 헤더에 넣지 않습니다.

파일이나 키가 없어도 Account는 시작할 수 있습니다. 키가 비어 있으면 문자 도착 확인은 `ACC_TEMPORARY_UNAVAILABLE`로 거절합니다. 이 설정은 Octomo 연동용이며 회원가입 전체를 검사하려면 서명 키와 개인정보 보호 키, 연동 서비스 설정도 필요합니다.

실제 키는 `.env`에만 저장하고 `.env.example`은 비워 둡니다. 배포 환경에서는 기존 `moduta.account.octomo.api-key` 설정에 비밀값을 주입합니다.

## F-ACC-29 이관 회원 일괄 등록 배포

`moduta.account.migration.intake-enabled`의 기본값은 `false`입니다. 신규 검사와 등록을 중지해도 기존 검사 결과 조회, 가입 대기 건의 연결, 고객센터 PASS 확인과 만료 재확인은 계속 처리합니다.

1. 이전 배포가 있으면 [디렉터리 설계 4.4](../../docs/백엔드_디렉터리_설계.md)에 따라 신규 접수를 끈 채 먼저 배포합니다. 두 Pod가 새 상태를 처리하는지, 지역별 토픽과 보호 키, 증빙 수신함과 스케줄러가 정상인지 확인합니다.
2. 이 판을 정상 복귀 대상으로 확보한 뒤 다음 `main` 배포에서만 접수를 켭니다. 이전 판이 없는 첫 배포는 같은 검증을 마친 뒤 바로 켤 수 있습니다. 두 Pod가 모두 준비된 뒤 지역별 전송을 시작합니다.
3. 장애 시 신규 전송을 멈추고 접수를 끕니다. 이미 접수했다면 DB와 처리 설정을 유지하고 `WAITING`과 `HELD / PASS_REQUIRED`를 처리할 수 있는 정상 판으로만 복귀합니다. 그런 판이 없으면 수정 판을 배포해 기존 요청과 통지를 대조한 뒤 재개합니다.

## F-ACC-25 배송기사 계정 중지 결과 재확인 E1 경보 점검

`V202701011510`으로 교체한 `handoff_driver_stop` 함수는 [EV-COM-01 운영 경보 요청](../../docs/account/Account_API명세서.md#ev-com-01)의 봉투에 지자체 번호를 기록합니다. 기존 행은 바꾸지 않습니다. 아래 조회는 Account에서만 실행하며, 본문이나 기사 정보는 출력하지 않습니다.

먼저 대상 환경의 Account Flyway 이력에서 적용에 성공한 기록을 찾습니다.

```sql
SELECT script, installed_on
FROM central_account.flyway_schema_history
WHERE version = '202701011510' AND success;
```

배포 기록에서 해당 마이그레이션의 실제 적용 시각과 시간대를 대조합니다. 파일명의 버전 번호를 시각으로 읽거나 `installed_on`만으로 적용 완료 시각을 추정하지 않습니다. 확인한 시각을 UTC 오프셋까지 포함해 psql 변수 `applied_at`에 지정합니다. 시각을 확인할 수 없으면 점검을 보류합니다.

적용 전에 수동 확인으로 넘긴 건은 봉투·수동 확인 건·본문의 지자체 번호를 원 요청과 비교합니다. 교체 전에 실행을 시작한 이전 함수가 적용 시각이나 그 뒤에 이관 시각(`manual_at`)을 기록할 수도 있습니다. 이때는 아웃박스 행이 남아 있고 봉투의 지자체 번호가 비어 있는 건만 후보에 포함합니다. 정상 발송 뒤 보존 기간(기본 7일)이 지나 행이 정리된 건과 구분하기 위해서입니다.

```sql
SELECT r.stop_id, r.tenant_id, r.alert_event_id, r.manual_at, m.status AS check_status,
       e.status AS outbox_status, e.tenant_id AS envelope_tenant,
       e.payload #>> '{params,tenantId}' AS body_tenant, e.payload ->> 'validUntil' AS valid_until
FROM central_account.driver_stop_request r
LEFT JOIN central_account.manual_check m ON m.stop_id = r.stop_id AND m.kind = 'DRIVER_STOP_UNRESOLVED'
LEFT JOIN central_account.outbox_event e ON e.event_id = r.alert_event_id
WHERE (r.manual_at < :'applied_at'::timestamptz
       AND (e.tenant_id IS DISTINCT FROM r.tenant_id OR m.tenant_id IS DISTINCT FROM r.tenant_id
            OR e.payload #>> '{params,tenantId}' IS DISTINCT FROM r.tenant_id))
   OR (r.manual_at >= :'applied_at'::timestamptz
       AND e.event_id IS NOT NULL AND e.tenant_id IS NULL)
ORDER BY r.manual_at;
```

함수 교체와 겹쳐 적용 시각이나 그 뒤에 이관된 건은 아웃박스 행이 정리되면 조회에서 빠집니다. 조회 결과와 별도로 배포 기록에서 적용 전후의 이관 구간을 확인하고, 해당 요청의 `alert_event_id`로 아래 수신 이력을 대조합니다. 범위나 전달 여부를 확인할 근거가 부족하면 복구를 보류합니다.

1. 조회 결과는 미전달 **후보**입니다. `SENT`는 브로커 접수까지만 뜻합니다. 아웃박스가 정리됐다면 원래 토픽 `central.account.ops-alert-requested`과 Notification 실패 토픽에서 같은 이벤트 번호를 찾습니다. 보존 기한이 지나 근거가 없으면 미전달로 단정하지 않습니다.
2. Notification 담당자와 이벤트 번호의 처리 이력 및 [운영 경보 중복 기준](../../docs/notification/Notification_API명세서.md#54-운영-경보-요청ev-com-01)을 대조합니다. 발신자 ACCOUNT, 종류 `ACC_DRIVER_STOP_UNRESOLVED`, 원인 번호인 중지 요청 번호, ROOT 운영 채널로 찾되 지자체가 비었거나 다른 기록까지 확인합니다. 처리·전달 기록이 있거나 소비 지연·재시도 중이면 다시 보내지 않습니다.
3. 원 요청이 처리 중이고 수동 확인 건이 열려 있으며 최초 `validUntil` 전인 건만 검토합니다. 원 요청·수동 확인 건·본문의 관할, 메시지 키·원인 번호·업무 번호와 중지 요청 번호가 일치하고 봉투의 관할만 누락된 경우로 한정합니다. 불일치·기한 경과·근거 부족은 보류합니다.
4. 실제 복구는 별도 승인 후 진행합니다. 발송기와 재처리가 겹치지 않게 한 뒤 수신 여부를 다시 확인하고, 원 이벤트 번호·시각·기한·키·본문을 보존해 관할만 바로잡습니다. `PENDING`은 기존 발송기만, `FAILED`·`SENT`는 확인한 원 이벤트 한 건만 복구 대상으로 삼습니다. 새 이관이나 실패 토픽 원문 재생을 병행하지 않습니다. 복구 후 같은 번호로 운영 경보가 한 건인지 대조합니다.

## 시민 가입 생년월일 대조 키

API-ACC-04 전화번호 회원가입을 배포하기 전에 Vault에 `moduta.account.protection.birth-date.version`과 해당 버전의 `moduta.account.protection.birth-date.keys.<버전>`을 등록합니다. 키는 다른 용도와 구분한 임의의 32바이트를 Base64로 인코딩합니다. 교체할 때는 이전 버전으로 만든 대조값을 쓰는 동안 해당 키도 유지합니다. 필요한 키가 없으면 가입을 처리하지 않고 `ACC_TEMPORARY_UNAVAILABLE`로 응답합니다.
