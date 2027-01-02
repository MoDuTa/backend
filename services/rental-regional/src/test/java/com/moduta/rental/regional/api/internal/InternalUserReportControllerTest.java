package com.moduta.rental.regional.api.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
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
import com.moduta.rental.regional.api.internal.mapper.InternalUserReportApiMapperImpl;
import com.moduta.rental.regional.application.report.ApplyReturnFailReport;
import com.moduta.rental.regional.application.report.ApplyTheftReport;
import com.moduta.rental.regional.application.report.ApplyUnlockFailReport;
import com.moduta.rental.regional.application.report.ResolveUserReport;
import com.moduta.rental.regional.application.report.dto.ApplyReturnFailReportCommand;
import com.moduta.rental.regional.application.report.dto.ApplySiteCheckResult.BikeState;
import com.moduta.rental.regional.application.report.dto.ApplyTheftReportCommand;
import com.moduta.rental.regional.application.report.dto.ApplyTheftReportResult;
import com.moduta.rental.regional.application.report.dto.ApplyUnlockFailReportCommand;
import com.moduta.rental.regional.application.report.dto.ApplyUnlockFailReportCommand.UnlockPath;
import com.moduta.rental.regional.application.report.dto.RentalChange.FeeState;
import com.moduta.rental.regional.application.report.dto.RentalChange.RentalState;
import com.moduta.rental.regional.application.report.dto.ReportIntakeResult;
import com.moduta.rental.regional.application.report.dto.ResolveUserReportCommand;
import com.moduta.rental.regional.application.report.dto.ResolveUserReportResult;
import com.moduta.rental.regional.config.RentalConfig;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.device.Position;
import com.moduta.rental.regional.domain.permit.SignedText;
import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.rental.RentalStatus;
import com.moduta.rental.regional.domain.report.Resolution;
import com.moduta.rental.regional.domain.report.UserReport.TargetType;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;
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

@WebMvcTest(InternalUserReportController.class)
@ActiveProfiles("test")
@Import({RentalConfig.class, InternalUserReportApiMapperImpl.class})
class InternalUserReportControllerTest {

    private static final String UNLOCK = "/user-reports/unlock-failures";
    private static final String RETURN = "/user-reports/return-failures";
    private static final String RESOLUTION = "/user-reports/P1/resolutions";
    private static final String THEFT = "/theft-reports";

    /** API 명세서 3.1~3.4의 요청 예시에서 번호만 줄였다. 선택 항목도 채웠다. */
    private static final String UNLOCK_BODY = """
            {"reportId":"P1","reporterId":"U1","reportedAt":"2026-12-19T14:02:00+09:00","targetType":"RENT_REQUEST",\
            "rentRequestId":"001-R1","unlockPath":"BACKUP","content":"안 열려요","latitude":37.5665,"longitude":126.978}""";

    private static final String RETURN_BODY = """
            {"reportId":"P1","reporterId":"U1","reportedAt":"2026-12-19T15:25:00+09:00","rentalId":"001-R1",\
            "lockedStationId":"001-S2","latitude":37.5665,"longitude":126.978,\
            "sessionEndEvidence":{"signedPayload":"cA==","signature":"cw=="},"content":"안 돼요"}""";
    private static final String RESOLUTION_BODY = """
            {"decisionId":"D1","resolution":"RETURN_FIX","returnStationId":"001-S2",\
            "checkedAt":"2026-12-19T15:30:00+09:00","handlerId":"A1"}""";
    private static final String THEFT_BODY = """
            {"reportId":"P1","rentalId":"001-R1","reporterId":"U1","reportedAt":"2026-12-19T14:50:00+09:00"}""";

    private static final Position POSITION = new Position(new BigDecimal("37.5665"), new BigDecimal("126.978"));

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ApplyUnlockFailReport applyUnlockFailReport;

    @MockitoBean
    ApplyReturnFailReport applyReturnFailReport;

    @MockitoBean
    ResolveUserReport resolveUserReport;

