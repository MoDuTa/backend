package com.moduta.rental.central.api.admin;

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
import com.moduta.rental.central.api.admin.mapper.AdminRentalHistoryApiMapperImpl;
import com.moduta.rental.central.api.central.CentralRentalHistoryController;
import com.moduta.rental.central.application.history.GetPreservedRental;
import com.moduta.rental.central.application.history.ListPreservedRentals;
import com.moduta.rental.central.application.history.dto.GetPreservedRentalResult;
import com.moduta.rental.central.application.history.dto.ListPreservedRentalsCommand;
import com.moduta.rental.central.application.history.dto.ListPreservedRentalsResult;
import com.moduta.rental.central.config.RentalConfig;
import com.moduta.rental.central.domain.RentalErrorCode;
import com.moduta.rental.central.domain.history.EndReason;
import com.moduta.rental.central.domain.history.RideFeeRevision;
import com.moduta.rental.central.domain.history.RideHistory;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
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

@WebMvcTest({AdminRentalHistoryController.class, CentralRentalHistoryController.class})
@ActiveProfiles("test")
@Import({RentalConfig.class, AdminRentalHistoryApiMapperImpl.class})
class AdminRentalHistoryControllerTest {

    private static final String RIDE = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final OffsetDateTime ENDED_AT = OffsetDateTime.parse("2026-12-19T06:20:40Z");

    /** API 명세서 2.26의 응답 예시 */
    private static final String ITEM = """
            "rentalId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","bikeNo":"001-000123","userMasked":"0193****2040",
            "status":"ENDED","usageStatus":null,"startedAt":"2026-12-19T14:00:12+09:00",
            "dueAt":"2026-12-19T15:00:12+09:00","endedAt":"2026-12-19T15:20:40+09:00",
            "rentStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
            "returnStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632102","endReason":"RETURNED",
            "feeRevision":1,"feeAmount":1000""";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ListPreservedRentals listPreservedRentals;

    @MockitoBean
    GetPreservedRental getPreservedRental;

    @ParameterizedTest
    @ValueSource(strings = {"admin", "central"})
    @DisplayName("API-RNT-26 대상 지자체와 조건을 넘기고 명세의 예시대로 답한다")
    void listsRentals(String zone) throws Exception {
        when(listPreservedRentals.execute(any())).thenReturn(new ListPreservedRentalsResult(List.of(ride()), null, 1));

        send(zone, "?from=2026-12-01&to=2026-12-19&stationId=001-S1&endReason=RETURNED&cursor=PREV&size=1")
                .andExpect(status().isOk())
                .andExpect(content()
                        .json(
                                "{\"data\":[{" + ITEM + "}],\"page\":{\"nextCursor\":null,\"size\":1}}",
                                JsonCompareMode.STRICT));

        ArgumentCaptor<ListPreservedRentalsCommand> command = ArgumentCaptor.captor();
        verify(listPreservedRentals).execute(command.capture());
        assertThat(command.getValue().getTenantId()).isEqualTo(TestNumbers.SEOUL);
        assertThat(command.getValue().getFrom()).isEqualTo(LocalDate.parse("2026-12-01"));
        assertThat(command.getValue().getTo()).isEqualTo(LocalDate.parse("2026-12-19"));
        assertThat(command.getValue().getStationId()).isEqualTo("001-S1");
        assertThat(command.getValue().getEndReason()).isEqualTo(EndReason.RETURNED);
        assertThat(command.getValue().getCursor()).isEqualTo("PREV");
        assertThat(command.getValue().getSize()).isOne();
    }

    @ParameterizedTest
    @CsvSource({
        "admin,status=ENDED",
        "central,status=ENDED",
        "admin,usageStatus=RIDING",
        "central,usageStatus=RIDING",
        "admin,endReason=UNKNOWN",
        "central,from=2026-13-01",
        "central,size=101"
    })
    @DisplayName("API-RNT-26 상태 조건을 보내거나 형식이 틀리면 400이고 기능을 부르지 않는다")
    void rejectsInvalidQuery(String zone, String query) throws Exception {
        send(zone, "?" + query)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RNT_INVALID_REQUEST"));
        verifyNoInteractions(listPreservedRentals);
    }

