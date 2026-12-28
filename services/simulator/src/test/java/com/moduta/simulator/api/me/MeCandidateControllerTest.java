package com.moduta.simulator.api.me;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.simulator.api.me.mapper.MeCandidateApiMapperImpl;
import com.moduta.simulator.application.device.FindCandidates;
import com.moduta.simulator.application.device.HandleSessionRequest;
import com.moduta.simulator.application.device.RespondToPermitToken;
import com.moduta.simulator.application.device.UnlockWithPermit;
import com.moduta.simulator.application.device.dto.CandidateResult;
import com.moduta.simulator.application.device.dto.HandleSessionRequestCommand;
import com.moduta.simulator.application.device.dto.HandleSessionRequestResult;
import com.moduta.simulator.application.device.dto.RespondToPermitTokenResult;
import com.moduta.simulator.application.device.dto.UnlockWithPermitResult;
import com.moduta.simulator.config.SimulatorConfig;
import com.moduta.simulator.domain.device.DeviceSamples;
import com.moduta.simulator.domain.device.SessionRequestType;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.domain.device.TestRental;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(MeCandidateController.class)
@Import({SimulatorConfig.class, MeCandidateApiMapperImpl.class})
class MeCandidateControllerTest {

    private static final String CANDIDATES = "/me/simulator/candidates";
    private static final String RENTAL = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    /** API-SIM-15의 요청 예시 */
    private static final String PROOF = "oKGio6SlpqeoqaqrrK2ur9tE0JNwe67P18S08/kqmVPIhsN4oqmttyxJATo/UCxs";

    private static final String SIGNED = "{\"signedPayload\":\"e30=\",\"signature\":\"AAAA\"}";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    FindCandidates findCandidates;

    @MockitoBean
    RespondToPermitToken respondToPermitToken;

    @MockitoBean
    UnlockWithPermit unlockWithPermit;

    @MockitoBean
    HandleSessionRequest handleSessionRequest;

