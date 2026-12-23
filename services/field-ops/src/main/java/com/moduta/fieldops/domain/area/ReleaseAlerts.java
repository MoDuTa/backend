package com.moduta.fieldops.domain.area;

import java.time.OffsetDateTime;

/** F-FOP-01·09 배정 해제 이력 한 건에 대응하는 기사 알림. */
public interface ReleaseAlerts {
    record Release(
            String taskId,
            long assignSeq,
            String driverId,
            long planVersion,
            String cause,
            String oldStationId,
            OffsetDateTime occurredAt,
            OffsetDateTime validUntil) {}

    void record(Release release);
}
