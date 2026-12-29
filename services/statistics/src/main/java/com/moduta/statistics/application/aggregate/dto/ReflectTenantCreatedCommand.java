package com.moduta.statistics.application.aggregate.dto;

import com.moduta.common.tenant.TenantStatus;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-STT-03 2단계 EV-TNT-01 지자체 생성 반영 명령. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ReflectTenantCreatedCommand {

    private final String tenantId;
    private final String tenantName;
    private final long infoChangeNo;
    private final TenantStatus operationStatus;
    private final long appliedNo;
    private final long latestChangeNo;
    private final Instant appliedAt;
}
