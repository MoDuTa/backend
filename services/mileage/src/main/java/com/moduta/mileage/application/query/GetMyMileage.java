package com.moduta.mileage.application.query;

import static com.moduta.mileage.domain.MileageErrorCode.MIL_INVALID_REQUEST;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_PERIOD_INVALID;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.mileage.domain.earn.EarnRepository;
import com.moduta.mileage.domain.earn.EarnRepository.LedgerEntryRow;
import com.moduta.mileage.domain.earn.EarnRepository.MileageAccountRow;
import com.moduta.mileage.domain.earn.EarnSide;
import com.moduta.mileage.domain.earn.LedgerEntryType;
import com.moduta.mileage.domain.rule.PayoutRule;
import com.moduta.mileage.domain.rule.PayoutRuleRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-MIL-03 내 마일리지 조회 (API-MIL-06). */
@Service
@RequiredArgsConstructor
public class GetMyMileage {

    private static final int DEFAULT_SIZE = 20;
    private static final int MAX_SIZE = 50;

    private final EarnRepository earnRepository;
    private final PayoutRuleRepository payoutRuleRepository;
    private final CursorCodec cursorCodec;
    private final DatabaseTime databaseTime;

    @Transactional(readOnly = true)
    public Result execute(
            CurrentUser actor,
            @Nullable String from,
            @Nullable String to,
            @Nullable String entryType,
            @Nullable Integer size,
            @Nullable String cursor) {
        LocalDate fromDate = QueryValidationSupport.parseOptionalDate(from);
        LocalDate toDate = QueryValidationSupport.parseOptionalDate(to);
        if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) {
            throw new BusinessException(MIL_PERIOD_INVALID);
        }

        LedgerEntryType parsedType = parseEntryType(entryType);
        int appliedSize = resolveSize(size);

        String fromKey = fromDate == null ? null : fromDate.toString();
        String toKey = toDate == null ? null : toDate.toString();
        String typeKey = parsedType == null ? null : parsedType.name();
        LedgerCursorKey cursorKey = cursorCodec.decode(cursor, LedgerCursorKey.class, fromKey, toKey, typeKey);

        String userId = actor.userId();
        MileageAccountRow account =
                earnRepository.findAccount(userId).orElse(new MileageAccountRow(userId, 0L, 0L, 0L, 0L, false));
        PayoutRule rule = payoutRuleRepository
                .findLatest()
                .orElseThrow(() -> new IllegalStateException("초기 마일리지 지급 기준이 존재하지 않습니다."));

        LocalDate todayKst =
                databaseTime.now().atOffset(QueryValidationSupport.KST).toLocalDate();
        LocalDate monthFirst = todayKst.withDayOfMonth(1);
        int todayEarned = earnRepository.sumDailyEarned(userId, todayKst);
        int monthEarned = earnRepository.sumMonthlyEarned(userId, monthFirst, monthFirst.plusMonths(1));
        int todayRemaining = Math.max(0, rule.getDailyLimit() - todayEarned);
        int monthRemaining = Math.max(0, rule.getMonthlyLimit() - monthEarned);

        Instant fromInclusive = fromDate == null ? null : QueryValidationSupport.startOfKstDay(fromDate);
        Instant toExclusive = toDate == null ? null : QueryValidationSupport.startOfNextKstDay(toDate);

        List<LedgerEntryRow> rows = earnRepository.findMyLedgerEntries(
                userId,
                fromInclusive,
                toExclusive,
                parsedType,
                cursorKey == null ? null : cursorKey.occurredAt(),
                cursorKey == null ? null : cursorKey.entryId(),
                appliedSize + 1);

        PageSlice<LedgerEntryRow, LedgerCursorKey> slice =
                PageSlice.of(rows, appliedSize, r -> new LedgerCursorKey(r.occurredAt(), r.entryId()));
        String nextCursor = cursorCodec.encode(slice.nextKey(), fromKey, toKey, typeKey);

        Summary summary = new Summary(
                account.availableBalance(),
                account.totalBalance(),
                account.heldAmount(),
                rule.getRideLimit(),
                rule.getDailyLimit(),
                rule.getMonthlyLimit(),
                todayEarned,
                todayRemaining,
                monthEarned,
                monthRemaining);
        List<Entry> entries = slice.items().stream()
                .map(r -> new Entry(
                        r.entryId(),
                        r.entryType(),
                        r.amount(),
                        r.occurredAt(),
                        r.tenantId(),
                        r.stationId(),
                        r.earnSide(),
                        r.rentalId(),
                        r.paymentId(),
                        r.migrationId(),
                        r.adjustmentId()))
                .toList();
        return new Result(summary, entries, nextCursor, appliedSize);
    }

    private static @Nullable LedgerEntryType parseEntryType(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LedgerEntryType.valueOf(raw.strip());
        } catch (IllegalArgumentException e) {
            throw new BusinessException(MIL_INVALID_REQUEST, "알 수 없는 마일리지 내역 구분입니다.");
        }
    }

    private static int resolveSize(@Nullable Integer size) {
        if (size == null) {
            return DEFAULT_SIZE;
        }
        if (size < 1 || size > MAX_SIZE) {
            throw new BusinessException(MIL_INVALID_REQUEST, "조회 건수는 1~50 사이여야 합니다.");
        }
        return size;
    }

    public record LedgerCursorKey(Instant occurredAt, String entryId) {}

    public record Result(
            Summary summary, List<Entry> entries, @Nullable String nextCursor, int size) {}

    public record Summary(
            long availableBalance,
            long totalBalance,
            long heldAmount,
            int rideLimit,
            int dailyLimit,
            int monthlyLimit,
            int todayEarned,
            int todayRemaining,
            int monthEarned,
            int monthRemaining) {}

    public record Entry(
            String entryId,
            LedgerEntryType entryType,
            int amount,
            Instant occurredAt,
            @Nullable String tenantId,
            @Nullable String stationId,
            @Nullable EarnSide earnSide,
            @Nullable String rentalId,
            @Nullable String paymentId,
            @Nullable String migrationId,
            @Nullable String adjustmentId) {}
}
