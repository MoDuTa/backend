package com.moduta.rental.regional.api.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.rental.regional.api.internal.mapper.InternalFieldWorkApiMapperImpl;
import com.moduta.rental.regional.application.field.ApplyCenterIntake;
import com.moduta.rental.regional.application.field.ApplyFieldFault;
import com.moduta.rental.regional.application.field.ApplyRecoveryFailure;
import com.moduta.rental.regional.application.field.ApplyRepairCompletion;
import com.moduta.rental.regional.application.field.ApplyScan;
import com.moduta.rental.regional.application.field.dto.ApplyCenterIntakeResult;
import com.moduta.rental.regional.application.field.dto.ApplyFieldFaultResult;
import com.moduta.rental.regional.application.field.dto.ApplyRecoveryFailureResult;
import com.moduta.rental.regional.application.field.dto.ApplyRepairCompletionResult;
import com.moduta.rental.regional.application.field.dto.ApplyScanCommand;
import com.moduta.rental.regional.application.field.dto.ApplyScanResult;
import com.moduta.rental.regional.application.field.dto.ScanType;
import com.moduta.rental.regional.config.RentalConfig;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.time.OffsetDateTime;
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

@WebMvcTest(InternalFieldWorkController.class)
@ActiveProfiles("test")
@Import({RentalConfig.class, InternalFieldWorkApiMapperImpl.class})
class InternalFieldWorkControllerTest {

    private static final String BIKE = "/internal/rental/bikes/001-000123";

    /** API 명세서 3.7~3.11의 요청 예시 */
    private static final String SCAN = """
            {"scanId":"S1","scanType":"DOCK","taskId":"T1","taskTenantId":"001","stationId":"001-S1",\
            "scannedAt":"2026-12-19T10:00:00+09:00"}""";

    private static final String INTAKE = """
            {"intakeId":"I1","taskTenantId":"001","centerId":"C1","intakeAt":"2026-12-19T11:30:00+09:00"}""";
    private static final String FAILURE = """
            {"failureReportId":"F1","taskId":"T1","taskTenantId":"001","reportedAt":"2026-12-19T12:00:00+09:00"}""";
    private static final String FAULT = """
            {"scanId":"S1","taskId":"T1","taskTenantId":"001","faultContent":"뒷바퀴 펑크",\
            "foundAt":"2026-12-19T10:05:00+09:00"}""";
    private static final String REPAIR = """
            {"repairNo":"P1","bikeVersion":7}""";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ApplyScan applyScan;

    @MockitoBean
    ApplyCenterIntake applyCenterIntake;

    @MockitoBean
    ApplyRecoveryFailure applyRecoveryFailure;

    @MockitoBean
    ApplyFieldFault applyFieldFault;

    @MockitoBean
    ApplyRepairCompletion applyRepairCompletion;

    @Test
    @DisplayName("API-RNT-34 스캔을 기능에 넘기고, 거절이면 사유와 지금 상태를 200으로 답한다")
    void appliesScan() throws Exception {
        when(applyScan.execute(any()))
                .thenReturn(ApplyScanResult.builder()
                        .scanId("S1")
                        .rejectCode(RejectCode.STATION_NOT_OPERATING)
                        .usageStatus(UsageStatus.IN_TRANSIT)
                        .isInspection(false)
                        .stationStatus("PAUSED")
                        .build());

        assertBody(sendFromFieldOps("/scans", SCAN), """
                {"data":{"scanId":"S1","result":"REJECTED","rejectCode":"STATION_NOT_OPERATING","isFinal":true,
                 "usageStatus":"IN_TRANSIT","currentStationId":null,"isInspection":false,"isFirstDock":null,
                 "stationStatus":"PAUSED"}}
                """);

        ArgumentCaptor<ApplyScanCommand> command = ArgumentCaptor.captor();
        verify(applyScan).execute(command.capture());
        assertThat(command.getValue())
                .usingRecursiveComparison()
                .withEqualsForType(OffsetDateTime::isEqual, OffsetDateTime.class)
                .isEqualTo(ApplyScanCommand.builder()
                        .bikeNo("001-000123")
                        .scanId("S1")
                        .scanType(ScanType.DOCK)
                        .taskId("T1")
                        .stationId("001-S1")
                        .scannedAt(OffsetDateTime.parse("2026-12-19T10:00:00+09:00"))
                        .build());
    }

    @Test
    @DisplayName("API-RNT-35 정비센터 입고를 반영한 결과를 답한다")
    void appliesCenterIntake() throws Exception {
        when(applyCenterIntake.execute(any()))
                .thenReturn(new ApplyCenterIntakeResult("I1", null, UsageStatus.IN_REPAIR));

        assertBody(sendFromFieldOps("/center-intakes", INTAKE), """
                {"data":{"intakeId":"I1","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"IN_REPAIR"}}
                """);
    }

