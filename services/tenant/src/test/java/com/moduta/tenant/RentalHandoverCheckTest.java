package com.moduta.tenant;

import static com.moduta.tenant.domain.tenant.RentalHandoverCheck.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.tenant.domain.tenant.RentalHandoverCheck;
import com.moduta.tenant.infra.client.RentalHandoverResponse;
import java.time.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import tools.jackson.databind.json.JsonMapper;

class RentalHandoverCheckTest {
    static final String DATA = """
        {"prevTenantId":"001","endAppliedNo":3,"verifyRound":1,"isPassed":true,
          "sourceCount":1,"receivedCount":1,"missingCount":0,"mismatchCount":0,
          "verifiedAt":"2025-12-19T05:10:00+09:00","isSwitched":true,"switchedAt":"2025-12-19T06:00:00+09:00",
          "invalidatedAt":null,"queryResults":{"citizen":{"checkedCount":1,"isSuccess":true},
          "tenantAdmin":{"checkedCount":1,"isSuccess":true},"centralAdmin":{"checkedCount":1,"isSuccess":true}},
          "hasLinkedRides":true,"hasViewableRides":true}
        """;
    static final String NONE = """
        {"prevTenantId":"001","endAppliedNo":null,"verifyRound":null,"isPassed":null,
        "sourceCount":null,"receivedCount":null,"missingCount":null,"mismatchCount":null,
        "verifiedAt":null,"isSwitched":false,"switchedAt":null,"invalidatedAt":null,"queryResults":null,
        "hasLinkedRides":null,"hasViewableRides":null}
        """;
    private static final Instant NOW = Instant.parse("2026-01-15T05:00:00Z");
    private final JsonMapper mapper = JsonMapper.builder().build();

    private RentalHandoverResponse parse(String data) {
        return RentalHandoverResponse.parse("001", 3, mapper.readTree(data));
    }

    private RentalHandoverCheck check(String data, Instant at) {
        var parsed = parse(data);
        return new RentalHandoverCheck("001", 3, 1, parsed.status(), at, parsed.verification());
    }

    @Test
    @DisplayName("F-TNT-12 확인 당일 정확히 10분까지 유효하고 미래·자정 경계는 보류한다")
    void freshness() {
        var result = check(DATA, NOW);
        assertThat(result.usableAt(NOW.plusSeconds(600))).isTrue();
        assertThat(result.usableAt(NOW.plusSeconds(600).plusNanos(1))).isFalse();
        assertThat(result.usableAt(NOW.minusSeconds(1))).isFalse();
        var late = Instant.parse("2026-01-15T14:58:00Z");
        assertThat(check(DATA, late).usableAt(late.plusSeconds(180))).isFalse();
    }

    @Test
    @DisplayName("F-TNT-12 API-RNT-55 기록 없음은 두 값이 명시적 null이고 누락·타 지역·타 종료와 다르다")
    void missing() {
        assertThat(parse(NONE).status()).isEqualTo(Status.NO_RECORD);
        assertThat(parse(NONE.replace(",\"hasViewableRides\":null", "")).status())
                .isEqualTo(Status.INVALID);
        assertThat(parse(NONE.replace("\"hasLinkedRides\":null", "\"hasLinkedRides\":false"))
                        .status())
                .isEqualTo(Status.INVALID);
        assertThat(parse(DATA.replace("001", "002")).status()).isEqualTo(Status.MISMATCH);
        assertThat(parse(DATA.replace("No\":3", "No\":4")).status()).isEqualTo(Status.MISMATCH);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "isPassed",
                "isSwitched",
                "verifiedAt",
                "invalidatedAt",
                "sourceCount",
                "receivedCount",
                "missingCount",
                "mismatchCount",
                "queryResults",
                "citizen",
                "tenantAdmin",
                "centralAdmin",
                "isSuccess",
                "checkedCount",
                "hasViewableRides"
            })
    @DisplayName("F-TNT-12 필수 키가 누락된 결과는 false나 0으로 대체하지 않는다")
    void partial(String key) {
        assertThat(parse(DATA.replace(key, "absent")).status()).isEqualTo(Status.INVALID);
    }

    @Test
    @DisplayName("F-TNT-12 실제 0건·검증 당시 전원 탈퇴·1년 경과와 검증 이후 마지막 탈퇴를 구분한다")
    void remaining() {
        String expired = DATA.replace("ViewableRides\":true", "ViewableRides\":false");
        String gone = expired.replace("LinkedRides\":true", "LinkedRides\":false");
        String withdrawn = gone.replaceFirst("checkedCount\":1", "checkedCount\":0");
        String zero = withdrawn.replace("Count\":1", "Count\":0");
        for (String input : new String[] {expired, withdrawn, zero}) {
            var value = check(input, NOW);
            assertThat(value.verification().consistentAt(NOW)).isTrue();
            assertThat(value.usableAt(NOW)).isTrue();
        }
        assertThat(check(gone, NOW).verification().requiresNewRound()).isTrue();
        assertThat(check(gone, NOW).usableAt(NOW)).isFalse();
        assertThat(check(zero, NOW).verification().sourceCount()).isZero();
        assertThat(check(withdrawn, NOW).verification().sourceCount()).isOne();
    }

    @Test
    @DisplayName("F-TNT-12 미통과·미전환·무효화 차수는 확인해도 사용할 수 없다")
    void inactive() {
        String notSwitched =
                DATA.replace("Switched\":true", "Switched\":false").replace("\"2025-12-19T06:00:00+09:00\"", "null");
        for (String input : new String[] {
            notSwitched,
            notSwitched.replace("Passed\":true", "Passed\":false"),
            notSwitched.replace("invalidatedAt\":null", "invalidatedAt\":\"2025-12-19T07:00:00+09:00\"")
        }) {
            var value = check(input, NOW);
            assertThat(value.verification().consistentAt(NOW)).isTrue();
            assertThat(value.usableAt(NOW)).isFalse();
        }
    }

    @Test
    @DisplayName("F-TNT-12 시각 역전·미래·불일치·권한별 실패·불가능한 두 상태는 보류한다")
    void invalid() {
        for (String input : new String[] {
            DATA.replace("06:00", "04:00"),
            DATA.replace("2025", "2099"),
            DATA.replace("receivedCount\":1", "receivedCount\":0"),
            DATA.replace("isSuccess\":true", "isSuccess\":false"),
            DATA.replaceFirst("checkedCount\":1", "checkedCount\":0"),
            DATA.replace("LinkedRides\":true", "LinkedRides\":false")
        }) assertThat(parse(input).verification().consistentAt(NOW)).isFalse();
    }
}
