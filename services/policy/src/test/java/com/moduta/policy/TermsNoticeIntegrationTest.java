package com.moduta.policy;

import static com.moduta.policy.domain.PolicyError.POL_SCHEDULE_INVALID;
import static org.assertj.core.api.Assertions.*;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.policy.application.terms.TermsChanges;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.json.JsonMapper;

/** F-POL-05 플랫폼 약관 등록·예약 관리의 최소 고지 기간을 F-POL-07과 같은 설정으로 검증한다. */
@IntegrationTest
@SpringBootTest(properties = {"moduta.policy.notice.general-days=5", "moduta.policy.notice.adverse-days=20"})
class TermsNoticeIntegrationTest {
    @Autowired
    TermsChanges terms;

    @Autowired
    Clock clock;

    @Autowired
    JsonMapper json;

    @ParameterizedTest
    @CsvSource({"GENERAL,5", "ADVERSE,20"})
    @DisplayName("F-POL-05 약관 검토와 저장에 변경 구분별 고지 기간 설정을 적용한다")
    void configuredPeriod(String kind, int days) {
        var first = new TermsChanges.Command("REGISTER", null, null, null, null, null, "첫 원문", "최초", List.of());
        var version = json.valueToTree(terms.execute(first, "admin", true))
                .at("/results/0/versionId")
                .asString();
        var minimum = clock.instant().plus(Duration.ofDays(days));
        var early = request(version, kind, minimum.minus(Duration.ofHours(1)));
        assertThat(terms.execute(early, "admin", false)).containsEntry("isSavable", false);
        assertThatThrownBy(() -> terms.execute(early, "admin", true))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(POL_SCHEDULE_INVALID));

        var allowed = request(version, kind, minimum.plus(Duration.ofHours(1)));
        assertThat(terms.execute(allowed, "admin", false)).containsEntry("isSavable", true);
        assertThat(terms.execute(allowed, "admin", true)).containsEntry("lastChangeNo", 2L);
    }

    private TermsChanges.Command request(String base, String kind, Instant at) {
        return new TermsChanges.Command("REGISTER", base, 1L, null, at, kind, "새 원문", "개정", List.of());
    }
}
