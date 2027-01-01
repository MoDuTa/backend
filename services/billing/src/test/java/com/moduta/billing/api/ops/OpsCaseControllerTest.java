package com.moduta.billing.api.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.moduta.billing.api.ops.mapper.OpsCaseApiMapperImpl;
import com.moduta.billing.application.opscase.AssignCase;
import com.moduta.billing.application.opscase.ListAssignableOperators;
import com.moduta.billing.application.opscase.ListCases;
import com.moduta.billing.application.opscase.dto.AssignCaseCommand;
import com.moduta.billing.application.opscase.dto.AssignCaseResult;
import com.moduta.billing.application.opscase.dto.CaseCursor;
import com.moduta.billing.application.opscase.dto.CaseSummaryResult;
import com.moduta.billing.application.opscase.dto.ListCasesQuery;
import com.moduta.billing.application.opscase.dto.OperatorCursor;
import com.moduta.billing.application.opscase.dto.OperatorResult;
import com.moduta.billing.config.BillingConfig;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.billing.domain.opscase.AssignState;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.testing.TrustedRequests;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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

@WebMvcTest(OpsCaseController.class)
@Import({BillingConfig.class, OpsCaseApiMapperImpl.class})
class OpsCaseControllerTest {

    private static final String CASES = "/ops/billing/cases";
    private static final String CASE_ID = "0193d4e7-1da0-7fa4-a501-f4c7b1632020";
    private static final String ASSIGNMENTS = CASES + "/" + CASE_ID + "/assignments";
    private static final String OPERATORS = "/ops/billing/operators";
    private static final OffsetDateTime AT = OffsetDateTime.parse("2026-12-19T00:00:00Z");

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ListCases listCases;

    @MockitoBean
    AssignCase assignCase;

    @MockitoBean
    ListAssignableOperators listAssignableOperators;

