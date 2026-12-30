package com.moduta.rental.central.api.me;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.rental.central.api.me.mapper.MeRentalHistoryApiMapperImpl;
import com.moduta.rental.central.application.history.GetMyRide;
import com.moduta.rental.central.application.history.ListMyRides;
import com.moduta.rental.central.application.history.dto.GetMyRideResult;
import com.moduta.rental.central.application.history.dto.ListMyRidesCommand;
import com.moduta.rental.central.application.history.dto.ListMyRidesResult;
import com.moduta.rental.central.application.history.dto.MyRideResult;
import com.moduta.rental.central.config.RentalConfig;
import com.moduta.rental.central.domain.RentalErrorCode;
import com.moduta.rental.central.domain.history.DetailSource;
import com.moduta.rental.central.domain.history.EndReason;
import com.moduta.rental.central.domain.history.RideHistory;
import com.moduta.rental.central.domain.history.RideReport;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(MeRentalHistoryController.class)
@ActiveProfiles("test")
@Import({RentalConfig.class, MeRentalHistoryApiMapperImpl.class})
class MeRentalHistoryControllerTest {

    private static final String USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632040";
    private static final String RIDE = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String RENT_STATION = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632101";
    private static final String RETURN_STATION = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102";
    private static final OffsetDateTime STARTED_AT = OffsetDateTime.parse("2026-12-19T05:00:12Z");
    private static final OffsetDateTime ENDED_AT = OffsetDateTime.parse("2026-12-19T06:20:40Z");

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ListMyRides listMyRides;

    @MockitoBean
    GetMyRide getMyRide;

    @Test
    @DisplayName("API-RNT-24 로그인한 회원의 번호와 조건을 넘기고 명세의 예시대로 답한다")
    void listsRides() throws Exception {
        MyRideResult recent = MyRideResult.builder()
                .rideId(RIDE)
                .tenantId("001")
                .bikeNo("001-000123")
                .startedAt(STARTED_AT)
                .endedAt(ENDED_AT)
                .rentStationId(RENT_STATION)
                .returnStationId(RETURN_STATION)
                .endReason(EndReason.RETURNED)
                .feeAmount(1000)
                .detailSource(DetailSource.REGION)
                .build();
        MyRideResult old = MyRideResult.builder()
                .rideId("001-0193d4e7-1da0-7fa4-a501-f4c7b1632610")
                .tenantId("001")
                .startedAt(OffsetDateTime.parse("2025-11-02T00:00:00Z"))
                .endedAt(OffsetDateTime.parse("2025-11-02T00:40:00Z"))
                .feeAmount(1000)
                .legacyFeeUnit("KRW")
                .build();
        when(listMyRides.execute(any())).thenReturn(new ListMyRidesResult(List.of(recent, old), "NEXT", 2));

        send("/me/rental-history/rides?from=2026-10-01&to=2026-12-19&cursor=PREV&size=2")
                .andExpect(status().isOk())
                .andExpect(content().json("""
                {"data":[
                  {"rideId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","tenantId":"001","bikeNo":"001-000123",
                   "startedAt":"2026-12-19T14:00:12+09:00","endedAt":"2026-12-19T15:20:40+09:00",
                   "rentStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
                   "returnStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632102","endReason":"RETURNED",
                   "feeAmount":1000,"legacyFeeUnit":null,"detailSource":"REGION"},
                  {"rideId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632610","tenantId":"001","bikeNo":null,
                   "startedAt":"2025-11-02T09:00:00+09:00","endedAt":"2025-11-02T09:40:00+09:00",
                   "rentStationId":null,"returnStationId":null,"endReason":null,
                   "feeAmount":1000,"legacyFeeUnit":"KRW","detailSource":null}],
                 "page":{"nextCursor":"NEXT","size":2}}
                """, JsonCompareMode.STRICT));

        ArgumentCaptor<ListMyRidesCommand> command = ArgumentCaptor.captor();
        verify(listMyRides).execute(command.capture());
        assertThat(command.getValue().getUserId()).isEqualTo(USER);
        assertThat(command.getValue().getFrom()).isEqualTo(LocalDate.parse("2026-10-01"));
        assertThat(command.getValue().getTo()).isEqualTo(LocalDate.parse("2026-12-19"));
        assertThat(command.getValue().getCursor()).isEqualTo("PREV");
        assertThat(command.getValue().getSize()).isEqualTo(2);
    }

