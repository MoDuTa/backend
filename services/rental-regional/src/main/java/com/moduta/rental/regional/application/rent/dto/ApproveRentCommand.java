package com.moduta.rental.regional.application.rent.dto;

import com.moduta.rental.regional.domain.permit.SignedText;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 대여 승인 요청 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApproveRentCommand {

    private final String userId;
    private final String rentRequestId;
    private final SignedText deviceResponse;

    /** 봉인된 사건 기록. 없으면 null */
    private final @Nullable SignedText sealedRecords;
}
