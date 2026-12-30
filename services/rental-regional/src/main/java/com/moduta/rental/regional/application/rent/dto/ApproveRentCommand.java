package com.moduta.rental.regional.application.rent.dto;

import com.moduta.rental.regional.domain.permit.SignedText;
import org.jspecify.annotations.Nullable;

/**
 * 대여 승인 요청.
 *
 * @param sealedRecords 봉인된 사건 기록. 없으면 null
 */
public record ApproveRentCommand(
        String userId,
        String rentRequestId,
        SignedText deviceResponse,
        @Nullable SignedText sealedRecords) {}
