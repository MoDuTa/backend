package com.moduta.report.infra.client.rental;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.report.application.port.RentalPort;
import com.moduta.report.application.port.RentalPort.RentalIntakeOutcome;
import com.moduta.report.domain.report.ReportSubType;
import com.moduta.report.domain.report.UnlockTarget;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class RentalClientAdapterTest {

    private static final Instant NOW = Instant.parse("2026-12-24T01:00:00Z");

    private final RentalClient client = mock(RentalClient.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private final RentalClientAdapter adapter = new RentalClientAdapter(client, json);

    @Test
    @DisplayName("API-RNT-28 TEMP_LOCK은 targetType=RENTAL로 변환하고 Idempotency-Key에 reportId를 보낸다")
    void mapsUnlockFailureTempLockAndParsesTheftHold() {
        when(client.reportUnlockFailure(eq("rpt-1"), any())).thenReturn(json.readTree("""
                        {"data":{"reportId":"rpt-1","result":"THEFT_HOLD","rejectCode":null,"bikeNo":"001-000123","isFinal":true,"isTheftHold":true}}
                        """));

        RentalIntakeOutcome outcome = adapter.reportUnlockFailure(
                "rpt-1",
                "user-1",
                NOW,
                UnlockTarget.TEMP_LOCK,
                null,
                "001-rental-1",
                "잠금이 풀리지 않습니다.",
                new BigDecimal("37.5665000"),
                new BigDecimal("126.9780000"));

        ArgumentCaptor<JsonNode> captor = ArgumentCaptor.forClass(JsonNode.class);
        verify(client).reportUnlockFailure(eq("rpt-1"), captor.capture());
        assertThat(captor.getValue().path("targetType").asString()).isEqualTo("RENTAL");
        assertThat(captor.getValue().path("rentalId").asString()).isEqualTo("001-rental-1");
        assertThat(captor.getValue().has("unlockPath")).isFalse();

        assertThat(outcome.kind()).isEqualTo(RentalPort.Kind.CONFIRMED);
        assertThat(outcome.result()).isEqualTo("THEFT_HOLD");
        assertThat(outcome.bikeNo()).isEqualTo("001-000123");
        assertThat(outcome.theftHold()).isTrue();
        assertThat(outcome.ridingAtReport()).isTrue();
    }

    @Test
    @DisplayName("API-RNT-31 도난 신고 응답에서 bike.bikeNo를 읽고 ridingAtReport=true로 반환한다")
    void parsesTheftReportNestedBikeNo() {
        when(client.reportTheft(eq("rpt-2"), any())).thenReturn(json.readTree("""
                        {"data":{"reportId":"rpt-2","result":"ENDED","rejectCode":null,"isFinal":true,"bike":{"bikeNo":"001-000456"}}}
                        """));

        RentalIntakeOutcome outcome = adapter.reportTheft("rpt-2", "001-rental-2", "user-1", NOW);

        assertThat(outcome.kind()).isEqualTo(RentalPort.Kind.CONFIRMED);
        assertThat(outcome.result()).isEqualTo("ENDED");
        assertThat(outcome.bikeNo()).isEqualTo("001-000456");
        assertThat(outcome.ridingAtReport()).isTrue();
    }

    @Test
    @DisplayName("API-RNT-32 고장 신고 200 REJECTED(BIKE_NOT_REGISTERED)와 503 무응답을 구분한다")
    void distinguishesBusinessRejectionFromUnavailable() {
        when(client.reportBreakdown(eq("001-999999"), eq("rpt-3"), any())).thenReturn(json.readTree("""
                        {"data":{"reportId":"rpt-3","result":"REJECTED","rejectCode":"BIKE_NOT_REGISTERED","isFinal":true}}
                        """));

        RentalIntakeOutcome rejected = adapter.reportBreakdown("001-999999", "rpt-3", ReportSubType.OTHER, NOW);
        assertThat(rejected.kind()).isEqualTo(RentalPort.Kind.REJECTED);
        assertThat(rejected.rejectCode()).isEqualTo("BIKE_NOT_REGISTERED");

        when(client.reportBreakdown(eq("001-000123"), eq("rpt-4"), any()))
                .thenThrow(RemoteCallException.noResponse("rental", new RuntimeException("timeout")));

        RentalIntakeOutcome unavailable = adapter.reportBreakdown("001-000123", "rpt-4", ReportSubType.BRAKE, NOW);
        assertThat(unavailable.kind()).isEqualTo(RentalPort.Kind.UNAVAILABLE);
    }

    @Test
    @DisplayName(
            "Report API 3.4 지정된 4개 오류 코드만 REJECTED이고, 404 RNT_NOT_FOUND·403 RNT_ACCESS_DENIED·401·408·429·빈 본문은 UNAVAILABLE다")
    void distinguishesExplicitFourCodesFromInfraAndRoutingErrors() {
        for (int status : new int[] {401, 408, 429, 503}) {
            when(client.reportBreakdown(eq("001-000123"), eq("rpt-" + status), any()))
                    .thenThrow(RemoteCallException.error("rental", status, "ERR_" + status));
            assertThat(adapter.reportBreakdown("001-000123", "rpt-" + status, ReportSubType.BRAKE, NOW)
                            .kind())
                    .isEqualTo(RentalPort.Kind.UNAVAILABLE);
        }

        // 경로 없음(404 RNT_NOT_FOUND), 호출 서비스 거부(403 RNT_ACCESS_DENIED), 코드 누락은 PENDING 유지(UNAVAILABLE)
        when(client.reportBreakdown(eq("001-000123"), eq("rpt-not-found"), any()))
                .thenThrow(RemoteCallException.error("rental", 404, "RNT_NOT_FOUND"));
        assertThat(adapter.reportBreakdown("001-000123", "rpt-not-found", ReportSubType.BRAKE, NOW)
                        .kind())
                .isEqualTo(RentalPort.Kind.UNAVAILABLE);

        when(client.reportBreakdown(eq("001-000123"), eq("rpt-access-denied"), any()))
                .thenThrow(RemoteCallException.error("rental", 403, "RNT_ACCESS_DENIED"));
        assertThat(adapter.reportBreakdown("001-000123", "rpt-access-denied", ReportSubType.BRAKE, NOW)
                        .kind())
                .isEqualTo(RentalPort.Kind.UNAVAILABLE);

        when(client.reportBreakdown(eq("001-000123"), eq("rpt-null-code"), any()))
                .thenThrow(RemoteCallException.error("rental", 400, null));
        assertThat(adapter.reportBreakdown("001-000123", "rpt-null-code", ReportSubType.BRAKE, NOW)
                        .kind())
                .isEqualTo(RentalPort.Kind.UNAVAILABLE);

        when(client.reportBreakdown(eq("001-000123"), eq("rpt-null"), any())).thenReturn(null);
        assertThat(adapter.reportBreakdown("001-000123", "rpt-null", ReportSubType.BRAKE, NOW)
                        .kind())
                .isEqualTo(RentalPort.Kind.UNAVAILABLE);

        // 명세 3.4에 적힌 네 코드만 확정 거절(REJECTED)
        Object[][] explicitCodes = {
            {400, "RNT_INVALID_REQUEST"},
            {403, "RNT_TENANT_MISMATCH"},
            {404, "RNT_REPORT_NOT_FOUND"},
            {409, "RNT_REQUEST_CONFLICT"}
        };
        for (Object[] entry : explicitCodes) {
            int status = (int) entry[0];
            String code = (String) entry[1];
            when(client.reportBreakdown(eq("001-000123"), eq("rpt-" + code), any()))
                    .thenThrow(RemoteCallException.error("rental", status, code));
            RentalIntakeOutcome explicit =
                    adapter.reportBreakdown("001-000123", "rpt-" + code, ReportSubType.BRAKE, NOW);
            assertThat(explicit.kind()).isEqualTo(RentalPort.Kind.REJECTED);
            assertThat(explicit.rejectCode()).isEqualTo(code);
        }
    }
}
