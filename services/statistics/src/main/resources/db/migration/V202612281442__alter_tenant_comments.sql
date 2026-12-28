-- D-STT-21. F-STT-02 제거와 tenant_active_period.end_date 활성 운영일 잔여 문구를 컬럼 주석에서 정리한다.
COMMENT ON COLUMN tenant_snapshot.tenant_id IS '지자체 번호 [F-STT-01·03·04]';
COMMENT ON COLUMN tenant_snapshot.tenant_name IS '지자체 이름. EV-TNT-01·03으로 받음 [F-STT-01·03]';
COMMENT ON COLUMN tenant_snapshot.current_status IS '적용 확정된 현재 상태. 이름만 먼저 받은 지자체는 NULL [F-STT-01·03]';
COMMENT ON COLUMN tenant_snapshot.history_confirmed_no IS '연속 이력 확인 번호. 등록부터 이 번호까지 tenant_status_history가 끊김 없이 이어지고 활성 기간에 반영됨. 0은 아직 없음 [F-STT-03·04]';
COMMENT ON COLUMN tenant_snapshot.is_listed IS '목록 포함. 한 번이라도 활성이 되면 참이고 다시 끄지 않음(R-STT-05) [F-STT-01·03]';
COMMENT ON COLUMN tenant_snapshot.first_active_date IS '첫 활성일(KST). 이력이 등록부터 이어져 처음 활성을 확인했을 때 채움 [F-STT-03]';

COMMENT ON COLUMN tenant_status_history.tenant_id IS '지자체 번호 [F-STT-03·04]';
COMMENT ON COLUMN tenant_status_history.status IS '적용된 상태 [F-STT-03·04]';
COMMENT ON COLUMN tenant_status_history.applied_at IS '실제 적용 시각. 이 시각의 한국 날짜가 활성 시작일·종료일 [F-STT-03·04]';

COMMENT ON COLUMN tenant_active_period.period_id IS '이력 번호 [F-STT-03]';
COMMENT ON COLUMN tenant_active_period.tenant_id IS '지자체 번호 [F-STT-03]';
COMMENT ON COLUMN tenant_active_period.start_date IS '활성 시작일(KST). 활성으로 바뀐 적용 시각의 날짜 [F-STT-03]';
COMMENT ON COLUMN tenant_active_period.end_date IS '활성 종료일(KST). 운영 중지·종료로 바뀐 적용 시각의 날짜. 지금 활성이면 NULL [F-STT-03]';
