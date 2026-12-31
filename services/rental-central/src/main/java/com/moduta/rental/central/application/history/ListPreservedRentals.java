package com.moduta.rental.central.application.history;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.rental.central.application.history.dto.ListPreservedRentalsCommand;
import com.moduta.rental.central.application.history.dto.ListPreservedRentalsResult;
import com.moduta.rental.central.domain.RentalErrorCode;
import com.moduta.rental.central.domain.handover.HandoverVerificationRepository;
import com.moduta.rental.central.domain.history.DatePeriod;
import com.moduta.rental.central.domain.history.PreservedRideFilter;
import com.moduta.rental.central.domain.history.RideHistory;
import com.moduta.rental.central.domain.history.RideHistoryQueryRepository;
import com.moduta.rental.central.domain.history.RideKey;
import java.time.Period;
import java.time.ZoneId;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-12 대여·반납 내역 조회(조회 전환 후 목록). 철거한 지자체의 대여를 보존본으로 답한다. */
@Service
@RequiredArgsConstructor
public class ListPreservedRentals {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    /** 끝 날짜를 포함해 7일 */
    private static final Period DEFAULT_LENGTH = Period.ofDays(6);

    private static final Pattern STATION_ID = Pattern.compile("[0-9]{3}-[!-~]{1,36}");

    private final RideHistoryQueryRepository rides;
    private final HandoverVerificationRepository verifications;
    private final DatabaseTime databaseTime;
    private final CursorCodec cursors;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ListPreservedRentalsResult execute(ListPreservedRentalsCommand command) {
        String tenantId = command.getTenantId().value();
        DatePeriod period = DatePeriod.of(
                command.getFrom(),
                command.getTo(),
                databaseTime.now().atZone(KOREA).toLocalDate(),
                DEFAULT_LENGTH);
        if (!period.isValid()) {
            throw new BusinessException(RentalErrorCode.RNT_INVALID_REQUEST);
        }
        checkStation(command.getStationId(), tenantId);
        if (!verifications.isSwitched(tenantId)) {
            throw new BusinessException(RentalErrorCode.RNT_DETAIL_NOT_SWITCHED);
        }
        // 정한 기간이 아니라 받은 날짜를 넣는다. 기본 기간으로 보다가 자정을 넘겨도 다음 쪽을 읽을 수 있다
        Object[] conditions = {
            "API-RNT-26", tenantId, command.getFrom(), command.getTo(), command.getStationId(), command.getEndReason()
        };
        RideKey after = cursors.decode(command.getCursor(), RideKey.class, conditions);

        PageSlice<RideHistory, RideKey> page = PageSlice.of(
                rides.findPreserved(
                        tenantId,
                        new PreservedRideFilter(period, command.getStationId(), command.getEndReason()),
                        after,
                        command.getSize() + 1),
                command.getSize(),
                ride -> new RideKey(ride.getStartedAt(), ride.getRideId()));
        return new ListPreservedRentalsResult(page.items(), cursors.encode(page.nextKey(), conditions), page.size());
    }

    /** 다른 지자체의 대여소로는 거르지 못한다(E1). */
    private static void checkStation(@Nullable String stationId, String tenantId) {
        if (stationId == null) {
            return;
        }
        if (!STATION_ID.matcher(stationId).matches()) {
            throw new BusinessException(RentalErrorCode.RNT_INVALID_REQUEST);
        }
        if (!stationId.startsWith(tenantId)) {
            throw new BusinessException(RentalErrorCode.RNT_ACCESS_DENIED);
        }
    }
}
