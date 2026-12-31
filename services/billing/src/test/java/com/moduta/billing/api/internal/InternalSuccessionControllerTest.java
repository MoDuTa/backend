package com.moduta.billing.api.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.billing.api.internal.mapper.InternalSuccessionApiMapperImpl;
import com.moduta.billing.application.succession.QuerySuccessionResults;
import com.moduta.billing.application.succession.RequestSuccession;
import com.moduta.billing.application.succession.dto.RequestSuccessionCommand;
import com.moduta.billing.application.succession.dto.SuccessionResult;
import com.moduta.billing.config.BillingConfig;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.billing.domain.succession.SourcePassStatus;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.testing.TrustedRequests;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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

@WebMvcTest(InternalSuccessionController.class)
@Import({BillingConfig.class, InternalSuccessionApiMapperImpl.class})
class InternalSuccessionControllerTest {

    private static final String SUCCESSIONS = "/internal/billing/successions";
    private static final String QUERIES = "/internal/billing/succession-result-queries";
    private static final TenantId TENANT = new TenantId("001");

    private static final String S1 = "0193d4e7-1da0-7fa4-a501-f4c7b1632050";
    private static final String S2 = "0193d4e7-1da0-7fa4-a501-f4c7b1632052";

    /** API 명세서 3.5의 예시 */
    private static final String BODY = """
            {"successionRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632050","userId":"U1","tenantId":"001","sourceSystemId":"SYS_0001",
             "sourcePassId":"P-2026-000123","productName":"30일권","isUsed":true,"rideMinutes":60,"validDays":30,
             "sourceStartedAt":"2026-12-01T09:00:00+09:00","sourceExpiresAt":"2026-12-31T09:00:00+09:00",
             "sourceStatus":"ACTIVE","unsupportedConditions":["횟수 제한"]}""";

    private static final String PERIOD = """
            "sourceStartedAt":"2026-12-01T09:00:00+09:00","sourceExpiresAt":"2026-12-31T09:00:00+09:00",""";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    RequestSuccession requestSuccession;

    @MockitoBean
    QuerySuccessionResults querySuccessionResults;

