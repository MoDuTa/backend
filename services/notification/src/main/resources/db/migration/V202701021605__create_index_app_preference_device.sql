SET lock_timeout = '5s';

-- F-NTF-01 알림 수신 설정 · D-NTF-03 · API-NTF-01~03
CREATE INDEX CONCURRENTLY ix_app_preference_device ON app_preference (device_id);
COMMENT ON INDEX ix_app_preference_device IS 'device_cursor가 없을 때 계정 전환을 포함해 기기별 최대 revision 조회';

RESET lock_timeout;
