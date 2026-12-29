package com.moduta.statistics.application.aggregate.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-STT-03 4단계 EV-TNT-03 지자체 기본 정보(이름) 변경 반영 명령. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ReflectTenantInfoChangedCommand {

    private final String tenantId;
    private final String tenantName;
    private final long infoChangeNo;
}
