package com.moduta.billing.api.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.billing.api.ops.mapper.OpsMyCaseApiMapperImpl;
import com.moduta.billing.application.opscase.CloseMyCase;
import com.moduta.billing.application.opscase.GetMyCase;
import com.moduta.billing.application.opscase.ListMyCases;
import com.moduta.billing.application.opscase.RestartDiffRefund;
import com.moduta.billing.application.opscase.dto.CaseCursor;
import com.moduta.billing.application.opscase.dto.CaseDetailResult;
import com.moduta.billing.application.opscase.dto.CaseDetailResult.DiffRefundResult;
import com.moduta.billing.application.opscase.dto.CaseDetailResult.History;
import com.moduta.billing.application.opscase.dto.CaseSummaryResult;
import com.moduta.billing.application.opscase.dto.CloseMyCaseCommand;
import com.moduta.billing.application.opscase.dto.CloseMyCaseResult;
import com.moduta.billing.application.opscase.dto.ListMyCasesQuery;
import com.moduta.billing.application.opscase.dto.RestartDiffRefundCommand;
import com.moduta.billing.application.opscase.dto.RestartDiffRefundResult;
import com.moduta.billing.config.BillingConfig;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.http.ModutaHeaders;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.testing.TrustedRequests;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(OpsMyCaseController.class)
@Import({BillingConfig.class, OpsMyCaseApiMapperImpl.class})
class OpsMyCaseControllerTest {

    private static final String MY_CASES = "/ops/billing/my-cases";
    private static final String CASE_ID = "0193d4e7-1da0-7fa4-a501-f4c7b1632020";
    private static final String DETAIL = MY_CASES + "/" + CASE_ID;
    private static final String CLOSURES = DETAIL + "/closures";
    private static final String RESTARTS = DETAIL + "/diff-refund-restarts";
    private static final OffsetDateTime AT = OffsetDateTime.parse("2026-12-19T00:00:00Z");

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ListMyCases listMyCases;

    @MockitoBean
    GetMyCase getMyCase;

    @MockitoBean
    CloseMyCase closeMyCase;

    @MockitoBean
    RestartDiffRefund restartDiffRefund;

