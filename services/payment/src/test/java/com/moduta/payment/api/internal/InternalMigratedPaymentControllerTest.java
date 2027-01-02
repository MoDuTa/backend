package com.moduta.payment.api.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.http.ModutaHeaders;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.payment.api.internal.mapper.InternalMigratedPaymentApiMapperImpl;
import com.moduta.payment.application.migration.FindMigratedPayments;
import com.moduta.payment.application.migration.SaveMigratedPayment;
import com.moduta.payment.application.migration.dto.FindMigratedPaymentsResult;
import com.moduta.payment.application.migration.dto.MigratedPaymentResult;
import com.moduta.payment.application.migration.dto.SaveMigratedPaymentCommand;
import com.moduta.payment.application.migration.dto.SaveMigratedPaymentResult;
import com.moduta.payment.config.PaymentConfig;
import com.moduta.payment.domain.PaymentErrorCode;
import com.moduta.payment.domain.migration.MigratedPaymentOutcome;
import com.moduta.payment.domain.migration.MigratedPaymentRejectReason;
import com.moduta.payment.domain.migration.TimePrecision;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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

@WebMvcTest(InternalMigratedPaymentController.class)
@Import({PaymentConfig.class, InternalMigratedPaymentApiMapperImpl.class})
class InternalMigratedPaymentControllerTest {

    private static final String SAVE = "/internal/payment/migrated-payments";
    private static final String FIND = SAVE + "/result-queries";
    private static final TenantId TENANT = new TenantId("001");
    private static final String REQUEST_ID = "0193d4e7-1da0-7fa4-a501-f4c7b1632701";
    private static final String LINKED_ID = "0193d4e7-1da0-7fa4-a501-f4c7b1632702";
    private static final String PAYMENT_ID = "0193d4e7-1da0-7fa4-a501-f4c7b1632703";
    private static final String USER_ID = "0193d4e7-1da0-7fa4-a501-f4c7b1632005";

    /** API 명세서 3.10의 요청 예시 */
    private static final String BODY = """
            {"reflectRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632701",
             "userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632005","tenantId":"001","legacyOrgId":"ORG_0001",
             "sourceSystemId":"SYS_0001","legacyPaymentId":"701572","sourcePassId":"T00001572","productName":"정기권 365일(2시간)","amount":40000,
             "closedAt":"2026-04-24T02:05:15+09:00","closedAtPrecision":"SECOND","legacyMethod":"CARD",
             "methodType":"CARD","refundCompletedAt":"2026-05-02T00:00:00+09:00","refundCompletedAtPrecision":"DATE",
             "refundAmount":10000}""";

    /** API 명세서 3.10의 응답 예시 */
    private static final String SAVED = """
            {"userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632005","tenantId":"001","legacyOrgId":"ORG_0001",
             "sourceSystemId":"SYS_0001","legacyPaymentId":"701572","sourcePassId":"T00001572","productName":"정기권 365일(2시간)","amount":40000,
             "closedAt":"2026-04-24T02:05:15+09:00","closedAtPrecision":"SECOND","legacyMethod":"CARD",
             "methodType":"CARD","refundCompletedAt":"2026-05-02T00:00:00+09:00","refundCompletedAtPrecision":"DATE",
             "refundAmount":10000,"savedAt":"2026-12-19T02:00:00+09:00"}""";

    private static final MigratedPaymentResult PAYMENT = MigratedPaymentResult.builder()
            .paymentId(PAYMENT_ID)
            .userId(USER_ID)
            .tenantId("001")
            .legacyOrgId("ORG_0001")
            .sourceSystemId("SYS_0001")
            .legacyPaymentId("701572")
            .sourcePassId("T00001572")
            .productName("정기권 365일(2시간)")
            .amount(40000)
            .closedAt(OffsetDateTime.parse("2026-04-23T17:05:15Z"))
            .closedAtPrecision("SECOND")
            .legacyMethod("CARD")
            .methodType("CARD")
            .refundCompletedAt(OffsetDateTime.parse("2026-05-01T15:00:00Z"))
            .refundCompletedAtPrecision("DATE")
            .refundAmount(10000)
            .savedAt(OffsetDateTime.parse("2026-12-18T17:00:00Z"))
            .build();

