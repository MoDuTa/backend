package com.moduta.billing.infra.event.consume;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.copy.ReconcilePolicyCopies;
import com.moduta.billing.application.port.PolicyPort;
import com.moduta.billing.domain.copy.PolicySnapshot;
import com.moduta.billing.domain.copy.PolicyVersion;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.testing.EventEnvelopes;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

/** 받은 내용은 발행하는 서비스의 API 명세서 예시에서 번호만 바꾼 것이다. */
@BillingTest
class CopyEventHandlerTest {

    private static final String VERSIONS = "SELECT policy_version FROM policy_copy ORDER BY 1";
    private static final String RETRY_AT =
            "SELECT to_char(retry_at AT TIME ZONE 'Asia/Seoul', 'YYYY-MM-DD HH24:MI') FROM policy_sync";
    private static final String DELIVERED = """
            {"tenantId":"001","changeNo":%d,"changeAction":"REGISTER","versionId":"V%d","previousVersionId":null,
             "reservationId":null,"effectiveAt":"2026-12-19T11:00:00+09:00","chargeUnitMinutes":5,"unitFee":200,
             "graceMinutes":5,"feeCap":null,"theftHours":4,"lossHours":24,"refundDays":7,"refundType":"NONE",
             "products":[{"productCode":"PASS_1DAY","productName":"1일권","productType":"DAY","price":1000,
                          "rideMinutes":60,"validityDays":1,"saleStatus":"SELLING"}]}""";
    private static final String CANCELED = """
            {"tenantId":"001","changeNo":%d,"changeAction":"CANCEL","versionId":"V%d","reservationId":"R1",
             "effectiveAt":"2027-01-20T00:00:00+09:00","cancelledAt":"2026-12-20T09:00:00+09:00",
             "replacedByVersionId":null,"endedAt":null}""";
    private static final String TENANT_CHANGED = """
            {"tenantId":"001","changeType":"REPLACE","changeNo":5,"appliedNo":3,"previousAppliedNo":null,
             "operationStatus":"ACTIVE","flags":{"isSelectable":true,"isPurchaseAllowed":true,"isRentalAllowed":true},
             "appliedAt":"2026-12-19T11:00:04+09:00","terminationType":null,"endedAt":null,
             "reservation":{"reservationNo":5,"targetStatus":"PAUSED","effectiveAt":"2026-12-20T15:00:00+09:00",
                            "flags":{"isSelectable":false,"isPurchaseAllowed":false,"isRentalAllowed":false}},
             "closedReservationNo":4}""";
    private static final String TENANT_INFO = """
            {"tenantId":"001","tenantName":"가람특례시","infoChangeNo":2,"changedFields":["NAME"]}""";

    @Autowired
    LocalPolicyChangedHandler policyHandler;

    @Autowired
    TenantStatusChangedHandler statusHandler;

    @Autowired
    TenantInfoChangedHandler infoHandler;

    @Autowired
    ReconcilePolicyCopies reconcilePolicyCopies;

    @Autowired
    PolicyPort policyPort;

    @Autowired
    MovableClock clock;

    @Autowired
    BillingFixture fixture;

    @Test
    @DisplayName("EV-POL-01·03 정책 버전과 상품을 저장하고, 같은 토픽의 예약 취소로 지운다")
    void copiesPolicy() {
        policyHandler.handle(delivered(1));
        policyHandler.handle(delivered(2));
        assertThat(fixture.row("SELECT * FROM pass_product WHERE policy_version = 'V2'"))
                .containsEntry("tenant_id", "001")
                .containsEntry("product_id", "PASS_1DAY")
                .containsEntry("product_name", "1일권")
                .containsEntry("price", 1000)
                .containsEntry("ride_minutes", 60)
                .containsEntry("valid_days", 1)
                .containsEntry("is_on_sale", true);

        EventEnvelope canceled = EventEnvelopes.of("EV-POL-03", "001", CANCELED.formatted(3, 2));
        policyHandler.handle(canceled);
        policyHandler.handle(canceled);

        assertThat(fixture.texts(VERSIONS)).containsExactly("V1");
        verify(policyPort, never()).findSnapshot(any());
    }

    @Test
    @DisplayName("F-BIL-14 1·4단계 앞의 변경이 빠졌으면 전체를 받은 뒤 받은 이벤트를 이어서 반영한다")
    void restoresWhenSkipped() {
        policyHandler.handle(delivered(1));
        when(policyPort.findSnapshot("001")).thenReturn(Optional.of(snapshot(2)));

        policyHandler.handle(delivered(3));

        assertThat(fixture.texts(VERSIONS)).containsExactly("V2", "V3");
        assertThat(fixture.row("SELECT * FROM policy_sync")).containsEntry("last_change_seq", 3L);
    }

