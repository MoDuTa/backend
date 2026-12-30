package com.moduta.rental.regional.application.ride;

import com.moduta.rental.regional.domain.anomaly.AnomalyRepository;
import com.moduta.rental.regional.domain.device.DeviceEventRepository;
import com.moduta.rental.regional.domain.device.RideEvent;
import com.moduta.rental.regional.domain.rental.CorrectionCause;
import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.rental.EventRetention;
import com.moduta.rental.regional.domain.rental.Rental;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import com.moduta.rental.regional.domain.rental.RideEnd;
import com.moduta.rental.regional.domain.report.RentalEvidenceRepository;
import com.moduta.rental.regional.domain.report.UserReport;
import com.moduta.rental.regional.domain.report.UserReportRepository;
import java.time.OffsetDateTime;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 관리자 반납 보정으로 끝난 대여의 늦은 잠금으로 종료 시각을 앞당긴다(F-RNT-03 A4, D-RNT-181). */
@Component
@RequiredArgsConstructor
public class AdminReturnCorrection {

    private final RentalRepository rentals;
    private final RentalEvidenceRepository evidences;
    private final UserReportRepository reports;
    private final DeviceEventRepository deviceEvents;
    private final LockTimes lockTimes;
    private final RideEnding endings;
    private final AnomalyRepository anomalies;

    /** 한 번에 온 사건을 모두 저장하고 해제 기록까지 판정한 뒤에 부른다. 그 잠금 뒤에 풀린 기록이 함께 왔을 수 있다. */
    public void settle(LateLock lock, OffsetDateTime now) {
        RideEvent event = lock.event();
        OffsetDateTime lockedAt = lock.time().lockedAt();
        Rental rental = rentals.findForUpdate(event.rentalId()).orElseThrow();
        if (!canMoveEarlier(rental, event, lockedAt, now)) {
            anomalies.insertIfAbsent(LateLock.anomaly(rental, event, lock.time(), now));
            return;
        }
        lockTimes.leaveGap(rental, event, lock.time(), now);
        deviceEvents.markApplied(event.ref());
        endings.correct(
                rental,
                RideEnd.of(rental, EndReason.ADMIN_RETURN, lockedAt, rental.returnStationId()),
                CorrectionCause.EVIDENCE_RETURN,
                now);
    }

    private boolean canMoveEarlier(Rental rental, RideEvent event, OffsetDateTime lockedAt, OffsetDateTime now) {
        return lockedAt.isBefore(Objects.requireNonNull(rental.endedAt()))
                && evidences.isFinalLock(rental.rentalId(), event.ref())
                && EventRetention.isKept(
                        rental.startedAt(),
                        rental.endReason(),
                        rental.theftConvertedAt(),
                        hasReceivedReport(rental.rentalId()),
                        now);
    }

    private boolean hasReceivedReport(String rentalId) {
        return reports.findByRental(rentalId).stream().anyMatch(UserReport::isReceived);
    }
}
