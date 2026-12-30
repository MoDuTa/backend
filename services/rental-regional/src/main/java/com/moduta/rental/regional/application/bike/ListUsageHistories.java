package com.moduta.rental.regional.application.bike;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.rental.regional.application.bike.dto.ListUsageHistoriesResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.BikeQueryRepository;
import com.moduta.rental.regional.domain.bike.UsageHistory;
import com.moduta.rental.regional.domain.bike.UsageHistoryKey;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-13 자전거 목록·상태 이력 조회(이력). 최근 변경부터 준다. */
@Service
@RequiredArgsConstructor
public class ListUsageHistories {

    private final BikeQueryRepository bikes;
    private final CursorCodec cursors;

    @Transactional(readOnly = true)
    public ListUsageHistoriesResult execute(String bikeNo, @Nullable String cursor, int size) {
        if (!bikes.exists(bikeNo)) {
            throw new BusinessException(RentalErrorCode.RNT_BIKE_NOT_FOUND);
        }
        Object[] conditions = {"API-RNT-16", bikeNo};
        UsageHistoryKey after = cursors.decode(cursor, UsageHistoryKey.class, conditions);
        PageSlice<UsageHistory, UsageHistoryKey> page = PageSlice.of(
                bikes.findHistories(bikeNo, after, size + 1),
                size,
                history -> new UsageHistoryKey(history.getChangedAt(), history.getHistoryId()));
        return new ListUsageHistoriesResult(page.items(), cursors.encode(page.nextKey(), conditions), page.size());
    }
}
