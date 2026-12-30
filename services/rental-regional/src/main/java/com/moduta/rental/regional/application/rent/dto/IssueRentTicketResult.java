package com.moduta.rental.regional.application.rent.dto;

import com.moduta.rental.regional.domain.permit.SignedText;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 사전 조회의 답. 상태 확인이면 대여 요청 번호와 이용권이 없다. */
@Getter
@Builder
public class IssueRentTicketResult {

    /** 사전 조회 결과(API-RNT-01 {@code result}) */
    public enum Type {
        /** 대여 시도권을 발급함 */
        ISSUED,
        /** 앞 대여가 끝나지 않은 자전거라 상태 확인용 토큰만 줌 */
        STATUS_CHECK
    }

    private final Type result;
    private final @Nullable String rentRequestId;
    private final OffsetDateTime attemptDeadlineAt;
    private final SignedText permitToken;
    private final List<String> devicePublicKeys;
    private final @Nullable String passId;
    private final @Nullable Integer rideMinutes;
    private final String returnableTenantId;
}
