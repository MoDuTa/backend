package com.moduta.notification.application.popup;

import com.moduta.notification.application.popup.dto.WebConnectionResult;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-NTF-03 알림 저장 및 전송. HTTP 응답 쓰기를 마친 건만 접수로 확정한다. */
@Service
@RequiredArgsConstructor
public class ConfirmPopupDelivery {
    private final JdbcClient jdbc;

    @Transactional
    public void execute(WebConnectionResult result) {
        var ids = result.getPopups().stream()
                .map(WebConnectionResult.Popup::getDeliveryId)
                .toList();
        if (ids.isEmpty()) return;
        jdbc.sql("""
WITH accepted AS (
    UPDATE delivery SET status='ACCEPTED'
    WHERE connection_id=:connection AND delivery_id IN (:ids) AND channel='POPUP' AND status='UNKNOWN'
    RETURNING delivery_id,tenant_id
)
UPDATE delivery_attempt a SET result='ACCEPTED',finished_at=clock_timestamp()
FROM accepted d WHERE a.delivery_id=d.delivery_id AND a.tenant_id IS NOT DISTINCT FROM d.tenant_id
  AND a.result='UNKNOWN' AND a.attempt_no=(SELECT max(attempt_no) FROM delivery_attempt WHERE delivery_id=d.delivery_id)
""")
                .param("connection", result.getConnectionId())
                .param("ids", ids)
                .update();
    }
}
