package com.moduta.rental.regional.infra.event.publish.dto;

import java.time.LocalDate;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** EV-RNT-09 비콘 점검 필요 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class BeaconCheckNeededPayload {
    private final String stationId;
    private final LocalDate checkDate;
    private final String faultKind;
    private final int caseCount;

    /** 근거가 된 판정 번호 */
    private final List<String> evidence;
}
