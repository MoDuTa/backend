package com.moduta.mileage.application.query;

import com.moduta.mileage.domain.earn.EarnRepository;
import com.moduta.mileage.domain.earn.EarnRepository.TenantPolicyEffectRow;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-MIL-04 중앙 정책 효과용 마일리지 집계 (API-MIL-10). */
@Service
@RequiredArgsConstructor
public class GetCentralMileageSummary {

    private final EarnRepository earnRepository;

    @Transactional(readOnly = true)
    public Result execute(String rawFrom, String rawTo, @Nullable String rawTenantId) {
        LocalDate from = QueryValidationSupport.parseRequiredDate(rawFrom);
        LocalDate to = QueryValidationSupport.parseRequiredDate(rawTo);
        QueryValidationSupport.validateSummaryPeriod(from, to);
        String tenantId = QueryValidationSupport.normalizeOptionalTenantId(rawTenantId);

        List<TenantPolicyEffectRow> rows = earnRepository.summarizeByTenant(
                QueryValidationSupport.startOfKstDay(from), QueryValidationSupport.startOfNextKstDay(to), tenantId);

        long totalPaid = 0L;
        long totalUsed = 0L;
        int totalRentCount = 0;
        int totalReturnCount = 0;
        for (TenantPolicyEffectRow r : rows) {
            totalPaid += r.paidTotal();
            totalUsed += r.usedTotal();
            totalRentCount += r.rentEarnCount();
            totalReturnCount += r.returnEarnCount();
        }

        SummaryTotal total = new SummaryTotal(totalPaid, totalUsed, totalRentCount, totalReturnCount);
        List<TenantSummaryItem> tenants = rows.stream()
                .map(r -> new TenantSummaryItem(
                        r.tenantId(), r.paidTotal(), r.usedTotal(), r.rentEarnCount(), r.returnEarnCount()))
                .toList();
        return new Result(from.toString(), to.toString(), total, tenants);
    }

    public record Result(String from, String to, SummaryTotal total, List<TenantSummaryItem> tenants) {}

    public record SummaryTotal(long paidTotal, long usedTotal, int rentEarnCount, int returnEarnCount) {}

    public record TenantSummaryItem(
            String tenantId, long paidTotal, long usedTotal, int rentEarnCount, int returnEarnCount) {}
}
