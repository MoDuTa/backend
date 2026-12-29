package com.moduta.rental.regional.application.rental;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.rental.regional.application.rental.dto.ListRentalsCommand;
import com.moduta.rental.regional.application.rental.dto.ListRentalsResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.rental.DatePeriod;
import com.moduta.rental.regional.domain.rental.RentalFilter;
import com.moduta.rental.regional.domain.rental.RentalKey;
import com.moduta.rental.regional.domain.rental.RentalQueryRepository;
import com.moduta.rental.regional.domain.rental.RentalRecord;
import com.moduta.rental.regional.domain.rental.RentalStatus;
import java.time.Period;
import java.time.ZoneId;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-12 대여·반납 내역 조회(목록). 진행 중인 대여와 끝난 대여, 이관 대여를 시작 시각의 역순으로 준다. */
@Service
@RequiredArgsConstructor
public class ListRentals {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    /** 끝 날짜를 포함해 7일 */
    private static final Period DEFAULT_LENGTH = Period.ofDays(6);

    private static final Pattern STATION_ID = Pattern.compile("[0-9]{3}-[!-~]{1,36}");

    private final RentalQueryRepository rentals;
    private final DatabaseTime databaseTime;
    private final CursorCodec cursors;
    private final DeploymentNames names;

    @Transactional(readOnly = true)
    public ListRentalsResult execute(ListRentalsCommand command) {
        DatePeriod period = DatePeriod.of(
                command.getFrom(),
                command.getTo(),
                databaseTime.now().atZone(KOREA).toLocalDate(),
                DEFAULT_LENGTH);
        if (!period.isValid() || !isRentalUsage(command.getUsageStatus())) {
            throw new BusinessException(RentalErrorCode.RNT_INVALID_REQUEST);
        }
        checkStation(command.getStationId());
        // 정한 기간이 아니라 받은 날짜를 넣는다. 기본 기간으로 보다가 자정을 넘겨도 다음 쪽을 읽을 수 있다
        Object[] conditions = {
            "API-RNT-13",
            command.getFrom(),
            command.getTo(),
            command.getStationId(),
            command.getEndReason(),
            command.getStatus(),
            command.getUsageStatus()
        };
        RentalKey after = cursors.decode(command.getCursor(), RentalKey.class, conditions);

        PageSlice<RentalRecord, RentalKey> page = PageSlice.of(
                rentals.find(
                        new RentalFilter(
                                command.getFrom() == null && isOpenOnly(command) ? null : period.startsAt(),
                                period.endsBefore(),
                                command.getStationId(),
                                command.getEndReason(),
                                command.getStatus(),
                                command.getUsageStatus()),
                        after,
                        command.getSize() + 1),
                command.getSize(),
                rental -> new RentalKey(rental.getStartedAt(), rental.getRentalId()));
        return new ListRentalsResult(page.items(), cursors.encode(page.nextKey(), conditions), page.size());
    }

    /** 진행 중인 대여만 찾는지. 신고 처리를 기다리는 대여는 기본 기간보다 오래 진행 중일 수 있어 기본 기간을 적용하지 않는다. */
    private static boolean isOpenOnly(ListRentalsCommand command) {
        return command.getUsageStatus() != null
                || command.getStatus() == RentalStatus.RIDING
                || command.getStatus() == RentalStatus.OVERDUE;
    }

    /** 대여에 묶인 자전거의 이용 상태는 대여 중과 임시잠금뿐이다. */
    private static boolean isRentalUsage(@Nullable UsageStatus usageStatus) {
        return usageStatus == null || usageStatus == UsageStatus.RIDING || usageStatus == UsageStatus.TEMP_LOCKED;
    }

    /** 다른 지자체의 대여소로는 거르지 못한다(E1). */
    private void checkStation(@Nullable String stationId) {
        if (stationId == null) {
            return;
        }
        if (!STATION_ID.matcher(stationId).matches()) {
            throw new BusinessException(RentalErrorCode.RNT_INVALID_REQUEST);
        }
        if (!stationId.startsWith(names.tenantId().orElseThrow().value())) {
            throw new BusinessException(RentalErrorCode.RNT_ACCESS_DENIED);
        }
    }
}
