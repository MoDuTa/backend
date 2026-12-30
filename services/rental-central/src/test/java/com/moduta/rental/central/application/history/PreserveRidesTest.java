package com.moduta.rental.central.application.history;

import static com.moduta.rental.central.application.history.HandoverSample.fee;
import static com.moduta.rental.central.application.history.HandoverSample.migrated;
import static com.moduta.rental.central.application.history.HandoverSample.preserve;
import static com.moduta.rental.central.application.history.HandoverSample.ride;
import static com.moduta.rental.central.application.history.HandoverSample.rideId;
import static com.moduta.rental.central.application.history.HistoryFixture.OTHER_TENANT;
import static com.moduta.rental.central.application.history.HistoryFixture.OTHER_USER;
import static com.moduta.rental.central.application.history.HistoryFixture.TENANT;
import static com.moduta.rental.central.application.history.HistoryFixture.USER;
import static com.moduta.rental.central.application.history.HistoryFixture.time;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.central.CentralFixture;
import com.moduta.rental.central.application.history.dto.PreserveRidesCommand;
import com.moduta.rental.central.application.history.dto.PreserveRidesResult;
import com.moduta.rental.central.domain.RentalErrorCode;
import com.moduta.rental.central.domain.history.EndReason;
import com.moduta.rental.central.domain.history.PreservedRide;
import com.moduta.rental.central.domain.history.RideFee;
import com.moduta.rental.central.domain.history.RideHistoryQueryRepository;
import com.moduta.rental.central.domain.history.RideReport;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@HistoryTest
class PreserveRidesTest {

    private static final RideReport RECEIVED =
            new RideReport("001-REPORT", "RETURN_FAIL", time("2026-12-20T10:10:00"), "RECEIVED", null, null);
    private static final RideReport FIXED = new RideReport(
            "001-REPORT",
            "RETURN_FAIL",
            time("2026-12-20T10:10:00"),
            "FIXED",
            "RETURN_FIX",
            time("2026-12-20T11:00:00"));

    @Autowired
    PreserveRides preserveRides;

    @Autowired
    RecordRideFee recordRideFee;

    @Autowired
    RideHistoryQueryRepository query;

    @Autowired
    HistoryFixture fixture;

    @Autowired
    CentralFixture central;

    @BeforeEach
    void setUp() {
        fixture.moveTo("2026-12-29T10:00:00");
    }

    @Test
    @DisplayName("API-RNT-52 중앙에 없던 대여를 상세, 요금 이력, 신고와 함께 만든다")
    void createsMissingRide() {
        PreserveRidesResult result = preserveRides.execute(
                preserve(ride(1, USER).reports(List.of(FIXED)).build()));

        assertThat(result).isEqualTo(new PreserveRidesResult(1, 1, 0, List.of()));
        assertThat(central.ride(rideId(1)))
                .containsEntry("tenant_id", TENANT)
                .containsEntry("user_id", USER)
                .containsEntry("bike_no", "001-000123")
                .containsEntry("started_at", timestamp("2026-12-20T09:00:00"))
                .containsEntry("due_at", timestamp("2026-12-20T09:40:00"))
                .containsEntry("ended_at", timestamp("2026-12-20T10:00:00"))
                .containsEntry("rent_station_id", "001-S1")
                .containsEntry("return_station_id", "001-S2")
                .containsEntry("rent_station_name", "시청역 1번 출구")
                .containsEntry("return_station_name", "광화문 광장")
                .containsEntry("end_reason", "RETURNED")
                .containsEntry("is_late_return", true)
                .containsEntry("fee_revision", 1)
                .containsEntry("fee_amount", 1000)
                .containsEntry("legacy_fee_unit", null)
                .containsEntry("is_end_received", true)
                .containsEntry("is_detail_preserved", true)
                .containsEntry("retention_until", timestamp("2031-12-20T10:00:00"))
                .containsEntry("unlinked_at", null);
        assertThat(query.findFees(rideId(1))).singleElement().satisfies(fee -> {
            assertThat(fee.amount()).isEqualTo(1000);
            assertThat(fee.billingResult()).isEqualTo("APPLIED");
            assertThat(fee.confirmedAt()).isAtSameInstantAs(time("2026-12-20T10:00:05"));
        });
        assertThat(query.findReports(rideId(1))).singleElement().satisfies(report -> {
            assertThat(report.status()).isEqualTo("FIXED");
            assertThat(report.resolvedAt()).isAtSameInstantAs(time("2026-12-20T11:00:00"));
        });
    }

