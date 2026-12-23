-- D-FOP-35. 첫 QR 처리로 해제가 보류된 예정 방문도 이관을 막는다.
-- 스캔 실패 후에는 다음 재판정에서 작업 해제 이력과 알림을 먼저 저장해야 한다.
CREATE OR REPLACE FUNCTION finish_station_transfer() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, ${flyway:defaultSchema}, pg_temp AS $$
BEGIN
    PERFORM 1 FROM station_copy WHERE station_id = NEW.station_id FOR UPDATE;
    UPDATE station_copy s
       SET center_id = d.destination, is_transfer_pending = false
      FROM station_destination d
     WHERE s.station_id = NEW.station_id AND s.station_id = d.station_id
       AND s.is_transfer_pending
       AND NOT EXISTS (SELECT 1 FROM visit v WHERE v.station_id = NEW.station_id
                       AND v.status IN ('PLANNED', 'WORKING'));
    RETURN NEW;
END;
$$;
