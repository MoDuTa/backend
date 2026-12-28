package com.moduta.mileage.application.query;

import static com.moduta.mileage.domain.MileageErrorCode.MIL_FORBIDDEN;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.mileage.domain.earn.EarnRepository;
import com.moduta.mileage.domain.earn.EarnRepository.TenantPolicyEffectRow;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-MIL-04 지자체 정책 효과용 마일리지 집계 (API-MIL-09). */
@Service
@RequiredArgsConstructor
public class GetAdminMileageSummary {

    private final EarnRepository earnRepository;

    @Transactional(readOnly = true)
    public Result execute(CurrentUser actor, String rawFrom, String rawTo) {
        TenantId actorTenant = actor.tenantId();
        if (actorTenant == null) {
            throw new BusinessException(MIL_FORBIDDEN);
        }
        String tenantId = actorTenant.value();
        LocalDate from = QueryValidationSupport.parseRequiredDate(rawFrom);
        LocalDate to = QueryValidationSupport.parseRequiredDate(rawTo);
        QueryValidationSupport.validateSummaryPeriod(from, to);

        List<TenantPolicyEffectRow> rows = earnRepository.summarizeByTenant(
                QueryValidationSupport.startOfKstDay(from), QueryValidationSupport.startOfNextKstDay(to), tenantId);
        if (rows.isEmpty()) {
            return new Result(tenantId, from.toString(), to.toString(), 0L, 0L, 0, 0);
        }
        TenantPolicyEffectRow row = rows.getFirst();
        return new Result(
                tenantId,
                from.toString(),
                to.toString(),
                row.paidTotal(),
                row.usedTotal(),
                row.rentEarnCount(),
                row.returnEarnCount());
    }

    public record Result(
            String tenantId,
            String from,
            String to,
            long paidTotal,
            long usedTotal,
            int rentEarnCount,
            int returnEarnCount) {}
}
