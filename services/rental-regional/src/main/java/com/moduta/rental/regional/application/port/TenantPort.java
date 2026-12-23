package com.moduta.rental.regional.application.port;

import com.moduta.rental.regional.domain.copy.TenantStatusUpdate;
import org.jspecify.annotations.Nullable;

/** tenant의 지자체 최신 상태 확인(API-TNT-29). */
public interface TenantPort {

    /**
     * 자기 지자체의 현재 상태와 예정.
     *
     * @param reservationNo 결과를 확인할 예약 번호. 하루 한 번 대조면 null
     */
    TenantStatusUpdate getStatus(@Nullable Long reservationNo);
}
