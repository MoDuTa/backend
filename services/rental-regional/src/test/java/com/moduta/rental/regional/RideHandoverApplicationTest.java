package com.moduta.rental.regional;

import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.moduta.common.testsupport.IntegrationTest;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 배포에서 돌리는 것과 같은 진입점을 부른다. DB는 시험 컨테이너, 상대 서비스는 WireMock이다. */
@IntegrationTest
@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
class RideHandoverApplicationTest {

    private static final String OPERATOR = "0193d4e7-1da0-7fa4-a501-f4c7b1632061";
    private static final String HISTORY = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String CENTRAL = "/internal/rental-history/handovers/001";

    @RegisterExtension
    static final WireMockExtension SERVER = WireMockExtension.newInstance().build();

    @Autowired
    ApplicationContext service;

    @Autowired
    Environment environment;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void setUp() {
        jdbc.sql("""
                INSERT INTO tenant_snapshot
                    (current_status, is_rental_allowed, applied_no, applied_at, latest_change_no, cleanup_completed_at)
                VALUES ('ENDED', false, 42, '2026-12-20', 50, '2026-12-23')
                """).update();
        jdbc.sql("""
                INSERT INTO migrated_rental
                    (history_id, legacy_org_id, legacy_rental_id, bike_no, rent_station_id, return_station_id, started_at,
                     ended_at, end_reason, content_hash)
                VALUES (?, 'ORG', 'L1', '001-000001', '001-S1', '001-S1', '2024-03-01', '2024-03-02', 'RETURNED', 'HASH')
                """).param(HISTORY).update();
        SERVER.stubFor(
                post(urlPathEqualTo("/internal/station/snapshot-queries")).willReturn(okJson("""
                {"data":[],"page":{"nextCursor":null,"size":500}}""")));
        SERVER.stubFor(post(urlPathEqualTo(CENTRAL + "/rides")).willReturn(okJson("""
                {"data":{"receivedCount":1,"createdCount":1,"mergedCount":0,"unlinkedIds":["%s"]}}""".formatted(HISTORY))));
    }

    @Test
    @DisplayName("D-RNT-229 보존과 검증을 한 번 돌고 끝나며 차수와 통과 여부, 이름을 찾지 못한 대여소를 보여 준다")
    void preserves(CapturedOutput output) {
        stubVerification(true, "[]");

        run("--action=PRESERVE", "--operator-id=" + OPERATOR);

        SERVER.verify(1, postRequestedFor(urlPathEqualTo(CENTRAL + "/rides")));
        assertThat(output)
                .contains("인수 검증 1차: 통과 true, 원본 1건, 중앙 1건, 누락 0건, 불일치 0건")
                .contains("이름 없이 넘긴 대여소가 1곳 있습니다: [001-S1]");
    }

    @Test
    @DisplayName("D-RNT-229 통과하지 못하면 남은 번호를 보여 주고 실패로 끝난다")
    void failsWhenNotPassed(CapturedOutput output) {
        stubVerification(false, "[\"" + HISTORY + "\"]");

        assertThatIllegalStateException()
                .isThrownBy(() -> run("--action=PRESERVE", "--operator-id=" + OPERATOR))
                .withMessageContaining("통과하지 못했습니다");

        assertThat(output).contains("누락 번호: [" + HISTORY + "]");
    }

    @Test
    @DisplayName("D-RNT-229 조회 전환은 담당자가 넣은 차수로 따로 실행한다")
    void switches(CapturedOutput output) {
        SERVER.stubFor(post(urlPathEqualTo(CENTRAL + "/switches")).willReturn(okJson("""
                {"data":{"prevTenantId":"001","isSwitched":true,"switchedAt":"2026-12-29T10:00:00+09:00",
                "invalidatedAt":null}}""")));

        run("--action=SWITCH", "--operator-id=" + OPERATOR, "--verify-round=3");

        SERVER.verify(postRequestedFor(urlPathEqualTo(CENTRAL + "/switches"))
                .withRequestBody(equalToJson("""
                {"endAppliedNo":42,"verifyRound":3,"action":"SWITCH","operatorId":"%s"}""".formatted(OPERATOR))));
        SERVER.verify(0, postRequestedFor(urlPathEqualTo(CENTRAL + "/rides")));
        assertThat(output).contains("검증 3차의 지금 상태입니다. 조회 전환: true");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "--action=PRESERVE",
                "--operator-id=" + OPERATOR,
                "--action=DELETE --operator-id=" + OPERATOR,
                "--action=PRESERVE --operator-id=kim",
                "--action=PRESERVE --operator-id=" + OPERATOR + " --verify-round=1",
                "--action=SWITCH --operator-id=" + OPERATOR,
                "--action=SWITCH --operator-id=" + OPERATOR + " --verify-round=0",
                "--action=SWITCH --action=INVALIDATE --operator-id=" + OPERATOR + " --verify-round=1",
                "--action=PRESERVE --operator-id=" + OPERATOR + " PRESERVE"
            })
    @DisplayName("D-RNT-229 인자를 잘못 적으면 DB와 중앙에 붙기 전에 실패로 끝난다")
    void refusesWrongArguments(String arguments) {
        // 접속 정보를 주지 않았으므로 인자를 나중에 확인하면 다른 오류로 끝난다
        assertThatIllegalArgumentException().isThrownBy(() -> RideHandoverApplication.run(arguments.split(" ")));
    }

    @Test
    @DisplayName("D-RNT-229 떠 있는 서비스에는 이 작업의 실행기가 없다")
    void isAbsentInService() {
        assertThat(service.getBeansOfType(RideHandoverApplication.class)).isEmpty();
    }

    private void stubVerification(boolean isPassed, String missingIds) {
        SERVER.stubFor(post(urlPathEqualTo(CENTRAL + "/verifications"))
                .willReturn(okJson("""
                {"data":{"verifyRound":1,"sourceCount":1,"receivedCount":1,"missingCount":0,"mismatchCount":0,
                "missingIds":%s,"mismatchIds":[],"queryResults":{"citizen":{"checkedCount":0,"isSuccess":true},
                "tenantAdmin":{"checkedCount":1,"isSuccess":true},"centralAdmin":{"checkedCount":1,"isSuccess":true}},
                "isPassed":%s,"verifiedAt":"2026-12-29T10:00:00+09:00"}}""".formatted(missingIds, isPassed))));
    }

    private void run(String... arguments) {
        RideHandoverApplication.run(Stream.concat(
                        Stream.of(arguments),
                        List.of(
                                "--spring.profiles.active=test",
                                "--spring.datasource.url=" + environment.getRequiredProperty("spring.datasource.url"),
                                "--spring.datasource.password=local",
                                // 웹 서버를 띄우지 않아 쓰지 않는 자기 포트
                                "--moduta.local.ports.rental.region-001=1",
                                "--moduta.local.ports.rental.central=" + SERVER.getPort(),
                                "--moduta.local.ports.station.region-001=" + SERVER.getPort())
                                .stream())
                .toArray(String[]::new));
    }
}
