package com.moduta.rental.regional.api.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.rental.regional.api.internal.mapper.InternalDailyRentalApiMapperImpl;
import com.moduta.rental.regional.application.daily.CountDailyRentals;
import com.moduta.rental.regional.application.daily.ListDailyRentals;
import com.moduta.rental.regional.application.daily.ListUnusedFixes;
import com.moduta.rental.regional.application.daily.dto.CountDailyRentalsResult;
import com.moduta.rental.regional.application.daily.dto.ListDailyRentalsResult;
import com.moduta.rental.regional.application.daily.dto.ListUnusedFixesResult;
import com.moduta.rental.regional.config.RentalConfig;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.rental.DailyCount;
import com.moduta.rental.regional.domain.rental.DailyRental;
import com.moduta.rental.regional.domain.rental.DailyUsage;
import com.moduta.rental.regional.domain.rental.DatePeriod;
import com.moduta.rental.regional.domain.rental.UnusedFix;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(InternalDailyRentalController.class)
@ActiveProfiles("test")
@Import({RentalConfig.class, InternalDailyRentalApiMapperImpl.class})
class InternalDailyRentalControllerTest {

    private static final String RENTAL = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632040";
    private static final LocalDate DAY = LocalDate.parse("2026-12-18");
    private static final String COUNTS = "/counts?from=2026-12-18&to=2026-12-18";
    private static final String LIST = "?usage=FIRST_END&date=2026-12-18";
    private static final String FIXES = "/unused-fixes?date=2026-12-18";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    CountDailyRentals countDailyRentals;

    @MockitoBean
    ListDailyRentals listDailyRentals;

    @MockitoBean
    ListUnusedFixes listUnusedFixes;

