package com.moduta.rental.regional.application.request;

import com.moduta.rental.regional.domain.request.RejectCode;
import org.jspecify.annotations.Nullable;

/** 처리 결과에 함께 저장하는 결과 코드(ERD 3.21). 다시 보내기가 반영한 회수 실패 신고를 이 코드로 찾는다. */
public final class ResultCodes {

    private static final String APPLIED = "APPLIED";

    private ResultCodes() {}

    /** 거절이면 거절 사유다. */
    public static String of(@Nullable RejectCode rejectCode) {
        return rejectCode == null ? APPLIED : rejectCode.name();
    }
}
