package com.moduta.billing.application.opscase;

import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.billing.domain.opscase.BillingOperator;
import com.moduta.billing.domain.opscase.BillingOperatorRepository;
import com.moduta.billing.domain.opscase.ManualCheckCase;
import com.moduta.common.core.error.BusinessException;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * 청구 운영 담당자가 배정된 건을 볼 수 있는지 확인한다(F-BIL-21 E3, D-BIL-42). 로그인 당시, 사본, 배정 당시의 계정 상태 버전이 모두 같아야 한다.
 *
 * <p>account를 부르지 않는다. 사본이 늦으면 사본의 버전이 낮아 새 로그인도 거절하고, 다음 통지나 대조에서 풀린다.
 */
@Component
@RequiredArgsConstructor
public class OperatorAccess {

    private final BillingOperatorRepository operators;

    /**
     * 요청한 담당 계정. 보기만 할 때 쓴다.
     *
     * @param loginVersion Gateway가 확인한 로그인 당시의 버전. 오지 않았으면 null이고 거절한다
     * @throws BusinessException 계정이 중지·차단됐거나 로그인 당시의 버전이 지금 버전과 다를 때
     */
    public BillingOperator require(String accountId, @Nullable Long loginVersion) {
        return check(operators.find(accountId), loginVersion);
    }

    /** 요청한 담당 계정. 건을 바꿀 때 쓴다. 커밋할 때까지 계정이 중지되지 않는다. 건보다 먼저 부른다. */
    public BillingOperator requireForChange(String accountId, @Nullable Long loginVersion) {
        return check(operators.findForShare(accountId), loginVersion);
    }

    private static BillingOperator check(Optional<BillingOperator> operator, @Nullable Long loginVersion) {
        return operator.filter(BillingOperator::canHandle)
                .filter(found -> found.isLoggedInWith(loginVersion))
                .orElseThrow(OperatorAccess::notAllowed);
    }

    /** 이 담당 계정의 지금 버전에 배정된 건만 돌려준다. */
    public static ManualCheckCase requireAssigned(Optional<ManualCheckCase> found, BillingOperator operator) {
        ManualCheckCase opsCase = found.orElseThrow(() -> new BusinessException(BillingErrorCode.BIL_CASE_NOT_FOUND));
        if (!opsCase.isAssignedTo(operator)) {
            throw notAllowed();
        }
        return opsCase;
    }

    private static BusinessException notAllowed() {
        return new BusinessException(BillingErrorCode.BIL_OPERATOR_NOT_ALLOWED);
    }
}
