package com.moduta.rental.regional.application.rental;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.rental.dto.GetMyRideResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.migration.MigratedRental;
import com.moduta.rental.regional.domain.migration.MigratedRentalRepository;
import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.rental.RentalQueryRepository;
import com.moduta.rental.regional.domain.rental.RentalRecord;
import com.moduta.rental.regional.domain.report.UserReportRepository;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-11 이용 내역 조회(3단계, 조회 전환 전). 본인의 끝난 대여나 이관 대여 한 건의 상세를 준다. */
@Service
@RequiredArgsConstructor
public class GetMyRide {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    private final RentalQueryRepository rentals;
    private final MigratedRentalRepository migratedRentals;
    private final UserReportRepository reports;
    private final DatabaseTime databaseTime;
    private final DeploymentNames names;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public GetMyRideResult execute(String rideId, String userId) {
        String tenantId = names.tenantId().orElseThrow().value();
        if (!rideId.startsWith(tenantId + "-")) {
            throw new BusinessException(RentalErrorCode.RNT_TENANT_MISMATCH);
        }
        OffsetDateTime detailFrom = detailFrom();
        Optional<GetMyRideResult> ride = rentals.findMineEnded(rideId, userId)
                .map(rental -> toResult(rental, tenantId))
                .or(() -> migratedRentals.findMine(rideId, userId).map(rental -> toResult(rental, tenantId)));
        return ride.filter(found -> !found.getEndedAt().isBefore(detailFrom))
                .orElseThrow(() -> new BusinessException(RentalErrorCode.RNT_RIDE_NOT_FOUND));
    }

    /** 이때부터 끝난 대여만 상세를 연다. 오늘의 1년 전 날짜가 시작되는 시각이고, 그날이 없으면 그달 말일이다(D-RNT-197·213). */
    private OffsetDateTime detailFrom() {
        ZonedDateTime now = databaseTime.now().atZone(KOREA);
        return now.toLocalDate().minusYears(1).atStartOfDay(KOREA).toOffsetDateTime();
    }

    private GetMyRideResult toResult(RentalRecord rental, String tenantId) {
        OffsetDateTime endedAt = Objects.requireNonNull(rental.getEndedAt());
        EndReason endReason = Objects.requireNonNull(rental.getEndReason());
        return GetMyRideResult.builder()
                .rideId(rental.getRentalId())
                .tenantId(tenantId)
                .bikeNo(rental.getBikeNo())
                .startedAt(rental.getStartedAt())
                .endedAt(endedAt)
                .rentStationId(rental.getRentStationId())
                .returnStationId(rental.getReturnStationId())
                .endReason(endReason)
                .feeAmount(rental.getFeeAmount())
                .reports(reports.findByRental(rental.getRentalId()))
                .build();
    }

    private static GetMyRideResult toResult(MigratedRental rental, String tenantId) {
        return GetMyRideResult.builder()
                .rideId(rental.getHistoryId())
                .tenantId(tenantId)
                .bikeNo(rental.getBikeNo())
                .startedAt(rental.getStartedAt())
                .endedAt(rental.getEndedAt())
                .rentStationId(rental.getRentStationId())
                .returnStationId(rental.getReturnStationId())
                .endReason(rental.getEndReason())
                .feeAmount(rental.getLegacyFee())
                .legacyFeeUnit(rental.getLegacyFeeUnit())
                .reports(List.of())
                .build();
    }
}
