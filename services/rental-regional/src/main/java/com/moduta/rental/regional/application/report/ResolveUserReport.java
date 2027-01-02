package com.moduta.rental.regional.application.report;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.bike.LockedBike;
import com.moduta.rental.regional.application.copy.dto.SyncBlockedCopyCommand;
import com.moduta.rental.regional.application.report.dto.ApplySiteCheckResult.BikeState;
import com.moduta.rental.regional.application.report.dto.RentalChange.FeeState;
import com.moduta.rental.regional.application.report.dto.RentalChange.RentalState;
import com.moduta.rental.regional.application.report.dto.ResolveUserReportCommand;
import com.moduta.rental.regional.application.report.dto.ResolveUserReportResult;
import com.moduta.rental.regional.application.report.dto.ResolveUserReportResult.Outcome;
import com.moduta.rental.regional.application.request.FirstResults;
import com.moduta.rental.regional.application.request.ResultCodes;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.BikeUsage;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.copy.StationCopyRepository;
import com.moduta.rental.regional.domain.rent.RentRequest;
import com.moduta.rental.regional.domain.rent.RentRequestRepository;
import com.moduta.rental.regional.domain.rental.Rental;
import com.moduta.rental.regional.domain.rental.RentalFeeRepository;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import com.moduta.rental.regional.domain.report.CorrectionEvidence;
import com.moduta.rental.regional.domain.report.RentalEvidenceRepository;
import com.moduta.rental.regional.domain.report.Resolution;
import com.moduta.rental.regional.domain.report.StoredReport;
import com.moduta.rental.regional.domain.report.UserReport;
import com.moduta.rental.regional.domain.report.UserReport.TargetType;
import com.moduta.rental.regional.domain.report.UserReportRepository;
import com.moduta.rental.regional.domain.request.ExternalRequest;
import com.moduta.rental.regional.domain.request.ExternalRequestType;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-RNT-07 신고 처리 반영. 관리자가 고른 방식대로 대여를 끝내거나 정정하고 신고를 닫는다.
 *
 * <p>대여 요청 → 대여 → 자전거 → 신고 순으로 잠근 뒤 그때의 상태로 판정한다(ERD 3.21). 거절하면 신고와 도난 보류를 그대로 둔다.
 */
@Service
@RequiredArgsConstructor
public class ResolveUserReport {

    private final UserReportRepository reports;
    private final RentRequestRepository rentRequests;
    private final RentalRepository rentals;
    private final RentalFeeRepository fees;
    private final BikeLocks bikes;
    private final BikeUsageRepository usages;
    private final RentalEvidenceRepository evidences;
    private final StationCopyRepository stations;
    private final FirstResults firstResults;
    private final ReportCorrection corrections;
    private final ApplicationEventPublisher afterCommit;
    private final DatabaseTime databaseTime;

    /** @param rental 대여로 확정되지 않은 대여 요청이면 null */
    private record Attempt(
            ResolveUserReportCommand command,
            StoredReport stored,
            @Nullable RentRequest rentRequest,
            @Nullable Rental rental,
            LockedBike bike,
            OffsetDateTime now) {

        UserReport report() {
            return stored.report();
        }

        Resolution resolution() {
            return command.getResolution();
        }
    }

    /** @throws BusinessException 없는 신고이거나, 현장 확인 시각이 지금보다 뒤이거나, 같은 결정 이력 번호로 다른 내용이 왔을 때 */
    @Transactional
    public ResolveUserReportResult execute(ResolveUserReportCommand command) {
        Attempt attempt = lock(command);
        ExternalRequest request = ExternalRequest.ofRental(
                ExternalRequestType.REPORT_DECISION,
                command.getDecisionId(),
                attempt.bike().usage().bikeNo(),
                command.getCheckedAt(),
                command.getReportId(),
                command.getResolution(),
                command.getReturnStationId(),
                command.getCheckedAt());
        Optional<ResolveUserReportResult> first = firstResults.find(request, ResolveUserReportResult.class);
        if (first.isPresent()) {
            return first.get();
        }
        if (command.getCheckedAt() != null && command.getCheckedAt().isAfter(attempt.now())) {
            throw new BusinessException(RentalErrorCode.RNT_INVALID_REQUEST);
        }
        ResolveUserReportResult result = resolve(attempt);
        firstResults.save(request, ResultCodes.of(result.rejectCode()), result, attempt.now());
        return result;
    }

    private Attempt lock(ResolveUserReportCommand command) {
        StoredReport found = reports.find(command.getReportId()).orElseThrow(ResolveUserReport::notFound);
        String targetId = found.targetId();
        @Nullable
        RentRequest rentRequest = found.report().targetType() == TargetType.RENT_REQUEST
                ? rentRequests.findForUpdate(targetId).orElseThrow()
                : null;
        @Nullable Rental rental = rentals.findForUpdate(targetId).orElse(null);
        String bikeNo = rental == null ? Objects.requireNonNull(rentRequest).bikeNo() : rental.bikeNo();
        LockedBike bike = bikes.lock(bikeNo).orElseThrow();
        StoredReport stored = reports.findForUpdate(command.getReportId()).orElseThrow(ResolveUserReport::notFound);
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        return new Attempt(command, stored, rentRequest, rental, bike, now);
    }

    private static BusinessException notFound() {
        return new BusinessException(RentalErrorCode.RNT_REPORT_NOT_FOUND);
    }

