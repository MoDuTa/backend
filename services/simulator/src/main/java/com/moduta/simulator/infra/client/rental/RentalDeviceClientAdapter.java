package com.moduta.simulator.infra.client.rental;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.simulator.application.port.DeviceMessagePort;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.infra.client.rental.dto.DeviceEventsClientRequest;
import com.moduta.simulator.infra.client.rental.dto.DeviceEventsClientResponse;
import com.moduta.simulator.infra.client.rental.dto.SignedValueClientRequest;
import java.util.List;
import java.util.function.BiFunction;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

/** 지역 rental의 단말 메시지 수신(API-RNT-11·12). 자전거 식별번호로 지역을 고르는 것은 Gateway가 한다. */
@Component
@RequiredArgsConstructor
class RentalDeviceClientAdapter implements DeviceMessagePort {

    private static final String GATEWAY = ServiceModule.GATEWAY.moduleName();
    private static final int OK = 200;

    private final RentalDeviceClient client;

    @Override
    public long sendEvents(String bikeNo, String deviceKey, SignedValue message, List<SignedValue> events) {
        return send(client::sendEvents, bikeNo, deviceKey, message, events);
    }

    @Override
    public long sendStatusReport(String bikeNo, String deviceKey, SignedValue message, List<SignedValue> events) {
        return send(client::sendStatusReport, bikeNo, deviceKey, message, events);
    }

    private static long send(
            BiFunction<String, DeviceEventsClientRequest, @Nullable ApiResponse<@Nullable DeviceEventsClientResponse>>
                    call,
            String bikeNo,
            String deviceKey,
            SignedValue message,
            List<SignedValue> events) {
        DeviceEventsClientRequest request = DeviceEventsClientRequest.builder()
                .deviceKey(deviceKey)
                .signedPayload(message.encodedPayload())
                .signature(message.encodedSignature())
                .events(events.stream().map(SignedValueClientRequest::from).toList())
                .build();
        ApiResponse<@Nullable DeviceEventsClientResponse> response;
        try {
            response = call.apply(bikeNo, request);
        } catch (RestClientException e) {
            // 연결 실패, 시간 초과, 읽을 수 없는 본문. 확인 순번을 받지 못한 것은 모두 같다(S1 E2)
            throw RemoteCallException.noResponse(GATEWAY, e);
        }
        Long ackSeq = response == null || response.data() == null
                ? null
                : response.data().getAckSeq();
        if (ackSeq == null || ackSeq < 0) {
            throw RemoteCallException.error(GATEWAY, OK, null);
        }
        return ackSeq;
    }
}
