package com.moduta.rental.regional.domain.rent;

import org.jspecify.annotations.Nullable;

/**
 * billing이 답한 대여 자격(API-BIL-20). 거절이면 사유만, 자격이 있으면 이용권만 있다.
 *
 * @param pass 이번 대여에 쓸 이용권
 */
public record PassEligibility(
        @Nullable PassRejection rejection, @Nullable Pass pass) {

    /** 이번 대여에 쓸 이용권. {@code rideMinutes}는 1회 이용 시간(분)이다. */
    public record Pass(String passId, int rideMinutes) {}
}
