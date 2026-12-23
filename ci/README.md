# 백엔드 서비스 이미지 검증과 발행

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