    @Autowired
    MockMvc mvc;

    @MockitoBean
    SaveMigratedPayment saveMigratedPayment;

    @MockitoBean
    FindMigratedPayments findMigratedPayments;

    @Test
    @DisplayName("API-PAY-15 요청을 기능에 넘기고 저장한 값을 명세의 필드와 한국 시각으로 답한다")
    void answersSaved() throws Exception {
        when(saveMigratedPayment.execute(any())).thenReturn(saved());

        mvc.perform(fromIntegration(save(BODY)))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"reflectRequestId":"%s","outcome":"SAVED","rejectReason":null,"paymentId":"%s",
                                 "firstReflectRequestId":null,"saved":%s}}
                        """.formatted(REQUEST_ID, PAYMENT_ID, SAVED), JsonCompareMode.STRICT));

        ArgumentCaptor<SaveMigratedPaymentCommand> captor = ArgumentCaptor.captor();
        verify(saveMigratedPayment).execute(captor.capture());
        SaveMigratedPaymentCommand command = captor.getValue();
        assertThat(command)
                .usingRecursiveComparison()
                .ignoringFields("closedAt", "refundCompletedAt")
                .isEqualTo(SaveMigratedPaymentCommand.builder()
                        .reflectRequestId(REQUEST_ID)
                        .userId(USER_ID)
                        .tenantId("001")
                        .legacyOrgId("ORG_0001")
                        .sourceSystemId("SYS_0001")
                        .legacyPaymentId("701572")
                        .sourcePassId("T00001572")
                        .productName("정기권 365일(2시간)")
                        .amount(40000)
                        .closedAtPrecision(TimePrecision.SECOND)
                        .legacyMethod("CARD")
                        .methodType("CARD")
                        .refundCompletedAtPrecision(TimePrecision.DATE)
                        .refundAmount(10000)
                        .build());
        assertThat(command.getClosedAt()).isAtSameInstantAs(PAYMENT.getClosedAt());
        assertThat(command.getRefundCompletedAt()).isEqualTo("2026-05-02T00:00:00+09:00");
    }

    @ParameterizedTest
    @EnumSource(MigratedPaymentRejectReason.class)
    @DisplayName("F-PAY-10 A2·E3·E4 연결은 처음 건의 번호와 값을, 최종 거절은 사유만 200으로 답한다")
    void answersLinkedAndRejected(MigratedPaymentRejectReason reason) throws Exception {
        when(saveMigratedPayment.execute(any()))
                .thenReturn(new SaveMigratedPaymentResult(
                        LINKED_ID, MigratedPaymentOutcome.LINKED, null, REQUEST_ID, PAYMENT))
                .thenReturn(
                        new SaveMigratedPaymentResult(REQUEST_ID, MigratedPaymentOutcome.REJECTED, reason, null, null));

        mvc.perform(fromIntegration(save(BODY)))
                .andExpect(status().isOk())
                .andExpect(content()
                        .json("""
                        {"data":{"reflectRequestId":"%s","outcome":"LINKED","rejectReason":null,"paymentId":"%s",
                                 "firstReflectRequestId":"%s","saved":%s}}
                        """.formatted(LINKED_ID, PAYMENT_ID, REQUEST_ID, SAVED), JsonCompareMode.STRICT));
        mvc.perform(fromIntegration(save(BODY)))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"reflectRequestId":"%s","outcome":"REJECTED","rejectReason":"%s",
                                 "paymentId":null,"firstReflectRequestId":null,"saved":null}}
                        """.formatted(REQUEST_ID, reason), JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "\"reflectRequestId\":\"0193d4e7-1da0-7fa4-a501-f4c7b1632701\"|\"reflectRequestId\":null",
                "\"reflectRequestId\":\"0193d4e7-1da0-7fa4-a501-f4c7b1632701\"|\"reflectRequestId\":\"R1\"",
                "\"userId\":\"0193d4e7-1da0-7fa4-a501-f4c7b1632005\"|\"userId\":\" \"",
                "\"userId\":\"0193d4e7-1da0-7fa4-a501-f4c7b1632005\"|\"userId\":\"01234567890123456789012345678901234567890\"",
                "\"tenantId\":\"001\"|\"tenantId\":null",
                "\"legacyOrgId\":\"ORG_0001\",|''",
                "\"legacyOrgId\":\"ORG_0001\"|\"legacyOrgId\":null",
                "\"legacyOrgId\":\"ORG_0001\"|\"legacyOrgId\":\"\"",
                "\"legacyOrgId\":\"ORG_0001\"|\"legacyOrgId\":\"org-0001\"",
                "\"legacyOrgId\":\"ORG_0001\"|\"legacyOrgId\":\"ORG_0123456789012345678901234567890123456\"",
                "\"sourceSystemId\":\"SYS_0001\"|\"sourceSystemId\":null",
                "\"sourceSystemId\":\"SYS_0001\"|\"sourceSystemId\":\"sys-0001\"",
                "\"legacyPaymentId\":\"701572\"|\"legacyPaymentId\":\"\"",
                "\"legacyPaymentId\":\"701572\"|\"legacyPaymentId\":701572",
                "\"sourcePassId\":\"T00001572\"|\"sourcePassId\":\"\"",
                "\"productName\":\"정기권 365일(2시간)\"|\"productName\":null",
                "\"amount\":40000|\"amount\":0",
                "\"amount\":40000|\"amount\":null",
                "\"amount\":40000|\"amount\":40000.5",
                "\"closedAt\":\"2026-04-24T02:05:15+09:00\"|\"closedAt\":null",
                "\"closedAt\":\"2026-04-24T02:05:15+09:00\"|\"closedAt\":\"2026-04-24\"",
                "\"closedAt\":\"2026-04-24T02:05:15+09:00\"|\"closedAt\":\"2026-04-24T02:05:15\"",
                // 숫자는 1970년부터의 초로 읽지 않는다
                "\"closedAt\":\"2026-04-24T02:05:15+09:00\"|\"closedAt\":1777000000",
                "\"closedAt\":\"2026-04-24T02:05:15+09:00\"|\"closedAt\":\"1777000000\"",
                "\"refundCompletedAt\":\"2026-05-02T00:00:00+09:00\"|\"refundCompletedAt\":1777648800",
                "\"closedAtPrecision\":\"SECOND\"|\"closedAtPrecision\":null",
                "\"closedAtPrecision\":\"SECOND\"|\"closedAtPrecision\":\"MINUTE\"",
                "\"legacyMethod\":\"CARD\"|\"legacyMethod\":\" \"",
                "\"methodType\":\"CARD\"|\"methodType\":\"카드\"",
                "\"methodType\":\"CARD\"|\"methodType\":null",
                // 정밀도가 DATE인데 한국 시간 0시가 아님
                "\"closedAtPrecision\":\"SECOND\"|\"closedAtPrecision\":\"DATE\"",
                "\"refundCompletedAt\":\"2026-05-02T00:00:00+09:00\"|\"refundCompletedAt\":\"2026-05-02T00:00:00Z\"",
                // 환불의 세 값이 일부만 있음
                "\"refundCompletedAt\":\"2026-05-02T00:00:00+09:00\"|\"refundCompletedAt\":null",
                "\"refundCompletedAtPrecision\":\"DATE\"|\"refundCompletedAtPrecision\":null",
                "\"refundAmount\":10000|\"refundAmount\":null",
                // 환불 금액이 0이거나 결제 금액보다 큼
                "\"refundAmount\":10000|\"refundAmount\":0",
                "\"refundAmount\":10000|\"refundAmount\":40001",
                // 환불한 날이 결제한 날보다 빠름
                "\"refundCompletedAt\":\"2026-05-02T00:00:00+09:00\"|\"refundCompletedAt\":\"2026-04-23T00:00:00+09:00\""
            })
    @DisplayName("API-PAY-15 필수값이 없거나 형식이 틀리거나 환불의 값이 맞지 않으면 400")
    void rejectsInvalidSave(String valid, String invalid) throws Exception {
        assertThat(BODY).contains(valid);
        rejected(fromIntegration(save(BODY.replace(valid, invalid))), 400, "PAY_INVALID_INPUT");
        verifyNoInteractions(saveMigratedPayment);
    }

    @ParameterizedTest
    @CsvSource({
        // 날짜까지만 있는 환불은 같은 날이면 0시여도 받는다
        "SECOND, 2026-04-24T00:00:00+09:00, DATE, 200",
        "SECOND, 2026-04-24T02:05:15+09:00, SECOND, 200",
        "SECOND, 2026-04-24T02:05:14+09:00, SECOND, 400"
    })
    @DisplayName("D-PAY-29 환불 시각은 결제 시각보다 빠를 수 없고, 날짜까지만 있으면 한국 날짜로 비교해 같은 날을 받는다")
    void comparesRefundTime(String precision, String refundedAt, String refundPrecision, int status) throws Exception {
        when(saveMigratedPayment.execute(any())).thenReturn(saved());
        String body = BODY.replace("\"closedAtPrecision\":\"SECOND\"", "\"closedAtPrecision\":\"" + precision + "\"")
                .replace("2026-05-02T00:00:00+09:00", refundedAt)
                .replace(
                        "\"refundCompletedAtPrecision\":\"DATE\"",
                        "\"refundCompletedAtPrecision\":\"" + refundPrecision + "\"");

        mvc.perform(fromIntegration(save(body))).andExpect(status().is(status));
    }

    @Test
    @DisplayName("API-PAY-15 환불 정보와 기존 이용권 번호는 비울 수 있고, 전액 환불과 날짜까지만 있는 결제를 받는다")
    void acceptsOptionalValues() throws Exception {
        when(saveMigratedPayment.execute(any())).thenReturn(saved());
        String withoutRefund = BODY.substring(0, BODY.indexOf("\"refundCompletedAt\""))
                        .stripTrailing()
                        .replaceAll(",$", "")
                + "}";

        for (String body : List.of(
                withoutRefund,
                BODY.replace("\"T00001572\"", "null"),
                BODY.replace("\"refundAmount\":10000", "\"refundAmount\":40000"),
                BODY.replace("2026-04-24T02:05:15+09:00", "2026-04-24T00:00:00+09:00")
                        .replace("\"SECOND\"", "\"DATE\""))) {
            mvc.perform(fromIntegration(save(body))).andExpect(status().isOk());
        }
    }

    @Test
    @DisplayName("API-PAY-15 Idempotency-Key가 없거나 반영 요청 번호와 다르면 400")
    void rejectsDifferentKey() throws Exception {
        MockHttpServletRequestBuilder withoutKey =
                post(SAVE).contentType(MediaType.APPLICATION_JSON).content(BODY);
        rejected(fromIntegration(withoutKey), 400, "PAY_IDEMPOTENCY_KEY_MISMATCH");
        rejected(
                fromIntegration(post(SAVE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY)
                        .header(ModutaHeaders.IDEMPOTENCY_KEY, LINKED_ID)),
                400,
                "PAY_IDEMPOTENCY_KEY_MISMATCH");
        verifyNoInteractions(saveMigratedPayment);
    }

    @ParameterizedTest
    @ValueSource(strings = {"002", "1"})
    @DisplayName("F-PAY-10 E1 본문의 지자체가 호출한 지역의 지자체와 다르면 403")
    void rejectsOtherTenant(String tenantId) throws Exception {
        rejected(
                fromIntegration(save(BODY.replace("\"tenantId\":\"001\"", "\"tenantId\":\"" + tenantId + "\""))),
                403,
                "PAY_TENANT_MISMATCH");
        rejected(fromIntegration(find(tenantId, "\"" + REQUEST_ID + "\"")), 403, "PAY_TENANT_MISMATCH");
        verifyNoInteractions(saveMigratedPayment, findMigratedPayments);
    }

    @Test
    @DisplayName("F-PAY-10 E2 내용이 다르면 409와 명세의 문구로 답한다")
    void answersConflict() throws Exception {
        when(saveMigratedPayment.execute(any()))
                .thenThrow(new BusinessException(PaymentErrorCode.PAY_MIGRATED_PAYMENT_CONFLICT));

        mvc.perform(fromIntegration(save(BODY)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAY_MIGRATED_PAYMENT_CONFLICT"))
                .andExpect(jsonPath("$.message").value("이미 저장한 내용과 다릅니다."));
    }

    @ParameterizedTest
    @EnumSource(
            value = ServiceModule.class,
            names = {"INTEGRATION", "TENANT"})
    @DisplayName("API-PAY-16 integration과 tenant에 같은 응답을 준다. 번호마다 한 줄씩 명세의 필드로 답하고 저장한 것이 없으면 '없음'이다")
    void answersResults(ServiceModule caller) throws Exception {
        when(findMigratedPayments.execute("001", List.of(REQUEST_ID, LINKED_ID)))
                .thenReturn(List.of(
                        new FindMigratedPaymentsResult(REQUEST_ID, MigratedPaymentOutcome.SAVED, PAYMENT),
                        new FindMigratedPaymentsResult(LINKED_ID, MigratedPaymentOutcome.NONE, null)));

        mvc.perform(find("001", "\"%s\",\"%s\"".formatted(REQUEST_ID, LINKED_ID))
                        .with(from(caller)))
                .andExpect(status().isOk())
                .andExpect(content()
                        .json("""
                        {"data":{"items":[
                          {"reflectRequestId":"%s","outcome":"SAVED","paymentId":"%s","saved":%s},
                          {"reflectRequestId":"%s","outcome":"NONE","paymentId":null,"saved":null}]}}
                        """.formatted(REQUEST_ID, PAYMENT_ID, SAVED, LINKED_ID), JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "null",
                "\"R1\"",
                "\"0193d4e7-1da0-7fa4-a501-f4c7b1632701\",\"0193d4e7-1da0-7fa4-a501-f4c7b1632701\""
            })
    @DisplayName("API-PAY-16 목록이 비었거나 번호의 형식이 틀리거나 겹치면 400")
    void rejectsInvalidFind(String ids) throws Exception {
        rejected(fromIntegration(find("001", ids)), 400, "PAY_INVALID_INPUT");
        verifyNoInteractions(findMigratedPayments);
    }

    @Test
    @DisplayName("API-PAY-16 본문에 지자체 번호나 목록이 없으면 400이고, 100개를 넘으면 명세의 코드로 답한다")
    void rejectsMissingValuesAndTooMany() throws Exception {
        rejected(
                fromIntegration(post(FIND)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenantId\":null,\"reflectRequestIds\":[\"" + REQUEST_ID + "\"]}")),
                400,
                "PAY_INVALID_INPUT");
        rejected(
                fromIntegration(post(FIND)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenantId\":\"001\",\"reflectRequestIds\":null}")),
                400,
                "PAY_INVALID_INPUT");
        verifyNoInteractions(findMigratedPayments);
        when(findMigratedPayments.execute(any(), any()))
                .thenThrow(new BusinessException(PaymentErrorCode.PAY_TOO_MANY_IDS));

        rejected(fromIntegration(find("001", "\"" + REQUEST_ID + "\"")), 400, "PAY_TOO_MANY_IDS");
    }

    @ParameterizedTest
    @EnumSource(
            value = ServiceModule.class,
            names = {"GATEWAY", "BILLING"})
    @DisplayName("API-PAY-15·16 integration과 tenant가 아닌 호출자는 403")
    void rejectsOtherCallers(ServiceModule caller) throws Exception {
        rejected(save(BODY).with(from(caller)), 403, "PAY_INTERNAL_FORBIDDEN");
        rejected(find("001", "\"" + REQUEST_ID + "\"").with(from(caller)), 403, "PAY_INTERNAL_FORBIDDEN");
        verifyNoInteractions(saveMigratedPayment, findMigratedPayments);
    }

    @Test
    @DisplayName("D-PAY-30 tenant는 조회만 부를 수 있고 API-PAY-15 저장은 403이다")
    void rejectsSaveFromTenant() throws Exception {
        rejected(save(BODY).with(from(ServiceModule.TENANT)), 403, "PAY_INTERNAL_FORBIDDEN");
        verifyNoInteractions(saveMigratedPayment);
    }

    @Test
    @DisplayName("D-PAY-30 API-PAY-16 tenant가 본문과 다른 지자체 번호를 헤더에 넣으면 403, 헤더를 빼면 400")
    void checksTenantHeaderFromTenant() throws Exception {
        String ids = "\"" + REQUEST_ID + "\"";
        rejected(find("002", ids).with(from(ServiceModule.TENANT)), 403, "PAY_TENANT_MISMATCH");
        rejected(find("001", ids).with(TrustedRequests.fromService(ServiceModule.TENANT)), 400, "PAY_INVALID_INPUT");
        verifyNoInteractions(findMigratedPayments);
    }

    @Test
    @DisplayName("API-PAY-15·16 내부 토큰이 없으면 401")
    void rejectsNoToken() throws Exception {
        rejected(save(BODY), 401, "PAY_INTERNAL_AUTH_REQUIRED");
        rejected(find("001", "\"" + REQUEST_ID + "\""), 401, "PAY_INTERNAL_AUTH_REQUIRED");
    }

    @Test
    @DisplayName("API-PAY-15·16 integration이 지자체 번호를 빠뜨리거나 형식을 틀리면 토큰을 찾지 못해 401")
    void rejectsIntegrationWithoutTenant() throws Exception {
        String ids = "\"" + REQUEST_ID + "\"";
        rejected(withTenantHeader(save(BODY), null), 401, "PAY_INTERNAL_AUTH_REQUIRED");
        rejected(withTenantHeader(find("001", ids), null), 401, "PAY_INTERNAL_AUTH_REQUIRED");
        rejected(withTenantHeader(find("001", ids), "1"), 401, "PAY_INTERNAL_AUTH_REQUIRED");
        verifyNoInteractions(saveMigratedPayment, findMigratedPayments);
    }

    /** integration의 맞는 토큰에 지자체 번호 헤더만 바꾼다. */
    private static MockHttpServletRequestBuilder withTenantHeader(
            MockHttpServletRequestBuilder request, @Nullable String tenantId) {
        return fromIntegration(request).with(sent -> {
            sent.removeHeader(ModutaHeaders.TENANT_ID);
            if (tenantId != null) {
                sent.addHeader(ModutaHeaders.TENANT_ID, tenantId);
            }
            return sent;
        });
    }

    private static SaveMigratedPaymentResult saved() {
        return new SaveMigratedPaymentResult(REQUEST_ID, MigratedPaymentOutcome.SAVED, null, null, PAYMENT);
    }

    private static MockHttpServletRequestBuilder save(String body) {
        return post(SAVE)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .header(ModutaHeaders.IDEMPOTENCY_KEY, REQUEST_ID);
    }

    private static MockHttpServletRequestBuilder find(String tenantId, String ids) {
        return post(FIND)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"tenantId\":\"%s\",\"reflectRequestIds\":[%s]}".formatted(tenantId, ids));
    }

    /** 지자체 001의 일로 부른다. 지역 서비스는 자기 지역이고, 중앙 서비스는 대상 지자체를 헤더에 넣는다. */
    private static TrustedRequests from(ServiceModule caller) {
        return caller.isRegional()
                ? TrustedRequests.fromService(caller, TENANT)
                : TrustedRequests.fromService(caller).tenant(TENANT);
    }

    private static MockHttpServletRequestBuilder fromIntegration(MockHttpServletRequestBuilder request) {
        return request.with(TrustedRequests.fromService(ServiceModule.INTEGRATION, TENANT));
    }

    private void rejected(MockHttpServletRequestBuilder request, int status, String code) throws Exception {
        mvc.perform(request)
                .andExpect(status().is(status))
                .andExpect(jsonPath("$.code").value(code));
    }
}
