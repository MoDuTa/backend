package com.moduta.rental.central.application.history.dto;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.rental.central.domain.history.EndReason;
import java.time.LocalDate;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 보존본 대여·반납 내역 목록의 조건. 날짜는 대여 시작 날짜(한국)다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListPreservedRentalsCommand {
    /** 조회를 전환한 이전 지자체 번호 */
    private final TenantId tenantId;

    private final @Nullable LocalDate from;
    private final @Nullable LocalDate to;
    private final @Nullable String stationId;
    private final @Nullable EndReason endReason;
    private final @Nullable String cursor;
    private final int size;
}
