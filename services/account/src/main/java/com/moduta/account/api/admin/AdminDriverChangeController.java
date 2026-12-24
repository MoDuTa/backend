package com.moduta.account.api.admin;

import static com.moduta.account.api.StaffHeaders.actor;
import static com.moduta.account.domain.AccountError.ACC_INVALID_REQUEST;

import com.moduta.account.api.StrictStaffStringDeserializer;
import com.moduta.account.application.staff.ChangeDriver;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.annotation.JsonDeserialize;

/** F-ACC-16 배송기사 정보 수정·재개·재발급. API-ACC-37 수정, API-ACC-38 재개. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/account/drivers/{driverId}")
public class AdminDriverChangeController {
    private final ChangeDriver change;

    public record EditRequest(
            @JsonDeserialize(using = StrictStaffStringDeserializer.class) @Nullable
            String name,

            @JsonDeserialize(using = StrictStaffStringDeserializer.class) @Nullable
            String phone) {
        @Override
        public String toString() {
            return "EditRequest[redacted]";
        }
    }

    public record ResumeRequest(
            @JsonDeserialize(using = StrictStaffStringDeserializer.class) @Nullable
            String stopRequestId) {}

    @PatchMapping
    public ApiResponse<ChangeDriver.Result> update(
            CurrentUser user, @PathVariable String driverId, @RequestBody EditRequest request) {
        return ApiResponse.of(
                change.execute(actor(user), driverId, new ChangeDriver.Edit(request.name(), request.phone())));
    }

    @PostMapping("/resumes")
    public ApiResponse<ChangeDriver.Result> resume(
            CurrentUser user, @PathVariable String driverId, @RequestBody ResumeRequest request) {
        if (request.stopRequestId() == null) throw ACC_INVALID_REQUEST.failure();
        return ApiResponse.of(change.execute(actor(user), driverId, new ChangeDriver.Resume(request.stopRequestId())));
    }
}
