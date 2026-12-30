package com.moduta.rental.regional.application.device.dto;

import com.moduta.rental.regional.application.rent.dto.ReadRentRequestResult;
import com.moduta.rental.regional.domain.rental.RentalRecord;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 단말 증거 전달의 답.
 *
 * @param results 요청한 순서의 증거별 접수 결과
 * @param rentRequest 증거가 가리키는 대여 요청 가운데 전달자 본인의 것. 없으면 null
 * @param rental 잠그거나 임시잠금을 푼 증거가 가리키는 본인의 대여. 없으면 null
 * @param returnDenyReason 본인 대여의 마지막 잠금이 반납 불가였을 때의 사유
 * @param isLockIncomplete 본인 대여의 마지막 잠금이 덜 잠겼는지
 */
public record DeliverDeviceEvidenceResult(
        List<Received> results,
        @Nullable ReadRentRequestResult rentRequest,
        @Nullable RentalRecord rental,
        @Nullable String returnDenyReason,
        boolean isLockIncomplete) {

    /** 증거 하나의 접수 결과 */
    public record Received(String clientRef, EvidenceResult result) {}
}
