package com.moduta.fieldops.application.port;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** F-FOP-09 자동 노선 변경(목적지·수량·배정·해제)에 따른 EV-FOP-03 알림 발행 포트. */
public interface AssignmentChangeAlerts {
    record ChangeAlert(
            String taskId,
            long assignSeq,
            String driverId,
            String changeType,
            String cause,
            long planVersion,
            @Nullable Integer oldQty,
            @Nullable Integer newQty,
            @Nullable String oldStationId,
            @Nullable String newStationId,
            OffsetDateTime occurredAt,
            OffsetDateTime validUntil) {}

    void record(ChangeAlert alert);
}
