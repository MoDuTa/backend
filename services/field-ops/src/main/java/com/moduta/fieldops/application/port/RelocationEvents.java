package com.moduta.fieldops.application.port;

import java.time.OffsetDateTime;

/** F-FOP-07 대여소 재배치 완료 이벤트(EV-FOP-01) 발행 포트. */
public interface RelocationEvents {
    void record(Completed event);

    record Completed(String visitId, String stationId, OffsetDateTime completedAt, int deployedQty, int collectedQty) {}
}
