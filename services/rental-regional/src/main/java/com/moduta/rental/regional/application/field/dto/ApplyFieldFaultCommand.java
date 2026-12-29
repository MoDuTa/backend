package com.moduta.rental.regional.application.field.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 작업 중 고장 발견. 방문 밖에서 찾았으면 작업 번호가 없다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApplyFieldFaultCommand {
    private final String bikeNo;
    private final String scanId;
    private final @Nullable String taskId;
    private final String faultContent;
    private final OffsetDateTime foundAt;
}
