# 첫 거치 스캔 스크립트

가상 자전거는 대여소에 놓기만 하면 rental에서 '미배치'라 대여할 수 없다. 이 스크립트가 배송기사 계정으로 거치 스캔(API-FOP-27, `FIRST_DOCK`)을 자전거마다 불러 '대기'로 바꾼다. 시연과 부하 시험을 준비할 때 쓴다([Simulator 기능명세서](../../docs/simulator/Simulator_기능명세서.md) D-SIM-13, F-SIM-02 P1).

```bash
read -rs MODUTA_ROOT_PASSWORD && read -rs MODUTA_DRIVER_PASSWORD && export MODUTA_ROOT_PASSWORD MODUTA_DRIVER_PASSWORD
export MODUTA_ROOT_LOGIN_ID=root MODUTA_DRIVER_LOGIN_ID=drv_001_0001
python3 -B scripts/first-dock/first_dock.py 001 --url https://<주소>/api --max 25
```

Python 3.9 이상이면 되고 설치할 것은 없다. 지자체 하나씩 실행한다.

| 인자 | 뜻 |
|---|---|
| 지자체 번호 | 필수. 예: `001` |
| `--url` | Gateway 주소. `/api`까지 적는다. 기본은 로컬(`http://localhost:8080/api`). 비밀번호를 보내므로 이 PC가 아니면 https만 받는다 |
| `--max` | 스캔할 최대 대수. 자전거 번호순으로 앞에서부터 고른다. 없으면 전체 |

| 환경 변수 | 값 |
|---|---|
| `MODUTA_ROOT_LOGIN_ID`, `MODUTA_ROOT_PASSWORD` | 가상 단말 목록을 조회할 ROOT 계정 |
| `MODUTA_DRIVER_LOGIN_ID`, `MODUTA_DRIVER_PASSWORD` | 그 지자체의 배송기사 계정 |

비밀번호와 토큰은 파일과 출력에 남기지 않는다. 비밀번호를 명령 줄에 직접 적으면 셸 기록에 남으므로 위처럼 입력받는다.

로컬에서 실행하려면 Gateway, account, simulator와 그 지자체의 field-ops, rental을 띄운다. 로그인이 되려면 Gateway에 `moduta.gateway.limit-key`, account에 `moduta.account.signing`(서명 키)이 있어야 한다. 둘 다 `local/`에는 없으므로 직접 만들어 넣는다. 첫째가 없으면 로그인이 503 `GWY_LIMIT_UNAVAILABLE`이다.

## 실행하기 전에

- **배송기사 계정은 이 스크립트 전용으로 둔다.** 끝나면 업무를 종료하고, 그때 그 계정에 남은 예정 방문이 취소된다. 이미 업무 중이면 그 업무를 이어받아 종료한다.
- 두 계정 모두 임시 비밀번호의 최초 변경을 마쳐야 한다.
- 계정마다 세션이 하나라서, 실행하면 같은 계정으로 로그인한 콘솔과 앱은 로그아웃된다. 실행하는 동안 그 배송기사 계정으로 로그인하면 스크립트가 멈춘다.
- 자전거를 대여소에 놓는다(API-SIM-03·04). 대여소에 있고 잠긴 자전거만 스캔한다. 목록은 처음에 한 번 읽으므로 실행하는 동안 자전거를 옮기지 않는다.
- 업무를 시작할 수 있어야 한다. 아니면 아래 코드를 보여 주고 멈춘다.

| 오류 코드 | 준비할 것 |
|---|---|
| `FOP_TENANT_NOT_OPERATING` | 지자체가 준비나 활성 상태 |
| `FOP_CENTER_NOT_ASSIGNED` | 배송기사 계정에 소속 센터 배정(API-FOP-06) |
| `FOP_DEPARTURE_TIME_NOT_CONFIGURED` | 재배치 출발 시간을 1개 이상 저장(API-FOP-42) |
| `FOP_BEFORE_DEPARTURE_TIME` | 지금보다 이른 시각을 출발 시간 목록에 추가(API-FOP-42, FieldOps D-FOP-37). 업무를 시작한 뒤 되돌려도 된다 |

## 결과

모두 성공하고 업무도 종료했으면 0, 아니면 1로 끝난다.

| 구분 | 뜻 | 할 일 |
|---|---|---|
| 성공 | `CONFIRMED`. 대기로 바뀜 | 없음 |
| 실패 | 거절됨. 자전거마다 사유를 보여 준다 | 사유를 해결하고 다시 실행 |
| 확인 필요 `STATE_MISMATCH` | 미배치가 아님. 이미 대기인지, 대여 중인지는 응답으로 구별할 수 없다 | 다시 실행한 것이면 앞에서 성공한 자전거다. 아니면 관리자 웹의 자전거 목록(API-RNT-15)에서 이용 상태를 확인 |
| 확인 필요 `결과를 받지 못함` | 같은 `scanId`로 여섯 번까지 다시 물어도 결과를 모르거나, 묻기 전에 멈춤. 마지막 응답을 함께 보여 준다 | rental과 field-ops를 확인하고 다시 실행 |
| 보내지 않음 | 도중에 멈춰 보내지 않음 | 다시 실행 |

- 중간에 멈췄으면 같은 명령으로 다시 실행한다. 남은 자전거를 스캔하고, 이미 대기인 자전거는 `STATE_MISMATCH`로 나온다. 그래서 다시 실행하면 모두 대기가 됐어도 1로 끝난다.
- 스캔 중에 `Ctrl+C`를 한 번 누르면 스캔을 멈추고 업무를 종료한 뒤 그때까지의 결과를 보여 준다.
- 업무가 시작됐는지 모르거나 종료하지 못했으면 그렇게 알린다. 업무 중으로 두면 자동 배차가 이 계정에 작업을 배정할 수 있으므로 다시 실행해 종료한다.
- 다섯 대를 이어서 결과를 받지 못하면 장애로 보고 남은 자전거는 보내지 않는다. 결과를 모르는 것은 10초마다 다시 묻고, rental이 답하지 않으면 몇 분 걸린다.
- `STATION_NOT_OPERATING`과 `DEVICE_UNLINKED`는 rental의 사본이 늦은 것일 수 있다. 거절할 때 rental이 그 사본을 다시 맞추므로(F-RNT-24 E3·E9) 잠시 뒤 다시 실행한다.
- 한 대씩 차례로 1초에 5건 이하로 보낸다. 25대면 10초 안팎이다.

## 시험

```bash
python3 -B -m unittest discover -s scripts/first-dock -p 'test_*.py'
```