    @Test
    @DisplayName("API-BIL-16 로그인한 담당자와 로그인 당시의 버전으로 찾고, 담당 계정 번호 없이 명세의 필드만 답한다")
    void listsMine() throws Exception {
        CaseSummaryResult mine = CaseSummaryResult.builder()
                .caseId(CASE_ID)
                .caseType("LATE_SUCCESS")
                .tenantId("001")
                .assigneeId("OP1")
                .assignSeq(1)
                .assignedAt(AT)
                .openedAt(AT)
                .build();
        when(listMyCases.execute(any()))
                .thenReturn(new PageSlice<CaseSummaryResult, CaseCursor>(List.of(mine), null, 20));

        mvc.perform(operator(get(MY_CASES)))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":[{"caseId":"0193d4e7-1da0-7fa4-a501-f4c7b1632020","caseType":"LATE_SUCCESS",
                                  "tenantId":"001","assignSeq":1,"assignedAt":"2026-12-19T09:00:00+09:00",
                                  "openedAt":"2026-12-19T09:00:00+09:00"}],
                         "page":{"nextCursor":null,"size":20}}""", JsonCompareMode.STRICT));

        ArgumentCaptor<ListMyCasesQuery> query = ArgumentCaptor.captor();
        verify(listMyCases).execute(query.capture());
        assertThat(query.getValue())
                .usingRecursiveComparison()
                .isEqualTo(ListMyCasesQuery.builder()
                        .operatorId("OP1")
                        .loginVersion(3L)
                        .size(20)
                        .build());
    }

    @Test
    @DisplayName("API-BIL-17 차액 환불의 지금 시도와 이력을 명세의 필드로 답하고, 없는 값은 null로 준다")
    void getsDetail() throws Exception {
        when(getMyCase.execute(CASE_ID, "OP1", 3L))
                .thenReturn(CaseDetailResult.builder()
                        .caseId(CASE_ID)
                        .caseType("DIFF_REFUND_FAILED")
                        .targetType("DIFF_REFUND")
                        .targetId("001-R1:2:1")
                        .tenantId("001")
                        .userId("U1")
                        .status("OPEN")
                        .assignSeq(1)
                        .paymentId("PAY-1")
                        .paymentItemId("ITEM-1")
                        .diffRefund(DiffRefundResult.builder()
                                .rentalId("001-R1")
                                .revision(2)
                                .attemptSeq(1)
                                .refundReasonId("001-R1:2:1")
                                .amount(1000)
                                .status("FAILED")
                                .failReason("CANCEL_DECLINED")
                                .build())
                        .history(List.of(History.builder()
                                .action("OPENED")
                                .actorType("SYSTEM")
                                .occurredAt(AT)
                                .build()))
                        .build());

        mvc.perform(operator(get(DETAIL)))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"caseId":"0193d4e7-1da0-7fa4-a501-f4c7b1632020","caseType":"DIFF_REFUND_FAILED",
                                 "targetType":"DIFF_REFUND","targetId":"001-R1:2:1","tenantId":"001","userId":"U1",
                                 "status":"OPEN","assignSeq":1,"detail":null,"paymentId":"PAY-1",
                                 "paymentItemId":"ITEM-1",
                                 "diffRefund":{"rentalId":"001-R1","revision":2,"attemptSeq":1,
                                               "refundReasonId":"001-R1:2:1","amount":1000,"status":"FAILED",
                                               "failReason":"CANCEL_DECLINED","declineReason":null},
                                 "history":[{"action":"OPENED","actorType":"SYSTEM","actorId":null,"reason":null,
                                             "checkResult":null,"occurredAt":"2026-12-19T09:00:00+09:00"}]}}""", JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-BIL-18 대조 결과와 사유를 넘겨 닫고 닫은 시각을 답한다")
    void closes() throws Exception {
        when(closeMyCase.execute(any())).thenReturn(new CloseMyCaseResult(CASE_ID, AT));

        mvc.perform(operator(json(CLOSURES, "{\"checkResult\":\"승인 취소 확인\",\"reason\":\"조치 없음\"}")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"caseId":"0193d4e7-1da0-7fa4-a501-f4c7b1632020","status":"CLOSED",
                                 "closedAt":"2026-12-19T09:00:00+09:00"}}""", JsonCompareMode.STRICT));

        ArgumentCaptor<CloseMyCaseCommand> command = ArgumentCaptor.captor();
        verify(closeMyCase).execute(command.capture());
        assertThat(command.getValue())
                .usingRecursiveComparison()
                .isEqualTo(CloseMyCaseCommand.builder()
                        .caseId(CASE_ID)
                        .operatorId("OP1")
                        .loginVersion(3L)
                        .checkResult("승인 취소 확인")
                        .reason("조치 없음")
                        .build());
    }

    @Test
    @DisplayName("API-BIL-19 새 시도를 열면 201, 앞 요청이 이미 열었으면 200으로 같은 내용을 답한다")
    void restarts() throws Exception {
        when(restartDiffRefund.execute(any())).thenReturn(restarted(true)).thenReturn(restarted(false));
        String body = "{\"expectedAttemptSeq\":1,\"reason\":\"다시 요청\",\"checkResult\":\"환불 안 됨\"}";
        String expected = """
                {"data":{"caseId":"0193d4e7-1da0-7fa4-a501-f4c7b1632020","refundReasonId":"001-R1:2:2","attemptSeq":2,
                         "amount":1000,"status":"WAITING"}}""";

        mvc.perform(operator(json(RESTARTS, body)))
                .andExpect(status().isCreated())
                .andExpect(content().json(expected, JsonCompareMode.STRICT));
        mvc.perform(operator(json(RESTARTS, body)))
                .andExpect(status().isOk())
                .andExpect(content().json(expected, JsonCompareMode.STRICT));

        ArgumentCaptor<RestartDiffRefundCommand> command = ArgumentCaptor.captor();
        verify(restartDiffRefund, times(2)).execute(command.capture());
        assertThat(command.getValue())
                .usingRecursiveComparison()
                .isEqualTo(RestartDiffRefundCommand.builder()
                        .caseId(CASE_ID)
                        .operatorId("OP1")
                        .loginVersion(3L)
                        .expectedAttemptSeq(1)
                        .checkResult("환불 안 됨")
                        .reason("다시 요청")
                        .build());
    }

    @Test
    @DisplayName("API-BIL-17·18·19 증빙이 비었거나 길거나, 순번이나 건 번호의 형식이 다르면 거절한다")
    void rejectsInvalid() throws Exception {
        String tooLong = "가".repeat(2_001);
        for (String body : List.of(
                "{\"reason\":\"사유\"}",
                "{\"checkResult\":\"결과\",\"reason\":\" \"}",
                "{\"checkResult\":\"" + tooLong + "\",\"reason\":\"사유\"}",
                "{\"checkResult\":\"결과\",\"reason\":\"" + tooLong + "\"}")) {
            mvc.perform(operator(json(CLOSURES, body))).andExpect(status().isBadRequest());
        }
        for (String body : List.of(
                "{\"checkResult\":\"결과\",\"reason\":\"사유\"}",
                "{\"expectedAttemptSeq\":0,\"checkResult\":\"결과\",\"reason\":\"사유\"}",
                "{\"expectedAttemptSeq\":1,\"checkResult\":\" \",\"reason\":\"사유\"}",
                "{\"expectedAttemptSeq\":1,\"checkResult\":\"결과\"}")) {
            mvc.perform(operator(json(RESTARTS, body))).andExpect(status().isBadRequest());
        }
        mvc.perform(operator(get(MY_CASES + "/C1"))).andExpect(status().isBadRequest());
        verifyNoInteractions(getMyCase, closeMyCase, restartDiffRefund);
    }

    @Test
    @DisplayName("F-BIL-21 E3 Gateway가 로그인 당시의 버전을 주지 않았으면 없는 채로 넘기고, 거절은 403으로 답한다")
    void rejectsWithoutVersion() throws Exception {
        when(getMyCase.execute(CASE_ID, "OP1", null))
                .thenThrow(new BusinessException(BillingErrorCode.BIL_OPERATOR_NOT_ALLOWED));

        mvc.perform(get(DETAIL).with(TrustedRequests.fromGateway().user(UserRole.BILLING_OPERATOR, "OP1")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("BIL_OPERATOR_NOT_ALLOWED"));
    }

    private static RestartDiffRefundResult restarted(boolean isCreated) {
        return RestartDiffRefundResult.builder()
                .isCreated(isCreated)
                .caseId(CASE_ID)
                .refundReasonId("001-R1:2:2")
                .attemptSeq(2)
                .amount(1000)
                .status("WAITING")
                .build();
    }

    private static MockHttpServletRequestBuilder json(String path, String body) {
        return post(path).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static MockHttpServletRequestBuilder operator(MockHttpServletRequestBuilder request) {
        return request.with(TrustedRequests.fromGateway()
                .user(UserRole.BILLING_OPERATOR, "OP1")
                .header(ModutaHeaders.ACCOUNT_STATUS_VERSION, "3"));
    }
}
