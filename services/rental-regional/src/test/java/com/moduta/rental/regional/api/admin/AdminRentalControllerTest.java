package com.moduta.rental.regional.api.admin;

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
import com.moduta.rental.regional.api.admin.mapper.AdminRentalApiMapperImpl;
import com.moduta.rental.regional.api.central.CentralRentalController;
import com.moduta.rental.regional.application.rental.GetRental;
import com.moduta.rental.regional.application.rental.ListRentals;
import com.moduta.rental.regional.application.rental.dto.GetRentalResult;
import com.moduta.rental.regional.application.rental.dto.ListRentalsCommand;
import com.moduta.rental.regional.application.rental.dto.ListRentalsResult;
import com.moduta.rental.regional.config.RentalConfig;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.rental.RentalFee;
import com.moduta.rental.regional.domain.rental.RentalRecord;
import com.moduta.rental.regional.domain.rental.RentalStatus;
import com.moduta.rental.regional.domain.report.CorrectionEnd;
import com.moduta.rental.regional.domain.report.CorrectionEnd.Basis;
import com.moduta.rental.regional.domain.report.EventOrder;
import com.moduta.rental.regional.domain.report.LastLock;
import com.moduta.rental.regional.domain.report.UserReport;
import com.moduta.rental.regional.domain.report.UserReport.ReportType;
import com.moduta.rental.regional.domain.report.UserReport.TargetType;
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

@WebMvcTest({AdminRentalController.class, CentralRentalController.class})
@ActiveProfiles("test")
@Import({RentalConfig.class, AdminRentalApiMapperImpl.class})
class AdminRentalControllerTest {

    private static final String RENTAL = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String RETURN_STATION = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102";
    private static final OffsetDateTime STARTED_AT = OffsetDateTime.parse("2026-12-19T05:00:12Z");
    private static final OffsetDateTime ENDED_AT = OffsetDateTime.parse("2026-12-19T06:20:40Z");

    /** API 명세서 2.13의 응답 예시 */
    private static final String ENDED_ITEM = """
            "rentalId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","bikeNo":"001-000123","userMasked":"0193****2040",
            "status":"ENDED","usageStatus":null,"startedAt":"2026-12-19T14:00:12+09:00",
            "dueAt":"2026-12-19T15:00:12+09:00","endedAt":"2026-12-19T15:20:40+09:00",
            "rentStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
            "returnStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632102","endReason":"RETURNED",
            "feeRevision":1,"feeAmount":1000""";

    private static final String RIDING_ITEM = """
            "rentalId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","bikeNo":"001-000123","userMasked":"0193****2040",
            "status":"OVERDUE","usageStatus":"RIDING","startedAt":"2026-12-19T14:00:12+09:00",
            "dueAt":"2026-12-19T15:00:12+09:00","endedAt":null,
            "rentStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632101","returnStationId":null,"endReason":null,
            "feeRevision":0,"feeAmount":null""";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ListRentals listRentals;

    @MockitoBean
    GetRental getRental;

