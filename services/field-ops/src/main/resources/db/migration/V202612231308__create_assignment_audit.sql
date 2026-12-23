-- F-FOP-01·02 / NF-FOP-03. 권역과 소속 변경이 커밋된 경우만 남긴다.
CREATE TABLE assignment_audit (
    audit_id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    request_id text NOT NULL,
    operator_id varchar(40) NOT NULL,
    target_type varchar(16) NOT NULL CHECK (target_type IN ('REGIONS','DRIVER')),
    target_id varchar(40) NOT NULL,
    before_value jsonb NOT NULL,
    after_value jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);

-- D-FOP-16. 사본 갱신, 권역 변경 및 마지막 작업 완료가 같은 배정 규칙을 쓴다.
CREATE VIEW station_destination AS
SELECT s.station_id, r.center_id AS destination
FROM station_copy s
LEFT JOIN center_region r ON s.status = 'OPERATING'
    AND r.district_code = s.district_code
    AND (r.region_level = 'DISTRICT' OR r.region_code = s.admin_dong_code);

CREATE FUNCTION finish_station_transfer() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, ${flyway:defaultSchema}, pg_temp AS $$
BEGIN
    -- 두 방문이 동시에 끝나도 마지막 완료자가 최신 권역을 다시 읽는다.
    PERFORM 1 FROM station_copy WHERE station_id = NEW.station_id FOR UPDATE;
    UPDATE station_copy s
       SET center_id = d.destination, is_transfer_pending = false
      FROM station_destination d
     WHERE s.station_id = NEW.station_id AND s.station_id = d.station_id
       AND s.is_transfer_pending
       AND NOT EXISTS (SELECT 1 FROM visit v WHERE v.station_id = s.station_id AND status = 'WORKING');
    RETURN NEW;
END;
$$;

CREATE TRIGGER complete_pending_transfer AFTER UPDATE OF status ON visit
FOR EACH ROW WHEN (OLD.status = 'WORKING' AND NEW.status = 'DONE' AND NEW.station_id IS NOT NULL)
EXECUTE FUNCTION finish_station_transfer();
