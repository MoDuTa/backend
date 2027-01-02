package com.moduta.rental.central.api.internal;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.rental.central.api.internal.mapper.InternalHandoverApiMapperImpl;
import com.moduta.rental.central.application.history.GetHandoverVerification;
import com.moduta.rental.central.application.history.PreserveRides;
import com.moduta.rental.central.application.history.RecordHandoverVerification;
import com.moduta.rental.central.application.history.SwitchHandover;
import com.moduta.rental.central.application.history.dto.GetHandoverVerificationResult;
import com.moduta.rental.central.config.RentalConfig;
import com.moduta.rental.central.domain.handover.HandoverQueryResults;
import com.moduta.rental.central.domain.handover.HandoverQueryResults.RoleResult;
import com.moduta.rental.central.domain.handover.HandoverVerification;
import com.moduta.rental.central.domain.history.RemainingRides;
import java.time.OffsetDateTime;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(InternalHandoverController.class)
@ActiveProfiles("test")
@Import({RentalConfig.class, InternalHandoverApiMapperImpl.class})
class InternalHandoverControllerTest {

    private static final String PATH = "/internal/rental-history/handovers/{prevTenantId}";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    GetHandoverVerification getHandoverVerification;

    @MockitoBean
    PreserveRides preserveRides;

    @MockitoBean
    RecordHandoverVerification recordHandoverVerification;

    @MockitoBean
    SwitchHandover switchHandover;

    @Test
    @DisplayName("API-RNT-55 전환한 지자체의 인수 검증 결과를 명세의 예시대로 답한다")
    void answersSwitched() throws Exception {
        RoleResult checked = new RoleResult(1, true);
        when(getHandoverVerification.execute(new TenantId("001")))
                .thenReturn(new GetHandoverVerificationResult(
                        "001",
                        new HandoverVerification(
                                42,
                                1,
                                OffsetDateTime.parse("2026-12-18T20:00:00Z"),
                                true,
                                OffsetDateTime.parse("2026-12-18T20:10:00Z"),
                                1,
                                1,
                                0,
                                0,
                                new HandoverQueryResults(checked, checked, checked),
                                null,
                                OffsetDateTime.parse("2026-12-18T21:00:00Z")),
                        new RemainingRides(true, true)));

        mvc.perform(get(PATH, "001").with(TrustedRequests.fromService(ServiceModule.TENANT)))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"prevTenantId":"001","isSwitched":true,"endAppliedNo":42,"verifyRound":1,"isPassed":true,
                        "verifiedAt":"2026-12-19T05:10:00+09:00","sourceCount":1,"receivedCount":1,"missingCount":0,
                        "mismatchCount":0,"switchedAt":"2026-12-19T06:00:00+09:00","invalidatedAt":null,
                        "queryResults":{"citizen":{"checkedCount":1,"isSuccess":true},
                        "tenantAdmin":{"checkedCount":1,"isSuccess":true},
                        "centralAdmin":{"checkedCount":1,"isSuccess":true}},
                        "hasLinkedRides":true,"hasViewableRides":true}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-RNT-55 무효로 한 차수는 isSwitched가 거짓이고 isPassed는 참이다. 두 값은 거짓이면 null이 아니라 false다")
    void answersInvalidated() throws Exception {
        RoleResult checked = new RoleResult(1, true);
        when(getHandoverVerification.execute(new TenantId("001")))
                .thenReturn(new GetHandoverVerificationResult(
                        "001",
                        new HandoverVerification(
                                42,
                                1,
                                OffsetDateTime.parse("2026-12-18T20:00:00Z"),
                                true,
                                OffsetDateTime.parse("2026-12-18T20:10:00Z"),
                                1,
                                1,
                                0,
                                0,
                                new HandoverQueryResults(checked, checked, checked),
                                OffsetDateTime.parse("2026-12-18T22:00:00Z"),
                                null),
                        new RemainingRides(false, false)));

        mvc.perform(get(PATH, "001").with(TrustedRequests.fromService(ServiceModule.TENANT)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isSwitched").value(false))
                .andExpect(jsonPath("$.data.isPassed").value(true))
                .andExpect(jsonPath("$.data.switchedAt").isEmpty())
                .andExpect(jsonPath("$.data.invalidatedAt").value("2026-12-19T07:00:00+09:00"))
                .andExpect(jsonPath("$.data.hasLinkedRides").value(false))
                .andExpect(jsonPath("$.data.hasViewableRides").value(false));
    }

    @Test
    @DisplayName("API-RNT-55 검증 기록이 없어도 200이고 지자체 번호와 isSwitched를 뺀 항목은 모두 null이다")
    void answersWithoutVerification() throws Exception {
        when(getHandoverVerification.execute(new TenantId("002")))
                .thenReturn(new GetHandoverVerificationResult("002", null, null));

        mvc.perform(get(PATH, "002").with(TrustedRequests.fromService(ServiceModule.TENANT)))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"prevTenantId":"002","isSwitched":false,"endAppliedNo":null,"verifyRound":null,
                        "isPassed":null,"verifiedAt":null,"sourceCount":null,"receivedCount":null,"missingCount":null,
                        "mismatchCount":null,"switchedAt":null,"invalidatedAt":null,"queryResults":null,
                        "hasLinkedRides":null,"hasViewableRides":null}}
                        """, JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "0011", "00a", "٠٠١"})
    @DisplayName("API-RNT-55 지자체 번호가 숫자 3자리가 아니면 400이고 기능을 부르지 않는다")
    void rejectsInvalidTenant(String prevTenantId) throws Exception {
        mvc.perform(get(PATH, prevTenantId).with(TrustedRequests.fromService(ServiceModule.TENANT)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RNT_INVALID_REQUEST"));
        verifyNoInteractions(getHandoverVerification);
    }

    @ParameterizedTest
    @MethodSource("otherCallers")
    @DisplayName("API 명세서 1.2 tenant가 아닌 호출자는 403이다. 세 쓰기 API를 부르는 지역 rental도 같다")
    void rejectsOtherCallers(TrustedRequests caller) throws Exception {
        mvc.perform(get(PATH, "001").with(caller))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RNT_ACCESS_DENIED"));
        verifyNoInteractions(getHandoverVerification);
    }

    static Stream<TrustedRequests> otherCallers() {
        return Stream.of(
                TrustedRequests.fromService(ServiceModule.BILLING),
                TrustedRequests.fromService(ServiceModule.RENTAL_REGIONAL, new TenantId("001")),
                TrustedRequests.fromGateway());
    }

    @Test
    @DisplayName("API 명세서 1.2 내부 토큰이 없으면 401이다")
    void rejectsWithoutToken() throws Exception {
        mvc.perform(get(PATH, "001"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("RNT_INTERNAL_AUTH_REQUIRED"));
        verifyNoInteractions(getHandoverVerification);
    }
}
