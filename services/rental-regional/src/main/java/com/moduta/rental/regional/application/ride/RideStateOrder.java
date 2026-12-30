package com.moduta.rental.regional.application.ride;

import com.moduta.rental.regional.domain.bike.BikeUsage;
import com.moduta.rental.regional.domain.copy.BikeCopyRepository;
import com.moduta.rental.regional.domain.device.EventRef;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 대여 중과 임시잠금 사이를 바꾸는 단말 사건의 앞뒤(부록 B.1). 자전거를 잠근 뒤에 본다. */
@Component
@RequiredArgsConstructor
class RideStateOrder {

    private final BikeCopyRepository copies;

    /**
     * 이용 상태를 마지막으로 바꾼 사건보다 앞선 사건인지.
     *
     * <p>단말이 바뀌었으면 순번을 비교할 수 없어 지금 달린 단말의 사건을 뒤로 본다.
     */
    boolean isStale(BikeUsage usage, EventRef event) {
        @Nullable EventRef last = usage.stateEvent();
        if (last == null) {
            return false;
        }
        return last.key().equals(event.key())
                ? event.eventSeq() <= last.eventSeq()
                : copies.lockIfCurrentKey(usage.bikeNo(), last.key().bytes());
    }
}
