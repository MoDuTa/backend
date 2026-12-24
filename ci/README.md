# 백엔드 서비스 이미지 검증과 발행, Flyway 호환성

## 로컬 검증

중앙 12종은 gateway, account, tenant, policy, notification, billing, payment, settlement, mileage, statistics, simulator, rental-central이다. 지역 7종은 rental-regional, station, bike, integration, field-ops, report, prediction이다. 서울·대전은 지역 이미지를 재사용하므로 배포 단위 26개에 이미지 19종을 쓴다. 두 rental은 따로 빌드한다. common 8개와 build-logic은 빌드 의존성이며 Flyway 전용 이미지를 추가하지 않는다.

JDK 21과 Docker를 준비한다. PR의 Flyway 비교는 병합 결과의 첫 부모를 기준으로 하고 두 번째 부모와 PR HEAD를 대조한다. main Push는 [첫 부모 이력 검사](main_flyway.py)를 실행한다. 격리된 사본에서 `./gradlew spotlessApply check`를 먼저 실행해 개발 중인 파일의 포맷을 보존한다.

```bash
python3 scripts/check-flyway-files.py origin/develop
./gradlew build --no-daemon --max-workers=3 --no-build-cache --console=plain
python3 scripts/check-test-results.py
```

[모듈 목록](../settings.gradle.kts)과 실행 JAR 19개를 대조한다. [루트 Dockerfile](../Dockerfile)의 `MODULE_DIR`은 gateway 또는 services 아래의 모듈 경로다. 각 이미지의 10001 사용자와 Java 진입점을 검사하고 시작 클래스와 설정 파일을 모듈 JAR의 바이트와 대조한다. DB나 브로커에 연결하는 서비스 기동 검증은 별도다. PR과 main 모두 한 번의 Gradle 빌드 결과로 billing을 포함한 19종을 검증한다.

Docker가 linux/amd64를 지원해야 한다. 검사 스크립트에는 Python 3.11 이상과 표준 YAML 라이브러리가 있는 Ruby가 필요하다. 저장소 최상위의 깨끗한 체크아웃에서 실행한다.

```bash
python3 -B ci/checks.py
python3 -B ci/compatibility_checks.py
GITHUB_SHA="$(git rev-parse HEAD)" PREPARE_ECR=false python3 -B ci/images.py
```

[빌드 스크립트](images.py)는 [대상 목록](project.py)을 모두 검사한다. [OCI 변환](oci.py)은 실행을 확인한 이미지 ID에서 설정과 레이어를 추적한다. Docker 인덱스에 증명 자료가 있으면 linux/amd64 이미지 한 개를 선택한다. 각 레이어의 해시와 이미지의 커밋·대상·플랫폼을 대조한다. 로그의 digest는 전송할 OCI 매니페스트의 SHA-256이다.

## 승인과 실행

[워크플로](../.github/workflows/backend-ci.yml)의 발행은 기본으로 꺼져 있다. PR, 포크, develop, 태그, 수동 실행은 발행하지 않는다. 원본 저장소에서 보호된 main에 반영한 Push의 전체 SHA를 다시 빌드한다. 검증 Job에는 OIDC 권한이 없다. [모의 검사](checks.py)는 외부 명령을 대체하며 가상 승인값은 운영 허가로 사용할 수 없다.

