SET LOCAL lock_timeout = '5s';

-- F-BIK-03 D-BIK-11 사고 차단은 자전거를 잠근 뒤 읽은 DB 시각으로 판정한다.
CREATE OR REPLACE FUNCTION guard_revoked_binding() RETURNS trigger
LANGUAGE plpgsql AS $guard$
BEGIN
    IF TG_OP = 'DELETE' OR NEW.key_fingerprint IS DISTINCT FROM OLD.key_fingerprint
        OR NEW.binding_id IS DISTINCT FROM OLD.binding_id
        OR NEW.bike_id IS DISTINCT FROM OLD.bike_id
        OR NEW.unbound_at IS DISTINCT FROM OLD.unbound_at
        OR (OLD.incident_at IS NOT NULL AND
            ROW(NEW.incident_request_id, NEW.incident_by, NEW.incident_kind, NEW.incident_at)
            IS DISTINCT FROM ROW(OLD.incident_request_id, OLD.incident_by, OLD.incident_kind, OLD.incident_at))
        OR (OLD.incident_at IS NULL AND NEW.incident_at IS NOT NULL AND OLD.key_state <> 'HELD')
        OR NEW.revoked_at IS DISTINCT FROM OLD.revoked_at
        OR NEW.revocation_reason IS DISTINCT FROM OLD.revocation_reason
        OR NEW.expires_at IS DISTINCT FROM OLD.expires_at
        OR (NEW.key_state IS DISTINCT FROM OLD.key_state AND NOT (
            OLD.key_state = 'HELD' AND NEW.key_state = 'RETIRED' AND ((NEW.incident_at IS NULL AND OLD.expires_at <= clock_timestamp())
                OR (NEW.incident_at IS NOT NULL AND OLD.expires_at > NEW.incident_at))
        )) THEN
        RAISE EXCEPTION '검증 중단 이력과 재사용 차단을 변경할 수 없습니다.' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$guard$;
