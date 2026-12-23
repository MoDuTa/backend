package com.moduta.common.event.topic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.moduta.common.core.deployment.DeploymentAutoConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class RegionTopicsTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    DeploymentAutoConfiguration.class,
                    JacksonAutoConfiguration.class,
                    TopicAutoConfiguration.class,
                    KafkaAutoConfiguration.class))
            .withPropertyValues("moduta.kafka.auto-startup=false", "moduta.service-name=billing");

    @Test
    @DisplayName("설계 4.12 중앙 서비스는 설정에 적은 지자체마다 지역 토픽을 받는다")
    void centralReceivesEveryTenant() {
        runner.withPropertyValues("moduta.scope=CENTRAL", "moduta.tenants=001,002,001")
                .run(context -> assertThat(context.getBean(RegionTopics.class).of("rental", "ride-ended"))
                        .containsExactly("001.rental.ride-ended", "002.rental.ride-ended"));
    }

    @Test
    @DisplayName("설계 4.12 지역 서비스는 목록이 있어도 자기 지자체의 토픽만 받는다")
    void regionReceivesOwnTenant() {
        runner.withPropertyValues(
                        "moduta.service-name=station",
                        "moduta.scope=REGION",
                        "moduta.tenant-id=002",
                        "moduta.tenants=001,002")
                .run(context -> assertThat(context.getBean(RegionTopics.class).of("rental", "ride-ended"))
                        .containsExactly("002.rental.ride-ended"));
    }

    @Test
    @DisplayName("설계 7.1 지역 토픽을 받지 않는 중앙 서비스는 목록 없이 뜨고, 받으려 하면 알린다")
    void requiresTenantsOnlyWhenUsed() {
        runner.withPropertyValues("moduta.scope=CENTRAL")
                .run(context -> assertThatIllegalStateException()
                        .isThrownBy(() -> context.getBean(RegionTopics.class).of("rental", "ride-ended"))
                        .withMessageContaining("moduta.tenants"));
    }

    @Test
    @DisplayName("설계 4.12 지역에 없는 서비스 이름을 적으면 오지 않을 토픽을 기다리지 않고 알린다")
    void rejectsUnknownService() {
        runner.withPropertyValues("moduta.scope=CENTRAL", "moduta.tenants=001")
                .run(context -> assertThatIllegalStateException()
                        .isThrownBy(() -> context.getBean(RegionTopics.class).of("rentals", "ride-ended")));
    }

    @Test
    @DisplayName("설계 7.1 지자체 번호의 형식이 틀리면 뜨지 않는다")
    void rejectsWrongTenant() {
        runner.withPropertyValues("moduta.scope=CENTRAL", "moduta.tenants=1")
                .run(context -> assertThat(context).hasFailed());
    }
}
