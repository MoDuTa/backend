package com.moduta.billing.api.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.billing.api.internal.mapper.InternalPassApiMapperImpl;
import com.moduta.billing.application.pass.CheckRentalEligibility;
import com.moduta.billing.application.pass.GetPassUsage;
import com.moduta.billing.application.pass.MarkPassUsage;
import com.moduta.billing.application.pass.dto.MarkPassUsageCommand;
import com.moduta.billing.application.pass.dto.PassUsageResult;
import com.moduta.billing.application.pass.dto.RentalEligibilityResult;
import com.moduta.billing.config.BillingConfig;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.web.testing.TrustedRequests;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(InternalPassController.class)
@Import({BillingConfig.class, InternalPassApiMapperImpl.class})
class InternalPassControllerTest {

    private static final String ELIGIBILITY = "/internal/billing/rental-eligibility";
    private static final String USAGES = "/internal/billing/pass-usages";
    private static final String TOO_LONG = "1".repeat(41);
    private static final String MARK = """
            {"rentRequestId":"RQ1","userId":"U1","tenantId":"001","passId":"P1"}""";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    CheckRentalEligibility checkRentalEligibility;

    @MockitoBean
    MarkPassUsage markPassUsage;

    @MockitoBean
    GetPassUsage getPassUsage;

    @Test
    @DisplayName("API-BIL-20 쓸 이용권을 명세의 필드로 답한다")
    void answersEligible() throws Exception {
        when(checkRentalEligibility.execute("U1", "001"))
                .thenReturn(RentalEligibilityResult.builder()
                        .isEligible(true)
                        .passId("P1")
                        .rideMinutes(60)
                        .displayStatus("VALID")
                        .expiresAt(OffsetDateTime.parse("2026-12-24T01:00:00Z"))
                        .build());

        mvc.perform(fromRental(get(ELIGIBILITY).param("userId", "U1").param("tenantId", "001")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"isEligible":true,"rejectReason":null,"unpaidTotal":null,"passId":"P1","rideMinutes":60,
                                 "displayStatus":"VALID","expiresAt":"2026-12-24T10:00:00+09:00"}}""", JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("F-BIL-10 E1 자격이 없으면 200에 사유와 10진 문자열 합계를 담는다")
    void answersReason() throws Exception {
        when(checkRentalEligibility.execute("U1", "001"))
                .thenReturn(RentalEligibilityResult.builder()
                        .isEligible(false)
                        .rejectReason("ARREARS")
                        .unpaidTotal(4_000_001_500L)
                        .build());

        mvc.perform(fromRental(get(ELIGIBILITY).param("userId", "U1").param("tenantId", "001")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"isEligible":false,"rejectReason":"ARREARS","unpaidTotal":"4000001500","passId":null,
                                 "rideMinutes":null,"displayStatus":null,"expiresAt":null}}""", JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-BIL-20 회원 번호가 없거나 길면 400, 부른 지역과 다른 지자체면 403")
    void rejectsInvalidEligibility() throws Exception {
        rejected(get(ELIGIBILITY).param("tenantId", "001"), 400, "BIL_INVALID_INPUT");
        rejected(get(ELIGIBILITY).param("userId", " ").param("tenantId", "001"), 400, "BIL_INVALID_INPUT");
        rejected(get(ELIGIBILITY).param("userId", TOO_LONG).param("tenantId", "001"), 400, "BIL_INVALID_INPUT");
        rejected(get(ELIGIBILITY).param("userId", "U1"), 400, "BIL_INVALID_INPUT");
        rejected(get(ELIGIBILITY).param("userId", "U1").param("tenantId", "002"), 403, "BIL_FORBIDDEN");
        verifyNoInteractions(checkRentalEligibility);
    }

    @Test
    @DisplayName("API-BIL-21 본문을 그대로 넘기고 사용 표시 결과를 명세의 필드로 답한다")
    void marks() throws Exception {
        when(markPassUsage.execute(any()))
                .thenReturn(PassUsageResult.builder()
                        .rentRequestId("RQ1")
                        .status("MARKED")
                        .passId("P1")
                        .rideMinutes(60)
                        .markedAt(OffsetDateTime.parse("2026-12-19T01:20:00Z"))
                        .build());

        mvc.perform(fromRental(mark("RQ1", MARK)))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"rentRequestId":"RQ1","status":"MARKED","passId":"P1","rideMinutes":60,"expiresAt":null,
                                 "markedAt":"2026-12-19T10:20:00+09:00"}}""", JsonCompareMode.STRICT));

        ArgumentCaptor<MarkPassUsageCommand> command = ArgumentCaptor.forClass(MarkPassUsageCommand.class);
        verify(markPassUsage).execute(command.capture());
        assertThat(command.getValue().getRentRequestId()).isEqualTo("RQ1");
        assertThat(command.getValue().getUserId()).isEqualTo("U1");
        assertThat(command.getValue().getTenantId()).isEqualTo("001");
        assertThat(command.getValue().getPassId()).isEqualTo("P1");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"rentRequestId\":\"RQ1\",\"tenantId\":\"001\",\"passId\":\"P1\"}",
                "{\"rentRequestId\":\"RQ1\",\"userId\":\"U1\",\"passId\":\"P1\"}",
                "{\"rentRequestId\":\"RQ1\",\"userId\":\"U1\",\"tenantId\":\"001\"}",
                "{\"rentRequestId\":\"RQ1\",\"userId\":\" \",\"tenantId\":\"001\",\"passId\":\"P1\"}"
            })
    @DisplayName("API-BIL-21 필수값이 없거나 틀리면 400")
    void rejectsInvalidMark(String body) throws Exception {
        rejected(mark("RQ1", body), 400, "BIL_INVALID_INPUT");
        verifyNoInteractions(markPassUsage);
    }

    @Test
    @DisplayName("API-BIL-21 멱등 키가 없거나 대여 요청 번호와 다르거나 번호가 40자를 넘으면 400")
    void rejectsWrongKey() throws Exception {
        rejected(post(USAGES).contentType(MediaType.APPLICATION_JSON).content(MARK), 400, "BIL_INVALID_INPUT");
        rejected(mark("RQ2", MARK), 400, "BIL_INVALID_INPUT");
        rejected(mark(TOO_LONG, MARK.replace("RQ1", TOO_LONG)), 400, "BIL_INVALID_INPUT");
        verifyNoInteractions(markPassUsage);
    }

    @Test
    @DisplayName("API-BIL-21 부른 지역과 다른 지자체면 403")
    void rejectsOtherTenant() throws Exception {
        rejected(mark("RQ1", MARK.replace("001", "002")), 403, "BIL_FORBIDDEN");
        verifyNoInteractions(markPassUsage);
    }

    @ParameterizedTest
    @EnumSource(
            value = BillingErrorCode.class,
            names = {
                "BIL_USAGE_RELEASED",
                "BIL_ARREARS_RESTRICTED",
                "BIL_WITHDRAWAL_IN_PROGRESS",
                "BIL_PASS_NOT_USABLE",
                "BIL_PASS_EXPIRED",
                "BIL_PASS_REFUNDING",
                "BIL_KEY_CONFLICT"
            })
    @DisplayName("F-BIL-11 E1 거절 사유마다 409와 명세의 코드로 답한다")
    void answersRejection(BillingErrorCode code) throws Exception {
        when(markPassUsage.execute(any())).thenThrow(new BusinessException(code));

        rejected(mark("RQ1", MARK), 409, code.name());
    }

    @Test
    @DisplayName("API-BIL-22 부른 지역의 사용 기록을 명세의 필드로 답한다")
    void getsUsage() throws Exception {
        when(getPassUsage.execute("RQ1", "001"))
                .thenReturn(PassUsageResult.builder()
                        .rentRequestId("RQ1")
                        .status("USED")
                        .passId("P1")
                        .rentalId("001-R1")
                        .rideMinutes(60)
                        .expiresAt(OffsetDateTime.parse("2026-12-24T01:00:00Z"))
                        .markedAt(OffsetDateTime.parse("2026-12-19T01:20:00Z"))
                        .build());

        mvc.perform(fromRental(get(USAGES + "/RQ1")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"rentRequestId":"RQ1","status":"USED","passId":"P1","rentalId":"001-R1","rideMinutes":60,
                                 "expiresAt":"2026-12-24T10:00:00+09:00"}}""", JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-BIL-22 번호가 40자를 넘으면 400, 기록이 없으면 404")
    void rejectsUnknownUsage() throws Exception {
        rejected(get(USAGES + "/" + TOO_LONG), 400, "BIL_INVALID_INPUT");
        verifyNoInteractions(getPassUsage);

        when(getPassUsage.execute("RQ1", "001")).thenThrow(new BusinessException(BillingErrorCode.BIL_USAGE_NOT_FOUND));
        rejected(get(USAGES + "/RQ1"), 404, "BIL_USAGE_NOT_FOUND");
    }

