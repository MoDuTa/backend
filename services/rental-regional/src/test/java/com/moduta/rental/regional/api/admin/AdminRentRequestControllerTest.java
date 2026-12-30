package com.moduta.rental.regional.api.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.rental.regional.api.admin.mapper.AdminRentRequestApiMapperImpl;
import com.moduta.rental.regional.api.central.CentralRentRequestController;
import com.moduta.rental.regional.application.rent.DecideRentRequest;
import com.moduta.rental.regional.application.rent.dto.DecideRentRequestCommand;
import com.moduta.rental.regional.application.rent.dto.DecideRentRequestCommand.Decision;
import com.moduta.rental.regional.application.rent.dto.DecideRentRequestResult;
import com.moduta.rental.regional.config.RentalConfig;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.rent.RentRequestStatus;
import com.moduta.rental.regional.domain.rental.RentalPeriod;
import java.time.OffsetDateTime;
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

@WebMvcTest({AdminRentRequestController.class, CentralRentRequestController.class})
@ActiveProfiles("test")
@Import({RentalConfig.class, AdminRentRequestApiMapperImpl.class})
class AdminRentRequestControllerTest {

    private static final String REQUEST = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String ADMIN = "0193d4e7-1da0-7fa4-a501-f4c7b1632060";
    private static final OffsetDateTime DECIDED_AT = OffsetDateTime.parse("2026-12-19T05:30:00Z");
    private static final String FAIL = "{\"decision\":\"FAIL\",\"memo\":\"현장에서 잠금이 풀리지 않은 것을 확인\"}";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    DecideRentRequest decideRentRequest;

    @ParameterizedTest
    @CsvSource({"admin,false", "central,true"})
    @DisplayName("API-RNT-21 처리자와 메모를 넘기고 명세의 예시대로 답한다. 중앙 경로면 중앙 MASTER로 넘긴다")
    void fails(String zone, boolean isCentralMaster) throws Exception {
        when(decideRentRequest.execute(any()))
                .thenReturn(new DecideRentRequestResult(REQUEST, RentRequestStatus.FAILED, null, ADMIN, DECIDED_AT));

        send(zone, FAIL).andExpect(status().isOk()).andExpect(content().json("""
                {"data":{"rentRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","status":"FAILED","rental":null,
                 "decidedBy":"0193d4e7-1da0-7fa4-a501-f4c7b1632060","decidedAt":"2026-12-19T14:30:00+09:00"}}
                """, JsonCompareMode.STRICT));

        ArgumentCaptor<DecideRentRequestCommand> command = ArgumentCaptor.captor();
        verify(decideRentRequest).execute(command.capture());
        assertThat(command.getValue().getRentRequestId()).isEqualTo(REQUEST);
        assertThat(command.getValue().getDecision()).isEqualTo(Decision.FAIL);
        assertThat(command.getValue().getMemo()).isEqualTo("현장에서 잠금이 풀리지 않은 것을 확인");
        assertThat(command.getValue().getAdminId()).isEqualTo(ADMIN);
        assertThat(command.getValue().isCentralMaster()).isEqualTo(isCentralMaster);
    }

    @Test
    @DisplayName("API-RNT-21 확정하면 대여 정보를 준다")
    void confirms() throws Exception {
        OffsetDateTime startedAt = OffsetDateTime.parse("2026-12-19T05:00:12Z");
        when(decideRentRequest.execute(any()))
                .thenReturn(new DecideRentRequestResult(
                        REQUEST,
                        RentRequestStatus.CONFIRMED,
                        new RentalPeriod(REQUEST, startedAt, startedAt.plusHours(1)),
                        ADMIN,
                        DECIDED_AT));

        send("admin", "{\"decision\":\"CONFIRM\",\"memo\":\"열려 있음\"}")
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"rentRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","status":"CONFIRMED",
                         "rental":{"rentalId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
                           "startedAt":"2026-12-19T14:00:12+09:00","dueAt":"2026-12-19T15:00:12+09:00"},
                         "decidedBy":"0193d4e7-1da0-7fa4-a501-f4c7b1632060","decidedAt":"2026-12-19T14:30:00+09:00"}}
                        """, JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"decision\":\"FAIL\"}",
                "{\"decision\":\"FAIL\",\"memo\":\" \"}",
                "{\"decision\":\"OTHER\",\"memo\":\"메모\"}",
                "{\"memo\":\"메모\"}"
            })
    @DisplayName("API-RNT-21 처리나 메모가 없거나 값이 틀리면 400으로 답한다")
    void rejectsRequest(String body) throws Exception {
        for (String zone : new String[] {"admin", "central"}) {
            send(zone, body)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("RNT_INVALID_REQUEST"));
        }
        send("admin", FAIL.replace("현장", "가".repeat(500))).andExpect(status().isBadRequest());
        verifyNoInteractions(decideRentRequest);
    }

    @ParameterizedTest
    @CsvSource({
        "RNT_ACCESS_DENIED,403",
        "RNT_RENT_REQUEST_NOT_FOUND,404",
        "RNT_REQUEST_ALREADY_DECIDED,409",
        "RNT_SLOT_OCCUPIED_BY_OTHER,409",
        "RNT_REQUEST_NOT_CONFIRMABLE,409",
        "RNT_DEPENDENCY_UNAVAILABLE,503"
    })
    @DisplayName("API-RNT-21 거절은 명세의 HTTP 상태와 코드로 답한다")
    void answersRejection(RentalErrorCode code, int httpStatus) throws Exception {
        when(decideRentRequest.execute(any())).thenThrow(new BusinessException(code));

        send("admin", FAIL)
                .andExpect(status().is(httpStatus))
                .andExpect(jsonPath("$.code").value(code.name()));
    }

    @Test
    @DisplayName("API-RNT-21, R-RNT-13 다른 지자체의 관리자는 403으로 거절한다")
    void rejectsOtherTenantAdmin() throws Exception {
        mvc.perform(post("/admin/rental/rent-requests/" + REQUEST + "/decisions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(FAIL)
                        .with(TrustedRequests.fromGateway()
                                .tenant(TestNumbers.SEOUL)
                                .user(UserRole.TENANT_MASTER, ADMIN)
                                .userTenant(TestNumbers.DAEJEON)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RNT_ACCESS_DENIED"));
        verifyNoInteractions(decideRentRequest);
    }

    private ResultActions send(String zone, String body) throws Exception {
        TrustedRequests request = TrustedRequests.fromGateway().tenant(TestNumbers.SEOUL);
        if (zone.equals("admin")) {
            request.user(UserRole.TENANT_GENERAL, ADMIN).userTenant(TestNumbers.SEOUL);
        } else {
            request.user(UserRole.CENTRAL_MASTER, ADMIN);
        }
        return mvc.perform(post("/" + zone + "/rental/rent-requests/" + REQUEST + "/decisions")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .with(request));
    }
}
