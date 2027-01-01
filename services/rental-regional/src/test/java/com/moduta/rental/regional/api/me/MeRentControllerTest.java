package com.moduta.rental.regional.api.me;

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
import com.moduta.rental.regional.api.me.mapper.MeRentApiMapperImpl;
import com.moduta.rental.regional.application.device.DeliverDeviceEvidence;
import com.moduta.rental.regional.application.device.ReportSignatureMismatch;
import com.moduta.rental.regional.application.device.dto.DeliverDeviceEvidenceCommand;
import com.moduta.rental.regional.application.device.dto.DeliverDeviceEvidenceResult;
import com.moduta.rental.regional.application.device.dto.DeliverDeviceEvidenceResult.Received;
import com.moduta.rental.regional.application.device.dto.EvidenceKind;
import com.moduta.rental.regional.application.device.dto.EvidenceResult;
import com.moduta.rental.regional.application.device.dto.ReportSignatureMismatchCommand;
import com.moduta.rental.regional.application.device.dto.ReportSignatureMismatchResult;
import com.moduta.rental.regional.application.rent.ApproveRent;
import com.moduta.rental.regional.application.rent.IssueRentTicket;
import com.moduta.rental.regional.application.rent.ReadRentRequest;
import com.moduta.rental.regional.application.rent.ReissuePermitToken;
import com.moduta.rental.regional.application.rent.dto.ApproveRentCommand;
import com.moduta.rental.regional.application.rent.dto.ApproveRentResult;
import com.moduta.rental.regional.application.rent.dto.IssueRentTicketResult;
import com.moduta.rental.regional.application.rent.dto.ReadRentRequestResult;
import com.moduta.rental.regional.application.rent.dto.ReadRentRequestResult.Badge;
import com.moduta.rental.regional.application.rent.dto.ReissuePermitTokenResult;
import com.moduta.rental.regional.application.ride.ApproveTempUnlock;
import com.moduta.rental.regional.application.ride.GetMyActiveRental;
import com.moduta.rental.regional.application.ride.IssueTempUnlockTicket;
import com.moduta.rental.regional.application.ride.dto.ApproveTempUnlockCommand;
import com.moduta.rental.regional.application.ride.dto.ApproveTempUnlockResult;
import com.moduta.rental.regional.application.ride.dto.GetMyActiveRentalResult;
import com.moduta.rental.regional.application.ride.dto.IssueTempUnlockTicketResult;
import com.moduta.rental.regional.config.RentalConfig;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.device.CandidateResult;
import com.moduta.rental.regional.domain.device.RecheckResult;
import com.moduta.rental.regional.domain.permit.SignedText;
import com.moduta.rental.regional.domain.rent.FailReason;
import com.moduta.rental.regional.domain.rent.RentRequestStatus;
import com.moduta.rental.regional.domain.rental.RentalPeriod;
import com.moduta.rental.regional.domain.rental.RentalRecord;
import com.moduta.rental.regional.domain.rental.RentalStatus;
import com.moduta.rental.regional.domain.templock.TempUnlockReason;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(MeRentController.class)
@ActiveProfiles("test")
@Import({RentalConfig.class, MeRentApiMapperImpl.class})
class MeRentControllerTest {

    private static final String USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632040";
    private static final String REQUEST = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String UNLOCK_REQUEST = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632030";
    private static final String RENTAL_PATH = "/me/rental/rentals/" + REQUEST;
    private static final String UNLOCK_PATH = "/me/rental/temp-unlock-requests/" + UNLOCK_REQUEST;
    private static final String MISMATCH_PATH = "/me/rental/bikes/001-000123/signature-mismatch-reports";
    private static final String RESPONSE = "{\"signedPayload\":\"cmVz\",\"signature\":\"c2ln\"}";
    private static final String PASS = "0193d4e7-1da0-7fa4-a501-f4c7b1632010";
    private static final OffsetDateTime ISSUED_AT = OffsetDateTime.parse("2026-12-19T05:00:12Z");
    private static final OffsetDateTime DEADLINE = OffsetDateTime.parse("2026-12-19T05:01:00Z");
    private static final RentalPeriod RENTAL = new RentalPeriod(REQUEST, ISSUED_AT, ISSUED_AT.plusHours(1));

    @Autowired
    MockMvc mvc;

    @MockitoBean
    IssueRentTicket issueRentTicket;

