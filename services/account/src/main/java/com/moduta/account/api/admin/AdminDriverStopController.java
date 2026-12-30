package com.moduta.account.api.admin;

import static com.moduta.account.api.StaffHeaders.actor;

import com.moduta.account.api.StrictStaffStringDeserializer;
import com.moduta.account.application.staff.StopDriver;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.annotation.JsonDeserialize;

/** F-ACC-17 배송기사 계정 사용 중지. API-ACC-40. */
@RestController
@RequiredArgsConstructor
public class AdminDriverStopController {
    private final StopDriver stop;

    public record Request(
            @JsonDeserialize(using = StrictStaffStringDeserializer.class)
            String submissionId,

            @JsonDeserialize(using = StrictStaffStringDeserializer.class)
            String reason) {
        @Override
        public String toString() {
            return "Request[redacted]";
        }
    }

    @PostMapping("/admin/account/drivers/{driverId}/stops")
    public ApiResponse<StopDriver.Result> stop(
            CurrentUser user, @PathVariable String driverId, @RequestBody Request request) {
        return ApiResponse.of(
                stop.execute(actor(user), new StopDriver.Command(driverId, request.submissionId(), request.reason())));
    }
}
