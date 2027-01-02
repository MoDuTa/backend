SET LOCAL lock_timeout = '5s';

-- F-ACC-09·26, D-ACC-38·51. 최초 결과와 각 지역에 실제로 보낸 참조만 보존한다.
CREATE TABLE withdrawal_result_replay (
  withdrawal_id varchar(40) NOT NULL,
  event_type varchar(60) NOT NULL,
  occurred_at timestamptz NOT NULL,
  payload jsonb NOT NULL,
  last_round integer NOT NULL DEFAULT 0,
  next_replay_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_withdrawal_result_replay PRIMARY KEY (withdrawal_id),
  CONSTRAINT fk_withdrawal_result_replay_request FOREIGN KEY (withdrawal_id) REFERENCES withdrawal_request (withdrawal_id) ON DELETE RESTRICT,
  CONSTRAINT ck_withdrawal_result_replay_payload CHECK (
    jsonb_typeof(payload)='object' AND (payload->>'withdrawalRequestId') IS NOT DISTINCT FROM withdrawal_id
    AND coalesce(payload->>'userId','')<>''
    AND ((event_type='EV-ACC-03' AND payload - 'userId' - 'withdrawalRequestId'='{}'::jsonb)
      OR (event_type='EV-ACC-04' AND (payload->>'confirmedAt')::timestamptz IS NOT DISTINCT FROM occurred_at
          AND payload - 'userId' - 'withdrawalRequestId' - 'confirmedAt'='{}'::jsonb))),
  CONSTRAINT ck_withdrawal_result_replay_round CHECK (
    last_round BETWEEN 0 AND 9 AND (last_round=9)=(next_replay_at IS NULL))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON withdrawal_result_replay FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE withdrawal_result_replay IS '탈퇴 결과 자동 재전송 원본과 진행 회차 · F-ACC-09·26 · D-ACC-38';
COMMENT ON COLUMN withdrawal_result_replay.withdrawal_id IS '탈퇴 요청 번호';
COMMENT ON COLUMN withdrawal_result_replay.event_type IS '최초 결과 종류. 원복 EV-ACC-03, 확정 EV-ACC-04';
COMMENT ON COLUMN withdrawal_result_replay.occurred_at IS '최초 원복 또는 확정 시각';
COMMENT ON COLUMN withdrawal_result_replay.payload IS '최초 공통 통지 본문. 지역 참조 제외';
COMMENT ON COLUMN withdrawal_result_replay.last_round IS '마지막으로 아웃박스에 넣은 회차. 최초 0, 종료 9';
COMMENT ON COLUMN withdrawal_result_replay.next_replay_at IS '다음 재전송 시각. 종료 시 NULL';
COMMENT ON COLUMN withdrawal_result_replay.created_at IS '생성 시각';
COMMENT ON COLUMN withdrawal_result_replay.updated_at IS '최종 변경 시각';
-- D-ACC-38 · 도래한 회차만 순서대로 조회
CREATE INDEX ix_withdrawal_result_replay_due ON withdrawal_result_replay (next_replay_at, withdrawal_id)
  WHERE next_replay_at IS NOT NULL;

CREATE TABLE withdrawal_replay_region (
  withdrawal_id varchar(40) NOT NULL,
  tenant_id varchar(3) NOT NULL,
  account_request_ids jsonb NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_withdrawal_replay_region PRIMARY KEY (withdrawal_id, tenant_id),
  CONSTRAINT fk_withdrawal_replay_region_result FOREIGN KEY (withdrawal_id) REFERENCES withdrawal_result_replay (withdrawal_id) ON DELETE RESTRICT,
  CONSTRAINT ck_withdrawal_replay_region_tenant CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_withdrawal_replay_region_refs CHECK (jsonb_typeof(account_request_ids)='array' AND jsonb_array_length(account_request_ids)>0)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON withdrawal_replay_region FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE withdrawal_replay_region IS '탈퇴 확정 자동 재전송의 최초 지역별 대상 · F-ACC-09·26 · D-ACC-51';
COMMENT ON COLUMN withdrawal_replay_region.withdrawal_id IS '탈퇴 요청 번호';
COMMENT ON COLUMN withdrawal_replay_region.tenant_id IS '최초 확정 통지를 받은 지자체 번호';
COMMENT ON COLUMN withdrawal_replay_region.account_request_ids IS '해당 지역의 최초 계정 요청 번호 목록과 순서';
COMMENT ON COLUMN withdrawal_replay_region.created_at IS '생성 시각';
COMMENT ON COLUMN withdrawal_replay_region.updated_at IS '최종 변경 시각';
