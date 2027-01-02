package com.moduta.rental.central.application.history;

import static com.moduta.rental.central.application.history.HandoverSample.ADMIN;
import static com.moduta.rental.central.application.history.HandoverSample.preserve;
import static com.moduta.rental.central.application.history.HandoverSample.ride;
import static com.moduta.rental.central.application.history.HandoverSample.rideId;
import static com.moduta.rental.central.application.history.HandoverSample.round;
import static com.moduta.rental.central.application.history.HandoverSample.source;
import static com.moduta.rental.central.application.history.HandoverSample.verify;
import static com.moduta.rental.central.application.history.HistoryFixture.OTHER_USER;
import static com.moduta.rental.central.application.history.HistoryFixture.TENANT;
import static com.moduta.rental.central.application.history.HistoryFixture.USER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.rental.central.CentralFixture;
import com.moduta.rental.central.application.history.dto.PreserveRidesCommand;
import com.moduta.rental.central.application.history.dto.RecordHandoverVerificationCommand;
import com.moduta.rental.central.application.history.dto.SwitchHandoverCommand;
import com.moduta.rental.central.application.history.dto.SwitchHandoverCommand.Action;
import com.moduta.rental.central.application.withdrawal.ConfirmWithdrawal;
import com.moduta.rental.central.domain.RentalErrorCode;
import com.moduta.rental.central.domain.handover.HandoverVerification;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@HistoryTest
class HandoverConcurrencyTest {

    @Autowired
    PreserveRides preserveRides;

    @Autowired
    RecordHandoverVerification recordHandoverVerification;

    @Autowired
    SwitchHandover switchHandover;

    @Autowired
    DeleteStaleDigests deleteStaleDigests;

    @Autowired
    ConfirmWithdrawal confirmWithdrawal;

    @Autowired
    HistoryFixture fixture;

    @Autowired
    CentralFixture central;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    JdbcTemplate jdbc;

    @RepeatedTest(20)
    @DisplayName("D-RNT-202 탈퇴 확정과 상세 보존이 겹쳐도 탈퇴한 회원의 번호가 남거나 다시 들어가지 않는다")
    void unlinksWithWithdrawal() {
        fixture.addRide(rideId(1), USER, "2026-12-20T10:00:00");
        fixture.addWithdrawal(USER, "LOCKED");

        var outcomes = ConcurrentCalls.together(
                () -> {
                    confirmWithdrawal.execute(USER, "REQUEST", OffsetDateTime.now());
                    return true;
                },
                () -> preserveRides.execute(preserve(
                        ride(1, USER).build(),
                        ride(2, USER).build(),
                        ride(3, OTHER_USER).build())));

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(central.count("ride_history WHERE user_id = '%s'".formatted(USER)))
                .isZero();
        for (int number = 1; number <= 2; number++) {
            assertThat(central.ride(rideId(number)))
                    .containsEntry("is_detail_preserved", true)
                    .doesNotContainEntry("unlinked_at", null);
        }
        assertThat(central.ride(rideId(3))).containsEntry("user_id", OTHER_USER);
    }

    @RepeatedTest(10)
    @DisplayName("API-RNT-52 같은 묶음과 회원 순서가 다른 묶음이 함께 와도 서로 막지 않고 한 건씩 남는다")
    void mergesTogether() {
        PreserveRidesCommand first =
                preserve(ride(1, USER).build(), ride(2, OTHER_USER).build());
        PreserveRidesCommand second = preserve(
                ride(3, OTHER_USER).build(),
                ride(2, OTHER_USER).build(),
                ride(1, USER).build());

        var outcomes =
                ConcurrentCalls.together(() -> preserveRides.execute(first), () -> preserveRides.execute(second));

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(outcomes.stream()
                        .mapToInt(outcome -> outcome.value().createdCount())
                        .sum())
                .isEqualTo(3);
        assertThat(central.count("ride_history")).isEqualTo(3);
    }

