package com.moduta.rental.regional.application.ride.dto;

import com.moduta.rental.regional.domain.permit.SignedText;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 임시잠금 해제 시도권.
 *
 * @param permitToken 단말에 전달할 허가 토큰
 * @param devicePublicKeys 단말 응답의 서명을 확인할 공개키(Base64)
 */
public record IssueTempUnlockTicketResult(
        String unlockRequestId,
        SignedText permitToken,
        List<String> devicePublicKeys,
        OffsetDateTime attemptDeadlineAt) {}
