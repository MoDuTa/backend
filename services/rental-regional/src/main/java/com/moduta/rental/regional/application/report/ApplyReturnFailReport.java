package com.moduta.rental.regional.application.report;

import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.copy.dto.SyncBlockedCopyCommand;
import com.moduta.rental.regional.application.device.SessionEndEvidences;
import com.moduta.rental.regional.application.report.ReportIntake.Target;
import com.moduta.rental.regional.application.report.ReportIntake.Verdict;
import com.moduta.rental.regional.application.report.dto.ApplyReturnFailReportCommand;
import com.moduta.rental.regional.application.report.dto.ReportIntakeResult;
import com.moduta.rental.regional.application.report.dto.ReportIntakeResult.Outcome;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.copy.StationCopyRepository;
import com.moduta.rental.regional.domain.permit.SignedText;
import com.moduta.rental.regional.domain.rental.EventRetention;
import com.moduta.rental.regional.domain.rental.Rental;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import com.moduta.rental.regional.domain.report.NewReport;
import com.moduta.rental.regional.domain.report.UserReport.ReportType;
import com.moduta.rental.regional.domain.report.UserReport.TargetType;
import com.moduta.rental.regional.domain.request.ExternalRequest;
import com.moduta.rental.regional.domain.request.ExternalRequestType;
import com.moduta.rental.regional.domain.request.PositionText;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-RNT-06 반납 확인 실패 신고 반영. 도난 전환을 보류하고, 시민 앱이 받아 둔 세션 종료 증거가 있으면 함께 남긴다. */
@Service
@RequiredArgsConstructor
public class ApplyReturnFailReport {

    private final BikeLocks bikes;
    private final RentalRepository rentals;
    private final ReportIntake intake;
    private final SessionEndEvidences evidences;
    private final StationCopyRepository stations;
    private final ApplicationEventPublisher afterCommit;
    private final TransactionTemplate transaction;

    /** @throws BusinessException 잠근 대여소가 다른 지자체의 것이거나, 같은 신고 번호로 다른 내용이 왔을 때 */
    public ReportIntakeResult execute(ApplyReturnFailReportCommand command) {
        String stationId = command.getLockedStationId();
        if (stationId != null && !bikes.isLocal(stationId)) {
            throw new BusinessException(RentalErrorCode.RNT_INVALID_REQUEST);
        }
        // 대여의 자전거는 바뀌지 않으므로 증거의 서명은 잠그기 전에 확인한다
        return rentals.find(command.getRentalId())
                .map(rental -> evidences.receive(
                        rental.rentalId(),
                        rental.bikeNo(),
                        command.getSessionEndEvidence(),
                        () -> receive(command),
                        ReportIntakeResult::isAccepted))
                .orElseGet(() -> Objects.requireNonNull(transaction.execute(status -> receive(command))));
    }

    private ReportIntakeResult receive(ApplyReturnFailReportCommand command) {
        Optional<Target> target = rentals.findForUpdate(command.getRentalId()).map(Target::of);
        return intake.receive(
                toRequest(command, target.map(Target::bikeNo).orElse(null)),
                toReport(command),
                target,
                (found, now) -> {
                    Verdict verdict = judge(found, command.getReportedAt());
                    if (verdict.rejectCode() == null) {
                        syncStationIfMissing(command.getLockedStationId());
                    }
                    return verdict;
                });
    }

    private static ExternalRequest toRequest(ApplyReturnFailReportCommand command, @Nullable String bikeNo) {
        @Nullable SignedText evidence = command.getSessionEndEvidence();
        return ExternalRequest.ofRental(
                ExternalRequestType.RETURN_FAIL,
                command.getReportId(),
                bikeNo,
                command.getReportedAt(),
                command.getRentalId(),
                command.getLockedStationId(),
                PositionText.latitude(command.getPosition()),
                PositionText.longitude(command.getPosition()),
                evidence == null ? null : evidence.signedPayload(),
                evidence == null ? null : evidence.signature(),
                command.getReportedAt(),
                command.getContent());
    }

    private static NewReport toReport(ApplyReturnFailReportCommand command) {
        return new NewReport(
                command.getReportId(),
                ReportType.RETURN_FAIL,
                TargetType.RENTAL,
                command.getRentalId(),
                command.getReporterId(),
                command.getReportedAt(),
                command.getContent(),
                command.getPosition(),
                command.getLockedStationId());
    }

    private static Verdict judge(Target target, OffsetDateTime reportedAt) {
        Rental rental = Objects.requireNonNull(target.rental());
        if (!rental.isEnded()) {
            return Verdict.of(Outcome.THEFT_HOLD);
        }
        return target.findTheftConvertedAt()
                .map(convertedAt -> reportedAt.isAfter(convertedAt.plus(EventRetention.REPORT_PERIOD_AFTER_THEFT))
                        ? Verdict.reject(RejectCode.REPORT_PERIOD_EXPIRED)
                        : Verdict.of(Outcome.RECEIVED_ONLY))
                .orElseGet(() -> Verdict.reject(RejectCode.RENTAL_ENDED));
    }

    /** 관리자가 그 대여소로 반납 보정할 수 있게 커밋한 뒤에 station에서 가져온다(6단계, D-RNT-106). */
    private void syncStationIfMissing(@Nullable String stationId) {
        if (stationId != null && stations.findStatus(stationId).isEmpty()) {
            afterCommit.publishEvent(SyncBlockedCopyCommand.station(stationId));
        }
    }
}
