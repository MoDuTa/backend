package com.moduta.rental.regional.application.device;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.bike.InspectionRequests;
import com.moduta.rental.regional.application.bike.LockedBike;
import com.moduta.rental.regional.application.device.dto.ReportSignatureMismatchCommand;
import com.moduta.rental.regional.application.device.dto.ReportSignatureMismatchResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.anomaly.Anomaly;
import com.moduta.rental.regional.domain.anomaly.AnomalyRepository;
import com.moduta.rental.regional.domain.anomaly.AnomalyType;
import com.moduta.rental.regional.domain.bike.UsageRestrictionRepository;
import com.moduta.rental.regional.domain.copy.BikeCopyRepository;
import com.moduta.rental.regional.domain.device.CandidateResult;
import com.moduta.rental.regional.domain.device.DeviceKey;
import com.moduta.rental.regional.domain.device.RecheckResult;
import com.moduta.rental.regional.domain.device.SignatureMismatchReport;
import com.moduta.rental.regional.domain.device.SignatureMismatchReportRepository;
import com.moduta.rental.regional.domain.device.SignedValue;
import com.moduta.rental.regional.domain.rent.RentTicket;
import com.moduta.rental.regional.domain.rent.RentTicketRepository;
import com.moduta.rental.regional.domain.withdrawal.WithdrawalRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-RNT-17 서명 불일치 보고 집계. 앱이 틀렸다고 한 응답을 다시 확인해 세고, 서로 다른 이용자 2명이 되면 점검을 요청해 새 대여를 막는다.
 *
 * <p>회원, 자전거 순으로 잠근다(ERD 3.19). 회원을 잠가야 한 이용자가 여러 자전거를 함께 보고해도 3대째를 가리고, 탈퇴 확정이 지운 회원 번호가 다시 들어가지 않는다.
 * 자전거를 잠가야 두 이용자의 보고가 함께 와도 서로를 센다.
 */
@Service
@RequiredArgsConstructor
public class ReportSignatureMismatch {

    /** 집계와 반복 보고를 보는 기간(기능명세서 0.5, D-RNT-05·86) */
    private static final Duration COUNTED_FOR = Duration.ofHours(24);

    private static final int REPORTER_COUNT = 2;
    private static final int REPORTABLE_BIKE_COUNT = 2;
    private static final String BAD_SIGNATURE = "BAD_SIGNATURE";

    private final WithdrawalRepository withdrawals;
    private final RentTicketRepository tickets;
    private final SignatureMismatchReportRepository reports;
    private final BikeLocks bikes;
    private final BikeCopyRepository copies;
    private final UsageRestrictionRepository restrictions;
    private final InspectionRequests inspections;
    private final AnomalyRepository anomalies;
    private final DatabaseTime databaseTime;

    /** @throws BusinessException 응답의 형식이 틀리거나, 본인의 대여 요청이 아니거나, 자전거가 다를 때 */
    @Transactional
    public ReportSignatureMismatchResult execute(ReportSignatureMismatchCommand command) {
        List<SignedValue> responses = decode(command.getCandidates());
        withdrawals.lockUser(command.getUserId());
        // 시도권은 보고보다 먼저 지워지므로 이미 받은 보고인지부터 본다(E7)
        Optional<ReportSignatureMismatchResult> first = reports.find(
                        command.getRentRequestId(), command.getUserId(), command.getBikeNo())
                .map(stored -> new ReportSignatureMismatchResult(
                        stored.reportId(), stored.recheckResult(), stored.isCounted()));
        return first.orElseGet(() -> receive(findTicket(command), command.getCandidates(), responses));
    }

    private RentTicket findTicket(ReportSignatureMismatchCommand command) {
        return tickets.find(command.getRentRequestId())
                .filter(found -> found.userId().equals(command.getUserId())
                        && found.bikeNo().equals(command.getBikeNo()))
                .orElseThrow(() -> new BusinessException(RentalErrorCode.RNT_NOT_OWNER));
    }

    private ReportSignatureMismatchResult receive(
            RentTicket ticket, List<CandidateResult> candidates, List<SignedValue> responses) {
        String bikeNo = ticket.bikeNo();
        LockedBike bike = bikes.lock(bikeNo).orElseThrow();
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        List<DeviceKey> keys =
                copies.findPublicKeys(bikeNo, now).stream().map(DeviceKey::of).toList();
        boolean isMatch = responses.stream().anyMatch(value -> keys.stream().anyMatch(key -> key.hasSigned(value)));
        boolean isProven = !keys.isEmpty() && responses.size() == candidates.size();
        OffsetDateTime countedAfter = countedAfter(bikeNo, now);
        List<String> otherBikes = reports.findOtherBikes(ticket.userId(), bikeNo, now.minus(COUNTED_FOR));
        boolean isRepeated = otherBikes.size() >= REPORTABLE_BIKE_COUNT;
        boolean isCounted =
                !isMatch && isProven && !isRepeated && ticket.issuedAt().isAfter(countedAfter);

        RecheckResult recheckResult = isMatch ? RecheckResult.MATCH : RecheckResult.MISMATCH;
        long reportId = reports.insert(new SignatureMismatchReport(
                bikeNo, ticket.userId(), ticket.rentRequestId(), candidates, recheckResult, isCounted, now));
        if (!isMatch && isRepeated) {
            leaveRepeated(ticket, reportId, otherBikes, now);
        }
        if (isCounted && reports.countReporters(bikeNo, countedAfter) >= REPORTER_COUNT) {
            inspections
                    .requestIfAbsent(bikeNo, BAD_SIGNATURE, now)
                    .ifPresent(setSeq -> bikes.removeFromStock(bike, now));
        }
        return new ReportSignatureMismatchResult(reportId, recheckResult, isCounted);
    }

    /** 이때보다 뒤의 시도와 보고만 센다. 정비를 마친 자전거를 정비 전의 시도로 다시 세지 않는다(D-RNT-248). */
    private OffsetDateTime countedAfter(String bikeNo, OffsetDateTime now) {
        OffsetDateTime windowStart = now.minus(COUNTED_FOR);
        return restrictions
                .findLastClearedAt(bikeNo, BAD_SIGNATURE)
                .filter(windowStart::isBefore)
                .orElse(windowStart);
    }

    /** 회원 번호는 탈퇴 뒤에도 남지 않게 적지 않는다. 보고에서 대여 요청 번호로 찾는다. */
    private void leaveRepeated(RentTicket ticket, long reportId, List<String> otherBikes, OffsetDateTime now) {
        anomalies.insertIfAbsent(Anomaly.perRequest(
                AnomalyType.SIGNATURE_REPEAT,
                ticket.bikeNo(),
                ticket.rentRequestId(),
                Map.of("reportId", String.valueOf(reportId), "otherBikeNos", otherBikes),
                now));
    }

    private static List<SignedValue> decode(List<CandidateResult> candidates) {
        List<SignedValue> responses;
        try {
            responses = candidates.stream()
                    .map(CandidateResult::lastResponse)
                    .filter(Objects::nonNull)
                    .map(response -> SignedValue.of(response.signedPayload(), response.signature()))
                    .toList();
        } catch (IllegalArgumentException e) {
            throw new BusinessException(RentalErrorCode.RNT_INVALID_REQUEST);
        }
        // 길이가 틀린 서명은 단말이 틀린 것인지 알 수 없어 불일치로 세지 않는다
        if (!responses.stream().allMatch(SignedValue::hasSignatureLength)) {
            throw new BusinessException(RentalErrorCode.RNT_INVALID_REQUEST);
        }
        return responses;
    }
}
