package com.moduta.rental.regional.application.ride.dto;

import com.moduta.rental.regional.domain.permit.SignedText;
import java.time.OffsetDateTime;

/**
 * 임시잠금 해제의 허가값.
 *
 * @param sessionKey 새 세션 키(Base64 44자)
 * @param deliverBy 허가값을 단말에 전달해야 하는 기한
 */
public record ApproveTempUnlockResult(
        String unlockRequestId,
        SignedText permit,
        String sessionKey,
        OffsetDateTime deliverBy,
        OffsetDateTime attemptDeadlineAt) {}
