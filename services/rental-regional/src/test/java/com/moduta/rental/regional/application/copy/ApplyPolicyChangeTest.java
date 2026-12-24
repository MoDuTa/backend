package com.moduta.rental.regional.application.copy;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.policy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.rental.regional.application.copy.ApplyPolicyChange.Outcome;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.port.PolicyPort;
import com.moduta.rental.regional.domain.copy.PolicyChange;
import com.moduta.rental.regional.domain.copy.PolicySnapshot;
import com.moduta.rental.regional.domain.copy.PolicyVersion;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@CopyTest
class ApplyPolicyChangeTest {

    private static final PolicyVersion P1 = policy("P1", 1, "2026-12-01T00:00:00+09:00", 100);
    private static final PolicyVersion P2 = policy("P2", 2, "2026-12-10T00:00:00+09:00", 200);
    private static final PolicyVersion P3 = policy("P3", 3, "2026-12-20T00:00:00+09:00", 300);
    private static final PolicyVersion P4 = policy("P4", 4, "2027-01-01T00:00:00+09:00", 400);

    @Autowired
    ApplyPolicyChange applyPolicyChange;

    @Autowired
    RestorePolicyCopy restorePolicyCopy;

    @Autowired
    PolicyPort policyPort;

    @Autowired
    CopyFixture fixture;

    @Test
    @DisplayName("F-RNT-26 1·2단계 바로 다음 순서의 버전을 시행 전이어도 넣고, 이미 반영한 순서는 버린다")
    void appliesNext() {
        assertThat(applyPolicyChange.execute(PolicyChange.deliver(P1))).isEqualTo(Outcome.APPLIED);
        assertThat(applyPolicyChange.execute(PolicyChange.deliver(P2))).isEqualTo(Outcome.APPLIED);
        assertThat(applyPolicyChange.execute(PolicyChange.deliver(P1))).isEqualTo(Outcome.IGNORED);

        assertThat(versions()).containsExactly("P1", "P2");
        assertThat(fixture.row("SELECT * FROM policy_sync")).containsEntry("last_change_seq", 2L);
    }

    @Test
    @DisplayName("EV-POL-01 같은 버전이 더 큰 순서로 다시 오면(재계산) 받은 값으로 바꾼다")
    void recalculates() {
        applyPolicyChange.execute(PolicyChange.deliver(P1));

        applyPolicyChange.execute(PolicyChange.deliver(policy("P1", 2, "2026-12-01T00:00:00+09:00", 150)));

        assertThat(fixture.row("SELECT * FROM policy_copy"))
                .containsEntry("unit_fee", 150)
                .containsEntry("change_seq", 2L);
    }

    @Test
    @DisplayName("F-RNT-26 1단계 예약 취소면 그 버전을 뺀다. 늦게 와 시행 시각이 지났어도 뺀다")
    void cancelsVersion() {
        applyPolicyChange.execute(PolicyChange.deliver(P1));
        applyPolicyChange.execute(PolicyChange.deliver(P2));

        assertThat(applyPolicyChange.execute(PolicyChange.cancel(3L, "P2"))).isEqualTo(Outcome.APPLIED);

        assertThat(versions()).containsExactly("P1");
    }

    @Test
    @DisplayName("F-RNT-26 1단계 순서가 빠졌으면 바꾸지 않고, 원본의 시행 중·예정 버전으로 통째로 바꾼다(D-RNT-180)")
    void restoresAll() {
        applyPolicyChange.execute(PolicyChange.deliver(P1));
        applyPolicyChange.execute(PolicyChange.deliver(P2));
        applyPolicyChange.execute(PolicyChange.deliver(P3));

        assertThat(applyPolicyChange.execute(PolicyChange.deliver(policy("P6", 6, "2027-02-01T00:00:00+09:00", 600))))
                .isEqualTo(Outcome.MISSING_BEFORE);
        assertThat(versions()).containsExactly("P1", "P2", "P3");

        // P3은 취소를 놓친 예약이다. 시행 시각이 지났지만 원본의 목록에 없다
        PolicyVersion p6 = policy("P6", 6, "2027-02-01T00:00:00+09:00", 600);
        when(policyPort.getSnapshot()).thenReturn(new PolicySnapshot(6, P2, List.of(P4, p6)));
        assertThat(restorePolicyCopy.execute()).isTrue();

        assertThat(versions()).containsExactly("P1", "P2", "P4", "P6");
        assertThat(fixture.row("SELECT * FROM policy_sync")).containsEntry("last_change_seq", 6L);
    }

