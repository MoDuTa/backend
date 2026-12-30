package com.moduta.rental.regional.application.rental;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.rental.dto.GetRentalResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.rental.RentalQueryRepository;
import com.moduta.rental.regional.domain.rental.RentalRecord;
import com.moduta.rental.regional.domain.rental.RentalStatus;
import com.moduta.rental.regional.domain.report.CorrectionEnd;
import com.moduta.rental.regional.domain.report.LastLock;
import com.moduta.rental.regional.domain.report.RentalEvidenceRepository;
import com.moduta.rental.regional.domain.report.UserReport;
import com.moduta.rental.regional.domain.report.UserReportRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-12 대여·반납 내역 조회(상세). 요금 정정 이력과 신고 결과, 신고를 처리할 때 볼 자료를 붙인다. */
@Service
@RequiredArgsConstructor
public class GetRental {

    /** 단말 기록을 두는 기간(ERD 6장) */
    private static final Duration EVENT_RETENTION = Duration.ofDays(90);
    /** 도난 전환 뒤 반납 확인 실패를 신고할 수 있는 기간. 이 동안은 단말 기록을 지우지 않는다 */
    private static final Duration REPORT_PERIOD_AFTER_THEFT = Duration.ofDays(7);

    private final RentalQueryRepository rentals;
    private final UserReportRepository userReports;
    private final RentalEvidenceRepository evidence;
    private final DatabaseTime databaseTime;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public GetRentalResult execute(String rentalId) {
        return rentals.find(rentalId)
                .map(this::toResult)
                .or(() -> rentals.findMigrated(rentalId).map(GetRental::toMigratedResult))
                .orElseThrow(() -> new BusinessException(RentalErrorCode.RNT_RENTAL_NOT_FOUND));
    }

    /** 이관 대여는 확정 차수, 신고, 단말 기록이 없다(D-RNT-215). */
    private static GetRentalResult toMigratedResult(RentalRecord rental) {
        return new GetRentalResult(rental, List.of(), List.of(), null, null, null);
    }

    private GetRentalResult toResult(RentalRecord rental) {
        String rentalId = rental.getRentalId();
        List<UserReport> reports = userReports.findByRental(rentalId);
        // 같은 대상에 처리 전 신고는 하나뿐이다
        Optional<UserReport> received =
                reports.stream().filter(UserReport::isReceived).findFirst();
        @Nullable LastLock lastLock = evidence.findLastLock(rentalId).orElse(null);
        return new GetRentalResult(
                rental,
                rentals.findFees(rentalId),
                reports,
                lastLock,
                hasSessionEndEvidence(rental, received.isPresent()),
                received.flatMap(report -> CorrectionEnd.of(report, rental, lastLock, evidence.findUnlocks(rentalId)))
                        .orElse(null));
    }

    /** 기록이 없으면 없는 것이고, 보존 기간이 지나 지워졌을 수 있으면 알 수 없다(null). */
    private @Nullable Boolean hasSessionEndEvidence(RentalRecord rental, boolean hasReceivedReport) {
        if (evidence.hasSessionEnd(rental.getRentalId())) {
            return true;
        }
        return isEventKept(rental, hasReceivedReport) ? false : null;
    }

    /** ERD 6장의 남기는 조건. 도난 전환된 대여가 반납으로 정정되면 전환 시각이 남아도 신고 기간은 없다. */
    private boolean isEventKept(RentalRecord rental, boolean hasReceivedReport) {
        Instant now = databaseTime.now();
        OffsetDateTime convertedAt = rental.getTheftConvertedAt();
        return rental.getStatus() != RentalStatus.ENDED
                || hasReceivedReport
                || rental.getStartedAt().toInstant().isAfter(now.minus(EVENT_RETENTION))
                || (rental.getEndReason() == EndReason.THEFT_CONVERTED
                        && convertedAt != null
                        && convertedAt.toInstant().isAfter(now.minus(REPORT_PERIOD_AFTER_THEFT)));
    }
}
