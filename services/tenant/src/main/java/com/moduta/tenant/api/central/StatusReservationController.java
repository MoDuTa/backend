package com.moduta.tenant.api.central;

import static com.moduta.tenant.domain.TenantError.*;

import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.tenant.api.central.ReservationMapper.Request;
import com.moduta.tenant.application.tenant.*;
import com.moduta.tenant.application.tenant.StatusReservations.*;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** F-TNT-05 운영 중지 예정 관리, F-TNT-06 운영 종료 예정 관리 */
@RestController
@RequiredArgsConstructor
public class StatusReservationController {
    private final ManagePauseReservation pause;
    private final ManageEndReservation end;
    private final BusinessNumbers numbers;
    private final ReservationMapper mapper;
    private static final String PAUSE = "/{area:admin|central}/tenant/tenants/{id}/pause-reservations";
    private static final String END = "/central/tenant/tenants/{id}/end-reservations";
    private static final String REPLACE = "/{number}/replacements";
    private static final String CANCEL = "/{number}/cancellations";

    private ResponseEntity<ApiResponse<Result>> change(@Nullable String area, Command command) {
        if (area != null && command.role() != (area.equals("admin") ? UserRole.TENANT_MASTER : UserRole.CENTRAL_MASTER))
            throw TNT_FORBIDDEN.failure();
        var result = area == null ? end.execute(command) : pause.execute(command);
        return ResponseEntity.status(command.action() == Action.CANCEL ? 200 : 201)
                .body(ApiResponse.of(result));
    }

    // API-TNT-09·23·26 중지·종료 예정 등록
    @PostMapping({PAUSE, END})
    public ResponseEntity<ApiResponse<Result>> schedule(
            @PathVariable(required = false) @Nullable String area,
            @PathVariable String id,
            CurrentUser user,
            @RequestBody Request body) {
        return change(area, mapper.command(body, id, user, Action.SCHEDULE, null));
    }

    // API-TNT-10·24·27 중지·종료 예정 교체
    @PostMapping({PAUSE + REPLACE, END + REPLACE})
    public ResponseEntity<ApiResponse<Result>> replace(
            @PathVariable(required = false) @Nullable String area,
            @PathVariable String id,
            @PathVariable long number,
            CurrentUser user,
            @RequestBody Request body) {
        return change(area, mapper.command(body, id, user, Action.REPLACE, number));
    }

    // API-TNT-11·25·28 중지·종료 예정 취소
    @PostMapping({PAUSE + CANCEL, END + CANCEL})
    public ResponseEntity<ApiResponse<Result>> cancel(
            @PathVariable(required = false) @Nullable String area,
            @PathVariable String id,
            @PathVariable long number,
            CurrentUser user,
            @RequestBody Request body) {
        return change(area, mapper.command(body, id, user, Action.CANCEL, number));
    }

    @ExceptionHandler(TooEarly.class)
    ResponseEntity<?> tooEarly(TooEarly error) {
        var code = TNT_EFFECTIVE_AT_TOO_EARLY;
        return ResponseEntity.status(code.getStatus())
                .body(Map.of(
                        "code",
                        code.name(),
                        "message",
                        code.getMessage(),
                        "requestId",
                        Objects.requireNonNullElseGet(LogContext.requestId(), numbers::next),
                        "details",
                        Map.of("earliestEffectiveAt", error.earliest)));
    }
}