    @Test
    @DisplayName("API-RNT-52 이미 받은 대여에는 비어 있던 반납 예정 시각과 상세만 채운다")
    void fillsDetailOfEndedRide() {
        fixture.addRide(rideId(1), USER, "2026-12-20T10:00:00");
        fixture.jdbc().sql("UPDATE ride_history SET due_at = NULL").update();

        PreserveRidesResult result =
                preserveRides.execute(preserve(ride(1, USER).build()));

        assertThat(result).isEqualTo(new PreserveRidesResult(1, 0, 1, List.of()));
        assertThat(central.ride(rideId(1)))
                .containsEntry("user_id", USER)
                .containsEntry("due_at", timestamp("2026-12-20T09:40:00"))
                .containsEntry("rent_station_name", "시청역 1번 출구")
                .containsEntry("is_late_return", true)
                .containsEntry("is_detail_preserved", true)
                .containsEntry("retention_until", timestamp("2031-12-20T10:00:00"));
    }

    @Test
    @DisplayName("F-RNT-34 E2 요금만 먼저 받은 대여는 내역을 채워 시민의 목록에 나오게 한다")
    void fillsFeeOnlyRide() {
        fixture.addFeeOnly(rideId(1));
        fixture.jdbc().sql("UPDATE ride_history SET user_id = NULL").update();

        preserveRides.execute(preserve(ride(1, USER).build()));

        assertThat(central.ride(rideId(1)))
                .containsEntry("user_id", USER)
                .containsEntry("bike_no", "001-000123")
                .containsEntry("started_at", timestamp("2026-12-20T09:00:00"))
                .containsEntry("rent_station_id", "001-S1")
                .containsEntry("is_end_received", true)
                .containsEntry("unlinked_at", null);
    }

    @Test
    @DisplayName("API-RNT-52 더 큰 차수가 오면 요금과 종료 내용을 바꾸고, 늦게 다시 온 작은 차수는 되돌리지 않는다")
    void keepsLatestRevision() {
        PreservedRide first = ride(1, USER).build();

        preserveRides.execute(preserve(first));
        preserveRides.execute(preserve(corrected()));
        assertCorrected();

        preserveRides.execute(preserve(first));
        assertCorrected();
    }

    @Test
    @DisplayName("F-RNT-34 철거 전 5단계 보존한 뒤 요금 정정이 먼저 와도 다시 보존하면 이름, 늦은 반납, 요금 이력까지 새 차수로 바뀐다")
    void refreshesAfterLateFee() {
        preserveRides.execute(preserve(ride(1, USER).build()));
        recordRideFee.execute(RideFee.builder()
                .rideId(rideId(1))
                .tenantId("001")
                .endReason(EndReason.ADMIN_RETURN)
                .endedAt(time("2026-12-20T09:30:00"))
                .returnStationId("001-S3")
                .feeRevision(2)
                .amount(0)
                .build());

        preserveRides.execute(preserve(corrected()));

        assertCorrected();
    }

    private static PreservedRide corrected() {
        return ride(1, USER)
                .endReason(EndReason.ADMIN_RETURN)
                .endedAt(time("2026-12-20T09:30:00"))
                .returnStationId("001-S3")
                .returnStationName("서울역")
                .lateReturn(false)
                .feeRevision(2)
                .feeAmount(0)
                .fees(List.of(fee(1, 1000, "SUPERSEDED"), fee(2, 0, "APPLIED")))
                .build();
    }

