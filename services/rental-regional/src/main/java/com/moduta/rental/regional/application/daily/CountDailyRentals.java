package com.moduta.rental.regional.application.daily;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.daily.dto.CountDailyRentalsResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.rental.DailyRentalRepository;
import com.moduta.rental.regional.domain.rental.DatePeriod;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** F-RNT-32 날짜별 대여 집계 조회(건수 대조) */
@Service
@RequiredArgsConstructor
public class CountDailyRentals {

    /** 한 번에 묻는 날짜 수(안) */
    private static final int MAX_DAYS = 31;

    private final DailySnapshotReader snapshot;
    private final DailyRentalRepository rentals;
    private final DeploymentNames names;
    private final DatabaseTime databaseTime;

    public CountDailyRentalsResult execute(DatePeriod period) {
        if (!period.isValid() || period.from().plusDays(MAX_DAYS).compareTo(period.to()) <= 0) {
            throw new BusinessException(RentalErrorCode.RNT_INVALID_REQUEST);
        }
        return snapshot.read(() -> CountDailyRentalsResult.builder()
                .tenantId(names.tenantId().orElseThrow().value())
                .baseAt(databaseTime.now().atOffset(ZoneOffset.UTC))
                .items(rentals.countEnded(period.from(), period.to()))
                .reconClosedDate(snapshot.reconClosedDate())
                .build());
    }
}
