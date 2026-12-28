package com.moduta.mileage.domain.rule;

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/** F-MIL-01 payout_rule 직렬화 잠금 및 커서 조회 구현. */
@RequiredArgsConstructor
class PayoutRuleRepositoryCustomImpl implements PayoutRuleRepositoryCustom {

    private static final long RULE_WRITE_LOCK_KEY = 61_001L;

    private final EntityManager em;

    @Override
    public void lockRuleWrites() {
        em.createNativeQuery("SELECT pg_advisory_xact_lock(:key)")
                .setParameter("key", RULE_WRITE_LOCK_KEY)
                .getSingleResult();
    }

    @Override
    public Optional<PayoutRule> findLatest() {
        List<PayoutRule> rows = em.createQuery("SELECT r FROM PayoutRule r ORDER BY r.ruleSeq DESC", PayoutRule.class)
                .setMaxResults(1)
                .getResultList();
        return rows.stream().findFirst();
    }

    @Override
    public List<PayoutRule> findHistory(@Nullable Long beforeRuleSeq, int limit) {
        String jpql = beforeRuleSeq == null
                ? "SELECT r FROM PayoutRule r ORDER BY r.ruleSeq DESC"
                : "SELECT r FROM PayoutRule r WHERE r.ruleSeq < :beforeRuleSeq ORDER BY r.ruleSeq DESC";
        TypedQuery<PayoutRule> query = em.createQuery(jpql, PayoutRule.class);
        if (beforeRuleSeq != null) {
            query.setParameter("beforeRuleSeq", beforeRuleSeq);
        }
        return query.setMaxResults(limit).getResultList();
    }
}