    private void assertCorrected() {
        assertThat(central.ride(rideId(1)))
                .containsEntry("end_reason", "ADMIN_RETURN")
                .containsEntry("ended_at", timestamp("2026-12-20T09:30:00"))
                .containsEntry("return_station_id", "001-S3")
                .containsEntry("return_station_name", "서울역")
                .containsEntry("is_late_return", false)
                .containsEntry("fee_revision", 2)
                .containsEntry("fee_amount", 0);
        assertThat(query.findFees(rideId(1))).extracting(fee -> fee.revision()).containsExactly(1, 2);
    }

    @Test
    @DisplayName("D-RNT-153 다시 보내도 한 건으로 합치고 보존 만료 시각을 늘리지 않으며 받은 이름을 지우지 않는다")
    void mergesResend() {
        preserveRides.execute(preserve(ride(1, USER).build()));

        PreserveRidesResult result = preserveRides.execute(preserve(ride(1, USER)
                .rentStationName(null)
                .returnStationName(null)
                .retainUntil(time("2040-01-01T00:00:00"))
                .build()));

        assertThat(result).isEqualTo(new PreserveRidesResult(1, 0, 1, List.of()));
        assertThat(central.count("ride_history")).isOne();
        assertThat(central.count("ride_fee_history")).isOne();
        assertThat(central.ride(rideId(1)))
                .containsEntry("retention_until", timestamp("2031-12-20T10:00:00"))
                .containsEntry("rent_station_name", "시청역 1번 출구")
                .containsEntry("return_station_name", "광화문 광장");
    }

    @Test
    @DisplayName("API-RNT-52 나중에 온 billing 결과와 신고 처리 결과는 채우고, 늦게 온 처리 전 상태로 되돌리지 않는다")
    void keepsProcessedResults() {
        PreservedRide before = ride(1, USER)
                .fees(List.of(fee(1, 1000, null)))
                .reports(List.of(RECEIVED))
                .build();
        PreservedRide after = ride(1, USER).reports(List.of(FIXED)).build();

        preserveRides.execute(preserve(before));
        preserveRides.execute(preserve(after));
        preserveRides.execute(preserve(before));

        assertThat(query.findFees(rideId(1)))
                .singleElement()
                .satisfies(fee -> assertThat(fee.billingResult()).isEqualTo("APPLIED"));
        assertThat(query.findReports(rideId(1)))
                .singleElement()
                .satisfies(report -> assertThat(report.status()).isEqualTo("FIXED"));
    }

    @Test
    @DisplayName("API-RNT-52 이관 대여와 요금 미확정 대여의 차수 0은 비워 두고 기존 요금 단위를 옮긴다")
    void savesMigratedAndPendingRides() {
        preserveRides.execute(preserve(
                migrated(1, USER).build(),
                ride(2, USER).feeRevision(0).feeAmount(null).fees(List.of()).build()));

        assertThat(central.ride(rideId(1)))
                .containsEntry("fee_revision", null)
                .containsEntry("fee_amount", 500)
                .containsEntry("legacy_fee_unit", "KRW")
                .containsEntry("due_at", null)
                .containsEntry("is_late_return", null);
        assertThat(central.ride(rideId(2)))
                .containsEntry("fee_revision", null)
                .containsEntry("fee_amount", null)
                .containsEntry("is_late_return", true);
    }

