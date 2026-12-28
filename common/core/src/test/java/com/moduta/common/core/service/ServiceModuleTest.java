package com.moduta.common.core.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.deployment.ServiceAddresses;
import com.moduta.common.core.idempotency.RequestActor;
import com.moduta.common.core.testing.TestNumbers;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ServiceModuleTest {

    @Test
    @DisplayName("설계 7.5 rental이라는 이름은 중앙과 지역 두 모듈이 함께 쓴다")
    void findsModulesByServiceName() {
        assertThat(ServiceModule.named("rental"))
                .containsExactly(ServiceModule.RENTAL_CENTRAL, ServiceModule.RENTAL_REGIONAL);
        assertThat(ServiceModule.named("bike")).containsExactly(ServiceModule.BIKE);
        assertThat(ServiceModule.named("unknown")).isEmpty();
    }

    @Test
    @DisplayName("같은 이름이라도 구역으로 자기 모듈을 찾고, 배치표에 없으면 실패한다")
    void findsOwnModule() {
        assertThat(ServiceModule.of(DeploymentNames.central("rental"))).isEqualTo(ServiceModule.RENTAL_CENTRAL);
        assertThat(ServiceModule.of(DeploymentNames.region("rental", TestNumbers.SEOUL)))
                .isEqualTo(ServiceModule.RENTAL_REGIONAL);
        assertThatIllegalStateException().isThrownBy(() -> ServiceModule.of(DeploymentNames.central("bike")));
    }

    @Test
    @DisplayName("설계 7.5 infra.central은 인증에만 쓰고 기동·호출 대상과 주소 조회에서 제외한다")
    void infraIsCallerOnly() {
        assertThat(ServiceModule.named("infra")).containsExactly(ServiceModule.INFRA);
        var infra = ServiceModule.INFRA.central();
        assertThat(infra.address()).isEqualTo("infra.central");
        assertThat(ServiceModule.ofModuleName("infra")).isEmpty();
        assertThatIllegalStateException().isThrownBy(() -> ServiceModule.of(infra));
        assertThatIllegalStateException()
                .isThrownBy(() -> ServiceAddresses.cluster(8080).baseUrl(infra));
        assertThatIllegalStateException()
                .isThrownBy(() ->
                        ServiceAddresses.local(Map.of("infra.central", 8080)).baseUrl(infra));
    }

    @Test
    @DisplayName("설계 2장 기존 중앙 12개와 지역 7개는 기동 모듈과 호출 주소를 그대로 찾는다")
    void retainsBackendDeployments() {
        var central = java.util.List.of(
                "gateway",
                "account",
                "tenant",
                "policy",
                "notification",
                "billing",
                "payment",
                "settlement",
                "mileage",
                "statistics",
                "simulator",
                "rental");
        var regional =
                java.util.List.of("rental", "station", "bike", "integration", "field-ops", "report", "prediction");
        for (String name : central) {
            checkModule(
                    name.equals("rental") ? "rental-central" : name, DeploymentNames.central(name), name + ".central");
        }
        for (String name : regional) {
            checkModule(
                    name.equals("rental") ? "rental-regional" : name,
                    DeploymentNames.region(name, TestNumbers.SEOUL),
                    name + ".region-001");
        }
    }

    private static void checkModule(String moduleName, DeploymentNames names, String address) {
        var module = ServiceModule.of(names);
        assertThat(ServiceModule.ofModuleName(moduleName)).contains(module);
        assertThat(ServiceModule.named(names.serviceName())).contains(module);
        assertThat(ServiceAddresses.cluster(8080).baseUrl(names)).isEqualTo("http://" + address + ":8080");
    }

    @Test
    @DisplayName("멱등 키의 호출 주체는 배포 범위를 포함한다")
    void namesActorWithScope() {
        assertThat(RequestActor.service(ServiceModule.BILLING.central()).id()).isEqualTo("central.billing");
        assertThat(RequestActor.service(ServiceModule.RENTAL_REGIONAL.region(TestNumbers.SEOUL))
                        .id())
                .isEqualTo("001.rental");
    }
}
