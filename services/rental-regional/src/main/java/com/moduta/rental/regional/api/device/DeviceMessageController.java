package com.moduta.rental.regional.api.device;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.rental.regional.api.device.dto.ReceiveDeviceMessageResponse;
import com.moduta.rental.regional.api.device.dto.ReceiveEventsRequest;
import com.moduta.rental.regional.api.device.dto.ReceiveStatusReportRequest;
import com.moduta.rental.regional.api.device.mapper.DeviceMessageApiMapper;
import com.moduta.rental.regional.application.device.ReceiveDeviceEvents;
import com.moduta.rental.regional.application.device.ReceiveStatusReport;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-RNT-16 단말 메시지 수신. 로그인이 없고, 보낸 단말은 본문의 서명으로 확인한다. */
@RestController
@RequestMapping("/device/rental/bikes/{bikeNo}")
@RequiredArgsConstructor
public class DeviceMessageController {

    private static final String BIKE_NO = "[0-9]{3}-[0-9]{6}";

    private final ReceiveDeviceEvents receiveDeviceEvents;
    private final ReceiveStatusReport receiveStatusReport;
    private final DeviceMessageApiMapper mapper;

    /** API-RNT-11 단말 사건 기록 수신 */
    @PostMapping("/events")
    public ApiResponse<ReceiveDeviceMessageResponse> receiveEvents(
            @PathVariable @Pattern(regexp = BIKE_NO) String bikeNo, @Valid @RequestBody ReceiveEventsRequest request) {
        return ApiResponse.of(mapper.toResponse(receiveDeviceEvents.execute(mapper.toCommand(bikeNo, request))));
    }

    /** API-RNT-12 단말 상태 보고 수신 */
    @PostMapping("/status-reports")
    public ApiResponse<ReceiveDeviceMessageResponse> receiveStatusReport(
            @PathVariable @Pattern(regexp = BIKE_NO) String bikeNo,
            @Valid @RequestBody ReceiveStatusReportRequest request) {
        return ApiResponse.of(mapper.toResponse(receiveStatusReport.execute(mapper.toCommand(bikeNo, request))));
    }
}
