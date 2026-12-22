package com.moduta.common.core.deployment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DeploymentNamesTest {

    @Test
    @DisplayName("중앙 서비스의 이름을 만든다")
    void centralNames() {
        DeploymentNames names = DeploymentNames.central("billing");

        assertThat(names.address()).isEqualTo("billing.central");
        assertThat(names.schema()).isEqualTo("central_billing");
        assertThat(names.databaseUser()).isEqualTo("central_billing_app");
        assertThat(names.migrationUser()).isEqualTo("central_billing_flyway");
        assertThat(names.topic("charge-processed")).isEqualTo("central.billing.charge-processed");
        assertThat(names.consumerGroup()).isEqualTo("billing-central");
    }

    @Test
    @DisplayName("지역 서비스의 스키마만 하이픈을 밑줄로 바꾼다")
    void regionNames() {
        DeploymentNames names = DeploymentNames.region("field-ops", new TenantId("001"));

        assertThat(names.address()).isEqualTo("field-ops.region-001");
        assertThat(names.schema()).isEqualTo("r001_field_ops");
        assertThat(names.topic("visit-completed")).isEqualTo("001.field-ops.visit-completed");
        assertThat(names.consumerGroup()).isEqualTo("field-ops-001");
    }

    @Test
    @DisplayName("지역 서비스에 지자체 번호가 없거나 중앙 서비스에 있으면 만들지 않는다")
    void rejectsWrongTenantId() {
        assertThatThrownBy(() -> DeploymentNames.from(
                        new ModutaProperties("rental", DeploymentScope.REGION, null, List.of(), 8080, null)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> DeploymentNames.from(
                        new ModutaProperties("billing", DeploymentScope.CENTRAL, "001", List.of(), 8080, null)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new TenantId("1")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("클러스터에서는 서비스 주소를, 로컬에서는 포트 표를 쓴다")
    void baseUrl() {
        DeploymentNames rental = DeploymentNames.region("rental", new TenantId("001"));

        assertThat(ServiceAddresses.cluster(8080).baseUrl(rental)).isEqualTo("http://rental.region-001:8080");
        assertThat(ServiceAddresses.local(Map.of("rental.region-001", 8301)).baseUrl(rental))
                .isEqualTo("http://localhost:8301");
        assertThatThrownBy(() -> ServiceAddresses.local(Map.of()).baseUrl(rental))
                .hasMessageContaining("rental.region-001");
    }
}
