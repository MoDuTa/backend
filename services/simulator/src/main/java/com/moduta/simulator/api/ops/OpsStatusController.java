package com.moduta.simulator.api.ops;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.core.response.PageSlice;
import com.moduta.simulator.api.ops.dto.BeaconResponse;
import com.moduta.simulator.api.ops.dto.ConsoleActionResponse;
import com.moduta.simulator.api.ops.dto.DeviceResponse;
import com.moduta.simulator.api.ops.dto.GetMockTransactionsResponse;
import com.moduta.simulator.api.ops.dto.GetReadinessResponse;
import com.moduta.simulator.api.ops.mapper.OpsDeviceApiMapper;
import com.moduta.simulator.api.ops.mapper.OpsMockTransactionApiMapper;
import com.moduta.simulator.application.device.GetReadiness;
import com.moduta.simulator.application.device.ListBeacons;
import com.moduta.simulator.application.device.ListConsoleActions;
import com.moduta.simulator.application.device.ListDevices;
import com.moduta.simulator.application.device.dto.BeaconResult;
import com.moduta.simulator.application.device.dto.ConsoleActionResult;
import com.moduta.simulator.application.device.dto.DeviceResult;
import com.moduta.simulator.application.device.dto.ListBeaconsCommand;
import com.moduta.simulator.application.device.dto.ListConsoleActionsCommand;
import com.moduta.simulator.application.device.dto.ListDevicesCommand;
import com.moduta.simulator.application.pg.GetMockTransactions;
import com.moduta.simulator.domain.action.ConsoleTargetType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-SIM-05 시뮬레이터 상태 조회. ROOT만 쓰고, 역할은 Gateway가 확인한다. */
@RestController
@RequestMapping("/ops/simulator")
@RequiredArgsConstructor
public class OpsStatusController {

    private static final String TENANT_ID = "[0-9]{3}";
    private static final String BIKE_NO = "[0-9]{3}-[0-9]{6}";
    private static final String DEFAULT_SIZE = "50";

    private final ListDevices listDevices;
    private final ListBeacons listBeacons;
    private final GetReadiness getReadiness;
    private final GetMockTransactions getMockTransactions;
    private final ListConsoleActions listConsoleActions;
    private final OpsDeviceApiMapper mapper;
    private final OpsMockTransactionApiMapper transactionMapper;

    /** API-SIM-07 가상 단말 조회 */
    @GetMapping("/devices")
    public PageResponse<DeviceResponse> listDevices(
            @RequestParam(required = false) @Pattern(regexp = TENANT_ID) @Nullable String tenantId,
            @RequestParam(required = false) @Pattern(regexp = BIKE_NO) @Nullable String bikeNo,
            @RequestParam(required = false) @Size(min = 1, max = 40) @Nullable String stationId,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = DEFAULT_SIZE) @Min(1) @Max(200) int size) {
        PageSlice<DeviceResult, String> page = listDevices.execute(ListDevicesCommand.builder()
                .tenantId(tenantId)
                .bikeNo(bikeNo)
                .stationId(stationId)
                .cursor(cursor)
                .size(size)
                .build());
        return toPage(page, mapper::toResponse);
    }

    /** API-SIM-08 가상 비콘 조회 */
    @GetMapping("/beacons")
    public PageResponse<BeaconResponse> listBeacons(
            @RequestParam(required = false) @Pattern(regexp = TENANT_ID) @Nullable String tenantId,
            @RequestParam(required = false) @Size(min = 1, max = 40) @Nullable String stationId,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = DEFAULT_SIZE) @Min(1) @Max(200) int size) {
        PageSlice<BeaconResult, String> page = listBeacons.execute(ListBeaconsCommand.builder()
                .tenantId(tenantId)
                .stationId(stationId)
                .cursor(cursor)
                .size(size)
                .build());
        return toPage(page, mapper::toResponse);
    }

    /** API-SIM-09 준비 상태 조회 */
    @GetMapping("/readiness")
    public ApiResponse<GetReadinessResponse> getReadiness() {
        return ApiResponse.of(mapper.toResponse(getReadiness.execute()));
    }

    /** API-SIM-10 모의 거래 조회 */
    @GetMapping("/mock-transactions")
    public ApiResponse<GetMockTransactionsResponse> getMockTransactions(
            @RequestParam(required = false) @Size(min = 1, max = 40) @Nullable String paymentId,
            @RequestParam(required = false) @Size(min = 1, max = 40) @Nullable String refundId) {
        return ApiResponse.of(transactionMapper.toResponse(getMockTransactions.execute(paymentId, refundId)));
    }

    /** API-SIM-11 조작 기록 조회 */
    @GetMapping("/console-actions")
    public PageResponse<ConsoleActionResponse> listConsoleActions(
            @RequestParam(required = false) @Pattern(regexp = BIKE_NO) @Nullable String bikeNo,
            @RequestParam(required = false) @Nullable ConsoleTargetType targetType,
            @RequestParam(required = false) @Size(min = 1, max = 40) @Nullable String targetId,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = DEFAULT_SIZE) @Min(1) @Max(200) int size) {
        PageSlice<ConsoleActionResult, String> page = listConsoleActions.execute(ListConsoleActionsCommand.builder()
                .bikeNo(bikeNo)
                .targetType(targetType)
                .targetId(targetId)
                .cursor(cursor)
                .size(size)
                .build());
        return toPage(page, mapper::toResponse);
    }

    private static <T, R> PageResponse<R> toPage(PageSlice<T, String> page, Function<T, R> toResponse) {
        return PageResponse.of(page.items().stream().map(toResponse).toList(), page.nextKey(), page.size());
    }
}
