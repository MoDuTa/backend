package com.moduta.report.infra.event.consume.dto;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** EV-FOP-02 정비센터 입고 완료 페이로드. */
public record CenterIntakeCompletedPayload(
        @Nullable String tenantId, String intakeId, String bikeNo, String centerId, OffsetDateTime completedAt) {}
