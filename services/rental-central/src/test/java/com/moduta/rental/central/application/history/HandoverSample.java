package com.moduta.rental.central.application.history;

import static com.moduta.rental.central.application.history.HistoryFixture.RENT_STATION;
import static com.moduta.rental.central.application.history.HistoryFixture.RETURN_STATION;
import static com.moduta.rental.central.application.history.HistoryFixture.TENANT;
import static com.moduta.rental.central.application.history.HistoryFixture.time;

import com.moduta.rental.central.application.history.dto.PreserveRidesCommand;
import com.moduta.rental.central.application.history.dto.RecordHandoverVerificationCommand;
import com.moduta.rental.central.domain.handover.HandoverRound;
import com.moduta.rental.central.domain.handover.SourceRide;
import com.moduta.rental.central.domain.history.EndReason;
import com.moduta.rental.central.domain.history.PreservedRide;
import com.moduta.rental.central.domain.history.RideFeeRevision;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 지역 rental이 넘기는 상세와 원본 요약. 001 지자체의 종료 적용 번호는 42다. */
final class HandoverSample {

    static final long END_APPLIED_NO = 42;
    static final OffsetDateTime BASE_AT = time("2026-12-29T05:00:00");
    static final String ADMIN = "0193d4e7-1da0-7fa4-a501-f4c7b1632061";

    private HandoverSample() {}

    static String rideId(int number) {
        return rideId(TENANT, number);
    }

    static String rideId(String tenantId, int number) {
        return "%s-0193d4e7-1da0-7fa4-a501-%012x".formatted(tenantId, number);
    }

    /** 1시간 타고 늦게 반납해 요금 1000원이 확정된 대여 */
    static PreservedRide.PreservedRideBuilder ride(int number, @Nullable String userId) {
        OffsetDateTime endedAt = time("2026-12-20T10:00:00");
        return PreservedRide.builder()
                .rideId(rideId(number))
                .userId(userId)
                .bikeNo("001-000123")
                .startedAt(endedAt.minusHours(1))
                .dueAt(endedAt.minusMinutes(20))
                .endedAt(endedAt)
                .rentStationId(RENT_STATION)
                .returnStationId(RETURN_STATION)
                .rentStationName("시청역 1번 출구")
                .returnStationName("광화문 광장")
                .endReason(EndReason.RETURNED)
                .lateReturn(true)
                .feeRevision(1)
                .feeAmount(1000)
                .fees(List.of(fee(1, 1000, "APPLIED")))
                .reports(List.of())
                .retainUntil(endedAt.plusYears(5));
    }

    static PreservedRide.PreservedRideBuilder migrated(int number, @Nullable String userId) {
        return ride(number, userId)
                .dueAt(null)
                .lateReturn(null)
                .feeRevision(0)
                .feeAmount(500)
                .legacyFeeUnit("KRW")
                .fees(List.of());
    }

    static RideFeeRevision fee(int revision, int amount, @Nullable String billingResult) {
        OffsetDateTime endedAt = time("2026-12-20T10:00:00");
        return new RideFeeRevision(
                revision,
                amount,
                EndReason.RETURNED,
                endedAt,
                revision == 1 ? null : "REPORT_RETURN",
                endedAt.plusSeconds(5),
                billingResult);
    }

    static PreserveRidesCommand preserve(PreservedRide... rides) {
        return PreserveRidesCommand.builder()
                .prevTenantId(TENANT)
                .endAppliedNo(END_APPLIED_NO)
                .rides(List.of(rides))
                .build();
    }

    static HandoverRound round(int verifyRound) {
        return new HandoverRound(TENANT, END_APPLIED_NO, verifyRound);
    }

    /** 원본 전체를 한 번에 보내는 마지막 묶음 */
    static RecordHandoverVerificationCommand.RecordHandoverVerificationCommandBuilder verify(
            int verifyRound, SourceRide... sources) {
        return RecordHandoverVerificationCommand.builder()
                .round(round(verifyRound))
                .baseAt(BASE_AT)
                .sourceCount(sources.length)
                .sourceDigest(List.of(sources))
                .lastChunk(true)
                .verifiedBy(ADMIN);
    }

    static SourceRide source(int number, int feeRevision) {
        return new SourceRide(rideId(number), feeRevision);
    }
}
