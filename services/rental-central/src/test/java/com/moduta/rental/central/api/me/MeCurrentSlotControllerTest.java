package com.moduta.rental.central.api.me;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.rental.central.api.me.mapper.MeRentalHistoryApiMapperImpl;
import com.moduta.rental.central.application.slot.GetCurrentSlot;
import com.moduta.rental.central.config.RentalConfig;
import com.moduta.rental.central.domain.RentalErrorCode;
import com.moduta.rental.central.domain.slot.SlotOccupant;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(MeCurrentSlotController.class)
@ActiveProfiles("test")
@Import({RentalConfig.class, MeRentalHistoryApiMapperImpl.class})
class MeCurrentSlotControllerTest {

    private static final String USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632040";
    private static final String RENT = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    GetCurrentSlot getCurrentSlot;

    @Test
    @DisplayName("API-RNT-23 로그인한 회원의 진행 중 대여를 명세의 예시대로 답한다")
    void answersOccupant() throws Exception {
        when(getCurrentSlot.execute(USER))
                .thenReturn(Optional.of(new SlotOccupant("001", RENT, OffsetDateTime.parse("2026-12-19T05:00:10Z"))));

        send().andExpect(status().isOk()).andExpect(content().json("""
                {"data":{"tenantId":"001","rentRequestId":"%s","occupiedAt":"2026-12-19T14:00:10+09:00"}}
                """.formatted(RENT), JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-RNT-23 F-RNT-10 E1 진행 중인 대여가 없으면 200과 null이다")
    void answersNull() throws Exception {
        when(getCurrentSlot.execute(USER)).thenReturn(Optional.empty());

        send().andExpect(status().isOk()).andExpect(content().json("""
                {"data":null}
                """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-RNT-23 F-RNT-10 E2 조회하지 못하면 503 RNT_TEMPORARILY_UNAVAILABLE이다")
    void answersUnavailable() throws Exception {
        when(getCurrentSlot.execute(USER))
                .thenThrow(new BusinessException(RentalErrorCode.RNT_TEMPORARILY_UNAVAILABLE));

        send().andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("RNT_TEMPORARILY_UNAVAILABLE"));
    }

    private ResultActions send() throws Exception {
        return mvc.perform(get("/me/rental-history/current-slot")
                .with(TrustedRequests.fromGateway().user(UserRole.CITIZEN, USER)));
    }
}
