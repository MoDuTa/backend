package com.moduta.mileage.application.rule;

import static com.moduta.mileage.domain.MileageErrorCode.MIL_FORBIDDEN;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_INVALID_REQUEST;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_RULE_CHANGED;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.mileage.application.rule.dto.PayoutRuleResult;
import com.moduta.mileage.application.rule.dto.UpdatePayoutRuleCommand;
import com.moduta.mileage.application.rule.mapper.PayoutRuleMapper;
import com.moduta.mileage.domain.rule.PayoutRule;
import com.moduta.mileage.domain.rule.PayoutRuleRepository;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-MIL-01 마일리지 지급 기준 설정(API-MIL-02). */
@Service
@RequiredArgsConstructor
public class UpdatePayoutRule {

    private final PayoutRuleRepository payoutRuleRepository;
    private final PayoutRuleMapper mapper;
    private final BusinessNumbers businessNumbers;
    private final DatabaseTime databaseTime;

    @Transactional
    public PayoutRuleResult execute(CurrentUser actor, UpdatePayoutRuleCommand command) {
        if (actor.role() != UserRole.CENTRAL_MASTER) {
            throw new BusinessException(MIL_FORBIDDEN);
        }
        if (command.getMinPayout() == null
                || command.getMaxPayout() == null
                || command.getRideLimit() == null
                || command.getDailyLimit() == null
                || command.getMonthlyLimit() == null
                || command.getExpectedRuleId() == null
                || command.getExpectedRuleId().isBlank()) {
            throw new BusinessException(MIL_INVALID_REQUEST, "필수 항목을 모두 입력해 주세요.");
        }
        String expectedRuleId = command.getExpectedRuleId().strip();
        validateUuid(expectedRuleId);

        // 입력 범위 검증은 잠금 전에도 수행 가능하지만, effectiveAt은 잠금 후 DB 시각으로 읽는다.
        payoutRuleRepository.lockRuleWrites();
        Instant now = databaseTime.now();

        PayoutRule latest = payoutRuleRepository
                .findLatest()
                .orElseThrow(() -> new IllegalStateException("초기 마일리지 지급 기준이 존재하지 않습니다."));
        if (!latest.getRuleId().equals(expectedRuleId)) {
            throw new BusinessException(MIL_RULE_CHANGED);
        }

        PayoutRule next = PayoutRule.create(
                businessNumbers.next(),
                command.getMinPayout(),
                command.getMaxPayout(),
                command.getRideLimit(),
                command.getDailyLimit(),
                command.getMonthlyLimit(),
                command.getChangeReason(),
                actor.userId(),
                now);
        PayoutRule saved = payoutRuleRepository.saveAndFlush(next);
        return mapper.toResult(saved);
    }

    private static void validateUuid(String value) {
        try {
            UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(MIL_INVALID_REQUEST, "expectedRuleId 형식이 올바르지 않습니다.");
        }
    }
}
