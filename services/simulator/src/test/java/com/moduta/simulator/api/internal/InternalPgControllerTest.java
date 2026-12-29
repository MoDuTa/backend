package com.moduta.simulator.api.internal;

import static org.hamcrest.Matchers.hasEntry;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.simulator.api.internal.mapper.InternalPgApiMapperImpl;
import com.moduta.simulator.application.pg.ApprovePayment;
import com.moduta.simulator.application.pg.CancelPayment;
import com.moduta.simulator.application.pg.GetMockCancel;
import com.moduta.simulator.application.pg.GetMockPayment;
import com.moduta.simulator.application.pg.dto.ApprovePaymentResult;
import com.moduta.simulator.application.pg.dto.CancelPaymentResult;
import com.moduta.simulator.application.pg.dto.GetMockCancelResult;
import com.moduta.simulator.application.pg.dto.GetMockPaymentResult;
import com.moduta.simulator.config.SimulatorConfig;
import com.moduta.simulator.domain.SimulatorErrorCode;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(InternalPgController.class)
@Import({SimulatorConfig.class, InternalPgApiMapperImpl.class})
class InternalPgControllerTest {

    private static final String PG = "/internal/simulator/pg";
    private static final String APPROVAL = """
            {"paymentId":"P1","amount":1000,"mockCard":"APPROVE"}""";
    private static final String CANCELLATION = """
            {"refundId":"R1","paymentId":"P1","cancelAmount":300}""";
    private static final OffsetDateTime UTC_TIME = OffsetDateTime.parse("2026-12-23T00:00:00Z");
    private static final String KOREAN_TIME = "2026-12-23T09:00:00+09:00";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ApprovePayment approvePayment;

    @MockitoBean
    CancelPayment cancelPayment;

    @MockitoBean
    GetMockPayment getMockPayment;

    @MockitoBean
    GetMockCancel getMockCancel;

