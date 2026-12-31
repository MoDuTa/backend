SET LOCAL lock_timeout = '5s';

-- D-POL-02 · F-POL-15 탈퇴 확정 차단. 증빙 분리와 파기 상태를 만들지 않는다.
CREATE TABLE withdrawal_block (
  withdrawal_id varchar(40) NOT NULL,
  block_key varchar(64) NOT NULL,
  confirmed_at timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_withdrawal_block PRIMARY KEY (withdrawal_id),
  CONSTRAINT uq_withdrawal_block_member UNIQUE (block_key)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON withdrawal_block FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE withdrawal_block IS '탈퇴 확정 회원 동의 차단 · F-POL-15 · D-POL-02';
COMMENT ON COLUMN withdrawal_block.withdrawal_id IS 'EV-ACC-04 탈퇴 요청 번호';
COMMENT ON COLUMN withdrawal_block.block_key IS '회원 번호 단방향 대조값 (UNIQUE)';
COMMENT ON COLUMN withdrawal_block.confirmed_at IS 'Account 최초 탈퇴 확정 시각';
COMMENT ON COLUMN withdrawal_block.created_at IS '생성 시각';
COMMENT ON COLUMN withdrawal_block.updated_at IS '최종 변경 시각';

CREATE FUNCTION consent_blocked(member varchar) RETURNS boolean LANGUAGE sql STABLE STRICT
SET search_path=central_policy,pg_catalog AS $$
 SELECT EXISTS (SELECT FROM withdrawal_block WHERE block_key=member_guard_key(member))
     OR EXISTS (SELECT FROM withdrawal_cleanup WHERE block_key=member_guard_key(member));
$$;

-- 이전 판의 신청 정리나 직접 쓰기도 차단 이후에는 원본을 바꾸지 못한다.
CREATE FUNCTION protect_blocked_consent() RETURNS trigger LANGUAGE plpgsql SET search_path=central_policy,pg_catalog AS $$
DECLARE member varchar;
BEGIN
 IF TG_TABLE_NAME='consent_choice' THEN
   SELECT account_id INTO member FROM consent_request
    WHERE signup_request_id=CASE WHEN TG_OP='DELETE' THEN OLD.signup_request_id ELSE NEW.signup_request_id END;
 ELSIF TG_OP='DELETE' THEN
   member:=OLD.account_id;
 ELSE
   member:=NEW.account_id;
 END IF;
 PERFORM pg_advisory_xact_lock(hashtextextended(member,3001));
 IF TG_TABLE_NAME='withdrawal_cleanup' THEN
   PERFORM pg_advisory_xact_lock(hashtextextended(NEW.withdrawal_id,3003));
   IF EXISTS (SELECT FROM withdrawal_block WHERE withdrawal_id=NEW.withdrawal_id)
   THEN RAISE EXCEPTION 'withdrawal on hold' USING ERRCODE='23514'; END IF;
 END IF;
 IF EXISTS (SELECT FROM withdrawal_block WHERE block_key=member_guard_key(member))
 THEN RAISE EXCEPTION 'withdrawal on hold' USING ERRCODE='23514'; END IF;
 IF TG_OP='DELETE' THEN RETURN OLD; END IF;
 RETURN NEW;
END;
$$;
CREATE TRIGGER trg_block_request BEFORE INSERT OR UPDATE OR DELETE ON consent_request
  FOR EACH ROW EXECUTE FUNCTION protect_blocked_consent();
CREATE TRIGGER trg_block_choice BEFORE INSERT OR UPDATE OR DELETE ON consent_choice
  FOR EACH ROW EXECUTE FUNCTION protect_blocked_consent();
-- 같은 종류의 트리거는 이름순으로 실행된다. 원본 삭제를 수행하는 trg_cleanup보다 먼저 검사한다.
CREATE TRIGGER trg_block_cleanup BEFORE INSERT ON withdrawal_cleanup
  FOR EACH ROW EXECUTE FUNCTION protect_blocked_consent();
