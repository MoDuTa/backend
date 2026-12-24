package com.moduta.billing.domain.copy;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 지자체별 정책 버전과 이용권 상품의 사본(ERD 3.22, 3.23). 바꾸기 전에 {@link PolicySyncRepository#lock}을 잡는다. */
@Repository
@RequiredArgsConstructor
public class PolicyCopyRepository {

    private final JdbcClient jdbc;

    /** 버전과 그 상품 전체를 받은 값으로 둔다. 같은 버전이 다시 오면(이어받은 값 재계산) 바꾼다. */
    public void save(String tenantId, PolicyVersion version) {
        PolicyVersion.@Nullable PartialRefund partialRefund = version.partialRefund();
        jdbc.sql("""
                INSERT INTO policy_copy
                    (tenant_id, policy_version, change_seq, effective_at, refund_window_days, partial_refund)
                VALUES (:tenantId, :policyVersion, :changeSeq, :effectiveAt, :refundWindowDays, :partialRefund)
                ON CONFLICT (tenant_id, policy_version) DO UPDATE
                SET change_seq = EXCLUDED.change_seq, effective_at = EXCLUDED.effective_at,
                    refund_window_days = EXCLUDED.refund_window_days, partial_refund = EXCLUDED.partial_refund
                """)
                .param("tenantId", tenantId)
                .param("policyVersion", version.policyVersion())
                .param("changeSeq", version.changeSeq())
                .param("effectiveAt", version.effectiveAt())
                .param("refundWindowDays", version.refundWindowDays())
                .param("partialRefund", partialRefund == null ? null : partialRefund.name())
                .update();
        jdbc.sql("DELETE FROM pass_product WHERE tenant_id = :tenantId AND policy_version = :policyVersion")
                .param("tenantId", tenantId)
                .param("policyVersion", version.policyVersion())
                .update();
        version.products().forEach(product -> insert(tenantId, version.policyVersion(), product));
    }

    private void insert(String tenantId, String policyVersion, PassProduct product) {
        jdbc.sql("""
                INSERT INTO pass_product
                    (tenant_id, policy_version, product_id, product_name, price, ride_minutes, valid_days, is_on_sale)
                VALUES (:tenantId, :policyVersion, :productId, :productName, :price, :rideMinutes, :validDays, :isOnSale)
                """)
                .param("tenantId", tenantId)
                .param("policyVersion", policyVersion)
                .param("productId", product.productId())
                .param("productName", product.productName())
                .param("price", product.price())
                .param("rideMinutes", product.rideMinutes())
                .param("validDays", product.validDays())
                .param("isOnSale", product.isOnSale())
                .update();
    }

    /** 상품도 함께 지워진다(FK). */
    public void delete(String tenantId, String policyVersion) {
        jdbc.sql("DELETE FROM policy_copy WHERE tenant_id = :tenantId AND policy_version = :policyVersion")
                .param("tenantId", tenantId)
                .param("policyVersion", policyVersion)
                .update();
    }

    /**
     * 받은 목록에 없는 버전을 시행 시각과 관계없이 모두 지운다.
     *
     * <p>취소를 놓친 예약의 시행 시각이 지나 있으면 그 버전이 현재 버전으로 보이기 때문이다(F-BIL-14 4단계).
     */
    public void deleteUnlisted(String tenantId, List<PolicyVersion> listed) {
        jdbc.sql("DELETE FROM policy_copy WHERE tenant_id = :tenantId AND policy_version <> ALL(:listed)")
                .param("tenantId", tenantId)
                .param(
                        "listed",
                        listed.stream().map(PolicyVersion::policyVersion).toArray(String[]::new))
                .update();
    }

    /** 시행 시각이 지난 버전이 하나라도 있으면 그 가운데 하나가 현재 버전이다. */
    public boolean hasCurrentVersion(String tenantId, OffsetDateTime now) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM policy_copy WHERE tenant_id = :tenantId AND effective_at <= :now)
                """)
                .param("tenantId", tenantId)
                .param("now", now)
                .query(Boolean.class)
                .single();
    }
}
