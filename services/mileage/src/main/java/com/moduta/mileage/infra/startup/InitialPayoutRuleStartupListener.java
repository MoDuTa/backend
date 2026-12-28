package com.moduta.mileage.infra.startup;

import com.moduta.mileage.application.rule.SeedInitialPayoutRule;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** F-MIL-01 애플리케이션 기동 완료 시 초기 지급 기준을 멱등 시드한다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.mileage.seed-on-startup", matchIfMissing = true)
public class InitialPayoutRuleStartupListener {

    private final SeedInitialPayoutRule seedInitialPayoutRule;

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        seedInitialPayoutRule.execute();
    }
}
