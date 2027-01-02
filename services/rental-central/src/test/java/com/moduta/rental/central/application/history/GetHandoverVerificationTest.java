package com.moduta.rental.central.application.history;

import static com.moduta.rental.central.application.history.HistoryFixture.OTHER_TENANT;
import static com.moduta.rental.central.application.history.HistoryFixture.OTHER_USER;
import static com.moduta.rental.central.application.history.HistoryFixture.TENANT;
import static com.moduta.rental.central.application.history.HistoryFixture.USER;
import static com.moduta.rental.central.application.history.HistoryFixture.time;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.central.application.history.dto.GetHandoverVerificationResult;
import com.moduta.rental.central.domain.RentalErrorCode;
import com.moduta.rental.central.domain.handover.HandoverQueryResults;
import com.moduta.rental.central.domain.handover.HandoverQueryResults.RoleResult;
import com.moduta.rental.central.domain.handover.HandoverVerification;
import com.moduta.rental.central.domain.history.RemainingRides;
import com.moduta.rental.central.domain.history.RideHistoryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.core.JacksonException;

@HistoryTest
class GetHandoverVerificationTest {

    @Autowired
    GetHandoverVerification getHandoverVerification;

    @Autowired
    GetMyRide getMyRide;

    @Autowired
    RideHistoryRepository rides;

    @Autowired
    HistoryFixture fixture;

    @BeforeEach
    void setUp() {
        fixture.moveTo("2026-12-29T10:00:00");
    }

    @Test
    @DisplayName("API-RNT-55 조회를 전환했으면 저장한 검증 기록과 전환 시각을 답한다")
    void getsSwitched() {
        addPreserved("001-R1", USER, "2026-12-10T10:00:00");
        fixture.switchToCentral(TENANT);

        GetHandoverVerificationResult result = get(TENANT);

        assertThat(result.prevTenantId()).isEqualTo(TENANT);
        HandoverVerification verification = result.verification();
        assertThat(verification.endAppliedNo()).isEqualTo(42);
        assertThat(verification.verifyRound()).isEqualTo(1);
        assertThat(verification.isPassed()).isTrue();
        assertThat(verification.verifiedAt()).isAtSameInstantAs(time("2026-12-19T05:10:00"));
        assertThat(verification.sourceCount()).isEqualTo(3);
        assertThat(verification.receivedCount()).isEqualTo(3);
        assertThat(verification.missingCount()).isZero();
        assertThat(verification.mismatchCount()).isZero();
        assertThat(verification.queryResults())
                .isEqualTo(new HandoverQueryResults(
                        new RoleResult(2, true), new RoleResult(3, true), new RoleResult(3, true)));
        assertThat(verification.switchedAt()).isAtSameInstantAs(time("2026-12-19T06:00:00"));
        assertThat(verification.invalidatedAt()).isNull();
        assertThat(result.remaining()).isEqualTo(new RemainingRides(true, true));
    }

    @Test
    @DisplayName("API-RNT-55 통과했지만 전환하기 전이면 전환 시각이 없다. 시민이 볼 수 있는 건은 전환과 상관없이 답한다")
    void getsPassedBeforeSwitch() {
        addPreserved("001-R1", USER, "2026-12-10T10:00:00");
        fixture.addVerification(TENANT, 1, true);

        GetHandoverVerificationResult result = get(TENANT);

        assertThat(result.verification().isPassed()).isTrue();
        assertThat(result.verification().switchedAt()).isNull();
        assertThat(result.verification().invalidatedAt()).isNull();
        assertThat(result.remaining()).isEqualTo(new RemainingRides(true, true));
    }

    @Test
    @DisplayName("API-RNT-55 통과하지 못했으면 누락 수와 실패한 권한을 그대로 답한다")
    void getsFailed() {
        fixture.addVerification(TENANT, 1, false);

        HandoverVerification verification = get(TENANT).verification();

        assertThat(verification.isPassed()).isFalse();
        assertThat(verification.receivedCount()).isEqualTo(2);
        assertThat(verification.missingCount()).isEqualTo(1);
        assertThat(verification.queryResults().centralAdmin().isSuccess()).isFalse();
        assertThat(verification.switchedAt()).isNull();
    }

    @Test
    @DisplayName("API-RNT-55 무효로 한 차수는 통과로 남고 무효로 한 시각이 있으며 전환 시각은 없다")
    void getsInvalidated() {
        fixture.switchToCentral(TENANT);
        fixture.switchBack(TENANT);

        HandoverVerification verification = get(TENANT).verification();

        assertThat(verification.isPassed()).isTrue();
        assertThat(verification.invalidatedAt()).isAtSameInstantAs(time("2026-12-19T07:00:00"));
        assertThat(verification.switchedAt()).isNull();
    }

    @Test
    @DisplayName("API-RNT-55 검증 기록이 없으면 이용 내역이 있어도 두 값을 답하지 않는다")
    void answersWithoutVerification() {
        addPreserved("001-R1", USER, "2026-12-10T10:00:00");
        fixture.switchToCentral(OTHER_TENANT);

        assertThat(get(TENANT)).isEqualTo(new GetHandoverVerificationResult(TENANT, null, null));
    }

