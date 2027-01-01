package com.moduta.rental.central.api.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.rental.central.api.internal.mapper.InternalSlotApiMapperImpl;
import com.moduta.rental.central.application.slot.AcceptRecovery;
import com.moduta.rental.central.application.slot.GetSlot;
import com.moduta.rental.central.application.slot.OccupySlot;
import com.moduta.rental.central.application.slot.ReoccupySlot;
import com.moduta.rental.central.application.slot.dto.OccupySlotCommand;
import com.moduta.rental.central.application.slot.dto.OccupySlotResult;
import com.moduta.rental.central.application.slot.dto.ReoccupySlotCommand;
import com.moduta.rental.central.application.slot.dto.ReoccupySlotResult;
import com.moduta.rental.central.application.slot.dto.RequestResendCommand;
import com.moduta.rental.central.config.RentalConfig;
import com.moduta.rental.central.domain.fee.PendingFee;
import com.moduta.rental.central.domain.slot.BlockReason;
import com.moduta.rental.central.domain.slot.SlotAvailability;
import com.moduta.rental.central.domain.slot.SlotOccupant;
import com.moduta.rental.central.domain.slot.SlotRejectCode;
import com.moduta.rental.central.domain.slot.SlotStatus;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest({InternalSlotController.class, InternalRecoveryController.class})
@ActiveProfiles("test")
@Import({RentalConfig.class, InternalSlotApiMapperImpl.class})
class InternalSlotControllerTest {

    private static final String USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632040";
    private static final String RENT = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String OTHER_RENT = "002-0193d4e7-1da0-7fa4-a501-f4c7b1632003";
    private static final String SLOT = "/internal/rental-history/slots/" + USER;
    private static final String RECOVERY = "/internal/rental-history/recovery-requests";
    private static final OffsetDateTime OCCUPIED_AT = OffsetDateTime.parse("2026-12-19T05:00:10Z");

    /** API 명세서 3.21~3.23의 요청 예시 */
    private static final String OCCUPY_BODY = """
            {"tenantId":"001","rentRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001"}""";

    private static final String REOCCUPY_BODY = """
            {"tenantId":"001","rentRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","slotSeq":2}""";

    private static final String RECOVERY_BODY = """
            {"userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040","blockReason":"SLOT","originTenantId":"002",\
            "rentRequestId":"002-0193d4e7-1da0-7fa4-a501-f4c7b1632003"}""";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    GetSlot getSlot;

    @MockitoBean
    OccupySlot occupySlot;

    @MockitoBean
    ReoccupySlot reoccupySlot;

    @MockitoBean
    AcceptRecovery acceptRecovery;