    @Test
    @DisplayName("API-BIL-14 배정 대기를 기본으로 명세의 필드만 답하고, 커서는 같은 배정 상태에서만 잇는다")
    void listsCases() throws Exception {
        CaseSummaryResult waiting = CaseSummaryResult.builder()
                .caseId(CASE_ID)
                .caseType("DIFF_REFUND_FAILED")
                .tenantId("001")
                .openedAt(AT)
                .build();
        when(listCases.execute(any())).thenReturn(new PageSlice<>(List.of(waiting), new CaseCursor(AT, CASE_ID), 20));

        String body = mvc.perform(master(get(CASES)))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":[{"caseId":"0193d4e7-1da0-7fa4-a501-f4c7b1632020","caseType":"DIFF_REFUND_FAILED",
                                  "tenantId":"001","assigneeId":null,"assignSeq":0,"assignedAt":null,
                                  "openedAt":"2026-12-19T09:00:00+09:00"}]}"""))
                .andExpect(jsonPath("$.data[0].length()").value(7))
                .andExpect(jsonPath("$.page.size").value(20))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String cursor = JsonPath.read(body, "$.page.nextCursor");
        mvc.perform(master(get(CASES).param("cursor", cursor).param("size", "5")))
                .andExpect(status().isOk());

        ArgumentCaptor<ListCasesQuery> query = ArgumentCaptor.captor();
        verify(listCases, times(2)).execute(query.capture());
        assertThat(query.getAllValues())
                .extracting(ListCasesQuery::getAssignState)
                .containsOnly(AssignState.WAITING);
        assertThat(query.getValue().getSize()).isEqualTo(5);
        assertThat(query.getValue().getAfter()).isEqualTo(new CaseCursor(AT, CASE_ID));

        mvc.perform(master(get(CASES).param("cursor", cursor).param("assignState", "ALL")))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("API-BIL-15 요청한 MASTER의 이름으로 배정하고 지금 배정을 답한다")
    void assigns() throws Exception {
        when(assignCase.execute(any()))
                .thenReturn(AssignCaseResult.builder()
                        .caseId(CASE_ID)
                        .assigneeId("OP1")
                        .assigneeVersion(3)
                        .assignSeq(1)
                        .assignedAt(AT)
                        .build());

        mvc.perform(master(json(ASSIGNMENTS, "{\"assigneeId\":\"OP1\",\"expectedAssignSeq\":0}")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"caseId":"0193d4e7-1da0-7fa4-a501-f4c7b1632020","assigneeId":"OP1",
                                 "assigneeVersion":3,"assignSeq":1,"assignedAt":"2026-12-19T09:00:00+09:00"}}""", JsonCompareMode.STRICT));

        ArgumentCaptor<AssignCaseCommand> command = ArgumentCaptor.captor();
        verify(assignCase).execute(command.capture());
        assertThat(command.getValue())
                .usingRecursiveComparison()
                .isEqualTo(AssignCaseCommand.builder()
                        .caseId(CASE_ID)
                        .masterId("M1")
                        .assigneeId("OP1")
                        .expectedAssignSeq(0)
                        .build());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"expectedAssignSeq\":0}",
                "{\"assigneeId\":\" \",\"expectedAssignSeq\":0}",
                "{\"assigneeId\":\"OP1\"}",
                "{\"assigneeId\":\"OP1\",\"expectedAssignSeq\":-1}"
            })
    @DisplayName("API-BIL-15 담당 계정이나 읽은 순서가 없으면 배정하지 않는다")
    void rejectsAssignment(String body) throws Exception {
        mvc.perform(master(json(ASSIGNMENTS, body))).andExpect(status().isBadRequest());
        verifyNoInteractions(assignCase);
    }

    @Test
    @DisplayName("API-BIL-14·15·26 형식이 다른 요청은 거절하고, 업무 오류는 명세의 상태와 코드로 답한다")
    void rejects() throws Exception {
        mvc.perform(master(get(CASES).param("assignState", "OPEN"))).andExpect(status().isBadRequest());
        mvc.perform(master(get(CASES).param("size", "101"))).andExpect(status().isBadRequest());
        mvc.perform(master(get(OPERATORS).param("size", "0"))).andExpect(status().isBadRequest());
        String valid = "{\"assigneeId\":\"OP1\",\"expectedAssignSeq\":0}";
        mvc.perform(master(json(CASES + "/C1/assignments", valid))).andExpect(status().isBadRequest());
        verifyNoInteractions(listCases, assignCase, listAssignableOperators);

        when(assignCase.execute(any()))
                .thenThrow(new BusinessException(BillingErrorCode.BIL_CASE_NOT_FOUND))
                .thenThrow(new BusinessException(BillingErrorCode.BIL_OPERATOR_NOT_ACTIVE));
        mvc.perform(master(json(ASSIGNMENTS, valid)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BIL_CASE_NOT_FOUND"));
        mvc.perform(master(json(ASSIGNMENTS, valid)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BIL_OPERATOR_NOT_ACTIVE"));
    }

    @Test
    @DisplayName("API-BIL-26 담당 계정의 번호와 열린 배정 수를 답하고 커서로 다음 쪽을 잇는다")
    void listsOperators() throws Exception {
        OperatorResult operator = OperatorResult.builder()
                .accountId("OP1")
                .stateVersion(3)
                .openCaseCount(2)
                .syncedAt(AT)
                .build();
        when(listAssignableOperators.execute(any(), anyInt()))
                .thenReturn(new PageSlice<>(List.of(operator), new OperatorCursor("OP1"), 20));

        String body = mvc.perform(master(get(OPERATORS)))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":[{"accountId":"OP1","stateVersion":3,"openCaseCount":2,
                                  "syncedAt":"2026-12-19T09:00:00+09:00"}]}"""))
                .andExpect(jsonPath("$.data[0].length()").value(4))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String cursor = JsonPath.read(body, "$.page.nextCursor");
        mvc.perform(master(get(OPERATORS).param("cursor", cursor))).andExpect(status().isOk());

        verify(listAssignableOperators).execute(eq(new OperatorCursor("OP1")), eq(20));
    }

    private static MockHttpServletRequestBuilder json(String path, String body) {
        return post(path).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static MockHttpServletRequestBuilder master(MockHttpServletRequestBuilder request) {
        return request.with(TrustedRequests.fromGateway().user(UserRole.CENTRAL_MASTER, "M1"));
    }
}
