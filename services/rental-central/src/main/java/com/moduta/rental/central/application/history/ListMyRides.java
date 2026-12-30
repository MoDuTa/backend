package com.moduta.rental.central.application.history;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.rental.central.application.history.dto.ListMyRidesCommand;
import com.moduta.rental.central.application.history.dto.ListMyRidesResult;
import com.moduta.rental.central.application.history.dto.MyRideResult;
import com.moduta.rental.central.domain.RentalErrorCode;
import com.moduta.rental.central.domain.history.DatePeriod;
import com.moduta.rental.central.domain.history.DetailSource;
import com.moduta.rental.central.domain.history.RideHistory;
import com.moduta.rental.central.domain.history.RideHistoryQueryRepository;
import com.moduta.rental.central.domain.history.RideKey;
import com.moduta.rental.central.domain.history.RideVisibility;
import java.time.Period;
import java.time.ZoneId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-11 이용 내역 조회(1·2단계). 모든 지자체에서 끝난 본인의 대여를 종료 시각의 역순으로 준다. */
@Service
@RequiredArgsConstructor
public class ListMyRides {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    private static final Period DEFAULT_LENGTH = Period.ofMonths(3);

    private final RideHistoryQueryRepository rides;
    private final DatabaseTime databaseTime;
    private final CursorCodec cursors;

    @Transactional(readOnly = true)
    public ListMyRidesResult execute(ListMyRidesCommand command) {
        RideVisibility visibility = RideVisibility.at(databaseTime.now().atZone(KOREA));
        DatePeriod period = DatePeriod.of(command.getFrom(), command.getTo(), visibility.today(), DEFAULT_LENGTH);
        if (!period.isValid()) {
            throw new BusinessException(RentalErrorCode.RNT_INVALID_REQUEST);
        }
        if (period.isLongerThanYear()) {
            throw new BusinessException(RentalErrorCode.RNT_PERIOD_TOO_LONG);
        }
        // 정한 기간이 아니라 받은 날짜를 넣는다. 기본 기간으로 보다가 자정을 넘겨도 다음 쪽을 읽을 수 있다
        Object[] conditions = {"API-RNT-24", command.getUserId(), command.getFrom(), command.getTo()};
        RideKey after = cursors.decode(command.getCursor(), RideKey.class, conditions);

        PageSlice<RideHistory, RideKey> page = PageSlice.of(
                rides.findMine(command.getUserId(), period, visibility, after, command.getSize() + 1),
                command.getSize(),
                ride -> new RideKey(ride.getEndedAt(), ride.getRideId()));
        return new ListMyRidesResult(
                page.items().stream().map(ride -> toResult(ride, visibility)).toList(),
                cursors.encode(page.nextKey(), conditions),
                page.size());
    }

    private static MyRideResult toResult(RideHistory ride, RideVisibility visibility) {
        MyRideResult.MyRideResultBuilder result = MyRideResult.builder()
                .rideId(ride.getRideId())
                .tenantId(ride.getTenantId())
                .startedAt(ride.getStartedAt())
                .endedAt(ride.getEndedAt())
                .feeAmount(ride.getFeeAmount())
                .legacyFeeUnit(ride.getLegacyFeeUnit());
        if (visibility.hasDetail(ride.getEndedAt())) {
            result.bikeNo(ride.getBikeNo())
                    .rentStationId(ride.getRentStationId())
                    .returnStationId(ride.getReturnStationId())
                    .endReason(ride.getEndReason())
                    .detailSource(ride.isSwitched() ? DetailSource.CENTRAL : DetailSource.REGION);
        }
        return result.build();
    }
}
