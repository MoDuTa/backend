-- F-TNT-12 정리 확인 · D-TNT-60. 종료 이력 하나에 갱신을 한 번만 선점한다.
CREATE TABLE rental_handover_check (
  history_id bigint NOT NULL,
  attempt_no bigint NOT NULL,
  attempt_started_at timestamptz NOT NULL,
  status varchar(32) NOT NULL,
  rental_checked_at timestamptz,
  verify_round integer,
  is_passed boolean,
  verified_at timestamptz,
  source_count integer,
  received_count integer,
  missing_count integer,
  mismatch_count integer,
  query_results jsonb,
  is_switched boolean,
  switched_at timestamptz,
  invalidated_at timestamptz,
  has_linked_rides boolean,
  has_viewable_rides boolean,
  tenant_id varchar(3) NOT NULL,
  end_applied_no bigint NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_rental_handover_check PRIMARY KEY (history_id),
  CONSTRAINT uq_rental_handover_check_end UNIQUE (tenant_id,end_applied_no),
  CONSTRAINT fk_rental_handover_check_history FOREIGN KEY (history_id) REFERENCES status_history (history_id) ON DELETE RESTRICT,
  CONSTRAINT ck_rental_check_attempt CHECK (attempt_no > 0 AND status IN ('CHECKING','CHECKED','NO_RECORD','MISMATCH','INVALID','FAILED')
    AND (status <> 'CHECKED' OR rental_checked_at IS NOT NULL)),
  CONSTRAINT ck_rental_check_snapshot CHECK (
    (rental_checked_at IS NULL AND num_nonnulls(verify_round,is_passed,verified_at,source_count,received_count,missing_count,
      mismatch_count,query_results,is_switched,switched_at,invalidated_at,has_linked_rides,has_viewable_rides)=0)
    OR (rental_checked_at IS NOT NULL AND num_nulls(verify_round,is_passed,verified_at,source_count,received_count,missing_count,
      mismatch_count,query_results,is_switched,has_linked_rides,has_viewable_rides)=0
      AND verify_round>0 AND verified_at<=rental_checked_at AND least(source_count,received_count,missing_count,mismatch_count)>=0
      AND (NOT is_passed OR (source_count=received_count AND missing_count=0 AND mismatch_count=0))
      AND (NOT has_viewable_rides OR has_linked_rides)
      AND jsonb_typeof(query_results)='object' AND query_results ?& ARRAY['citizen','tenantAdmin','centralAdmin']
      AND is_switched=(switched_at IS NOT NULL)
      AND (switched_at IS NULL OR (is_passed AND invalidated_at IS NULL AND switched_at BETWEEN verified_at AND rental_checked_at))
      AND (invalidated_at IS NULL OR (is_passed AND invalidated_at BETWEEN verified_at AND rental_checked_at))))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON rental_handover_check FOR EACH ROW EXECUTE FUNCTION stamp_update();

CREATE FUNCTION guard_rental_check_scope() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NOT EXISTS (SELECT FROM status_history h WHERE h.history_id=NEW.history_id
                 AND h.tenant_id=NEW.tenant_id AND h.applied_no=NEW.end_applied_no AND h.operation_status='ENDED')
     OR (TG_OP='UPDATE' AND NEW.history_id<>OLD.history_id) THEN
    RAISE EXCEPTION 'invalid rental handover scope' USING ERRCODE='23514';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER trg_rental_check_scope BEFORE INSERT OR UPDATE OF history_id,tenant_id,end_applied_no
  ON rental_handover_check FOR EACH ROW EXECUTE FUNCTION guard_rental_check_scope();

COMMENT ON TABLE rental_handover_check IS '중앙 Rental 인수 검증 확인 · F-TNT-12 정리 확인';
COMMENT ON COLUMN rental_handover_check.tenant_id IS '이전 지자체 번호';
COMMENT ON COLUMN rental_handover_check.end_applied_no IS '실제 종료 적용 번호';
COMMENT ON COLUMN rental_handover_check.created_at IS '생성 시각';
COMMENT ON COLUMN rental_handover_check.updated_at IS '갱신 시각';
COMMENT ON COLUMN rental_handover_check.history_id IS '실제 종료 적용 이력';
COMMENT ON COLUMN rental_handover_check.attempt_no IS '종료 건별 갱신 시도 번호';
COMMENT ON COLUMN rental_handover_check.attempt_started_at IS '최근 갱신 시작 시각';
COMMENT ON COLUMN rental_handover_check.status IS '최근 갱신 결과 또는 진행 상태';
COMMENT ON COLUMN rental_handover_check.rental_checked_at IS 'Tenant 마지막 정상 확인 시각';
COMMENT ON COLUMN rental_handover_check.verify_round IS '중앙 인수 검증 차수';
COMMENT ON COLUMN rental_handover_check.is_passed IS '검증 당시 통과 여부';
COMMENT ON COLUMN rental_handover_check.verified_at IS '중앙 인수 검증 시각';
COMMENT ON COLUMN rental_handover_check.source_count IS '원본 건수';
COMMENT ON COLUMN rental_handover_check.received_count IS '중앙 인수 건수';
COMMENT ON COLUMN rental_handover_check.missing_count IS '누락 건수';
COMMENT ON COLUMN rental_handover_check.mismatch_count IS '불일치 건수';
COMMENT ON COLUMN rental_handover_check.query_results IS '시민·지자체 관리자·중앙 관리자별 검증 건수와 성공 여부';
COMMENT ON COLUMN rental_handover_check.is_switched IS '조회 전환 여부';
COMMENT ON COLUMN rental_handover_check.switched_at IS '조회 전환 시각';
COMMENT ON COLUMN rental_handover_check.invalidated_at IS '검증 무효화 시각';
COMMENT ON COLUMN rental_handover_check.has_linked_rides IS '확인 당시 회원 연결 대여 존재 여부';
COMMENT ON COLUMN rental_handover_check.has_viewable_rides IS '확인 당시 시민 상세 조회 가능 대여 존재 여부';
