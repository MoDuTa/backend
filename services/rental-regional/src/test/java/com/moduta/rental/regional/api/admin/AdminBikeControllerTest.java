package com.moduta.rental.regional.api.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.rental.regional.api.admin.mapper.AdminBikeApiMapperImpl;
import com.moduta.rental.regional.api.central.CentralBikeController;
import com.moduta.rental.regional.application.bike.ListBikes;
import com.moduta.rental.regional.application.bike.ListUnrecoveredBikes;
import com.moduta.rental.regional.application.bike.ListUsageHistories;
import com.moduta.rental.regional.application.bike.RestoreFoundBike;
import com.moduta.rental.regional.application.bike.dto.ListBikesResult;
import com.moduta.rental.regional.application.bike.dto.ListUnrecoveredBikesCommand;
import com.moduta.rental.regional.application.bike.dto.ListUnrecoveredBikesResult;
import com.moduta.rental.regional.application.bike.dto.ListUsageHistoriesResult;
import com.moduta.rental.regional.application.bike.dto.RestoreFoundBikeCommand;
import com.moduta.rental.regional.application.bike.dto.RestoreFoundBikeResult;
import com.moduta.rental.regional.config.RentalConfig;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.BikeFilter;
import com.moduta.rental.regional.domain.bike.BikeRecord;
import com.moduta.rental.regional.domain.bike.UnrecoveredBike;
import com.moduta.rental.regional.domain.bike.UnrecoveredReason;
import com.moduta.rental.regional.domain.bike.UsageHistory;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import java.time.LocalDate;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest({AdminBikeController.class, CentralBikeController.class})
@ActiveProfiles("test")
@Import({RentalConfig.class, AdminBikeApiMapperImpl.class})
class AdminBikeControllerTest {

    private static final String ADMIN = "0193d4e7-1da0-7fa4-a501-f4c7b1632060";
    private static final String STATION = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ListBikes listBikes;

    @MockitoBean
    ListUsageHistories listUsageHistories;

    @MockitoBean
    ListUnrecoveredBikes listUnrecoveredBikes;

    @MockitoBean
    RestoreFoundBike restoreFoundBike;

