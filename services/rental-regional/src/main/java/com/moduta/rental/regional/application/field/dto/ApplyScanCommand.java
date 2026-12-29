package com.moduta.rental.regional.application.field.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 배송기사가 자전거를 옮기며 한 스캔. 대여소는 수거와 거치에만, 정비센터는 센터 상차와 하차에만 있다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApplyScanCommand {
    private final String bikeNo;
    private final String scanId;
    private final ScanType scanType;
    private final @Nullable String taskId;
    private final @Nullable String stationId;
    private final @Nullable String centerId;
    private final OffsetDateTime scannedAt;
}
