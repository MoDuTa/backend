package com.moduta.mileage.application.query;

import com.moduta.common.web.user.CurrentUser;
import com.moduta.mileage.domain.earn.EarnRepository;
import com.moduta.mileage.domain.earn.EarnRepository.RentalEarnSummaryRow;
import com.moduta.mileage.domain.earn.EarnSide;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-MIL-04 대여별 적립 내역 조회 (API-MIL-08). */
@Service
@RequiredArgsConstructor
public class GetRentalEarns {

    private final EarnRepository earnRepository;

    @Transactional(readOnly = true)
    public Result execute(CurrentUser actor, String rawRentalId) {
        String rentalId = QueryValidationSupport.requireRentalId(rawRentalId);
        List<RentalEarnSummaryRow> rows = earnRepository.findRentalEarns(actor.userId(), rentalId);

        int totalAmount = rows.stream().mapToInt(RentalEarnSummaryRow::amount).sum();
        List<EarnItem> items = rows.stream()
                .map(r -> new EarnItem(r.earnSide(), r.amount(), r.stationId(), r.occurredAt()))
                .toList();
        return new Result(rentalId, totalAmount, items);
    }

    public record Result(String rentalId, int totalAmount, List<EarnItem> earns) {}

    public record EarnItem(EarnSide earnSide, int amount, String stationId, Instant occurredAt) {}
}