    @ParameterizedTest
    @ValueSource(strings = {"admin", "central"})
    @DisplayName("API-RNT-15 조건을 넘기고 명세의 예시대로 답한다")
    void listsBikes(String zone) throws Exception {
        BikeFilter filter = new BikeFilter("001-000123", STATION, UsageStatus.IDLE, false);
        when(listBikes.execute(filter, "C", 1))
                .thenReturn(new ListBikesResult(
                        List.of(BikeRecord.builder()
                                .bikeNo("001-000123")
                                .usageStatus(UsageStatus.IDLE)
                                .currentStationId(STATION)
                                .lastLatitude(37.5665)
                                .lastLongitude(126.978)
                                .locatedAt(OffsetDateTime.parse("2026-12-19T06:30:00Z"))
                                .lteReceivedAt(OffsetDateTime.parse("2026-12-19T06:30:00Z"))
                                .build()),
                        "N",
                        1));

        send(
                        zone,
                        "/bikes?bikeNo=001-000123&stationId=" + STATION
                                + "&usageStatus=IDLE&isSignalLost=false&cursor=C&size=1")
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":[{"bikeNo":"001-000123","usageStatus":"IDLE","unrecoveredReason":null,
                          "currentStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632102","lastLatitude":37.5665,
                          "lastLongitude":126.978,"locatedAt":"2026-12-19T15:30:00+09:00","isSignalLost":false,
                          "lteReceivedAt":"2026-12-19T15:30:00+09:00","isLongUnrecovered":false,
                          "hasPendingRestriction":false}],
                         "page":{"nextCursor":"N","size":1}}
                        """, JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @ValueSource(strings = {"admin", "central"})
    @DisplayName("API-RNT-16 명세의 예시대로 답하고 이력 번호는 문자열이다")
    void listsHistories(String zone) throws Exception {
        when(listUsageHistories.execute("001-000123", null, 20))
                .thenReturn(new ListUsageHistoriesResult(
                        List.of(UsageHistory.builder()
                                .historyId(8841)
                                .changedAt(OffsetDateTime.parse("2026-12-19T06:20:45Z"))
                                .fromStatus(UsageStatus.RIDING)
                                .toStatus(UsageStatus.IDLE)
                                .toStationId(STATION)
                                .causeType("RETURNED")
                                .causeId("001-0193d4e7-1da0-7fa4-a501-f4c7b1632001")
                                .build()),
                        null,
                        20));

        send(zone, "/bikes/001-000123/usage-histories")
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":[{"historyId":"8841","changedAt":"2026-12-19T15:20:45+09:00","fromStatus":"RIDING",
                          "toStatus":"IDLE","toReason":null,"fromStationId":null,
                          "toStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632102","causeType":"RETURNED",
                          "causeId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","actorId":null}],
                         "page":{"nextCursor":null,"size":20}}
                        """, JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @ValueSource(strings = {"admin", "central"})
    @DisplayName("API-RNT-17 조건을 넘기고 명세의 예시대로 답한다")
    void listsUnrecovered(String zone) throws Exception {
        when(listUnrecoveredBikes.execute(any()))
                .thenReturn(new ListUnrecoveredBikesResult(
                        List.of(UnrecoveredBike.builder()
                                .bikeNo("001-000124")
                                .unrecoveredReason(UnrecoveredReason.LOST)
                                .unrecoveredAt(OffsetDateTime.parse("2026-12-18T00:10:00Z"))
                                .causeType("AUTO_LOST")
                                .lostCause("AUTO")
                                .preLostStationId("001-0193d4e7-1da0-7fa4-a501-f4c7b1632101")
                                .lastLatitude(37.5651)
                                .lastLongitude(126.9895)
                                .locatedAt(OffsetDateTime.parse("2026-12-17T00:00:00Z"))
                                .signalLost(true)
                                .build()),
                        null,
                        1));

        send(
                        zone,
                        "/unrecovered-bikes?unrecoveredReason=LOST&isLongUnrecovered=false&from=2026-12-17&to=2026-12-18"
                                + "&cursor=C&size=1")
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":[{"bikeNo":"001-000124","unrecoveredReason":"LOST",
                          "unrecoveredAt":"2026-12-18T09:10:00+09:00","causeType":"AUTO_LOST","causeId":null,
                          "lostCause":"AUTO","preLostStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
                          "lastLatitude":37.5651,"lastLongitude":126.9895,"locatedAt":"2026-12-17T09:00:00+09:00",
                          "isSignalLost":true,"isLongUnrecovered":false,"recoveryFailedAt":null}],
                         "page":{"nextCursor":null,"size":1}}
                        """, JsonCompareMode.STRICT));

        ArgumentCaptor<ListUnrecoveredBikesCommand> command = ArgumentCaptor.captor();
        verify(listUnrecoveredBikes).execute(command.capture());
        assertThat(command.getValue().getUnrecoveredReason()).isEqualTo(UnrecoveredReason.LOST);
        assertThat(command.getValue().getIsLongUnrecovered()).isFalse();
        assertThat(command.getValue().getFrom()).isEqualTo(LocalDate.parse("2026-12-17"));
        assertThat(command.getValue().getTo()).isEqualTo(LocalDate.parse("2026-12-18"));
        assertThat(command.getValue().getCursor()).isEqualTo("C");
        assertThat(command.getValue().getSize()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/bikes?bikeNo=123",
                "/bikes?usageStatus=OTHER",
                "/bikes?isSignalLost=maybe",
                "/bikes?size=0",
                "/bikes?size=101",
                "/bikes/001-000123/usage-histories?size=101",
                "/unrecovered-bikes?unrecoveredReason=OTHER",
                "/unrecovered-bikes?from=2026-13-01",
                "/unrecovered-bikes?size=101"
            })
    @DisplayName("API-RNT-15~17 값이 틀린 조건은 400으로 답한다")
    void rejectsConditions(String path) throws Exception {
        for (String zone : new String[] {"admin", "central"}) {
            send(zone, path)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("RNT_INVALID_REQUEST"));
        }
        verifyNoInteractions(listBikes, listUsageHistories, listUnrecoveredBikes);
    }

    @Test
    @DisplayName("API-RNT-16 없는 자전거는 404로 답한다")
    void answersNotFound() throws Exception {
        when(listUsageHistories.execute(anyString(), any(), anyInt()))
                .thenThrow(new BusinessException(RentalErrorCode.RNT_BIKE_NOT_FOUND));

        send("admin", "/bikes/001-999999/usage-histories")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RNT_BIKE_NOT_FOUND"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/bikes", "/bikes/001-000123/usage-histories", "/unrecovered-bikes"})
    @DisplayName("R-RNT-13, F-RNT-14 E1 다른 지자체의 관리자는 403으로 거절한다")
    void rejectsOtherTenantAdmin(String path) throws Exception {
        mvc.perform(get("/admin/rental" + path)
                        .with(TrustedRequests.fromGateway()
                                .tenant(TestNumbers.SEOUL)
                                .user(UserRole.TENANT_GENERAL, ADMIN)
                                .userTenant(TestNumbers.DAEJEON)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RNT_ACCESS_DENIED"));
        verifyNoInteractions(listBikes, listUsageHistories, listUnrecoveredBikes);
    }

    @Test
    @DisplayName("API-RNT-22 처리하는 관리자와 함께 발견 처리를 넘기고 명세의 예시대로 답한다")
    void restoresFoundBike() throws Exception {
        when(restoreFoundBike.execute(any()))
                .thenReturn(new RestoreFoundBikeResult("001-000124", UsageStatus.IDLE, STATION, false));

        find("""
                {"stationId":"%s","memo":"대여소 뒤편에서 발견"}""".formatted(STATION), TestNumbers.SEOUL)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"bikeNo":"001-000124","usageStatus":"IDLE",
                         "currentStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632102","isLongUnrecovered":false}}
                        """, JsonCompareMode.STRICT));

        ArgumentCaptor<RestoreFoundBikeCommand> command = ArgumentCaptor.captor();
        verify(restoreFoundBike).execute(command.capture());
        assertThat(command.getValue())
                .usingRecursiveComparison()
                .isEqualTo(RestoreFoundBikeCommand.builder()
                        .bikeNo("001-000124")
                        .stationId(STATION)
                        .memo("대여소 뒤편에서 발견")
                        .adminId(ADMIN)
                        .build());
    }

    @Test
    @DisplayName("API-RNT-22 발견 대여소가 없거나 비었거나 메모가 500자를 넘으면 400이다")
    void rejectsInvalidFinding() throws Exception {
        for (String body : new String[] {
            "{}",
            "{\"stationId\":\" \"}",
            "{\"stationId\":\"%s\"}".formatted("가".repeat(41)),
            "{\"stationId\":\"%s\",\"memo\":\"%s\"}".formatted(STATION, "가".repeat(501))
        }) {
            find(body, TestNumbers.SEOUL)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("RNT_INVALID_REQUEST"));
        }
        verifyNoInteractions(restoreFoundBike);
    }

    @Test
    @DisplayName("R-RNT-13 다른 지자체의 관리자가 발견 처리를 하면 403으로 거절한다")
    void rejectsFindingOfOtherTenantAdmin() throws Exception {
        find("{\"stationId\":\"%s\"}".formatted(STATION), TestNumbers.DAEJEON)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RNT_ACCESS_DENIED"));
        verifyNoInteractions(restoreFoundBike);
    }

    @Test
    @DisplayName("API-RNT-22 중앙 관리자가 발견 처리를 하면 403으로 거절한다")
    void rejectsFindingOfCentralAdmin() throws Exception {
        mvc.perform(post("/admin/rental/bikes/001-000124/findings")
                        .with(TrustedRequests.fromGateway()
                                .tenant(TestNumbers.SEOUL)
                                .user(UserRole.CENTRAL_GENERAL, ADMIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"stationId\":\"%s\"}".formatted(STATION)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RNT_ACCESS_DENIED"));
        verifyNoInteractions(restoreFoundBike);
    }

    @ParameterizedTest
    @CsvSource({
        "RNT_BIKE_NOT_FOUND,404",
        "RNT_STATION_NOT_FOUND,404",
        "RNT_BIKE_NOT_UNRECOVERED,409",
        "RNT_TENANT_ENDED,409"
    })
    @DisplayName("API-RNT-22 발견 처리를 거절하면 명세의 오류 코드로 답한다")
    void answersFindingErrors(RentalErrorCode code, int httpStatus) throws Exception {
        when(restoreFoundBike.execute(any())).thenThrow(new BusinessException(code));

        find("{\"stationId\":\"%s\"}".formatted(STATION), TestNumbers.SEOUL)
                .andExpect(status().is(httpStatus))
                .andExpect(jsonPath("$.code").value(code.name()));
    }

    private ResultActions find(String body, TenantId adminTenant) throws Exception {
        return mvc.perform(post("/admin/rental/bikes/001-000124/findings")
                .with(TrustedRequests.fromGateway()
                        .tenant(TestNumbers.SEOUL)
                        .user(UserRole.TENANT_GENERAL, ADMIN)
                        .userTenant(adminTenant))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions send(String zone, String path) throws Exception {
        TrustedRequests user = TrustedRequests.fromGateway().tenant(TestNumbers.SEOUL);
        if (zone.equals("admin")) {
            user.user(UserRole.TENANT_GENERAL, ADMIN).userTenant(TestNumbers.SEOUL);
        } else {
            user.user(UserRole.CENTRAL_GENERAL, ADMIN);
        }
        return mvc.perform(get("/" + zone + "/rental" + path).with(user));
    }
}
