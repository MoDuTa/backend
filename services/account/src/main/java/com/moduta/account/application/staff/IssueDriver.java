package com.moduta.account.application.staff;

import com.moduta.account.application.staff.dto.IssueStaffResult;
import lombok.*;
import org.springframework.stereotype.Service;

/** F-ACC-14 배송기사 계정 발급 */
@Service
@RequiredArgsConstructor
public class IssueDriver {
    private final StaffIssuance issuance;

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static final class Command {
        private final String issueRequestId;
        private final String name;
        private final String phone;
    }

    public IssueStaffResult execute(StaffActor actor, Command command) {
        return issuance.issue(
                actor,
                "TENANT_MASTER",
                "DRIVER",
                command.getIssueRequestId(),
                command.getName(),
                StaffContacts.phone(command.getPhone()));
    }
}