    @Test
    @DisplayName("API-RNT-47 빈 자리면 명세의 예시대로 답한다")
    void answersEmptySlot() throws Exception {
        when(getSlot.execute(USER)).thenReturn(new SlotAvailability(SlotStatus.EMPTY, null, null));

        send(get(SLOT))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                {"data":{"userId":"%s","slotStatus":"EMPTY","occupant":null,"pendingFee":null}}
                """.formatted(USER), JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-RNT-47 자리를 차지한 대여와 반영 대기 요금의 지자체와 번호를 답한다")
    void answersOccupantAndFee() throws Exception {
        when(getSlot.execute(USER))
                .thenReturn(new SlotAvailability(
                        SlotStatus.OCCUPIED,
                        new SlotOccupant("002", OTHER_RENT, OCCUPIED_AT),
                        new PendingFee("001", RENT)));

        send(get(SLOT)).andExpect(content().json("""
                {"data":{"userId":"%s","slotStatus":"OCCUPIED","occupant":{"tenantId":"002","rentRequestId":"%s"},
                         "pendingFee":{"tenantId":"001","rentalId":"%s"}}}
                """.formatted(USER, OTHER_RENT, RENT), JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-RNT-48 요청을 기능에 넘기고, 잡았으면 TAKEN과 들어온 시각을 한국 시각으로 답한다")
    void answersTaken() throws Exception {
        when(occupySlot.execute(any())).thenReturn(OccupySlotResult.taken(OCCUPIED_AT));

        send(post(SLOT + "/occupations"), OCCUPY_BODY)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                {"data":{"result":"TAKEN","rejectCode":null,"occupant":null,"pendingFee":null,
                         "occupiedAt":"2026-12-19T14:00:10+09:00"}}
                """, JsonCompareMode.STRICT));

        ArgumentCaptor<OccupySlotCommand> command = ArgumentCaptor.captor();
        verify(occupySlot).execute(command.capture());
        assertThat(command.getValue().getUserId()).isEqualTo(USER);
        assertThat(command.getValue().getTenantId()).isEqualTo("001");
        assertThat(command.getValue().getRentRequestId()).isEqualTo(RENT);
    }

    @Test
    @DisplayName("API-RNT-48 거절이면 200으로 사유와 막고 있는 대여를 답한다")
    void answersRejected() throws Exception {
        when(occupySlot.execute(any()))
                .thenReturn(OccupySlotResult.occupiedBy(new SlotOccupant("002", OTHER_RENT, OCCUPIED_AT)));
        send(post(SLOT + "/occupations"), OCCUPY_BODY)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                {"data":{"result":"REJECTED","rejectCode":"SLOT_OCCUPIED",
                         "occupant":{"tenantId":"002","rentRequestId":"%s"},"pendingFee":null,"occupiedAt":null}}
                """.formatted(OTHER_RENT), JsonCompareMode.STRICT));

        when(occupySlot.execute(any())).thenReturn(OccupySlotResult.blockedBy(new PendingFee("002", OTHER_RENT)));
        send(post(SLOT + "/occupations"), OCCUPY_BODY)
                .andExpect(content().json("""
                {"data":{"result":"REJECTED","rejectCode":"FEE_PENDING","occupant":null,
                         "pendingFee":{"tenantId":"002","rentalId":"%s"},"occupiedAt":null}}
                """.formatted(OTHER_RENT), JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-RNT-49 자리 차수까지 기능에 넘기고, 잡았으면 TAKEN을 답한다")
    void answersReoccupied() throws Exception {
        when(reoccupySlot.execute(any())).thenReturn(ReoccupySlotResult.taken());

        send(post(SLOT + "/reoccupations"), REOCCUPY_BODY)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                {"data":{"result":"TAKEN","rejectCode":null,"occupant":null}}
                """, JsonCompareMode.STRICT));

        ArgumentCaptor<ReoccupySlotCommand> command = ArgumentCaptor.captor();
        verify(reoccupySlot).execute(command.capture());
        assertThat(command.getValue().getUserId()).isEqualTo(USER);
        assertThat(command.getValue().getTenantId()).isEqualTo("001");
        assertThat(command.getValue().getRentRequestId()).isEqualTo(RENT);
        assertThat(command.getValue().getSlotSeq()).isEqualTo(2);
    }

    @ParameterizedTest
    @EnumSource(
            value = SlotRejectCode.class,
            names = {"WITHDRAW_LOCKED", "ALREADY_RELEASED"})
    @DisplayName("API-RNT-49 거절이면 200으로 사유를 답한다")
    void answersReoccupationRejected(SlotRejectCode rejectCode) throws Exception {
        when(reoccupySlot.execute(any())).thenReturn(ReoccupySlotResult.rejected(rejectCode));

        send(post(SLOT + "/reoccupations"), REOCCUPY_BODY)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                {"data":{"result":"REJECTED","rejectCode":"%s","occupant":null}}
                """.formatted(rejectCode), JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-RNT-50 요청을 기능에 넘기고 202와 접수를 답한다. 원래 지자체는 부른 지역과 다르다")
    void acceptsRecovery() throws Exception {
        send(post(RECOVERY), RECOVERY_BODY)
                .andExpect(status().isAccepted())
                .andExpect(content().json("""
                {"data":{"accepted":true}}
                """, JsonCompareMode.STRICT));

        ArgumentCaptor<RequestResendCommand> command = ArgumentCaptor.captor();
        verify(acceptRecovery).execute(command.capture());
        assertThat(command.getValue().getUserId()).isEqualTo(USER);
        assertThat(command.getValue().getBlockReason()).isEqualTo(BlockReason.SLOT);
        assertThat(command.getValue().getOriginTenantId()).isEqualTo("002");
        assertThat(command.getValue().getRentRequestId()).isEqualTo(OTHER_RENT);
    }

    @Test
    @DisplayName("API-RNT-47~49 회원 번호의 형식이 틀리면 400이다")
    void rejectsInvalidUserId() throws Exception {
        expectInvalid(send(get("/internal/rental-history/slots/U1")));
        expectInvalid(send(post("/internal/rental-history/slots/U1/occupations"), OCCUPY_BODY));
        expectInvalid(send(post("/internal/rental-history/slots/U1/reoccupations"), REOCCUPY_BODY));
        verifyNoInteractions(getSlot, occupySlot, reoccupySlot);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"tenantId\":\"001\"}",
                "{\"tenantId\":\"001\",\"rentRequestId\":\"R1\"}",
                "{\"tenantId\":\"001\",\"rentRequestId\":\"002-0193d4e7-1da0-7fa4-a501-f4c7b1632003\"}"
            })
    @DisplayName("API-RNT-48 형식이 틀리거나 번호 앞자리와 지자체가 다르면 400이다")
    void rejectsInvalidOccupation(String body) throws Exception {
        expectInvalid(send(post(SLOT + "/occupations"), body));
        verifyNoInteractions(occupySlot);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"tenantId\":\"001\",\"rentRequestId\":\"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001\"}",
                "{\"tenantId\":\"001\",\"rentRequestId\":\"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001\",\"slotSeq\":0}",
                "{\"tenantId\":\"001\",\"rentRequestId\":\"002-0193d4e7-1da0-7fa4-a501-f4c7b1632003\",\"slotSeq\":1}"
            })
    @DisplayName("API-RNT-49 자리 차수가 없거나 1보다 작거나 번호 앞자리와 지자체가 다르면 400이다")
    void rejectsInvalidReoccupation(String body) throws Exception {
        expectInvalid(send(post(SLOT + "/reoccupations"), body));
        verifyNoInteractions(reoccupySlot);
    }

    @Test
    @DisplayName("API-RNT-50 값 목록에 없는 사유거나 번호 앞자리와 원래 지자체가 다르면 400이다")
    void rejectsInvalidRecovery() throws Exception {
        expectInvalid(send(post(RECOVERY), "{}"));
        expectInvalid(send(post(RECOVERY), RECOVERY_BODY.replace("SLOT", "UNPAID")));
        expectInvalid(send(
                post(RECOVERY), RECOVERY_BODY.replace("\"originTenantId\":\"002\"", "\"originTenantId\":\"003\"")));
        verifyNoInteractions(acceptRecovery);
    }

    @Test
    @DisplayName("API 명세서 1.2 본문의 지자체가 부른 지역과 다르면 403이다")
    void rejectsOtherTenant() throws Exception {
        String occupation = """
                {"tenantId":"002","rentRequestId":"%s"}""".formatted(OTHER_RENT);
        String reoccupation = """
                {"tenantId":"002","rentRequestId":"%s","slotSeq":1}""".formatted(OTHER_RENT);

        expectForbidden(send(post(SLOT + "/occupations"), occupation), "RNT_TENANT_MISMATCH");
        expectForbidden(send(post(SLOT + "/reoccupations"), reoccupation), "RNT_TENANT_MISMATCH");
        verifyNoInteractions(occupySlot, reoccupySlot);
    }

    @Test
    @DisplayName("API 명세서 1.2 지역 rental이 아닌 서비스가 부르면 403이다")
    void rejectsOtherCallers() throws Exception {
        TrustedRequests account = TrustedRequests.fromService(ServiceModule.ACCOUNT);

        expectForbidden(mvc.perform(get(SLOT).with(account)), "RNT_ACCESS_DENIED");
        expectForbidden(
                mvc.perform(post(RECOVERY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(RECOVERY_BODY)
                        .with(account)),
                "RNT_ACCESS_DENIED");
        verifyNoInteractions(getSlot, acceptRecovery);
    }

    private ResultActions send(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(TrustedRequests.fromService(ServiceModule.RENTAL_REGIONAL, TestNumbers.SEOUL)));
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String body) throws Exception {
        return send(request.contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static void expectInvalid(ResultActions actions) throws Exception {
        actions.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("RNT_INVALID_REQUEST"));
    }

    private static void expectForbidden(ResultActions actions, String code) throws Exception {
        actions.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(code));
    }
}