    @Test
    @DisplayName("API-RNT-36 회수 실패 신고를 반영한 결과를 답한다")
    void appliesRecoveryFailure() throws Exception {
        when(applyRecoveryFailure.execute(any()))
                .thenReturn(new ApplyRecoveryFailureResult("F1", null, UsageStatus.UNRECOVERED, "LOST", null, true));

        assertBody(sendFromFieldOps("/recovery-failures", FAILURE), """
                {"data":{"failureReportId":"F1","result":"APPLIED","rejectCode":null,"isFinal":true,
                 "usageStatus":"UNRECOVERED","unrecoveredReason":"LOST","currentStationId":null,"isLongUnrecovered":true}}
                """);
    }

    @Test
    @DisplayName("API-RNT-37 고장 발견을 반영하면 점검을 요청했다고 지정 순번과 함께 답한다")
    void appliesFieldFault() throws Exception {
        when(applyFieldFault.execute(any())).thenReturn(new ApplyFieldFaultResult("S1", null, 4L));

        assertBody(sendFromFieldOps("/field-faults", FAULT), """
                {"data":{"scanId":"S1","result":"INSPECTION_REQUESTED","rejectCode":null,"isFinal":true,"setSeq":4}}
                """);
    }

    @ParameterizedTest
    @CsvSource({"KEY_PENDING,true,false", "NOT_IN_MAINTENANCE,false,true"})
    @DisplayName("API-RNT-38 센터 정비 완료의 거절은 다시 부를 수 있는지를 isFinal로 알린다")
    void appliesRepairCompletion(RejectCode rejectCode, boolean isRetryable, boolean isFinal) throws Exception {
        when(applyRepairCompletion.execute(any()))
                .thenReturn(new ApplyRepairCompletionResult("P1", rejectCode, isRetryable, UsageStatus.IN_REPAIR, 6L));

        assertBody(send("/repair-completions", REPAIR, ServiceModule.BIKE), """
                {"data":{"repairNo":"P1","result":"REJECTED","rejectCode":"%s","isFinal":%s,
                 "usageStatus":"IN_REPAIR","copyBikeVersion":6}}
                """.formatted(rejectCode, isFinal));
    }

