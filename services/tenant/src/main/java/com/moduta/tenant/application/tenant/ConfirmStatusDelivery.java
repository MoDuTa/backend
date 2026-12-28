package com.moduta.tenant.application.tenant;

import java.sql.Timestamp;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-TNT-20 지역 대여 사본 저장 확인. 회신은 해당 번호만 닫는다. */
@Service
@RequiredArgsConstructor
public class ConfirmStatusDelivery {
    private final JdbcClient jdbc;
    private final RetryStatusDelivery retry;

    @Transactional
    public void execute(String id, long number) {
        // 점검 주기 사이에 기한을 넘겨 도착한 회신도 경보 기한을 확인한다.
        var confirmedAt = retry.beforeConfirmation(id, number);
        if (confirmedAt.isEmpty()) return;
        jdbc.sql("""
            UPDATE status_delivery_ack a SET ack_at=?,next_attempt_at=NULL,
              first_sent_at=coalesce(a.first_sent_at,(SELECT sent_at FROM outbox_event o
                WHERE o.event_id=a.event_id AND o.tenant_id=a.tenant_id))
            WHERE tenant_id=? AND change_no=? AND ack_at IS NULL
            """).params(Timestamp.from(confirmedAt.get()), id, number).update();
    }
}
