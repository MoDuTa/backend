package com.moduta.account.application.staff.dto;

import java.time.Instant;
import lombok.*;
import org.jspecify.annotations.Nullable;

/** F-ACC-11 관리자 계정 발급, F-ACC-14 배송기사 계정 발급 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class IssueStaffResult {
    private final String result;
    private final String accountId;
    private final String loginId;
    private final String roleCode;
    private final String name;
    private final @Nullable String temporaryPassword;
    private final @Nullable Instant temporaryExpiresAt;
}
