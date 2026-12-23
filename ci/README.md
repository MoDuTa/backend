# 백엔드 서비스 이미지 검증과 발행

## 로컬 검증

중앙 12종은 gateway, account, tenant, policy, notification, billing, payment, settlement, mileage, statistics, simulator, rental-central이다. 지역 7종은 rental-regional, station, bike, integration, field-ops, report, prediction이다. 서울·대전은 지역 이미지를 재사용하므로 배포 단위 26개에 이미지 19종을 쓴다. 두 rental은 따로 빌드한다. common 8개와 build-logic은 빌드 의존성이며 Flyway 전용 이미지를 추가하지 않는다.

JDK 21과 Docker를 준비한다. PR의 Flyway 비교는 병합 결과의 첫 부모를 기준으로 하고 두 번째 부모와 PR HEAD를 대조한다. main Push는 이벤트의 이전 SHA와 비교한다. 격리된 사본에서 `./gradlew spotlessApply check`를 먼저 실행해 개발 중인 파일의 포맷을 보존한다.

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

## 재시도와 인계

- [발행 코드](ecr.py)는 승인된 부분집합만 한 실행의 불변 아티팩트로 전달받는다. 아티팩트 ID, 인덱스 digest, 실행 ID와 승인 범위, 체크아웃 SHA, 레이어를 재검증한 뒤 전용 Job에서 OIDC로 인증한다. 계정이 다르면 ECR에 접근하지 않는다. 장기 키와 배포 권한은 필요 없다.
- 태그는 main의 소문자 40자리 커밋 SHA만 허용한다. BatchGetImage의 명확한 ImageNotFound만 새로 올린다. 동일 매니페스트면 생략하고, 다른 digest 또는 조회 오류면 중단한다. Skopeo는 임시 로그인 파일과 --preserve-digests를 사용한다. 동시 발행과 복사 오류도 재조회 결과가 정확히 일치해야 성공한다.
- 일부 실패 시 요약에서 대상별 결과를 확인하고 보존 기간 1일 안에 같은 실행의 실패한 Job만 재시도한다. 설정 변경·만료 시 승인 범위와 산출물을 재검토한다. 기존 SHA 태그를 삭제하거나 덮어쓰지 않는다. 충돌 시 원인을 확인하고 필요한 수정은 새 커밋에서 검증한다.
- 인계 시 서비스별 전체 SHA, 저장소 URI, 검증된 digest와 이전 승인 digest를 함께 기록한다. 롤백은 운영 담당자가 이전 승인 URI@digest를 확인해 별도 절차로 수행한다. 이 작업은 GitOps PR이나 배포를 만들지 않는다. 권한 회수 시 스위치를 끄고 진행 중인 작업과 세션을 확인한 다음 대상 요청과 인프라 권한을 회수한다.
- 실제 OIDC 발급, STS 역할 획득, ECR 허용·거부와 동시 발행은 AWS 사용 승인 후 별도로 검증한다.