    @Test
    @DisplayName("API-RNT-34 같은 스캔 고유값인데 내용이 다르면 409다")
    void answersConflict() throws Exception {
        when(applyScan.execute(any())).thenThrow(new BusinessException(RentalErrorCode.RNT_REQUEST_CONFLICT));

        sendFromFieldOps("/scans", SCAN)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RNT_REQUEST_CONFLICT"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "\"scanId\":\"S1\",|",
                "\"S1\"|\"12345678901234567890123456789012345678901\"",
                "\"DOCK\"|\"PARK\"",
                "\"scanType\":\"DOCK\",|",
                "\"stationId\":\"001-S1\",|",
                "\"DOCK\"|\"CENTER_LOAD\"",
                "\"DOCK\"|\"CENTER_UNLOAD\"",
                "\"taskTenantId\":\"001\",|",
                "2026-12-19T10:00:00+09:00|2026-12-19 10:00"
            })
    @DisplayName("API-RNT-34 값이 빠지거나 형식이 틀리면 400이다. 수거·거치에는 대여소, 센터 상차·하차에는 정비센터가 있어야 한다")
    void rejectsInvalidScan(String change) throws Exception {
        String[] pair = change.split("\\|", -1);
        assertThat(SCAN).contains(pair[0]);

        assertInvalid(sendFromFieldOps("/scans", SCAN.replace(pair[0], pair[1])));
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "/scans|\"stationId\":\"001-S1\"|\"stationId\":\" \"",
                "/scans|\"DOCK\",\"taskId\":\"T1\",\"taskTenantId\":\"001\",\"stationId\":\"001-S1\"|\"CENTER_LOAD\",\"taskTenantId\":\"001\",\"centerId\":\" \"",
                "/scans|\"DOCK\",\"taskId\":\"T1\",\"taskTenantId\":\"001\",\"stationId\":\"001-S1\"|\"CENTER_UNLOAD\",\"taskTenantId\":\"001\",\"centerId\":\"\\t\"",
                "/scans|\"taskId\":\"T1\"|\"taskId\":\" \"",
                "/field-faults|\"taskId\":\"T1\"|\"taskId\":\" \"",
                "/scans|\"stationId\":\"001-S1\"|\"stationId\":\"\\u3000\"",
                "/scans|\"DOCK\",\"taskId\":\"T1\",\"taskTenantId\":\"001\",\"stationId\":\"001-S1\"|\"CENTER_LOAD\",\"taskTenantId\":\"001\",\"centerId\":\"\\u3000\"",
                "/scans|\"taskId\":\"T1\"|\"taskId\":\"\\u2003\"",
                "/field-faults|\"taskId\":\"T1\"|\"taskId\":\"\\u3000\""
            })
    @DisplayName("API-RNT-34·37 대여소, 정비센터, 작업 번호가 전각 공백까지 공백뿐이면 400이고 반영하지 않는다")
    void rejectsBlank(String path, String from, String to) throws Exception {
        String body = path.equals("/scans") ? SCAN : FAULT;
        assertThat(body).contains(from);

        assertInvalid(sendFromFieldOps(path, body.replace(from, to)));
    }

    @Test
    @DisplayName("API-RNT-34 수거에 대여소가 없으면 400이다")
    void requiresCollectStation() throws Exception {
        assertInvalid(
                sendFromFieldOps("/scans", SCAN.replace("DOCK", "COLLECT").replace("\"stationId\":\"001-S1\",", "")));
    }

    @Test
    @DisplayName("API-RNT-34 회수에는 대여소가 없어도 되고, 작업 없이 한 스캔은 작업 번호를 보내지 않아도 된다")
    void acceptsRecoverWithoutPlace() throws Exception {
        when(applyScan.execute(any()))
                .thenReturn(ApplyScanResult.builder().scanId("S1").build());

        sendFromFieldOps("/scans", """
                {"scanId":"S1","scanType":"RECOVER","taskTenantId":"001","scannedAt":"2026-12-19T10:00:00+09:00"}""").andExpect(status().isOk());
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "/center-intakes|{\"intakeId\":\"I1\",\"taskTenantId\":\"001\",\"intakeAt\":\"2026-12-19T11:30:00+09:00\"}",
                "/recovery-failures|{\"failureReportId\":\"F1\",\"taskTenantId\":\"001\",\"reportedAt\":\"2026-12-19T12:00:00+09:00\"}",
                "/field-faults|{\"scanId\":\"S1\",\"taskTenantId\":\"001\",\"faultContent\":\" \",\"foundAt\":\"2026-12-19T10:05:00+09:00\"}",
                "/field-faults|{\"scanId\":\"S1\",\"taskTenantId\":\"001\",\"faultContent\":\"펑크\"}"
            })
    @DisplayName("API-RNT-35·36·37 필요한 값이 없으면 400이다")
    void rejectsInvalidBody(String path, String body) throws Exception {
        assertInvalid(sendFromFieldOps(path, body));
    }

    @Test
    @DisplayName("API-RNT-37·38 고장 내용이 500자를 넘거나 자전거 버전이 1보다 작거나 자전거 번호의 형식이 틀리면 400이다")
    void rejectsOutOfRange() throws Exception {
        assertInvalid(sendFromFieldOps("/field-faults", FAULT.replace("뒷바퀴 펑크", "가".repeat(501))));
        assertInvalid(send("/repair-completions", REPAIR.replace("7", "0"), ServiceModule.BIKE));
        assertInvalid(mvc.perform(post("/internal/rental/bikes/001-12/scans")
                .with(TrustedRequests.fromService(ServiceModule.FIELD_OPS, TestNumbers.SEOUL))
                .contentType(MediaType.APPLICATION_JSON)
                .content(SCAN)));
    }

    @Test
    @DisplayName("API 명세서 1.2 현장 작업은 field-ops만, 센터 정비 완료는 bike만 부를 수 있다")
    void rejectsOtherCallers() throws Exception {
        for (String path : new String[] {"/scans", "/center-intakes", "/recovery-failures", "/field-faults"}) {
            assertDenied(send(path, SCAN, ServiceModule.BIKE));
        }
        assertDenied(send("/repair-completions", REPAIR, ServiceModule.FIELD_OPS));
        mvc.perform(post(BIKE + "/scans")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(SCAN))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("RNT_INTERNAL_AUTH_REQUIRED"));
    }

    @ParameterizedTest
    @CsvSource({"/scans", "/center-intakes", "/recovery-failures", "/field-faults"})
    @DisplayName("API-RNT-34~37 작업 지자체가 이 지역과 다르면 반영하지 않고 403이다")
    void rejectsOtherTenantTask(String path) throws Exception {
        String body = switch (path) {
            case "/scans" -> SCAN;
            case "/center-intakes" -> INTAKE;
            case "/recovery-failures" -> FAILURE;
            default -> FAULT;
        };

        sendFromFieldOps(path, body.replace("\"taskTenantId\":\"001\"", "\"taskTenantId\":\"002\""))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RNT_TENANT_MISMATCH"));
        verifyNoInteractions(applyScan, applyCenterIntake, applyRecoveryFailure, applyFieldFault);
    }

    private void assertInvalid(ResultActions response) throws Exception {
        response.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("RNT_INVALID_REQUEST"));
        verifyNoInteractions(
                applyScan, applyCenterIntake, applyRecoveryFailure, applyFieldFault, applyRepairCompletion);
    }

    private static void assertDenied(ResultActions response) throws Exception {
        response.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("RNT_ACCESS_DENIED"));
    }

    private static void assertBody(ResultActions response, String expected) throws Exception {
        response.andExpect(status().isOk()).andExpect(content().json(expected, JsonCompareMode.STRICT));
    }

    private ResultActions sendFromFieldOps(String path, String body) throws Exception {
        return send(path, body, ServiceModule.FIELD_OPS);
    }

    private ResultActions send(String path, String body, ServiceModule caller) throws Exception {
        return mvc.perform(post(BIKE + path)
                .with(TrustedRequests.fromService(caller, TestNumbers.SEOUL))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }
}
