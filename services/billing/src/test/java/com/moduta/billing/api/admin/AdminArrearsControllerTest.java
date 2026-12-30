package com.moduta.billing.api.admin;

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

import com.jayway.jsonpath.JsonPath;
import com.moduta.billing.api.admin.mapper.AdminArrearsApiMapperImpl;
import com.moduta.billing.application.arrears.GetReceivable;
import com.moduta.billing.application.arrears.GetUserArrears;
import com.moduta.billing.application.arrears.ListArrearsUsers;
import com.moduta.billing.application.arrears.dto.ArrearsCursor;
import com.moduta.billing.application.arrears.dto.ArrearsResult;
import com.moduta.billing.application.arrears.dto.ArrearsScope;
import com.moduta.billing.application.arrears.dto.ArrearsUserCursor;
import com.moduta.billing.application.arrears.dto.ArrearsUserResult;
import com.moduta.billing.application.arrears.dto.ArrearsUsersResult;
import com.moduta.billing.application.arrears.dto.GetUserArrearsQuery;
import com.moduta.billing.application.arrears.dto.ListArrearsUsersQuery;
import com.moduta.billing.application.arrears.dto.ReceivableResult;
import com.moduta.billing.application.arrears.dto.UserArrearsResult;
import com.moduta.billing.application.arrears.dto.UserVerification;
import com.moduta.billing.application.charge.FindRentalCharges;
import com.moduta.billing.application.charge.dto.ChargeStatus;
import com.moduta.billing.application.charge.dto.FindRentalChargesQuery;
import com.moduta.billing.application.charge.dto.RentalChargeResult;
import com.moduta.billing.config.BillingConfig;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.BusinessException;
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

@WebMvcTest(AdminArrearsController.class)
@Import({BillingConfig.class, AdminArrearsApiMapperImpl.class})
class AdminArrearsControllerTest {

    private static final String USERS = "/admin/billing/arrears-users";
    private static final String CHARGES = "/admin/billing/rental-charge-queries";
    private static final OffsetDateTime OCCURRED_AT = OffsetDateTime.parse("2026-12-18T10:30:00Z");
    private static final UserVerification VERIFICATION =
            new UserVerification("claims.signature", OffsetDateTime.parse("2026-12-19T02:05:00Z"));

    @Autowired
    MockMvc mvc;

    @MockitoBean
    FindRentalCharges findRentalCharges;

    @MockitoBean
    ListArrearsUsers listArrearsUsers;

    @MockitoBean
    GetUserArrears getUserArrears;

    @MockitoBean
    GetReceivable getReceivable;