    @Test
    @DisplayName("API-RNT-24 조건을 보내지 않으면 비워 넘기고 쪽 크기는 20이다")
    void usesDefaults() throws Exception {
        when(listMyRides.execute(any())).thenReturn(new ListMyRidesResult(List.of(), null, 20));

        send("/me/rental-history/rides")
                .andExpect(status().isOk())
                .andExpect(content().json("""
                {"data":[],"page":{"nextCursor":null,"size":20}}""", JsonCompareMode.STRICT));

        ArgumentCaptor<ListMyRidesCommand> command = ArgumentCaptor.captor();
        verify(listMyRides).execute(command.capture());
        assertThat(command.getValue().getFrom()).isNull();
        assertThat(command.getValue().getTo()).isNull();
        assertThat(command.getValue().getCursor()).isNull();
        assertThat(command.getValue().getSize()).isEqualTo(20);
    }

    @ParameterizedTest
    @ValueSource(strings = {"from=20261001", "from=2026-02-30", "to=어제", "size=0", "size=101", "size=many"})
    @DisplayName("API-RNT-24 날짜나 쪽 크기의 형식이 틀리면 400이고 기능을 부르지 않는다")
    void rejectsInvalidQuery(String query) throws Exception {
        send("/me/rental-history/rides?" + query)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RNT_INVALID_REQUEST"));
        verifyNoInteractions(listMyRides);
    }

    @Test
    @DisplayName("F-RNT-11 E1 조회 기간이 1년을 넘으면 400 RNT_PERIOD_TOO_LONG으로 답한다")
    void answersPeriodTooLong() throws Exception {
        when(listMyRides.execute(any())).thenThrow(new BusinessException(RentalErrorCode.RNT_PERIOD_TOO_LONG));

        send("/me/rental-history/rides?from=2025-01-01&to=2026-12-19")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RNT_PERIOD_TOO_LONG"));
    }

    @Test
    @DisplayName("API-RNT-25 대상 지자체와 대여 번호, 로그인한 회원의 번호를 넘기고 상세와 대여소 이름을 답한다")
    void getsRide() throws Exception {
        RideHistory ride = RideHistory.builder()
                .rideId(RIDE)
                .tenantId("001")
                .userMasked("0193****2040")
                .bikeNo("001-000123")
                .startedAt(STARTED_AT)
                .endedAt(ENDED_AT)
                .rentStationId(RENT_STATION)
                .returnStationId(RETURN_STATION)
                .rentStationName("시청역 1번 출구")
                .returnStationName("광화문 광장")
                .endReason(EndReason.RETURNED)
                .feeRevision(1)
                .feeAmount(1000)
                .switched(true)
                .build();
        RideReport report =
                new RideReport("001-P1", "RETURN_FAIL", ENDED_AT, "FIXED", "RETURN_FIX", ENDED_AT.plusHours(1));
        when(getMyRide.execute(TestNumbers.SEOUL, RIDE, USER)).thenReturn(new GetMyRideResult(ride, List.of(report)));

        send("/me/rental-history/rides/" + RIDE)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                {"data":{"rideId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","tenantId":"001","bikeNo":"001-000123",
                 "startedAt":"2026-12-19T14:00:12+09:00","endedAt":"2026-12-19T15:20:40+09:00",
                 "rentStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
                 "returnStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632102","endReason":"RETURNED",
                 "feeAmount":1000,"legacyFeeUnit":null,
                 "reports":[{"reportId":"001-P1","reportType":"RETURN_FAIL","reportedAt":"2026-12-19T15:20:40+09:00",
                   "status":"FIXED","resolution":"RETURN_FIX","resolvedAt":"2026-12-19T16:20:40+09:00"}],
                 "rentStationName":"시청역 1번 출구","returnStationName":"광화문 광장"}}
                """, JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @CsvSource({"RNT_DETAIL_NOT_SWITCHED,409", "RNT_RIDE_NOT_FOUND,404"})
    @DisplayName("API-RNT-25 전환 전이면 409, 없는 내역이면 404로 답한다")
    void answersRejection(RentalErrorCode code, int httpStatus) throws Exception {
        when(getMyRide.execute(any(), any(), any())).thenThrow(new BusinessException(code));

        send("/me/rental-history/rides/" + RIDE)
                .andExpect(status().is(httpStatus))
                .andExpect(jsonPath("$.code").value(code.name()));
    }

    private ResultActions send(String url) throws Exception {
        return mvc.perform(get(url).with(
                        TrustedRequests.fromGateway().tenant(TestNumbers.SEOUL).user(UserRole.CITIZEN, USER)));
    }
}
