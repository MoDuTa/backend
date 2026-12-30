package com.moduta.billing.api.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.billing.api.internal.mapper.InternalWithdrawalLockApiMapperImpl;
import com.moduta.billing.application.withdrawal.LockWithdrawal;
import com.moduta.billing.application.withdrawal.dto.LockWithdrawalCommand;
import com.moduta.billing.application.withdrawal.dto.LockWithdrawalResult;
import com.moduta.billing.config.BillingConfig;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.core.testing.TestNumbers;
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

@WebMvcTest(InternalWithdrawalLockController.class)
@Import({BillingConfig.class, InternalWithdrawalLockApiMapperImpl.class})
class InternalWithdrawalLockControllerTest {

    private static final String LOCKS = "/internal/billing/withdrawal-locks";
    private static final String BODY = """
            {"userId":"U1","withdrawalRequestId":"W1","acceptedAt":"2026-12-24T00:00:00.123456Z"}""";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    LockWithdrawal lockWithdrawal;

    @Test
    @DisplayName("API-BIL-23 본문을 그대로 넘기고 잠근 결과를 명세의 필드로 답한다")
    void answersLocked() throws Exception {
        when(lockWithdrawal.execute(any()))
                .thenReturn(LockWithdrawalResult.builder()
                        .result("LOCKED")
                        .lockStatus("PROCESSING")
                        .remainingPassCount(2)
                        .build());

        mvc.perform(fromAccount(lock("U1:W1", BODY)))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"result":"LOCKED","lockStatus":"PROCESSING","remainingPassCount":2,"blocks":[],
                                 "unpaidTotal":null,"activeWithdrawalRequestId":null}}""", JsonCompareMode.STRICT));

        ArgumentCaptor<LockWithdrawalCommand> command = ArgumentCaptor.forClass(LockWithdrawalCommand.class);
        verify(lockWithdrawal).execute(command.capture());
        assertThat(command.getValue().getUserId()).isEqualTo("U1");
        assertThat(command.getValue().getWithdrawalRequestId()).isEqualTo("W1");
        assertThat(command.getValue().getAcceptedAt())
                .isAtSameInstantAs(OffsetDateTime.parse("2026-12-24T00:00:00.123456Z"));
    }

    @Test
    @DisplayName("F-BIL-13 E1 거절하면 200으로 사유별 건수와 미납 합계를 답한다")
    void answersBlocked() throws Exception {
        when(lockWithdrawal.execute(any()))
                .thenReturn(LockWithdrawalResult.builder()
                        .result("BLOCKED")
                        .blocks(List.of(block("ARREARS", 2), block("DIFF_REFUND_OPEN", 1)))
                        .unpaidTotal(4_000_001_500L)
                        .build());

        mvc.perform(fromAccount(lock("U1:W1", BODY)))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"result":"BLOCKED","lockStatus":null,"remainingPassCount":null,
                                 "blocks":[{"reason":"ARREARS","count":2},{"reason":"DIFF_REFUND_OPEN","count":1}],
                                 "unpaidTotal":"4000001500","activeWithdrawalRequestId":null}}""", JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("F-BIL-13 E2 잠그지 않으면 200으로 요청의 상태와 잠금을 가진 요청을 답한다")
    void answersNotLocked() throws Exception {
        when(lockWithdrawal.execute(any()))
                .thenReturn(LockWithdrawalResult.builder()
                        .result("NOT_LOCKED")
                        .lockStatus("REPLACED")
                        .activeWithdrawalRequestId("W2")
                        .build());

        mvc.perform(fromAccount(lock("U1:W1", BODY)))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"result":"NOT_LOCKED","lockStatus":"REPLACED","remainingPassCount":null,"blocks":[],
                                 "unpaidTotal":null,"activeWithdrawalRequestId":"W2"}}""", JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-BIL-23 같은 요청의 접수 시각이 다르면 409")
    void answersKeyConflict() throws Exception {
        when(lockWithdrawal.execute(any())).thenThrow(new BusinessException(BillingErrorCode.BIL_KEY_CONFLICT));

        mvc.perform(fromAccount(lock("U1:W1", BODY)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BIL_KEY_CONFLICT"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"withdrawalRequestId\":\"W1\",\"acceptedAt\":\"2026-12-24T00:00:00Z\"}",
                "{\"userId\":\"U1\",\"acceptedAt\":\"2026-12-24T00:00:00Z\"}",
                "{\"userId\":\"U1\",\"withdrawalRequestId\":\"W1\"}",
                "{\"userId\":\"U1\",\"withdrawalRequestId\":\"W1\",\"acceptedAt\":\"어제\"}",
                "{\"userId\":\" \",\"withdrawalRequestId\":\"W1\",\"acceptedAt\":\"2026-12-24T00:00:00Z\"}"
            })
    @DisplayName("API-BIL-23 필수값이 없거나 틀리면 400")
    void rejectsInvalidBody(String body) throws Exception {
        rejected(lock("U1:W1", body));
    }

    @Test
    @DisplayName("API-BIL-23 회원 번호나 탈퇴 요청 번호가 40자를 넘으면 400")
    void rejectsLongNumbers() throws Exception {
        String tooLong = "1".repeat(41);
        rejected(lock(tooLong + ":W1", BODY.replace("U1", tooLong)));
        rejected(lock("U1:" + tooLong, BODY.replace("W1", tooLong)));
    }

    @Test
    @DisplayName("API-BIL-23 멱등 키가 없거나 회원 번호와 탈퇴 요청 번호를 이은 값이 아니면 400")
    void rejectsWrongKey() throws Exception {
        rejected(post(LOCKS).contentType(MediaType.APPLICATION_JSON).content(BODY));
        rejected(lock("W1", BODY));
        rejected(lock("U2:W1", BODY));
    }

    @Test
    @DisplayName("API-BIL-23 account가 아닌 호출자는 403")
    void rejectsOtherCallers() throws Exception {
        for (TrustedRequests caller : List.of(
                TrustedRequests.fromGateway(),
                TrustedRequests.fromService(ServiceModule.RENTAL_CENTRAL),
                TrustedRequests.fromService(ServiceModule.RENTAL_REGIONAL, TestNumbers.SEOUL),
                TrustedRequests.fromService(ServiceModule.PAYMENT))) {
            mvc.perform(lock("U1:W1", BODY).with(caller))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("BIL_INTERNAL_FORBIDDEN"));
        }
        verifyNoInteractions(lockWithdrawal);
    }

    private void rejected(MockHttpServletRequestBuilder request) throws Exception {
        mvc.perform(fromAccount(request))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BIL_INVALID_INPUT"));
        verifyNoInteractions(lockWithdrawal);
    }

    private static LockWithdrawalResult.Block block(String reason, int count) {
        return LockWithdrawalResult.Block.builder().reason(reason).count(count).build();
    }

    private static MockHttpServletRequestBuilder lock(String key, String body) {
        return post(LOCKS)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", key)
                .content(body);
    }

    private static MockHttpServletRequestBuilder fromAccount(MockHttpServletRequestBuilder request) {
        return request.with(TrustedRequests.fromService(ServiceModule.ACCOUNT));
    }
}