    @Test
    @DisplayName("D-RNT-202 회원 번호가 없거나 탈퇴가 확정된 회원이면 남아 있던 번호도 비우고 끊은 시각을 남긴다")
    void unlinksWithdrawnUsers() {
        fixture.addRide(rideId(1), USER, "2026-12-20T10:00:00");
        fixture.addRide(rideId(2), USER, "2026-12-20T10:00:00");
        fixture.addWithdrawal(USER, "CONFIRMED");
        fixture.addWithdrawal(OTHER_USER, "LOCKED");

        PreserveRidesResult result = preserveRides.execute(preserve(
                ride(1, USER).build(),
                ride(2, null).build(),
                ride(3, USER).build(),
                ride(4, OTHER_USER).build()));

        assertThat(result.createdCount()).isEqualTo(2);
        assertThat(result.unlinkedIds()).containsExactlyInAnyOrder(rideId(1), rideId(2), rideId(3));
        for (int number = 1; number <= 3; number++) {
            assertThat(central.ride(rideId(number)))
                    .containsEntry("user_id", null)
                    .containsEntry("unlinked_at", timestamp("2026-12-29T10:00:00"))
                    .containsEntry("is_end_received", true);
        }
        assertThat(central.ride(rideId(4))).containsEntry("user_id", OTHER_USER).containsEntry("unlinked_at", null);
    }

    @Test
    @DisplayName("D-RNT-202 한 번 끊은 대여는 회원 번호가 다시 와도 잇지 않고 처음 끊은 시각을 둔다")
    void keepsUnlinked() {
        preserveRides.execute(preserve(ride(1, null).build()));
        fixture.moveTo("2026-12-30T10:00:00");

        PreserveRidesResult result =
                preserveRides.execute(preserve(ride(1, USER).build()));

        assertThat(result.unlinkedIds()).containsExactly(rideId(1));
        assertThat(central.ride(rideId(1)))
                .containsEntry("user_id", null)
                .containsEntry("unlinked_at", timestamp("2026-12-29T10:00:00"));
    }

    @Test
    @DisplayName("API-RNT-52 한 묶음 500건을 모두 처리한다")
    void preservesFullChunk() {
        List<PreservedRide> rides = IntStream.rangeClosed(1, 500)
                .mapToObj(number -> ride(number, userId(number)).build())
                .toList();

        PreserveRidesResult result = preserveRides.execute(preserve(rides.toArray(PreservedRide[]::new)));

        assertThat(result).isEqualTo(new PreserveRidesResult(500, 500, 0, List.of()));
        assertThat(central.count("ride_fee_history")).isEqualTo(500);
    }

    @Test
    @DisplayName("F-RNT-34 철거 전 1단계 이미 기록한 검증과 종료 적용 번호가 다르면 받지 않는다")
    void rejectsOtherEnd() {
        fixture.addVerification(TENANT, 1, false);

        assertRejected(
                PreserveRidesCommand.builder()
                        .prevTenantId(TENANT)
                        .endAppliedNo(43)
                        .rides(List.of(ride(1, USER).build()))
                        .build(),
                RentalErrorCode.RNT_HANDOVER_NOT_READY);
    }

    @Test
    @DisplayName("F-RNT-34 철거 전 5단계 조회를 전환한 동안에는 받지 않고, 되돌리면 다시 받는다")
    void rejectsWhileSwitched() {
        fixture.switchToCentral(TENANT);
        assertRejected(preserve(ride(1, USER).build()), RentalErrorCode.RNT_HANDOVER_SWITCHED);

        fixture.switchBack(TENANT);
        assertThat(preserveRides.execute(preserve(ride(1, USER).build())).createdCount())
                .isOne();
    }

    @Test
    @DisplayName("API-RNT-52 다른 지자체의 번호가 섞여 있으면 하나도 저장하지 않는다")
    void rejectsOtherTenantRide() {
        assertRejected(
                preserve(
                        ride(1, USER).build(),
                        ride(2, USER).rideId(rideId(OTHER_TENANT, 2)).build()),
                RentalErrorCode.RNT_INVALID_REQUEST);
    }

    private void assertRejected(PreserveRidesCommand command, RentalErrorCode code) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> preserveRides.execute(command))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(code);
        assertThat(central.count("ride_history")).isZero();
    }

    private static String userId(int number) {
        return "0193d4e7-1da0-7fa4-a502-%012x".formatted(number);
    }

    private static @Nullable Timestamp timestamp(String koreanTime) {
        OffsetDateTime time = time(koreanTime);
        return Timestamp.from(time.toInstant());
    }
}
