package com.moduta.tenant;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.testsupport.RedisTestConfiguration;
import java.sql.DriverManager;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** F-TNT-12 정리 확인 · 계정 인수 증빙 대조 */
@SpringBootTest
@IntegrationTest
@AutoConfigureMockMvc
@Import(RedisTestConfiguration.class)
class AccountProofUpgradeTest {
    @Value("${spring.flyway.url}")
    String url;

    @Value("${spring.flyway.password}")
    String password;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    private ObjectNode receipt() {
        return json.createObjectNode()
                .put("accountRequestId", "A")
                .put("handoverRef", "H1")
                .put("receivedAt", "2027-03-01T09:00:00+09:00");
    }

    private ObjectNode regional() {
        return receipt().put("lookupVerifiedAt", "2027-03-01T09:01:00+09:00");
    }

    private ObjectNode central(String result) {
        return receipt().put("isTakenOver", true).put("storedResult", result);
    }

    private ObjectNode scope(ObjectNode... items) {
        var scope = json.createObjectNode()
                .put("legacyOrgId", "ORG1")
                .put("migrationRef", "M1")
                .put("totalCount", Integer.toString(items.length));
        var array = scope.putArray("items");
        for (var item : items) {
            array.add(item);
        }
        return scope;
    }

    private boolean matches(JdbcClient db, ObjectNode regional, ObjectNode central) {
        return db.sql("SELECT account_proof_matches(?::jsonb, ?::jsonb)")
                .params(regional.toString(), central.toString())
                .query(Boolean.class)
                .single();
    }

    @Test
    @DisplayName("F-TNT-12 기존 판에서 거절하던 가입 대기를 포함해 최초 인수 결과 7종을 인정한다")
    void upgrade() throws Exception {
        String target = url.replaceFirst("/moduta(?=[?]|$)", "/tenant_account_proof_test");
        assertThat(target).isNotEqualTo(url);
        try (var connection = DriverManager.getConnection(url, "test", "test");
                var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE tenant_account_proof_test OWNER central_tenant_flyway");
            try {
                var config = Flyway.configure()
                        .dataSource(target, "central_tenant_flyway", password)
                        .defaultSchema("central_tenant")
                        .schemas("central_tenant")
                        .locations("classpath:db/common", "classpath:db/migration");
                var previous = config.target("202612311028").load();
                previous.migrate();
                var db = JdbcClient.create(previous.getConfiguration().getDataSource());
                var local = scope(regional());
                assertThat(matches(db, local, scope(central("WAITING")))).isFalse();
                assertThat(matches(db, local, scope(central("NONE")))).isTrue();

                config.target("202612311654").load().migrate();
                for (String result : List.of("WAITING", "CREATED", "LINKED", "HELD", "REJECTED", "CLOSED", "NONE")) {
                    assertThat(matches(db, local, scope(central(result))))
                            .as(result)
                            .isTrue();
                }
            } finally {
                statement.execute("DROP DATABASE tenant_account_proof_test");
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"accountRequestId", "handoverRef", "receivedAt", "isTakenOver", "storedResult"})
    @DisplayName("F-TNT-12 중앙 인수 증빙에 필수 항목이 빠지면 거절한다")
    void missingCentralField(String field) {
        var item = central("WAITING");
        item.remove(field);
        assertThat(matches(jdbc, scope(regional()), scope(item))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"accountRequestId", "handoverRef", "receivedAt", "lookupVerifiedAt"})
    @DisplayName("F-TNT-12 지역 증빙에 필수 항목이 빠지면 거절한다")
    void missingRegionalField(String field) {
        var item = regional();
        item.remove(field);
        assertThat(matches(jdbc, scope(item), scope(central("WAITING")))).isFalse();
    }

    @Test
    @DisplayName("F-TNT-12 미지원 결과·미인수·인수 참조 불일치를 거절한다")
    void invalidReceipt() {
        var local = scope(regional());
        assertThat(matches(jdbc, local, scope(central("UNKNOWN")))).isFalse();
        assertThat(matches(jdbc, local, scope(central("WAITING").put("isTakenOver", false))))
                .isFalse();
        assertThat(matches(jdbc, local, scope(central("WAITING").put("handoverRef", "H2"))))
                .isFalse();
    }

    @Test
    @DisplayName("F-TNT-12 인수 시각이 같고 지역 확인이 인수와 동시이거나 이후여야 한다")
    void verificationTime() {
        var proof = scope(central("WAITING").put("receivedAt", "2027-03-01T00:00:00Z"));
        assertThat(matches(jdbc, scope(regional().put("lookupVerifiedAt", "2027-03-01T09:00:00+09:00")), proof))
                .isTrue();
        assertThat(matches(jdbc, scope(regional().put("lookupVerifiedAt", "2027-03-01T08:59:59+09:00")), proof))
                .isFalse();
        assertThat(matches(jdbc, scope(regional().put("receivedAt", "2027-03-01T09:00:01+09:00")), proof))
                .isFalse();
        assertThat(matches(jdbc, scope(regional().put("lookupVerifiedAt", "invalid")), proof))
                .isFalse();
    }

    @Test
    @DisplayName("F-TNT-12 범위·건수·요청 번호 집합이 일치해야 하며 양쪽이 명시한 0건만 인정한다")
    void scopeAndCount() {
        var local = scope(regional());
        var proof = scope(central("WAITING"));
        assertThat(matches(jdbc, scope(), scope())).isTrue();
        assertThat(matches(jdbc, scope(), json.createObjectNode())).isFalse();
        var missingCount = scope();
        missingCount.remove("totalCount");
        assertThat(matches(jdbc, scope(), missingCount)).isFalse();
        assertThat(matches(jdbc, scope(), scope().put("totalCount", "1"))).isFalse();
        assertThat(matches(jdbc, local, scope())).isFalse();
        assertThat(matches(jdbc, local, scope(central("WAITING").put("accountRequestId", "B"))))
                .isFalse();
        assertThat(matches(jdbc, local, scope(central("WAITING")).put("legacyOrgId", "ORG2")))
                .isFalse();
        assertThat(matches(jdbc, local, scope(central("WAITING")).put("migrationRef", "M2")))
                .isFalse();
        assertThat(matches(jdbc, local.put("totalCount", "2"), proof.put("totalCount", "2")))
                .isFalse();
    }

    @Test
    @DisplayName("F-TNT-12 요청 번호 순서가 달라도 인정하고 어느 한쪽이라도 중복이면 거절한다")
    void duplicateRequests() {
        var local = scope(regional(), regional().put("accountRequestId", "B").put("handoverRef", "H2"));
        var proof = scope(central("NONE").put("accountRequestId", "B").put("handoverRef", "H2"), central("WAITING"));
        assertThat(matches(jdbc, local, proof)).isTrue();
        assertThat(matches(jdbc, scope(regional(), regional()), proof)).isFalse();
        assertThat(matches(jdbc, local, scope(central("WAITING"), central("WAITING"))))
                .isFalse();
        assertThat(matches(jdbc, scope(regional(), regional()), scope(central("WAITING"), central("WAITING"))))
                .isFalse();
    }
}
