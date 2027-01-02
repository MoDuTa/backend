package com.moduta.rental.regional.application.report;

import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.regional.application.port.RentEventPort.ReleaseReason;
import com.moduta.rental.regional.application.rent.RentOutcomes;
import com.moduta.rental.regional.application.report.ReportIntake.Target;
import com.moduta.rental.regional.application.report.ReportIntake.Verdict;
import com.moduta.rental.regional.application.report.dto.ApplyUnlockFailReportCommand;
import com.moduta.rental.regional.application.report.dto.ReportIntakeResult;
import com.moduta.rental.regional.application.report.dto.ReportIntakeResult.Outcome;
import com.moduta.rental.regional.domain.rent.RentRequest;
import com.moduta.rental.regional.domain.rent.RentRequestRepository;
import com.moduta.rental.regional.domain.rental.Rental;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import com.moduta.rental.regional.domain.report.NewReport;
import com.moduta.rental.regional.domain.report.UserReport.ReportType;
import com.moduta.rental.regional.domain.report.UserReport.TargetType;
import com.moduta.rental.regional.domain.report.UserReportRepository;
import com.moduta.rental.regional.domain.request.ExternalRequest;
import com.moduta.rental.regional.domain.request.ExternalRequestType;
import com.moduta.rental.regional.domain.request.PositionText;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-RNT-05 잠금 해제 실패 신고 반영. 해제 대기 중이면 이용자 선점 자리를 비워 다른 자전거를 빌릴 수 있게 하고, 대여 중이면 도난 전환을 보류한다.
 *
 * <p>신고를 처리하기 전에 늦은 열림 증거로 대여가 확정되면 그때 {@link RentOutcomes}가 도난 보류를 건다(D-RNT-247).
 */
@Service
@RequiredArgsConstructor
public class ApplyUnlockFailReport {

    /** 신고로 자리를 비울 수 있는 횟수와 그 횟수를 세는 기간(D-RNT-78) */
    private static final int MAX_SLOT_RELEASES = 3;

    private static final Duration SLOT_RELEASE_WINDOW = Duration.ofHours(24);

    private final RentRequestRepository rentRequests;
    private final RentalRepository rentals;
    private final UserReportRepository reports;
    private final ReportIntake intake;
    private final RentOutcomes outcomes;

    /** @throws BusinessException 같은 신고 번호로 다른 내용이 왔을 때 */
    @Transactional
    public ReportIntakeResult execute(ApplyUnlockFailReportCommand command) {
        String targetId = command.targetId();
        boolean isRentRequest = command.getTargetType() == TargetType.RENT_REQUEST;
        // 대여 요청을 먼저 잠가야 그사이 대여가 확정되지 않는다
        @Nullable
        RentRequest rentRequest =
                isRentRequest ? rentRequests.findForUpdate(targetId).orElse(null) : null;
        Optional<Target> target = rentals.findForUpdate(targetId)
                .filter(rental -> !isRentRequest || rentRequest != null)
                .map(Target::of)
                .or(() -> Optional.ofNullable(rentRequest)
                        .map(request -> new Target(request.bikeNo(), request.userId(), null)));
        return intake.receive(
                toRequest(command, target.map(Target::bikeNo).orElse(null)),
                toReport(command),
                target,
                (found, now) -> found.rental() == null
                        ? judgeRequest(Objects.requireNonNull(rentRequest), command, now)
                        : judgeRental(found, command.getReportedAt()));
    }

    private static ExternalRequest toRequest(ApplyUnlockFailReportCommand command, @Nullable String bikeNo) {
        return ExternalRequest.ofRental(
                ExternalRequestType.UNLOCK_FAIL,
                command.getReportId(),
                bikeNo,
                command.getReportedAt(),
                command.getTargetType(),
                command.getRentRequestId(),
                command.getRentalId(),
                command.getUnlockPath(),
                PositionText.latitude(command.getPosition()),
                PositionText.longitude(command.getPosition()),
                command.getReportedAt(),
                command.getContent());
    }

    private static NewReport toReport(ApplyUnlockFailReportCommand command) {
        return new NewReport(
                command.getReportId(),
                ReportType.UNLOCK_FAIL,
                command.getTargetType(),
                command.targetId(),
                command.getReporterId(),
                command.getReportedAt(),
                command.getContent(),
                command.getPosition(),
                null);
    }

    /** 대여로 확정되지 않은 대여 요청. 허가값을 준 적이 없으면 풀어 볼 수 없었으므로 기간이 지난 것과 같이 거절한다. */
    private Verdict judgeRequest(RentRequest request, ApplyUnlockFailReportCommand command, OffsetDateTime now) {
        OffsetDateTime reportedAt = command.getReportedAt();
        if (!request.canReportAt(reportedAt)) {
            return Verdict.reject(RejectCode.REPORT_PERIOD_EXPIRED);
        }
        if (!request.isPending()) {
            return Verdict.of(Outcome.RECEIVED_ONLY);
        }
        if (reports.countSlotReleases(command.getReporterId(), reportedAt.minus(SLOT_RELEASE_WINDOW))
                >= MAX_SLOT_RELEASES) {
            return Verdict.limited();
        }
        rentRequests.markReleasedByReport(request.rentRequestId());
        outcomes.releaseSlot(request, ReleaseReason.REPORT_RELEASED, now);
        return Verdict.of(Outcome.SLOT_RELEASED);
    }

    /** 대여 중이면 보류한다. 도난 전환보다 먼저 한 신고가 늦게 왔으면 접수만 하고, 정정은 신고를 처리할 때 한다(E3, D-RNT-114). */
    private static Verdict judgeRental(Target target, OffsetDateTime reportedAt) {
        Rental rental = Objects.requireNonNull(target.rental());
        if (!rental.isEnded()) {
            return Verdict.of(Outcome.THEFT_HOLD);
        }
        return target.findTheftConvertedAt().filter(reportedAt::isBefore).isPresent()
                ? Verdict.of(Outcome.RECEIVED_ONLY)
                : Verdict.reject(RejectCode.RENTAL_ENDED);
    }
}
