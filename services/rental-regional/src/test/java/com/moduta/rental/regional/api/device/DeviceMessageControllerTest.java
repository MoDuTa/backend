package com.moduta.rental.regional.api.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.rental.regional.api.device.mapper.DeviceMessageApiMapperImpl;
import com.moduta.rental.regional.application.device.ReceiveDeviceEvents;
import com.moduta.rental.regional.application.device.ReceiveStatusReport;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageCommand;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageResult;
import com.moduta.rental.regional.config.RentalConfig;
import java.util.Collections;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(DeviceMessageController.class)
@ActiveProfiles("test")
@Import({RentalConfig.class, DeviceMessageApiMapperImpl.class})
class DeviceMessageControllerTest {

    private static final String BIKE = "/device/rental/bikes/001-000123";
    private static final String KEY = "11qYAYKxCrfVS/7TyWQHOg7hcvPapiMlrwIaaPcHURo=";
    private static final String EVENT = "{\"signedPayload\":\"ZQ==\",\"signature\":\"cw==\"}";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ReceiveDeviceEvents receiveDeviceEvents;

    @MockitoBean
    ReceiveStatusReport receiveStatusReport;

    @Test
    @DisplayName("API-RNT-11 사건 메시지를 기능에 넘기고 확인 순번과 버린 순번을 답한다")
    void receivesEvents() throws Exception {
        when(receiveDeviceEvents.execute(any())).thenReturn(result(43, 42L));

        send(BIKE + "/events", body(KEY, "[" + EVENT + "]"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ackSeq").value(43))
                .andExpect(jsonPath("$.data.discardedSeqs[0]").value(42));

        ArgumentCaptor<ReceiveDeviceMessageCommand> command = ArgumentCaptor.captor();
        verify(receiveDeviceEvents).execute(command.capture());
        assertThat(command.getValue())
                .usingRecursiveComparison()
                .isEqualTo(ReceiveDeviceMessageCommand.builder()
                        .bikeNo("001-000123")
                        .deviceKey(KEY)
                        .signedPayload("cA==")
                        .signature("bQ==")
                        .events(List.of(ReceiveDeviceMessageCommand.SignedEvent.builder()
                                .signedPayload("ZQ==")
                                .signature("cw==")
                                .build()))
                        .build());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ",\"events\":null", ",\"events\":[]"})
    @DisplayName("API-RNT-12 상태 보고는 사건을 생략하거나 비울 수 있고, 버린 사건이 없으면 빈 배열로 답한다")
    void receivesStatusReport(String events) throws Exception {
        when(receiveStatusReport.execute(any())).thenReturn(result(43));

        send(BIKE + "/status-reports", bodyWith(KEY, events))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ackSeq").value(43))
                .andExpect(jsonPath("$.data.discardedSeqs").isEmpty());

        ArgumentCaptor<ReceiveDeviceMessageCommand> command = ArgumentCaptor.captor();
        verify(receiveStatusReport).execute(command.capture());
        assertThat(command.getValue().getEvents()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ",\"events\":null", ",\"events\":[]", ",\"events\":[null]", ",\"events\":[{}]"})
    @DisplayName("API-RNT-11 사건 목록이 없거나 비었거나 서명이 빠졌으면 400이다")
    void requiresEvents(String events) throws Exception {
        assertInvalid(send(BIKE + "/events", bodyWith(KEY, events)));
    }

    @Test
    @DisplayName("API-RNT-11·12 사건은 한 번에 100건까지 받는다")
    void limitsEvents() throws Exception {
        String events = "[" + String.join(",", Collections.nCopies(101, EVENT)) + "]";

        assertInvalid(send(BIKE + "/events", body(KEY, events)));
        assertInvalid(send(BIKE + "/status-reports", body(KEY, events)));
    }

    @Test
    @DisplayName("API-RNT-11·12 자전거 번호나 단말 공개키의 형식이 틀리면 400이다")
    void rejectsMalformed() throws Exception {
        assertInvalid(send("/device/rental/bikes/001-12/events", body(KEY, "[" + EVENT + "]")));
        assertInvalid(send("/device/rental/bikes/001-12/status-reports", body(KEY, "[]")));
        assertInvalid(send(BIKE + "/events", body("AAAA", "[" + EVENT + "]")));
        assertInvalid(send(BIKE + "/status-reports", "{"));
    }

    private void assertInvalid(ResultActions response) throws Exception {
        response.andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RNT_INVALID_REQUEST"))
                .andExpect(jsonPath("$.message").value("입력값을 확인해 주세요"));
        verifyNoInteractions(receiveDeviceEvents, receiveStatusReport);
    }

    private ResultActions send(String path, String body) throws Exception {
        return mvc.perform(post(path)
                .with(TrustedRequests.fromGateway().tenant(TestNumbers.SEOUL))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static String body(String deviceKey, String events) {
        return bodyWith(deviceKey, ",\"events\":" + events);
    }

    private static String bodyWith(String deviceKey, String events) {
        return "{\"deviceKey\":\"%s\",\"signedPayload\":\"cA==\",\"signature\":\"bQ==\"%s}"
                .formatted(deviceKey, events);
    }

    private static ReceiveDeviceMessageResult result(long ackSeq, Long... discardedSeqs) {
        return ReceiveDeviceMessageResult.builder()
                .ackSeq(ackSeq)
                .discardedSeqs(List.of(discardedSeqs))
                .build();
    }
}