    @MockitoBean
    ReissuePermitToken reissuePermitToken;

    @MockitoBean
    ApproveRent approveRent;

    @MockitoBean
    DeliverDeviceEvidence deliverDeviceEvidence;

    @MockitoBean
    ReportSignatureMismatch reportSignatureMismatch;

    @MockitoBean
    ReadRentRequest readRentRequest;

    @MockitoBean
    IssueTempUnlockTicket issueTempUnlockTicket;

    @MockitoBean
    ApproveTempUnlock approveTempUnlock;

    @MockitoBean
    GetMyActiveRental getMyActiveRental;

    // ---- API-RNT-01

    @Test
    @DisplayName("API-RNT-01 시도권과 허가 토큰을 명세의 필드대로 답한다")
    void issuesTicket() throws Exception {
        when(issueRentTicket.execute(USER, "001-000123"))
                .thenReturn(IssueRentTicketResult.builder()
                        .result(IssueRentTicketResult.Type.ISSUED)
                        .rentRequestId(REQUEST)
                        .attemptDeadlineAt(DEADLINE)
                        .permitToken(new SignedText("dG9rZW4=", "c2lnbg=="))
                        .devicePublicKeys(List.of("a2V5"))
                        .passId(PASS)
                        .rideMinutes(60)
                        .returnableTenantId("001")
                        .build());

        send(post("/me/rental/rent-tickets"), "{\"bikeNo\":\"001-000123\"}")
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"result":"ISSUED","rentRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
                         "attemptDeadlineAt":"2026-12-19T14:01:00+09:00",
                         "permitToken":{"signedPayload":"dG9rZW4=","signature":"c2lnbg=="},"devicePublicKeys":["a2V5"],
                         "passId":"0193d4e7-1da0-7fa4-a501-f4c7b1632010","rideMinutes":60,"returnableTenantId":"001"}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-RNT-01 상태 확인이면 대여 요청 번호와 이용권을 null로 답한다")
    void issuesStatusCheck() throws Exception {
        when(issueRentTicket.execute(any(), any()))
                .thenReturn(IssueRentTicketResult.builder()
                        .result(IssueRentTicketResult.Type.STATUS_CHECK)
                        .attemptDeadlineAt(DEADLINE)
                        .permitToken(new SignedText("dG9rZW4=", "c2lnbg=="))
                        .devicePublicKeys(List.of("a2V5"))
                        .returnableTenantId("001")
                        .build());

        send(post("/me/rental/rent-tickets"), "{\"bikeNo\":\"001-000123\"}")
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"result":"STATUS_CHECK","rentRequestId":null,
                         "attemptDeadlineAt":"2026-12-19T14:01:00+09:00",
                         "permitToken":{"signedPayload":"dG9rZW4=","signature":"c2lnbg=="},"devicePublicKeys":["a2V5"],
                         "passId":null,"rideMinutes":null,"returnableTenantId":"001"}}
                        """, JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"bikeNo\":null}", "{\"bikeNo\":\"001-12\"}", "{\"bikeNo\":\"001-000123 \"}", "x"})
    @DisplayName("API-RNT-01 자전거 번호의 형식이 틀리면 400으로 답한다")
    void rejectsBikeNo(String body) throws Exception {
        assertInvalid(send(post("/me/rental/rent-tickets"), body));
    }

    @ParameterizedTest
    @CsvSource({
        "RNT_TENANT_MISMATCH,403",
        "RNT_BIKE_NOT_FOUND,404",
        "RNT_SLOT_REQUEST_IN_PROGRESS,409",
        "RNT_SLOT_RENTAL_IN_PROGRESS,409",
        "RNT_RETURN_PROCESSING,409",
        "RNT_SLOT_OCCUPIED_OTHER_TENANT,409",
        "RNT_WITHDRAWAL_IN_PROGRESS,409",
        "RNT_FEE_PENDING,409",
        "RNT_BIKE_NOT_AVAILABLE,409",
        "RNT_BIKE_DEVICE_CHECK,409",
        "RNT_BIKE_DEVICE_NOT_LINKED,409",
        "RNT_TENANT_NOT_RENTABLE,409",
        "RNT_POLICY_NOT_READY,409",
        "RNT_UNPAID_EXISTS,409",
        "RNT_PASS_REQUIRED,409",
        "RNT_PASS_REFUNDING,409",
        "RNT_DEPENDENCY_UNAVAILABLE,503"
    })
    @DisplayName("API-RNT-01 거절은 명세의 HTTP 상태와 코드로 답한다")
    void answersTicketRejection(RentalErrorCode code, int httpStatus) throws Exception {
        when(issueRentTicket.execute(any(), any())).thenThrow(new BusinessException(code));

        send(post("/me/rental/rent-tickets"), "{\"bikeNo\":\"001-000123\"}")
                .andExpect(status().is(httpStatus))
                .andExpect(jsonPath("$.code").value(code.name()));
    }

    // ---- API-RNT-02

    @Test
    @DisplayName("API-RNT-02 새 발급 번호와 토큰을 명세의 필드대로 답한다")
    void reissuesToken() throws Exception {
        when(reissuePermitToken.execute(USER, REQUEST))
                .thenReturn(new ReissuePermitTokenResult(REQUEST, 2, new SignedText("dG9rZW4=", "c2lnbg=="), DEADLINE));

        send(post(path("/permit-tokens")), "")
                .andExpect(status().isOk())
                .andExpect(content().json("""
                {"data":{"rentRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","issueNo":2,
                 "permitToken":{"signedPayload":"dG9rZW4=","signature":"c2lnbg=="},
                 "attemptDeadlineAt":"2026-12-19T14:01:00+09:00"}}
                """, JsonCompareMode.STRICT));
    }

    // ---- API-RNT-03

    @Test
    @DisplayName("API-RNT-03 단말 응답과 봉인된 기록을 넘기고 허가값을 명세의 필드대로 답한다")
    void approves() throws Exception {
        when(approveRent.execute(any()))
                .thenReturn(ApproveRentResult.builder()
                        .result(ApproveRentResult.Type.PERMIT_ISSUED)
                        .rentRequestId(REQUEST)
                        .permit(new SignedText("cGVybWl0", "c2lnbg=="))
                        .sessionKey("c2Vzc2lvbg==")
                        .permitIssuedAt(ISSUED_AT)
                        .deliverBy(ISSUED_AT.plusSeconds(8))
                        .attemptDeadlineAt(DEADLINE)
                        .passId(PASS)
                        .rideMinutes(60)
                        .build());

        send(post(path("/approvals")), """
                        {"deviceResponse":{"signedPayload":"cmVz","signature":"c2ln"},
                         "sealedRecords":{"signedPayload":"c2VhbA==","signature":"c2ln"}}
                        """)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"result":"PERMIT_ISSUED","rentRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
                         "permit":{"signedPayload":"cGVybWl0","signature":"c2lnbg=="},"sessionKey":"c2Vzc2lvbg==",
                         "permitIssuedAt":"2026-12-19T14:00:12+09:00","deliverBy":"2026-12-19T14:00:20+09:00",
                         "attemptDeadlineAt":"2026-12-19T14:01:00+09:00",
                         "passId":"0193d4e7-1da0-7fa4-a501-f4c7b1632010","rideMinutes":60,"rental":null}}
                        """, JsonCompareMode.STRICT));

        ArgumentCaptor<ApproveRentCommand> command = ArgumentCaptor.captor();
        verify(approveRent).execute(command.capture());
        assertThat(command.getValue().getUserId()).isEqualTo(USER);
        assertThat(command.getValue().getRentRequestId()).isEqualTo(REQUEST);
        assertThat(command.getValue().getDeviceResponse()).isEqualTo(new SignedText("cmVz", "c2ln"));
        assertThat(command.getValue().getSealedRecords()).isEqualTo(new SignedText("c2VhbA==", "c2ln"));
    }

    @Test
    @DisplayName("API-RNT-03 이미 열려 확정했으면 허가값 없이 대여 정보를 주고, 봉인된 기록은 없어도 된다")
    void approvesConfirmed() throws Exception {
        when(approveRent.execute(any()))
                .thenReturn(ApproveRentResult.builder()
                        .result(ApproveRentResult.Type.CONFIRMED)
                        .rentRequestId(REQUEST)
                        .attemptDeadlineAt(DEADLINE)
                        .passId(PASS)
                        .rideMinutes(60)
                        .rental(RENTAL)
                        .build());

        send(post(path("/approvals")), "{\"deviceResponse\":{\"signedPayload\":\"cmVz\",\"signature\":\"c2ln\"}}")
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"result":"CONFIRMED","rentRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
                         "permit":null,"sessionKey":null,"permitIssuedAt":null,"deliverBy":null,
                         "attemptDeadlineAt":"2026-12-19T14:01:00+09:00",
                         "passId":"0193d4e7-1da0-7fa4-a501-f4c7b1632010","rideMinutes":60,
                         "rental":{"rentalId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
                           "startedAt":"2026-12-19T14:00:12+09:00","dueAt":"2026-12-19T15:00:12+09:00"}}}
                        """, JsonCompareMode.STRICT));

        ArgumentCaptor<ApproveRentCommand> command = ArgumentCaptor.captor();
        verify(approveRent).execute(command.capture());
        assertThat(command.getValue().getSealedRecords()).isNull();
    }

    @Test
    @DisplayName("F-RNT-01 E12 LTE가 오래 끊겨 봉인된 기록이 크게 쌓였어도 승인과 증거 전달을 받는다")
    void acceptsLargeSealedRecords() throws Exception {
        when(approveRent.execute(any()))
                .thenReturn(ApproveRentResult.builder()
                        .result(ApproveRentResult.Type.PERMIT_ISSUED)
                        .rentRequestId(REQUEST)
                        .attemptDeadlineAt(DEADLINE)
                        .passId(PASS)
                        .rideMinutes(60)
                        .build());
        when(deliverDeviceEvidence.execute(any()))
                .thenReturn(new DeliverDeviceEvidenceResult(List.of(), null, null, null, false));
        String large = "A".repeat(500_000);

        send(post(path("/approvals")), """
                        {"deviceResponse":{"signedPayload":"cmVz","signature":"c2ln"},
                         "sealedRecords":{"signedPayload":"%s","signature":"c2ln"}}
                        """.formatted(large)).andExpect(status().isOk());
        send(post("/me/rental/bikes/001-000123/device-evidences"), evidences(1).replace("ZXY=", large))
                .andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"deviceResponse\":{\"signedPayload\":\"cmVz\"}}",
                "{\"deviceResponse\":{\"signedPayload\":\"\",\"signature\":\"c2ln\"}}",
                "{\"deviceResponse\":{\"signedPayload\":\"cmVz\",\"signature\":\"c2ln\"},\"sealedRecords\":{}}"
            })
    @DisplayName("API-RNT-03 단말 응답이 없거나 서명한 값이 빠지면 400으로 답한다")
    void rejectsApproval(String body) throws Exception {
        assertInvalid(send(post(path("/approvals")), body));
    }

    @ParameterizedTest
    @CsvSource({
        "RNT_DEVICE_RESPONSE_INVALID,400",
        "RNT_RENT_REQUEST_NOT_FOUND,404",
        "RNT_TICKET_EXPIRED,409",
        "RNT_ATTEMPT_CLOSED,409",
        "RNT_BIKE_TAKEN,409",
        "RNT_UNAUTHORIZED_OPEN,409",
        "RNT_DEPENDENCY_UNAVAILABLE,503"
    })
    @DisplayName("API-RNT-03 거절은 명세의 HTTP 상태와 코드로 답한다")
    void answersApprovalRejection(RentalErrorCode code, int httpStatus) throws Exception {
        when(approveRent.execute(any())).thenThrow(new BusinessException(code));

        send(post(path("/approvals")), "{\"deviceResponse\":{\"signedPayload\":\"cmVz\",\"signature\":\"c2ln\"}}")
                .andExpect(status().is(httpStatus))
                .andExpect(jsonPath("$.code").value(code.name()));
    }

    // ---- API-RNT-04

    @Test
    @DisplayName("API-RNT-04 증거를 넘기고 접수 결과와 대여 요청의 결과를 명세의 필드대로 답한다")
    void deliversEvidences() throws Exception {
        when(deliverDeviceEvidence.execute(any()))
                .thenReturn(new DeliverDeviceEvidenceResult(
                        List.of(new Received("ev-1", EvidenceResult.ACCEPTED)),
                        new ReadRentRequestResult(REQUEST, RentRequestStatus.CONFIRMED, null, RENTAL, null, true),
                        null,
                        null,
                        false));

        send(post("/me/rental/bikes/001-000123/device-evidences"), evidences(1))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"results":[{"clientRef":"ev-1","result":"ACCEPTED"}],
                         "rentRequest":{"rentRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","status":"CONFIRMED",
                           "badge":null,"rental":{"rentalId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
                             "startedAt":"2026-12-19T14:00:12+09:00","dueAt":"2026-12-19T15:00:12+09:00"},
                           "failReason":null,"canReportUnlockFailure":true},
                         "rental":null,"returnDenyReason":null,"isLockIncomplete":false}}
                        """, JsonCompareMode.STRICT));

        ArgumentCaptor<DeliverDeviceEvidenceCommand> command = ArgumentCaptor.captor();
        verify(deliverDeviceEvidence).execute(command.capture());
        assertThat(command.getValue().getUserId()).isEqualTo(USER);
        assertThat(command.getValue().getBikeNo()).isEqualTo("001-000123");
        assertThat(command.getValue().getEvidences()).singleElement().satisfies(evidence -> {
            assertThat(evidence.getClientRef()).isEqualTo("ev-1");
            assertThat(evidence.getKind()).isEqualTo(EvidenceKind.EVENT);
            assertThat(evidence.getSignedPayload()).isEqualTo("ZXY=");
            assertThat(evidence.getSignature()).isEqualTo("c2ln");
        });
    }

    @Test
    @DisplayName("API-RNT-04 전달자가 이용자가 아니면 rentRequest를 null로 답하고, 증거는 50건까지 받는다")
    void deliversForOthers() throws Exception {
        when(deliverDeviceEvidence.execute(any()))
                .thenReturn(new DeliverDeviceEvidenceResult(
                        List.of(new Received("ev-1", EvidenceResult.DEFERRED)), null, null, null, false));

        send(post("/me/rental/bikes/001-000123/device-evidences"), evidences(50))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"results":[{"clientRef":"ev-1","result":"DEFERRED"}],"rentRequest":null,"rental":null,
                         "returnDenyReason":null,"isLockIncomplete":false}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-RNT-04 증거가 없거나 50건을 넘거나 구분값이 겹치거나 형식이 틀리면 400으로 답한다")
    void rejectsEvidences() throws Exception {
        String one = evidences(1);
        for (String body : List.of(
                "{}",
                "{\"evidences\":null}",
                "{\"evidences\":[]}",
                "{\"evidences\":[null]}",
                evidences(51),
                one.replace(
                        "[{",
                        "[{\"clientRef\":\"ev-1\",\"kind\":\"EVENT\",\"signedPayload\":\"ZXY=\",\"signature\":\"c2ln\"},{"),
                one.replace("ev-1", "e".repeat(41)),
                one.replace("EVENT", "OTHER"),
                one.replace("ZXY=", ""),
                one.replace("c2ln", ""))) {
            assertInvalid(send(post("/me/rental/bikes/001-000123/device-evidences"), body));
        }
        assertInvalid(send(post("/me/rental/bikes/001-12/device-evidences"), one));
        verifyNoInteractions(deliverDeviceEvidence);
    }

    // ---- API-RNT-06

    @Test
    @DisplayName("API-RNT-06 해제 대기와 실패를 명세의 필드대로 답한다")
    void readsRequest() throws Exception {
        when(readRentRequest.execute(USER, REQUEST))
                .thenReturn(Optional.of(new ReadRentRequestResult(
                        REQUEST, RentRequestStatus.PENDING_UNLOCK, Badge.CHECKING, null, null, true)))
                .thenReturn(Optional.of(new ReadRentRequestResult(
                        REQUEST, RentRequestStatus.FAILED, null, null, FailReason.NOT_EXECUTED, false)));

        send(get(path("")), "").andExpect(status().isOk()).andExpect(content().json("""
                {"data":{"rentRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","status":"PENDING_UNLOCK",
                 "badge":"CHECKING","rental":null,"failReason":null,"canReportUnlockFailure":true}}
                """, JsonCompareMode.STRICT));
        send(get(path("")), "").andExpect(status().isOk()).andExpect(content().json("""
                {"data":{"rentRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","status":"FAILED",
                 "badge":null,"rental":null,"failReason":"NOT_EXECUTED","canReportUnlockFailure":false}}
                """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-RNT-06, F-RNT-02 E1 본인의 대여 요청이 없으면 200과 data null로 답한다")
    void readsNothing() throws Exception {
        when(readRentRequest.execute(any(), any())).thenReturn(Optional.empty());

        send(get(path("")), "")
                .andExpect(status().isOk())
                .andExpect(content().json("{\"data\":null}", JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-RNT-02·03·06 대여 요청 번호의 형식이 틀리면 400으로 답한다")
    void rejectsRequestId() throws Exception {
        String wrong = "/me/rental/rent-requests/001-0193D4E7";
        assertInvalid(send(get(wrong), ""));
        assertInvalid(send(post(wrong + "/permit-tokens"), ""));
        assertInvalid(send(
                post(wrong + "/approvals"),
                "{\"deviceResponse\":{\"signedPayload\":\"cmVz\",\"signature\":\"c2ln\"}}"));
        verifyNoInteractions(readRentRequest, reissuePermitToken, approveRent);
    }

    @Test
    @DisplayName("API-RNT-04 잠금 결과를 전달한 본인에게 끝난 대여와 반납 불가 사유, 잠금 미완료를 명세의 필드대로 답한다")
    void deliversLock() throws Exception {
        RentalRecord ended = RentalRecord.builder()
                .rentalId(REQUEST)
                .bikeNo("001-000123")
                .status(RentalStatus.ENDED)
                .startedAt(ISSUED_AT)
                .endedAt(ISSUED_AT.plusMinutes(30))
                .rentStationId("001-S1")
                .returnStationId("001-S2")
                .feeRevision(1)
                .feeAmount(500)
                .build();
        when(deliverDeviceEvidence.execute(any()))
                .thenReturn(new DeliverDeviceEvidenceResult(
                        List.of(new Received("ev-1", EvidenceResult.ACCEPTED)), null, ended, "NO_BEACON", true));

        send(post("/me/rental/bikes/001-000123/device-evidences"), evidences(1))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"results":[{"clientRef":"ev-1","result":"ACCEPTED"}],"rentRequest":null,
                         "rental":{"rentalId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","status":"ENDED",
                           "usageStatus":null,"endedAt":"2026-12-19T14:30:12+09:00","returnStationId":"001-S2",
                           "feeAmount":500},
                         "returnDenyReason":"NO_BEACON","isLockIncomplete":true}}
                        """, JsonCompareMode.STRICT));
    }

    // ---- API-RNT-07~09

    @Test
    @DisplayName("API-RNT-07 임시잠금 해제 시도권과 허가 토큰을 명세의 필드대로 답한다")
    void issuesTempUnlockTicket() throws Exception {
        when(issueTempUnlockTicket.execute(USER, REQUEST, TempUnlockReason.NO_SESSION))
                .thenReturn(new IssueTempUnlockTicketResult(
                        UNLOCK_REQUEST, new SignedText("dG9rZW4=", "c2lnbg=="), List.of("a2V5"), DEADLINE));

        send(post(RENTAL_PATH + "/temp-unlock-tickets"), "{\"reason\":\"NO_SESSION\"}")
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"unlockRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632030",
                         "permitToken":{"signedPayload":"dG9rZW4=","signature":"c2lnbg=="},"devicePublicKeys":["a2V5"],
                         "attemptDeadlineAt":"2026-12-19T14:01:00+09:00"}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-RNT-08 단말 응답과 봉인된 기록을 넘기고 허가값과 세션 키를 명세의 필드대로 답한다")
    void approvesTempUnlock() throws Exception {
        when(approveTempUnlock.execute(any()))
                .thenReturn(new ApproveTempUnlockResult(
                        UNLOCK_REQUEST,
                        new SignedText("cGVybWl0", "c2lnbg=="),
                        "c2Vzc2lvbg==",
                        ISSUED_AT.plusSeconds(8),
                        DEADLINE));

        send(post(UNLOCK_PATH + "/approvals"), """
                        {"deviceResponse":{"signedPayload":"cmVz","signature":"c2ln"},
                         "sealedRecords":{"signedPayload":"c2VhbGVk","signature":"c2ln"}}
                        """)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"unlockRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632030",
                         "permit":{"signedPayload":"cGVybWl0","signature":"c2lnbg=="},"sessionKey":"c2Vzc2lvbg==",
                         "deliverBy":"2026-12-19T14:00:20+09:00","attemptDeadlineAt":"2026-12-19T14:01:00+09:00"}}
                        """, JsonCompareMode.STRICT));

        ArgumentCaptor<ApproveTempUnlockCommand> command = ArgumentCaptor.captor();
        verify(approveTempUnlock).execute(command.capture());
        assertThat(command.getValue().getUserId()).isEqualTo(USER);
        assertThat(command.getValue().getUnlockRequestId()).isEqualTo(UNLOCK_REQUEST);
        assertThat(command.getValue().getDeviceResponse()).isEqualTo(new SignedText("cmVz", "c2ln"));
        assertThat(command.getValue().getSealedRecords()).isEqualTo(new SignedText("c2VhbGVk", "c2ln"));
    }

    @Test
    @DisplayName("API-RNT-07·08 거절은 명세의 HTTP 상태와 코드로 답한다")
    void answersTempUnlockRejection() throws Exception {
        String approval = "{\"deviceResponse\":{\"signedPayload\":\"cmVz\",\"signature\":\"c2ln\"}}";
        when(issueTempUnlockTicket.execute(any(), any(), any()))
                .thenThrow(new BusinessException(RentalErrorCode.RNT_RENTAL_NOT_FOUND))
                .thenThrow(new BusinessException(RentalErrorCode.RNT_NOT_TEMP_LOCKED))
                .thenThrow(new BusinessException(RentalErrorCode.RNT_RENTAL_ENDED));
        for (var expected : List.of(
                Map.entry(404, "RNT_RENTAL_NOT_FOUND"),
                Map.entry(409, "RNT_NOT_TEMP_LOCKED"),
                Map.entry(409, "RNT_RENTAL_ENDED"))) {
            send(post(RENTAL_PATH + "/temp-unlock-tickets"), "{\"reason\":\"KEY_LOST\"}")
                    .andExpect(status().is(expected.getKey()))
                    .andExpect(jsonPath("$.code").value(expected.getValue()));
        }
        when(approveTempUnlock.execute(any()))
                .thenThrow(new BusinessException(RentalErrorCode.RNT_UNLOCK_REQUEST_NOT_FOUND));
        send(post(UNLOCK_PATH + "/approvals"), approval)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RNT_UNLOCK_REQUEST_NOT_FOUND"));
    }

    @Test
    @DisplayName("API-RNT-09 진행 중 대여를 명세의 필드대로 답하고, 본인의 진행 중 대여가 아니면 200과 data null로 답한다")
    void getsActiveRental() throws Exception {
        when(getMyActiveRental.execute(USER, REQUEST))
                .thenReturn(Optional.of(new GetMyActiveRentalResult(
                        REQUEST,
                        "001",
                        "001-000123",
                        RentalStatus.OVERDUE,
                        UsageStatus.RIDING,
                        ISSUED_AT,
                        ISSUED_AT.plusHours(1),
                        0,
                        1000,
                        ISSUED_AT.plusHours(5),
                        false,
                        true)))
                .thenReturn(Optional.empty());

        send(get(RENTAL_PATH), "")
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"rentalId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","tenantId":"001",
                         "bikeNo":"001-000123","status":"OVERDUE","usageStatus":"RIDING",
                         "startedAt":"2026-12-19T14:00:12+09:00","dueAt":"2026-12-19T15:00:12+09:00",
                         "remainingSeconds":0,"estimatedOverFee":1000,"theftConvertAt":"2026-12-19T19:00:12+09:00",
                         "isTheftHold":false,"canConfirmReturn":true,"canReportReturnFailure":true,
                         "canReportUnlockFailure":true}}
                        """, JsonCompareMode.STRICT));
        send(get(RENTAL_PATH), "")
                .andExpect(status().isOk())
                .andExpect(content().json("{\"data\":null}", JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-RNT-07~09 번호나 사유, 단말 응답의 형식이 틀리면 400으로 답한다")
    void rejectsRideRequests() throws Exception {
        String wrong = "/me/rental/rentals/001-0193D4E7";
        assertInvalid(send(get(wrong), ""));
        assertInvalid(send(post(wrong + "/temp-unlock-tickets"), "{\"reason\":\"NO_SESSION\"}"));
        assertInvalid(send(post(RENTAL_PATH + "/temp-unlock-tickets"), "{}"));
        assertInvalid(send(post(RENTAL_PATH + "/temp-unlock-tickets"), "{\"reason\":\"OTHER\"}"));
        assertInvalid(send(post(UNLOCK_PATH + "/approvals"), "{}"));
        assertInvalid(send(
                post("/me/rental/temp-unlock-requests/x/approvals"),
                "{\"deviceResponse\":{\"signedPayload\":\"cmVz\",\"signature\":\"c2ln\"}}"));
        verifyNoInteractions(issueTempUnlockTicket, approveTempUnlock, getMyActiveRental);
    }

    // ---- API-RNT-05

    @Test
    @DisplayName("API-RNT-05 후보별 결과를 넘기고 보고 번호와 다시 확인한 결과를 명세의 필드대로 답한다")
    void reportsSignatureMismatch() throws Exception {
        when(reportSignatureMismatch.execute(any()))
                .thenReturn(new ReportSignatureMismatchResult(1024, RecheckResult.MISMATCH, true));

        send(post(MISMATCH_PATH), mismatch(2, candidate(-58, RESPONSE), candidate(20, null)))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"reportId":"1024","recheckResult":"MISMATCH","isCounted":true}}
                        """, JsonCompareMode.STRICT));

        ArgumentCaptor<ReportSignatureMismatchCommand> command = ArgumentCaptor.captor();
        verify(reportSignatureMismatch).execute(command.capture());
        assertThat(command.getValue().getUserId()).isEqualTo(USER);
        assertThat(command.getValue().getBikeNo()).isEqualTo("001-000123");
        assertThat(command.getValue().getRentRequestId()).isEqualTo(REQUEST);
        assertThat(command.getValue().getCandidates())
                .containsExactly(
                        new CandidateResult(-58, new SignedText("cmVz", "c2ln")), new CandidateResult(20, null));
    }

    @Test
    @DisplayName("API-RNT-05 후보 수가 다르거나 없거나 20개를 넘거나, 값의 형식이 틀리면 400으로 답한다")
    void rejectsSignatureMismatch() throws Exception {
        String one = mismatch(1, candidate(-58, RESPONSE));
        String[] many = new String[21];
        Arrays.fill(many, candidate(-58, RESPONSE));
        for (String body : List.of(
                "{}",
                mismatch(2, candidate(-58, RESPONSE)),
                mismatch(0),
                mismatch(21, many),
                mismatch(1, "null"),
                mismatch(1, candidate(-128, RESPONSE)),
                mismatch(1, candidate(21, RESPONSE)),
                mismatch(1, "{\"lastResponse\":" + RESPONSE + "}"),
                mismatch(1, candidate(-58, "{\"signedPayload\":\"cmVz\"}")),
                one.replace("\"candidateCount\":1", "\"candidateCount\":null"),
                one.replace(REQUEST, "001-1"))) {
            assertInvalid(send(post(MISMATCH_PATH), body));
        }
        assertInvalid(send(post("/me/rental/bikes/001-12/signature-mismatch-reports"), one));
        verifyNoInteractions(reportSignatureMismatch);
    }

    @Test
    @DisplayName("API-RNT-05 F-RNT-17 E2 본인의 대여 요청이 아니면 403으로 답한다")
    void rejectsOthersMismatch() throws Exception {
        when(reportSignatureMismatch.execute(any())).thenThrow(new BusinessException(RentalErrorCode.RNT_NOT_OWNER));

        send(post(MISMATCH_PATH), mismatch(1, candidate(-58, RESPONSE)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RNT_NOT_OWNER"));
    }

    private static String mismatch(int candidateCount, String... candidates) {
        return "{\"rentRequestId\":\"%s\",\"candidateCount\":%d,\"candidates\":[%s]}"
                .formatted(REQUEST, candidateCount, String.join(",", candidates));
    }

    private static String candidate(int rssi, @Nullable String lastResponse) {
        return lastResponse == null
                ? "{\"rssi\":%d}".formatted(rssi)
                : "{\"rssi\":%d,\"lastResponse\":%s}".formatted(rssi, lastResponse);
    }

    private static String path(String suffix) {
        return "/me/rental/rent-requests/" + REQUEST + suffix;
    }

    private static String evidences(int count) {
        return IntStream.rangeClosed(1, count)
                .mapToObj(
                        "{\"clientRef\":\"ev-%d\",\"kind\":\"EVENT\",\"signedPayload\":\"ZXY=\",\"signature\":\"c2ln\"}"
                                ::formatted)
                .collect(Collectors.joining(",", "{\"evidences\":[", "]}"));
    }

    private static void assertInvalid(ResultActions result) throws Exception {
        result.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("RNT_INVALID_REQUEST"));
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String body) throws Exception {
        if (!body.isEmpty()) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(Objects.requireNonNull(request.with(
                TrustedRequests.fromGateway().tenant(TestNumbers.SEOUL).user(UserRole.CITIZEN, USER))));
    }
}
