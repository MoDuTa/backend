package com.moduta.policy;

import org.springframework.jdbc.core.simple.JdbcClient;

/** F-POL-05·07·08·16 공지 회신 누락 시험에서 Kafka 전송까지 완료된 상태를 만든다. */
final class NoticeOutbox {
    private NoticeOutbox() {}

    static void markSent(JdbcClient jdbc) {
        jdbc.sql("""
                UPDATE outbox_event SET status='SENT', attempt_count=attempt_count+1, next_attempt_at=NULL, sent_at=now()
                WHERE event_type='EV-POL-04' AND status='PENDING'
                """).update();
    }
}