    @Test
    @DisplayName("API-BIL-09 요청한 관리자의 소속 지자체로만 찾고 회원 번호를 함께 답한다")
    void findsCharges() throws Exception {
        when(findRentalCharges.execute(any()))
                .thenReturn(List.of(RentalChargeResult.builder()
                        .rentalId("001-R1")
                        .userId("U1")
                        .chargeStatus(ChargeStatus.NO_CHARGE)
                        .build()));

        mvc.perform(admin(post(CHARGES).contentType(MediaType.APPLICATION_JSON).content("""
                        {"rentalIds":["001-R1","002-R2"]}""")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":[{"rentalId":"001-R1","userId":"U1","chargeStatus":"NO_CHARGE","amount":0,"arrearsId":null,
                                  "refundRequestedTotal":0,"refundedTotal":0}]}""", JsonCompareMode.STRICT));

        ArgumentCaptor<FindRentalChargesQuery> query = ArgumentCaptor.captor();
        verify(findRentalCharges).execute(query.capture());
        assertThat(query.getValue())
                .usingRecursiveComparison()
                .isEqualTo(FindRentalChargesQuery.ofTenant("001", List.of("001-R1", "002-R2")));
    }

    @Test
    @DisplayName("API-BIL-11 미수금, 이용자별 미납, 확인값을 명세의 필드로 답하고 커서로 다음 쪽을 잇는다")
    void listsUsers() throws Exception {
        ArrearsUserResult user = ArrearsUserResult.builder()
                .userId("U1")
                .unpaidAmount(3_000)
                .unpaidCount(1)
                .lastOccurredAt(OCCURRED_AT)
                .build();
        ArrearsUserCursor next = new ArrearsUserCursor("U1");
        when(listArrearsUsers.execute(any()))
                .thenReturn(ArrearsUsersResult.builder()
                        .receivable(receivable())
                        .page(PageSlice.of(List.of(user, user), 1, row -> next))
                        .verification(VERIFICATION)
                        .build());

        String body = mvc.perform(admin(get(USERS).param("size", "1")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"receivable":{"totalAmount":"3000","count":1},
                                 "users":[{"userId":"U1","unpaidAmount":"3000","unpaidCount":1,
                                           "lastOccurredAt":"2026-12-18T19:30:00+09:00"}],
                                 "userVerifyToken":"claims.signature",
                                 "userVerifyExpiresAt":"2026-12-19T11:05:00+09:00"},
                         "page":{"size":1}}""", JsonCompareMode.LENIENT))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String cursor = JsonPath.read(body, "$.page.nextCursor");
        mvc.perform(admin(get(USERS).param("size", "1").param("cursor", cursor)))
                .andExpect(status().isOk());
        rejected(get(USERS).param("status", "ALL").param("cursor", cursor));
        rejected(get(USERS).param("status", "PAID"));
        rejected(get(USERS).param("userId", "1".repeat(41)));
        rejected(get(USERS).param("size", "101"));

        ArgumentCaptor<ListArrearsUsersQuery> query = ArgumentCaptor.captor();
        verify(listArrearsUsers, times(2)).execute(query.capture());
        assertThat(query.getValue())
                .usingRecursiveComparison()
                .isEqualTo(ListArrearsUsersQuery.builder()
                        .tenantId("001")
                        .scope(ArrearsScope.UNPAID)
                        .after(next)
                        .size(1)
                        .build());
    }

    @Test
    @DisplayName("API-BIL-12 고른 회원의 건별 미납과 확인값을 답하고, 이 지자체의 이용자가 아니면 404다")
    void getsUser() throws Exception {
        ArrearsResult arrears = ArrearsResult.builder()
                .arrearsId("A1")
                .rentalId("001-R1")
                .tenantId("001")
                .reason("RETURNED")
                .occurredAt(OCCURRED_AT)
                .amount(3_000)
                .status("UNPAID")
                .build();
        when(getUserArrears.execute(any()))
                .thenReturn(UserArrearsResult.builder()
                        .userId("U1")
                        .page(new PageSlice<ArrearsResult, ArrearsCursor>(List.of(arrears), null, 20))
                        .verification(VERIFICATION)
                        .build())
                .thenThrow(new BusinessException(BillingErrorCode.BIL_USER_NOT_FOUND));

        mvc.perform(admin(get(USERS + "/U1").param("status", "ALL")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"userId":"U1",
                                 "items":[{"arrearsId":"A1","rentalId":"001-R1","reason":"RETURNED",
                                           "occurredAt":"2026-12-18T19:30:00+09:00","amount":3000,"status":"UNPAID"}],
                                 "userVerifyToken":"claims.signature",
                                 "userVerifyExpiresAt":"2026-12-19T11:05:00+09:00"},
                         "page":{"nextCursor":null,"size":20}}""", JsonCompareMode.STRICT));
        ArgumentCaptor<GetUserArrearsQuery> query = ArgumentCaptor.captor();
        verify(getUserArrears).execute(query.capture());
        assertThat(query.getValue())
                .usingRecursiveComparison()
                .isEqualTo(GetUserArrearsQuery.builder()
                        .tenantId("001")
                        .userId("U1")
                        .scope(ArrearsScope.ALL)
                        .size(20)
                        .build());

        mvc.perform(admin(get(USERS + "/U2")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BIL_USER_NOT_FOUND"));
    }

    @Test
    @DisplayName("API-BIL-13 소속 지자체의 현재 미수금을 조회 시각과 함께 답한다")
    void getsReceivable() throws Exception {
        when(getReceivable.execute("001")).thenReturn(receivable());

        mvc.perform(admin(get("/admin/billing/receivables")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"tenantId":"001","totalAmount":"3000","count":1,"asOf":"2026-12-19T11:00:00+09:00"}}""", JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("F-BIL-09 소속 지자체를 알 수 없는 요청에는 아무 지자체도 보여 주지 않는다")
    void refusesWithoutTenant() throws Exception {
        mvc.perform(get("/admin/billing/receivables")
                        .with(TrustedRequests.fromGateway().user(UserRole.CENTRAL_MASTER, "M1")))
                .andExpect(status().is5xxServerError());
        verifyNoInteractions(getReceivable);
    }

    private static ReceivableResult receivable() {
        return ReceivableResult.builder()
                .tenantId("001")
                .totalAmount(3_000)
                .count(1)
                .asOf(OffsetDateTime.parse("2026-12-19T02:00:00Z"))
                .build();
    }

    private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
        return request.with(TrustedRequests.fromGateway()
                .user(UserRole.TENANT_GENERAL, "M1")
                .userTenant(new TenantId("001")));
    }

    private void rejected(MockHttpServletRequestBuilder request) throws Exception {
        mvc.perform(admin(request)).andExpect(status().isBadRequest());
    }
}
