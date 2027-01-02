package com.moduta.rental.central.application.history;

import static com.moduta.rental.central.application.history.HistoryFixture.OTHER_TENANT;
import static com.moduta.rental.central.application.history.HistoryFixture.TENANT;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.rental.central.CentralFixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@HistoryTest
class DeleteStaleDigestsTest {

    @Autowired
    DeleteStaleDigests deleteStaleDigests;

    @Autowired
    HistoryFixture fixture;

    @Autowired
    CentralFixture central;

    @BeforeEach
    void setUp() {
        fixture.moveTo("2026-12-29T04:40:00");
    }

    @Test
    @DisplayName("F-RNT-34 철거 전 3단계 받은 지 1일(안)이 지난 묶음만 지자체와 상관없이 지우고, 다시 돌아도 결과가 같다")
    void deletesOnlyStale() {
        fixture.addDigest(TENANT, 1);
        fixture.addDigest(TENANT, 2);
        fixture.addDigest(OTHER_TENANT, 3);
        fixture.receiveDigestAt(1, "2026-12-28T04:39:59");
        fixture.receiveDigestAt(2, "2026-12-28T04:40:00");
        fixture.receiveDigestAt(3, "2026-12-20T00:00:00");

        deleteStaleDigests.execute();
        deleteStaleDigests.execute();

        assertThat(central.row("SELECT verify_round FROM handover_digest")).containsEntry("verify_round", 2);
    }

    @Test
    @DisplayName("F-RNT-34 철거 전 3단계 한 번에 지우는 수보다 많이 남아도 모두 지운다")
    void deletesAllChunks() {
        fixture.jdbc().sql("""
                INSERT INTO handover_digest
                    (prev_tenant_id, end_applied_no, verify_round, base_at, ride_id, fee_revision, created_at)
                SELECT '001', 42, 1, '2026-12-19', '001-' || number, 0, '2026-12-19'
                FROM generate_series(1, 5001) AS number
                """).update();

        deleteStaleDigests.execute();

        assertThat(central.count("handover_digest")).isZero();
    }
}
