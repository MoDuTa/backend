package com.moduta.billing.application.succession;

import static com.moduta.billing.application.succession.SuccessionTestData.unused;
import static com.moduta.billing.application.succession.SuccessionTestData.used;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.succession.dto.RequestSuccessionCommand.RequestSuccessionCommandBuilder;
import com.moduta.billing.application.succession.dto.SuccessionResult;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.billing.domain.succession.SourcePassStatus;
import com.moduta.common.core.error.BusinessException;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@BillingTest
class QuerySuccessionResultsTest {

    @Autowired
    QuerySuccessionResults querySuccessionResults;

    @Autowired
    RequestSuccession requestSuccession;

    @Autowired
    BillingFixture fixture;

    @Test
    @DisplayName("API-BIL-25·D-BIL-48·50 물어본 순서대로 저장 결과, 최종 거절, 탈퇴 처리 중, 보류, 없음을 나눠 답한다")
    void answersEveryOutcome() {
        SuccessionResult issued = request(used("S1"));
        SuccessionResult waiting = request(unused("S2"));
        SuccessionResult expired = request(unused("S3").sourceStatus(SourcePassStatus.EXPIRED));
        fixture.addWithdrawalLock("U2", "W1", "PROCESSING");
        SuccessionResult withdrawing = request(used("S4").userId("U2"));
        fixture.addWithdrawalLock("U3", "W2", "CONFIRMED");
        SuccessionResult rejected = request(used("S5").userId("U3"));
        SuccessionResult invalid = request(used("S6").validDays(null));
        SuccessionResult unsupported = request(used("S7").unsupportedConditions(List.of("횟수 제한")));
        SuccessionResult otherOwner = request(used("S8").userId("U4").sourcePassId("OLD-S1"));
        SuccessionResult linked = request(used("S9").sourcePassId("OLD-S1"));

        List<SuccessionResult> results = query("001", "S9", "S1", "S2", "S3", "S4", "S5", "S6", "S7", "S8", "없는 번호");

        assertThat(results.subList(0, 9))
                .usingRecursiveComparison()
                .isEqualTo(List.of(
                        linked, issued, waiting, expired, withdrawing, rejected, invalid, unsupported, otherOwner));
        assertThat(results)
                .extracting(SuccessionTestData::describe)
                .containsExactly(
                        "S9 STORED ISSUED 저장 번호 S1",
                        "S1 STORED ISSUED 저장 번호",
                        "S2 STORED WAITING 저장 번호",
                        "S3 STORED EXPIRED 저장 번호",
                        "S4 WITHDRAWING W1",
                        "S5 REJECTED WITHDRAWAL_CONFIRMED",
                        "S6 HELD INVALID_TERMS",
                        "S7 HELD UNSUPPORTED_CONDITION",
                        "S8 HELD OWNED_BY_OTHER",
                        "없는 번호 NOT_FOUND");
    }

    @Test
    @DisplayName("API-BIL-25·D-BIL-43 다른 지자체의 번호는 연결된 번호까지 없다고 답한다")
    void hidesOtherTenants() {
        request(used("S1"));
        request(used("S2").sourcePassId("OLD-S1"));

        assertThat(query("002", "S1", "S2"))
                .extracting(SuccessionResult::getOutcome)
                .containsOnly("NOT_FOUND");
    }

    @Test
    @DisplayName("API-BIL-25·D-BIL-43 운영이 종료된 뒤에도 답하고, 없는 번호를 물어도 아무것도 저장하지 않는다")
    void changesNothing() {
        request(used("S1"));
        fixture.addTenant("001", "ENDED");

        assertThat(query("001", "S1", "S2"))
                .extracting(SuccessionResult::getOutcome)
                .containsExactly("STORED", "NOT_FOUND");
        assertThat(fixture.count("succession_request")).isOne();
        assertThat(fixture.count("succession_alias")).isZero();
        assertThat(fixture.count("pass")).isOne();
        assertThat(fixture.count("member")).isOne();
    }

    @Test
    @DisplayName("API-BIL-25 번호는 100개(안)까지 받고, 넘거나 겹치면 거절한다")
    void limitsNumbers() {
        String[] hundred = IntStream.range(0, 100).mapToObj(i -> "S" + i).toArray(String[]::new);
        String[] tooMany = IntStream.range(0, 101).mapToObj(i -> "S" + i).toArray(String[]::new);

        assertThat(query("001", hundred)).hasSize(100);
        assertRejected(BillingErrorCode.BIL_TOO_MANY_IDS, tooMany);
        assertRejected(BillingErrorCode.BIL_INVALID_INPUT, "S1", "S2", "S1");
    }

    private List<SuccessionResult> query(String tenantId, String... requestIds) {
        return querySuccessionResults.execute(tenantId, List.of(requestIds));
    }

    private void assertRejected(BillingErrorCode code, String... requestIds) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> query("001", requestIds))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    private SuccessionResult request(RequestSuccessionCommandBuilder command) {
        return requestSuccession.execute(command.build());
    }
}
