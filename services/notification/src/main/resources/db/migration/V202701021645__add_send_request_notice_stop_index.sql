SET lock_timeout = '5s';

-- R-NTF-06 · F-NTF-05 A2. 기존 비APP 요청도 게시 종료 시 함께 찾는다.
CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_send_request_notice_stop
    ON central_notification.send_request (notice_id) WHERE notice_id IS NOT NULL;

-- 동시 생성 중단 후에는 동명 색인이 있어도 사용할 수 없을 수 있다. 복구 절차는 Notification ERD 3.13을 따른다.
DO $$
DECLARE
    expected CONSTANT text := 'R-NTF-06 · F-NTF-05 A2 · 중요 공지 게시 종료 시 수신 형태와 관계없이 연결된 발송 요청 조회';
    existing text;
BEGIN
    LOCK TABLE central_notification.send_request IN SHARE UPDATE EXCLUSIVE MODE;
    SELECT pg_catalog.obj_description(i.indexrelid, 'pg_class') INTO existing
    FROM pg_catalog.pg_index i
    JOIN pg_catalog.pg_class c ON c.oid = i.indexrelid
    WHERE i.indexrelid = pg_catalog.to_regclass('central_notification.ix_send_request_notice_stop')
      AND i.indrelid = 'central_notification.send_request'::regclass
      AND i.indisvalid AND i.indisready AND i.indislive
      AND c.relkind = 'i' AND c.reloptions IS NULL AND c.reltablespace = 0
      AND pg_catalog.pg_get_indexdef(i.indexrelid) =
          'CREATE INDEX ix_send_request_notice_stop ON central_notification.send_request USING btree (notice_id) WHERE (notice_id IS NOT NULL)';
    IF NOT FOUND THEN
        RAISE EXCEPTION 'ix_send_request_notice_stop is invalid or has a different definition'
            USING HINT = 'See Notification_ERD.md section 3.13 (#799).';
    END IF;
    IF existing IS NULL THEN
        EXECUTE format('COMMENT ON INDEX central_notification.ix_send_request_notice_stop IS %L', expected);
    ELSIF existing <> expected THEN
        RAISE EXCEPTION 'ix_send_request_notice_stop has a different comment'
            USING HINT = 'See Notification_ERD.md section 3.13 (#799).';
    END IF;
END;
$$;

RESET lock_timeout;
