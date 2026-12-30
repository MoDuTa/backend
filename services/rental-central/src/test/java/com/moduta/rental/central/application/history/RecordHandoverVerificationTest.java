package com.moduta.rental.central.application.history;

import static com.moduta.rental.central.application.history.HandoverSample.BASE_AT;
import static com.moduta.rental.central.application.history.HandoverSample.END_APPLIED_NO;
import static com.moduta.rental.central.application.history.HandoverSample.migrated;
import static com.moduta.rental.central.application.history.HandoverSample.preserve;
import static com.moduta.rental.central.application.history.HandoverSample.ride;
import static com.moduta.rental.central.application.history.HandoverSample.rideId;
import static com.moduta.rental.central.application.history.HandoverSample.source;
import static com.moduta.rental.central.application.history.HandoverSample.verify;
import static com.moduta.rental.central.application.history.HistoryFixture.OTHER_TENANT;
import static com.moduta.rental.central.application.history.HistoryFixture.OTHER_USER;
import static com.moduta.rental.central.application.history.HistoryFixture.TENANT;
import static com.moduta.rental.central.application.history.HistoryFixture.USER;
import static com.moduta.rental.central.application.history.HistoryFixture.time;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.central.CentralFixture;
import com.moduta.rental.central.application.history.dto.GetHandoverVerificationResult;
import com.moduta.rental.central.application.history.dto.RecordHandoverVerificationCommand;
import com.moduta.rental.central.application.history.dto.RecordHandoverVerificationResult;
import com.moduta.rental.central.domain.RentalErrorCode;
import com.moduta.rental.central.domain.handover.HandoverComparison;
import com.moduta.rental.central.domain.handover.HandoverQueryResults;
import com.moduta.rental.central.domain.handover.HandoverQueryResults.RoleResult;
import com.moduta.rental.central.domain.handover.HandoverRound;
import com.moduta.rental.central.domain.handover.HandoverVerification;
import com.moduta.rental.central.domain.handover.SourceRide;
import com.moduta.rental.central.domain.history.PreservedRide;
import com.moduta.rental.central.domain.history.RemainingRides;
import com.moduta.rental.central.domain.history.RideHistoryRepository;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@HistoryTest
class RecordHandoverVerificationTest {

    @Autowired
    RecordHandoverVerification recordHandoverVerification;

    @Autowired
    GetHandoverVerification getHandoverVerification;

    @Autowired
    PreserveRides preserveRides;

    @Autowired
    RideHistoryRepository rides;

    @Autowired
    HistoryFixture fixture;

    @Autowired
    CentralFixture central;

    @BeforeEach
    void setUp() {
        fixture.moveTo("2026-12-29T10:00:00");
    }