    @Test
    @DisplayName("API-SIM-16 승인 결과를 응답 봉투와 한국 시각으로 답한다")
    void approves() throws Exception {
        when(approvePayment.execute(any()))
                .thenReturn(Optional.of(ApprovePaymentResult.builder()
                        .paymentId("P1")
                        .result("APPROVED")
                        .amount(1000)
                        .requestedAt(UTC_TIME)
                        .build()));

        answered(postJson("/approvals", APPROVAL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.paymentId").value("P1"))
                .andExpect(jsonPath("$.data.result").value("APPROVED"))
                .andExpect(jsonPath("$.data.amount").value(1000))
                .andExpect(jsonPath("$.data.requestedAt").value(KOREAN_TIME));
    }

    @Test
    @DisplayName("API-SIM-17 거절한 취소도 200이고 원 결제가 없으면 canceledTotal을 null로 답한다")
    void cancels() throws Exception {
        when(cancelPayment.execute(any()))
                .thenReturn(Optional.of(CancelPaymentResult.builder()
                        .refundId("R1")
                        .paymentId("P1")
                        .result("CANCEL_DECLINED")
                        .declineReason("NOT_APPROVED")
                        .cancelAmount(300)
                        .processedAt(UTC_TIME)
                        .build()));

        answered(postJson("/cancellations", CANCELLATION))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.refundId").value("R1"))
                .andExpect(jsonPath("$.data.paymentId").value("P1"))
                .andExpect(jsonPath("$.data.result").value("CANCEL_DECLINED"))
                .andExpect(jsonPath("$.data.declineReason").value("NOT_APPROVED"))
                .andExpect(jsonPath("$.data.cancelAmount").value(300))
                .andExpect(jsonPath("$.data").value(hasEntry(is("canceledTotal"), nullValue())))
                .andExpect(jsonPath("$.data.processedAt").value(KOREAN_TIME));
    }

    @Test
    @DisplayName("API-SIM-18 거래 없음은 200에 결과만 담고 나머지는 null로 답한다")
    void getsMissingPayment() throws Exception {
        when(getMockPayment.execute("P1"))
                .thenReturn(Optional.of(GetMockPaymentResult.builder()
                        .paymentId("P1")
                        .result("NOT_FOUND")
                        .build()));

        answered(get(PG + "/approvals/P1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("NOT_FOUND"))
                .andExpect(jsonPath("$.data").value(hasEntry(is("requestedAt"), nullValue())));
    }

    @Test
    @DisplayName("API-SIM-19 취소 확인 결과를 답한다")
    void getsCancel() throws Exception {
        when(getMockCancel.execute("R1"))
                .thenReturn(Optional.of(GetMockCancelResult.builder()
                        .refundId("R1")
                        .result("CANCELED")
                        .paymentId("P1")
                        .cancelAmount(300)
                        .processedAt(UTC_TIME)
                        .build()));

        answered(get(PG + "/cancellations/R1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("CANCELED"))
                .andExpect(jsonPath("$.data.cancelAmount").value(300))
                .andExpect(jsonPath("$.data.processedAt").value(KOREAN_TIME));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"amount\":1000,\"mockCard\":\"APPROVE\"}",
                "{\"paymentId\":\" \",\"amount\":1000,\"mockCard\":\"APPROVE\"}",
                "{\"paymentId\":\"12345678901234567890123456789012345678901\",\"amount\":1000,\"mockCard\":\"APPROVE\"}",
                "{\"paymentId\":\"P1\",\"mockCard\":\"APPROVE\"}",
                "{\"paymentId\":\"P1\",\"amount\":0,\"mockCard\":\"APPROVE\"}",
                "{\"paymentId\":\"P1\",\"amount\":-1,\"mockCard\":\"APPROVE\"}",
                "{\"paymentId\":\"P1\",\"amount\":1000.5,\"mockCard\":\"APPROVE\"}",
                "{\"paymentId\":\"P1\",\"amount\":2147483648,\"mockCard\":\"APPROVE\"}",
                "{\"paymentId\":\"P1\",\"amount\":1000}",
                "{\"paymentId\":\"P1\",\"amount\":\"1000\",\"mockCard\":\"APPROVE\"}",
                "{\"paymentId\":\"P1\",\"amount\":1000,\"mockCard\":\"UNKNOWN\"}",
                "{\"paymentId\":\"P1\",\"amount\":1000,\"mockCard\":0}",
                "{\"paymentId\":\"P1\",\"amount\":1000,\"mockCard\":\"0\"}"
            })
    @DisplayName("API-SIM-16 필수값이 없거나 틀리면 400")
    void rejectsInvalidApproval(String body) throws Exception {
        rejected(postJson("/approvals", body), 400, "SIM_INVALID_REQUEST");
        verifyNoInteractions(approvePayment);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"paymentId\":\"P1\",\"cancelAmount\":300}",
                "{\"refundId\":\"R1\",\"cancelAmount\":300}",
                "{\"refundId\":\"R1\",\"paymentId\":\"P1\"}",
                "{\"refundId\":\"R1\",\"paymentId\":\"P1\",\"cancelAmount\":0}",
                "{\"refundId\":\"R1\",\"paymentId\":\"P1\",\"cancelAmount\":\"300\"}",
                "{\"refundId\":\"12345678901234567890123456789012345678901\",\"paymentId\":\"P1\",\"cancelAmount\":300}",
                "{\"refundId\":\"R1\",\"paymentId\":\"12345678901234567890123456789012345678901\",\"cancelAmount\":300}"
            })
    @DisplayName("API-SIM-17 필수값이 없거나 틀리면 400")
    void rejectsInvalidCancellation(String body) throws Exception {
        rejected(postJson("/cancellations", body), 400, "SIM_INVALID_REQUEST");
        verifyNoInteractions(cancelPayment);
    }

    @ParameterizedTest
    @ValueSource(strings = {"123", "1.5", "true"})
    @DisplayName("API-SIM-16·17 결제·환불 번호에 숫자나 불리언이 오면 문자열로 바꿔 받지 않고 400")
    void rejectsNumberThatIsNotString(String value) throws Exception {
        rejected(postJson("/approvals", APPROVAL.replace("\"P1\"", value)), 400, "SIM_INVALID_REQUEST");
        rejected(postJson("/cancellations", CANCELLATION.replace("\"R1\"", value)), 400, "SIM_INVALID_REQUEST");
        rejected(postJson("/cancellations", CANCELLATION.replace("\"P1\"", value)), 400, "SIM_INVALID_REQUEST");
        verifyNoInteractions(approvePayment, cancelPayment);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/approvals/", "/cancellations/"})
    @DisplayName("API-SIM-18·19 번호가 40자를 넘으면 400")
    void rejectsLongNumber(String path) throws Exception {
        rejected(get(PG + path + "1".repeat(41)), 400, "SIM_INVALID_REQUEST");
        verifyNoInteractions(getMockPayment, getMockCancel);
    }

    @Test
    @DisplayName("API-SIM-16~19 40자인 번호는 받는다")
    void acceptsLongestNumber() throws Exception {
        String longest = "1".repeat(40);
        for (MockHttpServletRequestBuilder request : new MockHttpServletRequestBuilder[] {
            postJson("/approvals", APPROVAL.replace("P1", longest)),
            postJson("/cancellations", CANCELLATION.replace("P1", longest).replace("R1", longest)),
            get(PG + "/approvals/" + longest),
            get(PG + "/cancellations/" + longest)
        }) {
            // 기능이 빈 결과를 주므로 검증을 지나면 답하지 않는 상태가 된다
            mvc.perform(request.with(TrustedRequests.fromService(ServiceModule.PAYMENT)))
                    .andExpect(request().asyncStarted());
        }
    }

    @Test
    @DisplayName("API-SIM-16·17 처음 요청과 내용이 다르면 409")
    void rejectsMismatch() throws Exception {
        when(approvePayment.execute(any())).thenThrow(new BusinessException(SimulatorErrorCode.SIM_PAYMENT_MISMATCH));
        when(cancelPayment.execute(any())).thenThrow(new BusinessException(SimulatorErrorCode.SIM_CANCEL_MISMATCH));

        rejected(postJson("/approvals", APPROVAL), 409, "SIM_PAYMENT_MISMATCH");
        rejected(postJson("/cancellations", CANCELLATION), 409, "SIM_CANCEL_MISMATCH");
    }

    @ParameterizedTest
    @EnumSource(
            value = ServiceModule.class,
            names = {"BILLING", "GATEWAY"})
    @DisplayName("API-SIM-16~19 payment가 아닌 호출자는 401")
    void rejectsOtherCallers(ServiceModule caller) throws Exception {
        for (MockHttpServletRequestBuilder request : new MockHttpServletRequestBuilder[] {
            postJson("/approvals", APPROVAL),
            postJson("/cancellations", CANCELLATION),
            get(PG + "/approvals/P1"),
            get(PG + "/cancellations/R1")
        }) {
            mvc.perform(request.with(TrustedRequests.fromService(caller)))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("SIM_INTERNAL_AUTH_REQUIRED"));
        }
        verifyNoInteractions(approvePayment, cancelPayment, getMockPayment, getMockCancel);
    }

    @Test
    @DisplayName("API-SIM-16 내부 토큰이 없으면 401")
    void rejectsWithoutToken() throws Exception {
        mvc.perform(postJson("/approvals", APPROVAL))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SIM_INTERNAL_AUTH_REQUIRED"));
    }

    private static MockHttpServletRequestBuilder postJson(String path, String body) {
        return post(PG + path).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private ResultActions answered(MockHttpServletRequestBuilder request) throws Exception {
        var started = mvc.perform(request.with(TrustedRequests.fromService(ServiceModule.PAYMENT)))
                .andExpect(request().asyncStarted())
                .andReturn();
        return mvc.perform(asyncDispatch(started));
    }

    private void rejected(MockHttpServletRequestBuilder request, int status, String code) throws Exception {
        mvc.perform(request.with(TrustedRequests.fromService(ServiceModule.PAYMENT)))
                .andExpect(status().is(status))
                .andExpect(jsonPath("$.code").value(code));
    }
}
