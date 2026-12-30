package com.moduta.rental.regional.application.bike;

import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.rental.regional.application.bike.dto.ListBikesResult;
import com.moduta.rental.regional.domain.bike.BikeFilter;
import com.moduta.rental.regional.domain.bike.BikeQueryRepository;
import com.moduta.rental.regional.domain.bike.BikeRecord;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-13 자전거 목록·상태 이력 조회(목록). 다른 지자체의 자전거 번호로 찾으면 결과가 없다(E1). */
@Service
@RequiredArgsConstructor
public class ListBikes {

    private final BikeQueryRepository bikes;
    private final StationCondition stations;
    private final CursorCodec cursors;

    @Transactional(readOnly = true)
    public ListBikesResult execute(BikeFilter filter, @Nullable String cursor, int size) {
        stations.check(filter.stationId());
        Object[] conditions = {
            "API-RNT-15", filter.bikeNo(), filter.stationId(), filter.usageStatus(), filter.isSignalLost()
        };
        String after = cursors.decode(cursor, String.class, conditions);
        PageSlice<BikeRecord, String> page =
                PageSlice.of(bikes.find(filter, after, size + 1), size, BikeRecord::getBikeNo);
        return new ListBikesResult(page.items(), cursors.encode(page.nextKey(), conditions), page.size());
    }
}
