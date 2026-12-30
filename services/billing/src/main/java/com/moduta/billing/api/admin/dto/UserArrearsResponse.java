package com.moduta.billing.api.admin.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-BIL-12 회원의 미납 건별 상세(지자체 관리자). */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class UserArrearsResponse {
    private final String userId;
    private final List<Item> items;
    private final String userVerifyToken;
    private final OffsetDateTime userVerifyExpiresAt;

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Item {
        private final String arrearsId;
        private final String rentalId;
        private final String reason;
        private final OffsetDateTime occurredAt;
        private final int amount;
        private final String status;
    }
}
