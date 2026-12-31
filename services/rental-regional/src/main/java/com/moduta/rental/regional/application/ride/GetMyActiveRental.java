package com.moduta.rental.regional.application.ride;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.ride.dto.GetMyActiveRentalResult;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.rental.FeeItems;
import com.moduta.rental.regional.domain.rental.Rental;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import com.moduta.rental.regional.domain.rental.RentalStatus;
import com.moduta.rental.regional.domain.report.UserReport;
import com.moduta.rental.regional.domain.report.UserReportRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-10 진행 중 대여 조회(2단계, E1·E3). 시민 본인의 끝나지 않은 대여만 준다. */
@Service
@RequiredArgsConstructor
public class GetMyActiveRental {

    private final RentalRepository rentals;
    private final BikeUsageRepository usages;
    private final UserReportRepository reports;
    private final TheftDeadline deadline;
    private final DatabaseTime databaseTime;
    private final DeploymentNames names;

    /** 본인의 대여가 아니거나 끝났으면 비어 있다. 대여와 이용 상태가 같은 때의 값이게 한 스냅샷에서 읽는다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<GetMyActiveRentalResult> execute(String userId, String rentalId) {
        return rentals.find(rentalId)
                .filter(rental -> userId.equals(rental.userId()) && !rental.isEnded())
                .map(this::toResult);
    }

    private GetMyActiveRentalResult toResult(Rental rental) {
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        boolean isOverdue = rental.status() == RentalStatus.OVERDUE;
        @Nullable FeeItems items = rental.feeItems();
        return new GetMyActiveRentalResult(
                rental.rentalId(),
                names.tenantId().orElseThrow().value(),
                rental.bikeNo(),
                rental.status(),
                usages.get(rental.bikeNo()).status(),
                rental.startedAt(),
                rental.dueAt(),
                isOverdue
                        ? 0
                        : Math.max(0, Duration.between(now, rental.dueAt()).toSeconds()),
                isOverdue && items != null ? items.calculate(rental.dueAt(), now) : null,
                rental.isTheftHold() ? null : deadline.find(rental, now).orElse(null),
                rental.isTheftHold(),
                reports.findByRental(rental.rentalId()).stream().noneMatch(UserReport::isReceived));
    }
}
