package com.moduta.simulator.api.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasEntry;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.simulator.api.ops.mapper.OpsDeviceApiMapperImpl;
import com.moduta.simulator.api.ops.mapper.OpsMockTransactionApiMapperImpl;
import com.moduta.simulator.application.device.GetReadiness;
import com.moduta.simulator.application.device.ListBeacons;
import com.moduta.simulator.application.device.ListConsoleActions;
import com.moduta.simulator.application.device.ListDevices;
import com.moduta.simulator.application.device.LoadDeviceKeys;
import com.moduta.simulator.application.device.OperateBike;
import com.moduta.simulator.application.device.PlaceBikes;
import com.moduta.simulator.application.device.PlaceTenantBikes;
import com.moduta.simulator.application.device.ReplaceServerKeys;
import com.moduta.simulator.application.device.SwitchAnomaly;
import com.moduta.simulator.application.device.dto.ActiveAnomalyResult;
import com.moduta.simulator.application.device.dto.AnomalyResult;
import com.moduta.simulator.application.device.dto.AnomalyTargetResult;
import com.moduta.simulator.application.device.dto.BeaconResult;
import com.moduta.simulator.application.device.dto.ConsoleActionResult;
import com.moduta.simulator.application.device.dto.CopySyncResult;
import com.moduta.simulator.application.device.dto.DeviceResult;
import com.moduta.simulator.application.device.dto.GetReadinessResult;
import com.moduta.simulator.application.device.dto.ListDevicesCommand;
import com.moduta.simulator.application.device.dto.LoadDeviceKeysCommand;
import com.moduta.simulator.application.device.dto.LoadDeviceKeysResult;
import com.moduta.simulator.application.device.dto.OperateBikeCommand;
import com.moduta.simulator.application.device.dto.OperateBikeResult;
import com.moduta.simulator.application.device.dto.PlaceBikesCommand;
import com.moduta.simulator.application.device.dto.PlaceBikesResult;
import com.moduta.simulator.application.device.dto.PlaceTenantBikesResult;
import com.moduta.simulator.application.device.dto.ReplaceServerKeysCommand;
import com.moduta.simulator.application.device.dto.ServerKeyResult;
import com.moduta.simulator.application.device.dto.SwitchAnomalyCommand;
import com.moduta.simulator.application.device.dto.SwitchAnomalyResult;
import com.moduta.simulator.application.pg.GetMockTransactions;
import com.moduta.simulator.application.pg.dto.GetMockTransactionsResult;
import com.moduta.simulator.application.pg.dto.MockCancelRecordResult;
import com.moduta.simulator.application.pg.dto.MockPaymentRecordResult;
import com.moduta.simulator.config.SimulatorConfig;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.anomaly.AnomalyOutcome;
import com.moduta.simulator.domain.anomaly.AnomalyTargetType;
import com.moduta.simulator.domain.anomaly.RequestedAnomaly;
import com.moduta.simulator.domain.device.BikeOperation;
import com.moduta.simulator.domain.device.Destination;
import com.moduta.simulator.domain.device.DestinationType;
import com.moduta.simulator.domain.device.KeyFileError;
import com.moduta.simulator.domain.device.KeyFileRejectedException;
import com.moduta.simulator.domain.device.LocationType;
import com.moduta.simulator.domain.device.LockOutcome;
import com.moduta.simulator.domain.device.LockState;
import com.moduta.simulator.domain.device.PlaceType;
import com.moduta.simulator.domain.device.PlacementFailure;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Collections;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

@WebMvcTest({
    OpsDeviceKeyController.class,
    OpsPlacementController.class,
    OpsBikeOperationController.class,
    OpsAnomalyController.class,
    OpsStatusController.class
})
@Import({SimulatorConfig.class, OpsDeviceApiMapperImpl.class, OpsMockTransactionApiMapperImpl.class})
class OpsControllerTest {

    private static final String OPS = "/ops/simulator";
    private static final String OPERATIONS = OPS + "/bikes/001-000123/operations";
    private static final String ROOT = "root-1";
    private static final OffsetDateTime UTC_TIME = OffsetDateTime.parse("2026-12-24T00:00:00Z");
    private static final String KOREAN_TIME = "2026-12-24T09:00:00+09:00";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    LoadDeviceKeys loadDeviceKeys;

    @MockitoBean
    ReplaceServerKeys replaceServerKeys;

