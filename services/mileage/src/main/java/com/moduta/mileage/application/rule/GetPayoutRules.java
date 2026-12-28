package com.moduta.mileage.application.rule;

import static com.moduta.mileage.domain.MileageErrorCode.MIL_FORBIDDEN;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_INVALID_REQUEST;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.mileage.application.rule.dto.PayoutRuleListResult;
import com.moduta.mileage.application.rule.mapper.PayoutRuleMapper;
import com.moduta.mileage.domain.rule.PayoutRule;
import com.moduta.mileage.domain.rule.PayoutRuleRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-MIL-01 마일리지 지급 기준과 변경 이력 조회(API-MIL-01). */
@Service
@RequiredArgsConstructor
public class GetPayoutRules {

    private static final int DEFAULT_SIZE = 20;
    private static final int MAX_SIZE = 50;

    private final PayoutRuleRepository payoutRuleRepository;
    private final PayoutRuleMapper mapper;
    private final CursorCodec cursorCodec;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PayoutRuleListResult execute(CurrentUser actor, @Nullable String cursor, @Nullable Integer size) {
        if (actor.role() != UserRole.CENTRAL_MASTER && actor.role() != UserRole.CENTRAL_GENERAL) {
            throw new BusinessException(MIL_FORBIDDEN);
        }
        int pageSize = resolveSize(size);
        Long beforeRuleSeq = null;
        if (cursor != null && !cursor.isBlank()) {
            RuleCursor decoded = cursorCodec.decode(cursor, RuleCursor.class);
            if (decoded == null || decoded.ruleSeq() == null || decoded.ruleSeq() < 1) {
                throw new BusinessException(MIL_INVALID_REQUEST, "커서 형식이 올바르지 않습니다.");
            }
            beforeRuleSeq = decoded.ruleSeq();
        }

        PayoutRule current = payoutRuleRepository
                .findLatest()
                .orElseThrow(() -> new IllegalStateException("초기 마일리지 지급 기준이 존재하지 않습니다."));
        List<PayoutRule> fetched = payoutRuleRepository.findHistory(beforeRuleSeq, pageSize + 1);
        boolean hasMore = fetched.size() > pageSize;
        List<PayoutRule> pageItems = hasMore ? fetched.subList(0, pageSize) : fetched;
        String nextCursor =
                hasMore ? cursorCodec.encode(new RuleCursor(pageItems.getLast().getRuleSeq())) : null;

        return PayoutRuleListResult.builder()
                .current(mapper.toResult(current))
                .history(mapper.toResults(pageItems))
                .nextCursor(nextCursor)
                .size(pageSize)
                .build();
    }

    private static int resolveSize(@Nullable Integer size) {
        if (size == null) {
            return DEFAULT_SIZE;
        }
        if (size < 1 || size > MAX_SIZE) {
            throw new BusinessException(MIL_INVALID_REQUEST, "size는 1 이상 50 이하여야 합니다.");
        }
        return size;
    }

    private record RuleCursor(@Nullable Long ruleSeq) {}
}
