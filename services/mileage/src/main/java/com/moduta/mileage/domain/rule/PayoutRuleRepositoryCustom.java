package com.moduta.mileage.domain.rule;

import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** F-MIL-01 payout_rule 직렬화 잠금 및 커서 조회. */
public interface PayoutRuleRepositoryCustom {

    /** 두 pod가 같은 expectedRuleId로 동시 저장하지 못하도록 트랜잭션 범위 직렬화 잠금을 잡는다. */
    void lockRuleWrites();

    Optional<PayoutRule> findLatest();

    List<PayoutRule> findHistory(@Nullable Long beforeRuleSeq, int limit);
}
