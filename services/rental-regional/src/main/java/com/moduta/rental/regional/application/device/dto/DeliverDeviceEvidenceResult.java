package com.moduta.rental.regional.application.device.dto;

import com.moduta.rental.regional.application.rent.dto.ReadRentRequestResult;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 단말 증거 전달의 답.
 *
 * @param results 요청한 순서의 증거별 접수 결과
 * @param rentRequest 증거가 가리키는 대여 요청 가운데 전달자 본인의 것. 없으면 null
 */
public record DeliverDeviceEvidenceResult(
        List<Received> results, @Nullable ReadRentRequestResult rentRequest) {

    /** 증거 하나의 접수 결과 */
    public record Received(String clientRef, EvidenceResult result) {}
}
