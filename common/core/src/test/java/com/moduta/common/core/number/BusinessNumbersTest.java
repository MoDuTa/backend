package com.moduta.common.core.number;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.core.testing.TestNumbers;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BusinessNumbersTest {

    private final MovableClock clock = MovableClock.at("2026-12-22T09:00:00");
    private final BusinessNumbers numbers = new BusinessNumbers(clock);

    @Test
    @DisplayName("UUIDv7이고 앞 48비트가 만든 시각이다")
    void encodesTimeAsVersion7() {
        UUID uuid = numbers.nextUuid();

        assertThat(uuid.version()).isEqualTo(7);
        assertThat(uuid.variant()).isEqualTo(2);
        assertThat(uuid.getMostSignificantBits() >>> 16).isEqualTo(clock.millis());
    }

    @Test
    @DisplayName("같은 시각에 순번이 넘칠 만큼 만들어도 나중 번호가 더 크다")
    void staysOrderedWithinSameMillisecond() {
        List<String> made = Stream.generate(numbers::next).limit(10_000).toList();

        assertThat(made).isSorted().doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("시계가 뒤로 가도 나중 번호가 더 크다")
    void staysOrderedWhenClockMovesBack() {
        String before = numbers.next();
        clock.advance(Duration.ofMinutes(-5));

        assertThat(numbers.next()).isGreaterThan(before);
    }

    @Test
    @DisplayName("여러 스레드가 함께 만들어도 겹치지 않는다")
    void neverRepeatsAcrossThreads() {
        Set<String> made = ConcurrentHashMap.newKeySet();
        IntStream.range(0, 20_000).parallel().forEach(i -> made.add(numbers.next()));

        assertThat(made).hasSize(20_000);
    }

    @Test
    @DisplayName("지자체 번호를 앞에 붙이면 40자다")
    void prefixesTenantId() {
        assertThat(numbers.next(TestNumbers.SEOUL)).hasSize(40).startsWith("001-");
    }
}
