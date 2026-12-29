package com.moduta.fieldops.api.driver.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** F-FOP-05·06·07·08 배송기사 요청 DTO. */
public final class DriverRequest {
    private DriverRequest() {}

    public record Start(
            @Nullable BigDecimal latitude, @Nullable BigDecimal longitude) {}

    public record End(@Nullable String sessionId) {}

    public record Location(
            @Nullable BigDecimal latitude,
            @Nullable BigDecimal longitude,
            @Nullable OffsetDateTime measuredAt) {}

    public record Skip(@Nullable String reason) {}

    public record Scan(
            @Nullable String scanId,
            @Nullable String scanType,
            @Nullable String bikeNo,
            @Nullable String visitId,
            @Nullable String stationId,
            @Nullable String centerId,
            @Nullable BigDecimal deviceLatitude,
            @Nullable BigDecimal deviceLongitude,
            @Nullable Boolean isManualPlace,
            @Nullable OffsetDateTime scannedAt) {}

    public record FaultFound(
            @Nullable String scanId,
            @Nullable String scanType,
            @Nullable String bikeNo,
            @Nullable String visitId,
            @Nullable String stationId,
            @Nullable String centerId,
            @Nullable String faultNote,
            @Nullable BigDecimal deviceLatitude,
            @Nullable BigDecimal deviceLongitude,
            @Nullable Boolean isManualPlace,
            @Nullable OffsetDateTime scannedAt) {}

    public record NotFound(@Nullable String memo) {}
}
