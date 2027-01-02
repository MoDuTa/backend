package com.moduta.rental.regional.infra.event.publish.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** EV-RNT-10 사용 제한 지정·해제 요청. 근거 번호는 미회수 전환에만 있다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class BikeRestrictionRequestedPayload {
    private final String bikeNo;
    private final String reasonType;
    private final String action;
    private final long setSeq;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private final @Nullable String basisId;

    private final OffsetDateTime occurredAt;
}
