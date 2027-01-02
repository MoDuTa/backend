SET lock_timeout = '5s';

-- F-NTF-01 알림 수신 설정 · D-NTF-03 · API-NTF-01~03
CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_app_preference_device ON central_notification.app_preference (device_id);

-- IF NOT EXISTS는 이름만 확인한다. 중단된 생성 작업의 INVALID 색인이나 다른 정의를 성공으로 기록하지 않는다.
DO $$
DECLARE
  expected_comment CONSTANT text := 'device_cursor가 없을 때 계정 전환을 포함해 기기별 최대 revision 조회';
  existing_comment text;
BEGIN
  LOCK TABLE central_notification.app_preference IN SHARE UPDATE EXCLUSIVE MODE;
  SELECT pg_catalog.obj_description(i.indexrelid, 'pg_class') INTO existing_comment
  FROM pg_catalog.pg_index i
  JOIN pg_catalog.pg_class c ON c.oid = i.indexrelid
  WHERE i.indexrelid = pg_catalog.to_regclass('central_notification.ix_app_preference_device')
    AND i.indrelid = 'central_notification.app_preference'::regclass
    AND i.indisvalid AND i.indisready AND i.indislive
    AND c.relkind = 'i' AND c.reloptions IS NULL AND c.reltablespace = 0
    AND pg_catalog.pg_get_indexdef(i.indexrelid) =
        'CREATE INDEX ix_app_preference_device ON central_notification.app_preference USING btree (device_id)';

  IF NOT FOUND OR (existing_comment IS NOT NULL AND existing_comment <> expected_comment) THEN
    RAISE EXCEPTION 'Check central_notification.ix_app_preference_device before retrying'
      USING HINT = 'See Notification_ERD.md section 7 (#662).';
  END IF;
  IF existing_comment IS NULL THEN
    EXECUTE format('COMMENT ON INDEX central_notification.ix_app_preference_device IS %L', expected_comment);
  END IF;
END
$$;

RESET lock_timeout;