    private ResolveUserReportResult resolve(Attempt attempt) {
        RejectCode rejectCode = checkReport(attempt);
        if (rejectCode != null) {
            return reject(attempt, rejectCode);
        }
        Rental rental = attempt.rental();
        if (attempt.resolution() == Resolution.NO_FIX || rental == null) {
            return close(attempt);
        }
        ResolutionRules rules = new ResolutionRules(
                attempt.report(),
                attempt.resolution(),
                rental,
                isRidingNow(rental, attempt.bike().usage()),
                new CorrectionEvidence(
                        evidences.findLastLock(rental.rentalId()).orElse(null),
                        evidences.findUnlocks(rental.rentalId())),
                attempt.command().getCheckedAt());
        rejectCode = Optional.ofNullable(rules.check()).orElseGet(() -> checkStation(attempt.command()));
        return rejectCode == null ? fix(attempt, rental, rules) : reject(attempt, rejectCode);
    }

    /** 대여 상태를 보기 전에 정해지는 거절 사유(E1, E2의 신고 종류, E6, E7) */
    private static @Nullable RejectCode checkReport(Attempt attempt) {
        if (!attempt.report().isReceived()) {
            return RejectCode.ALREADY_RESOLVED;
        }
        if (!ResolutionRules.isApplicable(attempt.report(), attempt.resolution())) {
            return RejectCode.RESOLUTION_NOT_ALLOWED;
        }
        RentRequest rentRequest = attempt.rentRequest();
        if (rentRequest == null || attempt.rental() != null) {
            return null;
        }
        if (rentRequest.isPending()) {
            return RejectCode.REQUEST_PENDING;
        }
        return attempt.resolution() == Resolution.NO_FIX ? null : RejectCode.REQUEST_FAILED;
    }

    /** 사본에 없는 자기 지자체의 대여소면 커밋한 뒤에 station에서 가져온다. 이번 거절은 바꾸지 않는다(E8, D-RNT-106). */
    private @Nullable RejectCode checkStation(ResolveUserReportCommand command) {
        String stationId = command.getReturnStationId();
        if (command.getResolution() != Resolution.RETURN_FIX || stationId == null) {
            return null;
        }
        if (!bikes.isLocal(stationId)) {
            return RejectCode.STATION_NOT_FOUND;
        }
        if (stations.findStatus(stationId).isEmpty()) {
            afterCommit.publishEvent(SyncBlockedCopyCommand.station(stationId));
            return RejectCode.STATION_NOT_FOUND;
        }
        return null;
    }

    private static boolean isRidingNow(Rental rental, BikeUsage usage) {
        return usage.status() == UsageStatus.RIDING && rental.rentalId().equals(usage.rentalId());
    }

    private ResolveUserReportResult fix(Attempt attempt, Rental rental, ResolutionRules rules) {
        ResolveUserReportCommand command = attempt.command();
        OffsetDateTime now = attempt.now();
        boolean isCorrection = rules.isTheftConverted();
        boolean isFeeChanged = true;
        if (isCorrection) {
            isFeeChanged = corrections.correct(command, rental, attempt.bike(), rules.endedAt(), now);
        } else {
            corrections.end(command, rental, attempt.bike(), rules.endedAt(), now);
        }
        saveResolution(attempt);
        boolean isFeeConfirmedNow = isFeeChanged;
        FeeState fee = fees.findLatest(rental.rentalId())
                .map(latest -> FeeState.of(latest, isFeeConfirmedNow))
                .orElse(null);
        // 정정한 요금은 billing의 반영을 기다리지 않고 접수했다고 답한다(E3)
        Outcome outcome = isCorrection && isFeeChanged && fee != null ? Outcome.FIX_ACCEPTED : Outcome.FIXED;
        return toResult(attempt, outcome, fee);
    }

    /** 보정하지 않고 신고만 닫는다. 도난 보류를 풀어 다시 도난 전환될 수 있다(A4). */
    private ResolveUserReportResult close(Attempt attempt) {
        rentals.releaseTheftHold(attempt.stored().targetId());
        saveResolution(attempt);
        return toResult(attempt, Outcome.CLOSED, null);
    }

    private void saveResolution(Attempt attempt) {
        ResolveUserReportCommand command = attempt.command();
        reports.resolve(
                command.getReportId(),
                command.getResolution(),
                command.getDecisionId(),
                command.getHandlerId(),
                attempt.now());
    }

    private ResolveUserReportResult toResult(Attempt attempt, Outcome outcome, @Nullable FeeState fee) {
        ResolveUserReportCommand command = attempt.command();
        return new ResolveUserReportResult(
                command.getReportId(),
                command.getDecisionId(),
                outcome,
                null,
                outcome == Outcome.CLOSED ? "CLOSED" : "FIXED",
                null,
                null,
                rentals.find(attempt.stored().targetId()).map(RentalState::of).orElse(null),
                fee,
                BikeState.of(usages.get(attempt.bike().usage().bikeNo())),
                attempt.now());
    }

    private static ResolveUserReportResult reject(Attempt attempt, RejectCode rejectCode) {
        boolean isResolved = rejectCode == RejectCode.ALREADY_RESOLVED;
        // 이미 처리된 신고와 대여소가 없는 거절에는 지금 상태를 담지 않는다(D-RNT-176)
        boolean hasState = !isResolved && rejectCode != RejectCode.STATION_NOT_FOUND;
        ResolveUserReportCommand command = attempt.command();
        return new ResolveUserReportResult(
                command.getReportId(),
                command.getDecisionId(),
                Outcome.REJECTED,
                rejectCode,
                attempt.report().status(),
                isResolved ? attempt.stored().decisionId() : null,
                isResolved ? attempt.report().resolution() : null,
                hasState && attempt.rental() != null ? RentalState.of(attempt.rental()) : null,
                null,
                hasState ? BikeState.of(attempt.bike().usage()) : null,
                null);
    }
}
