package com.moduta.fieldops.application.port;

import java.time.OffsetDateTime;

/** F-FOP-08·11 정비센터 입고 완료 이벤트(EV-FOP-02) 발행 포트. */
public interface CenterIntakeEvents {
    void record(Completed event);

    record Completed(String intakeId, String bikeNo, String centerId, OffsetDateTime completedAt) {}
}
