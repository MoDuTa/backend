SET LOCAL lock_timeout = '5s';

-- billing 추가 색인. 대량 알림이 쌓여도 같은 토픽·같은 키의 앞 줄을 빨리 찾는다(D-BIL-27).
CREATE INDEX ix_outbox_pending_key ON outbox_event (topic, message_key, event_id)
    WHERE status = 'PENDING';
