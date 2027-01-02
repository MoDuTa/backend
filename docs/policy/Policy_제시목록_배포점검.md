# 가입 제시 목록 제약 배포 점검

[이슈 #129](https://github.com/MoDuTa/backend/issues/129) · WBS 2.1.3.1 · PostgreSQL 16

[기존 마이그레이션](../../services/policy/src/main/resources/db/migration/V202612231129__alter_social_login_only.sql)은
`presentation`의 검사 제약을 교체하면서 기존 행도 검사한다. [V1](../../services/policy/src/main/resources/db/migration/V1__init.sql)에서 허용한 `SOCIAL`이 한 건이라도 남으면 실패한다.
`SET LOCAL lock_timeout = '5s'`는 잠금 획득 대기에만 적용된다. 잠금을 잡은 뒤의 검사와 커밋, 배포 중단 시간에는 이 상한이 없다.
이미 병합한 파일은 유지한다. 뒤에 검증용 파일을 추가해도 앞 파일의 잠금은 줄지 않는다.

## 배포 전후 점검안

합성 DB에서 신규 조회·발급이 없는 상태로 제약을 적용하고 증빙을 대조한 뒤 두 작업을 재개했다. 실제 배포 시간대, 허용할 잠금 보유 시간과 전체 중단 시간은 **미합의**다.
운영과 협의해 가입·첫 로그인 요청이 적은 시간대를 고르고, 대상 규모·부하에 맞는 별도 리허설에서 중단부터 검증·재개까지 예산 안에 드는지 먼저 확인한다. 합의 전에는 배포를 보류한다.

1. Policy의 Flyway 이력에서 `202612231129` 적용 여부와 체크섬을 확인한다. 이미 성공했다면 재실행하지 않는다. 이력과 실제 제약이 다르면 중단한다.
2. 아래 집계로 허용 범위 밖의 행을 확인한다. 만료된 목록도 포함한다. 한 건이라도 있으면 배포를 중단하고 증빙 보존·처리 방침을 담당자와 정한다. 임의 삭제, 유형 치환, 제약 우회는 하지 않는다.
3. 모든 인스턴스에서 [API-POL-04 가입 제시 목록 발급](Policy_API명세서.md#api-pol-04)과 [API-POL-16 가입 필수 동의 기록](Policy_API명세서.md#api-pol-16) 등 `presentation`을 읽거나 쓰는 요청과 정리 작업의 신규 진입을 일시 중지한다. 증빙 대조가 끝날 때까지 아래 네 표를 변경하는 작업도 확인한다. [EV-ACC-01 가입 동의 정리 요청](../account/Account_API명세서.md#ev-acc-01)과 V1의 탈퇴 정리 트리거는 목록에 잠금을 걸지 않고 동의 요청·선택을 바꿀 수 있다. 기존 [탈퇴 전환 절차](Policy_API명세서.md#pol-withdrawal-processing)를 지키면서 담당자와 중지·재개를 조율할 수 없으면 배포를 보류한다.
   진행 중인 트랜잭션이 끝났는지 확인하고 아래 잠금 조회에서 목록 접근과 나머지 세 표의 변경 작업이 남아 있지 않은지 본다. 집계를 다시 확인하고 네 표의 건수와 기존 증빙 대조 기준을 확보한다. 잠금 조회만으로 새 접근을 막을 수는 없다.
4. 기존 배포 경로에서 Flyway를 한 번 적용한다. 획득 대기, 보유 시간, 전체 중단 시간을 각각 관찰한다. 시간 초과나 오류 시 자동 재시도를 멈춘다. 트랜잭션 종료, Flyway 이력, 원 제약 복구와 기존 증빙 일치를 확인하고 이전 버전의 안전한 재개 여부를 판단한다. 결과가 불명확하면 재실행이나 재개 전에 원인을 확인한다.
5. 성공 시 이력과 아래 제약의 검증 완료 여부·허용값(`PHONE`, `FIRST_LOGIN`), 기존 증빙 일치를 확인한 뒤 진입을 재개한다. 발급 실패·동의 확인 지연·잠금 대기 증가를 관찰한다. [D-POL-07](Policy_기능명세서.md#f-pol-04--가입-필수-동의-대상-확인)의 30분 유효시간은 연장하지 않는다. 동의 결과가 불명확할 때는 기존 규칙대로 같은 신청으로 재확인한다.

```sql
SELECT count(*) AS total,
       count(*) FILTER (WHERE flow_type IS NULL OR flow_type NOT IN ('PHONE','FIRST_LOGIN')) AS invalid
FROM central_policy.presentation;

SELECT relation::regclass, mode, granted, count(*) FROM pg_locks
WHERE database = (SELECT oid FROM pg_database WHERE datname = current_database())
  AND relation IN ('central_policy.presentation'::regclass, 'central_policy.presentation_item'::regclass,
                   'central_policy.consent_request'::regclass, 'central_policy.consent_choice'::regclass)
GROUP BY relation, mode, granted;

SELECT convalidated, pg_get_constraintdef(oid) FROM pg_constraint
WHERE conrelid = 'central_policy.presentation'::regclass AND conname = 'ck_presentation_flow_type';
```

## 격리 재현

저장소 루트에서 Python 3과 Docker로 실행한다. [스크립트](../../scripts/policy/check-presentation-lock.py)는
포트·호스트 경로 연결 없이 네트워크를 끈 `postgres:16.16-alpine`을 새로 띄우고 종료 시 제거한다.

```sh
python -B scripts/policy/check-presentation-lock.py
```

- 매회 빈 DB에 V1과 [합성 자료](../../scripts/policy/presentation-fixture.sql)를 넣고 대상 SQL 원문을 psql에서 한 트랜잭션으로 실행한다. Flyway 실행기, 배포 도구, HTTP, Tenant 호출, 이벤트 중지·재개와 실제 트래픽은 제외했다.
- 검사 대상인 부모 행을 1천·1만·10만으로 늘려 규모별 차이를 본다. 두 허용 유형을 반씩 넣고 세 목록에 약관 한 개씩, 두 목록에 필수 동의 증빙을 둔다. 자식 전체를 채운 운영 분포는 가정하지 않는다.
- 조회는 [F-POL-09 가입 필수 동의 기록](../../services/policy/src/main/java/com/moduta/policy/application/consent/RecordConsent.java)의 미제출 목록 `FOR UPDATE`와 항목 `FOR SHARE`다. 발급은 [F-POL-04 가입 필수 동의 대상 확인](../../services/policy/src/main/java/com/moduta/policy/application/consent/PresentConsent.java)의 활성 지자체 0곳 조건으로 약관 조회와 목록·필수 항목 저장을 묶었다. 각각 별도 세션에서 트랜잭션 직전부터 커밋 직후까지 DB 시계로 잰다.
- 매회 먼저 기준 조회·발급을 수행한다. `queued`는 선행 읽기 잠금 뒤에 DDL을 대기시키고, 조회와 발급도 각각 `RowShareLock`과 `RowExclusiveLock`으로 대기하는 것을 확인한 뒤 선행 세션을 커밋한다. `drained`는 기준 조회·발급을 모두 마치고 DDL을 실행한 뒤 조회·발급을 재개한다. 진입 중지 동안 사용자가 기다리는 시간은 재개 후 지연에 포함되지 않는다.

## 측정 결과

2027-01-02 로컬 Docker Linux(공유 16 CPU, 메모리 약 7.4 GiB), PostgreSQL 16.16. 단위는 ms이며 조건별 3회 중앙값과 괄호 안 최솟값–최댓값이다. 행 수는 합성 원본 기준이며 검사 전 기준 발급으로 한 행이 더 있다.

| 원본 행 | 조건 | 기준 조회 / 발급 | DROP | ADD 검증 | 배타 잠금 보유 추정 | 조회 | 발급 |
|---:|---|---:|---:|---:|---:|---:|---:|
| 1,000 | 대기 | 7.84 / 15.10 | 16.58 | 3.21 (2.40–3.85) | 3.62–11.69 | 31.12 (29.13–39.41) | 29.78 (28.74–38.29) |
| 1,000 | 중지 후 재개 | 9.90 / 35.22 | 2.51 | 2.81 (2.61–2.81) | 3.17–11.16 | 6.77 (6.10–8.03) | 14.64 (12.09–15.99) |
| 10,000 | 대기 | 7.85 / 19.46 | 15.56 | 4.36 (3.74–4.75) | 4.83–12.69 | 30.03 (23.60–45.46) | 31.81 (28.15–38.23) |
| 10,000 | 중지 후 재개 | 9.66 / 15.29 | 2.53 | 3.41 (3.30–4.47) | 3.73–13.46 | 8.90 (8.11–9.76) | 16.09 (15.80–16.75) |
| 100,000 | 대기 | 26.81 / 35.06 | 18.35 | 18.33 (15.54–19.35) | 18.78–28.63 | 44.73 (42.25–114.95) | 46.35 (40.14–80.13) |
| 100,000 | 중지 후 재개 | 10.04 / 16.79 | 2.56 | 13.22 (13.01–16.72) | 13.68–22.67 | 8.82 (8.66–9.42) | 15.46 (13.95–17.86) |

- `drop_ms`는 잠금 획득 대기를 포함한 제약 제거 시간, `add_ms`는 기존 행 검사까지 포함한 제약 추가 시간이다. psql의 문장별 경과 시간으로 측정했다. 대기 조건의 DROP에는 다른 세션이 대기열에 들어올 때까지 기다린 시간도 들어간다.
- 커밋 직전 `pg_locks`에서 해당 세션의 `AccessExclusiveLock` 보유를 확인했다. 획득·해제 순간을 직접 측정하기 어려워 이미 잠긴 구간인 ADD와 COMMENT 시간의 합을 하한으로 잡았다. 상한은 대기 조건에서 선행 세션 커밋 직전부터, 중지 조건에서 DDL 실행 직전부터 각각 DDL 커밋 직후까지다. 표에는 하한·상한 각각의 중앙값을 썼다. 상한에는 잠금 확인 쿼리와 세션 통신도 포함된다.
- 10만 행 대기 조건에서 조회는 최대 114.95ms, 발급은 최대 80.13ms였다. 선행 읽기가 끝나기 전에도 뒤의 요청들이 DDL 뒤에 대기했다. 쓰기만 중지하면 조회가 남으므로 양쪽 진입을 함께 중지하고 진행 중인 요청을 비우는 안을 권한다. 기준 지연도 실행마다 달랐다. 이 표로 실제 중단 시간이나 허용 한도를 정할 수 없다.

### 중단과 보존 확인

- 정상 18회 모두 검증된 제약을 확인했다. 중지 조건은 재개 전에도 대조했다. 이후 `PHONE`·`FIRST_LOGIN` 발급은 성공하고 `SOCIAL`은 해당 제약 위반(`23514`)으로 거절됐다.
- 별도 10행 중 `SOCIAL` 한 건을 사전에 검출했다. 이 DB에서만 점검을 무시하고 진행해 제약 추가 실패(`23514`)를 확인했다. 다른 10행 DB에서는 DDL 대기 확인 후 선행 읽기 잠금을 6초 유지해 기존 5초 획득 제한으로 실패했다(`55P03`). 두 경우 모두 연결 종료 후 V1 제약 정의와 검증 상태가 그대로였다.
- [ERD 3.7–3.10](Policy_ERD.md#37-presentation)의 `presentation`, `presentation_item`, `consent_request`, `consent_choice`를 합성 원본과 전 열 대조했다. 성공·실패 모두 기존 행이 빠지거나 바뀌지 않았고 성공한 시험 발급만큼만 목록과 항목이 늘었다. 실제 환경의 구값 유무와 증빙은 확인하지 않았다.
