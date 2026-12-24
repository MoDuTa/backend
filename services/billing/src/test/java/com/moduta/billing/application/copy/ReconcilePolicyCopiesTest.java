package com.moduta.billing.application.copy;

import static com.moduta.billing.BillingTestConfig.START;
import static com.moduta.billing.application.copy.PolicyVersions.snapshot;
import static com.moduta.billing.application.copy.PolicyVersions.version;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.port.PolicyPort;
import com.moduta.billing.domain.copy.PassProduct;
import com.moduta.billing.domain.copy.PolicyChange;
import com.moduta.billing.domain.copy.PolicyVersion;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.testing.MovableClock;
import java.io.IOException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@BillingTest
class ReconcilePolicyCopiesTest {

    private static final String VERSIONS = "SELECT tenant_id || ' ' || policy_version FROM policy_copy ORDER BY 1";
    private static final PolicyVersion V1 = version("V1", 1, START.minusDays(10), 1000);
    private static final PolicyVersion V2 = version("V2", 2, START.minusDays(1), 2000);

    @Autowired
    ReconcilePolicyCopies reconcilePolicyCopies;

    @Autowired
    ApplyPolicyChange applyPolicyChange;

    @Autowired
    RestorePolicyCopy restorePolicyCopy;

    @Autowired
    PolicyPort policyPort;

    @Autowired
    MovableClock clock;

    @Autowired
    BillingFixture fixture;

    @Test
    @DisplayName("F-BIL-14 3단계 사본이 하나도 없으면 바로 모든 지자체의 전체를 받는다")
    void fillsEmptyCopy() {
        when(policyPort.listLastChangeNos()).thenReturn(Map.of("001", 1L, "002", 2L));
        when(policyPort.findSnapshot("001")).thenReturn(Optional.of(snapshot(1, V1)));
        when(policyPort.findSnapshot("002")).thenReturn(Optional.of(snapshot(2, V2)));

        reconcilePolicyCopies.execute();

        assertThat(fixture.texts(VERSIONS)).containsExactly("001 V1", "002 V2");
    }

    @Test
    @DisplayName("F-BIL-14 3단계 대조한 지 하루가 지나면 목록을 받아 뒤처진 지자체만 채우고, 그 전에는 묻지 않는다")
    void restoresBehindOnceADay() {
        applyPolicyChange.execute(PolicyChange.deliver("001", V1));
        applyPolicyChange.execute(PolicyChange.deliver("002", V1));
        when(policyPort.listLastChangeNos()).thenReturn(Map.of("001", 1L, "002", 1L));
        reconcilePolicyCopies.execute();
        clearInvocations(policyPort);
        when(policyPort.listLastChangeNos()).thenReturn(Map.of("001", 1L, "002", 2L));
        when(policyPort.findSnapshot("002")).thenReturn(Optional.of(snapshot(2, V2)));

        moveTo(Duration.ofDays(1).minusSeconds(1));
        reconcilePolicyCopies.execute();
        verify(policyPort, never()).listLastChangeNos();

        moveTo(Duration.ofDays(1));
        reconcilePolicyCopies.execute();
        reconcilePolicyCopies.execute();

        assertThat(fixture.texts(VERSIONS)).containsExactly("001 V1", "002 V2");
        verify(policyPort, times(1)).listLastChangeNos();
        verify(policyPort, never()).findSnapshot("001");
    }

    @Test
    @DisplayName("F-BIL-14 3단계 D-BIL-26 한 지자체의 변경이 계속 와도 하루 한 번 전체를 대조해 다른 지자체의 놓친 변경을 채운다")
    void reconcilesOnceADayDespiteEvents() {
        applyPolicyChange.execute(PolicyChange.deliver("001", V1));
        when(policyPort.listLastChangeNos()).thenReturn(Map.of("001", 1L)).thenReturn(Map.of("001", 2L, "002", 1L));
        when(policyPort.findSnapshot("002")).thenReturn(Optional.of(snapshot(1, V1)));
        reconcilePolicyCopies.execute();

        moveTo(Duration.ofHours(12));
        applyPolicyChange.execute(PolicyChange.deliver("001", V2));
        when(policyPort.findSnapshot("001")).thenReturn(Optional.of(snapshot(2, V2)));
        restorePolicyCopy.execute("001");
        moveTo(Duration.ofDays(1));
        reconcilePolicyCopies.execute();

        assertThat(fixture.texts(VERSIONS)).containsExactly("001 V2", "002 V1");
        verify(policyPort, times(2)).listLastChangeNos();
    }

    @Test
    @DisplayName("F-BIL-14 E2 다시 물을 때가 되지 않은 지자체는 다른 지자체 때문에 대조가 시작돼도 묻지 않는다")
    void keepsWaitingDuringReconcile() {
        when(policyPort.listLastChangeNos()).thenReturn(Map.of("001", 1L)).thenReturn(Map.of("001", 1L, "002", 1L));
        when(policyPort.findSnapshot("001"))
                .thenThrow(RemoteCallException.noResponse("policy", new IOException()))
                .thenReturn(Optional.of(snapshot(1, V1)));
        reconcilePolicyCopies.execute();
        applyPolicyChange.execute(PolicyChange.deliver("002", V1));

        moveTo(Duration.ofMinutes(10));
        reconcilePolicyCopies.execute();
        verify(policyPort, times(2)).listLastChangeNos();
        verify(policyPort, times(1)).findSnapshot("001");

        moveTo(Duration.ofHours(1));
        reconcilePolicyCopies.execute();
        assertThat(fixture.texts(VERSIONS)).containsExactly("001 V1", "002 V1");
    }

