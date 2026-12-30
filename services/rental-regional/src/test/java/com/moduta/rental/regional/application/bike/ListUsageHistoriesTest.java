package com.moduta.rental.regional.application.bike;

import static com.moduta.rental.regional.application.bike.BikeFixture.time;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.regional.application.bike.dto.ListUsageHistoriesResult;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.UsageHistory;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import java.util.List;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@CopyTest
class ListUsageHistoriesTest {

    private static final String BIKE = "001-000001";

    @Autowired
    ListUsageHistories listUsageHistories;

    @Autowired
    JdbcClient jdbc;

    BikeFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new BikeFixture(jdbc);
        fixture.addBike(BIKE, "001-S1");
        fixture.addBike("001-000002", "001-S1");
    }

    @Test
    @DisplayName("F-RNT-13 기본: 그 자전거의 이력을 최근 변경부터 주고, 처음 등록한 줄은 이전 상태가 없다")
    void lists() {
        fixture.addHistory(BIKE, null, "UNPLACED", null, "REGISTERED", "2026-12-01T09:00:00");
        fixture.addHistory(BIKE, "UNPLACED", "IDLE", null, "RETURNED", "2026-12-02T09:00:00");
        fixture.addHistory("001-000002", null, "UNPLACED", null, "REGISTERED", "2026-12-03T09:00:00");

        List<UsageHistory> histories =
                listUsageHistories.execute(BIKE, null, 20).items();

        assertThat(histories).extracting(UsageHistory::getCauseType).containsExactly("RETURNED", "REGISTERED");
        UsageHistory last = histories.getFirst();
        assertThat(last.getFromStatus()).isEqualTo(UsageStatus.UNPLACED);
        assertThat(last.getToStatus()).isEqualTo(UsageStatus.IDLE);
        assertThat(last.getToStationId()).isEqualTo("001-S1");
        assertThat(last.getCauseId()).isEqualTo("C1");
        assertThat(last.getActorId()).isNull();
        assertThat(last.getChangedAt()).isAtSameInstantAs(time("2026-12-02T09:00:00"));
        assertThat(histories.getLast().getFromStatus()).isNull();
    }

    @Test
    @DisplayName("API-RNT-16 같은 시각에 바뀐 이력도 이어 받을 때 빠지거나 겹치지 않는다")
    void pages() {
        for (String cause : List.of("C1", "C2", "C3")) {
            fixture.addHistory(BIKE, "IDLE", "IDLE", null, cause, "2026-12-02T09:00:00");
        }

        ListUsageHistoriesResult first = listUsageHistories.execute(BIKE, null, 2);
        ListUsageHistoriesResult second = listUsageHistories.execute(BIKE, first.nextCursor(), 2);

        assertThat(first.items()).extracting(UsageHistory::getCauseType).containsExactly("C3", "C2");
        assertThat(second.items()).extracting(UsageHistory::getCauseType).containsExactly("C1");
        assertThat(second.nextCursor()).isNull();
    }

    @Test
    @DisplayName("API-RNT-16 이 지자체에 없는 자전거는 404, 다른 자전거의 커서는 400으로 거절한다")
    void rejects() {
        fixture.addHistory(BIKE, null, "UNPLACED", null, "REGISTERED", "2026-12-01T09:00:00");
        fixture.addHistory(BIKE, "UNPLACED", "IDLE", null, "RETURNED", "2026-12-02T09:00:00");
        String cursor = listUsageHistories.execute(BIKE, null, 1).nextCursor();

        assertRejected(() -> listUsageHistories.execute("002-000001", null, 20), RentalErrorCode.RNT_BIKE_NOT_FOUND);
        assertRejected(() -> listUsageHistories.execute("001-000002", cursor, 20), RentalErrorCode.RNT_INVALID_REQUEST);
    }

    private static void assertRejected(ThrowingCallable call, RentalErrorCode code) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(call)
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }
}
