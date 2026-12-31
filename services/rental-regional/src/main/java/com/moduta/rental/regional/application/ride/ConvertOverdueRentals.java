package com.moduta.rental.regional.application.ride;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.bike.InspectionRequests;
import com.moduta.rental.regional.application.schedule.StepFailures;
import com.moduta.rental.regional.domain.bike.BikeUsage;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.rental.OverdueRentalRepository;
import com.moduta.rental.regional.domain.rental.Rental;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import com.moduta.rental.regional.domain.rental.RentalStatus;
import com.moduta.rental.regional.domain.rental.RideEnd;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-RNT-18 연체·도난 전환. 반납 예정 시각 앞뒤로 알리고, 예정 시각이 지나면 연체로, 도난 기준이 지나면 도난 전환으로 끝낸다.
 *
 * <p>대여마다 트랜잭션을 나눠 한 건이 실패해도 나머지는 처리한다. 대여를 잠근 뒤 상태와 기한을 다시 보므로 반납이나 신고가 먼저 처리되면 바꾸지 않는다. 멈췄다 다시
 * 돌아도 한 회차에 연체와 도난 전환을 이어서 한다.
 */
@Service
@RequiredArgsConstructor
public class ConvertOverdueRentals {

    /** 알림 시점(기능명세서 0.5, D-RNT-20) */
    private static final Duration DUE_SOON = Duration.ofMinutes(15);

    private static final Duration THEFT_SOON = Duration.ofMinutes(30);

    private final OverdueRentalRepository overdueRentals;
    private final RentalRepository rentals;
    private final TheftDeadline deadline;
    private final RideEnding endings;
    private final RideNotices notices;
    private final BikeLocks bikes;
    private final BikeUsageRepository usages;
    private final InspectionRequests inspections;
    private final TransactionTemplate transaction;
    private final DatabaseTime databaseTime;

    public void execute() {
        StepFailures failures = new StepFailures();
        OffsetDateTime now = now();
        @Nullable Integer currentHours = deadline.findCurrentHours(now).orElse(null);
        // 이번 회차에 연체가 된 대여도 도난 전환까지 이어지도록 앞 단계를 마친 뒤에 다음 대상을 찾는다
        runEach("종료 15분 전 알림", overdueRentals.findDueSoon(now, now.plus(DUE_SOON)), this::noticeDueSoon, failures);
        runEach("연체 전환", overdueRentals.findOverdue(now), this::startOverdue, failures);
        runEach(
                "도난 전환 30분 전 알림",
                overdueRentals.findTheftSoon(now, now.plus(THEFT_SOON), currentHours),
                this::noticeTheftSoon,
                failures);
        runEach("도난 전환", overdueRentals.findTheftDue(now, currentHours), this::convertToTheft, failures);
        failures.throwIfAny();
    }

    private void runEach(
            String step, List<String> rentalIds, BiConsumer<Rental, OffsetDateTime> action, StepFailures failures) {
        for (String rentalId : rentalIds) {
            failures.run(
                    step + " " + rentalId,
                    () -> transaction.executeWithoutResult(status -> {
                        Rental rental = rentals.findForUpdate(rentalId).orElseThrow();
                        // 잠금을 기다리는 동안 잠근 기록이 전환 뒤의 잠금으로 판정되지 않게 잠근 뒤의 시각을 쓴다
                        action.accept(rental, now());
                    }));
        }
    }

    private void noticeDueSoon(Rental rental, OffsetDateTime now) {
        if (rental.status() == RentalStatus.RIDING && now.isBefore(rental.dueAt())) {
            notices.sendDueSoon(rental, now);
        }
    }

    private void startOverdue(Rental rental, OffsetDateTime now) {
        if (overdueRentals.markOverdueIfRiding(rental.rentalId(), now) == 0) {
            return;
        }
        // 작업이 멈췄다가 도난 기준까지 지난 뒤에 돌면 연체를 알릴 때가 아니다
        deadline.find(rental, now)
                .filter(now::isBefore)
                .ifPresent(convertAt -> notices.sendOverdueStarted(rental, convertAt, now));
    }

    private void noticeTheftSoon(Rental rental, OffsetDateTime now) {
        if (canBeConverted(rental)) {
            // 기다리는 사이 정책의 도난 기준이 길어졌으면 새 예정 시각의 30분 전에 알린다
            deadline.find(rental, now)
                    .filter(convertAt -> now.isBefore(convertAt) && !convertAt.isAfter(now.plus(THEFT_SOON)))
                    .ifPresent(convertAt -> notices.sendTheftSoon(rental, convertAt, now));
        }
    }

    private void convertToTheft(Rental rental, OffsetDateTime now) {
        boolean isDue = deadline.find(rental, now)
                .filter(convertAt -> !now.isBefore(convertAt))
                .isPresent();
        if (!canBeConverted(rental) || !isDue) {
            return;
        }
        BikeUsage usage = bikes.lock(rental.bikeNo()).orElseThrow().usage();
        if (!rental.rentalId().equals(usage.rentalId())) {
            throw new IllegalStateException("대여와 자전거의 상태가 맞지 않습니다: " + rental.rentalId());
        }
        RideEnd end = RideEnd.of(rental, EndReason.THEFT_CONVERTED, now, null);
        Optional<Integer> fee = endings.end(rental, end, now);
        usages.loseByTheft(usage, rental.rentalId(), now);
        inspections.request(rental.bikeNo(), "UNRECOVERED", rental.rentalId(), now, now);
        notices.sendTheftConverted(rental, end, fee.orElse(null), now);
    }

    /** 도난 보류 중이면 신고를 처리할 때까지 전환하지 않는다(R-RNT-11). */
    private static boolean canBeConverted(Rental rental) {
        return rental.status() == RentalStatus.OVERDUE && !rental.isTheftHold();
    }

    private OffsetDateTime now() {
        return databaseTime.now().atOffset(ZoneOffset.UTC);
    }
}
