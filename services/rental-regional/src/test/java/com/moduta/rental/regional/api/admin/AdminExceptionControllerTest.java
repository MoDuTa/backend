package com.moduta.rental.regional.api.admin;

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

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.rental.regional.api.admin.mapper.AdminExceptionApiMapperImpl;
import com.moduta.rental.regional.api.central.CentralExceptionController;
import com.moduta.rental.regional.application.anomaly.CloseAnomaly;
import com.moduta.rental.regional.application.anomaly.ConfirmPendingFee;
import com.moduta.rental.regional.application.anomaly.ListExceptions;
import com.moduta.rental.regional.application.anomaly.dto.CloseAnomalyCommand;
import com.moduta.rental.regional.application.anomaly.dto.CloseAnomalyResult;
import com.moduta.rental.regional.application.anomaly.dto.ConfirmPendingFeeCommand;
import com.moduta.rental.regional.application.anomaly.dto.ListExceptionsCommand;
import com.moduta.rental.regional.application.anomaly.dto.ListExceptionsResult;
import com.moduta.rental.regional.config.RentalConfig;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.anomaly.AnomalyType;
import com.moduta.rental.regional.domain.anomaly.ExceptionItem;
import com.moduta.rental.regional.domain.anomaly.ExceptionKind;
import com.moduta.rental.regional.domain.anomaly.ExceptionStatus;
import com.moduta.rental.regional.domain.rental.FirstFee;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest({AdminExceptionController.class, CentralExceptionController.class})
@ActiveProfiles("test")
@Import({RentalConfig.class, AdminExceptionApiMapperImpl.class})
class AdminExceptionControllerTest {

    private static final String ADMIN = "0193d4e7-1da0-7fa4-a501-f4c7b1632060";
    private static final String RENTAL = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String FEE_ANOMALY = "0193d4e7-1da0-7fa4-a501-f4c7b1632050";
    private static final String ANOMALY = "0193d4e7-1da0-7fa4-a501-f4c7b1632051";
    private static final String POLICY = "0193d4e7-1da0-7fa4-a501-f4c7b1632070";
    private static final String CLOSURES = "/anomalies/" + ANOMALY + "/closures";
    private static final String FEE_CONFIRMATIONS = "/anomalies/" + FEE_ANOMALY + "/fee-confirmations";
    private static final String POLICY_BODY = "{\"policyVersion\":\"" + POLICY + "\"}";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ListExceptions listExceptions;

    @MockitoBean
    CloseAnomaly closeAnomaly;

    @MockitoBean
    ConfirmPendingFee confirmPendingFee;

