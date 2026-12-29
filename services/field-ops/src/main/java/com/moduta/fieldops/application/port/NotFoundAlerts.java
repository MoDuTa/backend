package com.moduta.fieldops.application.port;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** F-FOP-08 자전거별 현장 미발견 관리자 참고 알림(EV-FOP-03) 발행 포트. */
public interface NotFoundAlerts {
    void record(NotFound alert);

    record NotFound(
            String notFoundId,
            String visitId,
            String driverId,
            String bikeNo,
            @Nullable String reportId,
            OffsetDateTime occurredAt,
            OffsetDateTime validUntil) {}
}
