package com.moduta.billing.api.admin.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-BIL-11 지자체 이용자별 미납 조회. 금액은 원 단위의 문자열이다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ArrearsUsersResponse {
    private final Receivable receivable;
    private final List<User> users;
    private final String userVerifyToken;
    private final OffsetDateTime userVerifyExpiresAt;

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Receivable {
        private final String totalAmount;
        private final long count;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class User {
        private final String userId;
        private final String unpaidAmount;
        private final long unpaidCount;
        private final @Nullable OffsetDateTime lastOccurredAt;
    }
}