    @ParameterizedTest
    @ValueSource(strings = {"admin", "central"})
    @DisplayName("API-RNT-27 차수별 요금과 대여소 이름을 붙이고, 보존하지 않는 항목은 null로 답한다")
    void getsRental(String zone) throws Exception {
        RideFeeRevision fee =
                new RideFeeRevision(1, 1000, EndReason.RETURNED, ENDED_AT, null, ENDED_AT.plusSeconds(5), "APPLIED");
        when(getPreservedRental.execute(TestNumbers.SEOUL, RIDE))
                .thenReturn(new GetPreservedRentalResult(ride(), List.of(fee), List.of()));

        send(zone, "/" + RIDE)
                .andExpect(status().isOk())
                .andExpect(content().json("{\"data\":{" + ITEM + """
                ,"isTheftHold":false,"isLateReturn":true,"isFeePending":false,"lastLock":null,
                "hasSessionEndEvidence":null,"correctionEnd":null,
                "fees":[{"revision":1,"amount":1000,"endReason":"RETURNED","endedAt":"2026-12-19T15:20:40+09:00",
                  "correctionCause":null,"confirmedAt":"2026-12-19T15:20:45+09:00","billingResult":"APPLIED"}],
                "reports":[],"rentStationName":"시청역 1번 출구","returnStationName":"광화문 광장"}}
                """, JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @CsvSource({"RNT_DETAIL_NOT_SWITCHED,409", "RNT_RIDE_NOT_FOUND,404"})
    @DisplayName("API-RNT-27 전환 전이면 409, 없는 내역이면 404로 답한다")
    void answersRejection(RentalErrorCode code, int httpStatus) throws Exception {
        when(getPreservedRental.execute(any(), any())).thenThrow(new BusinessException(code));

        send("central", "/" + RIDE)
                .andExpect(status().is(httpStatus))
                .andExpect(jsonPath("$.code").value(code.name()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/" + RIDE})
    @DisplayName("F-RNT-12 E1 소속이 다른 지자체의 관리자면 403이고 기능을 부르지 않는다")
    void rejectsOtherTenantAdmin(String path) throws Exception {
        mvc.perform(get("/admin/rental-history/rentals" + path)
                        .with(TrustedRequests.fromGateway()
                                .tenant(TestNumbers.SEOUL)
                                .user(UserRole.TENANT_MASTER, "ADMIN")
                                .userTenant(TestNumbers.DAEJEON)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RNT_ACCESS_DENIED"));
        verifyNoInteractions(listPreservedRentals, getPreservedRental);
    }

    private ResultActions send(String zone, String path) throws Exception {
        TrustedRequests request = TrustedRequests.fromGateway().tenant(TestNumbers.SEOUL);
        if (zone.equals("admin")) {
            request.user(UserRole.TENANT_GENERAL, "ADMIN").userTenant(TestNumbers.SEOUL);
        } else {
            request.user(UserRole.CENTRAL_GENERAL, "ADMIN");
        }
        return mvc.perform(get("/" + zone + "/rental-history/rentals" + path).with(request));
    }

    private static RideHistory ride() {
        return RideHistory.builder()
                .rideId(RIDE)
                .tenantId("001")
                .userMasked("0193****2040")
                .bikeNo("001-000123")
                .startedAt(OffsetDateTime.parse("2026-12-19T05:00:12Z"))
                .dueAt(OffsetDateTime.parse("2026-12-19T06:00:12Z"))
                .endedAt(ENDED_AT)
                .rentStationId("001-0193d4e7-1da0-7fa4-a501-f4c7b1632101")
                .returnStationId("001-0193d4e7-1da0-7fa4-a501-f4c7b1632102")
                .rentStationName("시청역 1번 출구")
                .returnStationName("광화문 광장")
                .endReason(EndReason.RETURNED)
                .lateReturn(true)
                .feeRevision(1)
                .feeAmount(1000)
                .switched(true)
                .build();
    }
}
