package com.moduta.rental.regional.domain.anomaly;

import java.time.OffsetDateTime;
import java.util.Map;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 관리자 예외 목록의 한 건. 이관된 대여 요청에는 이상 건의 종류, 관련 번호, 근거가 없다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ExceptionItem {
    private final ExceptionKind kind;
    private final String exceptionId;
    private final @Nullable AnomalyType anomalyType;
    private final @Nullable String bikeNo;
    private final @Nullable String stationId;
    private final @Nullable String relatedId;
    private final @Nullable Map<String, Object> evidence;
    private final ExceptionStatus status;
    private final OffsetDateTime occurredAt;
    private final @Nullable String closedBy;
    private final @Nullable OffsetDateTime closedAt;

    public NextAction getNextAction() {
        return NextAction.of(anomalyType);
    }
}