    @ParameterizedTest
    @EnumSource(
            value = ServiceModule.class,
            names = {"GATEWAY", "RENTAL_CENTRAL", "PAYMENT"})
    @DisplayName("API-BIL-20~22 지역 rental이 아닌 호출자는 403")
    void rejectsOtherCallers(ServiceModule caller) throws Exception {
        for (MockHttpServletRequestBuilder request : new MockHttpServletRequestBuilder[] {
            get(ELIGIBILITY).param("userId", "U1").param("tenantId", "001"), mark("RQ1", MARK), get(USAGES + "/RQ1")
        }) {
            mvc.perform(request.with(TrustedRequests.fromService(caller).tenant(TestNumbers.SEOUL)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("BIL_INTERNAL_FORBIDDEN"));
        }
        verifyNoInteractions(checkRentalEligibility, markPassUsage, getPassUsage);
    }

    private static MockHttpServletRequestBuilder mark(String key, String body) {
        return post(USAGES)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", key)
                .content(body);
    }

    private static MockHttpServletRequestBuilder fromRental(MockHttpServletRequestBuilder request) {
        return request.with(TrustedRequests.fromService(ServiceModule.RENTAL_REGIONAL, TestNumbers.SEOUL));
    }

    private void rejected(MockHttpServletRequestBuilder request, int status, String code) throws Exception {
        mvc.perform(fromRental(request))
                .andExpect(status().is(status))
                .andExpect(jsonPath("$.code").value(code));
    }
}
