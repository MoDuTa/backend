package com.moduta.billing.application.copy;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.port.TenantPort;
import com.moduta.billing.domain.copy.ListedTenant;
import com.moduta.billing.domain.copy.TenantName;
import com.moduta.billing.domain.copy.TenantStatusUpdate;
import com.moduta.common.core.error.RemoteCallException;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@BillingTest
class ReconcileTenantCopiesTest {

    private static final String COPIES = """
            SELECT tenant_id || ' ' || tenant_name || ' ' || coalesce(current_status, '-') || ' '
                   || coalesce(latest_change_no::text, '-')
            FROM tenant_snapshot ORDER BY 1""";
    private static final String JOBS =
            "SELECT tenant_id || ' ' || applied_no || ' ' || notice_status FROM closure_notice_job ORDER BY 1";

    @Autowired
    ReconcileTenantCopies reconcileTenantCopies;

    @Autowired
    ApplyTenantName applyTenantName;

    @Autowired
    TenantPort tenantPort;

    @Autowired
    BillingFixture fixture;

    @Test
    @DisplayName("F-BIL-22 4단계 없거나 뒤처진 지자체를 채우고, 중지를 처음 알았으면 알림 작업을 한 번만 저장한다")
    void fillsMissing() {
        when(tenantPort.listTenants()).thenReturn(List.of(listed("001", "가람시"), listed("002", "나래시")));
        when(tenantPort.findStatus("001"))
                .thenReturn(Optional.of(status("001", 1, "ACTIVE")))
                .thenReturn(Optional.of(status("001", 2, "PAUSED")));
        when(tenantPort.findStatus("002")).thenReturn(Optional.of(status("002", 7, "ENDED")));

        reconcileTenantCopies.execute();
        assertThat(fixture.texts(COPIES)).containsExactly("001 가람시 ACTIVE 1", "002 나래시 ENDED 7");
        assertThat(fixture.texts(JOBS)).containsExactly("002 7 ENDED");

        reconcileTenantCopies.execute();
        reconcileTenantCopies.execute();
        assertThat(fixture.texts(COPIES)).containsExactly("001 가람시 PAUSED 2", "002 나래시 ENDED 7");
        assertThat(fixture.texts(JOBS)).containsExactly("001 2 PAUSED", "002 7 ENDED");
    }

    @Test
    @DisplayName("F-BIL-22 4단계 tenant가 응답하지 않은 지자체는 지금 사본을 두고 나머지를 계속하며, 다음 대조에서 다시 한다")
    void keepsWhenNoResponse() {
        RemoteCallException noResponse = RemoteCallException.noResponse("tenant", new IOException());
        when(tenantPort.listTenants())
                .thenReturn(List.of(listed("001", "가람시"), listed("002", "나래시")))
                .thenThrow(noResponse)
                .thenReturn(List.of(listed("001", "가람시")));
        when(tenantPort.findStatus("001")).thenThrow(noResponse).thenReturn(Optional.of(status("001", 1, "ACTIVE")));
        when(tenantPort.findStatus("002")).thenReturn(Optional.of(status("002", 1, "ACTIVE")));

        reconcileTenantCopies.execute();
        reconcileTenantCopies.execute();
        assertThat(fixture.texts(COPIES)).containsExactly("001 가람시 - -", "002 나래시 ACTIVE 1");

        reconcileTenantCopies.execute();
        assertThat(fixture.texts(COPIES)).containsExactly("001 가람시 ACTIVE 1", "002 나래시 ACTIVE 1");
    }

    @Test
    @DisplayName("F-BIL-22 4단계 이름이 계약과 다른 지자체도 상태는 맞추고 이름은 지금 사본을 둔다. 긴 이름은 그대로 저장한다")
    void reconcilesStatusWithoutName() {
        String longName = "가".repeat(101);
        applyTenantName.execute(TenantName.of("001", "가람시", 1L));
        when(tenantPort.listTenants()).thenReturn(List.of(new ListedTenant("001", null), listed("002", longName)));
        when(tenantPort.findStatus("001")).thenReturn(Optional.of(status("001", 2, "PAUSED")));
        when(tenantPort.findStatus("002")).thenReturn(Optional.of(status("002", 1, "ACTIVE")));

        reconcileTenantCopies.execute();

        assertThat(fixture.texts(COPIES)).containsExactly("001 가람시 PAUSED 2", "002 " + longName + " ACTIVE 1");
        assertThat(fixture.texts(JOBS)).containsExactly("001 2 PAUSED");
    }

    private static ListedTenant listed(String tenantId, String name) {
        return new ListedTenant(tenantId, TenantName.of(tenantId, name, 1L));
    }

    private static TenantStatusUpdate status(String tenantId, long appliedNo, String status) {
        return TenantStatusUpdate.fromSource(
                tenantId,
                appliedNo,
                TenantStatusUpdate.applied(appliedNo, status, START, status.equals("ACTIVE")),
                null);
    }
}
