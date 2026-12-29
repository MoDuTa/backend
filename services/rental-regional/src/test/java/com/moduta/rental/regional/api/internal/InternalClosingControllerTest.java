package com.moduta.rental.regional.api.internal;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.rental.regional.api.internal.mapper.InternalClosingApiMapperImpl;
import com.moduta.rental.regional.application.closing.CountRemainingRentals;
import com.moduta.rental.regional.application.closing.dto.CountRemainingRentalsResult;
import com.moduta.rental.regional.config.RentalConfig;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(InternalClosingController.class)
@ActiveProfiles("test")
@Import({RentalConfig.class, InternalClosingApiMapperImpl.class})
class InternalClosingControllerTest {

    private static final OffsetDateTime COUNTED_AT = OffsetDateTime.parse("2026-12-18T19:00:00Z");

    @Autowired
    MockMvc mvc;

    @MockitoBean
    CountRemainingRentals countRemainingRentals;

    @Test
    @DisplayName("API-RNT-43 남은 대여 수를 명세의 필드와 한국 시각으로 답한다")
    void answersCount() throws Exception {
        when(countRemainingRentals.execute(42))
                .thenReturn(new CountRemainingRentalsResult("001", 42L, true, 3, COUNTED_AT));

        send(ServiceModule.TENANT, "?endAppliedNo=42")
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"tenantId":"001","appliedNo":42,"isEndReflected":true,"remainingCount":3,
                         "countedAt":"2026-12-19T04:00:00+09:00"}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-RNT-43 종료를 반영하기 전이면 수를 0이 아니라 null로 답한다")
    void answersNotReflected() throws Exception {
        when(countRemainingRentals.execute(42))
                .thenReturn(new CountRemainingRentalsResult("001", null, false, null, COUNTED_AT));

        send(ServiceModule.TENANT, "?endAppliedNo=42")
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"tenantId":"001","appliedNo":null,"isEndReflected":false,"remainingCount":null,
                         "countedAt":"2026-12-19T04:00:00+09:00"}}
                        """, JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "?endAppliedNo=0", "?endAppliedNo=a"})
    @DisplayName("API-RNT-43 번호가 없거나 1보다 작거나 숫자가 아니면 400이다")
    void rejectsInvalidNumber(String query) throws Exception {
        send(ServiceModule.TENANT, query)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RNT_INVALID_REQUEST"));
        verifyNoInteractions(countRemainingRentals);
    }

    @Test
    @DisplayName("API 명세서 1.2 tenant가 아닌 서비스가 부르면 403이다")
    void rejectsOtherCallers() throws Exception {
        send(ServiceModule.STATISTICS, "?endAppliedNo=42")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RNT_ACCESS_DENIED"));
    }

    private ResultActions send(ServiceModule caller, String query) throws Exception {
        return mvc.perform(get("/internal/rental/remaining-rentals" + query)
                .with(TrustedRequests.fromService(caller).tenant(TestNumbers.SEOUL)));
    }
}
