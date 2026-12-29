# 모두타 회원 이관 실행 계획과 대조 보고서

**담당** 최환우 · Integration · **작성일** 2026.12.19 · **개정** 2026.12.20(이관 방식 단일화), 2026.12.22(계정 사전 등록과 첫 로그인 뒤 권리 반영), 2026.12.23(등록 뒤 정정·기한 점검 보완), 2026.12.28(시험 회원 준비와 운영 이관 시작 조건 구분) · **진행 상태** 가상 자료 검산 완료, 서비스 통합 시험 전

[기능명세서](Integration_기능명세서.md) · [원본 매핑표](Integration_원본매핑.md) · [API 명세서](Integration_API명세서.md) · [ERD](Integration_ERD.md) · [대조 결과](#itg-run-report) · [가상 자료 생성기](#itg-rehearse)

> **가상 회원 6,622명 중 종료 확정본의 6,545명을 모두 계정에 등록했고, 권리 자료 대조를 완료한 4,345명(첫 로그인 완료 4,301명 + 기존 정상 계정 연결 44명)을 확인했다.** 기존 기관이 거부·철회·탈퇴로 뺀 회원은 77명이다. 개시 뒤 3년 동안 첫 로그인을 하지 않은 2,200명의 보관 자료는 파기했다. 이 수치는 로컬 모의 결과로, 실제 기관 자료 수신이나 운영 서비스 저장을 검증한 수치는 아니다.

## 1. 회원 이관 방식

이관 방식은 **하나**다. 지자체가 방식을 고르지 않고, 회원의 수락 여부나 그 시각 열과 방식 설정도 두지 않는다. 이 설계는 기존 기관과 모두타의 관계가 영업양도에 해당한다는 전제다. 실제 회원 자료를 받기 전에 그 관계와 개인정보 이전 근거, 개별 통지 필요 여부를 확인한다. 3년 보관은 법정 보관기간으로 확정한 값이 아니라 설계·시연 가정이며 실제 적용 전 개인정보 담당자와 자료별 보관·파기 기준을 확인한다.

| 누가 | 언제 | 할 일 |
| --- | --- | --- |
| 기존 기관 | 종료 전 | 회원에게 운영 주체가 모두타로 바뀌고 회원 정보가 이전된다는 것과 원하지 않을 때의 거부 방법, 거부 마감일을 알린다. |
| 기존 기관 | 거부 마감일(종료 7일 전(안)) 직후 | 거부한 회원을 뺀 실제 준비본과 **마감 명단**, 마감 집계를 제공한다. 준비본의 제공 가능일은 기관과 확인한다. |
| Integration | 지자체 준비 상태 · 운영 이관은 [지역별 통지 검증](#itg-region-check) 완료 후 | 마감 명단 전원을 검사하고 통과한 회원만 Account에 미리 등록한다. 종료일과 지자체 활성을 기다리지 않는다. |
| 기존 기관 | 거래 마감(종료일 22:00(안)) 뒤 | 그 뒤 거부·철회·탈퇴한 회원과 그 회원의 이용권·대여·지갑 자료를 뺀 **종료 확정본**, 마감 집계, 빠진 회원의 사유 목록을 제공한다. |
| Integration | 거래 마감 뒤, 개시 전 | 마감 뒤 가입한 회원을 추가 등록하고, 등록한 뒤 빠진 회원을 종료 요청으로 닫고, 권리 자료의 최종본을 검증해 보관한다. |
| Tenant | 이관 준비 완료 뒤 | 중앙 MASTER가 요청을 수락한 시각에 서비스를 개시한다. 목표는 거래 마감 다음 날 04:00(안)이고 준비가 끝나지 않으면 미룬다. |
| Integration | 개시 뒤 | 정상 계정에 바로 연결됐거나 첫 로그인을 마친 회원의 권리 자료를 활성 상태에서만 보낸다. 3년이 되면 파기 전에 Account에 미로그인 여부를 확인한다. |

기존 기관이 접수하는 동안에는 그 기관에서 거부와 철회를 받는다. 기존 기관은 이전 거부를 접수한 뒤에는 취소할 수 없다고 미리 안내하고 정정본 제출 전 거부 기록과 대조해 거부자를 제외한다. 거부 마감까지 접수된 이전 거부는 마감 집계로 인원수만 받아 개인별로 판별하지 않는다. 마감 명단에 있다가 마감 뒤 거부한 회원은 종료 확정본의 누락 사유 목록에서 `REFUSED`로 확인한다. 마감 뒤 가입하고 거래 종료 전에 거부해 양쪽 명단에 없는 회원은 기존 기관이 제출 전 거부 기록과 대조해 정정본에서도 제외한다. 해당 원천 회원은 사전 검사 보류 등으로 계정 등록 요청이 없었더라도 정정본에 다시 포함되면 등록하지 않는다. 거부하지 않았으나 자료에서 누락된 회원은 정정본으로 받아 마감 집계와 기관 전체 중복 검사를 다시 거쳐 신규 대상으로 처리한다(F-ITG-12 P2). 이미 등록된 뒤 철회·탈퇴 등으로 종료된 원천 회원은 재등록하지 않는다.

전화번호로 찾은 정상 회원과 제공된 이름·생년월일이 모두 일치하면 `LINKED`로 연결한다. 비교할 항목이 있으나 정상 회원이 없거나 가입 중이면 회원번호 없이 `WAITING`으로 접수한다. 전화번호만 있으면 가입 여부와 관계없이 `HELD / PASS_REQUIRED`로 보류한다. 이름은 공백을 지우고 비교한다. 불일치·날짜 오류·프로필 미비·탈퇴 진행 중이면 해당 건만 보류한다. 기관 내 번호 중복은 양쪽 모두 보류한다. Integration은 원문을 읽지 않는다.

**수령 시점** · 거부 마감 전에는 가상 자료로 형식만 확인한다. 실제 회원 자료와 Account 전용 참조는 받지 않는다. 마감 뒤 받은 준비본으로는 계정을 등록하거나 권리 자료를 보내지 않는다.

**신규 회원 안내** · 아래 공통 안내에서 처음 이용하는 회원의 첫 로그인 안내 두 문장은 신규 원천에 한해 다음 문구로 바꾼다. “처음 이용하시면 모두타 회원가입을 진행해 주세요. 이전 자료에 전화번호만 있는 경우에는 가입 후에도 고객센터에서 PASS 본인확인과 기존 권리자 확인이 필요합니다.” 이전 거부는 접수 후 취소할 수 없음을 반드시 함께 안내한다.

**시민 안내 문구(종전 첫 로그인 전 계정 기준, 값·통지 방식 확인 전 초안)**

“[기존 서비스명]의 거래는 [거래 마감 시각]에 끝납니다. 회원 정보는 [모두타 운영 주체 이름]으로 이전될 예정입니다. 이전을 원하지 않으시면 [거부 마감]까지 [기존 기관 접수처]에 신청해 주세요. 이전 거부는 접수한 뒤에는 취소할 수 없습니다. 이전을 거부하지 않으신 분이 마감 뒤 정보 이전을 철회하려면 [접수처]에서 [철회 방법]으로 신청해 주세요. 이미 반영된 이용권·마일리지·대여 이력은 유지됩니다. 전체 삭제를 원하시면 모두타 탈퇴 절차를 이용해 주세요. 모두타 계정이 이미 있으면 기존 계정으로 로그인해 주세요. 처음 이용하시면 서비스 개시 뒤 로그인 화면에서 이관 회원 첫 로그인을 선택해 주세요. 휴대전화 인증과 이름·생년월일 확인을 거쳐 가입에 동의한 뒤 아이디와 비밀번호를 설정하고 로그인하시면 됩니다. 운영 주체의 주소는 [주소], 연락처는 [연락처]입니다. 이관 관련 문의는 [문의처]로 연락해 주세요.”

공고·개별 통지 필요 여부와 법적 근거는 실제 자료 수령 전에 확인한다. 기존 기관의 마감 직후 준비본 제공 가능일, 철회 정정본 제공 기한, 기관 접수 종료 뒤 철회 창구는 미정이다.

## 2. 시연 자료와 기대 결과

- **11개 시험 지역 × 602명**으로 구성했다. 600명은 거부 마감일 전부터 있던 회원이고 2명(601·602)은 거부 마감 뒤에 가입했다. 예시 지역 번호는 [공통 설계](../공통_설계문서.md)와 같이 서울 `001`, 대전 `002`로 둔다. 이 모의 집계와 3장의 지역별 통지 시험은 별도로 진행한다.
- 지역마다 기관 한 곳에 원천 시스템 두 개를 둔다. 회원 1~500번은 `SYS_MAIN`, 501번부터는 `SYS_ARCHIVE`다. 시연 번호는 지역 안에서만 유일하다.
- 종료 확정본의 회원마다 이용권·반납 완료 이력·지갑을 하나씩 배정한다. 실자료에서는 회원마다 항목 수가 다르므로 회원 수로 거래 건수를 추정하지 않는다.
- 전화번호와 이름은 Account 전용 자료(`account_only.csv`)에만 있고 모두 가상 값이다. 지역 회원 자료의 `memberDataRef`는 판마다 새로 부여한 무작위 참조다. 전체 목록과 회원별 객체 구분은 [원본 게시·조회안](Integration_API명세서.md#itg-s3-input)을 따른다. 시연에서는 Account 전용 객체들을 CSV 한 개로 대신한다.
- [따릉이·타슈 매핑표](Integration_원본매핑.md)에서 공개 원본 열과 가상 회원 자료를 분리했다. 비공개 회원·권리 자료는 기관 원본의 열 이름, 단위, 상태 코드와 샘플을 받기 전까지 운영 변환에 쓰지 않는다.

| 시연 번호 | 준비한 상황 | 확인할 결과 |
| --- | --- | --- |
| 599 | 거부 마감일 전에 거부 | 기존 기관이 마감 명단에서 뺀다. 어느 판에도 없어야 한다. |
| 1·501 | 두 원천의 전화번호가 정리 후 같음 | 500명씩 나누기 전에 기관 전체에서 둘 다 찾아 보류한다. 정정판에서 번호를 정정한 뒤 등록한다. |
| 2·4·5 | 원본에 있는 항목이 모두 일치하는 정상 계정이 있음 | 기존 계정에 연결한다. 첫 로그인 대기가 아니므로 개시 직후 권리 자료를 보낸다. |
| 4 | 같은 지역의 사용 중인 이용권이 있음 | 승계 대기로 저장한다. 저장 성공에 한 번 포함하고 신규 매출은 0원이다. |
| 5 | 계정 연결 뒤 탈퇴 접수 | 개시 때 이용권만 미저장으로 남는다. 마일리지와 과거 대여는 처리한다. 같은 탈퇴 요청 취소 후 미저장 이용권만 같은 번호·내용으로 다시 보낸다. |
| 6 | 이미 연결된 소유자와 충돌 | 해당 회원만 보류한다. 정정판에서 충돌 해소 근거를 확인한 뒤 연결하고 바로 권리 자료를 보낸다. |
| 8 | 같은 번호의 계정과 이름이 다름 | 연결하지 않고 해당 회원만 보류한다. 같은 자료로는 다시 보내지 않는다. 기관이 번호를 정정한 정정판에서 정상 회원이 없으면 가입 대기로 접수한다. |
| 3 | 정상 계정에 연결된 뒤 거래 마감 전 철회 | 종료 요청으로 닫는다. 연결 기록만 종료하고 계정은 남는다. |
| 9 | 전화번호 형식 오류로 사전 검사에서 보류된 뒤 기존 서비스 탈퇴 | 계정 요청이 없으므로 종료 요청을 보내지 않고 닫는다. |
| 10 | 이름 불일치로 보류된 뒤 거부 | 종료 요청으로 그 건만 닫는다. |
| 596·597·600 | 종전 첫 로그인 전 계정으로 등록된 뒤 거부·기존 서비스 탈퇴·철회 | 종료 요청으로 닫는다. 첫 로그인 전 계정까지 파기된다. |
| 601·602 | 거부 마감 뒤 가입 | 종료 확정본으로 추가 등록한다. 이미 등록한 회원은 다시 보내지 않는다. |
| 7, 11~400 | 개시 뒤 첫 로그인 | 첫 로그인 완료를 확인한 뒤에만 권리 자료를 보낸다. 7번은 통지를 놓쳐 본인 조회 때의 등록 재확인으로 잇는다. 같은 통지가 다시 와도 한 번만 반영한다. |
| 그 밖의 회원 | 개시 뒤 3년 동안 첫 로그인 없음 | 기한 전 파기와 미로그인 회원의 권리 전송은 모두 0건이다. 시연에서는 대기 상태가 그대로인 경우만 다루고 실제 파기 전 확인은 3장의 추가 시험으로 검증한다. |
| 7 | 이관 완료 후 철회 | 모두타 탈퇴 신청으로 안내한다. 시연은 분기만 확인하고 계정 삭제나 잔액 소멸을 실행하지 않는다. |

**종료 확정본 뒤 철회** · 직전 확정본을 참조한 정정본과 빠진 회원 사유 목록의 `REVOKED`를 확인한다. 추가 전송과 재시도를 중단하고 예약을 취소한다. 미전송 본문은 파기하고 이관 건을 처리 종료(`WITHDRAWN`)로 닫는다. 이미 보낸 요청은 기존 번호로 결과만 대조한다. 반영된 이용권·마일리지·대여 이력은 유지하고 전체 삭제 요청은 모두타 탈퇴로 안내한다.

## 3. 실행 순서와 단계별 통과 조건

<a id="itg-region-check"></a>

**시험 회원 준비와 운영 이관 시작 조건** · [Account 시험 절차](../account/Account_API명세서.md#acc-region-topics) · [지역별 이관 통지](Integration_API명세서.md#itg-region-topics)

**1단계 · 격리된 시험 환경에서 가상 회원 준비**

운영 DB·토픽·인증 정보와 분리된 환경에서 가상 회원만 사용한다. 이때 만든 계정과 통지는 아래 이관 건수와 권리 대조 결과에 포함하지 않는다.

1. 서울(`001`)과 대전(`002`)이 모두 준비 상태일 때 지역별로 [API-ACC-61 사전 검사](../account/Account_API명세서.md#api-acc-61)를 거쳐 [API-ACC-62 등록](../account/Account_API명세서.md#api-acc-62)을 요청한다. 가상 회원마다 두 지역의 계정 요청 번호를 구분한다. 이미 연결한 건은 같은 모두타 회원번호인지, 가입 대기 건은 두 지역 모두 회원번호 없이 `WAITING`인지 확인한다.
2. 두 지역에서 최초 활성 적용 확정(EV-TNT-02, `changeType = APPLY`, `operationStatus = ACTIVE`)을 반영해 각각의 서비스 개시 시각을 기록한다.
3. 아래 네 시나리오는 서로 다른 가상 회원으로 시험한다. 각 통지에 수신 지역의 계정 요청 번호만 들어 있는지 확인한다.

| 시나리오 | 확인할 결과 |
| --- | --- |
| 첫 로그인 완료(EV-ACC-12) | 첫 로그인을 마친 회원의 완료 통지가 두 지역에 각각 도착한다. |
| 종전 등록 건의 부분 보류·정정 해제(EV-ACC-13) | 같은 전화번호로 서울에는 이름만, 대전에는 생년월일만 추가한다. 첫 로그인 때 서울 자료만 일치하면 대전 건만 보류되고, 정정 후 그 건의 보류가 풀린다. 지역을 바꿔서도 확인한다. |
| [가입 대기 건 불일치 보류(EV-ACC-14, 안)](../account/Account_API명세서.md#ev-acc-14) | 두 지역에 가입 대기 중인 회원이 가입할 때 서울만 일치하면 서울에는 EV-ACC-12, 대전에는 회원번호 없이 대전의 요청 한 건만 담은 EV-ACC-14가 도착한다. 서울만 연결되고 대전은 해당 요청만 보류한다. 지역을 바꿔서도 확인한다. |
| 탈퇴 확정(EV-ACC-04) | 각 지역이 자기 지역의 이관 건에 대해서만 탈퇴 확정 통지를 받는다. |

신규 계약 시험에서는 전화번호만 있으면 PASS_REQUIRED, 대조할 값은 있으나 정상 회원이 없으면 WAITING으로 둔다. 두 결과 모두 회원번호가 없어도 원본 판과 등록 결과를 대조·저장한 후 S3 원문을 파기하고 요청 번호와 memberDataRef를 유지한다. 가입 또는 증빙 확인 뒤 EV-ACC-12를 중복 수신하거나 누락한 경우와 본인 조회를 통한 복구를 확인한다. 연결 전 권리 전송은 0건이며 개시 후 연결된 원천만 한 번 전송한다.

가입 대기 뒤 불일치는 이름만 다른 경우, 생년월일만 다른 경우, 둘 다 다른 경우(이름 우선)를 나눠 시험한다. 자료 확인 장애 자체로는 통지가 없고 복구 뒤 불일치가 확정될 때만 받는다. 같은 통지 재전송·늦은 `WAITING` 응답 뒤에도 보류 수는 한 번만 늘고, 해당 건의 본인 조회 노출과 권리 전송은 0건이다. 이미 연결·종료된 건에는 늦은 통지를 반영하지 않는다.

등록 응답 전에 EV-ACC-14가 도착한 경우와 통지가 유실된 경우도 시험한다. API-ACC-94 목록에 없어도 지역에 저장한 요청 번호·등록 내용과 새 묶음 키로 [API-ACC-62를 재확인](Integration_API명세서.md#itg-signup-hold)한다. 최초 접수 번호와 원천이 일치한 건만 같은 보류로 복구한다. 신규 등록은 0건이어야 한다. 대조 도중 연결되거나 종료된 건, 원천 참조가 맞지 않는 건은 변경하지 않는다.

- **통지 전체 유실** · EV-ACC-14와 실패 토픽 기록을 모두 생략한다. 본인 조회 없이 F-ITG-09 P2의 [가입 대기 분할 대조](Integration_API명세서.md#itg-signup-hold)에서 기존 요청 번호로 해당 원천만 보류하는지 확인한다.
- **가입 확정 시 원천 자료 확인 장애** · 가입 확정 때 원천을 읽지 못한 뒤 두 차례 연속 `HELD / SOURCE_UNAVAILABLE`을 받는다. 응답의 대기 값이 null이어도 기존 true를 유지해 다음 대조 대상에 남는지 확인한다. 장애 통지·신규 등록·정정 요청·권리 전송은 0건이다. 복구 후 일치한 건은 가입 확정 시각으로 기한을 판단하고, 불일치한 건만 보류한다. EV-ACC-12·14가 재확인 응답보다 먼저 오거나 늦게 와도 결과와 집계는 한 번만 바뀐다.
- **운영 종료** · 연결된 첫 로그인 대기 1명, 미연결 가입 대기 1명, 가입 대기 뒤 이름·생년월일 불일치 각 1명만 있는 범위를 종료한다. 보관 자료 파기와 미전송 종료는 각각 4명, 안내 명단은 1명, 미확정 인계와 계정 인수는 0건이다. 연결된 1명을 제외한 범위에서는 빈 명단을 검증한다. 종료 재실행과 늦은 통지 뒤에도 건수가 같아야 한다.

부분 보류 시험은 아래 축약 시연과 별도로 Account 사전 검사·등록 API에 맞춘 가상 자료로 진행한다. 전화번호만 있는 파일, 이름 또는 생년월일만 추가한 두 파일, 모두 있는 파일과 한 파일에서 선택 값이 다른 회원을 시험한다. 전화번호 열 누락은 파일 보류, 값 누락은 해당 회원만 보류한다. 생년월일 오류·불일치·정상 계정 프로필 누락을 구분하고 정정 뒤 해제 통지와 재확인까지 검증한다.

**2단계 · 배포 대상의 실제 발행·구독·재전송 확인**

먼저 가상 통지가 운영 회원의 조회·저장·파기나 이용권·대여 이력·마일리지 전송으로 이어지지 않도록 격리한다. 격리할 수 없으면 시험 통지를 보내지 않고 운영 이관을 보류한다.

1. 서울·대전과 실제 이관 대상 지자체별로 원본 토픽 두 개가 생성됐는지 확인한다. 배포 대상 Account 두 Pod 각각에서 두 토픽의 발행 목록 등록 여부와 쓰기 권한을 확인하고, 세 종류의 시험 통지를 해당 지역의 지정된 원본 토픽에 실제로 발행해 성공을 확인한다. 지자체를 추가할 때도 해당 지역의 운영 이관을 시작하기 전에 두 Pod에서 이 검증을 반복한다.
2. 서울과 대전의 Integration은 각자 자기 그룹으로 자기 지역 통지만 구독한다. 각 지역의 재전송 계정으로 자기 지역 실패 건을 해당 원본 토픽으로 다시 보내고 같은 지역에서 수신되는지 확인한다.
3. 서울에서 대전으로, 대전에서 서울로 각각 확인한다. 지역 Integration과 재전송 계정 모두 타 지역의 원본·재시도·실패 토픽과 그룹에 접근할 수 없고, 지자체 번호가 없는 기존 공용 이관 통지 토픽도 읽을 수 없어야 한다.

**운영 이관 시작** · 두 단계를 모두 통과해야 운영 회원의 사전 검사와 등록을 시작한다. 한 항목이라도 실패하거나 미확인이면 F-ITG-09 이관 대상 회원 계정 등록·연결과 F-ITG-15 미처리 작업 점검과 자동 복구 모두 운영 회원의 API-ACC-61·62 요청을 각각 0건으로 유지한다. 격리된 환경에서 가상 회원을 준비한 요청은 이 건수에서 제외한다.

| 단계 | 실행할 일 | 다음 단계로 넘어가는 조건 |
| --- | --- | --- |
| 1. 준비 · F-ITG-06 | 기관·원천 식별값, 접근 범위, 거부 마감일, 거래 마감 시각과 매핑 버전을 등록한다. | 모든 원천의 소속·위치·승인 근거가 맞는다. |
| 2. 준비본 · F-ITG-07·08 | 마감 전에는 가상 자료로 형식만 확인한다. 마감 직후 거부자를 뺀 실제 준비본을 받아 비공개 저장소의 완료 목록·열·건수·확인값·번호 대응을 점검한다. 실제 수령 일정과 법적 전제는 사전 확인한다. | 누락 파일과 필수 열 오류가 없다. 준비본으로 등록한 계정·승계 내역은 0건이다. 오류는 위치와 함께 반환한다. |
| 3. 거부 마감 · 마감 명단 검증 · F-ITG-07·08 | 거부 마감일(종료 7일 전(안)) 뒤 마감 명단을 받아 마감 수와 실제 행 수를 맞춘다. | 기관 마감 수 − 기관 제외 수 = 명단 실제 행 수다. 파일 오류는 파일 단위, 값 오류는 회원 단위로 막는다. |
| 4. 준비 상태 사전 등록 · F-ITG-09 | 지자체가 준비 상태이고 [운영 회원 이관 전 검증](#itg-region-check)을 마치면 기관 전체를 API-ACC-61로 사전 검사하고 통과자만 API-ACC-62로 한 번에 최대 500명씩 등록한다. | 지역마다 599명을 검사해 통과한 595명을 500+95명으로 보낸다. 보류 회원의 계정과 모든 회원의 권리 저장이 0건이다. |
| 5. 거래 마감 · 종료 확정본 · F-ITG-07·08·09 | 거래 마감(종료일 22:00(안)) 뒤 종료 확정본을 검증한다. 마감 뒤 가입한 회원을 추가 등록하고, 등록한 뒤 빠진 회원을 API-ACC-93으로 닫고, 이용권·대여·지갑 최종본을 검증해 보관한다. | 마감 명단에만 있고 종료 확정본에 없는 회원이 빠진 회원 사유 목록과 같다. 지역마다 2명을 추가 등록하고 5건을 종료 요청으로, 1건을 요청 없이 닫는다. 권리 저장은 여전히 0건이다. |
| 6. 서비스 개시 · F-ITG-08·16 | Tenant는 최초 활성화 제출·수락 직전에 각각 API-ITG-08을 조회한다. 정책 초안 접수와 관리자 확정을 구분한다. | 제출은 `READY` 또는 `CHECKING`과 `ROSTER_ONLY`(안)의 조합, 수락은 `READY`만 허용한다. 종료 확정본 검증과 등록·종료 요청 결과 수신, 권리 자료 보관이 끝나지 않으면 같은 요청을 대기로 둔다. 개별 보류 결과는 개시를 막지 않는다(D-TNT-54). |
| 7. 연결 확인 뒤 권리 전송 · F-ITG-09·10 | 처음부터 정상 계정에 연결된 회원은 개시 뒤 활성 상태에서 바로 처리한다. 나머지는 EV-ACC-12 또는 본인 조회 때의 API-ACC-94·62로 연결·첫 로그인 완료를 확인한다. 미연결 가입 대기는 일일 분할 대조에서도 연결을 확인할 수 있다. 전송 조건을 충족하면 이용권은 API-BIL-24, 과거 대여는 지역 API-RNT-44, 마일리지는 API-MIL-12에 요청한다. | 원천 기록과 저장 번호가 하나씩 맞는다. 연결 전·첫 로그인 대기 중 권리 저장은 0건이다. 같은 통지나 같은 요청을 다시 받아도 추가 발급·적립이 없다. |
| 8. 정정·복구 · F-ITG-12·15 | 기존 기관의 원본 정정을 새 판으로 받아 기관 전체를 재검사하고 새 대상과 미저장 건만 처리한다. | 정정판 v2에서 지역마다 4명을 등록하고 이용권 1건을 복구한다. 이미 처리한 회원은 다시 보내지 않는다. |
| 9. 대조 · F-ITG-11 | 최신 판을 기준으로 회원과 항목별 결과·수량·금액·보류 내역을 대조한다. 대조가 끝난 임시 본문은 지운다. | 아래 기준을 모두 충족한다. 재처리로 생긴 중복, 설명할 수 없는 차이, 미확인 저장 결과가 있으면 완료로 표시하지 않는다. |
| 10. 기한 점검 · F-ITG-15 | 개시 뒤 3년이 지나면 분할 대조의 그룹 순서와 관계없이 파기 전 확인을 우선한다. 운영 중지 중에도 기존 하루 한 번 파기 작업에서 등록 결과 미확정·첫 로그인 대기·가입 대기 뒤 불일치 보류 건 중 실제로 보낸 요청만 새 묶음 키로 API-ACC-62에서 확인한다. 사전 검사에서만 보류되거나 등록을 요청한 뒤 정정본이 오지 않은 회원도 전 판의 이력과 응답을 대조한다. | 기한 전 파기와 확인 실패 시 파기가 모두 0건이다. 기한 내 미로그인·미등록이 확정된 대상만 파기하고, 기한 내 로그인은 후속 처리로 넘긴다. 같은 입력으로 다시 실행해도 결과가 같다. |

**대상자가 0명일 때** · 처음부터 명단과 확정본에 회원이 없으면 지역에 0건 근거만 남긴다. 이전 판에서라도 계정 사전 검사를 시도했다면 응답 유실·인수 0건도 철거 전 확인 범위에 넣는다. 이 경우 안내 대상이 없으면 빈 명단으로 검증한다.

### 이관 원본 접근 시험(안 · AWS 연동 전)

부록의 `negative_checks`는 가상 자료만 사용한다. 입력 100명 중 오류 1명을 제외한 99명 선별, 원천 시스템·발급 차수·판 불일치, 같은 판의 참조 교환, 원문 제거 후 최초 요청 재확인을 검사한다. 회원별 객체는 `account_only.csv`의 한 행으로, 지역 완료 목록의 대상 건수와 확인값은 `scope.json`으로 대신한다. 시연용 `correction`은 정정 근거가 도착한 회원을 표시하며 API 요청에 포함하지 않는다.

| 조건 | 통과 기준 |
|---|---|
| 자료 준비 작업과 수신자 모두 목록 조회가 거절됨 | 자료 준비 작업은 파일과 완료 목록을 쓰고 게시 기록에서 재통지한다. 지역 Integration과 중앙 Account는 각자 받은 목록과 허용된 객체만 읽는다. |
| 지역 001의 완료 목록에 002 경로, Account 원문, 단말 키, 다른 버전 또는 인코딩된 경로 이탈 문자가 섞임 | 읽기 전에 차단한다. IAM 연결 뒤에는 각 소유 주체가 실제로 읽은 가상 객체를 권한 밖의 주체가 읽지 못하는지 대조한다. 없는 키의 403만으로 통과시키지 않는다. |
| 첫 통지 당시 수신자가 꺼져 있어 거절 기록도 없음 | 수신자가 기동하면 준비 작업이 게시 기록에서 확인 응답이 없는 유효한 목록만 다시 알린다. 이전 판과 만료 건은 제외한다. |
| 같은 판에서 회원 000002와 000004의 지역 참조만 맞바꿈 | Account 전용 자료로 사전 검사한 뒤 등록 시 두 건 모두 HELD / DATA_REF_MISMATCH다. 생성·연결은 0건이다. |
| 자료 준비 작업과 Integration이 모두 재시작하고 같은 통지가 두 번 도착함 | 새 업로드 없이 기한 내 유효한 미접수 자산만 한 번 접수한다. 게시 기록 유실·만료·정정 전 판은 대체 검색하지 않는다. |
| 마감 명단과 종료 확정본에 같은 회원이 등장함 | 판마다 사전 검사 목록과 회원 참조가 다르다. 이전 판의 참조로 등록할 수 없다. 파일 위치만 달라진 기존 회원을 정정 대상으로 세지 않는다. |
| 철회한 회원과 유효한 회원이 한 파일에 있음 | 철회한 회원의 원본 재수집과 전송을 즉시 막는다. 정정판으로 대체한 뒤 구판 파기 결과와 유효한 회원의 대조 결과를 확인한다. |

### 추가 통합 시험(12/22 · 아직 미실행)

| 조건 | 기대 결과 |
|---|---|
| 회원번호를 A→NULL→B로 변경, 권리 요청 존재 | 모두 차단. 종료 후 개인정보 파기는 허용하되 재연결 금지 |
| 검증된 마감 명단 누락 또는 미검증 상태에서 최초 종료 확정본 도착 | 종료 확정본 검증 완료와 회원 등록 모두 0건 |
| 거부자가 취소를 요청한 뒤 생성기가 정정본 작성 | 생성기는 기관 역할로 거부 기록과 대조한다. 거부자와 해당 권리 자료가 파일에 없는지, 해당 회원 등록이 0건인지 확인한다. |
| 거부하지 않은 누락 회원과 등록 후 철회로 종료된 회원이 포함된 정정본을 두 번 제출 | 마감 집계와 기관 전체 중복 검사 후 누락 회원만 한 번 등록한다. 종료된 원천 회원은 재등록하지 않는다. |
| 중복 번호로 가입·번호 변경·복구 거절 | 기존 계정과 이관 상태는 유지한다. 신규 보류와 EV-ACC-13 발행은 0건이다. |
| 마감 명단에서 CREATED·LINKED 각각 성공, 종료 확정본에서 종전 정책의 PHONE_INVALID 보류 복구, 새 종료 확정본으로 정정 | 직전 성공 요청을 previousRequestId로 참조하고 직전 판에서 같은 원천 회원의 보류를 확인한다. 원천 회원을 먼저 잠근 뒤 직전 성공 이력을 유지하며 동시 정정 한 건만 진행한다. 보류가 해제됐거나 다른 회원의 근거면 거절한다. |
| 계정 등록 성공 뒤 API-ACC-93 종료 응답을 다시 수신 | 최초 ACCOUNT 요청의 STORED와 CREATED·LINKED를 유지한다. MEMBER_CLOSE와 회원 행에는 종료 결과를 한 번만 반영한다. |
| 이미 A기관 내역이 있는 시민이 B기관 이관을 인수, 통지 유실 | 화면 응답 전에 항상 API-ACC-94를 한 번 호출한다. 누락·대기 건의 계정 요청 번호가 겹치면 한 건만 남긴다. A·B기관의 대기 건을 섞지 않고 이관 번호와 판이 같은 건만 최대 500명씩 묶어 각각 새 키로 API-ACC-62를 한 번씩 호출한다. 지연·무응답이면 저장 상태로 응답하고 다음 조회 때 재확인한다. |
| API-ACC-62 통신 재시도와 최신 확인 비교 | 같은 전송의 재시도는 같은 묶음 키를 쓴다. 최신 확인·일부 재편성은 새 키를 쓰고 회원별 요청 번호·원천 참조·등록 내용은 유지한다. |
| 미연결 가입 대기 순환·기동 보충 | 최초 접수 후 24시간 미만인 건은 제외하고 24시간부터 계정 요청 번호로 나눈 7개 고정 그룹 중 한국 날짜로 하루 한 그룹을 확인한다. 점검을 이틀 중단한 뒤 두 Pod를 함께 기동한다. 누락 그룹부터 보충하고 이미 확인한 요청은 같은 회차에 다시 처리하지 않는다. 연결·불일치 확정·PASS 대기·철회·종료 건은 호출 0건이다. |
| 정기 대조 500명·501명과 공통 필드 분리 | 같은 지역·그룹에서 원래 등록의 공통 필드 6개가 같은 500명은 1회, 501명은 같은 날 500명과 1명으로 2회 호출한다. 공통 필드를 하나씩 달리해 서로 다른 묶음으로 보내는지 확인한다. 현재 판이 바뀌어도 계속 대상인 회원의 등록 참조와 공통 필드는 최초 요청과 같아야 한다. 누락 그룹을 보충할 때도 일일 인원 상한 없이 당일 그룹 전원을 순차 처리하고, 정기 대조 동시 호출이 지역별 Pod 2개 합산 최대 1건인지 측정한다. 부하 시험 결과에 따라 동시 호출 수를 조정할 수 있다. |
| 기한 직전 첫 로그인, 운영 중지로 최초 전송 지연 | 최초 전송 이력이 없으면 활성 재개 뒤 허용 기간에 한 번만 번호를 발급해 보낸다. |
| 전송 결과 불명, 기한 내 로그인 완료 | 기존 번호로 결과부터 조회한다. 미저장 확정 때만 같은 번호·내용으로 재전송한다. 조회 결과 없음만으로 재전송하지 않는다. |
| 후속 처리 30일(안) 도달 시 미전송·미저장 확정·결과 미확정이 함께 남음 | 전송 0건, ROOT 경보는 원인별 1회다. 결과 미확정만 기존 번호로 조회한다. 저장이 확인되면 대조한 임시 본문을 파기한다. 경보에 따른 자동 완료·기한 만료 파기는 0건이다. |
| 후속 처리 중 운영 종료 | 남은 기간과 무관하게 권리 전송을 멈추고 기존 요청의 결과 조회·인계만 한다. |
| 보관 기한 도달 시 모든 판의 등록 요청이 미전송이거나, 이전 전송 후 정정 요청만 미전송 | 전 판 미전송이 확인되면 새 키 발급·Account 호출 없이 예약과 요청을 닫고 파기한다. 이전 전송 이력이 있으면 해당 결과부터 확인하고 불분명하면 파기를 미룬다. |
| 사전 보류로 요청 없음, 등록 요청 시 `firstRequestId`가 null인 `HELD`(`NAME_MISMATCH`·`BIRTH_DATE_MISMATCH`·`BIRTH_DATE_INVALID`·`IDENTITY_INCOMPLETE`) 또는 REJECTED / PHONE_INVALID로 정정본 없이 기한 도달 | 모든 판에서 성공·인수·종료·후속 정정·미확정 이력이 없고, 요청이 있다면 원천 참조·요청 번호·응답 시각까지 확인한 뒤 한 번만 파기한다. 회원번호 누락이나 보류 사유만으로는 파기하지 않는다. |
| 파기 직전 Account 무응답·종전 정책의 HELD / PHONE_INVALID 등 판정 불가·참조 불일치·완료 근거 누락 | 파기를 유예하고 다음 날 새 키로 다시 확인한다. 최초 확인 불가부터 7일(안)을 넘기면 ROOT에 원인별 한 번 알리고 확인을 이어 간다. |
| 종료 확정본 뒤 REVOKED, 일부 저장·일부 미전송 | 반영분 유지·미전송 본문 파기·처리 종료. 미확정 요청은 결과만 대조 |
| 개시 후 첫 로그인 전 철회와 정상 전환·번호 인수가 경합 | API-ACC-93에 `POST_OPEN_REVOKED`로 요청한다. `NOT_FIRST_LOGIN_PENDING`이면 계정을 유지하고 탈퇴를 안내한다. 어느 쪽이 먼저 끝나도 이관 전송은 재개하지 않는다. |
| 회원 일부 입력 오류·보류 전환·기존 이용권 만료 | 입력 오류 분리, 현재 등록·보류 중복 0명, 완료 화면에도 EXPIRED와 원래 만료일 유지 |

**기한 판정(D-ITG-51·58)** · Account의 `firstLoginCompletedAt`(번호 변경 인수는 확정 시각)이 만료보다 이른 경우만 기한 내 완료다. 통지 수신 시각은 쓰지 않는다. 만료와 같거나 더 늦으면 후속 전송을 허용하지 않는다. 처음부터 정상 계정에 바로 연결돼 대기한 적 없는 회원도 전송 자격을 유지한다. 만료 뒤 30일(안)이 되기 전까지 요청 생성 때와 전송 직전에 모두 활성 상태인지 확인한다. 파기 전 결과 확인은 기한 뒤 재시도 금지의 예외다.

**실제 자료 수령 전 확인** · 기한 뒤 30일(안)까지 끝나지 않은 권리는 미전송·미저장 확정·결과 미확정으로 나눠 최종 판정 주체, 구제·인계 증빙, 종료 사유와 원본·대조 근거의 파기 기산점·최장 기한을 정한다([기능명세서 5.2](Integration_기능명세서.md#52-미정)). 확정 전에는 가상 자료로만 검증한다.

<a id="itg-run-report" name="itg-run-report"></a>

## 4. 대조 보고서

### 가상 자료 실행 결과

2026.12.22에 부록의 코드로 검산한 기본 시나리오의 11개 지역 합계다. 각 행은 해당 단계까지의 누적 상태로 단계끼리 더하지 않는다. 회원 완료는 해당 회원의 계정과 모든 승계 항목을 대조한 수다. 이 검산은 3장의 추가 통합 시험을 포함하지 않는다.

| 단계 | 기관 마감 | 기관 제외 | 판 행 수 | 계정 보류 | 기존 연결 | 새 계정 | 첫 로그인 대기 | 첫 로그인 완료 확인 | 종료 요청 | 요청 없이 종료 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1 · 마감 명단 사전 등록 | 6,600 | 11 | 6,589 | 66 | 44 | 6,479 | 6,479 | 0 | 0 | 0 |
| 2 · 종료 확정본(개시 전) | 6,622 | 77 | 6,545 | 44 | 33 | 6,468 | 6,468 | 0 | 55 | 11 |
| 3 · 서비스 개시 | 6,622 | 77 | 6,545 | 44 | 33 | 6,468 | 6,468 | 0 | 55 | 11 |
| 4 · 첫 로그인 | 6,622 | 77 | 6,545 | 44 | 33 | 6,468 | 2,167 | 4,301 | 55 | 11 |
| 5 · 정정판 v2 | 6,622 | 77 | 6,545 | 0 | 44 | 6,501 | 2,200 | 4,301 | 55 | 11 |
| 6 · 개시 뒤 3년 | 6,622 | 77 | 6,545 | 0 | 44 | 6,501 | 0 | 4,301 | 55 | 11 |

| 단계 | 보관 중인 회원 | 이용권 저장 | 그중 승계 대기 | 과거 대여 | 과거 대여 요금 | 지갑 수 | 마일리지 | 승계 매출 | 회원 완료 | 기한 파기 | 미완료 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1 · 마감 명단 사전 등록 | 0 | 0 | 0 | 0 | 0원 | 0 | 0P | 0원 | 0 | 0 | 6,589 |
| 2 · 종료 확정본(개시 전) | 6,545 | 0 | 0 | 0 | 0원 | 0 | 0P | 0원 | 0 | 0 | 6,545 |
| 3 · 서비스 개시 | 6,523 | 22 | 11 | 33 | 38,500원 | 33 | 3,421P | 0원 | 22 | 0 | 6,523 |
| 4 · 첫 로그인 | 2,222 | 4,323 | 11 | 4,334 | 4,769,600원 | 4,334 | 540,793P | 0원 | 4,323 | 0 | 2,222 |
| 5 · 정정판 v2 | 2,200 | 4,345 | 11 | 4,345 | 4,780,600원 | 4,345 | 541,959P | 0원 | 4,345 | 0 | 2,200 |
| 6 · 개시 뒤 3년 | 0 | 4,345 | 11 | 4,345 | 4,780,600원 | 4,345 | 541,959P | 0원 | 4,345 | 2,200 | 0 |

- **마감 명단의 계정 보류 66명**은 전화번호 중복 22명, 이름 불일치 22명, 소유자 충돌 11명, 전화번호 형식 오류 11명이다. 이 가운데 22명(시연 번호 9·10)이 종료 확정본에서 빠져 개시 때의 보류는 44명이다.
- **종료 확정본**은 지역마다 602명 − 7명 = 595명이다. 마감 명단에서 빠진 6명 중 5명을 종료 요청으로, 1명을 요청 없이 닫았고 2명을 추가 등록했다. 개시 전 권리 저장은 0건이다.
- **개시 직후**에는 정상 계정에 연결된 회원 33명의 대여·마일리지와 22명의 이용권만 저장했다. 이용권 11건은 탈퇴 접수 중이라 미저장으로 남았다.
- **첫 로그인 완료 확인 4,301명** 중 11명은 통지를 놓쳐 본인 조회 때의 재확인으로 이었다.
- **정정판 v2**에서 44명을 등록했다. 정상 계정에 연결된 11명은 바로 권리 자료를 보냈고 33명은 첫 로그인 대기로 남았다. 탈퇴 취소된 이용권 11건을 복구했다.
- **개시 뒤 3년**에 첫 로그인 대기 2,200명의 보관 자료를 파기했다. 최종 6,545 = 회원 완료 4,345 + 기한 파기 2,200이다.

### 통과 판정

| 확인 항목 | 통과 기준 |
| --- | --- |
| 선별 | 판마다 기관 마감 수 − 기관 제외 = 실제 행 수다. 실제 행 수 = 선별 통과 + 형식 오류이고 시연의 형식 오류는 0건이다. 마감 명단은 6,600 − 11 = 6,589, 종료 확정본은 6,622 − 77 = 6,545이다. |
| 사전 등록·종료 요청 | 판 행 수 = 계정 보류 + 기존 연결 + 새 계정이다. 마감 명단에서 종료 확정본으로 넘어갈 때 빠진 회원 수 = 빠진 회원 사유 목록 = 종료 요청 + 요청 없이 종료다. 개시 전 권리 저장은 0건이다. |
| 첫 로그인 뒤 권리 | 권리 저장 회원은 정상 계정 연결 회원과 첫 로그인 완료 확인 회원뿐이다. 첫 로그인 대기 회원, 종료 요청으로 닫은 회원, 보류 회원의 권리 저장은 0건이다. 종류별 처리 대상 수 = 반영 확인 + 사전 제외 + 대기 + 재시도 대기 + 보류 + 처리 종료. 원천별로 누락·중복·다른 소유자 저장이 0건이다. |
| 금액·포인트 | 원본별 대여 요금과 반환된 KRW 금액 차이가 0원이다. 이전 요금은 신규 매출에 넣지 않는다. 지갑별 최초 환산액과 확정 정정 차액의 합이 실제 반영액과 일치하고 차이가 0P다. 합계가 같아도 회원별 값이 바뀌면 실패한다. |
| 보류 목록 | 지역·단계·파일·헤더 포함 행·항목·사유·다음 조치를 남긴다. 실제 연동 시험에서는 예외 또는 요청 번호와 재확인 결과도 연결한다. 전화번호·이름·생년월일 원문은 보고서에 넣지 않는다. |
| 완료 | 이 시연의 최종 검산은 판 행 수 = 회원 완료 + 기한 파기이며, 원인 불명과 중복 저장이 각각 0건이어야 한다. 실제 운영에서는 철회 등 다른 사유로 종료한 건을 사유별로 구분한다. 확인 유예·후속 처리 중인 건과 미확정 결과는 완료로 세지 않는다. |

## 5. 작업 일정

| 날짜 | 산출물 | 상태와 완료 조건 |
| --- | --- | --- |
| 2026.12.19 | 가상 자료 생성기, 공개 자료 매핑표, 모의 대조 보고서 | **로컬 완료** · 두 방식, 최초 확정본과 정정판 2개, 동일 판 반복 검산 |
| 2026.12.22 | 사전 등록·첫 로그인 뒤 권리 반영 순서의 가상 자료 생성기와 모의 대조 보고서 | **로컬 완료** · 마감 명단, 종료 확정본, 개시, 첫 로그인, 정정판, 3년 파기와 같은 입력의 반복 검산 |
| 2026.12.22 | 기관별 원본 규격 검토표 | **목표** · 비공개 샘플 수급 여부와 우선 확인할 열·단위·상태 코드를 기록한다. 원본이 없으면 미검증으로 남긴다. |
| 2026.12.28 | 서비스 연동 시험 입력과 기대 응답 | **목표** · 각 수신 API의 필수 필드, 500명 분할, 대상 0명, 철회·정정과 응답 유실 사례를 준비한다. |
| 2027.01.05 | 시험 환경 1차 실행 | **목표** · 수신 서비스가 준비되면 준비본부터 실제 저장까지 실행하고 원본별 결과를 대조한다. 준비되지 않은 구간은 미실행으로 표시한다. |
| 2027.01.08 | 통합 시험 결과서 | **제안 마감** · 정정 및 재시도 후 원본·응답·저장 내역 차이, 보류 목록과 미실행 구간을 기록한다. |

12월 22일 이후 일정은 팀 합의 전 제안이다. 가상 자료에 넣은 거부 마감일(2026.11.26), 거래 마감(2026.12.03 22:00), 서비스 개시(2026.12.04 04:00), 정정일은 시나리오 시각이다.

<a id="itg-rehearse" name="itg-rehearse"></a>

## 부록. 가상 자료와 보고서 다시 만들기

아래 생성·첫 로그인 시연은 종전 계정의 회귀 시험용이다. 신규 가입 대기·PASS 보류의 기대 결과는 2장의 신규 계약 시험을 따른다.

이 코드는 12월 22일 기본 시연을 재현한다. 기한 뒤 전송을 하지 않는 입력과 기한까지 로그인하지 않은 회원만 다룬다. 파기 전 Account 재확인, 기한 뒤 30일(안) 처리, 정정본 철회 등 추가 시험의 판정에는 3장의 기준을 쓴다.

1. 빈 폴더에서 아래 코드를 `rehearse.py`로 저장한다. Python 3.9 이상에서 추가 패키지 없이 실행할 수 있다.
2. 해당 폴더에서 `python -B -X utf8 rehearse.py`를 실행한다. 기존 `result` 안의 같은 이름의 시연 파일은 다시 작성된다. 외부 서비스에 연결하지 않는다.
3. `result/reconciliation.csv`의 서울과 대전을 비교하고 `result/holds.csv`에서 단계별 보류 사유를 확인한다. `result/totals.json`의 마지막 단계(`expire`)는 회원 완료 4,345명, 기한 파기 2,200명이다.

`result/input`의 회원·계정·거래·빠진 회원 파일은 이 시연에서만 사용하는 축약 형식이다. 이름이 있는 사례만 모의하며 생년월일과 선택 열 조합은 위의 별도 연동 시험 대상이다. 단계 폴더는 `prep`(준비본), `roster`(마감 명단), `final`(종료 확정본), `v2`(정정판)다. 원본 번호는 텍스트로 읽는다. 코드의 `Account` 클래스는 Account의 판정을 흉내 낸 모의이고 전화번호와 이름은 이 클래스만 읽는다. `result/post_transfer.csv`는 이관 완료 후 회원이 철회를 요청할 때 탈퇴 신청으로 안내하는지 보여 준다.

<details>
<summary>가상 자료 생성기와 대조 코드 펼치기</summary>

```python
"""모두타 전환 리허설. Python 3.9+, 표준 라이브러리, 가상 자료 전용. 외부 접속 없음."""
import csv
import hashlib
import json
import re
from collections import Counter
from datetime import datetime, timedelta
from pathlib import Path
from uuid import uuid4

OUT = Path(__file__).resolve().parent / 'result'
REQUIRED = {'sourceSystemId', 'legacyMemberId', 'issueSeq', 'memberDataRef'}
CITIES = [(f'{i:03}', {1: '서울', 2: '대전'}.get(i, f'가상{i:02}')) for i in range(1, 12)]
# 시나리오 시각. 거부 마감은 종료 7일 전, 거래 마감은 종료일 22:00, 개시는 다음 날 04:00이다.
REFUSAL_DEADLINE = datetime(2026, 11, 26)
TRADE_CLOSED = datetime(2026, 12, 3, 22)
OPENED = TRADE_CLOSED + timedelta(hours=6)
KEEP_UNTIL = OPENED.replace(year=OPENED.year + 3)
# 판마다 기존 기관이 넣는 회원 번호. 599는 거부 마감 전에 거부해 어느 판에도 없다.
ROSTER = set(range(1, 599)) | {600}
DROPPED = {3: 'REVOKED', 9: 'LEGACY_LEFT', 10: 'REFUSED', 596: 'REFUSED', 597: 'LEGACY_LEFT', 600: 'REVOKED'}
FINAL = (ROSTER - set(DROPPED)) | {601, 602}          # 601·602는 거부 마감 뒤 가입
LOGIN = {7} | set(range(11, 401))                     # 개시 뒤 첫 로그인을 마친 회원
STAGES = ('prep', 'roster', 'roster-repeat', 'final', 'final-repeat', 'open', 'login', 'login-repeat',
          'v2', 'v2-repeat', 'keep-check', 'expire', 'expire-repeat')

def key_of(n):
    return f'{n:06d}'

def write(folder, name, rows, fields=None):
    path = folder / name
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open('w', encoding='utf-8-sig', newline='') as file:
        w = csv.DictWriter(file, fieldnames=fields or list(rows[0]))
        w.writeheader()
        w.writerows(rows)

def load(path):
    with path.open(encoding='utf-8-sig', newline='') as file:
        return list(csv.DictReader(file))

def select(row):
    # 방식은 하나다. 기존 기관이 거부·철회·탈퇴 회원을 뺀 판의 전원이 대상이다.
    if not REQUIRED <= row.keys():
        raise ValueError('필수 열 누락')
    return 'ELIGIBLE' if all(row[k] for k in REQUIRED) else 'INVALID'

def phone_of(value):
    digits = re.sub(r'\D', '', value)
    return digits if re.fullmatch(r'010\d{8}', digits) else None

def name_of(value):
    return re.sub(r'\s', '', value)

def origin(row):
    return row['sourceSystemId'], row['legacyMemberId'], row['issueSeq']

def eligible_scope(rows):
    keys = sorted(origin(r) for r in rows if select(r) == 'ELIGIBLE')
    if len(keys) != len(set(keys)):
        raise ValueError('원천 회원 중복')
    data = json.dumps(keys, ensure_ascii=False, separators=(',', ':')).encode('utf-8')
    return len(keys), hashlib.sha256(data).hexdigest()

def account_base(city, version):
    return f's3://moduta-demo-migration-example01/{city}/account/members/ORG01/{version}/B01/'

def make_batch(city, version):
    # 회원 파일, Account 전용 자료(전화번호·이름), 권리 자료, 빠진 회원 사유 목록을 만든다.
    numbers = sorted(ROSTER if version in ('prep', 'roster') else FINAL)
    members, accounts, assets = [], [], []
    for i in numbers:
        key = key_of(i)
        ref = account_base(city, version) + f'records/{uuid4()}.json'
        identity = dict(sourceSystemId='SYS_MAIN' if i <= 500 else 'SYS_ARCHIVE',
                        legacyMemberId=key, issueSeq='01')
        # 시연용 정정 근거. 같은 판의 재통지와 기존 회원의 단순 참조 교체를 구분한다.
        members.append(dict(identity, memberDataRef=ref, correction='Y' if i == 8 and version == 'v2' else 'N'))
        phone = f'010{city}{i:05d}'
        if i == 501 and version != 'v2':
            phone = f' 010-{city}0-0001 '          # 정규화하면 1번과 같은 번호
        if i == 9:
            phone = '02-000-0000'                   # 010 휴대전화가 아님
        if i == 8 and version == 'v2':
            phone = f'010{city}90008'               # 기관이 번호를 정정
        accounts.append(dict(identity, legacyOrgId='ORG01', sourceVersion=version,
                             memberDataRef=ref, phone=phone, name=f'가상 {city}{key}',
                             ownerConflict=int(i == 6 and version != 'v2')))
        assets.append(dict(legacyMemberId=key, legacyPassId=f'PASS_{key}', legacyRentalId=f'RIDE_{key}',
                           legacyWalletId=f'WALLET_{key}', fareKrw=1000 + 100 * (i % 3), balancePoint=100 + i % 50))
    dropped = [dict(sourceSystemId='SYS_MAIN' if i <= 500 else 'SYS_ARCHIVE', legacyMemberId=key_of(i),
                    issueSeq='01', closeReason=r) for i, r in sorted(DROPPED.items())]
    return members, accounts, (assets if version in ('final', 'v2') else []), (dropped if version == 'final' else [])

class Account:
    """Account 모의. 전화번호와 이름은 여기서만 읽는다."""
    def __init__(self, city):
        self.city = city
        self.normal = {f'010{city}{n:05d}': name_of(f'가상 {city}{key_of(n)}') for n in (2, 3, 4, 5, 6)}
        self.normal.update({f'010{city}{n:05d}': '다른이름' for n in (8, 10)})
        self.fixed, self.first_done, self.closed = {}, set(), {}
        self.receipts = {}

    def precheck(self, records, version):
        # 원천 회원과 객체의 대응은 Account 전용 파일에서만 만든다.
        self.records = {}
        self.version = version
        base = account_base(self.city, version)
        assert len(base + 'manifest.json') <= 200
        rows = {}
        for row in records:
            ref, who = row['memberDataRef'], origin(row)
            if (row['legacyOrgId'] != 'ORG01' or row['sourceVersion'] != version
                    or not ref.startswith(base + 'records/') or not ref.endswith('.json')
                    or ref in self.records or who in rows):
                raise ValueError('계정 자료 범위 또는 중복 오류')
            self.records[ref] = row
            rows[who] = row
        phones = {k: phone_of(r['phone']) for k, r in rows.items()}
        seen = Counter(v for v in phones.values() if v)
        out = {}
        for k, v in phones.items():
            if not v:
                out[k] = 'INVALID'
            elif seen[v] > 1:
                out[k] = 'DUPLICATE'
            elif rows[k]['ownerConflict'] == '1':
                out[k] = 'CONFLICT'
        return out

    def register(self, request):
        row = self.records.get(request['memberDataRef'])
        if row is None or request['sourceVersion'] != self.version or origin(row) != origin(request):
            return 'HELD', 'DATA_REF_MISMATCH', None
        key = request['legacyMemberId']
        # 반환: result, reason, isFirstLoginPending. 확정 결과는 고정하고 보류는 다시 판정한다.
        if key in self.closed:
            return 'CLOSED', 'ORG_EXCLUDED', None
        if key not in self.fixed:
            owner = self.normal.get(phone_of(row['phone']))
            if owner is not None and owner != name_of(row['name']):
                self.fixed.setdefault(key + ':held', True)
                return 'HELD', 'NAME_MISMATCH', None
            self.fixed[key] = 'LINKED' if owner else 'CREATED'
        self.receipts.setdefault(key, dict(request))
        return self.recheck(request)

    def recheck(self, request):
        # 시연에서는 한 기관 안에서 회원번호가 유일하다. 최초 요청과 저장 결과만 대조한다.
        key = request['legacyMemberId']
        if self.receipts.get(key) != request:
            return 'HELD', 'REQUEST_CHANGED', None
        return self.fixed[key], None, self.fixed[key] == 'CREATED' and key not in self.first_done

    def close(self, key):
        if key in self.closed:
            return 'CLOSED', self.closed[key]
        if key not in self.fixed and key + ':held' not in self.fixed:
            return 'REJECTED', 'NOT_FOUND'
        kind = self.fixed.get(key)
        self.closed[key] = ('REQUEST_CLOSED' if kind is None else
                            'ACCOUNT_PURGED' if kind == 'CREATED' and key not in self.first_done else 'LINK_CLOSED')
        return 'CLOSED', self.closed[key]

def save_once(book, key, value):
    if key in book and book[key] != value:
        raise ValueError('같은 원본의 값 충돌')
    book.setdefault(key, value)

def reconcile(actual, expected):
    if actual != expected:
        raise ValueError('원본 번호 또는 저장값 불일치')

def may_send(member, now):
    # 권리 자료는 서비스 개시 뒤, 보관 기한 안, 첫 로그인 대기가 아닌 회원 것만 보낸다.
    return OPENED <= now < KEEP_UNTIL and member['pending'] is False and not member['ended']

def on_first_login(reg, key, user_id, source):
    member = reg.get(key)
    if not member or member['userId'] != user_id or member['ended']:
        return 'MISMATCH'
    if member['pending'] is not True:
        return 'IGNORED'                             # 같은 통지가 다시 와도 한 번만 반영
    member.update(pending=False, source=source)
    return 'APPLIED'

def on_revocation(phase):
    return {'BEFORE_ROSTER': '기관이 명단에서 제외', 'BEFORE_CLOSE': '종료 요청',
            'IN_PROGRESS': '전송 중단', 'COMPLETED': '모두타 탈퇴 절차'}[phase]

def run(city, label):
    acct = Account(city)
    reg, held, closes, self_closed = {}, {}, {}, set()   # 계정 결과, 보류 사유, 종료 요청 결과, 요청 없이 닫은 회원
    vault, saved, purged = {}, {}, set()                  # 보관소, 담당 서비스 저장분, 보관 기한 파기
    reports, holds, proofs, digests = [], [], [], {}
    roster_keys, batches, now, withdrawal, asked = set(), [], REFUSAL_DEADLINE, {'000005'}, {}

    def send_rights(key):
        if key not in vault or not may_send(reg[key], now):
            return
        rec = vault[key]
        if key not in withdrawal:                      # 5번은 탈퇴 접수 중이라 이용권만 미저장
            save_once(saved, ('이용권', rec['legacyPassId']), (key, '승계 대기' if key == '000004' else '발급', 0))
        save_once(saved, ('대여', rec['legacyRentalId']), (key, int(rec['fareKrw'])))
        save_once(saved, ('마일리지', rec['legacyWalletId']), (key, int(rec['balancePoint'])))
        if key not in withdrawal:
            del vault[key]                             # 회원별 대조가 끝난 임시 자료는 지운다

    def register(folder, rows):
        # 기관 전체 사전 검사 뒤 문제가 없는 새 회원만 최대 500명씩 등록한다.
        if eligible_scope(rows) != tuple(json.loads((folder / 'scope.json').read_text(encoding='utf-8'))):
            raise ValueError('검사 대상 불일치')
        problems = acct.precheck(load(folder / 'account_only.csv'), folder.name)
        requests = {r['legacyMemberId']: dict({k: r[k] for k in REQUIRED},
                    serviceName=label, sourceVersion=folder.name) for r in rows}
        blocked = {k: problems[origin(r)] for k, r in requests.items() if origin(r) in problems}
        reason = {'INVALID': 'PHONE_INVALID', 'DUPLICATE': 'PHONE_DUPLICATE', 'CONFLICT': 'OWNER_CONFLICT'}
        # 이름 불일치로 보류한 회원은 기관이 자료를 정정했을 때만 다시 보낸다.
        corrected = {r['legacyMemberId'] for r in rows if r['correction'] == 'Y'}
        todo = sorted(k for k in requests if k not in blocked and k not in reg
                      and (k not in asked or (k in corrected and asked[k]['sourceVersion'] != folder.name)))
        sizes = [len(todo[i:i + 500]) for i in range(0, len(todo), 500)]
        assert all(0 < n <= 500 for n in sizes)
        for key in [k for k, v in held.items() if v != 'NAME_MISMATCH']:
            del held[key]
        held.update({k: reason[v] for k, v in blocked.items() if k not in reg})
        for key in todo:
            asked[key] = requests[key]
            held.pop(key, None)
            result, why, pending = acct.register(requests[key])
            if result == 'HELD':
                held[key] = why
            else:
                reg[key] = dict(result=result, userId=f'U{city}{key}', pending=pending, source=None, ended=None)
        return sizes

    for stage in STAGES:
        version = stage.split('-')[0]
        folder = OUT / 'input' / city / version
        if version in ('prep', 'roster', 'final', 'v2'):
            if '-' not in stage:
                members, accounts, assets, dropped = make_batch(city, version)
                write(folder, 'members.csv', members)
                selected = [r for r in accounts if select(r) == 'ELIGIBLE']
                write(folder, 'account_only.csv', selected)
                (folder / 'scope.json').write_text(json.dumps(eligible_scope(selected)), encoding='utf-8')
                if version in ('final', 'v2'):
                    write(folder, 'assets.csv', assets)
                if version == 'final':
                    write(folder, 'dropped.csv', dropped)
            digest = hashlib.sha256(b''.join(p.read_bytes() for p in sorted(folder.glob('*.csv')))).hexdigest()
            assert digests.setdefault(version, digest) == digest
            rows = load(folder / 'members.csv')
            tally = Counter(select(r) for r in rows)
            keys = {r['legacyMemberId'] for r in rows}
            assert len(keys) == len(rows) == tally['ELIGIBLE'] and '000599' not in keys
        before = json.dumps([reg, held, closes, sorted(self_closed), vault, sorted(map(str, saved.items())), sorted(purged)],
                            ensure_ascii=False, sort_keys=True)
        if version == 'prep':
            # 준비본은 형식 확인만 하며 등록과 보관을 하지 않는다.
            assert not reg and not vault and not saved
            continue
        if version == 'roster':
            # 마감 명단: 지자체 준비 상태에서 전원을 미리 등록한다. 권리 자료는 없다.
            closing, excluded = 600, 1
            assert closing - excluded == len(rows) and keys == {key_of(n) for n in ROSTER}
            sizes = register(folder, rows)
            roster_keys = set(keys)
            if '-' not in stage:
                batches = sizes
                assert sizes == [500, 95] and not (folder / 'assets.csv').exists()
        elif version == 'final':
            # 종료 확정본: 추가 등록, 종료 요청, 권리 자료 검증·보관. 끝나야 개시한다.
            now = TRADE_CLOSED
            closing, excluded = 602, 7
            assert closing - excluded == len(rows) and keys == {key_of(n) for n in FINAL}
            gone = {r['legacyMemberId']: r['closeReason'] for r in load(folder / 'dropped.csv')}
            assert set(gone) == roster_keys - keys and all(v in ('REFUSED', 'REVOKED', 'LEGACY_LEFT') for v in gone.values())
            sizes = register(folder, rows)
            for key in sorted(gone):
                if key in asked:
                    result, kind = acct.close(key)          # 등록 때의 계정 요청 번호로 닫는다
                    assert result == 'CLOSED'
                    save_once(closes, key, (gone[key], kind))
                    if key in reg:
                        reg[key]['ended'] = 'MEMBER_CLOSED'
                else:
                    self_closed.add(key)                    # 사전 검사에서만 보류돼 계정 요청이 없음
                held.pop(key, None)
            items = {r['legacyMemberId']: r for r in load(folder / 'assets.csv')}
            assert set(items) == keys
            for key, rec in items.items():
                save_once(vault, key, rec)
            if '-' not in stage:
                batches = sizes
                assert sizes == [2]
            # 준비 완료: 판의 전원이 계정 결과를 받았고 빠진 회원이 모두 닫혔다. 개별 보류는 개시를 막지 않는다.
            assert keys == {k for k in reg if not reg[k]['ended']} | set(held)
            assert set(gone) == set(closes) | self_closed and not saved
        elif version == 'open':
            now = OPENED
            for key in sorted(reg):
                send_rights(key)
            batches = []
        elif version == 'login':
            # 첫 로그인 완료 통지. 7번의 통지는 놓쳐서 본인 조회 때 등록 재확인으로 잇는다.
            now = OPENED + timedelta(days=30)
            acct.first_done |= {key_of(n) for n in LOGIN}
            for n in sorted(LOGIN - {7}):
                key = key_of(n)
                assert on_first_login(reg, key, f'U{city}{key}', 'EVENT') == ('APPLIED' if '-' not in stage else 'IGNORED')
                send_rights(key)
            assert on_first_login(reg, '000011', 'U_OTHER', 'EVENT') == 'MISMATCH'
            assert on_first_login(reg, '000011', f'U{city}000011', 'EVENT') == 'IGNORED'
            assert asked['000007']['sourceVersion'] == 'roster'
            if reg['000007']['pending'] and acct.recheck(asked['000007'])[2] is False:
                assert on_first_login(reg, '000007', f'U{city}000007', 'RECHECK') == 'APPLIED'
            send_rights('000007')
        elif version == 'v2':
            # 개시 뒤 정정판: 번호 정정과 소유자 확인이 끝난 회원을 등록하고 5번의 탈퇴 취소를 반영한다.
            now = OPENED + timedelta(days=40)
            assert keys == {key_of(n) for n in FINAL}
            sizes = register(folder, rows)
            withdrawal.discard('000005')
            for key in sorted(reg):
                send_rights(key)
            if '-' not in stage:
                batches = sizes
                assert sizes == [4]
        elif version in ('keep', 'expire'):
            # 하루 한 번 대조에 얹은 보관 기한 파기. 개시 뒤 3년이 지나야 닫는다.
            now = KEEP_UNTIL - timedelta(days=1) if version == 'keep' else KEEP_UNTIL
            if now >= KEEP_UNTIL:
                for key, member in reg.items():
                    if member['pending'] and not member['ended']:
                        member['ended'] = 'RETENTION_EXPIRED'
                        vault.pop(key, None)
                        purged.add(key)
            batches = []
        after = json.dumps([reg, held, closes, sorted(self_closed), vault, sorted(map(str, saved.items())), sorted(purged)],
                           ensure_ascii=False, sort_keys=True)
        if '-' in stage or version == 'keep':
            assert before == after                       # 같은 입력의 반복과 기한 전 점검은 아무것도 바꾸지 않는다
            continue
        # 선별·등록 로직과 별개로 시나리오의 고정 기댓값에서 회원별 결과를 계산한다.
        linked = {2, 3, 4, 5} if version == 'roster' else {2, 4, 5} | ({6} if version in ('v2', 'expire') else set())
        late = version in ('v2', 'expire')
        hold_now = ({1: 'PHONE_DUPLICATE', 501: 'PHONE_DUPLICATE', 6: 'OWNER_CONFLICT', 8: 'NAME_MISMATCH'} if not late else {})
        if version == 'roster':
            hold_now.update({9: 'PHONE_INVALID', 10: 'NAME_MISMATCH'})
        reconcile({int(k): v for k, v in held.items()}, hold_now)
        live = (ROSTER if version == 'roster' else FINAL) - set(hold_now)
        reconcile({int(k) for k, m in reg.items() if not m['ended'] or m['ended'] == 'RETENTION_EXPIRED'}, live)
        reconcile({int(k) for k, m in reg.items() if m['result'] == 'LINKED' and m['ended'] != 'MEMBER_CLOSED'}, linked)
        senders = set()
        if version not in ('roster', 'final'):
            senders = linked | (LOGIN if version != 'open' else set())
        expected = {}
        for n in senders:
            key = key_of(n)
            if n != 5 or late:
                expected['이용권', 'PASS_' + key] = (key, '승계 대기' if n == 4 else '발급', 0)
            expected['대여', 'RIDE_' + key] = (key, 1000 + n % 3 * 100)
            expected['마일리지', 'WALLET_' + key] = (key, 100 + n % 50)
        reconcile(saved, expected)
        done = senders - ({5} if not late else set())
        waiting = live - senders if version != 'roster' else set()
        reconcile({int(k) for k in purged}, waiting if version == 'expire' else set())
        reconcile({int(k) for k in vault}, set() if version in ('roster', 'expire') else FINAL - done)
        if version != 'roster':
            reconcile({int(k): v for k, v in closes.items()},
                      {3: ('REVOKED', 'LINK_CLOSED'), 10: ('REFUSED', 'REQUEST_CLOSED'), 596: ('REFUSED', 'ACCOUNT_PURGED'),
                       597: ('LEGACY_LEFT', 'ACCOUNT_PURGED'), 600: ('REVOKED', 'ACCOUNT_PURGED')})
            reconcile(self_closed, {'000009'})
        actions = {'PHONE_DUPLICATE': '기관이 두 회원의 전화번호를 정정한 뒤 전체 재검사',
                   'PHONE_INVALID': '기관이 전화번호를 정정한 뒤 전체 재검사',
                   'OWNER_CONFLICT': '기존 소유자와 기관의 원천 참조 확인',
                   'NAME_MISMATCH': '지자체 MASTER가 원본 위치로 기관에 확인',
                   'WITHDRAWAL_PENDING': '같은 탈퇴 요청 취소 후 미저장 이용권만 재시도'}
        exceptions = [(k, '계정', v) for k, v in held.items()]
        if version in ('open', 'login'):
            exceptions.append(('000005', '이용권', 'WITHDRAWAL_PENDING'))
        line = {r['legacyMemberId']: i for i, r in enumerate(rows, 2)}
        for key, kind, why in sorted(exceptions):
            holds.append(dict(지역=city, 단계=version, 파일='members.csv', 행=line[key], 시연번호=int(key), 항목=kind,
                              사유=why, 다음조치=actions[why]))
        if version == 'expire':
            proofs.append(dict(지역=city, 단계='완료 후 철회 분기', 시연번호=7, 기대후속처리=on_revocation('COMPLETED'), 신규이관요청=0))
        passes = [v for k, v in saved.items() if k[0] == '이용권']
        rides = [v for k, v in saved.items() if k[0] == '대여']
        points = [v for k, v in saved.items() if k[0] == '마일리지']
        alive = [m for m in reg.values() if not m['ended'] or m['ended'] == 'RETENTION_EXPIRED']
        assert len(rows) == len(alive) + len(held)
        reports.append(dict(지역=label, 번호=city, 단계=version, 기관마감=closing, 기관제외=excluded, 판행수=len(rows),
            선별=tally['ELIGIBLE'], 형식오류=tally['INVALID'], 계정보류=len(held), 신규묶음='+'.join(map(str, batches)) or '0',
            연결=sum(m['result'] == 'LINKED' for m in alive), 생성=sum(m['result'] == 'CREATED' for m in alive),
            첫로그인대기=sum(m['pending'] is True and not m['ended'] for m in alive),
            첫로그인완료=sum(m['source'] is not None for m in alive), 재확인완료=sum(m['source'] == 'RECHECK' for m in alive),
            종료요청=len(closes), 요청없이종료=len(self_closed), 보관회원=len(vault),
            이용권저장=len(passes), 승계대기=sum(v[1] == '승계 대기' for v in passes), 승계매출원=sum(v[2] for v in passes),
            대여건=len(rides), 대여요금원=sum(v[1] for v in rides), 지갑건=len(points), 포인트P=sum(v[1] for v in points),
            회원완료=len(passes), 기한파기=len(purged), 미완료=len(rows) - len(passes) - len(purged)))
    return reports, holds, proofs

def negative_checks():
    row = dict(sourceSystemId='SYS_MAIN', legacyMemberId='000001', issueSeq='01', memberDataRef='REF')
    assert select(row) == 'ELIGIBLE' and select(dict(row, memberDataRef='')) == 'INVALID'
    assert phone_of(' 010-0010-0001 ') == '01000100001' and phone_of('02-000-0000') is None
    assert name_of(' 가상 001 ') == '가상001'
    member = dict(pending=True, ended=None)
    assert not may_send(member, OPENED)                              # 첫 로그인 대기
    assert not may_send(dict(pending=False, ended=None), TRADE_CLOSED)  # 개시 전
    assert may_send(dict(pending=False, ended=None), OPENED)
    assert not may_send(dict(pending=False, ended=None), KEEP_UNTIL)    # 보관 기한 뒤
    assert not may_send(dict(pending=False, ended='MEMBER_CLOSED'), OPENED)
    assert OPENED - TRADE_CLOSED == timedelta(hours=6) and TRADE_CLOSED.date() - REFUSAL_DEADLINE.date() == timedelta(days=7)
    assert on_revocation('BEFORE_CLOSE') == '종료 요청' and on_revocation('COMPLETED') == '모두타 탈퇴 절차'
    account = Account('001')
    members, records, _, _ = make_batch('001', 'roster')
    # 100명 중 원천 회원번호가 비어 있는 행은 같은 전화번호를 써도 중복 검사에서 빠진다.
    sample = [dict(r) for r in records[:100]]
    sample[0].update(legacyMemberId='', phone=sample[1]['phone'])
    valid = [r for r in sample if select(r) == 'ELIGIBLE']
    assert len(valid) == 99 and eligible_scope(valid) == eligible_scope(members[1:100])
    assert eligible_scope(valid) != eligible_scope(members[:99])
    assert origin(sample[1]) not in account.precheck(valid, 'roster')
    left, right = [dict(r, sourceVersion='roster', serviceName='가상 기관') for r in (members[1], members[3])]
    assert (left['legacyMemberId'], right['legacyMemberId']) == ('000002', '000004')
    left['memberDataRef'], right['memberDataRef'] = right['memberDataRef'], left['memberDataRef']
    problems = account.precheck(records, 'roster')
    for request in (left, right):
        assert origin(request) not in problems
        assert account.register(request) == ('HELD', 'DATA_REF_MISMATCH', None)
    original = dict(left, memberDataRef=right['memberDataRef'])
    for changed in (dict(original, issueSeq='02'), dict(original, sourceSystemId='SYS_ARCHIVE'),
                    dict(original, sourceVersion='final')):
        assert account.register(changed) == ('HELD', 'DATA_REF_MISMATCH', None)
    assert not account.fixed
    assert account.register(original) == ('LINKED', None, False)
    account.records.clear()
    assert account.recheck(original) == ('LINKED', None, False)
    for changed in (dict(original, memberDataRef=left['memberDataRef']), dict(original, serviceName='다른 기관')):
        assert account.recheck(changed) == ('HELD', 'REQUEST_CHANGED', None)
    assert account.close('000777') == ('REJECTED', 'NOT_FOUND')
    saved = {}
    save_once(saved, 'R', (1, 2))
    save_once(saved, 'R', (1, 2))
    assert len(saved) == 1
    # 같은 합계여도 소유 회원이 바뀌면 검산에 실패해야 한다.
    for invalid in (lambda: select({}), lambda: select({k: v for k, v in row.items() if k != 'memberDataRef'}),
                    lambda: save_once({'R': 1}, 'R', 2), lambda: reconcile({'A': 1, 'B': 2}, {'A': 2, 'B': 1})):
        try:
            invalid()
        except ValueError:
            continue
        raise AssertionError('비정상 입력이 통과했습니다.')

if __name__ == '__main__':
    if not __debug__:
        raise RuntimeError('검증을 위해 -O 없이 실행하세요.')
    negative_checks()
    reports, holds, proofs = [], [], []
    for city, label in CITIES:
        r, h, p = run(city, label)
        reports.extend(r)
        holds.extend(h)
        proofs.extend(p)
    write(OUT, 'reconciliation.csv', reports)
    write(OUT, 'holds.csv', holds)
    write(OUT, 'post_transfer.csv', proofs)
    write(OUT, 'settings.csv', [dict(tenantId=c, label=l) for c, l in CITIES])
    summary = {}
    for stage in ('roster', 'final', 'open', 'login', 'v2', 'expire'):
        sample = [r for r in reports if r['단계'] == stage]
        summary[stage] = {k: sum(r[k] for r in sample) for k, v in sample[0].items() if isinstance(v, int)}
        assert summary[stage]['계정보류'] + (11 if stage in ('open', 'login') else 0) == sum(h['단계'] == stage for h in holds)
    assert summary['expire']['회원완료'] + summary['expire']['기한파기'] == summary['expire']['판행수']
    (OUT / 'totals.json').write_text(json.dumps(summary, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print(json.dumps(summary, ensure_ascii=False, indent=2))
```

</details>
