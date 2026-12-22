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
    @DisplayName("rental을 받는 쪽으로 가린다: 지역 rental이 받으면 중앙, 그 밖에는 지역이 부른 것이다")
    void resolvesRentalByReceiver() {
        assertThat(ServiceModule.ofCaller("rental", ServiceModule.RENTAL_REGIONAL))
                .contains(ServiceModule.RENTAL_CENTRAL);
        assertThat(ServiceModule.ofCaller("rental", ServiceModule.RENTAL_CENTRAL))
                .contains(ServiceModule.RENTAL_REGIONAL);
        assertThat(ServiceModule.ofCaller("rental", ServiceModule.BIKE)).contains(ServiceModule.RENTAL_REGIONAL);
        assertThat(ServiceModule.ofCaller("unknown", ServiceModule.BIKE)).isEmpty();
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
