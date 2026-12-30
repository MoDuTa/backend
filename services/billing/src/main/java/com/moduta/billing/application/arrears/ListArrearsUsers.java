package com.moduta.billing.application.arrears;

import com.moduta.billing.application.arrears.dto.ArrearsScope;
import com.moduta.billing.application.arrears.dto.ArrearsUserCursor;
import com.moduta.billing.application.arrears.dto.ArrearsUserResult;
import com.moduta.billing.application.arrears.dto.ArrearsUsersResult;
import com.moduta.billing.application.arrears.dto.ListArrearsUsersQuery;
import com.moduta.billing.application.arrears.dto.ReceivableResult;
import com.moduta.billing.application.arrears.mapper.ArrearsResultMapper;
import com.moduta.billing.domain.arrears.ArrearsRepository;
import com.moduta.billing.domain.arrears.UnpaidTotal;
import com.moduta.billing.domain.arrears.UserUnpaidTotal;
import com.moduta.billing.domain.pass.PassIssueType;
import com.moduta.billing.domain.pass.PassRepository;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.persistence.DatabaseTime;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-BIL-09 지자체 이용자 미납 현황과 미수금 조회(API-BIL-11). 소속 지자체의 미수금과 이용자별 미납을 주고, 보여 준 회원의 확인값을 붙인다. */
@Service
@RequiredArgsConstructor
public class ListArrearsUsers {

    private final ArrearsRepository arrears;
    private final PassRepository passes;
    private final UserVerificationIssuer verifications;
    private final ArrearsResultMapper mapper;
    private final DatabaseTime databaseTime;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ArrearsUsersResult execute(ListArrearsUsersQuery query) {
        Instant now = databaseTime.now();
        UnpaidTotal receivable = arrears.sumUnpaidOfTenant(query.getTenantId());
        PageSlice<ArrearsUserResult, ArrearsUserCursor> page = PageSlice.of(
                        findUsers(query),
                        query.getSize(),
                        (UserUnpaidTotal user) -> new ArrearsUserCursor(user.userId()))
                .map(mapper::toUserResult);
        return ArrearsUsersResult.builder()
                .receivable(ReceivableResult.builder()
                        .tenantId(query.getTenantId())
                        .totalAmount(receivable.amount())
                        .count(receivable.count())
                        .asOf(now.atOffset(ZoneOffset.UTC))
                        .build())
                .page(page)
                .verification(verifications.issue(
                        query.getTenantId(),
                        page.items().stream().map(ArrearsUserResult::getUserId).toList(),
                        now))
                .build();
    }

    private List<UserUnpaidTotal> findUsers(ListArrearsUsersQuery query) {
        @Nullable String userId = query.getUserId();
        @Nullable ArrearsUserCursor after = query.getAfter();
        if (userId == null) {
            return arrears.sumByUser(
                    query.getTenantId(),
                    query.getScope() == ArrearsScope.UNPAID,
                    after == null ? null : after.userId(),
                    query.getSize() + 1);
        }
        return after == null ? findUser(query.getTenantId(), userId) : List.of();
    }

    /** 회원 번호로 찾으면 미납이 없어도 이 지자체를 이용한 회원이면 보여 준다. 이용한 적이 없으면 빈 목록이라 다른 지자체의 회원인지 드러나지 않는다. */
    private List<UserUnpaidTotal> findUser(String tenantId, String userId) {
        List<UserUnpaidTotal> found =
                arrears.sumOfUser(tenantId, userId).stream().toList();
        if (found.isEmpty() && passes.existsByUserIdAndTenantIdAndIssueType(userId, tenantId, PassIssueType.PURCHASE)) {
            return List.of(new UserUnpaidTotal(userId, 0, 0, null));
        }
        return found;
    }
}
