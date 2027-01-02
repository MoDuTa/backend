package com.moduta.rental.central.api.internal;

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
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.rental.central.api.internal.mapper.InternalHandoverApiMapperImpl;
import com.moduta.rental.central.application.history.GetHandoverVerification;
import com.moduta.rental.central.application.history.PreserveRides;
import com.moduta.rental.central.application.history.RecordHandoverVerification;
import com.moduta.rental.central.application.history.SwitchHandover;
import com.moduta.rental.central.application.history.dto.PreserveRidesCommand;
import com.moduta.rental.central.application.history.dto.PreserveRidesResult;
import com.moduta.rental.central.application.history.dto.RecordHandoverVerificationCommand;
import com.moduta.rental.central.application.history.dto.RecordHandoverVerificationResult;
import com.moduta.rental.central.application.history.dto.SwitchHandoverCommand;
import com.moduta.rental.central.config.RentalConfig;
import com.moduta.rental.central.domain.RentalErrorCode;
import com.moduta.rental.central.domain.handover.HandoverComparison;
import com.moduta.rental.central.domain.handover.HandoverQueryResults;
import com.moduta.rental.central.domain.handover.HandoverQueryResults.RoleResult;
import com.moduta.rental.central.domain.handover.HandoverRound;
import com.moduta.rental.central.domain.handover.HandoverVerification;
import com.moduta.rental.central.domain.handover.SourceRide;
import com.moduta.rental.central.domain.history.EndReason;
import com.moduta.rental.central.domain.history.PreservedRide;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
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

/** 지역 rental의 운영 작업이 부르는 세 API(API-RNT-52~54). 본문은 명세의 예시다. */
@WebMvcTest(InternalHandoverController.class)
@ActiveProfiles("test")
@Import({RentalConfig.class, InternalHandoverApiMapperImpl.class})
class InternalHandoverWriteControllerTest {

    private static final String PATH = "/internal/rental-history/handovers/{prevTenantId}/";
    private static final String RIDES = "rides";
    private static final String VERIFICATIONS = "verifications";
    private static final String SWITCHES = "switches";

    private static final String RIDE = """
            {"rideId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040",\
            "bikeNo":"001-000123","startedAt":"2026-12-19T14:00:12+09:00","dueAt":"2026-12-19T15:00:12+09:00",\
            "endedAt":"2026-12-19T15:20:40+09:00","rentStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",\
            "returnStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632102","rentStationName":"시청역 1번 출구",\
            "returnStationName":"광화문 광장","endReason":"RETURNED","isLateReturn":true,"feeRevision":1,"feeAmount":1000,\
            "legacyFeeUnit":null,"fees":[{"revision":1,"amount":1000,"endReason":"RETURNED",\
            "endedAt":"2026-12-19T15:20:40+09:00","correctionCause":null,"confirmedAt":"2026-12-19T15:20:45+09:00",\
            "billingResult":"APPLIED"}],"reports":[],"retainUntil":"2031-12-19T15:20:40+09:00"}""";
    private static final String MIGRATED = """
            {"rideId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632002","bikeNo":"001-000123",\
            "startedAt":"2024-12-19T14:00:12+09:00","endedAt":"2024-12-19T15:20:40+09:00","rentStationId":"001-S1",\
            "endReason":"RETURNED","feeRevision":0,"feeAmount":500,"legacyFeeUnit":"KRW","fees":[],"reports":[],\
            "retainUntil":"2031-12-01T00:00:00+09:00"}""";
    private static final String REPORT = """
            {"reportId":"001-REPORT","reportType":"RETURN_FAIL","reportedAt":"2026-12-19T15:10:00+09:00",\
            "status":"RECEIVED"}""";
    private static final String VERIFICATION = """
            {"endAppliedNo":42,"verifyRound":1,"baseAt":"2026-12-19T05:00:00+09:00","sourceCount":1,\
            "sourceDigest":[{"rideId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","feeRevision":1}],\
            "isLastChunk":true,"verifiedBy":"0193d4e7-1da0-7fa4-a501-f4c7b1632061"}""";
    private static final String SWITCH = """
            {"endAppliedNo":42,"verifyRound":1,"action":"SWITCH","operatorId":"0193d4e7-1da0-7fa4-a501-f4c7b1632061"}""";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    PreserveRides preserveRides;

    @MockitoBean
    RecordHandoverVerification recordHandoverVerification;