    @MockitoBean
    ApplyTheftReport applyTheftReport;

    @Test
    @DisplayName("API-RNT-28 신고를 기능에 넘기고 명세의 예시대로 답한다")
    void appliesUnlockFailReport() throws Exception {
        when(applyUnlockFailReport.execute(any()))
                .thenReturn(new ReportIntakeResult(
                        "P1", ReportIntakeResult.Outcome.SLOT_RELEASED, null, null, "001-000123", false, false, false));

        assertBody(send(UNLOCK, UNLOCK_BODY), """
                {"data":{"reportId":"P1","result":"SLOT_RELEASED","rejectCode":null,"bikeNo":"001-000123","isFinal":true,
                 "existingReportId":null,"canRentOther":true,"isTheftHold":false,"isReleaseLimited":false,
                 "isRidingAtReport":false}}
                """);

        ArgumentCaptor<ApplyUnlockFailReportCommand> command = ArgumentCaptor.captor();
        verify(applyUnlockFailReport).execute(command.capture());
        assertSame(
                command.getValue(),
                ApplyUnlockFailReportCommand.builder()
                        .reportId("P1")
                        .reporterId("U1")
                        .reportedAt(OffsetDateTime.parse("2026-12-19T14:02:00+09:00"))
                        .targetType(TargetType.RENT_REQUEST)
                        .rentRequestId("001-R1")
                        .unlockPath(UnlockPath.BACKUP)
                        .content("안 열려요")
                        .position(POSITION)
                        .build());
    }

    @Test
    @DisplayName("API-RNT-28 한도에 걸린 신고, 처리 전 신고가 있는 대상, 거절을 구분해 답한다")
    void answersOtherUnlockFailResults() throws Exception {
        when(applyUnlockFailReport.execute(any()))
                .thenReturn(
                        new ReportIntakeResult(
                                "P1", ReportIntakeResult.Outcome.RECEIVED_ONLY, null, null, "B", false, true, false),
                        new ReportIntakeResult(
                                "P1", ReportIntakeResult.Outcome.ALREADY_PENDING, null, "P0", "B", true, false, true),
                        new ReportIntakeResult(
                                "P1",
                                ReportIntakeResult.Outcome.REJECTED,
                                RejectCode.TARGET_NOT_FOUND,
                                null,
                                null,
                                false,
                                false,
                                false));

        assertBody(send(UNLOCK, UNLOCK_BODY), """
                {"data":{"reportId":"P1","result":"RECEIVED_ONLY","rejectCode":null,"bikeNo":"B","isFinal":true,
                 "existingReportId":null,"canRentOther":false,"isTheftHold":false,"isReleaseLimited":true,
                 "isRidingAtReport":false}}
                """);
        assertBody(send(UNLOCK, UNLOCK_BODY), """
                {"data":{"reportId":"P1","result":"ALREADY_PENDING","rejectCode":null,"bikeNo":"B","isFinal":true,
                 "existingReportId":"P0","canRentOther":false,"isTheftHold":true,"isReleaseLimited":false,
                 "isRidingAtReport":true}}
                """);
        assertBody(send(UNLOCK, UNLOCK_BODY), """
                {"data":{"reportId":"P1","result":"REJECTED","rejectCode":"TARGET_NOT_FOUND","bikeNo":null,"isFinal":true,
                 "existingReportId":null,"canRentOther":false,"isTheftHold":false,"isReleaseLimited":false,
                 "isRidingAtReport":false}}
                """);
    }

    @Test
    @DisplayName("API-RNT-28 report가 보내는 최소 요청을 받고, 대상에 맞지 않는 번호가 함께 와도 거절하지 않는다")
    void acceptsMinimalUnlockFailReport() throws Exception {
        when(applyUnlockFailReport.execute(any()))
                .thenReturn(new ReportIntakeResult(
                        "P1", ReportIntakeResult.Outcome.THEFT_HOLD, null, null, "B", true, false, true));

        send(UNLOCK, """
                {"reportId":"P1","reporterId":"U1","reportedAt":"2026-12-19T14:02+09:00","targetType":"RENTAL",
                 "rentalId":"001-R1","rentRequestId":"001-R0"}
                """).andExpect(status().isOk());

        ArgumentCaptor<ApplyUnlockFailReportCommand> command = ArgumentCaptor.captor();
        verify(applyUnlockFailReport).execute(command.capture());
        assertThat(command.getValue().targetId()).isEqualTo("001-R1");
        assertThat(command.getValue().getPosition()).isNull();
    }