    @Test
    @DisplayName("API-RNT-53 묶음을 모으다가 마지막 묶음에서 대조하고 통과를 기록한다. 저장한 기록은 API-RNT-55로 읽힌다")
    void passes() {
        preserveRides.execute(
                preserve(ride(1, USER).build(), migrated(2, OTHER_USER).build()));
        fixture.addRide(rideId(OTHER_TENANT, 3), USER, "2026-12-20T10:00:00");

        RecordHandoverVerificationResult first =
                record(verify(1, source(1, 1)).sourceCount(2).lastChunk(false).build());
        assertThat(first).isEqualTo(new RecordHandoverVerificationResult(1, 2, null, null));
        assertThat(central.count("handover_verification")).isZero();

        RecordHandoverVerificationResult last =
                record(verify(1, source(2, 0)).sourceCount(2).build());

        assertThat(last.comparison()).isEqualTo(new HandoverComparison(2, 0, 0, List.of(), List.of()));
        HandoverVerification verification = last.verification();
        assertThat(verification.isPassed()).isTrue();
        assertThat(verification.verifiedAt()).isAtSameInstantAs(time("2026-12-29T10:00:00"));
        assertThat(verification.queryResults()).isEqualTo(results(2, 2));
        assertThat(central.count("handover_digest")).isZero();
        assertThat(central.row("SELECT verified_by FROM handover_verification"))
                .containsEntry("verified_by", HandoverSample.ADMIN);
        assertThat(fixture.jdbc()
                        .sql("SELECT jsonb_object_keys(query_results) FROM handover_verification")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder("citizen", "tenantAdmin", "centralAdmin");
        GetHandoverVerificationResult saved = get();
        assertThat(saved.verification().verifyRound()).isEqualTo(1);
        assertThat(saved.verification().sourceCount()).isEqualTo(2);
        assertThat(saved.verification().queryResults()).isEqualTo(results(2, 2));
        assertThat(saved.remaining()).isEqualTo(new RemainingRides(true, true));
    }

    @Test
    @DisplayName("D-RNT-202 이용 내역이 0건이면 세 권한 모두 0건을 조회하고 통과한다")
    void passesWithoutRides() {
        fixture.addRide(rideId(OTHER_TENANT, 1), USER, "2026-12-20T10:00:00");

        record(verify(1).build());

        HandoverVerification saved = get().verification();
        assertThat(saved.isPassed()).isTrue();
        assertThat(saved.sourceCount()).isZero();
        assertThat(saved.receivedCount()).isZero();
        assertThat(saved.queryResults()).isEqualTo(results(0, 0));
    }

    @Test
    @DisplayName("D-RNT-203 검증 전에 모두 탈퇴했으면 건수는 그대로고 시민의 조회 건수만 0이다")
    void passesWhenAllWithdrawnBefore() {
        preserveRides.execute(preserve(ride(1, null).build(), ride(2, null).build()));

        record(verify(1, source(1, 1), source(2, 1)).build());

        GetHandoverVerificationResult saved = get();
        assertThat(saved.verification().isPassed()).isTrue();
        assertThat(saved.verification().sourceCount()).isEqualTo(2);
        assertThat(saved.verification().queryResults()).isEqualTo(results(0, 2));
        assertThat(saved.remaining()).isEqualTo(new RemainingRides(false, false));
    }

    @Test
    @DisplayName("D-RNT-203 검증한 뒤에 모두 탈퇴했으면 시민의 조회 건수가 1 이상으로 남아 검증 전 탈퇴와 구분된다")
    void keepsCheckedCountWhenWithdrawnAfter() {
        preserveRides.execute(preserve(ride(1, USER).build()));
        record(verify(1, source(1, 1)).build());

        rides.unlink(USER, time("2026-12-29T11:00:00"));

        GetHandoverVerificationResult saved = get();
        assertThat(saved.verification().sourceCount()).isOne();
        assertThat(saved.verification().queryResults()).isEqualTo(results(1, 1));
        assertThat(saved.remaining()).isEqualTo(new RemainingRides(false, false));
    }

    @Test
    @DisplayName("API-RNT-53 중앙에 없거나 상세를 넘겨받지 않은 대여를 누락으로 세고 번호를 돌려준다")
    void findsMissing() {
        preserveRides.execute(preserve(ride(1, USER).build()));
        fixture.addRide(rideId(2), USER, "2026-12-20T11:00:00");

        RecordHandoverVerificationResult result =
                record(verify(1, source(1, 1), source(2, 1), source(3, 1)).build());

        assertThat(result.comparison())
                .isEqualTo(new HandoverComparison(2, 2, 0, List.of(rideId(2), rideId(3)), List.of()));
        assertThat(result.verification().isPassed()).isFalse();
        // 상세를 넘겨받지 않은 대여는 시민도 관리자도 상세를 볼 수 없다. 최근에 시작한 그 건에서 멈춘다
        assertThat(result.verification().queryResults())
                .isEqualTo(new HandoverQueryResults(
                        new RoleResult(1, false), new RoleResult(1, false), new RoleResult(1, false)));
    }

    @Test
    @DisplayName("API-RNT-53 차수가 다르거나 원본에 없거나 회원 연결이 맞지 않는 대여를 불일치로 센다")
    void findsMismatch() {
        preserveRides.execute(preserve(
                ride(1, USER).build(),
                ride(2, USER).build(),
                ride(3, OTHER_USER).build(),
                ride(4, USER).build(),
                ride(5, USER).build()));
        fixture.addWithdrawal(OTHER_USER, "CONFIRMED");
        fixture.jdbc()
                .sql("UPDATE ride_history SET user_id = NULL WHERE ride_id = ?")
                .param(rideId(4))
                .update();

        // 1은 차수가 다르고, 2는 원본에 없고, 3은 탈퇴한 회원의 번호가 남았고, 4는 끊은 시각 없이 비어 있다
        RecordHandoverVerificationResult result =
                record(verify(1, source(1, 2), source(3, 1), source(4, 1), source(5, 1))
                        .build());

        assertThat(result.comparison())
                .isEqualTo(new HandoverComparison(
                        5, 0, 4, List.of(), List.of(rideId(1), rideId(2), rideId(3), rideId(4))));
        assertThat(result.verification().isPassed()).isFalse();
        assertThat(get().verification().mismatchCount()).isEqualTo(4);
    }

    @Test
    @DisplayName("F-RNT-34 철거 전 3단계 통과하지 못하면 다시 넘긴 뒤 다음 차수로 통과한다")
    void passesAfterCorrection() {
        record(verify(1, source(1, 1)).build());
        assertThat(get().verification().isPassed()).isFalse();

        preserveRides.execute(preserve(ride(1, USER).build()));
        record(verify(2, source(1, 1)).baseAt(BASE_AT.plusMinutes(10)).build());

        assertThat(get().verification().verifyRound()).isEqualTo(2);
        assertThat(get().verification().isPassed()).isTrue();
    }

    @Test
    @DisplayName("D-RNT-201 1년이 지난 대여도 조회하고, 권한마다 최근에 시작한 100건(안)까지 조회한다")
    void checksRecentHundred() {
        PreservedRide[] many = IntStream.rangeClosed(1, 101)
                .mapToObj(number -> ride(number, USER)
                        .startedAt(time("2024-12-20T09:00:00").plusSeconds(number))
                        .dueAt(time("2024-12-20T10:30:00"))
                        .endedAt(time("2024-12-20T10:00:00"))
                        .build())
                .toArray(PreservedRide[]::new);
        preserveRides.execute(preserve(many));

        RecordHandoverVerificationResult result = record(verify(
                        1,
                        IntStream.rangeClosed(1, 101)
                                .mapToObj(number -> source(number, 1))
                                .toArray(SourceRide[]::new))
                .build());

        assertThat(result.verification().queryResults()).isEqualTo(results(100, 100));
        assertThat(result.verification().isPassed()).isTrue();
        assertThat(get().remaining()).isEqualTo(new RemainingRides(true, false));
    }

    @Test
    @DisplayName("D-RNT-202 건수가 같아도 값을 읽지 못한 권한은 성공으로 남기지 않는다")
    void failsWhenUnreadable() {
        preserveRides.execute(preserve(ride(1, null).build()));
        fixture.setEndReason(rideId(1), "UNKNOWN", null);

        HandoverVerification verification =
                record(verify(1, source(1, 1)).build()).verification();

        assertThat(verification.mismatchCount()).isZero();
        assertThat(verification.queryResults())
                .isEqualTo(new HandoverQueryResults(
                        new RoleResult(0, true), new RoleResult(1, false), new RoleResult(1, false)));
        assertThat(verification.isPassed()).isFalse();
    }

    @Test
    @DisplayName("API-RNT-53 조회가 도중에 실패하면 조회할 건수가 아니라 실패한 건까지 실제로 조회해 본 건수를 남긴다")
    void countsOnlyCheckedRides() {
        // 최근에 시작한 3번부터 조회하고 2번에서 실패한다
        preserveRides.execute(preserve(IntStream.rangeClosed(1, 3)
                .mapToObj(number -> ride(number, USER)
                        .startedAt(time("2026-12-20T09:00:00").plusMinutes(number))
                        .build())
                .toArray(PreservedRide[]::new)));
        fixture.setEndReason(rideId(2), "UNKNOWN", null);

        HandoverVerification verification = record(
                        verify(1, source(1, 1), source(2, 1), source(3, 1)).build())
                .verification();

        assertThat(verification.queryResults())
                .isEqualTo(new HandoverQueryResults(
                        new RoleResult(2, false), new RoleResult(2, false), new RoleResult(2, false)));
        assertThat(verification.isPassed()).isFalse();
    }

    @Test
    @DisplayName("D-RNT-208 같은 묶음은 한 번만 세고, 모은 수가 원본 건수와 다르면 묶음을 둔 채 거절한다")
    void rejectsIncompleteDigest() {
        preserveRides.execute(preserve(ride(1, USER).build(), ride(2, USER).build()));
        RecordHandoverVerificationCommand first =
                verify(1, source(1, 1)).sourceCount(2).lastChunk(false).build();
        record(first);
        record(first);

        assertRejected(verify(1, source(1, 1)).sourceCount(2).build(), RentalErrorCode.RNT_INVALID_REQUEST);
        assertThat(central.count("handover_verification")).isZero();
        assertThat(central.count("handover_digest")).isOne();

        assertThat(record(verify(1, source(2, 1)).sourceCount(2).build())
                        .verification()
                        .isPassed())
                .isTrue();
    }

    @Test
    @DisplayName("D-RNT-208 원본을 다시 읽어 보낸 묶음은 섞지 않고, 확정하면 그 차수의 묶음을 모두 지운다")
    void separatesSourceReads() {
        preserveRides.execute(preserve(ride(1, USER).build()));
        record(verify(1, source(9, 1)).sourceCount(2).lastChunk(false).build());
        fixture.addDigest(TENANT, 2);

        RecordHandoverVerificationResult result =
                record(verify(1, source(1, 1)).baseAt(BASE_AT.plusMinutes(10)).build());

        assertThat(result.verification().isPassed()).isTrue();
        assertThat(central.count("handover_digest WHERE verify_round = 1")).isZero();
        assertThat(central.count("handover_digest WHERE verify_round = 2")).isOne();
    }

    @Test
    @DisplayName("D-RNT-210 확정한 차수로 다시 오면 묶음을 저장하지 않고 처음 결과를 번호 목록 없이 답한다")
    void answersConfirmedRound() {
        RecordHandoverVerificationCommand command = verify(1, source(1, 1)).build();
        HandoverVerification first = record(command).verification();
        preserveRides.execute(preserve(ride(1, USER).build()));

        RecordHandoverVerificationResult replayed = record(command);
        RecordHandoverVerificationResult partReplayed =
                record(verify(1, source(1, 1)).lastChunk(false).build());

        assertThat(replayed.comparison()).isNull();
        assertThat(replayed.verification().missingCount()).isOne();
        assertThat(replayed.verification().verifiedAt()).isAtSameInstantAs(first.verifiedAt());
        assertThat(partReplayed.verification().isPassed()).isFalse();
        assertThat(central.count("handover_digest")).isZero();
        assertThat(central.count("handover_verification")).isOne();
    }

    @Test
    @DisplayName("D-RNT-210 확정한 차수인데 원본을 읽은 시각이나 건수가 다르면 거절한다")
    void rejectsOtherSourceForConfirmedRound() {
        record(verify(1, source(1, 1)).build());

        assertRejected(
                verify(1, source(1, 1)).baseAt(BASE_AT.plusNanos(1000)).build(), RentalErrorCode.RNT_REQUEST_CONFLICT);
        assertRejected(verify(1, source(1, 1), source(2, 1)).build(), RentalErrorCode.RNT_REQUEST_CONFLICT);
        assertThat(central.count("handover_digest")).isZero();
    }

    @Test
    @DisplayName("F-RNT-34 철거 전 1단계 종료 적용 번호가 다르면 다른 비교보다 먼저 거절한다")
    void rejectsOtherEnd() {
        record(verify(1, source(1, 1)).build());

        assertRejected(
                verify(1, source(1, 1))
                        .round(new HandoverRound(TENANT, END_APPLIED_NO + 1, 1))
                        .baseAt(BASE_AT.plusMinutes(1))
                        .build(),
                RentalErrorCode.RNT_HANDOVER_NOT_READY);
    }

    @Test
    @DisplayName("D-RNT-210 조회를 전환한 동안 새 차수는 받지 않고, 확정한 차수로 다시 온 요청에는 답한다")
    void rejectsNewRoundWhileSwitched() {
        record(verify(1).build());
        fixture.switchTo(TENANT, 1, "2026-12-29T11:00:00");

        assertRejected(verify(2).build(), RentalErrorCode.RNT_HANDOVER_SWITCHED);
        assertRejected(
                verify(2, source(1, 1)).sourceCount(2).lastChunk(false).build(), RentalErrorCode.RNT_HANDOVER_SWITCHED);
        assertThat(central.count("handover_digest")).isZero();
        assertThat(record(verify(1).build()).verification().isPassed()).isTrue();
    }

    @Test
    @DisplayName("API-RNT-53 다른 지자체의 번호가 섞여 있으면 받지 않는다")
    void rejectsOtherTenantRide() {
        assertRejected(
                verify(1, new SourceRide(rideId(OTHER_TENANT, 1), 1)).build(), RentalErrorCode.RNT_INVALID_REQUEST);
        assertThat(central.count("handover_digest")).isZero();
    }

    private RecordHandoverVerificationResult record(RecordHandoverVerificationCommand command) {
        return recordHandoverVerification.execute(command);
    }

    private void assertRejected(RecordHandoverVerificationCommand command, RentalErrorCode code) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> record(command))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(code);
    }

    private GetHandoverVerificationResult get() {
        return getHandoverVerification.execute(new TenantId(TENANT));
    }

    private static HandoverQueryResults results(int citizenCount, int adminCount) {
        RoleResult admin = new RoleResult(adminCount, true);
        return new HandoverQueryResults(new RoleResult(citizenCount, true), admin, admin);
    }
}
