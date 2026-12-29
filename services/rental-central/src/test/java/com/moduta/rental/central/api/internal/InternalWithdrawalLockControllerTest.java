package com.moduta.rental.central.api.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.rental.central.api.internal.mapper.InternalWithdrawalLockApiMapperImpl;
import com.moduta.rental.central.application.withdrawal.LockWithdrawal;
import com.moduta.rental.central.application.withdrawal.dto.LockWithdrawalCommand;
import com.moduta.rental.central.application.withdrawal.dto.LockWithdrawalResult;
import com.moduta.rental.central.config.RentalConfig;
import com.moduta.rental.central.domain.withdrawal.LockRejectCode;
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

@WebMvcTest(InternalWithdrawalLockController.class)
@ActiveProfiles("test")
@Import({RentalConfig.class, InternalWithdrawalLockApiMapperImpl.class})
class InternalWithdrawalLockControllerTest {

    /** API 명세서 3.24의 요청 예시 */
    private static final String BODY = """
            {"userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040",\
            "withdrawalRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632701","requestedAt":"2026-12-19T18:00:00+09:00"}""";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    LockWithdrawal lockWithdrawal;

    @Test
    @DisplayName("API-RNT-51 요청을 기능에 넘기고, 잠갔으면 LOCKED와 잠근 시각을 답한다")
    void answersLocked() throws Exception {
        when(lockWithdrawal.execute(any()))
                .thenReturn(LockWithdrawalResult.locked(OffsetDateTime.parse("2026-12-19T09:00:01Z")));

        send(ServiceModule.ACCOUNT, BODY)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                {"data":{"result":"LOCKED","rejectCode":null,"isFinal":false,"lockedAt":"2026-12-19T18:00:01+09:00"}}
                """, JsonCompareMode.STRICT));

        ArgumentCaptor<LockWithdrawalCommand> command = ArgumentCaptor.captor();
        verify(lockWithdrawal).execute(command.capture());
        assertThat(command.getValue().getUserId()).isEqualTo("0193d4e7-1da0-7fa4-a501-f4c7b1632040");
        assertThat(command.getValue().getWithdrawalRequestId()).isEqualTo("0193d4e7-1da0-7fa4-a501-f4c7b1632701");
        assertThat(command.getValue().getRequestedAt())
                .isAtSameInstantAs(OffsetDateTime.parse("2026-12-19T18:00:00+09:00"));
    }

    @ParameterizedTest
    @CsvSource({"RENTAL_IN_PROGRESS,false", "FEE_PENDING,false", "ALREADY_RELEASED,true"})
    @DisplayName("API-RNT-51 거절이면 사유를 200으로 답하고, 이미 끝난 탈퇴 요청일 때만 확정한 결과다")
    void answersRejected(LockRejectCode rejectCode, boolean isFinal) throws Exception {
        when(lockWithdrawal.execute(any())).thenReturn(LockWithdrawalResult.rejected(rejectCode));

        send(ServiceModule.ACCOUNT, BODY)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                {"data":{"result":"REJECTED","rejectCode":"%s","isFinal":%b,"lockedAt":null}}
                """.formatted(rejectCode, isFinal), JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"userId\":\"U1\",\"withdrawalRequestId\":\"W1\",\"requestedAt\":\"2026-12-19T18:00:00+09:00\"}",
                "{\"userId\":\"0193d4e7-1da0-7fa4-a501-f4c7b1632040\",\"withdrawalRequestId\":\" \","
                        + "\"requestedAt\":\"2026-12-19T18:00:00+09:00\"}",
                "{\"userId\":\"0193d4e7-1da0-7fa4-a501-f4c7b1632040\",\"withdrawalRequestId\":\"W1\","
                        + "\"requestedAt\":\"어제\"}"
            })
    @DisplayName("API-RNT-51 형식이 틀리면 400이고 기능을 부르지 않는다")
    void rejectsInvalidBody(String body) throws Exception {
        send(ServiceModule.ACCOUNT, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RNT_INVALID_REQUEST"));
        verifyNoInteractions(lockWithdrawal);
    }

    @Test
    @DisplayName("API 명세서 1.2 account가 아닌 서비스가 부르면 403이다")
    void rejectsOtherCallers() throws Exception {
        send(ServiceModule.BILLING, BODY)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RNT_ACCESS_DENIED"));
    }

    private ResultActions send(ServiceModule caller, String body) throws Exception {
        return mvc.perform(post("/internal/rental-history/withdrawal-locks")
                .with(TrustedRequests.fromService(caller))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }
}
