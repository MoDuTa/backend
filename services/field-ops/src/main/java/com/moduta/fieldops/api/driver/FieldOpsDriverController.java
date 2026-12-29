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
import com.moduta.fieldops.application.route.CompleteVisit;
import com.moduta.fieldops.application.route.GetDriverRoute;
import com.moduta.fieldops.application.route.SkipVisit;
import com.moduta.fieldops.application.route.UpdateDriverLocation;
import com.moduta.fieldops.application.scan.ReportFaultFound;
import com.moduta.fieldops.application.scan.ReportNotFound;
import com.moduta.fieldops.application.scan.ScanCenterIntake;
import com.moduta.fieldops.application.scan.ScanDock;
import com.moduta.fieldops.application.scan.ScanPickup;
import com.moduta.fieldops.application.scan.ScanRecover;
import com.moduta.fieldops.application.scan.dto.NotFoundCommand;
import com.moduta.fieldops.application.scan.dto.ScanCommand;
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

/** F-FOP-05·06·07·08 배송기사 홈·업무 세션·추천 동선·재배치·회수 QR 스캔. */
@Tag(name = "Driver Field-Ops", description = "배송기사 홈·업무 세션·추천 동선·재배치·회수 QR 스캔 (F-FOP-05~08)")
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
    private final GetDriverRoute route;
    private final UpdateDriverLocation updateLocation;
    private final SkipVisit skipVisit;
    private final CompleteVisit completeVisit;
    private final ScanPickup scanPickup;
    private final ScanDock scanDock;
    private final ReportFaultFound reportFaultFound;
    private final ScanRecover scanRecover;
    private final ScanCenterIntake scanCenterIntake;
    private final ReportNotFound reportNotFound;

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

    @Operation(summary = "API-FOP-22 추천 동선과 지도", description = "최신 계획 버전의 미완료 방문 순서, 세부 작업, 대여소 재고·목표를 조회한다.")
    @GetMapping("/route")
    public ApiResponse<Route> route(CurrentUser user) {
        authorize(user);
        return ApiResponse.of(mapper.toResponse(route.execute(user.userId())));
    }

    @Operation(summary = "API-FOP-23 위치 갱신", description = "기사의 최신 GPS 위치를 덮어쓰고 현재 센터 계획 버전을 반환한다.")
    @PutMapping("/location")
    public ApiResponse<LocationUpdated> location(CurrentUser user, @RequestBody DriverRequest.Location request) {
        authorize(user);
        return ApiResponse.of(mapper.toResponse(
                updateLocation.execute(user.userId(), request.latitude(), request.longitude(), request.measuredAt())));
    }

    @Operation(summary = "API-FOP-24 방문지 건너뛰기", description = "본인의 예정 대여소 방문을 건너뛰고 30분 재할당 제외와 재계산 요청을 기록한다.")
    @PostMapping("/visits/{visitId}/skip")
    public ApiResponse<Skipped> skip(
            CurrentUser user, @PathVariable String visitId, @RequestBody DriverRequest.Skip request) {
        authorize(user);
        return ApiResponse.of(mapper.toResponse(skipVisit.execute(user.userId(), visitId, request.reason())));
    }

    @Operation(summary = "API-FOP-26 정상 회수와 센터 정상 상차 스캔", description = "대여소 정상 회수 또는 소속 센터 정상 상차 QR 스캔을 처리한다.")
    @PostMapping("/scans/pickup")
    public ApiResponse<Scan> pickup(CurrentUser user, @RequestBody DriverRequest.Scan request) {
        authorize(user);
        return ApiResponse.of(mapper.toResponse(scanPickup.execute(toScanCommand(user.userId(), request))));
    }

    @Operation(
            summary = "API-FOP-27 정상 배치, 미배치 최초 거치, 센터 정상 하차 스캔",
            description = "대여소 정상 배치, 미배치 최초 거치, 소속 센터 정상 하차 QR 스캔을 처리한다.")
    @PostMapping("/scans/dock")
    public ApiResponse<Scan> dock(CurrentUser user, @RequestBody DriverRequest.Scan request) {
        authorize(user);
        return ApiResponse.of(mapper.toResponse(scanDock.execute(toScanCommand(user.userId(), request))));
    }

    @Operation(summary = "API-FOP-28 작업 중 고장 발견", description = "재배치 작업 중 발견한 자전거 고장을 rental에 반영한다.")
    @PostMapping("/scans/fault-found")
    public ApiResponse<Scan> faultFound(CurrentUser user, @RequestBody DriverRequest.FaultFound request) {
        authorize(user);
        return ApiResponse.of(mapper.toResponse(reportFaultFound.execute(toFaultCommand(user.userId(), request))));
    }

    @Operation(
            summary = "API-FOP-29 대여소 작업 완료와 센터 방문 완료",
            description = "작업 중인 방문을 완료하고 대여소 정상 재배치 확정 건이면 EV-FOP-01을 기록한다.")
    @PostMapping("/visits/{visitId}/complete")
    public ApiResponse<Completed> complete(CurrentUser user, @PathVariable String visitId) {
        authorize(user);
        return ApiResponse.of(mapper.toResponse(completeVisit.execute(user.userId(), visitId)));
    }

    @Operation(summary = "API-FOP-30 고장·신고 회수 스캔", description = "대여소 또는 대여소 밖 수동 배정 위치의 회수 대상 자전거를 QR 스캔해 적재한다.")
    @PostMapping("/scans/recover")
    public ApiResponse<Scan> recover(CurrentUser user, @RequestBody DriverRequest.Scan request) {
        authorize(user);
        return ApiResponse.of(mapper.toResponse(scanRecover.execute(toScanCommand(user.userId(), request))));
    }

    @Operation(
            summary = "API-FOP-31 소속 센터 하차(고장 입고)와 센터 직접 입고 스캔",
            description = "본인 트럭의 고장 자전거 하차 또는 소속 센터 미배치 점검 자전거 직접 입고를 처리하고 EV-FOP-02를 기록한다.")
    @PostMapping("/scans/center-intake")
    public ApiResponse<Scan> centerIntake(CurrentUser user, @RequestBody DriverRequest.Scan request) {
        authorize(user);
        return ApiResponse.of(mapper.toResponse(scanCenterIntake.execute(toScanCommand(user.userId(), request))));
    }

    @Operation(
            summary = "API-FOP-32 자전거별 미발견 보고",
            description = "배정된 현장에서 회수 대상 자전거를 찾지 못했을 때 장기 미회수 전환을 요청하고 관리자 참고 알림(EV-FOP-03)을 기록한다.")
    @PostMapping("/visits/{visitId}/bikes/{bikeNo}/not-found")
    public ApiResponse<NotFound> notFound(
            CurrentUser user,
            @RequestHeader(value = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
            @PathVariable String visitId,
            @PathVariable String bikeNo,
            @RequestBody DriverRequest.NotFound request) {
        authorize(user);
        if (idempotencyKey == null || request.memo() == null) {
            throw new BusinessException(FOP_INVALID_INPUT);
        }
        return ApiResponse.of(mapper.toResponse(reportNotFound.execute(
                new NotFoundCommand(user.userId(), idempotencyKey, visitId, bikeNo, request.memo()))));
    }

    private static ScanCommand toScanCommand(String driverId, DriverRequest.Scan req) {
        if (req.scanId() == null || req.scanType() == null || req.bikeNo() == null || req.scannedAt() == null) {
            throw new BusinessException(FOP_INVALID_INPUT);
        }
        return new ScanCommand(
                driverId,
                req.scanId(),
                req.scanType(),
                req.bikeNo(),
                req.visitId(),
                req.stationId(),
                req.centerId(),
                null,
                req.deviceLatitude(),
                req.deviceLongitude(),
                Boolean.TRUE.equals(req.isManualPlace()),
                req.scannedAt());
    }

    private static ScanCommand toFaultCommand(String driverId, DriverRequest.FaultFound req) {
        if (req.scanId() == null || req.scanType() == null || req.bikeNo() == null || req.scannedAt() == null) {
            throw new BusinessException(FOP_INVALID_INPUT);
        }
        return new ScanCommand(
                driverId,
                req.scanId(),
                req.scanType(),
                req.bikeNo(),
                req.visitId(),
                req.stationId(),
                req.centerId(),
                req.faultNote(),
                req.deviceLatitude(),
                req.deviceLongitude(),
                Boolean.TRUE.equals(req.isManualPlace()),
                req.scannedAt());
    }

    private void authorize(CurrentUser user) {
        if (user.role() != UserRole.DRIVER || !names.tenantId().orElseThrow().equals(user.tenantId())) {
            throw new BusinessException(FOP_ACCESS_DENIED);
        }
    }
}