    @RepeatedTest(20)
    @DisplayName("D-RNT-210 같은 차수의 마지막 묶음이 함께 와도 한 번만 확정하고 두 쪽이 같은 결과를 답한다")
    void confirmsOnce() {
        preserveRides.execute(preserve(ride(1, USER).build()));
        RecordHandoverVerificationCommand command = verify(1, source(1, 1)).build();

        var outcomes = ConcurrentCalls.twice(() -> recordHandoverVerification.execute(command));

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        HandoverVerification first = outcomes.getFirst().value().verification();
        HandoverVerification second = outcomes.getLast().value().verification();
        assertThat(first.isPassed()).isTrue();
        assertThat(second.isPassed()).isTrue();
        assertThat(first.verifiedAt()).isAtSameInstantAs(second.verifiedAt());
        assertThat(central.count("handover_verification")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("API-RNT-54 전환과 무효가 함께 와도 무효로 남고 전환돼 있지 않다")
    void invalidatesWithSwitch() {
        fixture.addVerification(TENANT, 1, true);

        var outcomes = ConcurrentCalls.together(() -> switchTo(Action.SWITCH), () -> switchTo(Action.INVALIDATE));

        assertThat(outcomes.getLast().error()).isNull();
        assertThat(central.row("SELECT * FROM handover_verification"))
                .containsEntry("switched_at", null)
                .doesNotContainEntry("invalidated_at", null);
    }

    @Test
    @DisplayName("D-RNT-210 새 차수를 대조하는 사이에 앞 차수로 전환되면 새 차수를 기록하지 않고 거절한다")
    void refusesVerificationAfterSwitch() {
        preserveRides.execute(preserve(ride(1, USER).build()));
        fixture.addVerification(TENANT, 1, true);

        // 2차 검증이 전환 전임을 확인하고 대조를 읽으려다 멈춰 있는 동안 1차로 전환한다
        CompletableFuture<?> verification = whileHolding("LOCK TABLE ride_history IN ACCESS EXCLUSIVE MODE", () -> {
            CompletableFuture<?> second = start(() -> recordHandoverVerification.execute(
                    verify(2, source(1, 1), source(2, 1)).build()));
            waitForBlocked(1);
            assertThat(start(() -> switchTo(Action.SWITCH)).join()).isNotNull();
            return second;
        });

        assertRefused(verification, RentalErrorCode.RNT_HANDOVER_SWITCHED);
        assertThat(central.row("SELECT verify_round, switched_at FROM handover_verification"))
                .containsEntry("verify_round", 1)
                .doesNotContainEntry("switched_at", null);
    }

    @Test
    @DisplayName("D-RNT-210 새 차수를 확정하는 중이면 전환은 기다렸다가 새 차수를 보고 거절한다")
    void refusesSwitchAfterVerification() {
        preserveRides.execute(preserve(ride(1, USER).build()));
        fixture.addVerification(TENANT, 1, true);
        recordHandoverVerification.execute(verify(2, source(1, 1), source(2, 1))
                .sourceDigest(List.of(source(1, 1)))
                .lastChunk(false)
                .build());

        // 2차 검증이 기록을 넣고 받은 묶음을 지우려다 멈춰 있는 동안 1차로 전환해 본다
        CompletableFuture<?> switching = whileHolding("SELECT 1 FROM handover_digest FOR UPDATE", () -> {
            CompletableFuture<?> second =
                    start(() -> recordHandoverVerification.execute(verify(2, source(1, 1), source(2, 1))
                            .sourceDigest(List.of(source(2, 1)))
                            .build()));
            waitForBlocked(1);
            CompletableFuture<?> first = start(() -> switchTo(Action.SWITCH));
            waitForBlocked(2);
            assertThat(second).isNotDone();
            return first;
        });

        assertRefused(switching, RentalErrorCode.RNT_HANDOVER_NOT_VERIFIED);
        assertThat(central.count("handover_verification WHERE verify_round = 2 AND NOT is_passed"))
                .isOne();
        assertThat(central.count("handover_verification WHERE switched_at IS NOT NULL"))
                .isZero();
    }

    @Test
    @DisplayName("F-RNT-34 철거 전 5단계 상세를 저장하는 중이면 전환은 그 묶음이 끝난 뒤에 한다")
    void switchesAfterPreserve() {
        preserveRides.execute(preserve(ride(1, USER).build()));
        fixture.addVerification(TENANT, 1, true);

        CompletableFuture<?> both = whileHolding("SELECT 1 FROM user_slot FOR UPDATE", () -> {
            CompletableFuture<?> preserving =
                    start(() -> preserveRides.execute(preserve(ride(2, USER).build())));
            waitForBlocked(1);
            CompletableFuture<?> switching = start(() -> switchTo(Action.SWITCH));
            waitForBlocked(2);
            return CompletableFuture.allOf(preserving, switching);
        });

        assertThat(both).succeedsWithin(Duration.ofSeconds(10));
        assertThat(central.count("ride_history WHERE is_detail_preserved")).isEqualTo(2);
        assertThat(central.count("handover_verification WHERE switched_at IS NOT NULL"))
                .isOne();
    }

    @RepeatedTest(5)
    @DisplayName("F-RNT-34 철거 전 3단계 남은 묶음 삭제가 두 pod에서 함께 돌아도 결과가 같다")
    void deletesStaleDigestsTogether() {
        fixture.addDigest(TENANT, 1);
        fixture.addDigest(TENANT, 2);
        fixture.receiveDigestAt(1, "2026-12-27T10:00:00");

        var outcomes = ConcurrentCalls.twice(() -> {
            deleteStaleDigests.execute();
            return true;
        });

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(central.row("SELECT verify_round FROM handover_digest")).containsEntry("verify_round", 2);
    }

    private HandoverVerification switchTo(Action action) {
        return switchHandover.execute(SwitchHandoverCommand.builder()
                .round(round(1))
                .action(action)
                .operatorId(ADMIN)
                .build());
    }

    /** 이 문장의 잠금을 잡은 채 {@code work}를 하고, 끝나면 푼다. */
    private <T> T whileHolding(String lock, Supplier<T> work) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            jdbc.execute(lock);
            return work.get();
        }));
    }

    private static <T> CompletableFuture<T> start(Supplier<T> call) {
        return CompletableFuture.supplyAsync(call, runnable -> new Thread(runnable).start());
    }

    /** 잠금을 기다리는 연결이 이만큼 될 때까지 기다린다. */
    private void waitForBlocked(int count) {
        await().pollInSameThread()
                .atMost(Duration.ofSeconds(5))
                .until(() -> central.count("pg_stat_activity WHERE cardinality(pg_blocking_pids(pid)) > 0") == count);
    }

    private static void assertRefused(CompletableFuture<?> call, RentalErrorCode code) {
        assertThat(call)
                .failsWithin(Duration.ofSeconds(10))
                .withThrowableOfType(ExecutionException.class)
                .havingCause()
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(code));
    }
}
