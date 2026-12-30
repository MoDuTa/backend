package com.moduta.rental.central.application.history.dto;

import com.moduta.rental.central.domain.handover.HandoverRound;
import com.moduta.rental.central.domain.handover.SourceRide;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 인수 검증에 쓸 원본 요약의 한 묶음 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RecordHandoverVerificationCommand {
    private final HandoverRound round;
    /** 원본을 읽은 기준 시각 */
    private final OffsetDateTime baseAt;
    /** 이 묶음이 아니라 원본 전체의 건수 */
    private final int sourceCount;

    private final List<SourceRide> sourceDigest;
    private final boolean lastChunk;
    /** 검증한 담당자의 계정 번호 */
    private final String verifiedBy;
}
