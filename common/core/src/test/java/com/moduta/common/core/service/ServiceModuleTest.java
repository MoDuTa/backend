package com.moduta.common.core.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.idempotency.RequestActor;
import com.moduta.common.core.testing.TestNumbers;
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
    @DisplayName("멱등 키의 호출 주체는 배포 범위를 포함한다")
    void namesActorWithScope() {
        assertThat(RequestActor.service(ServiceModule.BILLING.central()).id()).isEqualTo("central.billing");
        assertThat(RequestActor.service(ServiceModule.RENTAL_REGIONAL.region(TestNumbers.SEOUL))
                        .id())
                .isEqualTo("001.rental");
    }
}