    @MockitoBean
    SwitchHandover switchHandover;

    @MockitoBean
    GetHandoverVerification getHandoverVerification;

    @Test
    @DisplayName("API-RNT-52 명세의 예시대로 받고 답한다")
    void preserves() throws Exception {
        when(preserveRides.execute(any())).thenReturn(new PreserveRidesResult(1, 0, 1, List.of("001-X")));

        send(RIDES, rides(RIDE)).andExpect(status().isOk()).andExpect(content().json("""
                        {"data":{"receivedCount":1,"createdCount":0,"mergedCount":1,"unlinkedIds":["001-X"]}}
                        """, JsonCompareMode.STRICT));

        PreserveRidesCommand command = preserved();
        assertThat(command.getPrevTenantId()).isEqualTo("001");
        assertThat(command.getEndAppliedNo()).isEqualTo(42);
        assertThat(command.getRides()).singleElement().satisfies(ride -> {
            assertThat(ride.getUserId()).isEqualTo("0193d4e7-1da0-7fa4-a501-f4c7b1632040");
            assertThat(ride.getDueAt()).isAtSameInstantAs(OffsetDateTime.parse("2026-12-19T15:00:12+09:00"));
            assertThat(ride.getRentStationName()).isEqualTo("시청역 1번 출구");
            assertThat(ride.getEndReason()).isEqualTo(EndReason.RETURNED);
            assertThat(ride.getLateReturn()).isTrue();
            assertThat(ride.getFeeRevision()).isOne();
            assertThat(ride.getFees())
                    .singleElement()
                    .satisfies(fee -> assertThat(fee.billingResult()).isEqualTo("APPLIED"));
        });
    }

    @Test
    @DisplayName("API-RNT-52 이관 대여는 반납 예정 시각과 늦은 반납 표시 없이 기존 요금과 단위를 받는다")
    void preservesMigrated() throws Exception {
        when(preserveRides.execute(any())).thenReturn(new PreserveRidesResult(1, 1, 0, List.of()));

        send(RIDES, rides(MIGRATED)).andExpect(status().isOk());

        PreservedRide ride = preserved().getRides().getFirst();
        assertThat(ride.getUserId()).isNull();
        assertThat(ride.getDueAt()).isNull();
        assertThat(ride.getLateReturn()).isNull();
        assertThat(ride.getFeeAmount()).isEqualTo(500);
        assertThat(ride.getLegacyFeeUnit()).isEqualTo("KRW");
    }

    @ParameterizedTest
    @MethodSource("invalidRides")
    @DisplayName("API-RNT-52 필수 값이 없거나 이관 대여인지와 맞지 않는 값, 겹친 번호는 400이다")
    void rejectsInvalidRides(String rides) throws Exception {
        send(RIDES, rides(rides))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RNT_INVALID_REQUEST"));
        verifyNoInteractions(preserveRides);
    }

    static Stream<String> invalidRides() {
        String fee = RIDE.substring(RIDE.indexOf("{\"revision\""), RIDE.indexOf("}],\"reports\"") + 1);
        return Stream.of(
                "",
                "null",
                RIDE + "," + RIDE,
                RIDE.replace("001-0193d4e7-1da0-7fa4-a501-f4c7b1632001", "001-1"),
                RIDE.replace("0193d4e7-1da0-7fa4-a501-f4c7b1632040", "user"),
                RIDE.replace("\"bikeNo\":\"001-000123\"", "\"bikeNo\":null"),
                RIDE.replace("\"endReason\":\"RETURNED\",\"isLate", "\"endReason\":\"NONE\",\"isLate"),
                RIDE.replace(
                        "\"endedAt\":\"2026-12-19T15:20:40+09:00\",\"rent",
                        "\"endedAt\":\"2026-12-19T14:00:11+09:00\",\"rent"),
                RIDE.replace("\"dueAt\":\"2026-12-19T15:00:12", "\"dueAt\":\"2026-12-19T14:00:12"),
                RIDE.replace("\"isLateReturn\":true", "\"isLateReturn\":null"),
                RIDE.replace("\"feeAmount\":1000", "\"feeAmount\":null"),
                RIDE.replace("\"feeAmount\":1000", "\"feeAmount\":-1"),
                RIDE.replace("\"legacyFeeUnit\":null", "\"legacyFeeUnit\":\"KRW\""),
                RIDE.replace("\"fees\":[", "\"fees\":[" + fee + ","),
                RIDE.replace("\"fees\":[", "\"fees\":[null,"),
                RIDE.replace("\"confirmedAt\":\"2026-12-19T15:20:45+09:00\"", "\"confirmedAt\":null"),
                RIDE.replace("\"reports\":[]", "\"reports\":[" + REPORT + "," + REPORT + "]"),
                RIDE.replace("\"reports\":[]", "\"reports\":[" + REPORT.replace("RECEIVED", "NONE") + "]"),
                RIDE.replace("\"reports\":[]", "\"reports\":null"),
                RIDE.replace("\"retainUntil\":\"2031-12-19T15:20:40+09:00\"", "\"retainUntil\":null"),
                MIGRATED.replace("\"feeRevision\":0", "\"feeRevision\":0,\"isLateReturn\":false"),
                MIGRATED.replace("\"feeRevision\":0", "\"feeRevision\":1"),
                MIGRATED.replace("\"legacyFeeUnit\":\"KRW\"", "\"legacyFeeUnit\":null"),
                MIGRATED.replace("\"legacyFeeUnit\":\"KRW\"", "\"legacyFeeUnit\":\"USD\""),
                MIGRATED.replace("\"fees\":[]", "\"fees\":[" + fee + "]"),
                MIGRATED.replace("\"reports\":[]", "\"reports\":[" + REPORT + "]"));
    }