    @Test
    @DisplayName("API-BIL-24 본문을 그대로 넘기고 저장한 결과를 명세의 필드로 답한다")
    void answersStored() throws Exception {
        when(requestSuccession.execute(any()))
                .thenReturn(result(S1, "STORED")
                        .successionId("ID1")
                        .initialState("ISSUED")
                        .build());

        mvc.perform(fromIntegration(request(S1, BODY)))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"successionRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632050","outcome":"STORED","successionId":"ID1",
                                 "initialState":"ISSUED","firstSuccessionRequestId":null,"withdrawalRequestId":null,
                                 "rejectReason":null,"holdReason":null}}""", JsonCompareMode.STRICT));

        RequestSuccessionCommand command = captured();
        assertThat(command.getSuccessionRequestId()).isEqualTo(S1);
        assertThat(command.getUserId()).isEqualTo("U1");
        assertThat(command.getTenantId()).isEqualTo("001");
        assertThat(command.getSourceSystemId()).isEqualTo("SYS_0001");
        assertThat(command.getSourcePassId()).isEqualTo("P-2026-000123");
        assertThat(command.getProductName()).isEqualTo("30일권");
        assertThat(command.isUsed()).isTrue();
        assertThat(command.getRideMinutes()).isEqualTo(60);
        assertThat(command.getValidDays()).isEqualTo(30);
        assertThat(command.getSourceStartedAt()).isAtSameInstantAs(OffsetDateTime.parse("2026-12-01T09:00:00+09:00"));
        assertThat(command.getSourceExpiresAt()).isAtSameInstantAs(OffsetDateTime.parse("2026-12-31T09:00:00+09:00"));
        assertThat(command.getSourceStatus()).isEqualTo(SourcePassStatus.ACTIVE);
        assertThat(command.getUnsupportedConditions()).containsExactly("횟수 제한");
    }

    @Test
    @DisplayName("API-BIL-24 쓰지 않은 이용권과 이용 시간·유효기간이 없는 이용권도 받아 기능이 판정하게 한다")
    void acceptsMissingTerms() throws Exception {
        when(requestSuccession.execute(any()))
                .thenReturn(result(S1, "HELD").holdReason("INVALID_TERMS").build());

        mvc.perform(fromIntegration(request(S1, """
                        {"successionRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632050","userId":"U1","tenantId":"001","sourceSystemId":"SYS_0001",
                         "sourcePassId":"P1","productName":"30일권","isUsed":false,"sourceStatus":"CANCELED"}""")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("HELD"))
                .andExpect(jsonPath("$.data.holdReason").value("INVALID_TERMS"));

        RequestSuccessionCommand command = captured();
        assertThat(command.isUsed()).isFalse();
        assertThat(command.getRideMinutes()).isNull();
        assertThat(command.getValidDays()).isNull();
        assertThat(command.getSourceStartedAt()).isNull();
        assertThat(command.getSourceExpiresAt()).isNull();
        assertThat(command.getUnsupportedConditions()).isEmpty();
    }

    @Test
    @DisplayName("F-BIL-23 E2 탈퇴 처리 중이면 200으로 탈퇴 요청 번호를 답한다")
    void answersWithdrawing() throws Exception {
        when(requestSuccession.execute(any()))
                .thenReturn(result(S1, "WITHDRAWING").withdrawalRequestId("W1").build());

        mvc.perform(fromIntegration(request(S1, BODY)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("WITHDRAWING"))
                .andExpect(jsonPath("$.data.withdrawalRequestId").value("W1"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"BIL_SUCCESSION_CONTENT_MISMATCH", "BIL_SUCCESSION_CLOSED"})
    @DisplayName("F-BIL-23 E1, API-BIL-24 내용이 다르거나 운영이 종료됐으면 409")
    void answersConflict(BillingErrorCode code) throws Exception {
        when(requestSuccession.execute(any())).thenThrow(new BusinessException(code));

        mvc.perform(fromIntegration(request(S1, BODY)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(code.name()));
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "\"userId\":\"U1\" | \"userId\":\" \"",
                "\"sourceSystemId\":\"SYS_0001\" | \"sourceSystemId\":\"sys-1\"",
                "\"sourceSystemId\":\"SYS_0001\" | \"sourceSystemId\":\"\"",
                "\"sourcePassId\":\"P-2026-000123\" | \"sourcePassId\":null",
                "\"productName\":\"30일권\" | \"productName\":\"\"",
                "\"isUsed\":true | \"isUsed\":null",
                "\"isUsed\":true | \"isUsed\":false",
                "\"sourceStartedAt\":\"2026-12-01T09:00:00+09:00\" | \"sourceStartedAt\":null",
                "\"sourceExpiresAt\":\"2026-12-31T09:00:00+09:00\" | \"sourceExpiresAt\":null",
                "\"sourceExpiresAt\":\"2026-12-31T09:00:00+09:00\" | \"sourceExpiresAt\":\"내일\"",
                "\"sourceStatus\":\"ACTIVE\" | \"sourceStatus\":\"USED\"",
                "\"sourceStatus\":\"ACTIVE\" | \"sourceStatus\":null",
                "[\"횟수 제한\"] | [\" \"]"
            })
    @DisplayName("API-BIL-24 필수값이 없거나 형식이 틀리거나, 사용 여부와 원래 시각이 맞지 않으면 400")
    void rejectsInvalidBody(String valid, String invalid) throws Exception {
        assertThat(BODY).contains(valid);
        rejected(request(S1, BODY.replace(valid, invalid)));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "S1",
                "0193D4E7-1DA0-7FA4-A501-F4C7B1632050",
                "0193d4e7-1da0-4fa4-a501-f4c7b1632050",
                "001-0193d4e7-1da0-7fa4-a501-f4c7b1632050",
                "11111111111111111111111111111111111111111"
            })
    @DisplayName("API-BIL-24 반영 요청 번호가 멱등 키와 같아도 소문자 UUIDv7이 아니면 400")
    void rejectsWrongNumber(String number) throws Exception {
        rejected(request(number, BODY.replace(S1, number)));
    }

    @Test
    @DisplayName("API-BIL-24 정해진 길이를 넘으면 400")
    void rejectsLongValues() throws Exception {
        rejected(request(S1, BODY.replace("U1", "1".repeat(41))));
        rejected(request(S1, BODY.replace("SYS_0001", "S".repeat(41))));
        rejected(request(S1, BODY.replace("P-2026-000123", "1".repeat(81))));
        rejected(request(S1, BODY.replace("30일권", "권".repeat(101))));
        rejected(request(S1, BODY.replace(PERIOD, "")));
    }

    @Test
    @DisplayName("API-BIL-24 멱등 키가 없거나 반영 요청 번호와 다르면 400")
    void rejectsWrongKey() throws Exception {
        rejected(post(SUCCESSIONS).contentType(MediaType.APPLICATION_JSON).content(BODY));
        rejected(request(S2, BODY));
    }

    @Test
    @DisplayName("API-BIL-24·25 본문의 지자체가 부른 지역과 다르면 403")
    void rejectsOtherTenant() throws Exception {
        for (MockHttpServletRequestBuilder request :
                List.of(request(S1, BODY.replace("\"001\"", "\"002\"")), query("002", quoted(S1)))) {
            mvc.perform(fromIntegration(request))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("BIL_FORBIDDEN"));
        }
        verifyNoInteractions(requestSuccession, querySuccessionResults);
    }

    @Test
    @DisplayName("API-BIL-24 integration이 아닌 호출자는 403이고 tenant도 요청할 수 없다")
    void rejectsOtherCallers() throws Exception {
        for (TrustedRequests caller : List.of(
                TrustedRequests.fromGateway(),
                TrustedRequests.fromService(ServiceModule.TENANT).tenant(TENANT),
                TrustedRequests.fromService(ServiceModule.RENTAL_REGIONAL, TENANT))) {
            mvc.perform(request(S1, BODY).with(caller))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("BIL_INTERNAL_FORBIDDEN"));
        }
        verifyNoInteractions(requestSuccession);
    }

    @Test
    @DisplayName("API-BIL-25·D-BIL-56 integration과 tenant에 번호마다 같은 모양으로 답한다")
    void answersResults() throws Exception {
        when(querySuccessionResults.execute("001", List.of(S1, S2)))
                .thenReturn(List.of(
                        result(S1, "STORED")
                                .successionId("ID1")
                                .initialState("WAITING")
                                .firstSuccessionRequestId("S0")
                                .build(),
                        result(S2, "NOT_FOUND").build()));

        for (TrustedRequests caller : List.of(
                TrustedRequests.fromService(ServiceModule.INTEGRATION, TENANT),
                TrustedRequests.fromService(ServiceModule.TENANT).tenant(TENANT))) {
            mvc.perform(query("001", quoted(S1) + "," + quoted(S2)).with(caller))
                    .andExpect(status().isOk())
                    .andExpect(content().json("""
                            {"data":[{"successionRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632050","outcome":"STORED","successionId":"ID1",
                                      "initialState":"WAITING","firstSuccessionRequestId":"S0",
                                      "withdrawalRequestId":null,"rejectReason":null,"holdReason":null},
                                     {"successionRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632052","outcome":"NOT_FOUND","successionId":null,
                                      "initialState":null,"firstSuccessionRequestId":null,
                                      "withdrawalRequestId":null,"rejectReason":null,"holdReason":null}]}""", JsonCompareMode.STRICT));
        }
    }

    @Test
    @DisplayName("API-BIL-25 100개를 넘으면 나눠 요청하도록 다른 코드로 답한다")
    void answersTooManyIds() throws Exception {
        when(querySuccessionResults.execute(anyString(), any()))
                .thenThrow(new BusinessException(BillingErrorCode.BIL_TOO_MANY_IDS));

        mvc.perform(fromIntegration(query("001", quoted(S1))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BIL_TOO_MANY_IDS"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\" \"", "null", "\"S9\"", "\"12345678901234567890123456789012345678901\""})
    @DisplayName("API-BIL-25 번호가 하나도 없거나 소문자 UUIDv7이 아니면 400")
    void rejectsInvalidIds(String ids) throws Exception {
        rejected(query("001", ids));
    }

    @Test
    @DisplayName("API-BIL-25 대상 지자체 없이 부르거나 integration과 tenant가 아닌 호출자는 403")
    void rejectsQueryCallers() throws Exception {
        mvc.perform(query("001", quoted(S1)).with(TrustedRequests.fromService(ServiceModule.TENANT)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("BIL_FORBIDDEN"));
        mvc.perform(query("001", quoted(S1)).with(TrustedRequests.fromService(ServiceModule.ACCOUNT)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("BIL_INTERNAL_FORBIDDEN"));
        verifyNoInteractions(querySuccessionResults);
    }

    private RequestSuccessionCommand captured() {
        ArgumentCaptor<RequestSuccessionCommand> command = ArgumentCaptor.forClass(RequestSuccessionCommand.class);
        verify(requestSuccession).execute(command.capture());
        return command.getValue();
    }

    private void rejected(MockHttpServletRequestBuilder request) throws Exception {
        mvc.perform(fromIntegration(request))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BIL_INVALID_INPUT"));
        verifyNoInteractions(requestSuccession, querySuccessionResults);
    }

    private static SuccessionResult.SuccessionResultBuilder result(String requestId, String outcome) {
        return SuccessionResult.builder().successionRequestId(requestId).outcome(outcome);
    }

    private static MockHttpServletRequestBuilder request(String key, String body) {
        return post(SUCCESSIONS)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", key)
                .content(body);
    }

    private static String quoted(String id) {
        return "\"" + id + "\"";
    }

    private static MockHttpServletRequestBuilder query(String tenantId, String ids) {
        return post(QUERIES)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"tenantId\":\"%s\",\"successionRequestIds\":[%s]}".formatted(tenantId, ids));
    }

    private static MockHttpServletRequestBuilder fromIntegration(MockHttpServletRequestBuilder request) {
        return request.with(TrustedRequests.fromService(ServiceModule.INTEGRATION, TENANT));
    }
}