    @Test
    @DisplayName("API-SIM-12 후보 번호, 신호 세기, 순서를 답하고 후보가 없으면 빈 목록이다")
    void listsCandidates() throws Exception {
        when(findCandidates.execute("001-000123"))
                .thenReturn(List.of(CandidateResult.builder()
                        .candidateId("c_1")
                        .rssi(-60)
                        .order(1)
                        .build()));

        mvc.perform(get(CANDIDATES).param("bikeNo", "001-000123").with(citizen()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0]").value(aMapWithSize(3)))
                .andExpect(jsonPath("$.data[0].candidateId").value("c_1"))
                .andExpect(jsonPath("$.data[0].rssi").value(-60))
                .andExpect(jsonPath("$.data[0].order").value(1));
        mvc.perform(get(CANDIDATES).param("bikeNo", "001-000124").with(citizen()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "001-00012", "0010-000123", "001000123", "001-00012a"})
    @DisplayName("API-SIM-12 자전거 식별번호의 형식이 틀리면 SIM_INVALID_REQUEST다")
    void rejectsWrongBikeNo(String bikeNo) throws Exception {
        assertInvalid(mvc.perform(get(CANDIDATES).param("bikeNo", bikeNo).with(citizen())));
        assertInvalid(mvc.perform(get(CANDIDATES).with(citizen())));
        verifyNoInteractions(findCandidates);
    }

    @Test
    @DisplayName("API-SIM-13 허가 토큰을 그대로 넘기고 단말 응답과 봉인된 사건 기록을 답한다")
    void sendsPermitToken() throws Exception {
        SignedValue token = TestRental.token("RENT", "001-000123", RENTAL, 1);
        SignedValue response = DeviceSamples.signed("deviceResponse.RENT");
        when(respondToPermitToken.execute(eq("c_1"), any()))
                .thenReturn(RespondToPermitTokenResult.builder()
                        .result(RespondToPermitTokenResult.Outcome.OK)
                        .deviceResponse(response)
                        .build());

        send(
                        "/permit-tokens",
                        "{\"permitToken\":{\"signedPayload\":\"%s\",\"signature\":\"%s\"}}"
                                .formatted(token.encodedPayload(), token.encodedSignature()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(aMapWithSize(3)))
                .andExpect(jsonPath("$.data.result").value("OK"))
                .andExpect(jsonPath("$.data.deviceResponse.signedPayload").value(response.encodedPayload()))
                .andExpect(jsonPath("$.data.deviceResponse.signature").value(response.encodedSignature()))
                .andExpect(jsonPath("$.data.sealedRecords").value(nullValue()));

        ArgumentCaptor<SignedValue> sent = ArgumentCaptor.captor();
        verify(respondToPermitToken).execute(eq("c_1"), sent.capture());
        assertThat(sent.getValue().getPayload()).isEqualTo(token.getPayload());
        assertThat(sent.getValue().getSignature()).isEqualTo(token.getSignature());
    }

    @Test
    @DisplayName("API-SIM-14 미실행 증명이나 거절을 200과 result로 답하고 없는 값도 필드를 남긴다")
    void sendsPermit() throws Exception {
        SignedValue proof = DeviceSamples.signed("notExecutedProof");
        when(unlockWithPermit.execute(eq("c_1"), any()))
                .thenReturn(UnlockWithPermitResult.builder()
                        .result(UnlockWithPermitResult.Outcome.NOT_EXECUTED)
                        .notExecutedProof(proof)
                        .build())
                .thenReturn(UnlockWithPermitResult.builder()
                        .result(UnlockWithPermitResult.Outcome.REJECTED)
                        .build());

        send("/permits", "{\"permit\":" + SIGNED + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(aMapWithSize(3)))
                .andExpect(jsonPath("$.data.result").value("NOT_EXECUTED"))
                .andExpect(jsonPath("$.data.unlockResult").value(nullValue()))
                .andExpect(jsonPath("$.data.notExecutedProof.signature").value(proof.encodedSignature()));
        send("/permits", "{\"permit\":" + SIGNED + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("REJECTED"))
                .andExpect(jsonPath("$.data.notExecutedProof").value(nullValue()));
    }

    @Test
    @DisplayName("API-SIM-15 요청 종류와 증명을 넘기고 증거와 그 종류를 답한다")
    void sendsSessionRequest() throws Exception {
        SignedValue evidence = DeviceSamples.signed("deviceResponse.SESSION_END");
        when(handleSessionRequest.execute(any()))
                .thenReturn(HandleSessionRequestResult.builder()
                        .result(HandleSessionRequestResult.Outcome.OK)
                        .evidenceType(SessionRequestType.SESSION_END)
                        .evidenceKind(HandleSessionRequestResult.EvidenceKind.DEVICE_RESPONSE)
                        .evidence(evidence)
                        .build());

        send("/session-requests", sessionRequest("SESSION_END", RENTAL, PROOF))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(aMapWithSize(4)))
                .andExpect(jsonPath("$.data.result").value("OK"))
                .andExpect(jsonPath("$.data.evidenceType").value("SESSION_END"))
                .andExpect(jsonPath("$.data.evidenceKind").value("DEVICE_RESPONSE"))
                .andExpect(jsonPath("$.data.evidence.signedPayload").value(evidence.encodedPayload()));

        ArgumentCaptor<HandleSessionRequestCommand> command = ArgumentCaptor.captor();
        verify(handleSessionRequest).execute(command.capture());
        assertThat(command.getValue().getCandidateId()).isEqualTo("c_1");
        assertThat(command.getValue().getRequestType()).isEqualTo(SessionRequestType.SESSION_END);
        assertThat(command.getValue().getRentalId()).isEqualTo(RENTAL);
        assertThat(command.getValue().getProof().getTag()).hasSize(32);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '`',
            value = {
                "/permit-tokens | {}",
                "/permit-tokens | {\"permitToken\":{\"signedPayload\":\"e30=\"}}",
                "/permit-tokens | {\"permitToken\":{\"signedPayload\":\"e30-\",\"signature\":\"AAAA\"}}",
                "/permits | {\"permit\":null}",
                "/permits | {\"permit\":{\"signedPayload\":\"\",\"signature\":\"AAAA\"}}",
                "/permits | {\"permit\":{\"signedPayload\":\"e30=\",\"signature\":\"가\"}}",
                "/session-requests | {\"requestType\":\"UNLOCK\",\"rentalId\":\"" + RENTAL + "\",\"proof\":\"" + PROOF
                        + "\"}",
                "/session-requests | {\"requestType\":\"TEMP_UNLOCK\",\"rentalId\":\"R1\",\"proof\":\"" + PROOF + "\"}",
                "/session-requests | {\"requestType\":\"TEMP_UNLOCK\",\"rentalId\":\"" + RENTAL
                        + "\",\"proof\":\"AAAA\"}",
                "/session-requests | {\"requestType\":\"TEMP_UNLOCK\",\"rentalId\":\"" + RENTAL + "\"}"
            })
    @DisplayName("API-SIM-13·14·15 빠진 값, Base64가 아닌 값, 모르는 요청 종류, 길이가 틀린 값은 SIM_INVALID_REQUEST다")
    void rejectsWrongBody(String path, String body) throws Exception {
        assertInvalid(send(path, body));

        verifyNoInteractions(respondToPermitToken, unlockWithPermit, handleSessionRequest);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '`',
            value = {
                "/permit-tokens | {\"permitToken\":" + SIGNED + "}",
                "/permits | {\"permit\":" + SIGNED + "}",
                "/session-requests | {\"requestType\":\"TEMP_UNLOCK\",\"rentalId\":\"" + RENTAL + "\",\"proof\":\""
                        + PROOF + "\"}"
            })
    @DisplayName("API-SIM-13·14·15 후보 번호가 64자를 넘으면 SIM_INVALID_REQUEST이고 가상 단말에 전하지 않는다")
    void rejectsLongCandidateId(String path, String body) throws Exception {
        assertInvalid(send("c".repeat(65), path, body));

        verifyNoInteractions(respondToPermitToken, unlockWithPermit, handleSessionRequest);
        send("c".repeat(64), path, body).andExpect(status().isOk());
    }

    private ResultActions send(String path, String body) throws Exception {
        return send("c_1", path, body);
    }

    private ResultActions send(String candidateId, String path, String body) throws Exception {
        return mvc.perform(post(CANDIDATES + "/" + candidateId + path)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .with(citizen()));
    }

    private static void assertInvalid(ResultActions result) throws Exception {
        result.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("SIM_INVALID_REQUEST"));
    }

    private static String sessionRequest(String type, String rentalId, String proof) {
        return "{\"requestType\":\"%s\",\"rentalId\":\"%s\",\"proof\":\"%s\"}".formatted(type, rentalId, proof);
    }

    private static TrustedRequests citizen() {
        return TrustedRequests.fromGateway().user(UserRole.CITIZEN, "user-1");
    }
}
