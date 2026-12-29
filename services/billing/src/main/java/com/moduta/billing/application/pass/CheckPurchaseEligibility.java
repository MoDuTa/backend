package com.moduta.billing.application.pass;

import com.moduta.billing.application.copy.TenantCopyReader;
import com.moduta.billing.application.pass.dto.PurchaseEligibilityResult;
import com.moduta.billing.domain.arrears.ArrearsRepository;
import com.moduta.billing.domain.copy.CurrentPolicy;
import com.moduta.billing.domain.copy.PassProduct;
import com.moduta.billing.domain.copy.PolicyCopyRepository;
import com.moduta.billing.domain.copy.PolicyVersion.PartialRefund;
import com.moduta.billing.domain.copy.TenantSnapshot;
import com.moduta.billing.domain.pass.BlockReason;
import com.moduta.common.persistence.DatabaseTime;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-BIL-01 이용권 구매 가능 여부 확인. 구매를 예약하지 않으므로 구매 요청에서 다시 확인한다. */
@Service
@RequiredArgsConstructor
public class CheckPurchaseEligibility {

    private final TenantCopyReader tenants;
    private final PassHolderReader holders;
    private final PolicyCopyRepository policies;
    private final ArrearsRepository arrears;
    private final DatabaseTime databaseTime;

    /** 사유와 미납 합계를 같은 시점의 값으로 읽는다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PurchaseEligibilityResult execute(String userId, String tenantId, String productId) {
        TenantSnapshot tenant = tenants.require(tenantId);
        Instant now = databaseTime.now();
        List<BlockReason> reasons = holders.read(userId, tenantId, now).findPurchaseBlockReasons(now);
        if (!tenant.isPurchaseAllowed(now)) {
            reasons.add(BlockReason.TENANT_RESTRICTED);
        }
        @Nullable
        CurrentPolicy policy = policies.findCurrent(tenantId, productId, now.atOffset(ZoneOffset.UTC))
                .orElse(null);
        @Nullable PassProduct product = policy == null ? null : policy.product();
        if (policy == null || product == null || !policy.hasTerms()) {
            reasons.add(BlockReason.PRODUCT_NOT_SYNCED);
        } else if (!product.isOnSale()) {
            reasons.add(BlockReason.PRODUCT_NOT_ON_SALE);
        }
        PurchaseEligibilityResult.PurchaseEligibilityResultBuilder result = PurchaseEligibilityResult.builder()
                .tenantId(tenantId)
                .productId(productId)
                .isPurchasable(reasons.isEmpty())
                .blockReasons(reasons.stream().map(BlockReason::name).toList())
                .unpaidTotal(reasons.contains(BlockReason.ARREARS) ? arrears.sumUnpaidAmount(userId) : null);
        if (policy != null) {
            @Nullable PartialRefund partialRefund = policy.partialRefund();
            result.changeSeq(policy.changeSeq())
                    .refundWindowDays(policy.refundWindowDays())
                    .partialRefund(partialRefund == null ? null : partialRefund.name());
        }
        if (product != null) {
            result.productName(product.productName())
                    .price(product.price())
                    .rideMinutes(product.rideMinutes())
                    .validDays(product.validDays());
        }
        return result.build();
    }
}
