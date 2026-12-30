package com.moduta.rental.regional.domain.device;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 대여 중에 잠그거나 푼 단말 사건.
 *
 * @param bikeNo 그 대여의 자전거. 단말을 옮겼으면 메시지를 보낸 자전거와 다르다(D-RNT-189)
 * @param occurred 계산한 시각. 그 부팅의 기준점이 없으면 null
 * @param receivedAt 처음 받은 시각
 */
public record RideEvent(
        EventRef ref,
        String bikeNo,
        String rentalId,
        @Nullable TimeRange occurred,
        OffsetDateTime receivedAt) {}
