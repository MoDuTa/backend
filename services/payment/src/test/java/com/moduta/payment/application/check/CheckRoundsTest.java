package com.moduta.payment.application.check;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.payment.application.DatabaseNow;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CheckRoundsTest {

    private final MovableClock clock = MovableClock.at("2026-12-19T10:00:00");
    private final CheckRounds rounds = new CheckRounds(new DatabaseNow(clock::instant));
    private final List<Integer> done = new ArrayList<>();
    private final List<Integer> postponed = new ArrayList<>();

    @Test
    @DisplayName("D-PAY-25 30초가 지나면 새 건을 시작하지 않는다. 종류가 다른 건도 같은 시간을 나눠 쓴다")
    void stopsAfterTimeLimit() {
        CheckRounds.Round round = rounds.start();

        assertThat(round.run(List.of(1), this::takeTenSeconds, postponed::add)).isTrue();
        assertThat(round.run(List.of(2, 3, 4, 5), this::takeTenSeconds, postponed::add))
                .isFalse();

        assertThat(done).containsExactly(1, 2, 3);
        assertThat(postponed).isEmpty();
    }

    @Test
    @DisplayName("D-PAY-13 한 건에서 예외가 나면 그 건만 뒤로 미루고 나머지를 계속한다")
    void continuesAfterError() {
        boolean allDone = rounds.start()
                .run(
                        List.of(1, 2, 3),
                        one -> {
                            if (one == 2) {
                                throw new IllegalStateException("시험");
                            }
                            done.add(one);
                        },
                        postponed::add);

        assertThat(allDone).isFalse();
        assertThat(done).containsExactly(1, 3);
        assertThat(postponed).containsExactly(2);
    }

    @Test
    @DisplayName("D-PAY-13 뒤로 미루는 것까지 실패해도 나머지를 계속한다")
    void continuesAfterPostponeError() {
        rounds.start()
                .run(
                        List.of(1, 2),
                        one -> {
                            done.add(one);
                            throw new IllegalStateException("시험");
                        },
                        one -> {
                            throw new IllegalStateException("시험");
                        });

        assertThat(done).containsExactly(1, 2);
    }

    private void takeTenSeconds(int one) {
        done.add(one);
        clock.advance(Duration.ofSeconds(10));
    }
}
