package com.moduta.rental.central.application.history.dto;

import com.moduta.rental.central.domain.handover.HandoverComparison;
import com.moduta.rental.central.domain.handover.HandoverVerification;
import org.jspecify.annotations.Nullable;

/**
 * 원본 요약 한 묶음을 받은 결과
 *
 * @param verification 확정한 기록. 마지막 묶음 전에는 없다
 * @param comparison 이번에 대조한 결과. 누락·불일치 번호는 저장하지 않으므로 이미 확정한 차수로 다시 온 요청에는 없다
 */
public record RecordHandoverVerificationResult(
        int verifyRound,
        int sourceCount,
        @Nullable HandoverVerification verification,
        @Nullable HandoverComparison comparison) {}
