package com.moduta.billing.application.pass;

import com.moduta.billing.application.copy.TenantCopyReader;
import com.moduta.billing.application.pass.dto.PassGuideResult;
import com.moduta.billing.domain.arrears.ArrearsRepository;
import com.moduta.billing.domain.copy.TenantSnapshot;
import com.moduta.billing.domain.pass.BlockReason;
import com.moduta.billing.domain.pass.Pass;
import com.moduta.billing.domain.pass.PassHolderState;
import com.moduta.common.persistence.DatabaseTime;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-BIL-03 내 이용권 목록 및 선택 지자체 상태 조회(A1). 시작 화면에서 구매와 대여 가운데 어디로 들어갈 수 있는지 안내한다. */
@Service
@RequiredArgsConstructor
public class GetPassGuide {

    private final TenantCopyReader tenants;
    private final PassHolderReader holders;
    private final ArrearsRepository arrears;
    private final DatabaseTime databaseTime;

    /** 상품은 고르기 전이라 보지 않는다. 실제 구매와 대여는 각 요청에서 다시 확인한다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PassGuideResult execute(String userId, String tenantId) {
        TenantSnapshot tenant = tenants.require(tenantId);
        Instant now = databaseTime.now();
        PassHolderState holder = holders.read(userId, tenantId, now);
        boolean isTenantRestricted = !tenant.isPurchaseAllowed(now);
        List<BlockReason> purchaseReasons = holder.findPurchaseBlockReasons(now);
        List<BlockReason> rideReasons = holder.findRideBlockReasons(now);
        // 같은 사유는 한 번만, 선언한 순서로 답한다
        Set<BlockReason> reasons = EnumSet.noneOf(BlockReason.class);
        reasons.addAll(purchaseReasons);
        reasons.addAll(rideReasons);
        if (isTenantRestricted) {
            reasons.add(BlockReason.TENANT_RESTRICTED);
        }
        PassGuideResult.PassGuideResultBuilder result = PassGuideResult.builder()
                .tenantId(tenantId)
                .canPurchase(!isTenantRestricted && purchaseReasons.isEmpty())
                .canRide(!isTenantRestricted && rideReasons.isEmpty())
                .blockReasons(reasons.stream().map(BlockReason::name).toList())
                .pendingOrderId(holder.pendingOrderId())
                .unpaidTotal(holder.hasUnpaid() ? arrears.sumUnpaidAmount(userId) : null);
        @Nullable Pass pass = holder.pass();
        if (pass != null) {
            result.passId(pass.getPassId())
                    .displayStatus(pass.findDisplayStatus(isTenantRestricted || holder.hasUnpaid(), now)
                            .name())
                    .expiresAt(pass.getExpiresAt());
        }
        return result.build();
    }
}
