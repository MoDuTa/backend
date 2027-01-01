package com.moduta.billing.infra.event.publish;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig;
import com.moduta.billing.application.port.AlertPort;
import com.moduta.billing.application.port.AlertPort.UserAlert;
import com.moduta.billing.application.port.AlertPort.UserAlertType;
import com.moduta.billing.application.port.ChargeEventPort;
import com.moduta.billing.application.port.ChargeEventPort.ProcessedCharge;
import com.moduta.common.event.outbox.OutboxProperties;
import com.moduta.common.event.testing.OutboxEvents;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@BillingTest
class ChargeEventPublisherTest {

    @Autowired
    ChargeEventPort chargeEvents;

    @Autowired
    AlertPort alerts;

    @Autowired
    OutboxProperties outboxProperties;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Test
    @DisplayName("D-BIL-27 요금 처리 결과는 전용 스레드가 보내고, 대량 알림은 기본 스레드가 보낸다")
    void separatesChargeFromAlerts() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            alerts.requestUserAlert(new UserAlert(
                    UserAlertType.BIL_TENANT_PAUSED,
                    "U1",
                    "001",
                    "001:3:U1",
                    "001",
                    BillingTestConfig.START,
                    Map.of()));
            chargeEvents.publishProcessed(
                    new ProcessedCharge("001-R1", 1, "001", "U1", "APPLIED", null, 1000, BillingTestConfig.START));
        });

        assertThat(OutboxEvents.all(jdbc))
                .filteredOn(event -> outboxProperties.separateTypes().contains(event.eventType()))
                .extracting(OutboxEvents.Saved::topic)
                .containsExactly("central.billing.charge-processed");
    }
}