    @MockitoBean
    PlaceBikes placeBikes;

    @MockitoBean
    PlaceTenantBikes placeTenantBikes;

    @MockitoBean
    OperateBike operateBike;

    @MockitoBean
    SwitchAnomaly switchAnomaly;

    @MockitoBean
    ListDevices listDevices;

    @MockitoBean
    ListBeacons listBeacons;

    @MockitoBean
    GetReadiness getReadiness;

    @MockitoBean
    GetMockTransactions getMockTransactions;

    @MockitoBean
    ListConsoleActions listConsoleActions;

    @Test
    @DisplayName("API-SIM-01 올린 파일과 조작한 ROOT를 넘기고 적재 결과를 답한다")
    void loadsKeyFile() throws Exception {
        when(loadDeviceKeys.execute(any()))
                .thenReturn(LoadDeviceKeysResult.builder()
                        .loadedCount(3)
                        .linkedCount(2)
                        .waitingCount(1)
                        .build());

        mvc.perform(asRoot(upload("a,b")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.loadedCount").value(3))
                .andExpect(jsonPath("$.data.linkedCount").value(2))
                .andExpect(jsonPath("$.data.waitingCount").value(1));

        ArgumentCaptor<LoadDeviceKeysCommand> command = ArgumentCaptor.captor();
        verify(loadDeviceKeys).execute(command.capture());
        assertThat(command.getValue().getOperatorId()).isEqualTo(ROOT);
        assertThat(command.getValue().getFile()).isEqualTo("a,b".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("API-SIM-01 틀린 행을 오류 응답의 details에 담는다")
    void answersRowErrors() throws Exception {
        when(loadDeviceKeys.execute(any()))
                .thenThrow(new KeyFileRejectedException(
                        SimulatorErrorCode.SIM_KEY_FILE_INVALID,
                        List.of(
                                new KeyFileError(3, KeyFileError.Reason.FORMAT),
                                new KeyFileError(7, KeyFileError.Reason.KEY_PAIR_MISMATCH))));

        mvc.perform(asRoot(upload("a,b")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$").value(aMapWithSize(4)))
                .andExpect(jsonPath("$.code").value("SIM_KEY_FILE_INVALID"))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.requestId").isNotEmpty())
                .andExpect(jsonPath("$.details[*].row").value(contains(3, 7)))
                .andExpect(jsonPath("$.details[*].reason").value(contains("FORMAT", "KEY_PAIR_MISMATCH")));
    }

    @Test
    @DisplayName("API-SIM-01 이미 적재한 키는 409로, 파일이 없으면 400으로 답한다")
    void answersDuplicatedAndMissingFile() throws Exception {
        when(loadDeviceKeys.execute(any()))
                .thenThrow(new KeyFileRejectedException(
                        SimulatorErrorCode.SIM_KEY_DUPLICATED,
                        List.of(new KeyFileError(2, KeyFileError.Reason.ALREADY_LOADED))));

        mvc.perform(asRoot(upload("a,b")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SIM_KEY_DUPLICATED"))
                .andExpect(jsonPath("$.details[0].reason").value("ALREADY_LOADED"));
        mvc.perform(asRoot(multipart(OPS + "/device-keys")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SIM_INVALID_REQUEST"));
    }

    @Test
    @DisplayName("API-SIM-02 서명 공개키를 키 ID별로 넘기고 저장된 키를 답한다")
    void replacesServerKeys() throws Exception {
        when(replaceServerKeys.execute(any()))
                .thenReturn(ServerKeyResult.builder()
                        .tenantId("001")
                        .isConfigured(true)
                        .signKeyIds(List.of("K1", "K2"))
                        .hasSealKey(true)
                        .build());

        mvc.perform(json(put(OPS + "/server-keys"), """
                        {"tenantId":"001","sealPublicKey":"S",
                         "signKeys":[{"signKeyId":"K1","signPublicKey":"A"},{"signKeyId":"K2","signPublicKey":"B"}]}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(aMapWithSize(3)))
                .andExpect(jsonPath("$.data.tenantId").value("001"))
                .andExpect(jsonPath("$.data.signKeyIds").value(contains("K1", "K2")))
                .andExpect(jsonPath("$.data.hasSealKey").value(true));

        ArgumentCaptor<ReplaceServerKeysCommand> command = ArgumentCaptor.captor();
        verify(replaceServerKeys).execute(command.capture());
        assertThat(command.getValue().getOperatorId()).isEqualTo(ROOT);
        assertThat(command.getValue().getSignKeys()).isEqualTo(Map.of("K1", "A", "K2", "B"));
        assertThat(command.getValue().getSealPublicKey()).isEqualTo("S");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"tenantId\":\"001\",\"signKeys\":[],\"sealPublicKey\":\"S\"}",
                "{\"tenantId\":\"1\",\"signKeys\":[{\"signKeyId\":\"K\",\"signPublicKey\":\"A\"}],\"sealPublicKey\":\"S\"}",
                "{\"tenantId\":\"001\",\"signKeys\":[{\"signKeyId\":\"K\",\"signPublicKey\":\"A\"}]}",
                "{\"tenantId\":\"001\",\"signKeys\":[{\"signKeyId\":\"K\"}],\"sealPublicKey\":\"S\"}",
                "{\"tenantId\":\"001\",\"signKeys\":[null],\"sealPublicKey\":\"S\"}",
                "{\"tenantId\":\"001\",\"signKeys\":[{\"signKeyId\":\"K\",\"signPublicKey\":\"A\"},"
                        + "{\"signKeyId\":\"K\",\"signPublicKey\":\"B\"}],\"sealPublicKey\":\"S\"}"
            })
    @DisplayName("API-SIM-02 빠진 값이나 같은 키 ID가 두 번 온 요청은 거절한다")
    void rejectsWrongServerKeys(String body) throws Exception {
        mvc.perform(json(put(OPS + "/server-keys"), body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SIM_INVALID_REQUEST"));

        verifyNoInteractions(replaceServerKeys);
    }

    @Test
    @DisplayName("API-SIM-03 놓은 수와 놓지 못한 자전거를 답한다")
    void placesBikes() throws Exception {
        when(placeBikes.execute(any()))
                .thenReturn(PlaceBikesResult.builder()
                        .placedCount(1)
                        .failures(
                                List.of(new PlacementFailure("001-000002", PlacementFailure.Reason.OPEN_OR_IN_SESSION)))
                        .build());

        mvc.perform(json(post(OPS + "/placements"), """
                        {"bikeNos":["001-000001","001-000002"],"placeType":"CENTER","latitude":37,"longitude":127.5}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.placedCount").value(1))
                .andExpect(jsonPath("$.data.failures[0].bikeNo").value("001-000002"))
                .andExpect(jsonPath("$.data.failures[0].reason").value("OPEN_OR_IN_SESSION"));

        ArgumentCaptor<PlaceBikesCommand> command = ArgumentCaptor.captor();
        verify(placeBikes).execute(command.capture());
        assertThat(command.getValue().getOperatorId()).isEqualTo(ROOT);
        assertThat(command.getValue().getPlaceType()).isEqualTo(PlaceType.CENTER);
        assertThat(command.getValue().getBikeNos()).containsExactly("001-000001", "001-000002");
        assertThat(command.getValue().getStationId()).isNull();
        assertThat(command.getValue().getLatitude()).isEqualTo(37.0);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"bikeNos\":[],\"placeType\":\"WAREHOUSE\"}",
                "{\"bikeNos\":[\"1-1\"],\"placeType\":\"WAREHOUSE\"}",
                "{\"bikeNos\":[null],\"placeType\":\"WAREHOUSE\"}",
                "{\"bikeNos\":[\"001-000001\"]}",
                "{\"bikeNos\":[\"001-000001\"],\"placeType\":\"MOVING\"}",
                "{\"bikeNos\":[\"001-000001\"],\"placeType\":0}",
                "{\"bikeNos\":[\"001-000001\"],\"placeType\":\"STATION\",\"stationId\":1}",
                "{\"bikeNos\":[\"001-000001\"],\"placeType\":\"CENTER\",\"latitude\":90.1,\"longitude\":127}"
            })
    @DisplayName("API-SIM-03 형식이 틀린 요청은 거절한다")
    void rejectsWrongPlacement(String body) throws Exception {
        mvc.perform(json(post(OPS + "/placements"), body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SIM_INVALID_REQUEST"));

        verifyNoInteractions(placeBikes);
    }

    @Test
    @DisplayName("API-SIM-03 없는 대여소면 404로 답한다")
    void answersMissingStation() throws Exception {
        when(placeBikes.execute(any())).thenThrow(new BusinessException(SimulatorErrorCode.SIM_STATION_NOT_FOUND));

        mvc.perform(json(post(OPS + "/placements"), """
                        {"bikeNos":["001-000001"],"placeType":"STATION","stationId":"001-S9"}"""))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SIM_STATION_NOT_FOUND"));
    }

    @Test
    @DisplayName("API-SIM-04 지자체의 자전거를 일괄로 놓고 결과를 답한다")
    void placesTenantBikes() throws Exception {
        when(placeTenantBikes.execute(ROOT, "001"))
                .thenReturn(PlaceTenantBikesResult.builder()
                        .placedCount(10)
                        .stationCount(4)
                        .remainingCount(2)
                        .failures(List.of())
                        .build());

        mvc.perform(json(post(OPS + "/bulk-placements"), "{\"tenantId\":\"001\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.placedCount").value(10))
                .andExpect(jsonPath("$.data.stationCount").value(4))
                .andExpect(jsonPath("$.data.remainingCount").value(2))
                .andExpect(jsonPath("$.data.failures").isEmpty());
        mvc.perform(json(post(OPS + "/bulk-placements"), "{\"tenantId\":\"0001\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SIM_INVALID_REQUEST"));
    }

    @Test
    @DisplayName("API-SIM-05 조작과 도착 위치를 넘기고 바뀐 상태를 한국 시각으로 답하며, 없는 값도 필드를 남긴다")
    void operatesBike() throws Exception {
        when(operateBike.execute(any()))
                .thenReturn(OperateBikeResult.builder()
                        .bikeNo("001-000123")
                        .locationType(LocationType.MOVING)
                        .arriveAt(UTC_TIME)
                        .lockState(LockState.OPEN)
                        .lockOutcome(LockOutcome.PENDING_ARRIVAL)
                        .build());

        mvc.perform(json(post(OPERATIONS), """
                        {"operation":"MOVE_LOCK","destination":{"type":"POINT","latitude":37,"longitude":127.5},
                         "travelSeconds":86400}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(aMapWithSize(9)))
                .andExpect(jsonPath("$.data.bikeNo").value("001-000123"))
                .andExpect(jsonPath("$.data.locationType").value("MOVING"))
                .andExpect(jsonPath("$.data.stationId").value(nullValue()))
                .andExpect(jsonPath("$.data.arriveAt").value(KOREAN_TIME))
                .andExpect(jsonPath("$.data.lockState").value("OPEN"))
                .andExpect(jsonPath("$.data.lockOutcome").value("PENDING_ARRIVAL"))
                .andExpect(jsonPath("$.data.ownBeaconId").value(nullValue()));
        mvc.perform(json(post(OPERATIONS), "{\"operation\":\"STOP\"}")).andExpect(status().isOk());

        ArgumentCaptor<OperateBikeCommand> command = ArgumentCaptor.captor();
        verify(operateBike, times(2)).execute(command.capture());
        OperateBikeCommand moving = command.getAllValues().getFirst();
        assertThat(moving.getOperatorId()).isEqualTo(ROOT);
        assertThat(moving.getBikeNo()).isEqualTo("001-000123");
        assertThat(moving.getOperation()).isEqualTo(BikeOperation.MOVE_LOCK);
        assertThat(moving.getDestination()).isEqualTo(new Destination(DestinationType.POINT, null, 37.0, 127.5));
        assertThat(moving.getTravelSeconds()).isEqualTo(86_400);
        assertThat(command.getAllValues().getLast().getDestination()).isNull();
        assertThat(command.getAllValues().getLast().getTravelSeconds()).isNull();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"operation\":\"UNLOCK\"}",
                "{\"operation\":\"MOVE\",\"destination\":{}}",
                "{\"operation\":\"MOVE\",\"destination\":{\"type\":\"WAREHOUSE\"}}",
                "{\"operation\":\"MOVE\",\"destination\":{\"type\":\"POINT\",\"latitude\":-90.1,\"longitude\":127}}",
                "{\"operation\":\"MOVE\",\"destination\":{\"type\":\"POINT\",\"latitude\":37,\"longitude\":180.1}}",
                "{\"operation\":\"MOVE\",\"destination\":{\"type\":\"STATION\",\"stationId\":\"\"}}",
                "{\"operation\":\"MOVE\",\"destination\":{\"type\":\"CENTER\"},\"travelSeconds\":-1}",
                "{\"operation\":\"MOVE\",\"destination\":{\"type\":\"CENTER\"},\"travelSeconds\":86401}"
            })
    @DisplayName("API-SIM-05 형식이나 범위가 틀린 요청은 거절한다")
    void rejectsWrongOperation(String body) throws Exception {
        mvc.perform(json(post(OPERATIONS), body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SIM_INVALID_REQUEST"));
        mvc.perform(json(post(OPS + "/bikes/001-12/operations"), "{\"operation\":\"LOCK\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SIM_INVALID_REQUEST"));

        verifyNoInteractions(operateBike);
    }

    @ParameterizedTest
    @CsvSource({"SIM_DEVICE_NOT_LINKED,404", "SIM_STATION_NOT_FOUND,404", "SIM_DEVICE_MOVING,409"})
    @DisplayName("API-SIM-05 거절한 까닭을 명세의 상태와 오류 코드로 답한다")
    void answersRejectedOperation(SimulatorErrorCode code, int status) throws Exception {
        when(operateBike.execute(any())).thenThrow(new BusinessException(code));

        mvc.perform(json(post(OPERATIONS), "{\"operation\":\"LOCK\"}"))
                .andExpect(status().is(status))
                .andExpect(jsonPath("$.code").value(code.name()));
    }

    @Test
    @DisplayName("API-SIM-06 켤 재현을 넘기고 대상별 결과와 켜진 재현을 한국 시각으로 답하며, 켠 시각이 없어도 필드를 남긴다")
    void switchesAnomaly() throws Exception {
        when(switchAnomaly.execute(any()))
                .thenReturn(SwitchAnomalyResult.builder()
                        .results(List.of(
                                AnomalyTargetResult.builder()
                                        .targetId("D1")
                                        .outcome(AnomalyOutcome.ALREADY_ON)
                                        .turnedOnAt(UTC_TIME)
                                        .build(),
                                AnomalyTargetResult.builder()
                                        .targetId("D2")
                                        .outcome(AnomalyOutcome.NOT_ON)
                                        .build()))
                        .activeAnomalies(List.of(ActiveAnomalyResult.builder()
                                .targetType("DEVICE")
                                .targetId("D1")
                                .anomalyType("LTE_DOWN")
                                .turnedOnAt(UTC_TIME)
                                .build()))
                        .build());

        mvc.perform(json(post(OPS + "/anomalies"), """
                        {"targetType":"DEVICE","targetIds":["D1","D2"],"anomalyType":"LTE_DOWN","enabled":true}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(aMapWithSize(2)))
                .andExpect(jsonPath("$.data.results[0]").value(aMapWithSize(3)))
                .andExpect(jsonPath("$.data.results[0].targetId").value("D1"))
                .andExpect(jsonPath("$.data.results[0].outcome").value("ALREADY_ON"))
                .andExpect(jsonPath("$.data.results[0].turnedOnAt").value(KOREAN_TIME))
                .andExpect(jsonPath("$.data.results[1]").value(aMapWithSize(3)))
                .andExpect(jsonPath("$.data.results[1].turnedOnAt").value(nullValue()))
                .andExpect(jsonPath("$.data.activeAnomalies[0]").value(aMapWithSize(4)))
                .andExpect(jsonPath("$.data.activeAnomalies[0].targetType").value("DEVICE"))
                .andExpect(jsonPath("$.data.activeAnomalies[0].targetId").value("D1"))
                .andExpect(jsonPath("$.data.activeAnomalies[0].anomalyType").value("LTE_DOWN"))
                .andExpect(jsonPath("$.data.activeAnomalies[0].turnedOnAt").value(KOREAN_TIME));
        mvc.perform(json(post(OPS + "/anomalies"), """
                        {"targetType":"PG","anomalyType":"CANCEL_DECLINE","enabled":false}""")).andExpect(status().isOk());

        ArgumentCaptor<SwitchAnomalyCommand> command = ArgumentCaptor.captor();
        verify(switchAnomaly, times(2)).execute(command.capture());
        SwitchAnomalyCommand on = command.getAllValues().getFirst();
        assertThat(on.getOperatorId()).isEqualTo(ROOT);
        assertThat(on.getTargetType()).isEqualTo(AnomalyTargetType.DEVICE);
        assertThat(on.getTargetIds()).containsExactly("D1", "D2");
        assertThat(on.getAnomalyType()).isEqualTo(RequestedAnomaly.LTE_DOWN);
        assertThat(on.isEnabled()).isTrue();
        SwitchAnomalyCommand off = command.getAllValues().getLast();
        assertThat(off.getTargetIds()).as("보내지 않은 것을 빈 목록과 구별한다").isNull();
        assertThat(off.isEnabled()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"targetType\":\"DEVICE\",\"targetIds\":[\"D1\"],\"anomalyType\":\"LTE_DOWN\"}",
                "{\"targetType\":\"DEVICE\",\"targetIds\":[\"D1\"],\"enabled\":true}",
                "{\"targetIds\":[\"D1\"],\"anomalyType\":\"LTE_DOWN\",\"enabled\":true}",
                "{\"targetType\":\"BIKE\",\"targetIds\":[\"D1\"],\"anomalyType\":\"LTE_DOWN\",\"enabled\":true}",
                "{\"targetType\":\"DEVICE\",\"targetIds\":[\"D1\"],\"anomalyType\":\"LTE\",\"enabled\":true}",
                "{\"targetType\":\"DEVICE\",\"targetIds\":[],\"anomalyType\":\"LTE_DOWN\",\"enabled\":true}",
                "{\"targetType\":\"DEVICE\",\"targetIds\":[null],\"anomalyType\":\"LTE_DOWN\",\"enabled\":true}",
                "{\"targetType\":\"DEVICE\",\"targetIds\":[\"\"],\"anomalyType\":\"LTE_DOWN\",\"enabled\":true}",
                "{\"targetType\":\"DEVICE\",\"targetIds\":[\"01234567890123456789012345678901234567890\"],"
                        + "\"anomalyType\":\"LTE_DOWN\",\"enabled\":true}"
            })
    @DisplayName("API-SIM-06 값이 빠졌거나 형식이 틀린 요청은 거절한다")
    void rejectsWrongAnomalyRequest(String body) throws Exception {
        mvc.perform(json(post(OPS + "/anomalies"), body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SIM_INVALID_REQUEST"));

        verifyNoInteractions(switchAnomaly);
    }

    @Test
    @DisplayName("API-SIM-06 대상은 100개까지 받는다")
    void limitsAnomalyTargets() throws Exception {
        String body = """
                {"targetType":"DEVICE","targetIds":["%s"],"anomalyType":"LTE_DOWN","enabled":true}""";

        mvc.perform(json(post(OPS + "/anomalies"), body.formatted(String.join("\",\"", Collections.nCopies(100, "D")))))
                .andExpect(status().isOk());
        mvc.perform(json(post(OPS + "/anomalies"), body.formatted(String.join("\",\"", Collections.nCopies(101, "D")))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SIM_INVALID_REQUEST"));
    }

    @ParameterizedTest
    @CsvSource({"SIM_ANOMALY_TARGET_MISMATCH,400", "SIM_TARGET_NOT_FOUND,404"})
    @DisplayName("API-SIM-06 거절한 까닭을 명세의 상태와 오류 코드로 답한다")
    void answersRejectedAnomaly(SimulatorErrorCode code, int status) throws Exception {
        when(switchAnomaly.execute(any())).thenThrow(new BusinessException(code));

        mvc.perform(json(post(OPS + "/anomalies"), """
                        {"targetType":"BEACON","targetIds":["B1"],"anomalyType":"BEACON_OFF","enabled":true}"""))
                .andExpect(status().is(status))
                .andExpect(jsonPath("$.code").value(code.name()));
    }

    @Test
    @DisplayName("API-SIM-07 단말 목록을 한국 시각과 쪽 정보로 답하고, 빈 값도 필드를 남긴다")
    void listsDevices() throws Exception {
        when(listDevices.execute(any()))
                .thenReturn(new PageSlice<>(
                        List.of(DeviceResult.builder()
                                .deviceId("D1")
                                .bikeNo("001-000001")
                                .tenantId("001")
                                .locationType("WAREHOUSE")
                                .lockState("LOCKED")
                                .hasSession(false)
                                .pendingEventCount(2)
                                .ackedSeq(7)
                                .lastReportAt(UTC_TIME)
                                .anomalies(List.of(anomaly("LTE_DOWN")))
                                .keyFingerprint("f1")
                                .build()),
                        "next",
                        1));

        mvc.perform(asRoot(get(OPS + "/devices").param("tenantId", "001").param("size", "1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0]").value(aMapWithSize(14)))
                .andExpect(jsonPath("$.data[0].deviceId").value("D1"))
                .andExpect(jsonPath("$.data[0].stationId").value(nullValue()))
                .andExpect(jsonPath("$.data[0].latitude").value(nullValue()))
                .andExpect(jsonPath("$.data[0].hasSession").value(false))
                .andExpect(jsonPath("$.data[0].pendingEventCount").value(2))
                .andExpect(jsonPath("$.data[0].ackedSeq").value(7))
                .andExpect(jsonPath("$.data[0].lastReportAt").value(KOREAN_TIME))
                .andExpect(jsonPath("$.data[0].anomalies[0].anomalyType").value("LTE_DOWN"))
                .andExpect(jsonPath("$.data[0].anomalies[0].turnedOnAt").value(KOREAN_TIME))
                .andExpect(jsonPath("$.data[0].keyFingerprint").value("f1"))
                .andExpect(jsonPath("$.page.nextCursor").value("next"))
                .andExpect(jsonPath("$.page.size").value(1));
    }

    @Test
    @DisplayName("API-SIM-07 크기를 주지 않으면 50개다")
    void usesDefaultSize() throws Exception {
        when(listDevices.execute(any())).thenReturn(new PageSlice<>(List.of(), null, 50));

        mvc.perform(asRoot(get(OPS + "/devices").param("bikeNo", "001-000001"))).andExpect(status().isOk());

        ArgumentCaptor<ListDevicesCommand> command = ArgumentCaptor.captor();
        verify(listDevices).execute(command.capture());
        assertThat(command.getValue().getSize()).isEqualTo(50);
        assertThat(command.getValue().getBikeNo()).isEqualTo("001-000001");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/devices?tenantId=1",
                "/devices?bikeNo=1",
                "/devices?tenantId=001&size=0",
                "/devices?tenantId=001&size=201",
                "/beacons?tenantId=001&size=x",
                "/beacons?stationId=",
                "/mock-transactions?paymentId=",
                "/console-actions?targetType=NOBODY",
                "/console-actions?bikeNo=1"
            })
    @DisplayName("API-SIM-07·08·10·11 형식이 틀린 조건은 거절한다")
    void rejectsWrongConditions(String path) throws Exception {
        mvc.perform(asRoot(get(OPS + path)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SIM_INVALID_REQUEST"));
    }

    @Test
    @DisplayName("API-SIM-08 비콘 목록을 답한다")
    void listsBeacons() throws Exception {
        when(listBeacons.execute(any()))
                .thenReturn(new PageSlice<>(
                        List.of(BeaconResult.builder()
                                .beaconId("001-B1")
                                .tenantId("001")
                                .stationId("001-S1")
                                .status("REMOVED")
                                .anomalies(List.of())
                                .build()),
                        null,
                        50));

        mvc.perform(asRoot(get(OPS + "/beacons").param("stationId", "001-S1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0]").value(aMapWithSize(5)))
                .andExpect(jsonPath("$.data[0].beaconId").value("001-B1"))
                .andExpect(jsonPath("$.data[0].status").value("REMOVED"))
                .andExpect(jsonPath("$.page.nextCursor").value(nullValue()));
    }

    @Test
    @DisplayName("API-SIM-09 준비 상태를 명세의 필드 이름으로 답한다")
    void showsReadiness() throws Exception {
        when(getReadiness.execute())
                .thenReturn(GetReadinessResult.builder()
                        .waitingDeviceCount(3)
                        .waitingPendingEventCount(5)
                        .linkedDeviceCount(4)
                        .serverKeys(List.of(ServerKeyResult.builder()
                                .tenantId("009")
                                .isConfigured(false)
                                .signKeyIds(List.of("K1"))
                                .hasSealKey(true)
                                .build()))
                        .pgAnomalies(List.of(anomaly("ALL_NO_RESPONSE")))
                        .copySyncs(List.of(CopySyncResult.builder()
                                .tenantId("001")
                                .source("BIKE")
                                .lastSyncedAt(UTC_TIME)
                                .failCount(2)
                                .build()))
                        .build());

        mvc.perform(asRoot(get(OPS + "/readiness")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.waitingDeviceCount").value(3))
                .andExpect(jsonPath("$.data.waitingPendingEventCount").value(5))
                .andExpect(jsonPath("$.data.linkedDeviceCount").value(4))
                .andExpect(jsonPath("$.data.serverKeys[0]").value(aMapWithSize(4)))
                .andExpect(jsonPath("$.data.serverKeys[0].isConfigured").value(false))
                .andExpect(jsonPath("$.data.serverKeys[0].hasSealKey").value(true))
                .andExpect(jsonPath("$.data.pgAnomalies[0].anomalyType").value("ALL_NO_RESPONSE"))
                .andExpect(jsonPath("$.data.copySyncs[0].source").value("BIKE"))
                .andExpect(jsonPath("$.data.copySyncs[0].lastSyncedAt").value(KOREAN_TIME))
                .andExpect(jsonPath("$.data.copySyncs[0].failCount").value(2));
    }

    @Test
    @DisplayName("API-SIM-10 승인이 없으면 payment를 null로 답한다")
    void showsTransactions() throws Exception {
        MockCancelRecordResult cancel = MockCancelRecordResult.builder()
                .refundId("R1")
                .paymentId("P1")
                .cancelAmount(300)
                .result("CANCEL_DECLINED")
                .declineReason("NOT_APPROVED")
                .processedAt(UTC_TIME)
                .build();
        when(getMockTransactions.execute(null, "R1"))
                .thenReturn(GetMockTransactionsResult.builder()
                        .cancels(List.of(cancel))
                        .build());
        when(getMockTransactions.execute("P1", null))
                .thenReturn(GetMockTransactionsResult.builder()
                        .payment(MockPaymentRecordResult.builder()
                                .paymentId("P1")
                                .amount(1000)
                                .mockCard("LATE_APPROVE")
                                .result("APPROVED")
                                .requestedAt(UTC_TIME)
                                .visibleAt(UTC_TIME)
                                .canceledTotal(0)
                                .build())
                        .cancels(List.of())
                        .build());

        mvc.perform(asRoot(get(OPS + "/mock-transactions").param("refundId", "R1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(hasEntry("payment", null)))
                .andExpect(jsonPath("$.data.cancels[0].declineReason").value("NOT_APPROVED"))
                .andExpect(jsonPath("$.data.cancels[0].processedAt").value(KOREAN_TIME));
        mvc.perform(asRoot(get(OPS + "/mock-transactions").param("paymentId", "P1")))
                .andExpect(jsonPath("$.data.payment").value(aMapWithSize(7)))
                .andExpect(jsonPath("$.data.payment.visibleAt").value(KOREAN_TIME))
                .andExpect(jsonPath("$.data.cancels").isEmpty());
    }

    @Test
    @DisplayName("API-SIM-11 조작 기록의 detail을 JSON 객체 그대로 답한다")
    void listsActions() throws Exception {
        when(listConsoleActions.execute(any()))
                .thenReturn(new PageSlice<>(
                        List.of(ConsoleActionResult.builder()
                                .operatorId(ROOT)
                                .actionType("PLACE")
                                .targetType("DEVICE")
                                .targetId("D1")
                                .bikeNo("001-000001")
                                .detail(JsonMapper.shared().readTree("{\"placeType\":\"WAREHOUSE\"}"))
                                .actedAt(UTC_TIME)
                                .build()),
                        null,
                        50));

        mvc.perform(asRoot(get(OPS + "/console-actions").param("targetType", "DEVICE")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0]").value(aMapWithSize(7)))
                .andExpect(jsonPath("$.data[0].operatorId").value(ROOT))
                .andExpect(jsonPath("$.data[0].detail.placeType").value("WAREHOUSE"))
                .andExpect(jsonPath("$.data[0].actedAt").value(KOREAN_TIME));
    }

    private static AnomalyResult anomaly(String type) {
        return AnomalyResult.builder().anomalyType(type).turnedOnAt(UTC_TIME).build();
    }

    private static MockMultipartHttpServletRequestBuilder upload(String content) {
        return multipart(OPS + "/device-keys")
                .file(new MockMultipartFile("file", "keys.csv", "text/csv", content.getBytes(StandardCharsets.UTF_8)));
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return asRoot(request.contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static <B extends AbstractMockHttpServletRequestBuilder<B>> B asRoot(B request) {
        return request.with(TrustedRequests.fromGateway().user(UserRole.ROOT, ROOT));
    }
}