    @ParameterizedTest
    @CsvSource({"admin,false", "central,true"})
    @DisplayName("API-RNT-18 조건을 넘기고 명세의 예시대로 답한다. 중앙 경로면 중앙 MASTER로 넘긴다")
    void lists(String zone, boolean isCentralMaster) throws Exception {
        ExceptionItem item = ExceptionItem.builder()
                .kind(ExceptionKind.ANOMALY)
                .exceptionId(FEE_ANOMALY)
                .anomalyType(AnomalyType.NO_FEE_ITEMS)
                .bikeNo("001-000123")
                .relatedId(RENTAL)
                .evidence(Map.of("startedAt", "2026-12-19T14:00:12+09:00", "endedAt", "2026-12-19T15:20:40+09:00"))
                .status(ExceptionStatus.OPEN)
                .occurredAt(OffsetDateTime.parse("2026-12-19T06:20:45Z"))
                .build();
        when(listExceptions.execute(any())).thenReturn(new ListExceptionsResult(List.of(item), null, 1));

        send(
                        zone,
                        get("/" + zone + "/rental/exceptions")
                                .queryParam("kind", "ANOMALY")
                                .queryParam("anomalyType", "NO_FEE_ITEMS")
                                .queryParam("status", "CLOSED")
                                .queryParam("from", "2026-12-18")
                                .queryParam("to", "2026-12-19")
                                .queryParam("cursor", "C")
                                .queryParam("size", "1"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":[{"kind":"ANOMALY","exceptionId":"0193d4e7-1da0-7fa4-a501-f4c7b1632050",
                          "anomalyType":"NO_FEE_ITEMS","bikeNo":"001-000123","stationId":null,
                          "relatedId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
                          "evidence":{"startedAt":"2026-12-19T14:00:12+09:00","endedAt":"2026-12-19T15:20:40+09:00"},
                          "status":"OPEN","occurredAt":"2026-12-19T15:20:45+09:00","closedBy":null,"closedAt":null,
                          "nextAction":"CONFIRM_FEE"}],
                         "page":{"nextCursor":null,"size":1}}
                        """, JsonCompareMode.STRICT));

        ArgumentCaptor<ListExceptionsCommand> command = ArgumentCaptor.captor();
        verify(listExceptions).execute(command.capture());
        assertThat(command.getValue().isCentralMaster()).isEqualTo(isCentralMaster);
        assertThat(command.getValue().getKind()).isEqualTo(ExceptionKind.ANOMALY);
        assertThat(command.getValue().getAnomalyType()).isEqualTo(AnomalyType.NO_FEE_ITEMS);
        assertThat(command.getValue().getStatus()).isEqualTo(ExceptionStatus.CLOSED);
        assertThat(command.getValue().getFrom()).isEqualTo(LocalDate.parse("2026-12-18"));
        assertThat(command.getValue().getTo()).isEqualTo(LocalDate.parse("2026-12-19"));
        assertThat(command.getValue().getCursor()).isEqualTo("C");
        assertThat(command.getValue().getSize()).isEqualTo(1);
    }

    @Test
    @DisplayName("API-RNT-18 조건을 보내지 않으면 처리 전인 건을 20개씩 읽고, 이관 요청은 이상 건의 값을 null로 준다")
    void usesDefaults() throws Exception {
        ExceptionItem item = ExceptionItem.builder()
                .kind(ExceptionKind.ESCALATED_REQUEST)
                .exceptionId(RENTAL)
                .bikeNo("001-000123")
                .stationId("001-S1")
                .status(ExceptionStatus.OPEN)
                .occurredAt(OffsetDateTime.parse("2026-12-19T06:20:45Z"))
                .build();
        when(listExceptions.execute(any())).thenReturn(new ListExceptionsResult(List.of(item), null, 20));

        send("admin", get("/admin/rental/exceptions"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":[{"kind":"ESCALATED_REQUEST","exceptionId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
                          "anomalyType":null,"bikeNo":"001-000123","stationId":"001-S1","relatedId":null,
                          "evidence":null,"status":"OPEN","occurredAt":"2026-12-19T15:20:45+09:00","closedBy":null,
                          "closedAt":null,"nextAction":"DECIDE_REQUEST"}],
                         "page":{"nextCursor":null,"size":20}}
                        """, JsonCompareMode.STRICT));

        ArgumentCaptor<ListExceptionsCommand> command = ArgumentCaptor.captor();
        verify(listExceptions).execute(command.capture());
        assertThat(command.getValue().getStatus()).isEqualTo(ExceptionStatus.OPEN);
        assertThat(command.getValue().getKind()).isNull();
        assertThat(command.getValue().getSize()).isEqualTo(20);
    }

    @ParameterizedTest
    @ValueSource(strings = {"kind=OTHER", "anomalyType=OTHER", "status=OTHER", "from=2026-13-01", "size=0", "size=101"})
    @DisplayName("API-RNT-18 값이 틀린 조건은 400으로 답한다")
    void rejectsConditions(String condition) throws Exception {
        for (String zone : new String[] {"admin", "central"}) {
            send(zone, get("/" + zone + "/rental/exceptions?" + condition))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("RNT_INVALID_REQUEST"));
        }
        verifyNoInteractions(listExceptions);
    }

    @ParameterizedTest
    @CsvSource({"admin,false", "central,true"})
    @DisplayName("API-RNT-19 처리자와 메모를 넘기고 명세의 예시대로 답한다")
    void closes(String zone, boolean isCentralMaster) throws Exception {
        when(closeAnomaly.execute(any()))
                .thenReturn(new CloseAnomalyResult(
                        ANOMALY, ExceptionStatus.CLOSED, ADMIN, OffsetDateTime.parse("2026-12-19T07:00:00Z")));

        send(zone, body(zone, CLOSURES, "{\"memo\":\"현장 확인함\"}"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"anomalyId":"0193d4e7-1da0-7fa4-a501-f4c7b1632051","status":"CLOSED",
                         "closedBy":"0193d4e7-1da0-7fa4-a501-f4c7b1632060","closedAt":"2026-12-19T16:00:00+09:00"}}
                        """, JsonCompareMode.STRICT));

        ArgumentCaptor<CloseAnomalyCommand> command = ArgumentCaptor.captor();
        verify(closeAnomaly).execute(command.capture());
        assertThat(command.getValue().getAnomalyId()).isEqualTo(ANOMALY);
        assertThat(command.getValue().getAdminId()).isEqualTo(ADMIN);
        assertThat(command.getValue().getMemo()).isEqualTo("현장 확인함");
        assertThat(command.getValue().isCentralMaster()).isEqualTo(isCentralMaster);
    }

    @Test
    @DisplayName("API-RNT-19 메모는 보내지 않아도 되고 500자를 넘으면 400으로 답한다")
    void checksMemo() throws Exception {
        when(closeAnomaly.execute(any()))
                .thenReturn(new CloseAnomalyResult(
                        ANOMALY, ExceptionStatus.CLOSED, ADMIN, OffsetDateTime.parse("2026-12-19T07:00:00Z")));

        send("admin", body("admin", CLOSURES, "{}")).andExpect(status().isOk());
        send("admin", body("admin", CLOSURES, "{\"memo\":\"" + "가".repeat(500) + "\"}"))
                .andExpect(status().isOk());
        send("admin", body("admin", CLOSURES, "{\"memo\":\"" + "가".repeat(501) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RNT_INVALID_REQUEST"));
    }

    @ParameterizedTest
    @CsvSource({
        "RNT_ACCESS_DENIED,403",
        "RNT_ANOMALY_NOT_FOUND,404",
        "RNT_ANOMALY_ALREADY_CLOSED,409",
        "RNT_ANOMALY_NOT_CLOSABLE,409"
    })
    @DisplayName("API-RNT-19 거절은 명세의 HTTP 상태와 코드로 답한다")
    void answersCloseRejection(RentalErrorCode code, int httpStatus) throws Exception {
        when(closeAnomaly.execute(any())).thenThrow(new BusinessException(code));

        send("admin", body("admin", CLOSURES, "{}"))
                .andExpect(status().is(httpStatus))
                .andExpect(jsonPath("$.code").value(code.name()));
    }

    @ParameterizedTest
    @CsvSource({"admin,false", "central,true"})
    @DisplayName("API-RNT-20 처리자와 버전을 넘기고 명세의 예시대로 답한다")
    void confirmsFee(String zone, boolean isCentralMaster) throws Exception {
        when(confirmPendingFee.execute(any()))
                .thenReturn(new FirstFee(RENTAL, POLICY, 1000, OffsetDateTime.parse("2026-12-19T07:05:00Z")));

        send(zone, body(zone, FEE_CONFIRMATIONS, POLICY_BODY))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"rentalId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
                         "policyVersion":"0193d4e7-1da0-7fa4-a501-f4c7b1632070","feeRevision":1,"feeAmount":1000,
                         "confirmedAt":"2026-12-19T16:05:00+09:00"}}
                        """, JsonCompareMode.STRICT));

        ArgumentCaptor<ConfirmPendingFeeCommand> command = ArgumentCaptor.captor();
        verify(confirmPendingFee).execute(command.capture());
        assertThat(command.getValue().getAnomalyId()).isEqualTo(FEE_ANOMALY);
        assertThat(command.getValue().getAdminId()).isEqualTo(ADMIN);
        assertThat(command.getValue().getPolicyVersion()).isEqualTo(POLICY);
        assertThat(command.getValue().isCentralMaster()).isEqualTo(isCentralMaster);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"policyVersion\":null}", "{\"policyVersion\":\" \"}"})
    @DisplayName("API-RNT-20 정책 버전이 없으면 400으로 답한다")
    void rejectsMissingVersion(String body) throws Exception {
        send("admin", body("admin", FEE_CONFIRMATIONS, body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RNT_INVALID_REQUEST"));
        verifyNoInteractions(confirmPendingFee);
    }

    @ParameterizedTest
    @CsvSource({"RNT_ACCESS_DENIED,403", "RNT_ANOMALY_NOT_FOUND,404", "RNT_POLICY_VERSION_INVALID,409"})
    @DisplayName("API-RNT-20 거절은 명세의 HTTP 상태와 코드로 답한다")
    void answersConfirmRejection(RentalErrorCode code, int httpStatus) throws Exception {
        when(confirmPendingFee.execute(any())).thenThrow(new BusinessException(code));

        send("admin", body("admin", FEE_CONFIRMATIONS, POLICY_BODY))
                .andExpect(status().is(httpStatus))
                .andExpect(jsonPath("$.code").value(code.name()));
    }

    @Test
    @DisplayName("R-RNT-13 다른 지자체의 관리자는 세 API 모두 403으로 거절한다")
    void rejectsOtherTenantAdmin() throws Exception {
        for (MockHttpServletRequestBuilder request : List.of(
                get("/admin/rental/exceptions"),
                body("admin", CLOSURES, "{}"),
                body("admin", FEE_CONFIRMATIONS, POLICY_BODY))) {
            mvc.perform(request.with(TrustedRequests.fromGateway()
                            .tenant(TestNumbers.SEOUL)
                            .user(UserRole.TENANT_MASTER, ADMIN)
                            .userTenant(TestNumbers.DAEJEON)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("RNT_ACCESS_DENIED"));
        }
        verifyNoInteractions(listExceptions, closeAnomaly, confirmPendingFee);
    }

    private static MockHttpServletRequestBuilder body(String zone, String path, String body) {
        return post("/" + zone + "/rental" + path)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private ResultActions send(String zone, MockHttpServletRequestBuilder request) throws Exception {
        TrustedRequests user = TrustedRequests.fromGateway().tenant(TestNumbers.SEOUL);
        if (zone.equals("admin")) {
            user.user(UserRole.TENANT_MASTER, ADMIN).userTenant(TestNumbers.SEOUL);
        } else {
            user.user(UserRole.CENTRAL_MASTER, ADMIN);
        }
        return mvc.perform(request.with(user));
    }
}
