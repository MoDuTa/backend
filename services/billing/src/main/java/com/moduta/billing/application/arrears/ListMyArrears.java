package com.moduta.billing.application.arrears;

import com.moduta.billing.application.arrears.dto.ArrearsCursor;
import com.moduta.billing.application.arrears.dto.ArrearsScope;
import com.moduta.billing.application.arrears.dto.ListMyArrearsQuery;
import com.moduta.billing.application.arrears.dto.MyArrearsResult;
import com.moduta.billing.application.arrears.mapper.ArrearsResultMapper;
import com.moduta.billing.domain.arrears.Arrears;
import com.moduta.billing.domain.arrears.ArrearsRepository;
import com.moduta.billing.domain.arrears.ArrearsRepositoryCustom.ArrearsPosition;
import com.moduta.billing.domain.arrears.TenantUnpaidTotal;
import com.moduta.billing.domain.copy.TenantSnapshot;
import com.moduta.billing.domain.copy.TenantSnapshotRepository;
import com.moduta.common.core.response.PageSlice;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-BIL-05 내 미납 내역 조회. 합계는 목록의 조건과 관계없이 전국의 미납 상태인 건으로 낸다. */
@Service
@RequiredArgsConstructor
public class ListMyArrears {

    private final ArrearsRepository arrears;
    private final TenantSnapshotRepository snapshots;
    private final ArrearsResultMapper mapper;

    /** 읽는 사이 납부돼도 합계와 목록이 어긋나지 않게 같은 시점으로 읽는다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public MyArrearsResult execute(ListMyArrearsQuery query) {
        @Nullable ArrearsCursor after = query.getAfter();
        List<Arrears> rows = arrears.findOfUser(
                query.getUserId(),
                query.getTenantId(),
                query.getScope() == ArrearsScope.UNPAID,
                after == null ? null : new ArrearsPosition(after.tenantId(), after.occurredAt(), after.arrearsId()),
                query.getSize() + 1);
        return MyArrearsResult.builder()
                .summary(summarize(query.getUserId()))
                .page(PageSlice.of(
                                rows,
                                query.getSize(),
                                row -> new ArrearsCursor(row.getTenantId(), row.getOccurredAt(), row.getArrearsId()))
                        .map(mapper::toResult))
                .build();
    }

    private MyArrearsResult.Summary summarize(String userId) {
        List<TenantUnpaidTotal> totals = arrears.sumUnpaidByTenant(userId);
        Map<String, TenantSnapshot> tenants =
                snapshots
                        .findAll(
                                totals.stream().map(TenantUnpaidTotal::tenantId).collect(Collectors.toSet()))
                        .stream()
                        .collect(Collectors.toMap(TenantSnapshot::tenantId, tenant -> tenant));
        long count = totals.stream().mapToLong(TenantUnpaidTotal::count).sum();
        return MyArrearsResult.Summary.builder()
                .unpaidTotal(
                        totals.stream().mapToLong(TenantUnpaidTotal::amount).sum())
                .unpaidCount(count)
                .isRentalRestricted(count > 0)
                .byTenant(totals.stream()
                        .map(total -> toSummary(total, tenants.get(total.tenantId())))
                        .toList())
                .build();
    }

    /** 사본에 없는 지자체는 이름 없이 준다. 이름 때문에 미납을 감추지 않는다. */
    private static MyArrearsResult.TenantSummary toSummary(TenantUnpaidTotal total, @Nullable TenantSnapshot tenant) {
        return MyArrearsResult.TenantSummary.builder()
                .tenantId(total.tenantId())
                .tenantName(tenant == null ? null : tenant.name())
                .unpaidTotal(total.amount())
                .unpaidCount(total.count())
                .build();
    }
}
