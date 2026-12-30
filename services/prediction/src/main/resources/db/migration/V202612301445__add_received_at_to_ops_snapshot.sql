SET LOCAL lock_timeout = '5s';
-- D-PRD-19·21 AI 서버가 센터 현황의 유효 시간을 받은 시각까지 보고 판단한다. 예측 갱신(F-PRD-05)이 아직 없어 이 표에는 행이 없다
ALTER TABLE ops_snapshot
    ADD COLUMN received_at timestamptz NOT NULL;

COMMENT ON COLUMN ops_snapshot.received_at IS 'prediction이 그 응답을 받은 시각. AI 요청의 receivedAt [F-PRD-05]';
COMMENT ON COLUMN ops_snapshot.is_stale IS '유효 시간 밖이라 ''현황 없음''으로 보냈는지. 입력을 모으는 시각보다 10분(안) 이상 앞선 현황이거나, 현황 시각이나 받은 시각이 입력을 모으는 시각과 같거나 그보다 늦으면 참 [F-PRD-05]';