    @Test
    @DisplayName("F-BIL-14 1·4단계 순서가 맞아도 시행 중인 버전이 없으면 전체를 받아 채운다")
    void restoresWithoutCurrentVersion() {
        when(policyPort.findSnapshot("001")).thenReturn(Optional.of(snapshot(1)));

        policyHandler.handle(EventEnvelopes.of(
                "EV-POL-01", "001", DELIVERED.formatted(1, 9).replace("2026-12-19T11", "2027-01-20T11")));

        assertThat(fixture.texts(VERSIONS)).containsExactly("V1");
        assertThat(fixture.row("SELECT * FROM policy_sync")).containsEntry("last_change_seq", 1L);
        verify(policyPort, times(1)).findSnapshot("001");
    }

    @Test
    @DisplayName("F-BIL-14 4단계 받은 전체가 이 이벤트보다 두 순서 이상 오래됐으면 이벤트를 끝내지 않고 다시 받는다")
    void retriesWhenSourceIsOlder() {
        when(policyPort.findSnapshot("001")).thenReturn(Optional.of(snapshot(2)));

        assertThatIllegalStateException().isThrownBy(() -> policyHandler.handle(delivered(5)));
    }

    @Test
    @DisplayName("F-BIL-14 E2 policy가 응답하지 않으면 사본을 두고 이벤트를 끝내며 다시 물을 때를 적는다")
    void finishesWhenNoResponse() {
        policyHandler.handle(delivered(1));
        when(policyPort.findSnapshot("001")).thenThrow(RemoteCallException.noResponse("policy", new IOException()));

        policyHandler.handle(delivered(3));

        assertThat(fixture.texts(VERSIONS)).containsExactly("V1");
        assertThat(fixture.row("SELECT * FROM policy_sync").get("retry_at")).isNotNull();
        verify(policyPort, times(1)).findSnapshot("001");
    }

    @Test
    @DisplayName("F-BIL-14 E2 복구를 기다리는 지자체의 이벤트가 이어져도 다시 묻거나 시각을 미루지 않고, 그 시각의 대조로 모두 채운다")
    void waitsForRetryTimeOnFollowingEvents() {
        policyHandler.handle(delivered(1));
        when(policyPort.findSnapshot("001"))
                .thenThrow(RemoteCallException.noResponse("policy", new IOException()))
                .thenReturn(Optional.of(snapshot(5)));
        policyHandler.handle(delivered(3));

        clock.moveTo(BillingTestConfig.START.plusMinutes(10).toZonedDateTime());
        policyHandler.handle(delivered(4));
        clock.moveTo(BillingTestConfig.START.plusMinutes(20).toZonedDateTime());
        policyHandler.handle(delivered(5));

        verify(policyPort, times(1)).findSnapshot("001");
        assertThat(fixture.texts(VERSIONS)).containsExactly("V1");
        assertThat(fixture.texts(RETRY_AT)).containsExactly("2026-12-24 10:00");

        clock.moveTo(BillingTestConfig.START.plusHours(1).toZonedDateTime());
        when(policyPort.listLastChangeNos()).thenReturn(Map.of("001", 5L));
        reconcilePolicyCopies.execute();
        assertThat(fixture.texts(VERSIONS)).containsExactly("V5");
        assertThat(fixture.row("SELECT * FROM policy_sync"))
                .containsEntry("last_change_seq", 5L)
                .containsEntry("retry_at", null);
    }