    @Test
    @DisplayName("D-RNT-180 시행 시각이 현재 버전과 같으면 변경 순서가 큰 것만 지우고, 현재 버전이 없으면 목록에 없는 것을 모두 지운다")
    void deletesUnlisted() {
        applyPolicyChange.execute(PolicyChange.deliver(P1));
        applyPolicyChange.execute(PolicyChange.deliver(policy("SAME-OLD", 2, "2026-12-20T00:00:00+09:00", 1)));
        applyPolicyChange.execute(PolicyChange.deliver(P3));
        applyPolicyChange.execute(PolicyChange.deliver(policy("SAME-NEW", 4, "2026-12-20T00:00:00+09:00", 1)));

        when(policyPort.getSnapshot()).thenReturn(new PolicySnapshot(5, P3, List.of()));
        restorePolicyCopy.execute();
        assertThat(versions()).containsExactly("P1", "P3", "SAME-OLD");

        when(policyPort.getSnapshot()).thenReturn(new PolicySnapshot(6, null, List.of(P4)));
        restorePolicyCopy.execute();
        assertThat(versions()).containsExactly("P4");
    }

    @Test
    @DisplayName("API-POL-19 묻는 사이에 더 최신 순서를 반영했으면 받은 전체를 버린다")
    void dropsOldSnapshot() {
        when(policyPort.getSnapshot()).thenAnswer(call -> {
            applyPolicyChange.execute(PolicyChange.deliver(P1));
            applyPolicyChange.execute(PolicyChange.deliver(P2));
            return new PolicySnapshot(1, P1, List.of());
        });

        assertThat(restorePolicyCopy.execute()).isFalse();

        assertThat(versions()).containsExactly("P1", "P2");
        assertThat(fixture.row("SELECT * FROM policy_sync")).containsEntry("last_change_seq", 2L);
    }

    @Test
    @DisplayName("F-RNT-26 E1 원본이 응답하지 않으면 사본을 바꾸지 않고 실패를 알려 이벤트를 다시 받게 한다")
    void keepsCopyWithoutAnswer() {
        applyPolicyChange.execute(PolicyChange.deliver(P1));
        when(policyPort.getSnapshot()).thenThrow(new IllegalStateException("응답 없음"));

        assertThatThrownBy(restorePolicyCopy::execute).hasMessage("응답 없음");

        assertThat(versions()).containsExactly("P1");
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-26 2단계 이어진 두 순서를 두 pod가 함께 받아도 앞의 것을 건너뛰지 않는다")
    void keepsOrder() {
        var outcomes = ConcurrentCalls.together(
                () -> applyPolicyChange.execute(PolicyChange.deliver(P1)),
                () -> applyPolicyChange.execute(PolicyChange.deliver(P2)));

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(outcomes.getFirst().value()).isEqualTo(Outcome.APPLIED);
        assertThat(outcomes.getLast().value()).isIn(Outcome.APPLIED, Outcome.MISSING_BEFORE);
        long last = outcomes.getLast().value() == Outcome.APPLIED ? 2 : 1;
        assertThat(fixture.row("SELECT * FROM policy_sync")).containsEntry("last_change_seq", last);
        assertThat(fixture.count("policy_copy")).isEqualTo((int) last);
    }

    private List<String> versions() {
        return fixture.texts("SELECT policy_version FROM policy_copy ORDER BY policy_version");
    }
}
