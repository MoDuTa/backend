package com.moduta.mileage.domain.rule;

import org.springframework.data.jpa.repository.JpaRepository;

/** F-MIL-01 payout_rule 저장소. */
public interface PayoutRuleRepository extends JpaRepository<PayoutRule, String>, PayoutRuleRepositoryCustom {}
