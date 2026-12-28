package com.moduta.fieldops.api.driver;

import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_ACCESS_DENIED;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_INVALID_INPUT;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.fieldops.api.driver.dto.DriverRequest;
import com.moduta.fieldops.api.driver.dto.DriverResponse.*;
import com.moduta.fieldops.api.driver.mapper.DriverApiMapper;
import com.moduta.fieldops.application.session.EndSession;
import com.moduta.fieldops.application.session.GetDriverHome;
import com.moduta.fieldops.application.session.StartSession;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** F-FOP-05 배송기사 홈 조회와 업무 세션 시작·종료. */
@Tag(name = "Driver Field-Ops", description = "배송기사 홈 조회 및 업무 세션 관리 (F-FOP-05)")
@RestController
@RequestMapping("/driver/field-ops")
@RequiredArgsConstructor
public class FieldOpsDriverController {
    private static final String UUID_V7_REGEX = "[a-f0-9]{8}-[a-f0-9]{4}-7[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}";

    private final DeploymentNames names;
    private final DriverApiMapper mapper;
    private final GetDriverHome home;
    private final StartSession startSession;
    private final EndSession endSession;

    @Operation(summary = "API-FOP-19 홈 조회와 세션 복원", description = "활성 업무 세션, 소속 센터, 적재량, 당일 실적, 다음 추천 방문을 조회한다.")
    @GetMapping("/home")
    public ApiResponse<Home> home(CurrentUser user) {
        authorize(user);
        return ApiResponse.of(mapper.toResponse(home.execute(user.userId())));
    }

    @Operation(summary = "API-FOP-20 업무 시작", description = "활성 업무 세션을 시작하거나 이미 진행 중인 세션을 200으로 복원한다.")
    @PostMapping("/sessions/start")
    public ResponseEntity<ApiResponse<Started>> start(
            CurrentUser user, @RequestBody(required = false) DriverRequest.@Nullable Start request) {
        authorize(user);
        var result = startSession.execute(
                user.userId(),
                request == null ? null : request.latitude(),
                request == null ? null : request.longitude());
        HttpStatus status = result.isRestored() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(ApiResponse.of(mapper.toResponse(result)));
    }

    @Operation(summary = "API-FOP-21 업무 종료", description = "진행 중인 방문과 미확정 스캔이 없을 때 업무 세션을 종료하고 미착수 예정 작업을 해제한다.")
    @PostMapping("/sessions/end")
    public ApiResponse<Ended> end(CurrentUser user, @RequestBody DriverRequest.End request) {
        authorize(user);
        String sessionId = request.sessionId();
        if (sessionId == null || !sessionId.matches(UUID_V7_REGEX)) {
            throw new BusinessException(FOP_INVALID_INPUT);
        }
        return ApiResponse.of(mapper.toResponse(endSession.execute(user.userId(), sessionId)));
    }

    private void authorize(CurrentUser user) {
        if (user.role() != UserRole.DRIVER || !names.tenantId().orElseThrow().equals(user.tenantId())) {
            throw new BusinessException(FOP_ACCESS_DENIED);
        }
    }
}