    @Test
    @DisplayName("API-RNT-52 500건(안)까지 받고 501건은 400이다")
    void limitsRides() throws Exception {
        when(preserveRides.execute(any())).thenReturn(new PreserveRidesResult(500, 500, 0, List.of()));

        send(RIDES, rides(manyRides(500))).andExpect(status().isOk());
        send(RIDES, rides(manyRides(501))).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("API-RNT-53 마지막 묶음이면 대조와 권한별 조회 결과를 명세의 예시대로 답한다")
    void recordsLastChunk() throws Exception {
        when(recordHandoverVerification.execute(any()))
                .thenReturn(new RecordHandoverVerificationResult(
                        1, 1, verification(null, null), new HandoverComparison(1, 0, 0, List.of(), List.of())));

        send(VERIFICATIONS, VERIFICATION)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"verifyRound":1,"sourceCount":1,"receivedCount":1,"missingCount":0,"mismatchCount":0,
                        "missingIds":[],"mismatchIds":[],"queryResults":{"citizen":{"checkedCount":1,"isSuccess":true},
                        "tenantAdmin":{"checkedCount":1,"isSuccess":true},
                        "centralAdmin":{"checkedCount":1,"isSuccess":true}},
                        "isPassed":true,"verifiedAt":"2026-12-19T05:10:00+09:00"}}
                        """, JsonCompareMode.STRICT));

        ArgumentCaptor<RecordHandoverVerificationCommand> command =
                ArgumentCaptor.forClass(RecordHandoverVerificationCommand.class);
        verify(recordHandoverVerification).execute(command.capture());
        assertThat(command.getValue().getRound()).isEqualTo(new HandoverRound("001", 42, 1));
        assertThat(command.getValue().getBaseAt()).isAtSameInstantAs(OffsetDateTime.parse("2026-12-19T05:00:00+09:00"));
        assertThat(command.getValue().getSourceDigest())
                .containsExactly(new SourceRide("001-0193d4e7-1da0-7fa4-a501-f4c7b1632001", 1));
        assertThat(command.getValue().isLastChunk()).isTrue();
        assertThat(command.getValue().getVerifiedBy()).isEqualTo("0193d4e7-1da0-7fa4-a501-f4c7b1632061");
    }

    @Test
    @DisplayName("API-RNT-53 마지막 묶음 전에는 차수와 원본 건수만 있고, 확정한 차수로 다시 온 요청이면 번호 목록만 null이다")
    void answersPartAndReplay() throws Exception {
        when(recordHandoverVerification.execute(any()))
                .thenReturn(new RecordHandoverVerificationResult(1, 1, null, null))
                .thenReturn(new RecordHandoverVerificationResult(1, 1, verification(null, null), null));

        send(VERIFICATIONS, VERIFICATION.replace("\"isLastChunk\":true", "\"isLastChunk\":false"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"verifyRound":1,"sourceCount":1,"receivedCount":null,"missingCount":null,
                        "mismatchCount":null,"missingIds":null,"mismatchIds":null,"queryResults":null,"isPassed":null,
                        "verifiedAt":null}}
                        """, JsonCompareMode.STRICT));
        send(VERIFICATIONS, VERIFICATION)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isPassed").value(true))
                .andExpect(jsonPath("$.data.missingCount").value(0))
                .andExpect(jsonPath("$.data.missingIds").isEmpty())
                .andExpect(content().json("{\"data\":{\"missingIds\":null,\"mismatchIds\":null}}"));
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "\"verifyRound\":1            | \"verifyRound\":0",
                "\"baseAt\":\"2026-12-19T05:00:00+09:00\" | \"baseAt\":\"2026-12-19T05:00:00.0000001+09:00\"",
                "\"sourceCount\":1            | \"sourceCount\":-1",
                "\"sourceCount\":1            | \"sourceCount\":0",
                "\"feeRevision\":1            | \"feeRevision\":-1",
                "\"rideId\":\"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001\" | \"rideId\":\"1\"",
                "\"isLastChunk\":true         | \"isLastChunk\":null",
                "\"verifiedBy\":\"0193d4e7-1da0-7fa4-a501-f4c7b1632061\" | \"verifiedBy\":null",
                "\"endAppliedNo\":42          | \"endAppliedNo\":null"
            })
    @DisplayName("API-RNT-53 형식이 틀리거나 원본 건수와 묶음이 맞지 않으면 400이다")
    void rejectsInvalidVerification(String from, String to) throws Exception {
        send(VERIFICATIONS, replaced(VERIFICATION, from, to))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RNT_INVALID_REQUEST"));
        verifyNoInteractions(recordHandoverVerification);
    }

    @Test
    @DisplayName("API-RNT-53 원본이 0건이면 빈 배열을 마지막 묶음으로만 받고, 0건이 아닌데 빈 배열이면 400이다")
    void acceptsEmptyDigestOnlyWhenNoRide() throws Exception {
        when(recordHandoverVerification.execute(any()))
                .thenReturn(new RecordHandoverVerificationResult(1, 0, null, null));
        String noDigest = VERIFICATION.replaceAll("\"sourceDigest\":\\[.*]", "\"sourceDigest\":[]");
        String empty = noDigest.replace("\"sourceCount\":1", "\"sourceCount\":0");

        send(VERIFICATIONS, empty).andExpect(status().isOk());
        send(VERIFICATIONS, empty.replace("\"isLastChunk\":true", "\"isLastChunk\":false"))
                .andExpect(status().isBadRequest());
        send(VERIFICATIONS, noDigest).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("API-RNT-54 전환과 무효의 지금 상태를 답한다")
    void switches() throws Exception {
        when(switchHandover.execute(any()))
                .thenReturn(verification(null, OffsetDateTime.parse("2026-12-18T21:00:00Z")))
                .thenReturn(verification(OffsetDateTime.parse("2026-12-18T22:00:00Z"), null));

        send(SWITCHES, SWITCH).andExpect(status().isOk()).andExpect(content().json("""
                        {"data":{"prevTenantId":"001","isSwitched":true,"switchedAt":"2026-12-19T06:00:00+09:00",
                        "invalidatedAt":null}}
                        """, JsonCompareMode.STRICT));
        send(SWITCHES, SWITCH.replace("SWITCH", "INVALIDATE"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"prevTenantId":"001","isSwitched":false,"switchedAt":null,
                        "invalidatedAt":"2026-12-19T07:00:00+09:00"}}
                        """, JsonCompareMode.STRICT));

        ArgumentCaptor<SwitchHandoverCommand> commands = ArgumentCaptor.forClass(SwitchHandoverCommand.class);
        verify(switchHandover, org.mockito.Mockito.times(2)).execute(commands.capture());
        assertThat(commands.getAllValues())
                .extracting(SwitchHandoverCommand::getAction)
                .containsExactly(SwitchHandoverCommand.Action.SWITCH, SwitchHandoverCommand.Action.INVALIDATE);
        assertThat(commands.getValue().getRound()).isEqualTo(new HandoverRound("001", 42, 1));
        assertThat(commands.getValue().getOperatorId()).isEqualTo("0193d4e7-1da0-7fa4-a501-f4c7b1632061");
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "SWITCH               | NONE",
                "\"SWITCH\"           | null",
                "\"verifyRound\":1    | \"verifyRound\":0",
                "\"endAppliedNo\":42  | \"endAppliedNo\":null",
                "\"operatorId\":\"0193d4e7-1da0-7fa4-a501-f4c7b1632061\" | \"operatorId\":null"
            })
    @DisplayName("API-RNT-54 형식이 틀리면 400이다")
    void rejectsInvalidSwitch(String from, String to) throws Exception {
        send(SWITCHES, replaced(SWITCH, from, to))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RNT_INVALID_REQUEST"));
        verifyNoInteractions(switchHandover);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "RNT_HANDOVER_NOT_READY",
                "RNT_HANDOVER_SWITCHED",
                "RNT_REQUEST_CONFLICT",
                "RNT_HANDOVER_NOT_VERIFIED"
            })
    @DisplayName("API-RNT-52~54 업무 규칙으로 거절하면 409와 그 코드를 답한다")
    void answersConflict(String code) throws Exception {
        when(switchHandover.execute(any())).thenThrow(new BusinessException(RentalErrorCode.valueOf(code)));

        send(SWITCHES, SWITCH)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(code));
    }

    @ParameterizedTest
    @ValueSource(strings = {RIDES, VERIFICATIONS, SWITCHES})
    @DisplayName("API 명세서 1.2 다른 지자체의 지역 rental이 부르면 403 RNT_TENANT_MISMATCH이고 기능을 부르지 않는다")
    void rejectsOtherTenant(String api) throws Exception {
        mvc.perform(post(PATH + api, "001")
                        .with(TrustedRequests.fromService(ServiceModule.RENTAL_REGIONAL, new TenantId("002")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(api)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RNT_TENANT_MISMATCH"));
        verifyNoInteractions(preserveRides, recordHandoverVerification, switchHandover);
    }

    @ParameterizedTest
    @ValueSource(strings = {RIDES, VERIFICATIONS, SWITCHES})
    @DisplayName("API 명세서 1.2 지역 rental이 아닌 호출자는 403이고, 토큰이 없으면 401이다")
    void rejectsOtherCallers(String api) throws Exception {
        for (TrustedRequests caller :
                List.of(TrustedRequests.fromService(ServiceModule.TENANT), TrustedRequests.fromGateway())) {
            mvc.perform(post(PATH + api, "001")
                            .with(caller)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body(api)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("RNT_ACCESS_DENIED"));
        }
        mvc.perform(post(PATH + api, "001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(api)))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(preserveRides, recordHandoverVerification, switchHandover);
    }

    private static String body(String api) {
        return switch (api) {
            case RIDES -> rides(RIDE);
            case VERIFICATIONS -> VERIFICATION;
            default -> SWITCH;
        };
    }

    private ResultActions send(String api, String body) throws Exception {
        return mvc.perform(post(PATH + api, "001")
                .with(TrustedRequests.fromService(ServiceModule.RENTAL_REGIONAL, new TenantId("001")))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private PreserveRidesCommand preserved() {
        ArgumentCaptor<PreserveRidesCommand> command = ArgumentCaptor.forClass(PreserveRidesCommand.class);
        verify(preserveRides).execute(command.capture());
        return command.getValue();
    }

    private static String rides(String rides) {
        return "{\"endAppliedNo\":42,\"rides\":[" + rides + "]}";
    }

    private static String manyRides(int count) {
        return IntStream.range(0, count)
                .mapToObj(number -> RIDE.replace("f4c7b1632001", "%012x".formatted(number)))
                .collect(Collectors.joining(","));
    }

    /** 바꿀 곳이 없으면 시험이 뜻 없이 통과하므로 확인한다. */
    private static String replaced(String body, String from, String to) {
        assertThat(body).contains(from.strip());
        return body.replace(from.strip(), to.strip());
    }

    private static HandoverVerification verification(
            @Nullable OffsetDateTime invalidatedAt, @Nullable OffsetDateTime switchedAt) {
        RoleResult checked = new RoleResult(1, true);
        return new HandoverVerification(
                42,
                1,
                OffsetDateTime.parse("2026-12-18T20:00:00Z"),
                true,
                OffsetDateTime.parse("2026-12-18T20:10:00Z"),
                1,
                1,
                0,
                0,
                new HandoverQueryResults(checked, checked, checked),
                invalidatedAt,
                switchedAt);
    }
}
