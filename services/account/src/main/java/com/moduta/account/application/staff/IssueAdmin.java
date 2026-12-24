package com.moduta.account.application.staff;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.staff.dto.IssueStaffResult;
import lombok.*;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** F-ACC-11 관리자 계정 발급 */
@Service
@RequiredArgsConstructor
public class IssueAdmin {
    private final StaffIssuance issuance;

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static final class Command {
        private final String roleCode;
        private final @Nullable String issueRequestId;
        private final String name;
    }

    public IssueStaffResult execute(StaffActor actor, Command command) {
        String role = command.getRoleCode();
        String issuer = switch (role) {
            case "CENTRAL_MASTER", "ACCOUNT_OPERATOR" -> "ROOT";
            case "CENTRAL_GENERAL", "BILLING_OPERATOR" -> "CENTRAL_MASTER";
            case "TENANT_GENERAL" -> "TENANT_MASTER";
            default -> throw ACC_ROLE_NOT_ISSUABLE.failure();
        };
        return issuance.issue(actor, issuer, role, command.getIssueRequestId(), command.getName(), null);
    }
}
