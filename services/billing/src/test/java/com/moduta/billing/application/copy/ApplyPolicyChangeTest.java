package com.moduta.billing.application.copy;

import static com.moduta.billing.BillingTestConfig.START;
import static com.moduta.billing.application.copy.PolicyVersions.product;
import static com.moduta.billing.application.copy.PolicyVersions.version;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.copy.ApplyPolicyChange.Outcome;
import com.moduta.billing.domain.copy.PolicyChange;
import com.moduta.billing.domain.copy.PolicyVersion;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@BillingTest
class ApplyPolicyChangeTest {

    private static final String PRICES = """
            SELECT p.tenant_id || ' ' || p.policy_version || ' ' || p.product_id || ' ' || p.price
            FROM pass_product p ORDER BY 1""";
    private static final PolicyVersion V1 = version("V1", 1, START.minusDays(10), 1000);
    private static final PolicyVersion V2 = version("V2", 2, START.plusDays(10), 2000);

    @Autowired
    ApplyPolicyChange applyPolicyChange;

    @Autowired
    BillingFixture fixture;

    @Test
    @DisplayName("F-BIL-14 1·2단계 바로 다음 순서의 버전을 시행 전이어도 저장하고, 이미 반영한 순서는 버린다")
    void savesNext() {
        assertThat(deliver("001", V1)).isEqualTo(Outcome.DONE);
        assertThat(deliver("001", V2)).isEqualTo(Outcome.DONE);
        assertThat(deliver("001", version("V1", 1, START.minusDays(10), 9999))).isEqualTo(Outcome.DONE);

        assertThat(fixture.texts(PRICES)).containsExactly("001 V1 DAY 1000", "001 V2 DAY 2000");
        assertThat(fixture.row("SELECT * FROM policy_copy WHERE policy_version = 'V2'"))
                .containsEntry("change_seq", 2L)
                .containsEntry("refund_window_days", 7)
                .containsEntry("partial_refund", "NONE");
        assertThat(lastChangeSeq("001")).isEqualTo(2L);
    }

    @Test
    @DisplayName("F-BIL-14 2단계 같은 버전이 더 큰 순서로 다시 오면(재계산) 환불 기준과 상품 전체를 받은 값으로 바꾼다")
    void replacesRecalculated() {
        deliver("001", version("V1", 1, START.minusDays(10), List.of(product("DAY", 1000), product("WEEK", 5000))));

        deliver("001", version("V1", 2, START.minusDays(10), List.of(product("DAY", 1100), product("MONTH", 9000))));

        assertThat(fixture.texts(PRICES)).containsExactly("001 V1 DAY 1100", "001 V1 MONTH 9000");
        assertThat(fixture.row("SELECT * FROM policy_copy")).containsEntry("change_seq", 2L);
    }

    @Test
    @DisplayName("F-BIL-14 2단계 환불 기준이 비고 상품이 없는 첫 기본 정책도 저장한다")
    void savesFirstBasicPolicy() {
        PolicyVersion basic = PolicyVersion.of("V1", 1L, START.minusDays(10), null, null, List.of());

        assertThat(deliver("001", basic)).isEqualTo(Outcome.DONE);

        assertThat(fixture.row("SELECT * FROM policy_copy"))
                .containsEntry("refund_window_days", null)
                .containsEntry("partial_refund", null);
    }

    @Test
    @DisplayName("F-BIL-14 1단계 앞의 변경이 빠졌으면 반영하지 않고 전체를 받아야 한다고 답한다")
    void refusesWhenSkipped() {
        deliver("001", V1);

        assertThat(deliver("001", version("V3", 3, START.minusDays(1), 3000))).isEqualTo(Outcome.MISSING_BEFORE);

        assertThat(fixture.texts(PRICES)).containsExactly("001 V1 DAY 1000");
        assertThat(lastChangeSeq("001")).isEqualTo(1L);
    }

    @Test
    @DisplayName("F-BIL-14 1단계 순서가 맞아도 시행 중인 버전이 없으면 전체를 받아야 한다고 답한다")
    void reportsNoCurrentVersion() {
        PolicyVersion planned = version("V1", 1, START.plusDays(1), 1000);

        assertThat(deliver("001", planned)).isEqualTo(Outcome.NO_CURRENT_VERSION);
        assertThat(deliver("001", planned)).isEqualTo(Outcome.NO_CURRENT_VERSION);
        assertThat(lastChangeSeq("001")).isEqualTo(1L);
    }

    @Test
    @DisplayName("F-BIL-14 2단계 취소된 예약 버전만 상품과 함께 지우고, 취소보다 늦게 온 그 버전은 버린다")
    void deletesCanceled() {
        deliver("001", V1);
        deliver("001", V2);

        assertThat(applyPolicyChange.execute(PolicyChange.cancel("001", 3L, "V2")))
                .isEqualTo(Outcome.DONE);
        assertThat(deliver("001", V2)).isEqualTo(Outcome.DONE);

        assertThat(fixture.texts(PRICES)).containsExactly("001 V1 DAY 1000");
        assertThat(lastChangeSeq("001")).isEqualTo(3L);
    }

    @Test
    @DisplayName("F-BIL-14 변경 순서와 버전은 지자체마다 따로다")
    void separatesTenants() {
        deliver("001", V1);
        deliver("002", version("V1", 1, START.minusDays(10), 7000));
        deliver("002", V2);

        applyPolicyChange.execute(PolicyChange.cancel("002", 3L, "V1"));

        assertThat(fixture.texts(PRICES)).containsExactly("001 V1 DAY 1000", "002 V2 DAY 2000");
        assertThat(lastChangeSeq("001")).isEqualTo(1L);
        assertThat(lastChangeSeq("002")).isEqualTo(3L);
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-14 NF 같은 변경이 두 pod에 함께 와도 한 번만 반영하고, 이어진 변경과 겹쳐도 순서를 건너뛰지 않는다")
    void appliesOnceWhenConcurrent() {
        assertThat(ConcurrentCalls.twice(() -> deliver("001", V1)))
                .containsOnly(new ConcurrentCalls.Outcome<>(Outcome.DONE, null));

        List<ConcurrentCalls.Outcome<Outcome>> outcomes = ConcurrentCalls.together(
                () -> deliver("001", V2), () -> applyPolicyChange.execute(PolicyChange.cancel("001", 3L, "V2")));

        assertThat(outcomes.getFirst().value()).isEqualTo(Outcome.DONE);
        if (outcomes.getLast().value() == Outcome.DONE) {
            assertThat(fixture.texts(PRICES)).containsExactly("001 V1 DAY 1000");
            assertThat(lastChangeSeq("001")).isEqualTo(3L);
        } else {
            assertThat(outcomes.getLast().value()).isEqualTo(Outcome.MISSING_BEFORE);
            assertThat(lastChangeSeq("001")).isEqualTo(2L);
        }
    }

    private Outcome deliver(String tenantId, PolicyVersion version) {
        return applyPolicyChange.execute(PolicyChange.deliver(tenantId, version));
    }

    private Object lastChangeSeq(String tenantId) {
        return fixture.row("SELECT * FROM policy_sync WHERE tenant_id = '" + tenantId + "'")
                .get("last_change_seq");
    }
}
