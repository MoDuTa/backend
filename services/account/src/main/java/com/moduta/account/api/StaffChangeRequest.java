package com.moduta.account.api;

import static com.moduta.account.domain.AccountError.ACC_INVALID_REQUEST;

import com.moduta.account.application.staff.ReissueStaffPassword.Command;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.annotation.JsonDeserialize;

/** F-ACC-13 관리자 계정 변경, F-ACC-16 배송기사 재발급. 전용 경로는 교체 입력을 받지 않는다. */
public record StaffChangeRequest(
        @JsonDeserialize(using = StrictStaffStringDeserializer.class) @Nullable
        String changeRequestId,

        @JsonDeserialize(using = StrictStaffStringDeserializer.class) @Nullable
        String action,

        @JsonDeserialize(using = StrictStaffStringDeserializer.class) @Nullable
        String newName,

        @JsonDeserialize(using = StrictStaffStringDeserializer.class) @Nullable
        String reason) {
    public Command command(boolean reissueOnly) {
        if (changeRequestId == null || reason == null || (reissueOnly && (action != null || newName != null)))
            throw ACC_INVALID_REQUEST.failure();
        String kind = reissueOnly ? "REISSUE" : action;
        if (kind == null) throw ACC_INVALID_REQUEST.failure();
        return new Command(changeRequestId, kind, newName, reason);
    }

    @Override
    public String toString() {
        return "StaffChange[redacted]";
    }
}
