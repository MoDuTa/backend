package com.moduta.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.moduta.common.event.consume.EventProcessor;
import com.moduta.policy.application.consent.BlockWithdrawnConsent;
import com.moduta.policy.application.consent.ClearSignupConsent;
import com.moduta.policy.infra.event.consume.SignupConsentCleanupRequestedHandler;
import com.moduta.policy.infra.event.consume.WithdrawalConfirmedHandler;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;

/** F-POL-15 탈퇴 회원 이력 정리와 만료 파기. 구독 설정을 실제 리스너에 적용하되 브로커에는 연결하지 않는다. */
class WithdrawalSubscriptionTest {
    private static final String CONFIRMED = "central.account.withdrawal-confirmed";
    private static final String CLEANUP = "central.account.signup-consent-cleanup-requested";

    @EnableKafka
    static class Listeners {}

    private void checkStartup(boolean confirmed, boolean cleanup, String... properties) {
        var startup = new HashMap<String, Boolean>();
        var factory = new ConcurrentKafkaListenerContainerFactory<String, String>();
        factory.setConsumerFactory(new DefaultKafkaConsumerFactory<>(Map.of("group.id", "policy-central")));
        factory.setAutoStartup(cleanup);
        factory.setContainerCustomizer(container -> {
            for (String topic : container.getContainerProperties().getTopics()) {
                startup.put(topic, container.isAutoStartup());
            }
            container.setAutoStartup(false);
        });
        new ApplicationContextRunner()
                .withPropertyValues(properties)
                .withUserConfiguration(Listeners.class)
                .withBean("kafkaListenerContainerFactory", ConcurrentKafkaListenerContainerFactory.class, () -> factory)
                .withBean(EventProcessor.class, () -> mock(EventProcessor.class))
                .withBean(BlockWithdrawnConsent.class, () -> mock(BlockWithdrawnConsent.class))
                .withBean(ClearSignupConsent.class, () -> mock(ClearSignupConsent.class))
                .withBean(WithdrawalConfirmedHandler.class)
                .withBean(SignupConsentCleanupRequestedHandler.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(startup).containsEntry(CONFIRMED, confirmed).containsEntry(CLEANUP, cleanup);
                });
    }

    @Test
    @DisplayName("F-POL-15 기본 배포에서는 EV-ACC-04만 멈추고 EV-ACC-01은 기존 설정대로 시작한다")
    void disabledByDefault() {
        checkStartup(false, true);
        checkStartup(false, true, "moduta.policy.withdrawal.enabled=false");
    }

    @Test
    @DisplayName("F-POL-15 명시적으로 켠 뒤에만 EV-ACC-04를 받고 전체 수신 중단도 따른다")
    void optIn() {
        checkStartup(true, true, "moduta.policy.withdrawal.enabled=true");
        checkStartup(false, false, "moduta.policy.withdrawal.enabled=true", "spring.kafka.listener.auto-startup=false");
    }
}
