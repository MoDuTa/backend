package com.moduta.rental.regional.infra.event.publish.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** EV-RNT-10 사용 제한 지정·해제 요청. 근거 번호(basisId)는 미회수 전환에만 있어 그 요청을 구현할 때 더한다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class BikeRestrictionRequestedPayload {
    private final String bikeNo;
    private final String reasonType;
    private final String action;
    private final long setSeq;
    private final OffsetDateTime occurredAt;
}