    @Test
    @DisplayName("API-RNT-29 신고를 기능에 넘기고 명세의 예시대로 답한다")
    void appliesReturnFailReport() throws Exception {
        when(applyReturnFailReport.execute(any()))
                .thenReturn(new ReportIntakeResult(
                        "P1", ReportIntakeResult.Outcome.THEFT_HOLD, null, null, "001-000123", true, false, true));

        assertBody(send(RETURN, RETURN_BODY), """
                {"data":{"reportId":"P1","result":"THEFT_HOLD","rejectCode":null,"bikeNo":"001-000123","isFinal":true,
                 "existingReportId":null,"isTheftHold":true,"isRidingAtReport":true}}
                """);

        ArgumentCaptor<ApplyReturnFailReportCommand> command = ArgumentCaptor.captor();
        verify(applyReturnFailReport).execute(command.capture());
        assertSame(
                command.getValue(),
                ApplyReturnFailReportCommand.builder()
                        .reportId("P1")
                        .reporterId("U1")
                        .reportedAt(OffsetDateTime.parse("2026-12-19T15:25:00+09:00"))
                        .rentalId("001-R1")
                        .lockedStationId("001-S2")
                        .position(POSITION)
                        .sessionEndEvidence(new SignedText("cA==", "cw=="))
                        .content("안 돼요")
                        .build());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"signedPayload\":\"%%\"}", "{\"signedPayload\":\"\",\"signature\":\" \"}"})
    @DisplayName("API-RNT-29 sessionEndEvidence의 형식이 틀려도 400이 아니라 기능에 넘겨 신고는 접수한다")
    void acceptsInvalidEvidence(String evidence) throws Exception {
        when(applyReturnFailReport.execute(any()))
                .thenReturn(new ReportIntakeResult(
                        "P1", ReportIntakeResult.Outcome.THEFT_HOLD, null, null, "B", true, false, true));

        send(RETURN, RETURN_BODY.replace("{\"signedPayload\":\"cA==\",\"signature\":\"cw==\"}", evidence))
                .andExpect(status().isOk());

        ArgumentCaptor<ApplyReturnFailReportCommand> command = ArgumentCaptor.captor();
        verify(applyReturnFailReport).execute(command.capture());
        assertThat(command.getValue().getSessionEndEvidence()).isNotNull();
    }

    @Test
    @DisplayName("API-RNT-30 결정을 기능에 넘기고 명세의 예시대로 답한다")
    void resolvesUserReport() throws Exception {
        when(resolveUserReport.execute(any()))
                .thenReturn(new ResolveUserReportResult(
                        "P1",
                        "D1",
                        ResolveUserReportResult.Outcome.FIXED,
                        null,
                        "FIXED",
                        null,
                        null,
                        new RentalState(
                                "001-R1",
                                RentalStatus.ENDED,
                                EndReason.ADMIN_RETURN,
                                OffsetDateTime.parse("2026-12-19T06:20:40Z"),
                                "001-S2"),
                        new FeeState(1, 1000, null, true),
                        new BikeState(
                                "001-000123",
                                UsageStatus.IDLE,
                                null,
                                "001-S2",
                                OffsetDateTime.parse("2026-12-19T07:10:00Z")),
                        OffsetDateTime.parse("2026-12-19T07:10:00Z")));

        assertBody(send(RESOLUTION, RESOLUTION_BODY), """
                {"data":{"reportId":"P1","decisionId":"D1","result":"FIXED","rejectCode":null,"isFinal":true,
                 "reportStatus":"FIXED","acceptedDecisionId":null,"acceptedResolution":null,
                 "rental":{"rentalId":"001-R1","status":"ENDED","endReason":"ADMIN_RETURN",
                  "endedAt":"2026-12-19T15:20:40+09:00","returnStationId":"001-S2"},
                 "fee":{"feeRevision":1,"feeAmount":1000,"correctionCause":null,"isFeeChanged":true},
                 "bike":{"bikeNo":"001-000123","usageStatus":"IDLE","unrecoveredReason":null,"currentStationId":"001-S2"},
                 "resolvedAt":"2026-12-19T16:10:00+09:00"}}
                """);

        ArgumentCaptor<ResolveUserReportCommand> command = ArgumentCaptor.captor();
        verify(resolveUserReport).execute(command.capture());
        assertSame(
                command.getValue(),
                ResolveUserReportCommand.builder()
                        .reportId("P1")
                        .decisionId("D1")
                        .resolution(Resolution.RETURN_FIX)
                        .returnStationId("001-S2")
                        .checkedAt(OffsetDateTime.parse("2026-12-19T15:30:00+09:00"))
                        .handlerId("A1")
                        .build());
    }

    @Test
    @DisplayName("API-RNT-30 거절이면 사유와 지금 상태를, 이미 처리된 신고면 받아들인 결정을 답한다")
    void answersRejectedResolution() throws Exception {
        when(resolveUserReport.execute(any()))
                .thenReturn(
                        new ResolveUserReportResult(
                                "P1",
                                "D2",
                                ResolveUserReportResult.Outcome.REJECTED,
                                RejectCode.RENTAL_IN_USE,
                                "RECEIVED",
                                null,
                                null,
                                new RentalState("001-R1", RentalStatus.OVERDUE, null, null, null),
                                null,
                                new BikeState(
                                        "001-000123",
                                        UsageStatus.RIDING,
                                        null,
                                        null,
                                        OffsetDateTime.parse("2026-12-19T07:10:00Z")),
                                null),
                        new ResolveUserReportResult(
                                "P1",
                                "D2",
                                ResolveUserReportResult.Outcome.REJECTED,
                                RejectCode.ALREADY_RESOLVED,
                                "FIXED",
                                "D1",
                                "RETURN_FIX",
                                null,
                                null,
                                null,
                                null));

        assertBody(send(RESOLUTION, RESOLUTION_BODY), """
                {"data":{"reportId":"P1","decisionId":"D2","result":"REJECTED","rejectCode":"RENTAL_IN_USE","isFinal":true,
                 "reportStatus":"RECEIVED","acceptedDecisionId":null,"acceptedResolution":null,
                 "rental":{"rentalId":"001-R1","status":"OVERDUE","endReason":null,"endedAt":null,"returnStationId":null},
                 "fee":null,
                 "bike":{"bikeNo":"001-000123","usageStatus":"RIDING","unrecoveredReason":null,"currentStationId":null},
                 "resolvedAt":null}}
                """);
        assertBody(send(RESOLUTION, RESOLUTION_BODY), """
                {"data":{"reportId":"P1","decisionId":"D2","result":"REJECTED","rejectCode":"ALREADY_RESOLVED",
                 "isFinal":true,"reportStatus":"FIXED","acceptedDecisionId":"D1","acceptedResolution":"RETURN_FIX",
                 "rental":null,"fee":null,"bike":null,"resolvedAt":null}}
                """);
    }

    @Test
    @DisplayName("API-RNT-31 신고를 기능에 넘기고 명세의 예시대로 답한다")
    void appliesTheftReport() throws Exception {
        when(applyTheftReport.execute(any())).thenReturn(theftResult(false, null), theftResult(true, null));

        assertBody(send(THEFT, THEFT_BODY), """
                {"data":{"reportId":"P1","result":"ENDED","rejectCode":null,"isFinal":true,
                 "rental":{"rentalId":"001-R1","status":"ENDED","endReason":"THEFT_REPORTED",
                  "endedAt":"2026-12-19T14:50:00+09:00"},
                 "fee":{"feeRevision":1,"feeAmount":0},
                 "bike":{"bikeNo":"001-000123","usageStatus":"UNRECOVERED","unrecoveredReason":"THEFT"}}}
                """);
        send(THEFT, THEFT_BODY).andExpect(jsonPath("$.data.result").value("CORRECTED"));

        ArgumentCaptor<ApplyTheftReportCommand> command = ArgumentCaptor.captor();
        verify(applyTheftReport, times(2)).execute(command.capture());
        assertSame(
                command.getValue(),
                ApplyTheftReportCommand.builder()
                        .reportId("P1")
                        .rentalId("001-R1")
                        .reporterId("U1")
                        .reportedAt(OffsetDateTime.parse("2026-12-19T14:50:00+09:00"))
                        .build());
    }

    @Test
    @DisplayName("API-RNT-31 거절이면 사유를 답하고, 없는 대여면 상태를 비운다")
    void rejectsTheftReport() throws Exception {
        when(applyTheftReport.execute(any()))
                .thenReturn(
                        theftResult(false, RejectCode.RENTAL_ENDED),
                        new ApplyTheftReportResult("P1", false, RejectCode.TARGET_NOT_FOUND, null, null, null));

        send(THEFT, THEFT_BODY)
                .andExpect(jsonPath("$.data.result").value("REJECTED"))
                .andExpect(jsonPath("$.data.rejectCode").value("RENTAL_ENDED"))
                .andExpect(jsonPath("$.data.bike.bikeNo").value("001-000123"));
        assertBody(send(THEFT, THEFT_BODY), """
                {"data":{"reportId":"P1","result":"REJECTED","rejectCode":"TARGET_NOT_FOUND","isFinal":true,
                 "rental":null,"fee":null,"bike":null}}
                """);
    }

    @Test
    @DisplayName("API-RNT-28~31 없는 신고는 404, 같은 번호인데 내용이 다르면 409다")
    void answersErrors() throws Exception {
        when(resolveUserReport.execute(any())).thenThrow(new BusinessException(RentalErrorCode.RNT_REPORT_NOT_FOUND));
        when(applyUnlockFailReport.execute(any()))
                .thenThrow(new BusinessException(RentalErrorCode.RNT_REQUEST_CONFLICT));

        send(RESOLUTION, RESOLUTION_BODY)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RNT_REPORT_NOT_FOUND"));
        send(UNLOCK, UNLOCK_BODY)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RNT_REQUEST_CONFLICT"));
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "\"reportId\":\"P1\",|''",
                "\"P1\"|\" \"",
                "\"P1\"|\"12345678901234567890123456789012345678901\"",
                "\"reporterId\":\"U1\",|''",
                "2026-12-19T14:02:00+09:00|2026-12-19 14:02",
                "\"targetType\":\"RENT_REQUEST\",|''",
                "\"RENT_REQUEST\"|\"TEMP_LOCK\"",
                "\"RENT_REQUEST\"|\"RENTAL\"",
                "\"rentRequestId\":\"001-R1\",|''",
                "\"001-R1\"|\" \"",
                "\"BACKUP\"|\"OTHER\"",
                "37.5665|90.1",
                "126.978|-180.1",
                "\"latitude\":37.5665,|''"
            })
    @DisplayName("API-RNT-28 값이 빠지거나 형식이 틀리거나 대상의 번호가 없으면 400이다")
    void rejectsInvalidUnlockFailReport(String from, String to) throws Exception {
        assertInvalid(UNLOCK, UNLOCK_BODY, from, to);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "\"reportId\":\"P1\",|''",
                "\"reporterId\":\"U1\",|''",
                "\"rentalId\":\"001-R1\",|''",
                "\"001-S2\"|\" \"",
                "\"latitude\":37.5665,|''",
                "\"longitude\":126.978,|''",
                "37.5665|-90.1",
                "2026-12-19T15:25:00+09:00|2026-12-19 15:25"
            })
    @DisplayName("API-RNT-29 신고 위치가 없거나 값이 빠지거나 형식이 틀리면 400이다")
    void rejectsInvalidReturnFailReport(String from, String to) throws Exception {
        assertInvalid(RETURN, RETURN_BODY, from, to);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "\"decisionId\":\"D1\",|''",
                "\"RETURN_FIX\"|\"RETURN_CORRECTION\"",
                "\"returnStationId\":\"001-S2\",|''",
                "\"001-S2\"|\" \"",
                "\"RETURN_FIX\"|\"NO_FIX\"",
                ",\"handlerId\":\"A1\"|''"
            })
    @DisplayName("API-RNT-30 반납 보정인데 대여소가 없거나, 반납 보정이 아닌데 현장 확인 시각이 있으면 400이다")
    void rejectsInvalidResolution(String from, String to) throws Exception {
        assertInvalid(RESOLUTION, RESOLUTION_BODY, from, to);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "\"reportId\":\"P1\",|''",
                "\"rentalId\":\"001-R1\",|''",
                "\"reporterId\":\"U1\",|''",
                "2026-12-19T14:50:00+09:00|2026-12-19 14:50"
            })
    @DisplayName("API-RNT-31 값이 빠지거나 형식이 틀리면 400이다")
    void rejectsInvalidTheftReport(String from, String to) throws Exception {
        assertInvalid(THEFT, THEFT_BODY, from, to);
    }

    @ParameterizedTest
    @ValueSource(strings = {UNLOCK, RETURN, RESOLUTION, THEFT})
    @DisplayName("API-RNT-28~31 report가 아닌 서비스의 호출은 403이다")
    void rejectsOtherCaller(String path) throws Exception {
        String body = switch (path) {
            case UNLOCK -> UNLOCK_BODY;
            case RETURN -> RETURN_BODY;
            case RESOLUTION -> RESOLUTION_BODY;
            default -> THEFT_BODY;
        };

        mvc.perform(post("/internal/rental" + path)
                        .with(TrustedRequests.fromService(ServiceModule.FIELD_OPS, TestNumbers.SEOUL))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());
        verifyNoInteractions(applyUnlockFailReport, applyReturnFailReport, resolveUserReport, applyTheftReport);
    }

    private static ApplyTheftReportResult theftResult(boolean isCorrection, @Nullable RejectCode rejectCode) {
        return new ApplyTheftReportResult(
                "P1",
                isCorrection,
                rejectCode,
                new RentalState(
                        "001-R1",
                        RentalStatus.ENDED,
                        EndReason.THEFT_REPORTED,
                        OffsetDateTime.parse("2026-12-19T05:50:00Z"),
                        null),
                new FeeState(1, 0, null, true),
                new BikeState(
                        "001-000123",
                        UsageStatus.UNRECOVERED,
                        "THEFT",
                        null,
                        OffsetDateTime.parse("2026-12-19T05:51:00Z")));
    }

    private ResultActions send(String path, String body) throws Exception {
        return mvc.perform(post("/internal/rental" + path)
                .with(TrustedRequests.fromService(ServiceModule.REPORT, TestNumbers.SEOUL))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static void assertBody(ResultActions response, String body) throws Exception {
        response.andExpect(status().isOk()).andExpect(content().json(body, JsonCompareMode.STRICT));
    }

    private static void assertSame(Object actual, Object expected) {
        assertThat(actual)
                .usingRecursiveComparison()
                .withEqualsForType(OffsetDateTime::isEqual, OffsetDateTime.class)
                .isEqualTo(expected);
    }

    private void assertInvalid(String path, String body, String from, String to) throws Exception {
        assertThat(body).contains(from);
        send(path, body.replace(from, to))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RNT_INVALID_REQUEST"));
        verifyNoInteractions(applyUnlockFailReport, applyReturnFailReport, resolveUserReport, applyTheftReport);
    }
}
