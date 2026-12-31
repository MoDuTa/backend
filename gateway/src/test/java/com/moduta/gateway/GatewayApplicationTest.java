package com.moduta.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.deployment.DeploymentNames;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@ActiveProfiles("local")
@SpringBootTest
class GatewayApplicationTest {

    @Autowired
    DeploymentNames names;

    @Test
    @DisplayName("DB 없이 중앙 서비스로 뜬다")
    void startsWithoutDatabase() {
        assertThat(names.address()).isEqualTo("gateway.central");
    }
}
