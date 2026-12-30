package com.moduta.rental.regional.application.rent.dto;

import com.moduta.rental.regional.domain.rent.FailReason;
import com.moduta.rental.regional.domain.rent.RentRequestStatus;
import com.moduta.rental.regional.domain.rental.RentalPeriod;
import org.jspecify.annotations.Nullable;

/**
 * 시민에게 보여 줄 대여 요청의 결과.
 *
 * @param badge 해제 대기에 붙는 표시. 결과를 기다리는 중이면 null
 * @param rental 대여 확정일 때의 대여
 * @param failReason 실패일 때의 사유
 */
public record ReadRentRequestResult(
        String rentRequestId,
        RentRequestStatus status,
        @Nullable Badge badge,
        @Nullable RentalPeriod rental,
        @Nullable FailReason failReason,
        boolean canReportUnlockFailure) {

    /** 해제 대기의 표시(API-RNT-06 {@code badge}) */
    public enum Badge {
        /** 결과 확인 중 */
        CHECKING,
        /** 관리자 확인 중 */
        ADMIN_CHECKING
    }
}
