package com.moduta.rental.regional.application.bike;

import com.moduta.rental.regional.application.port.LongUnrecoveredEventPort;
import com.moduta.rental.regional.domain.bike.AdminNote;
import com.moduta.rental.regional.domain.bike.BikeUsage;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.bike.LongUnrecovered;
import com.moduta.rental.regional.domain.bike.UsageCause;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 찾은 미회수 자전거를 대기로 되돌린다(F-RNT-09 3·4단계). 관리자 처리, 자동 발견, 도난 뒤 반납이 함께 쓴다. */
@Component
@RequiredArgsConstructor
public class FoundBikes {

    private final BikeLocks bikes;
    private final BikeUsageRepository usages;
    private final LongUnrecoveredEventPort longUnrecoveredEvents;

    /**
     * 장기 미회수 표시도 푼다. 미회수가 될 때 건 점검은 그대로라 보통은 재고가 늘지 않는다(R-RNT-14).
     *
     * @param bike 잠그고 읽은 미회수 자전거
     * @param causeId 도난 뒤 반납이면 대여 번호. 나머지는 없다
     * @param note 관리자가 처리했을 때만 있다
     */
    public void restore(
            LockedBike bike,
            String stationId,
            UsageCause cause,
            @Nullable String causeId,
            @Nullable AdminNote note,
            OffsetDateTime now) {
        BikeUsage before = bike.usage();
        long longChangeSeq = usages.restore(before, stationId, cause, causeId, note, now);
        if (before.isLongUnrecovered()) {
            longUnrecoveredEvents.publishChanged(new LongUnrecovered(before.bikeNo(), false, longChangeSeq, now), now);
        }
        if (bike.canBeRentedWhenIdle()) {
            bikes.addToStock(stationId, now);
        }
    }
}
