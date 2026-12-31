package com.moduta.billing.application.succession;

import static com.moduta.billing.BillingTestConfig.START;

import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.succession.dto.RequestSuccessionCommand;
import com.moduta.billing.application.succession.dto.SuccessionResult;
import com.moduta.billing.domain.succession.SourcePassStatus;
import java.util.List;

/** 승계 시험이 함께 쓰는 요청과 읽는 방법. 원 이용권 번호는 {@code OLD-요청 번호}다. */
final class SuccessionTestData {

    private SuccessionTestData() {}

    /** 회원 U1이 지자체 001에서 쓰기 시작해 12일 남은 30일권 */
    static RequestSuccessionCommand.RequestSuccessionCommandBuilder used(String requestId) {
        return unused(requestId)
                .isUsed(true)
                .sourceStartedAt(START.minusDays(18))
                .sourceExpiresAt(START.plusDays(12));
    }

    /** 회원 U1이 지자체 001에서 사 두고 쓰지 않은 30일권 */
    static RequestSuccessionCommand.RequestSuccessionCommandBuilder unused(String requestId) {
        return RequestSuccessionCommand.builder()
                .successionRequestId(requestId)
                .userId("U1")
                .tenantId("001")
                .sourceSystemId("SYS_0001")
                .sourcePassId("OLD-" + requestId)
                .productName("옛 30일권")
                .isUsed(false)
                .rideMinutes(90)
                .validDays(30)
                .sourceStatus(SourcePassStatus.ACTIVE)
                .unsupportedConditions(List.of());
    }

    /** 결과와 그 결과에만 있는 값을 적는다. 저장 번호는 매번 달라 있는지만 적는다. */
    static String describe(SuccessionResult result) {
        StringBuilder text = new StringBuilder(result.getSuccessionRequestId() + " " + result.getOutcome());
        append(text, result.getInitialState());
        append(text, result.getSuccessionId() == null ? null : "저장 번호");
        append(text, result.getFirstSuccessionRequestId());
        append(text, result.getWithdrawalRequestId());
        append(text, result.getRejectReason());
        append(text, result.getHoldReason());
        return text.toString();
    }

    private static void append(StringBuilder text, String value) {
        if (value != null) {
            text.append(' ').append(value);
        }
    }

    /** 저장한 건은 최초와 지금의 발급 상태를, 저장하지 않은 건은 사유를 적는다. */
    static List<String> successions(BillingFixture fixture) {
        return fixture.texts("""
                SELECT concat_ws(' ', request_id, outcome, initial_state || '>' || current_state,
                                 CASE WHEN outcome = 'WITHDRAWING' THEN withdrawal_request_id END, reject_reason,
                                 hold_reason)
                FROM succession_request ORDER BY request_id
                """);
    }

    /** 승계 이용권의 요청 번호, 상태, 한국 시각의 만료 시각 */
    static List<String> successionPasses(BillingFixture fixture) {
        return fixture.texts("""
                SELECT concat_ws(' ', succession_request_id, status,
                                 to_char(expires_at AT TIME ZONE 'Asia/Seoul', 'MM-DD HH24:MI'))
                FROM pass WHERE issue_type = 'SUCCESSION' ORDER BY succession_request_id
                """);
    }
}
