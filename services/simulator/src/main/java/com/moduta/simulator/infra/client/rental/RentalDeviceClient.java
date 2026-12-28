package com.moduta.simulator.infra.client.rental;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.simulator.infra.client.rental.dto.DeviceEventsClientRequest;
import com.moduta.simulator.infra.client.rental.dto.DeviceEventsClientResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/** 지역 rental의 단말 메시지 수신. Gateway를 거치고 실물 단말처럼 로그인 정보와 내부 헤더를 붙이지 않는다(D-SIM-16). */
public interface RentalDeviceClient {

    /** API-RNT-11. 응답을 2xx로 받았어도 본문이 비어 있으면 null이다. */
    @PostExchange("/api/device/rental/bikes/{bikeNo}/events")
    @Nullable
    ApiResponse<@Nullable DeviceEventsClientResponse> sendEvents(
            @PathVariable String bikeNo, @RequestBody DeviceEventsClientRequest request);

    /** API-RNT-12. 요청과 응답의 겉모양이 API-RNT-11과 같다. */
    @PostExchange("/api/device/rental/bikes/{bikeNo}/status-reports")
    @Nullable
    ApiResponse<@Nullable DeviceEventsClientResponse> sendStatusReport(
            @PathVariable String bikeNo, @RequestBody DeviceEventsClientRequest request);
}