    @Test
    @DisplayName("F-BIL-14 3단계 변경 순서가 같아도 시행 중인 버전이 없는 지자체는 전체를 받는다")
    void restoresWithoutCurrentVersion() {
        applyPolicyChange.execute(PolicyChange.deliver("001", version("V1", 1, START.plusDays(30), 1000)));
        when(policyPort.listLastChangeNos()).thenReturn(Map.of("001", 1L));
        when(policyPort.findSnapshot("001")).thenReturn(Optional.of(snapshot(1, V1)));

        moveTo(Duration.ofDays(1));
        reconcilePolicyCopies.execute();

        assertThat(fixture.row(
                        "SELECT effective_at < timestamptz '2026-12-24T09:00:00+09:00' AS is_current FROM policy_copy"))
                .containsEntry("is_current", true);
    }

    @Test
    @DisplayName("F-BIL-14 E2 목록에 응답이 없으면 사본을 두고 1시간(안) 뒤에 대조부터 다시 한다")
    void retriesListAfterAnHour() {
        applyPolicyChange.execute(PolicyChange.deliver("001", V1));
        when(policyPort.listLastChangeNos())
                .thenThrow(RemoteCallException.noResponse("policy", new IOException()))
                .thenReturn(Map.of("001", 2L));
        when(policyPort.findSnapshot("001")).thenReturn(Optional.of(snapshot(2, V2)));

        moveTo(Duration.ofDays(1));
        reconcilePolicyCopies.execute();
        moveTo(Duration.ofDays(1).plusMinutes(59));
        reconcilePolicyCopies.execute();
        assertThat(fixture.texts(VERSIONS)).containsExactly("001 V1");
        verify(policyPort, times(1)).listLastChangeNos();

        moveTo(Duration.ofDays(1).plusHours(1));
        reconcilePolicyCopies.execute();

        assertThat(fixture.texts(VERSIONS)).containsExactly("001 V2");
    }

    @Test
    @DisplayName("F-BIL-14 E2 한 지자체의 전체를 받지 못해도 나머지를 계속하고, 그 지자체만 1시간(안) 뒤에 다시 받는다")
    void continuesAfterOneFailure() {
        when(policyPort.listLastChangeNos()).thenReturn(Map.of("001", 1L, "002", 2L));
        when(policyPort.findSnapshot("001"))
                .thenThrow(RemoteCallException.noResponse("policy", new IOException()))
                .thenReturn(Optional.of(snapshot(1, V1)));
        when(policyPort.findSnapshot("002")).thenReturn(Optional.of(snapshot(2, V2)));

        reconcilePolicyCopies.execute();
        assertThat(fixture.texts(VERSIONS)).containsExactly("002 V2");

        moveTo(Duration.ofHours(1));
        reconcilePolicyCopies.execute();

        assertThat(fixture.texts(VERSIONS)).containsExactly("001 V1", "002 V2");
        verify(policyPort, times(1)).findSnapshot("002");
        verify(policyPort, times(3)).findSnapshot(any());
    }

    @Test
    @DisplayName("F-BIL-14 3단계 한 지자체의 사본을 저장하지 못해도 나머지를 계속하고, 다음 회차에 다시 한다")
    void continuesAfterSaveFailure() {
        PolicyVersion unsavable =
                version("V1", 1, START.minusDays(10), List.of(new PassProduct("DAY", "1일권", -1, 60, 1, true)));
        Map<String, Long> lastChangeNos = new LinkedHashMap<>();
        lastChangeNos.put("001", 1L);
        lastChangeNos.put("002", 2L);
        applyPolicyChange.execute(PolicyChange.deliver("003", V1));
        when(policyPort.listLastChangeNos()).thenReturn(lastChangeNos);
        when(policyPort.findSnapshot("001"))
                .thenReturn(Optional.of(snapshot(1, unsavable)))
                .thenReturn(Optional.of(snapshot(1, V1)));
        when(policyPort.findSnapshot("002")).thenReturn(Optional.of(snapshot(2, V2)));

        moveTo(Duration.ofDays(1));
        reconcilePolicyCopies.execute();
        assertThat(fixture.texts(VERSIONS)).containsExactly("002 V2", "003 V1");

        reconcilePolicyCopies.execute();
        assertThat(fixture.texts(VERSIONS)).containsExactly("001 V1", "002 V2", "003 V1");
        verify(policyPort, times(1)).findSnapshot("002");
    }

    private void moveTo(Duration elapsed) {
        clock.moveTo(START.plus(elapsed).toZonedDateTime());
    }
}