    @ParameterizedTest
    @ValueSource(strings = {"admin", "central"})
    @DisplayName("API-RNT-13 조건을 넘기고 명세의 예시대로 답한다")
    void listsRentals(String zone) throws Exception {
        when(listRentals.execute(any())).thenReturn(new ListRentalsResult(List.of(ended(), riding()), "NEXT", 2));

        send(
                        zone,
                        "?from=2026-12-19&to=2026-12-20&stationId=001-S1&endReason=RETURNED&status=ENDED"
                                + "&usageStatus=RIDING&cursor=PREV&size=2")
                .andExpect(status().isOk())
                .andExpect(content()
                        .json(
                                "{\"data\":[{" + ENDED_ITEM + "},{" + RIDING_ITEM
                                        + "}],\"page\":{\"nextCursor\":\"NEXT\",\"size\":2}}",
                                JsonCompareMode.STRICT));

        ArgumentCaptor<ListRentalsCommand> command = ArgumentCaptor.captor();
        verify(listRentals).execute(command.capture());
        assertThat(command.getValue().getFrom()).isEqualTo(LocalDate.parse("2026-12-19"));
        assertThat(command.getValue().getTo()).isEqualTo(LocalDate.parse("2026-12-20"));
        assertThat(command.getValue().getStationId()).isEqualTo("001-S1");
        assertThat(command.getValue().getEndReason()).isEqualTo(EndReason.RETURNED);
        assertThat(command.getValue().getStatus()).isEqualTo(RentalStatus.ENDED);
        assertThat(command.getValue().getUsageStatus()).isEqualTo(UsageStatus.RIDING);
        assertThat(command.getValue().getCursor()).isEqualTo("PREV");
        assertThat(command.getValue().getSize()).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"from=2026-02-30", "endReason=X", "status=X", "usageStatus=X", "size=0", "size=101"})
    @DisplayName("API-RNT-13 조건의 형식이 틀리면 400이고 기능을 부르지 않는다")
    void rejectsInvalidQuery(String query) throws Exception {
        for (String zone : List.of("admin", "central")) {
            send(zone, "?" + query)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("RNT_INVALID_REQUEST"));
        }
        verifyNoInteractions(listRentals);
    }

    @ParameterizedTest
    @ValueSource(strings = {"admin", "central"})
    @DisplayName("API-RNT-14 끝난 대여를 명세의 예시대로 답한다")
    void getsEndedRental(String zone) throws Exception {
        LastLock lastLock = new LastLock(new EventOrder(2, 44), ENDED_AT, "RETURNED", null, RETURN_STATION, 12);
        RentalFee fee = new RentalFee(1, 1000, EndReason.RETURNED, ENDED_AT, null, ENDED_AT.plusSeconds(5), "APPLIED");
        when(getRental.execute(RENTAL))
                .thenReturn(new GetRentalResult(ended(), List.of(fee), List.of(), lastLock, false, null));

        send(zone, "/" + RENTAL)
                .andExpect(status().isOk())
                .andExpect(content().json("{\"data\":{" + ENDED_ITEM + """
                ,"isTheftHold":false,"isLateReturn":true,"isFeePending":false,
                "lastLock":{"lockedAt":"2026-12-19T15:20:40+09:00","result":"RETURNED","denyReason":null,
                  "stationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632102","distanceM":12},
                "hasSessionEndEvidence":false,"correctionEnd":null,
                "fees":[{"revision":1,"amount":1000,"endReason":"RETURNED","endedAt":"2026-12-19T15:20:40+09:00",
                  "correctionCause":null,"confirmedAt":"2026-12-19T15:20:45+09:00","billingResult":"APPLIED"}],
                "reports":[]}}
                """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-RNT-14 진행 중인 대여는 지금 보정하면 적용될 종료 시각을 주고, 모르는 값은 null로 답한다")
    void getsRidingRental() throws Exception {
        UserReport report =
                new UserReport("001-P1", ReportType.RETURN_FAIL, TargetType.RENTAL, ENDED_AT, "RECEIVED", null, null);
        CorrectionEnd correctionEnd = new CorrectionEnd(Basis.SITE_CHECK, null, ENDED_AT.plusMinutes(5));
        when(getRental.execute(RENTAL))
                .thenReturn(new GetRentalResult(riding(), List.of(), List.of(report), null, null, correctionEnd));

        send("admin", "/" + RENTAL)
                .andExpect(status().isOk())
                .andExpect(content().json("{\"data\":{" + RIDING_ITEM + """
                ,"isTheftHold":true,"isLateReturn":null,"isFeePending":false,"lastLock":null,
                "hasSessionEndEvidence":null,
                "correctionEnd":{"basis":"SITE_CHECK","endedAt":null,"lastUnlockedAt":"2026-12-19T15:25:40+09:00"},
                "fees":[],
                "reports":[{"reportId":"001-P1","reportType":"RETURN_FAIL","reportedAt":"2026-12-19T15:20:40+09:00",
                  "status":"RECEIVED","resolution":null,"resolvedAt":null}]}}
                """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("D-RNT-215 이관 대여는 반납 예정 시각과 늦은 반납 표시를 null로 답한다")
    void answersMigratedRental() throws Exception {
        RentalRecord migrated = rental().status(RentalStatus.ENDED)
                .dueAt(null)
                .endedAt(ENDED_AT)
                .returnStationId(RETURN_STATION)
                .endReason(EndReason.RETURNED)
                .feeAmount(1000)
                .build();
        when(listRentals.execute(any())).thenReturn(new ListRentalsResult(List.of(migrated), null, 20));
        when(getRental.execute(RENTAL))
                .thenReturn(new GetRentalResult(migrated, List.of(), List.of(), null, null, null));

        send("admin", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].dueAt").value((Object) null))
                .andExpect(jsonPath("$.data[0].feeRevision").value(0));
        send("admin", "/" + RENTAL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.dueAt").value((Object) null))
                .andExpect(jsonPath("$.data.isLateReturn").value((Object) null))
                .andExpect(jsonPath("$.data.hasSessionEndEvidence").value((Object) null));
    }

    @Test
    @DisplayName("API-RNT-14 없는 대여 번호면 404로 답한다")
    void answersNotFound() throws Exception {
        when(getRental.execute(any())).thenThrow(new BusinessException(RentalErrorCode.RNT_RENTAL_NOT_FOUND));

        send("central", "/" + RENTAL)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RNT_RENTAL_NOT_FOUND"));
    }

    @ParameterizedTest
    @CsvSource({"''", "/001-R1"})
    @DisplayName("F-RNT-12 E1 소속이 다른 지자체의 관리자면 403이고 기능을 부르지 않는다")
    void rejectsOtherTenantAdmin(String path) throws Exception {
        mvc.perform(get("/admin/rental/rentals" + path)
                        .with(TrustedRequests.fromGateway()
                                .tenant(TestNumbers.SEOUL)
                                .user(UserRole.TENANT_MASTER, "ADMIN")
                                .userTenant(TestNumbers.DAEJEON)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RNT_ACCESS_DENIED"));
        verifyNoInteractions(listRentals, getRental);
    }

    private ResultActions send(String zone, String path) throws Exception {
        TrustedRequests request = TrustedRequests.fromGateway().tenant(TestNumbers.SEOUL);
        if (zone.equals("admin")) {
            request.user(UserRole.TENANT_GENERAL, "ADMIN").userTenant(TestNumbers.SEOUL);
        } else {
            request.user(UserRole.CENTRAL_GENERAL, "ADMIN");
        }
        return mvc.perform(get("/" + zone + "/rental/rentals" + path).with(request));
    }

    private static RentalRecord ended() {
        return rental().status(RentalStatus.ENDED)
                .endedAt(ENDED_AT)
                .returnStationId(RETURN_STATION)
                .endReason(EndReason.RETURNED)
                .feeRevision(1)
                .feeAmount(1000)
                .lateReturn(true)
                .build();
    }

    private static RentalRecord riding() {
        return rental().status(RentalStatus.OVERDUE)
                .usageStatus(UsageStatus.RIDING)
                .theftHold(true)
                .build();
    }

    private static RentalRecord.RentalRecordBuilder rental() {
        return RentalRecord.builder()
                .rentalId(RENTAL)
                .bikeNo("001-000123")
                .userMasked("0193****2040")
                .startedAt(STARTED_AT)
                .dueAt(OffsetDateTime.parse("2026-12-19T06:00:12Z"))
                .rentStationId("001-0193d4e7-1da0-7fa4-a501-f4c7b1632101");
    }
}
