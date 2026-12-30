package com.moduta.rental.regional.application.handover.dto;

import com.moduta.rental.regional.domain.rental.SourceRide;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 인수 검증에 보낼 원본 요약 한 묶음 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class VerificationChunk {
    private final long endAppliedNo;
    private final int verifyRound;
    /** 원본을 읽은 시각. 한 번 읽어 보내는 묶음은 모두 같다 */
    private final OffsetDateTime baseAt;

    private final int sourceCount;
    private final List<SourceRide> rides;
    private final boolean lastChunk;
    private final String operatorId;
}
