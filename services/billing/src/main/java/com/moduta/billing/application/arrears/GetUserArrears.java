package com.moduta.billing.application.arrears;

import com.moduta.billing.application.arrears.dto.ArrearsCursor;
import com.moduta.billing.application.arrears.dto.ArrearsScope;
import com.moduta.billing.application.arrears.dto.GetUserArrearsQuery;
import com.moduta.billing.application.arrears.dto.UserArrearsResult;
import com.moduta.billing.application.arrears.mapper.ArrearsResultMapper;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.billing.domain.arrears.Arrears;
import com.moduta.billing.domain.arrears.ArrearsRepository;
import com.moduta.billing.domain.arrears.ArrearsRepositoryCustom.ArrearsPosition;
import com.moduta.billing.domain.pass.PassIssueType;
import com.moduta.billing.domain.pass.PassRepository;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.persistence.DatabaseTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-BIL-09 지자체 이용자 미납 현황과 미수금 조회(API-BIL-12). 회원 한 명의 소속 지자체 미납만 건별로 준다. */
@Service
@RequiredArgsConstructor
public class GetUserArrears {

    private final ArrearsRepository arrears;
    private final PassRepository passes;
    private final UserVerificationIssuer verifications;
    private final ArrearsResultMapper mapper;
    private final DatabaseTime databaseTime;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public UserArrearsResult execute(GetUserArrearsQuery query) {
        if (!arrears.existsByUserIdAndTenantId(query.getUserId(), query.getTenantId())
                && !passes.existsByUserIdAndTenantIdAndIssueType(
                        query.getUserId(), query.getTenantId(), PassIssueType.PURCHASE)) {
            throw new BusinessException(BillingErrorCode.BIL_USER_NOT_FOUND);
        }
        @Nullable ArrearsCursor after = query.getAfter();
        List<Arrears> rows = arrears.findOfUser(
                query.getUserId(),
                query.getTenantId(),
                query.getScope() == ArrearsScope.UNPAID,
                after == null ? null : new ArrearsPosition(after.tenantId(), after.occurredAt(), after.arrearsId()),
                query.getSize() + 1);
        return UserArrearsResult.builder()
                .userId(query.getUserId())
                .page(PageSlice.of(
                                rows,
                                query.getSize(),
                                row -> new ArrearsCursor(row.getTenantId(), row.getOccurredAt(), row.getArrearsId()))
                        .map(mapper::toResult))
                .verification(verifications.issue(query.getTenantId(), List.of(query.getUserId()), databaseTime.now()))
                .build();
    }
}
