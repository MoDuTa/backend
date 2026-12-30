package com.moduta.rental.regional.application.bike;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.rental.regional.application.bike.dto.ListUnrecoveredBikesCommand;
import com.moduta.rental.regional.application.bike.dto.ListUnrecoveredBikesResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.BikeQueryRepository;
import com.moduta.rental.regional.domain.bike.UnrecoveredBike;
import com.moduta.rental.regional.domain.bike.UnrecoveredFilter;
import com.moduta.rental.regional.domain.bike.UnrecoveredKey;
import com.moduta.rental.regional.domain.rental.DatePeriod;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-14 도난·분실 목록 조회. 미회수 자전거를 최근에 미회수가 된 것부터 준다. */
@Service
@RequiredArgsConstructor
public class ListUnrecoveredBikes {

    private final BikeQueryRepository bikes;
    private final CursorCodec cursors;

    @Transactional(readOnly = true)
    public ListUnrecoveredBikesResult execute(ListUnrecoveredBikesCommand command) {
        DatePeriod period = DatePeriod.ofOpen(command.getFrom(), command.getTo());
        if (!period.isValid()) {
            throw new BusinessException(RentalErrorCode.RNT_INVALID_REQUEST);
        }
        Object[] conditions = {
            "API-RNT-17",
            command.getUnrecoveredReason(),
            command.getIsLongUnrecovered(),
            command.getFrom(),
            command.getTo()
        };
        UnrecoveredKey after = cursors.decode(command.getCursor(), UnrecoveredKey.class, conditions);
        PageSlice<UnrecoveredBike, UnrecoveredKey> page = PageSlice.of(
                bikes.findUnrecovered(
                        new UnrecoveredFilter(
                                command.getUnrecoveredReason(),
                                command.getIsLongUnrecovered(),
                                period.startsAt(),
                                period.endsBefore()),
                        after,
                        command.getSize() + 1),
                command.getSize(),
                bike -> new UnrecoveredKey(bike.getUnrecoveredAt(), bike.getBikeNo()));
        return new ListUnrecoveredBikesResult(page.items(), cursors.encode(page.nextKey(), conditions), page.size());
    }
}
