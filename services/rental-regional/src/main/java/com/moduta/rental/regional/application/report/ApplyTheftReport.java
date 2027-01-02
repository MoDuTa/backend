package com.moduta.rental.regional.application.report;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.bike.InspectionRequests;
import com.moduta.rental.regional.application.report.dto.ApplySiteCheckResult.BikeState;
import com.moduta.rental.regional.application.report.dto.ApplyTheftReportCommand;
import com.moduta.rental.regional.application.report.dto.ApplyTheftReportResult;
import com.moduta.rental.regional.application.report.dto.RentalChange.FeeState;
import com.moduta.rental.regional.application.report.dto.RentalChange.RentalState;
import com.moduta.rental.regional.application.request.FirstResults;
import com.moduta.rental.regional.application.request.ResultCodes;
import com.moduta.rental.regional.application.ride.RideEnding;
import com.moduta.rental.regional.domain.bike.BikeUsage;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.rental.CorrectionCause;
import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.rental.Rental;
import com.moduta.rental.regional.domain.rental.RentalFeeRepository;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import com.moduta.rental.regional.domain.rental.RideEnd;
import com.moduta.rental.regional.domain.request.ExternalRequest;
import com.moduta.rental.regional.domain.request.ExternalRequestType;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-21 대여자 도난 신고 반영. 신고 시각에 대여를 끝내고 자전거를 미회수(도난)로 둔다. */
@Service
@RequiredArgsConstructor
public class ApplyTheftReport {

    private final RentalRepository rentals;
    private final RentalFeeRepository fees;
    private final BikeLocks bikes;
    private final BikeUsageRepository usages;
    private final FirstResults firstResults;
    private final RideEnding endings;
    private final InspectionRequests inspections;
    private final DatabaseTime databaseTime;

    /** @throws BusinessException 같은 신고 번호로 다른 내용이 왔을 때 */
    @Transactional
    public ApplyTheftReportResult execute(ApplyTheftReportCommand command) {
        Optional<Rental> rental = rentals.findForUpdate(command.getRentalId());
        Optional<BikeUsage> usage =
                rental.map(found -> bikes.lock(found.bikeNo()).orElseThrow().usage());
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        ExternalRequest request = ExternalRequest.ofRental(
                ExternalRequestType.THEFT_REPORT,
                command.getReportId(),
                rental.map(Rental::bikeNo).orElse(null),
                command.getReportedAt(),
                command.getRentalId(),
                command.getReportedAt());
        Optional<ApplyTheftReportResult> first = firstResults.find(request, ApplyTheftReportResult.class);
        if (first.isPresent()) {
            return first.get();
        }
        ApplyTheftReportResult result = rental.map(found -> apply(command, found, usage.orElseThrow(), now))
                .orElseGet(() -> new ApplyTheftReportResult(
                        command.getReportId(), false, RejectCode.TARGET_NOT_FOUND, null, null, null));
        firstResults.save(request, ResultCodes.of(result.rejectCode()), result, now);
        return result;
    }

    private ApplyTheftReportResult apply(
            ApplyTheftReportCommand command, Rental rental, BikeUsage usage, OffsetDateTime now) {
        if (!command.getReporterId().equals(rental.userId())) {
            return toResult(command, rental, RejectCode.NOT_OWNER);
        }
        boolean isConvertedLater = rental.endReason() == EndReason.THEFT_CONVERTED
                && rental.theftConvertedAt() != null
                && command.getReportedAt().isBefore(rental.theftConvertedAt());
        if (rental.isEnded() && !isConvertedLater) {
            return toResult(command, rental, RejectCode.RENTAL_ENDED);
        }
        // 대여를 시작하기 전에는 도난당할 수 없으므로 종료가 시작보다 이른 기록을 만들지 않는다(D-RNT-183)
        OffsetDateTime endedAt =
                command.getReportedAt().isBefore(rental.startedAt()) ? rental.startedAt() : command.getReportedAt();
        RideEnd end = RideEnd.of(rental, EndReason.THEFT_REPORTED, endedAt, null);
        if (isConvertedLater) {
            // 자전거와 점검은 도난 전환할 때 이미 바꿨고, 그 뒤에 회수했을 수 있어 그대로 둔다
            endings.correct(rental, end, CorrectionCause.REPORT_END, now);
        } else {
            end(command, rental, usage, end, now);
        }
        return toResult(command, rental, null);
    }

    private void end(ApplyTheftReportCommand command, Rental rental, BikeUsage usage, RideEnd end, OffsetDateTime now) {
        if (!rental.rentalId().equals(usage.rentalId())) {
            throw new IllegalStateException("대여와 자전거의 상태가 맞지 않습니다: " + rental.rentalId());
        }
        endings.end(rental, end, now);
        usages.loseByTheftReport(usage, command.getReportId(), now);
        inspections.request(rental.bikeNo(), "UNRECOVERED", rental.rentalId(), end.endedAt(), now);
    }

    /** @param before 처리하기 전의 대여 */
    private ApplyTheftReportResult toResult(
            ApplyTheftReportCommand command, Rental before, @Nullable RejectCode rejectCode) {
        boolean isApplied = rejectCode == null;
        return new ApplyTheftReportResult(
                command.getReportId(),
                isApplied && before.isEnded(),
                rejectCode,
                RentalState.of(rentals.find(before.rentalId()).orElseThrow()),
                fees.findLatest(before.rentalId())
                        .map(fee -> FeeState.of(fee, isApplied))
                        .orElse(null),
                BikeState.of(usages.get(before.bikeNo())));
    }
}
