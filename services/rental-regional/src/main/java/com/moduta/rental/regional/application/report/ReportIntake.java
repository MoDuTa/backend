package com.moduta.rental.regional.application.report;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.report.dto.ReportIntakeResult;
import com.moduta.rental.regional.application.report.dto.ReportIntakeResult.Outcome;
import com.moduta.rental.regional.application.request.FirstResults;
import com.moduta.rental.regional.application.request.ResultCodes;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.rental.Rental;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import com.moduta.rental.regional.domain.report.NewReport;
import com.moduta.rental.regional.domain.report.UserReportRepository;
import com.moduta.rental.regional.domain.request.ExternalRequest;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * 이용자 신고를 접수하는 공통 순서(F-RNT-05·06). 대상이 있는지, 신고자가 이용자인지, 처리 전 신고가 있는지를 차례로 본 뒤 신고 종류마다의 판정을 한다.
 *
 * <p>대상을 잠근 트랜잭션에서 부른다. 같은 대상의 신고, 반납, 도난 전환이 이 잠금으로 차례를 지킨다.
 */
@Component
@RequiredArgsConstructor
class ReportIntake {

    private final FirstResults firstResults;
    private final UserReportRepository reports;
    private final RentalRepository rentals;
    private final DatabaseTime databaseTime;

    /**
     * 신고한 대여 요청이나 대여.
     *
     * @param userId 탈퇴 확정으로 회원 번호를 지웠으면 null
     * @param rental 대여로 확정되지 않은 대여 요청이면 null
     */
    record Target(
            String bikeNo,
            @Nullable String userId,
            @Nullable Rental rental) {

        static Target of(Rental rental) {
            return new Target(rental.bikeNo(), rental.userId(), rental);
        }

        /** 그때 대여 중이었는지(D-RNT-235) */
        boolean isRidingAt(OffsetDateTime time) {
            return rental != null
                    && (!rental.isEnded()
                            || Objects.requireNonNull(rental.endedAt()).isAfter(time));
        }

        /** 도난 전환으로 끝난 대여면 전환 시각 */
        Optional<OffsetDateTime> findTheftConvertedAt() {
            return rental == null || rental.endReason() != EndReason.THEFT_CONVERTED
                    ? Optional.empty()
                    : Optional.ofNullable(rental.theftConvertedAt());
        }
    }

    /** 신고 종류마다의 판정 */
    record Verdict(Outcome outcome, @Nullable RejectCode rejectCode, boolean isReleaseLimited) {

        static Verdict of(Outcome outcome) {
            return new Verdict(outcome, null, false);
        }

        static Verdict reject(RejectCode rejectCode) {
            return new Verdict(Outcome.REJECTED, rejectCode, false);
        }

        /** 자리 비우기 한도를 넘어 신고만 접수한다. */
        static Verdict limited() {
            return new Verdict(Outcome.RECEIVED_ONLY, null, true);
        }
    }

    /**
     * 신고를 접수하거나 거절하고 그 결과를 남긴다.
     *
     * @param target 잠그고 읽은 대상. 이 지자체에 없으면 비어 있다
     * @param judge 대상과 지금 시각을 받아 판정한다. 대여 요청에 바꿀 것이 있으면 함께 바꾼다
     * @throws BusinessException 같은 신고 번호로 다른 내용이 왔을 때
     */
    ReportIntakeResult receive(
            ExternalRequest request,
            NewReport report,
            Optional<Target> target,
            BiFunction<Target, OffsetDateTime, Verdict> judge) {
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        Optional<ReportIntakeResult> first = firstResults.find(request, ReportIntakeResult.class);
        if (first.isPresent()) {
            return first.get();
        }
        // 다른 종류의 신고가 이 번호를 썼다
        if (reports.find(report.reportId()).isPresent()) {
            throw new BusinessException(RentalErrorCode.RNT_REQUEST_CONFLICT);
        }
        ReportIntakeResult result = target.map(found -> judge(report, found, judge, now))
                .orElseGet(() -> new ReportIntakeResult(
                        report.reportId(),
                        Outcome.REJECTED,
                        RejectCode.TARGET_NOT_FOUND,
                        null,
                        null,
                        false,
                        false,
                        false));
        firstResults.save(request, codeOf(result), result, now);
        return result;
    }

    private ReportIntakeResult judge(
            NewReport report, Target target, BiFunction<Target, OffsetDateTime, Verdict> judge, OffsetDateTime now) {
        if (!report.userId().equals(target.userId())) {
            return toResult(report, target, Verdict.reject(RejectCode.NOT_OWNER), null);
        }
        Optional<String> existingId = reports.findReceivedId(report.targetId());
        if (existingId.isPresent()) {
            return toResult(report, target, Verdict.of(Outcome.ALREADY_PENDING), existingId.get());
        }
        Verdict verdict = judge.apply(target, now);
        ReportIntakeResult result = toResult(report, target, verdict, null);
        if (result.isAccepted()) {
            save(report, verdict.outcome());
        }
        return result;
    }

    private void save(NewReport report, Outcome outcome) {
        boolean isTheftHold = outcome == Outcome.THEFT_HOLD;
        if (reports.insertIfAbsent(report, isTheftHold, outcome == Outcome.SLOT_RELEASED) == 0) {
            throw new BusinessException(RentalErrorCode.RNT_REQUEST_CONFLICT);
        }
        if (isTheftHold && rentals.holdTheftIfOpen(report.targetId()) == 0) {
            throw new IllegalStateException("잠근 대여가 이미 끝났습니다: " + report.targetId());
        }
    }

    private static ReportIntakeResult toResult(
            NewReport report, Target target, Verdict verdict, @Nullable String existingReportId) {
        Rental rental = target.rental();
        return new ReportIntakeResult(
                report.reportId(),
                verdict.outcome(),
                verdict.rejectCode(),
                existingReportId,
                target.bikeNo(),
                verdict.outcome() == Outcome.THEFT_HOLD || (rental != null && rental.isTheftHold()),
                verdict.isReleaseLimited(),
                target.isRidingAt(report.reportedAt()));
    }

    /** 처리 전 신고가 있다는 답은 거절 사유가 없지만 반영한 것도 아니다. */
    private static String codeOf(ReportIntakeResult result) {
        return result.outcome() == Outcome.ALREADY_PENDING
                ? Outcome.ALREADY_PENDING.name()
                : ResultCodes.of(result.rejectCode());
    }
}
