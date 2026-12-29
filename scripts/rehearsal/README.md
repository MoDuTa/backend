# 회원 이관 로컬 모의 검산

Integration 이관실행계획 부록의 가상 11개 지역 시연을 저장소 밖에 매번 새로 생성한다. 실제 기관 자료를 넣지 않는다.

```powershell
$folder = python -B -X utf8 scripts/rehearsal/rehearse.py
python -B -X utf8 scripts/rehearsal/verify.py $folder
```

기본 출력 상위 경로는 임시 폴더다. MODUTA_REHEARSAL_PARENT로 바꿀 수 있다. 생성된 account_only.csv는 가상 Account에서만 읽는 원문 역할을 한다. 게시하거나 커밋하지 않는다.

마감 명단 6,589명과 종료 확정본 6,545명을 대조한다. 만료 시점에는 권리 대조 완료 4,345명과 기한 파기 2,200명이 남는다. 이 모의는 종전 첫 로그인 대기 계정 사례를 포함한다. 실제 Account의 가입 대기와 PASS 보류 처리, 서버 간 통신 및 객체 파기는 검증하지 않는다.
