package com.moduta.statistics.application.aggregate.dto;

import java.time.Instant;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-STT-03 1단계 EV-RNT-03 대여 종료 반영 명령. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ReflectRideEndedCommand {

    private final String tenantId;
    private final String rentalId;
    private final String userId;
    private final Instant startedAt;
    private final boolean noCharge;
    private final boolean correction;
}
