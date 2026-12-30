package com.moduta.rental.regional.application.rent;

import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.rent.PassRejection;

/** billing의 거절을 시민에게 안내할 오류 코드로 옮긴다(API 명세서 3.28). */
final class RentRejections {

    private RentRejections() {}

    static RentalErrorCode of(PassRejection rejection) {
        return switch (rejection) {
            case ARREARS -> RentalErrorCode.RNT_UNPAID_EXISTS;
            case WITHDRAWAL_IN_PROGRESS -> RentalErrorCode.RNT_WITHDRAWAL_IN_PROGRESS;
            case PASS_REQUIRED -> RentalErrorCode.RNT_PASS_REQUIRED;
            case PASS_REFUNDING -> RentalErrorCode.RNT_PASS_REFUNDING;
            case USAGE_CLOSED -> RentalErrorCode.RNT_ATTEMPT_CLOSED;
        };
    }
}
