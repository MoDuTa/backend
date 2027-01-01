package com.moduta.rental.regional.domain.device;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 앱이 보낸 서명 불일치 보고(ERD 3.19).
 *
 * @param isCounted 집계에 세는지. 서명이 맞거나 확인할 수 없거나, 늦게 왔거나, 반복 보고면 거짓이다
 */
public record SignatureMismatchReport(
        String bikeNo,
        String userId,
        String rentRequestId,
        List<CandidateResult> candidates,
        RecheckResult recheckResult,
        boolean isCounted,
        OffsetDateTime reportedAt) {}
