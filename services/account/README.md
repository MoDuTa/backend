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

## 시민 가입 생년월일 대조 키

API-ACC-04 전화번호 회원가입을 배포하기 전에 Vault에 `moduta.account.protection.birth-date.version`과 해당 버전의 `moduta.account.protection.birth-date.keys.<버전>`을 등록합니다. 키는 다른 용도와 구분한 임의의 32바이트를 Base64로 인코딩합니다. 교체할 때는 이전 버전으로 만든 대조값을 쓰는 동안 해당 키도 유지합니다. 필요한 키가 없으면 가입을 처리하지 않고 `ACC_TEMPORARY_UNAVAILABLE`로 응답합니다.
