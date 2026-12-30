package com.moduta.rental.regional.application.device;

import com.moduta.rental.regional.domain.device.DeviceKey;
import com.moduta.rental.regional.domain.device.DeviceResponse;
import com.moduta.rental.regional.domain.device.DeviceTime;
import com.moduta.rental.regional.domain.device.NotExecutedProof;
import java.util.List;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * 서명을 확인하고 푼 증거.
 *
 * @param key 서명한 단말
 * @param events 담긴 사건. 단말 응답이면 최근 사건이다
 */
record ReadEvidence(
        String clientRef,
        DeviceKey key,
        List<ReceivedEvent> events,
        @Nullable DeviceResponse response,
        @Nullable NotExecutedProof proof) {

    /** 증거에 적힌 단말의 시각 모두 */
    Stream<DeviceTime> times() {
        return Stream.concat(
                events.stream()
                        .flatMap(received -> Stream.ofNullable(received.event()))
                        .map(event -> event.time()),
                Stream.concat(
                        Stream.ofNullable(response).map(DeviceResponse::sentAt),
                        Stream.ofNullable(proof).map(NotExecutedProof::sentAt)));
    }

    /** 증거가 가리키는 대여 요청이나 대여 */
    Stream<String> requestIds() {
        return Stream.concat(
                DeviceEventRecorder.rentalIds(events).stream(),
                Stream.concat(
                        Stream.ofNullable(response).map(DeviceResponse::requestId),
                        Stream.ofNullable(proof).map(NotExecutedProof::requestId)));
    }
}
