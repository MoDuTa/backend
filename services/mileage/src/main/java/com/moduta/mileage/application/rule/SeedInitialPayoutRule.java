package com.moduta.mileage.application.rule;

import com.moduta.mileage.domain.rule.PayoutRule;
import com.moduta.mileage.domain.rule.PayoutRuleRepository;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-MIL-01 서비스 기동 시 초기 유효 지급 기준 1건을 멱등 시드한다(Mileage_API명세서 2.1, Mileage_ERD 3.1·7장). */
@Service
@RequiredArgsConstructor
public class SeedInitialPayoutRule {

    static final String INITIAL_RULE_ID = "01900000-0000-7000-8000-000000000001";
    static final Instant INITIAL_EFFECTIVE_AT = Instant.parse("2026-11-30T15:00:00Z");

    private final PayoutRuleRepository payoutRuleRepository;

    @Transactional
    public void execute() {
        payoutRuleRepository.lockRuleWrites();
        if (payoutRuleRepository.findLatest().isPresent()) {
            return;
        }
        PayoutRule initial =
                PayoutRule.create(INITIAL_RULE_ID, 10, 300, 300, 600, 6000, null, "SYSTEM", INITIAL_EFFECTIVE_AT);
        payoutRuleRepository.saveAndFlush(initial);
    }
}
