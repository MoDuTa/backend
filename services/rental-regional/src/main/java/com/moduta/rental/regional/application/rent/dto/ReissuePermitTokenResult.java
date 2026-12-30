package com.moduta.rental.regional.application.rent.dto;

import com.moduta.rental.regional.domain.permit.SignedText;
import java.time.OffsetDateTime;

/** 다시 받은 허가 토큰. 시도 마감은 처음과 같다. */
public record ReissuePermitTokenResult(
        String rentRequestId, int issueNo, SignedText permitToken, OffsetDateTime attemptDeadlineAt) {}