1. 서비스 담당자와 인프라 담당자가 대상과 키를 정하고 [인프라 승인 절차](https://github.com/MoDuTa/infra/blob/8d0600fd88c1b5d65214a40e4efb505b9808fed2/terraform/modules/github-oidc-ecr/README.md)에 따라 독립 승인표, Terraform 발행 요청, 불변 ECR 저장소, 발행 역할 출력의 계정·ARN을 대조한다. 이 워크플로는 Terraform 상태나 다른 저장소에 접근하지 않는다.
2. 별도 PR로 [승인표](ecr-approval.json)의 repository를 유지하고 account_id에 승인된 12자리 계정 문자열을 등록한다. targets는 빌드 대상명을 키로, 해당 저장소의 승인된 ECR 서비스 키를 값으로 둔다. 한 키는 한 대상에만 허용한다. 빈 승인표에서는 발행할 수 없다.
3. 저장소 관리자가 Terraform 출력과 일치하는 ECR_ACCOUNT_ID와 ECR_ROLE_ARN, 발행할 **빌드 대상 이름**의 JSON 배열 ECR_PUBLISH_TARGETS를 저장소 변수로 등록한다. 예를 들어 `["gateway"]`는 형식 예시다. 저장소명이나 타깃 이름에서 운영 키를 유추하지 않는다. 역할은 `moduta-demo-github-ecr-backend` 하나이며 경로는 서울 리전 `moduta/demo/<승인 키>`로 제한한다.
4. 조직 ID 356139991, 저장소 ID 1456322366, audience `sts.amazonaws.com`과 subject `repo:MoDuTa@356139991/backend@1456322366:ref:refs/heads/main`을 확인한다. Environment를 지정하면 subject가 달라질 수 있다. 승인 완료 후에만 관리자가 ECR_PUBLISH_ENABLED를 정확히 `true`로 설정한다. 해제하거나 false로 두면 인증·조회·발행은 전부 생략한다.

## 운영 승인 전 확인

- 권한 있는 운영자는 승인표의 계정과 ap-northeast-2 리전, 대상별 `moduta/demo/<승인 키>` 경로를 대조한다. 각 저장소가 예외 없는 `IMMUTABLE`인지 확인하고 저장소 ARN, 설정값, 예외 목록, 확인 시각과 담당자, 변경 이력을 승인 기록에 남긴다. 확인할 수 없거나 설정이 다르면 활성화를 보류한다. 변경·드리프트가 감지되면 발행을 중지하고 같은 절차로 재검증한다.
- 변경 가능한 태그는 조회와 복사 사이에 다른 쓰기가 끼어들면 이미지를 덮어쓸 수 있다. 발행 역할에는 DescribeRepositories와 DescribeImages가 없다. CI는 승인표와 요청, 경로, 매니페스트를 검사하며 실제 태그 불변성은 조회할 수 없다. 자동 감시와 권한 분리는 인프라 담당자와 별도로 합의한다.
- 타깃을 바꿀 때는 새 키를 우선한다. 이전 실행은 자기 커밋의 승인표와 번들을 사용한다. 역할과 요청 대상이 그대로인 채 키만 교환하면 발행을 다시 켠 뒤 과거 실행에서 새 세션을 얻어 이전 이미지를 쓸 수 있다. 세션 만료나 태그 불변성만으로는 막을 수 없다.

### 키 재사용 전 인계

1. 발행 스위치를 끈다. 인프라 담당자가 기존 역할의 신규 세션 발급과 해당 경로의 쓰기를 차단한다. 이전 실행의 재시도와 신규 발행을 막고 대기·진행 중인 작업의 종료를 확인한다. 이미 발급된 세션은 쓰기 권한을 회수하거나 만료를 확인한다.
2. 비활성 상태에서 이전 매핑을 제거한다. 영향받는 모든 워크플로의 이전 매핑을 사용한 실행 ID, SHA, 최초 실행 시각과 마지막 재시도 가능 시각을 기록한다. 승인된 번들이 없는 실패·취소·생략 실행도 포함한다. 미완료 발행과 현재 SHA 태그 및 digest를 대조한다.
3. 차단을 유지한 채 마지막 이전 실행까지 [GitHub 재실행 기한](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/re-run-workflows-and-jobs)이 지나야 한다. 현재 최초 실행 후 최대 30일이며 OCI 7일과 별개다. 정책 변경이나 이전 매핑의 추가 실행이 있으면 기한을 다시 계산한다. 실행 이력이 불완전하거나 기한 경과를 입증할 수 없으면 키를 재사용하지 않는다.
4. 재활성화 직전 모든 이전 실행의 재시도 불가, 대기·진행 작업 부재와 세션 회수를 다시 확인한다. 이전 매핑을 재도입하는 변경도 차단한다. 인프라와 서비스 담당자가 증빙, 권한표와 새 매핑을 함께 재승인한 뒤에만 새 매핑을 활성화한다. 재활성화 후에도 이전 실행이 쓰기 권한을 되찾지 않는지 감사한다. 이상이 있으면 즉시 발행과 권한을 다시 차단한다.

## 원본 복구와 시간 제한

- 발행용 OCI 번들의 보관 기간은 **7일 제안값**이다. 운영 전 조직·저장소 상한과 저장 용량을 확인한다. 실제 만료 시각, 원본 실행 ID, 생산 시도 번호, 아티팩트 ID, index digest를 함께 기록한다. 실제 만료·삭제 시점과 봉인 후 7일 중 이른 쪽이 복구 기한이다.
- 일부만 성공했거나 복사 응답이 유실되면 원래 실행에서 **실패한 ECR / Publish Job만** 다시 실행한다. 생산 Job의 출력으로 전달한 아티팩트 ID와 별도 index digest를 유지한다. 시도 번호가 증가해도 원본의 저장소, 실행 ID, 생산 시도, 전체 SHA, 계정·역할·승인 대상과 이미지 내용을 인증 전에 다시 대조한다. 같은 매니페스트는 다시 복사하지 않는다.
- [생산 이력 검사](recovery.py)는 같은 실행의 전체 재실행에서 이미 성공한 생산자를 대체하지 못하게 한다. 앞선 생산이 실패·취소됐고 모든 이전 시도에서 업로드가 `skipped`로 확인된 경우에만 다시 생산할 수 있다. 서버에 저장된 뒤 응답만 유실될 수 있으므로 업로드 단계가 `failure` 또는 `cancelled`이거나 상태가 불명확하면 재생산 전에 중단한다. 취소된 업로드에도 새 소스 커밋 검증·재승인 절차를 적용한다. 원본을 수동 삭제하거나 덮어쓰지 않는다. 이력이 불완전하거나 원본이 만료·유실·변조됐거나 승인이 달라지면 중단한다. 기존 태그를 유지하고 원인을 고친 새 소스 커밋을 검증·재승인한다. 복구용 빈 커밋을 만들지 않는다.
- 다른 실행 ID의 산출물을 조회하거나 같은 SHA의 최초 발행을 실행 간에 증명하지 않는다. 별도 실행으로 복구하지 않는다. 실행 간 중복을 통제하려면 운영 승인 원장으로 최초 실행을 확인하고 충돌 시 중지한다. 발행된 태그의 일치 검사는 모든 실행에 적용한다.
- 계정 확인, 조회, 로그인 암호 획득 및 로그인은 명령마다 최대 30초, 복사는 최대 600초다. 복사 응답이 없으면 한 번 재조회해 같은 digest일 때만 성공으로 기록한다. 계정을 확인하지 못하면 전체를 중단한다. 대상별 실패는 즉시 요약에 남기고 시간이 남으면 다음 대상을 처리한다. 30분 중 2분을 정리용으로 남기며 미시도·미확정 또는 실패가 있으면 Job이 실패한다.
- GitHub의 [Job 재실행](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/re-run-workflows-and-jobs) 가능 기간과 [산출물 보존 기간](https://docs.github.com/en/actions/tutorials/store-and-share-data)은 별개다.

## 발행 결과 인계

- [발행 코드](ecr.py)는 승인된 부분집합만 한 실행의 불변 아티팩트로 전달받는다. 아티팩트 ID, 인덱스 digest, 실행 ID와 승인 범위, 체크아웃 SHA, 레이어를 재검증한 뒤 전용 Job에서 OIDC로 인증한다. 계정이 다르면 ECR에 접근하지 않는다. 장기 키와 배포 권한은 필요 없다.
- 태그는 main의 소문자 40자리 커밋 SHA만 허용한다. BatchGetImage의 명확한 ImageNotFound만 새로 올린다. 동일 매니페스트면 생략하고, 다른 digest 또는 조회 오류면 중단한다. Skopeo는 임시 로그인 파일과 --preserve-digests를 사용한다. 동시 발행과 복사 오류도 재조회 결과가 정확히 일치해야 성공한다.
- 인계 시 서비스별 전체 SHA, 저장소 URI, 검증된 digest와 이전 승인 digest를 함께 기록한다. 롤백은 운영 담당자가 이전 승인 URI@digest를 확인해 별도 절차로 수행한다. 이 작업은 GitOps PR이나 배포를 만들지 않는다. 권한 회수 시 스위치를 끄고 진행 중인 작업과 세션을 확인한 다음 대상 요청과 인프라 권한을 회수한다.
- 실제 OIDC 발급, STS 역할 획득, ECR 허용·거부와 동시 발행은 AWS 사용 승인 후 별도로 검증한다.

## main의 마이그레이션 검증

[main 검사](main_flyway.py)는 Push 이벤트의 before가 첫 부모 이력에 포함되고 after, 실행 SHA, HEAD가 같은지 확인한다. 처음에 서비스가 없었던 main의 전체 이력을 사용한다. 기준이 없는 상태, 얕은 체크아웃, 누락된 이력 또는 Git 오류에서는 발행 준비 전에 실패한다.

- 현재의 [Flyway 검사기](../scripts/check-flyway-files.py)로 첫 부모 순서에 따라 서비스 빌드 파일, application.yaml, 서비스·공통 SQL이 바뀐 스냅샷을 다시 검사한다. 과거 스크립트나 PR 실행 결과를 사용하지 않는다.
- 유효한 SQL 추가는 다음 비교 기준에 포함한다. 변경·삭제를 거부한 시점은 새 기준이 될 수 없다. 무관한 후속 커밋은 거부 상태를 유지하고 정상 원복은 마지막 유효 기준과 비교한다.
- 각 실행이 자신의 커밋까지 독립적으로 재검증한다. 빌드 실패나 취소, 동시 실행, 재시도가 공유 기준을 갱신하지 않는다. 비교 기준은 SQL 검증을 다시 통과한 상태이며 과거 이미지 배포나 전체 Job 성공을 뜻하지 않는다. 현재 실행은 전체 빌드와 검증까지 통과해야 발행할 수 있다.

- 운영 전 main의 강제 갱신 및 삭제 금지, PR을 통한 병합과 우회 예외 부재를 확인한다. Git 이력만으로는 이미 사라진 첫 부모 경로를 복원할 수 없다. 규칙 변경이나 이력 단절이 있다면 발행·재시도를 중지한다. 이전 main 끝점, 승인 기록, 적용한 SQL 원본과 체크섬을 독립적으로 대조하고 첫 부모 경로를 복구·재검증한 뒤 다시 승인한다. 후속 Push의 성공만으로 발행을 재개하지 않는다.

## 이전 정상 배포본과 신규 스키마의 호환성

[호환성 검사](compatibility.py)는 마지막으로 정상 동작이 확인된 **각 이미지의 백엔드 소스**에서 통합 시험을 실행한다. 이전 이미지로 복구할 때 이미 적용된 신규 SQL 때문에 기존 기능이 깨지는지 찾는다. 시험에서 다루지 않는 흐름, 운영 데이터에 대한 마이그레이션, 실제 복구는 이 결과로 판단할 수 없다.

| 실행 | 후보 | 용도 |
| --- | --- | --- |
| develop·main 대상 PR | GitHub 시험 병합 커밋. 두 번째 부모를 PR HEAD와 대조 | `PR_PREVIEW`로 사전 확인 |
| 원본 저장소의 보호된 main Push | Push의 after와 일치하는 현재 main HEAD | `MAIN_PUSH`에서 성공한 비교만 사전 증빙 후보 |
| 보호되지 않은 main Push 또는 로컬 | 해당 HEAD | `UNPROTECTED_PREVIEW` 또는 `LOCAL`로 진단 |

기존 PR 첫 부모 검사와 main 첫 부모 이력 검사는 SQL의 불변성을 확인한다. 이 부모 커밋을 배포 기준으로 쓰지 않는다. [정책 회귀 시험](compatibility_checks.py)과 비교는 미배포 기간과 ECR 발행을 끈 상태에도 실행한다. 제목·본문 편집은 기존처럼 건너뛰고 대상 브랜치 변경은 다시 검사한다.

### 정상 배포 기준 연결안과 초기 한정 예외

[입력 처리기](deployment_baseline.py)는 저장소 관리자가 신뢰한 인프라 검증자가 공급하는 **전체 스냅샷**을 읽는다. 공급 경로는 제안 단계이며 목록마다 발급자가 만료 시각을 명시한다. 현재 워크플로에는 공개 가능한 저장소 Actions 변수 `FLYWAY_DEPLOYMENTS`를 호환성 단계의 `DEPLOYMENT_INVENTORY`로만 전달하는 경계를 마련했다. 이 변경으로 변수나 발급자를 생성하지 않는다. 발급자는 배포 요청 후 실제 이미지와 정상 동작을 확인하고 복구 시에는 정상 복구본을 기록해야 한다. `argocd/releases.json`이나 인프라 커밋, PR에 추가한 파일·본문으로 대체할 수 없다.

- 아직 발급자가 없고 입력이 빈 문자열일 때만 서비스 도입 전으로 확인한 main `0e024d1d92509e4f93a5fb46ecef89a7dc022129`를 확인한다. PR은 전체 이력에서 가져온 `origin/main`, 첫 main Push는 최초 시도에서만 실제 첫 부모 경로의 `before`가 이 SHA와 동일하고 services·common·gateway가 없어야 한다. 25개 단위를 모두 `NO_PREVIOUS_DEPLOYMENT`로 표시한다. 호환성 통과와 증빙 후보는 0건이다.
- main이 이 지점을 떠나면 이후 PR·Push 및 첫 Push 재실행에는 별도 확인 기록이 필요하다. [#169](https://github.com/MoDuTa/backend/issues/169)에 따라 **첫 main 반영 전에 발급·갱신 담당을 정하고 `FLYWAY_DEPLOYMENTS`에 확인된 초기 미배포 목록을 등록**한다. 이후 첫 발행 때 한시적 예외를 제거한다. 기준이 없거나 잘못됐으면 검사를 멈추고 발행도 차단한다. 누락된 환경 키, 권한·조회 실패, 잘못된 JSON을 미배포로 해석하지 않는다.
- 발급자와 변수 쓰기 주체를 제한하고 검증 코드와 워크플로 변경은 보호 브랜치에서 검토한다. 입력 검사는 발급자의 서명을 검증하지 않는다. 공급 경로 신뢰와 배포 이력의 최신성 보장은 운영 연결 전제다. 민감한 값은 넣지 않는다. 다른 공급 경로가 확정되면 이 경계에서 같은 형식으로 넘기고 조회 오류가 빈 응답으로 바뀌지 않게 한다.

| 입력 항목 | v1 검증 조건 |
| --- | --- |
| `schemaVersion`, `source`, `environment`, `revision` | 정수 1, `MoDuTa/infra`, `demo`, 발급 목록 버전 ID |
| `issuedAt`, `expiresAt` | UTC `YYYY-MM-DDTHH:MM:SSZ`, 검사 시작과 종료 모두 `issuedAt ≤ 검사 시각 < expiresAt` |
| `units` | 중앙 11개와 서울·대전 각 7개. ID·대상은 [목록](project.py)에서 Gateway를 제외하고 `UNITS`와 대조 |
| `unit`, `target` | 예를 들어 `central-rental`은 `rental-central`, `seoul-rental`과 `daejeon-rental`은 `rental-regional`. 나머지는 지역 접두사 뒤에 모듈 이름 사용 |
| `recordId`, `verifiedAt` | 단위별 고유 이력 ID와 마지막 정상 배포·복구 또는 미배포 확인 시각(UTC). `verifiedAt ≤ issuedAt` |
| `status`, `sha`, `digest` | `HEALTHY`에는 백엔드 소문자 40자리 SHA와 `sha256:` 뒤 소문자 64자리 16진수가 필수. `NO_PREVIOUS_DEPLOYMENT`에는 두 필드를 넣지 않음 |

ID는 영숫자로 시작하며 영숫자와 `._:-`만 사용하고 최대 128자다. 미등록 필드, 중복, 누락, 이미지와 SHA 간 모순, 미래·만료 기록은 실패다. PR은 origin/main, Push는 before까지의 첫 부모 이력에 있는 커밋만 허용한다. 같은 모듈과 기준 SHA에 대응하는 digest가 같으면 한 번 시험하고 해당 배포 단위를 모두 기록한다. 서울·대전의 SHA가 다르면 따로 시험한다. 중앙·지역 대여는 별도 모듈이다.

목록의 수명과 마지막 정상 확인 시각은 별도로 관리한다. 예를 들어 12월 29일 18시부터 1월 6일 09시까지(KST)는 UTC 12월 29일 09시부터 1월 6일 00시까지 183시간이다. 발급자는 시험 공백과 이후 검사 소요 시간을 포함하도록 만료 시각을 정한다. 가동을 중단한 사이에 시각만 갱신하려고 서비스를 다시 켤 필요는 없다.

- 배포·복구 후 실제 정상 동작과 digest를 확인해 해당 단위의 `verifiedAt`과 이력을 갱신하고 전체 목록을 새로 발급한다. 단순 재발급 시 마지막 확인 이력을 유지한다.
- 명시된 만료 전에 목록을 재발급한다. 검사 도중 만료되어도 실패하며 기존 자료는 자동 연장하지 않는다. 재발급한 목록으로 다시 검증한다. 운영 적용 직전에 현재 정상 이미지와 실제 DB 이력을 다시 대조한다.

### 무엇을 시험하는가

1. [Git 트리 비교](migration_tree.py)로 기존 SQL·부속 파일의 바이트와 경로를 보존하고, 마지막 정상 배포 이후 누적된 SQL을 찾는다. 이번 PR의 SQL 변경이 없어도 검사한다. `services/<모듈>/src/main/resources/db/migration/`의 추가는 해당 모듈, `common/persistence/src/main/resources/db/common/`의 추가는 DB 모듈 18개 모두에 적용한다. 후보의 Gradle 선언, 서비스 빌드 파일, CI 목록이 일치해야 한다. 과거 정상 SHA와 PR 첫 부모는 각각 그 커밋의 선언과 빌드 파일을 대조한다. 이전 코드에 없는 새 단위는 독립적인 미배포 기록이 있어야 한다. 정상으로 지정된 모듈 누락과 기존 서비스 삭제·이동은 실패다.
2. 링크, 잘못된 경로·버전·순서·충돌, 기존 파일 변경·삭제·이동을 거부한다. 새 SQL과 함께 추가한 `.sql.conf`는 트랜잭션 밖 실행을 지정한 `executeInTransaction=false`만 지원한다. 원본 없이 붙거나 다른 설정이면 실패한다.
3. 기준 SHA마다 저장소 밖 빈 디렉터리에 Git blob을 직접 풀고 해당 신규 SQL과 지원하는 부속 파일만 얹어 파일 목록과 내용을 대조한다. 코드·Gradle Wrapper·테스트·초기화 스크립트는 이전 버전을 쓴다. [실행기](previous_tests.py)는 JDK 21과 Docker로 모듈별 `integrationTest`를 실행한다. 같은 SHA는 묶고 최대 작업자 3개로 제한한다. 여러 SHA의 공통 SQL 비용을 고려해 호환성 예산 32분, 단계 35분, 기존 40분을 포함한 전체 빌드 Job 75분으로 둔다.
4. [Gradle 초기화 스크립트](history.init.gradle)가 기존 시험 JVM에 [읽기 전용 관찰자](HistoryObserver.java)를 추가한다. 같은 Spring 컨텍스트의 Flyway 연결에서 PostgreSQL 16과 스키마를 확인하고 `flyway_schema_history`를 적용 순서로 읽는다. 클래스패스의 리소스가 유일하고 Git 입력과 일치하는지 대조한다. 서비스마다 다른 JVM과 결과 경로를 쓰고 컨텍스트 간 불일치를 거부한다.
5. 새로 실행한 모듈별 JUnit XML만 센다. 누락·파싱 오류·이전 결과·0건·전부 생략·실패·오류, 캐시 재사용, Gradle 비정상 종료, SQL 미적용 또는 이력 불일치는 실패다. 같은 Gradle 실행이 실패하면 묶음의 건수와 모듈별 진단을 남기고 전체 결과를 증빙에서 제외한다.

로컬에서는 전체 이력을 가져온 저장소에서 확인하려는 후보를 HEAD로 둔다. 다음은 격리된 로컬 시험 예시다. `<이전-커밋>`에는 확인한 조상 커밋을 넣는다. Actions에서는 `--local`을 거부한다.

```bash
python3 -B ci/compatibility_checks.py
python3 -B ci/compatibility.py --local simulator "$(git rev-parse '<이전-커밋>^{commit}')"
```

### 결과와 인계

Step Summary와 `flyway-compatibility-<event>-<전체 SHA>-<run ID>-<시도>` 아티팩트의 `flyway-compatibility.json`을 함께 확인한다. 다음은 미배포 상태를 설명하는 **합성 예시의 일부**다. 실제 파일에는 기준 목록의 출처·버전, 전체 대상과 상태별 집계가 들어간다.

```json
{
  "schemaVersion": 1,
  "mode": "PR_PREVIEW",
  "candidateSha": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
  "runId": "123",
  "attempt": "2",
  "checkedAt": "2026-01-02T01:00:00Z",
  "outcome": "NOT_TESTED",
  "results": [{
    "target": "bike",
    "units": [{"unit": "seoul-bike", "target": "bike", "status": "NO_PREVIOUS_DEPLOYMENT", "recordId": "example-1", "verifiedAt": "2026-01-02T00:00:00Z"}],
    "baselineSha": null,
    "added": [],
    "applied": [],
    "tests": {"executed": 0, "failed": 0, "skipped": 0},
    "failedTests": [],
    "omittedFailedTests": 0,
    "status": "NO_PREVIOUS_DEPLOYMENT",
    "reason": "no verified previous deployment for these units",
    "evidenceCandidate": false
  }]
}
```

- `counts`는 모듈과 기준 SHA별 집계, `unitCounts`는 지역별 배포 단위 집계다. `NO_NEW_SQL`과 `NO_PREVIOUS_DEPLOYMENT`는 생략이다. 성공한 시험이 한 건도 없으면 `NOT_TESTED`, 오류가 있으면 `FAILED`다. `TESTED` 중 보호된 main Push의 `PASSED` 행만 사전 증빙 후보가 될 수 있다.
- `applied`는 성공한 제품 SQL의 `version`, `script`, `type`, `checksum`, 원본 파일 `sha256`과 부속 파일 `configSha256`을 담는다. `checksum`은 실제 시험 DB의 Flyway 정수다. UTF-8 BOM과 줄바꿈을 제외한 CRC32의 부호 있는 십진수와 대조한다. 파일 SHA-256은 줄바꿈을 포함한 원본 바이트로 구한다. 이전 시험 리소스도 적용을 검증한 뒤 목록과 양쪽 해시에서 제외한다. notification의 `1.1`, `202612231502.1`도 여기에 해당한다.
- `installed_rank` 오름차순으로 각 행의 버전 문자열, 탭 한 바이트, 십진 체크섬, LF 한 바이트를 ASCII로 이어 SHA-256의 소문자 16진수를 구한다. 마지막 LF도 넣는다. 합성 입력 `1\t-700260448\n`의 해시는 `bfc183ca109dbb783ce7cf6c4e0de530b2d3ceb3f55f40a7c6c3e38e2647224a`다. 실제 적용 행 중 불변인 기준 구간은 `previousHistorySha256`과 `previousLastVersion`, 전체는 `historySha256`과 `lastVersion`으로 기록한다. 계정·시각·소요 시간은 넣지 않는다.
- 기존 JUnit 보고서는 14일, 신규 보고서도 **임시 제안 14일**이다. 확인한 공개 저장소의 보존 상한은 90일이다. 실행 시 `repositoryRetentionDays`와 실제 아티팩트 만료일을 재확인한다. 원본 보고서는 만료 전에 인계받는다. OCI 번들의 재시도 가능 기간은 별도로 확인한다.
- CI는 실제 RDS를 조회하지 않는다. 인프라가 복구 이미지 승인 정보와 실제 DB 이력을 독립 대조해 `compatibleWith`, `checkedSchema`, `currentSchema` 및 복구 여부를 결정한다. 일부만 적용됐거나 이력이 불명확하면 자동 승인을 중단하고 적용 순서·기준 해시와 실제 상태를 확인한다.

#### 발행 재시도의 보고서 선택

1. 원본 저장소의 보호된 main Push에서 실행 ID와 후보 전체 SHA를 고정한다. 같은 실행에서 검증한 OCI 번들을 실제로 생산하고 업로드까지 성공한 `build-test`의 `PRODUCER_ATTEMPT`를 확인한다. [생산 이력 검사](recovery.py)와 번들의 생산 시도가 일치해야 한다.
2. `flyway-compatibility-push-<candidateSha>-<runId>-<PRODUCER_ATTEMPT>`의 JSON에서 `repository`, `mode`, `runId`, `attempt`, `candidateSha`를 대조한다. `MAIN_PUSH`, `TESTED`이고 해당 모듈이 `PASSED` 및 `evidenceCandidate=true`인 경우에만 인계를 검토한다. 단위별 기준 SHA·digest와 정상 확인 기록을 복구 대상으로 승인한 이미지에 맞춰 확인한다.
3. 최종 `ECR / Publish` 성공 여부와 대상별 실제 발행 digest를 승인한 후보 이미지와 별도로 대조한다. 인프라가 현재 DB의 적용 이력과 보고서의 이력 해시를 다시 비교한다. 생산 시도나 번들을 입증할 수 없으면 인계를 보류한다. PR, 다른 실행, 실패·취소한 생산 시도, 누락·만료된 자료, 미실행 결과는 제외한다.

예를 들어 1차 생산이 성공하고 발행이 일부 실패한 뒤 2차에 발행만 성공하면 1차 보고서와 2차 발행 결과를 연결한다. 반면 1차 생산 실패와 번들 업로드 생략이 확인돼 2차 재생산에 성공했다면 2차 보고서를 사용한다. 발행만 재시도할 때는 보고서를 복사하거나 다시 만들지 않는다.

#### 실패 시험 조사와 기대값 변경

JSON v1의 `tests` 집계는 유지한다. 각 모듈·기준 SHA별 `failedTests`에는 실패·오류 시험의 `classname`과 `name`을 최대 10건, 각 120자까지 남기며 `omittedFailedTests`에는 초과 건수를 기록한다. 예전 보고서에는 두 필드가 없을 수 있다. Step Summary에서도 같은 목록을 확인할 수 있다. 동적 인자·예외 본문·로그는 제외하고 식별할 수 없는 값은 `unknown`으로 표시한다.

1. 서비스 담당자와 인프라 검토자가 기준 이미지 digest와 SHA, 후보 SHA, 적용 SQL의 파일 해시 및 Flyway 체크섬, 실패 시험과 기대값 차이를 PR 검토 기록에 남긴다. 먼저 적용 이력 불일치, 기동 실패, 실제 읽기·쓰기 오류를 조사한다.
2. 예를 들어 `ck_phone_challenge_purpose`가 `SOCIAL`을 새로 허용하면 과거의 거절 시험이 실패할 수 있다. 격리된 DB에 같은 SQL을 적용하고 구버전이 새 값을 읽어 처리하는지, 기존 값을 정상적으로 쓰는지 각각 검증한다. 결과와 검토 근거를 남긴다. 변환 오류·데이터 손실 위험이 있거나 재현과 대조가 불충분하면 진행을 멈춘다.
3. 기대값만 달라져도 현행 CI는 실패 상태를 유지한다. 미배포 변경을 재설계하거나 새 값 사용을 후속 배포로 분리한다. 필요하면 기존 스키마에서도 동작하는 준비 버전을 먼저 정상 배포한 뒤 갱신된 기준으로 재검증한다. 이미 병합한 SQL과 이전 시험은 수정하지 않는다. 영향을 받는 모든 기준 SHA의 통합 시험, 이력 비교와 전체 빌드를 다시 실행해 성공한 뒤 진행한다.
4. 기대값 차이에 대한 별도 예외 승인 제도는 향후 협의 사항이다. 현재 수동 검토는 원인 분류와 수정 방향 결정에 사용한다. 시험 제외·성공 간주·강제 발행 경로는 없다.
