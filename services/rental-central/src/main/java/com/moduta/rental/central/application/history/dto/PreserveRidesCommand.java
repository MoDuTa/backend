package com.moduta.rental.central.application.history.dto;

import com.moduta.rental.central.domain.history.PreservedRide;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 철거 전 상세 보존의 한 묶음 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PreserveRidesCommand {
    private final String prevTenantId;
    /** 운영 종료의 적용 번호 */
    private final long endAppliedNo;

    private final List<PreservedRide> rides;
}
