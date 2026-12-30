SET LOCAL lock_timeout = '5s';
ALTER TABLE driver_stop_request ADD COLUMN pending_response_at timestamptz;
COMMENT ON COLUMN driver_stop_request.pending_response_at IS 'API-ACC-40에서 처음 처리 중 응답을 결정한 시각. 뒤늦은 거절 안내 기준';
