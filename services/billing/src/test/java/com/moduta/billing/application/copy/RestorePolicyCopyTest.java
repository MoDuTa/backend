package com.moduta.billing.application.copy;

import static com.moduta.billing.BillingTestConfig.START;
import static com.moduta.billing.application.copy.PolicyVersions.snapshot;
import static com.moduta.billing.application.copy.PolicyVersions.version;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.port.PolicyPort;
import com.moduta.billing.domain.copy.PolicyChange;
import com.moduta.billing.domain.copy.PolicyVersion;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@BillingTest
class RestorePolicyCopyTest {

    private static final String PRICES =
            "SELECT policy_version || ' ' || price FROM pass_product WHERE tenant_id = '001' ORDER BY 1";
    private static final PolicyVersion V1 = version("V1", 1, START.minusDays(10), 1000);
    private static final PolicyVersion V2 = version("V2", 2, START.minusDays(1), 2000);
    private static final PolicyVersion V4 = version("V4", 4, START.minusHours(1), 4000);
    private static final PolicyVersion V5 = version("V5", 5, START.plusDays(5), 5000);

    @Autowired
    RestorePolicyCopy restorePolicyCopy;

    @Autowired
    ApplyPolicyChange applyPolicyChange;

    @Autowired
    PolicyPort policyPort;

    @Autowired
    MovableClock clock;

    @Autowired
    BillingFixture fixture;

    @Test
    @DisplayName("F-BIL-14 4단계 받은 시행 중·시행 예정 버전으로 바꾸고, 목록에 없는 버전은 시행 시각이 지났어도 모두 지운다")
    void replacesAll() {
        applyPolicyChange.execute(PolicyChange.deliver("001", V1));
        applyPolicyChange.execute(PolicyChange.deliver("001", V2));
        applyPolicyChange.execute(PolicyChange.deliver("002", V1));
        when(policyPort.findSnapshot("001")).thenReturn(Optional.of(snapshot(5, V4, V5)));

        assertThat(restorePolicyCopy.execute("001")).isTrue();

        assertThat(fixture.texts(PRICES)).containsExactly("V4 4000", "V5 5000");
        assertThat(fixture.texts("SELECT policy_version FROM policy_copy WHERE tenant_id = '002'"))
                .containsExactly("V1");
        assertThat(fixture.row("SELECT * FROM policy_sync WHERE tenant_id = '001'"))
                .containsEntry("last_change_seq", 5L)
                .containsEntry("retry_at", null);
    }

    @Test
    @DisplayName("F-BIL-14 4단계 답의 변경 순서가 사본과 같아도 현재 버전을 채우려고 바꾸고, 사본이 더 최신이면 답을 버린다")
    void comparesChangeSeq() {
        applyPolicyChange.execute(PolicyChange.deliver("001", version("V1", 1, START.plusDays(1), 1000)));
        when(policyPort.findSnapshot("001")).thenReturn(Optional.of(snapshot(1, V1)));

        restorePolicyCopy.execute("001");
        assertThat(applyPolicyChange.execute(PolicyChange.deliver("001", V2)))
                .isEqualTo(ApplyPolicyChange.Outcome.DONE);
        restorePolicyCopy.execute("001");

        assertThat(fixture.texts(PRICES)).containsExactly("V1 1000", "V2 2000");
        assertThat(fixture.row("SELECT * FROM policy_sync")).containsEntry("last_change_seq", 2L);
    }

    @Test
    @DisplayName("F-BIL-14 E2 policy가 응답하지 않으면 지금 사본을 두고 1시간(안) 뒤에 다시 묻기로 적는다")
    void keepsWhenNoResponse() {
        applyPolicyChange.execute(PolicyChange.deliver("001", V1));
        when(policyPort.findSnapshot("001")).thenThrow(RemoteCallException.noResponse("policy", new IOException()));

        assertThat(restorePolicyCopy.execute("001")).isFalse();

        assertThat(fixture.texts(PRICES)).containsExactly("V1 1000");
        assertThat(retryAt()).isEqualTo(START.plusHours(1).toInstant());
    }

    @Test
    @DisplayName("F-BIL-14 E2 사본이 없던 지자체의 복구가 실패해도 다시 묻기로 적고, 1시간(안)이 지나야 전체를 받는다")
    void restoresAfterFailedFirst() {
        when(policyPort.findSnapshot("001"))
                .thenThrow(RemoteCallException.noResponse("policy", new IOException()))
                .thenReturn(Optional.of(snapshot(5, V4, V5)));

        restorePolicyCopy.execute("001");
        clock.moveTo(START.plusMinutes(59).toZonedDateTime());
        assertThat(restorePolicyCopy.execute("001")).isFalse();
        assertThat(retryAt()).isEqualTo(START.plusHours(1).toInstant());
        assertThat(fixture.texts(PRICES)).isEmpty();

        clock.moveTo(START.plusHours(1).toZonedDateTime());
        assertThat(restorePolicyCopy.execute("001")).isTrue();
        assertThat(fixture.texts(PRICES)).containsExactly("V4 4000", "V5 5000");
        assertThat(fixture.row("SELECT * FROM policy_sync")).containsEntry("retry_at", null);
    }

    @Test
    @DisplayName("F-BIL-14 E2 겹친 복구가 둘 다 실패하면 먼저 적은 시각을 늦게 끝난 쪽이 미루지 않는다")
    void doesNotPostponeRetryTimeOfOtherRestore() {
        when(policyPort.findSnapshot("001"))
                .thenAnswer(call -> {
                    restorePolicyCopy.execute("001");
                    clock.moveTo(START.plusSeconds(5).toZonedDateTime());
                    throw RemoteCallException.noResponse("policy", new IOException());
                })
                .thenThrow(RemoteCallException.noResponse("policy", new IOException()));

        assertThat(restorePolicyCopy.execute("001")).isFalse();

        assertThat(retryAt()).isEqualTo(START.plusHours(1).toInstant());
    }

    @Test
    @DisplayName("API-POL-19 정책 이력이 없는 지자체라고 답하면 사본을 바꾸지 않는다")
    void keepsWhenUnknown() {
        applyPolicyChange.execute(PolicyChange.deliver("001", V1));
        when(policyPort.findSnapshot("001")).thenReturn(Optional.empty());

        assertThat(restorePolicyCopy.execute("001")).isTrue();

        assertThat(fixture.texts(PRICES)).containsExactly("V1 1000");
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-14 4단계 복구와 새 이벤트가 겹쳐도 더 최신 변경을 되돌리지 않는다")
    void doesNotRevertNewerEvent() {
        applyPolicyChange.execute(PolicyChange.deliver("001", V1));
        when(policyPort.findSnapshot("001")).thenReturn(Optional.of(snapshot(1, V1)));

        List<Outcome<Object>> outcomes = ConcurrentCalls.together(
                () -> restorePolicyCopy.execute("001"),
                () -> applyPolicyChange.execute(PolicyChange.deliver("001", V2)));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(outcomes).extracting(Outcome::value).containsExactly(true, ApplyPolicyChange.Outcome.DONE);
        assertThat(fixture.texts(PRICES)).containsExactly("V1 1000", "V2 2000");
        assertThat(fixture.row("SELECT * FROM policy_sync")).containsEntry("last_change_seq", 2L);
    }

    private Object retryAt() {
        return fixture.jdbc()
                .sql("SELECT retry_at FROM policy_sync WHERE tenant_id = '001'")
                .query(OffsetDateTime.class)
                .single()
                .toInstant();
    }
}
