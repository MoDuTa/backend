package com.moduta.account.api;

import static com.moduta.account.domain.AccountError.ACC_REQUESTER_INVALID;

import com.moduta.account.application.staff.StaffActor;
import com.moduta.common.web.user.CurrentUser;

/** F-ACC-11~16 관리자·배송기사 계정 관리에 쓰는 Gateway 확인값. */
public final class StaffHeaders {
    private StaffHeaders() {}

    public static StaffActor actor(CurrentUser user) {
        if (user.sessionId() == null || user.sessionVersion() == null) throw ACC_REQUESTER_INVALID.failure();
        return new StaffActor(
                user.userId(),
                user.role().name(),
                user.tenantId() == null ? null : user.tenantId().value(),
                user.sessionId(),
                user.sessionVersion());
    }
}