    @Test
    @DisplayName("F-BIL-14 E2 먼저 물은 대조의 답이 늦게 와도 그사이 실패한 이벤트 복구가 적은 시각을 지우지 않고, 그 시각의 대조로 모두 채운다")
    void keepsRetryTimeWhenEarlierRestoreAnswersLate() {
        policyHandler.handle(delivered(1));
        when(policyPort.listLastChangeNos()).thenReturn(Map.of("001", 2L)).thenReturn(Map.of("001", 4L));
        when(policyPort.findSnapshot("001"))
                .thenAnswer(call -> {
                    // 대조가 답을 기다리는 사이에 다른 pod가 이벤트를 받는다
                    policyHandler.handle(delivered(3));
                    policyHandler.handle(delivered(4));
                    return Optional.of(snapshot(2));
                })
                .thenThrow(RemoteCallException.noResponse("policy", new IOException()))
                .thenReturn(Optional.of(snapshot(4)));

        reconcilePolicyCopies.execute();
        assertThat(fixture.texts(VERSIONS)).containsExactly("V2");
        assertThat(fixture.texts(RETRY_AT)).containsExactly("2026-12-24 10:00");

        clock.moveTo(BillingTestConfig.START.plusHours(1).toZonedDateTime());
        reconcilePolicyCopies.execute();
        assertThat(fixture.texts(VERSIONS)).containsExactly("V4");
        assertThat(fixture.row("SELECT * FROM policy_sync"))
                .containsEntry("last_change_seq", 4L)
                .containsEntry("retry_at", null);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "'\"changeNo\":1'|'\"changeNo\":0'",
                "'\"versionId\":\"V1\"'|'\"versionId\":null'",
                "'\"tenantId\":\"001\"'|'\"tenantId\":\"002\"'",
                "'\"refundType\":\"NONE\"'|'\"refundType\":null'",
                "'\"refundType\":\"NONE\"'|'\"refundType\":\"HALF\"'",
                "'\"price\":1000'|'\"price\":-1'",
                "'\"price\":1000'|'\"price\":10.5'",
                "'\"rideMinutes\":60'|'\"rideMinutes\":0'",
                "'\"saleStatus\":\"SELLING\"'|'\"saleStatus\":\"ON\"'",
                "'\"effectiveAt\":\"2026-12-19T11:00:00+09:00\"'|'\"effectiveAt\":null'"
            })
    @DisplayName("EV-POL-01 계약과 다른 값은 다시 하지 않고 실패로 넘긴다")
    void refusesBrokenPolicy(String valid, String broken) {
        String payload = DELIVERED.formatted(1, 1);
        assertThat(payload).contains(valid);

        assertThatExceptionOfType(UnreadableEventException.class)
                .isThrownBy(() ->
                        policyHandler.handle(EventEnvelopes.of("EV-POL-01", "001", payload.replace(valid, broken))));
        assertThat(fixture.count("policy_copy")).isZero();
    }

    @Test
    @DisplayName("EV-TNT-02 tenant 명세서의 예시로 현재 상태와 예정의 이용권 구매 판정값을 저장한다")
    void copiesTenantStatus() {
        EventEnvelope event = EventEnvelopes.of("EV-TNT-02", "001", TENANT_CHANGED);

        statusHandler.handle(event);
        statusHandler.handle(event);

        assertThat(fixture.row("SELECT * FROM tenant_snapshot"))
                .containsEntry("tenant_id", "001")
                .containsEntry("current_status", "ACTIVE")
                .containsEntry("is_purchase_allowed", true)
                .containsEntry("applied_no", 3L)
                .containsEntry("latest_change_no", 5L)
                .containsEntry("reservation_no", 5L)
                .containsEntry("scheduled_status", "PAUSED")
                .containsEntry("is_scheduled_purchase_allowed", false);
        assertThat(fixture.count("closure_notice_job")).isZero();
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "'\"changeType\":\"REPLACE\"'|'\"changeType\":\"OTHER\"'",
                "'\"operationStatus\":\"ACTIVE\"'|'\"operationStatus\":\"OPEN\"'",
                "'\"isPurchaseAllowed\":true'|'\"isPurchaseAllowed\":null'",
                "'\"changeNo\":5'|'\"changeNo\":2'",
                "'\"changeNo\":5'|'\"changeNo\":6'",
                "'\"reservation\":{'|'\"reservation\":null,\"ignored\":{'",
                "'\"changeType\":\"REPLACE\"'|'\"changeType\":\"CANCEL\"'",
                "'\"changeType\":\"REPLACE\"'|'\"changeType\":\"APPLY\"'",
                "'\"targetStatus\":\"PAUSED\"'|'\"targetStatus\":\"ACTIVE\"'",
                "'\"tenantId\":\"001\"'|'\"tenantId\":\"002\"'"
            })
    @DisplayName("EV-TNT-02 계약과 다른 값은 다시 하지 않고 실패로 넘긴다")
    void refusesBrokenTenantStatus(String valid, String broken) {
        assertThat(TENANT_CHANGED).contains(valid);

        assertThatExceptionOfType(UnreadableEventException.class)
                .isThrownBy(() -> statusHandler.handle(
                        EventEnvelopes.of("EV-TNT-02", "001", TENANT_CHANGED.replace(valid, broken))));
        assertThat(fixture.count("tenant_snapshot")).isZero();
    }

    @Test
    @DisplayName("EV-TNT-03 지자체의 이름과 정보 변경 번호를 저장하고, 이름이 비었으면 실패로 넘긴다")
    void copiesTenantName() {
        infoHandler.handle(EventEnvelopes.of("EV-TNT-03", "001", TENANT_INFO));

        assertThat(fixture.row("SELECT * FROM tenant_snapshot"))
                .containsEntry("tenant_name", "가람특례시")
                .containsEntry("info_change_no", 2L)
                .containsEntry("current_status", null);
        assertThatExceptionOfType(UnreadableEventException.class)
                .isThrownBy(() -> infoHandler.handle(EventEnvelopes.of(
                        "EV-TNT-03", "001", TENANT_INFO.replace("가람특례시", " ").replace(":2", ":3"))));
    }

    private static EventEnvelope delivered(int changeNo) {
        return EventEnvelopes.of("EV-POL-01", "001", DELIVERED.formatted(changeNo, changeNo));
    }

    private static PolicySnapshot snapshot(long changeNo) {
        return new PolicySnapshot(
                changeNo,
                PolicyVersion.of("V" + changeNo, changeNo, BillingTestConfig.START.minusDays(1), 7, "NONE", List.of()),
                List.of());
    }
}
