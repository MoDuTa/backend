package com.moduta.settlement.api.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.response.PageSlice;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.settlement.api.ops.mapper.OpsSettlementApiMapperImpl;
import com.moduta.settlement.application.anomaly.ListAnomalies;
import com.moduta.settlement.application.anomaly.dto.AnomalyResult;
import com.moduta.settlement.application.anomaly.dto.ListAnomaliesCommand;
import com.moduta.settlement.config.SettlementConfig;
import com.moduta.settlement.domain.RecordSource;
import com.moduta.settlement.domain.anomaly.AnomalyReason;
import com.moduta.settlement.domain.anomaly.AnomalyTarget;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

@WebMvcTest(OpsAnomalyController.class)
@Import({SettlementConfig.class, OpsSettlementApiMapperImpl.class})
class OpsAnomalyControllerTest {

    private static final String PATH = "/ops/settlement/anomalies";
    private static final String RECEIVED = """
            {"refundId":"REF-1","tenantId":"001","amount":3000,"completedAt":"2026-12-03T10:15:00+09:00"}""";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ListAnomalies listAnomalies;

    @Test
    @DisplayName("API-SET-04 명세의 필드로 답하고 받은 값은 그대로, 구하지 못한 정산월은 null로 준다")
    void listsAnomalies() throws Exception {
        AnomalyResult anomaly = AnomalyResult.builder()
                .targetType(AnomalyTarget.REFUND)
                .targetId("REF-1")
                .reason(AnomalyReason.OVER_LIMIT)
                .paymentId("PAY-1")
                .paymentItemId("ITEM-1")
                .source(RecordSource.EVENT)
                .firstSeenAt(OffsetDateTime.parse("2026-12-03T01:15:02Z"))
                .lastSeenAt(OffsetDateTime.parse("2026-12-03T01:16:02Z"))
                .seenCount(2)
                .received(new JsonMapper().readTree(RECEIVED))
                .build();
        when(listAnomalies.execute(any())).thenReturn(new PageSlice<>(List.of(anomaly), null, 50));

        send(PATH)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":[{"targetType":"REFUND","targetId":"REF-1","reason":"OVER_LIMIT","paymentId":"PAY-1",
                                  "paymentItemId":"ITEM-1","tenantId":null,"settlementMonth":null,"source":"EVENT",
                                  "firstSeenAt":"2026-12-03T10:15:02+09:00","lastSeenAt":"2026-12-03T10:16:02+09:00",
                                  "seenCount":2,"received":%s}],
                         "page":{"nextCursor":null,"size":50}}
                        """.formatted(RECEIVED), JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-SET-04 조건을 그대로 넘긴다")
    void passesConditions() throws Exception {
        when(listAnomalies.execute(any())).thenReturn(new PageSlice<>(List.of(), null, 200));

        send(PATH + "?tenantId=001&settlementMonth=2026-12&targetType=REFUND&reason=OVER_LIMIT&targetId=REF-1"
                        + "&cursor=C1&size=200")
                .andExpect(status().isOk());

        ArgumentCaptor<ListAnomaliesCommand> command = ArgumentCaptor.forClass(ListAnomaliesCommand.class);
        verify(listAnomalies).execute(command.capture());
        assertThat(command.getValue())
                .usingRecursiveComparison()
                .isEqualTo(ListAnomaliesCommand.builder()
                        .tenantId("001")
                        .settlementMonth("2026-12")
                        .targetType(AnomalyTarget.REFUND)
                        .reason(AnomalyReason.OVER_LIMIT)
                        .targetId("REF-1")
                        .cursor("C1")
                        .size(200)
                        .build());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "tenantId=1",
                "settlementMonth=2026-13",
                "settlementMonth=202612",
                "targetType=PAYMENT",
                "reason=UNKNOWN",
                "targetId=12345678901234567890123456789012345678901",
                "size=0",
                "size=201"
            })
    @DisplayName("F-SET-06 E1 허용하지 않는 조건과 범위 밖의 건수를 거절한다")
    void rejectsInvalidFilter(String condition) throws Exception {
        send(PATH + "?" + condition)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SET_INVALID_FILTER"));
        verifyNoInteractions(listAnomalies);
    }

    private ResultActions send(String uri) throws Exception {
        return mvc.perform(get(uri).with(TrustedRequests.fromGateway().user(UserRole.ROOT, "A1")));
    }
}
