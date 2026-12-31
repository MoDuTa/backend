package com.moduta.rental.regional.api.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.assertArg;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.rental.regional.api.internal.mapper.InternalRecoveryApiMapperImpl;
import com.moduta.rental.regional.application.port.CentralSlotPort.BlockReason;
import com.moduta.rental.regional.application.rent.ResendLostEvent;
import com.moduta.rental.regional.application.rent.dto.ResendStatus;
import com.moduta.rental.regional.config.RentalConfig;
import com.moduta.rental.regional.domain.RentalErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(InternalRecoveryController.class)
@ActiveProfiles("test")
@Import({RentalConfig.class, InternalRecoveryApiMapperImpl.class})
class InternalRecoveryControllerTest {

    private static final String USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632040";
    private static final String REQUEST = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String BODY = "{\"userId\":\"%s\",\"blockReason\":\"%s\",\"rentRequestId\":\"%s\"}";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ResendLostEvent resendLostEvent;

    @ParameterizedTest
    @CsvSource(
            nullValues = "null",
            value = {
                "SLOT, RESENT, EV-RNT-11",
                "FEE_PENDING, RESENT, EV-RNT-02",
                "SLOT, NOT_ELIGIBLE, null",
                "FEE_PENDING, THROTTLED, null"
            })
    @DisplayName("API-RNT-46 결과와 다시 보낸 이벤트를 답하고, 보내지 않았으면 이벤트를 null로 답한다")
    void answersResult(BlockReason reason, ResendStatus result, String event) throws Exception {
        when(resendLostEvent.execute(any())).thenReturn(result);

        send(ServiceModule.RENTAL_CENTRAL, BODY.formatted(USER, reason, REQUEST))
                .andExpect(status().isOk())
                .andExpect(content()
                        .json(
                                "{\"data\":{\"result\":\"%s\",\"resentEvent\":%s}}"
                                        .formatted(result, event == null ? "null" : "\"" + event + "\""),
                                JsonCompareMode.STRICT));
        verify(resendLostEvent).execute(assertArg(command -> {
            assertThat(command.getUserId()).isEqualTo(USER);
            assertThat(command.getReason()).isEqualTo(reason);
            assertThat(command.getRentRequestId()).isEqualTo(REQUEST);
        }));
    }

    @ParameterizedTest
    @CsvSource({
        "user, SLOT, 001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
        "0193d4e7-1da0-7fa4-a501-f4c7b1632040, OTHER, 001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
        "0193d4e7-1da0-7fa4-a501-f4c7b1632040, SLOT, 0193d4e7-1da0-7fa4-a501-f4c7b1632001"
    })
    @DisplayName("API-RNT-46 회원 번호, 막힌 사유, 대여 요청 번호의 형식이 다르면 400이다")
    void rejectsInvalid(String userId, String reason, String rentRequestId) throws Exception {
        send(ServiceModule.RENTAL_CENTRAL, BODY.formatted(userId, reason, rentRequestId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RNT_INVALID_REQUEST"));
        verifyNoInteractions(resendLostEvent);
    }

    @Test
    @DisplayName("API-RNT-46 이 지역에 없는 번호이거나 이용자가 다르면 404다")
    void answersNotFound() throws Exception {
        when(resendLostEvent.execute(any()))
                .thenThrow(new BusinessException(RentalErrorCode.RNT_RENT_REQUEST_NOT_FOUND));

        send(ServiceModule.RENTAL_CENTRAL, BODY.formatted(USER, "SLOT", REQUEST))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RNT_RENT_REQUEST_NOT_FOUND"));
    }

    @Test
    @DisplayName("API 명세서 1.2 중앙 rental이 아닌 서비스가 부르면 403이다")
    void rejectsOtherCallers() throws Exception {
        send(ServiceModule.BILLING, BODY.formatted(USER, "SLOT", REQUEST))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RNT_ACCESS_DENIED"));
    }

    private ResultActions send(ServiceModule caller, String body) throws Exception {
        return mvc.perform(post("/internal/rental/recovery-resends")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .with(TrustedRequests.fromService(caller).tenant(TestNumbers.SEOUL)));
    }
}