    @Test
    @DisplayName("API-RNT-55 차수가 여러 개면 가장 큰 차수를 답하고, 지금 전환된 차수가 있으면 그 차수를 답한다")
    void choosesRound() {
        fixture.addVerification(TENANT, 1, true);
        fixture.invalidate(TENANT, 1, "2026-12-19T07:00:00");
        fixture.addVerification(TENANT, 2, true);
        fixture.addVerification(TENANT, 10, false);
        assertThat(get(TENANT).verification().verifyRound()).isEqualTo(10);

        fixture.switchTo(TENANT, 2, "2026-12-19T08:00:00");
        assertThat(get(TENANT).verification().verifyRound()).isEqualTo(2);
    }

    @Test
    @DisplayName("D-RNT-208 마지막 묶음을 받지 않아 확정하지 않은 차수는 답하지 않는다")
    void ignoresUnconfirmedRound() {
        fixture.addDigest(TENANT, 1);
        assertThat(get(TENANT)).isEqualTo(new GetHandoverVerificationResult(TENANT, null, null));

        fixture.addVerification(TENANT, 1, false);
        fixture.addDigest(TENANT, 2);
        assertThat(get(TENANT).verification().verifyRound()).isEqualTo(1);
    }

    @Test
    @DisplayName("D-RNT-212 연결된 건이 있어도 모두 1년이 지났으면 볼 수 있는 건이 없다. 시민 상세 조회와 같은 날에 바뀐다")
    void losesViewableAfterOneYear() {
        addPreserved("001-R1", USER, "2025-12-28T23:59:59");
        fixture.switchToCentral(TENANT);

        fixture.moveTo("2026-12-28T23:59:59");
        assertThat(get(TENANT).remaining()).isEqualTo(new RemainingRides(true, true));
        assertThat(getMyRide
                        .execute(new TenantId(TENANT), "001-R1", USER)
                        .ride()
                        .getRideId())
                .isEqualTo("001-R1");

        fixture.moveTo("2026-12-29T00:00:00");
        assertThat(get(TENANT).remaining()).isEqualTo(new RemainingRides(true, false));
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> getMyRide.execute(new TenantId(TENANT), "001-R1", USER))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(RentalErrorCode.RNT_RIDE_NOT_FOUND);
    }

    @Test
    @DisplayName("D-RNT-212 마지막 회원까지 탈퇴해야 연결된 건이 없어지고, 저장한 검증 기록은 그대로다")
    void losesLinkedAfterLastWithdrawal() {
        addPreserved("001-R1", USER, "2026-12-10T10:00:00");
        addPreserved("001-R2", OTHER_USER, "2026-12-10T10:00:00");
        addPreserved("002-R3", USER, "2026-12-10T10:00:00");
        fixture.switchToCentral(TENANT);
        HandoverVerification before = get(TENANT).verification();

        rides.unlink(USER, time("2026-12-29T10:00:00"));
        assertThat(get(TENANT).remaining()).isEqualTo(new RemainingRides(true, true));

        rides.unlink(OTHER_USER, time("2026-12-29T10:00:00"));
        assertThat(get(TENANT).remaining()).isEqualTo(new RemainingRides(false, false));
        assertThat(get(TENANT).verification()).isEqualTo(before);
    }

    @Test
    @DisplayName("D-RNT-212 이용 내역이 0건이면 다른 지자체에 내역이 있어도 두 값이 모두 거짓이다")
    void answersZeroRides() {
        addPreserved("002-R1", USER, "2026-12-10T10:00:00");
        fixture.switchToCentral(TENANT);

        assertThat(get(TENANT).remaining()).isEqualTo(new RemainingRides(false, false));
    }

    @Test
    @DisplayName("D-RNT-212 상세를 넘겨받지 않은 건은 연결된 건으로 세지만 시민이 볼 수 있는 건은 아니다")
    void countsUnpreservedAsLinked() {
        fixture.addRide("001-R1", USER, "2026-12-10T10:00:00");
        fixture.addVerification(TENANT, 1, false);

        assertThat(get(TENANT).remaining()).isEqualTo(new RemainingRides(true, false));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "null",
                "{}",
                "{'citizen': null, 'tenantAdmin': {'checkedCount': 1, 'isSuccess': true},"
                        + " 'centralAdmin': {'checkedCount': 1, 'isSuccess': true}}",
                "{'citizen': {'isSuccess': true}, 'tenantAdmin': {'checkedCount': 1, 'isSuccess': true},"
                        + " 'centralAdmin': {'checkedCount': 1, 'isSuccess': true}}"
            })
    @DisplayName("ERD 3.43 권한별 조회 결과에 빠진 값이 있으면 null이나 0건으로 답하지 않고 실패한다")
    void failsOnIncompleteQueryResults(String queryResults) {
        fixture.switchToCentral(TENANT);
        fixture.setQueryResults(TENANT, queryResults.replace('\'', '"'));

        assertThatThrownBy(() -> get(TENANT)).isInstanceOfAny(JacksonException.class, NullPointerException.class);
    }

    private void addPreserved(String rideId, String userId, String endedAt) {
        fixture.addRide(rideId, userId, endedAt);
        fixture.preserve(rideId);
    }

    private GetHandoverVerificationResult get(String tenantId) {
        return getHandoverVerification.execute(new TenantId(tenantId));
    }
}