    @Test
    @DisplayName("API-RNT-40 명세의 예시대로 답한다")
    void counts() throws Exception {
        when(countDailyRentals.execute(new DatePeriod(DAY, DAY)))
                .thenReturn(CountDailyRentalsResult.builder()
                        .tenantId("001")
                        .baseAt(OffsetDateTime.parse("2026-12-18T18:00:00Z"))
                        .items(List.of(new DailyCount(DAY, 1240)))
                        .build());

        send(ServiceModule.STATISTICS, COUNTS)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"tenantId":"001","baseAt":"2026-12-19T03:00:00+09:00",
                         "items":[{"date":"2026-12-18","endedCount":1240}],"isReconClosed":false,
                         "reconClosedDate":null}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-RNT-41 명세의 예시대로 답한다")
    void lists() throws Exception {
        when(listDailyRentals.execute(DailyUsage.FIRST_END, DAY, "C", 1))
                .thenReturn(
                        rentals(USER).totalCount(1238).nextCursor("N").size(1).build());

        send(ServiceModule.MILEAGE, LIST + "&cursor=C&size=1")
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"tenantId":"001","totalCount":1238,"isReconClosed":false,"reconClosedDate":null,
                          "items":[{"rentalId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
                            "userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040","startedAt":"2026-12-18T14:00:12+09:00",
                            "rentStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
                            "dueAt":"2026-12-18T15:00:12+09:00","endedAt":"2026-12-18T14:40:00+09:00",
                            "returnStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632102","endReason":"RETURNED",
                            "isLateReturn":false,"isNoCharge":false,"isCorrection":false}]},
                         "page":{"nextCursor":"N","size":1}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-RNT-41, D-RNT-222 탈퇴한 회원의 대여는 이용자를 null로 주고, 마감했으면 마감 날짜를 준다")
    void listsWithdrawnUser() throws Exception {
        when(listDailyRentals.execute(DailyUsage.FIRST_END, DAY, null, 1000))
                .thenReturn(rentals(null)
                        .totalCount(1)
                        .size(1000)
                        .reconClosedDate(LocalDate.parse("2026-12-24"))
                        .build());

        send(ServiceModule.STATISTICS, LIST)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0]").value(org.hamcrest.Matchers.hasEntry("userId", null)))
                .andExpect(jsonPath("$.data.isReconClosed").value(true))
                .andExpect(jsonPath("$.data.reconClosedDate").value("2026-12-24"));
    }

    @Test
    @DisplayName("API-RNT-42 명세의 예시대로 답한다")
    void listsUnusedFixes() throws Exception {
        when(listUnusedFixes.execute(DAY, null, 1000))
                .thenReturn(ListUnusedFixesResult.builder()
                        .tenantId("001")
                        .totalCount(1)
                        .items(List.of(new UnusedFix(RENTAL, LocalDate.parse("2026-12-16"))))
                        .size(1000)
                        .build());

        send(ServiceModule.STATISTICS, FIXES)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"tenantId":"001","totalCount":1,"isReconClosed":false,"reconClosedDate":null,
                          "items":[{"rentalId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
                            "originalStartDate":"2026-12-16"}]},
                         "page":{"nextCursor":null,"size":1000}}
                        """, JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/counts?from=2026-12-18",
                "/counts?from=2026-12-18&to=18",
                "?date=2026-12-18",
                "?usage=OTHER&date=2026-12-18",
                "?usage=RECOUNT",
                "?usage=RECOUNT&date=2026-12-18&size=1001",
                "?usage=RECOUNT&date=2026-12-18&size=0",
                "/unused-fixes",
                "/unused-fixes?date=2026-12-18&size=1001"
            })
    @DisplayName("API-RNT-40~42 값이 없거나 틀리면 400으로 답한다")
    void rejectsConditions(String path) throws Exception {
        send(ServiceModule.STATISTICS, path)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RNT_INVALID_REQUEST"));
        verifyNoInteractions(countDailyRentals, listDailyRentals, listUnusedFixes);
    }

    @Test
    @DisplayName("F-RNT-32 E1 제한 시간 안에 읽지 못했으면 503으로 답한다")
    void answersUnavailable() throws Exception {
        BusinessException unavailable = new BusinessException(RentalErrorCode.RNT_TEMPORARILY_UNAVAILABLE);
        when(countDailyRentals.execute(any())).thenThrow(unavailable);
        when(listDailyRentals.execute(any(), any(), any(), anyInt())).thenThrow(unavailable);
        when(listUnusedFixes.execute(any(), any(), anyInt())).thenThrow(unavailable);

        for (String path : List.of(COUNTS, LIST, FIXES)) {
            send(ServiceModule.STATISTICS, path)
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("RNT_TEMPORARILY_UNAVAILABLE"));
        }
    }

    @ParameterizedTest
    @CsvSource({"MILEAGE," + COUNTS, "MILEAGE," + FIXES, "BILLING," + COUNTS, "BILLING," + LIST, "BILLING," + FIXES})
    @DisplayName("API 명세서 2장 목록은 statistics와 mileage만, 건수와 미이용 정정은 statistics만 부른다")
    void rejectsOtherCallers(ServiceModule caller, String path) throws Exception {
        send(caller, path)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RNT_ACCESS_DENIED"));
        verifyNoInteractions(countDailyRentals, listDailyRentals, listUnusedFixes);
    }

    private static ListDailyRentalsResult.ListDailyRentalsResultBuilder rentals(@Nullable String userId) {
        return ListDailyRentalsResult.builder()
                .tenantId("001")
                .items(List.of(DailyRental.builder()
                        .rentalId(RENTAL)
                        .userId(userId)
                        .startedAt(OffsetDateTime.parse("2026-12-18T05:00:12Z"))
                        .rentStationId("001-0193d4e7-1da0-7fa4-a501-f4c7b1632101")
                        .dueAt(OffsetDateTime.parse("2026-12-18T06:00:12Z"))
                        .endedAt(OffsetDateTime.parse("2026-12-18T05:40:00Z"))
                        .returnStationId("001-0193d4e7-1da0-7fa4-a501-f4c7b1632102")
                        .endReason("RETURNED")
                        .build()));
    }

    private ResultActions send(ServiceModule caller, String path) throws Exception {
        return mvc.perform(get("/internal/rental/daily-rentals" + path)
                .with(TrustedRequests.fromService(caller).tenant(TestNumbers.SEOUL)));
    }
}
