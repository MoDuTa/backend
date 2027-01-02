package com.moduta.billing.application.pass;

import com.moduta.billing.application.pass.dto.ListMyPassesQuery;
import com.moduta.billing.application.pass.dto.MyPassCursor;
import com.moduta.billing.application.pass.dto.MyPassPosition;
import com.moduta.billing.application.pass.dto.MyPassResult;
import com.moduta.billing.application.pass.dto.MyPassScope;
import com.moduta.billing.application.pass.mapper.MyPassResultMapper;
import com.moduta.billing.domain.copy.TenantSnapshot;
import com.moduta.billing.domain.copy.TenantSnapshotRepository;
import com.moduta.billing.domain.member.Member;
import com.moduta.billing.domain.member.MemberRepository;
import com.moduta.billing.domain.member.WithdrawalLockRepository;
import com.moduta.billing.domain.pass.BlockReason;
import com.moduta.billing.domain.pass.Pass;
import com.moduta.billing.domain.pass.PassDisplayStatus;
import com.moduta.billing.domain.pass.PassRefund;
import com.moduta.billing.domain.pass.PassRefundRepository;
import com.moduta.billing.domain.pass.PassRepository;
import com.moduta.billing.domain.pass.PassRepositoryCustom.IssuedPosition;
import com.moduta.billing.domain.pass.PassUsageRepository;
import com.moduta.billing.domain.pass.RefundEstimate;
import com.moduta.billing.domain.succession.SuccessionRequestRepository;
import com.moduta.billing.domain.succession.SuccessionWaiting;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.persistence.DatabaseTime;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-BIL-03 내 이용권 목록 및 선택 지자체 상태 조회. 화면 상태와 예상 환불액은 저장하지 않고 조회 시각으로 계산한다.
 * 이어 받는 쪽의 화면 상태만 첫 쪽을 조회한 시각을 쓴다.
 *
 * <p>보유 중과 승계 대기는 지자체마다 몇 건뿐이라 모두 읽어 정렬하고, 계속 쌓이는 지난 이용권만 한 쪽씩 읽는다.
 */
@Service
@RequiredArgsConstructor
public class ListMyPasses {

    private final MemberRepository members;
    private final WithdrawalLockRepository withdrawalLocks;
    private final PassRepository passes;
    private final PassUsageRepository usages;
    private final PassRefundRepository refunds;
    private final SuccessionRequestRepository successions;
    private final TenantSnapshotRepository snapshots;
    private final MyPassResultMapper mapper;
    private final DatabaseTime databaseTime;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageSlice<MyPassResult, MyPassCursor> execute(ListMyPassesQuery query) {
        Instant now = databaseTime.now();
        @Nullable MyPassCursor cursor = query.getAfter();
        Instant listedAt = cursor == null ? now : cursor.listedAt();
        @Nullable MyPassPosition after = cursor == null ? null : cursor.position();
        int limit = query.getSize() + 1;
        List<Row> rows = new ArrayList<>();
        if (query.getScope() != MyPassScope.PAST) {
            findHolding(query, listedAt).stream()
                    .filter(row -> after == null || row.position().compareTo(after) > 0)
                    .sorted((one, other) -> one.position().compareTo(other.position()))
                    .limit(limit)
                    .forEach(rows::add);
        }
        if (query.getScope() != MyPassScope.HOLDING && rows.size() < limit) {
            rows.addAll(findPast(query, after, listedAt, limit - rows.size()));
        }
        PageSlice<Row, MyPassCursor> page =
                PageSlice.of(rows, query.getSize(), row -> new MyPassCursor(listedAt, row.position()));
        Details details = readDetails(query.getUserId(), page.items());
        return page.map(row -> toResult(row, details, now));
    }

    private List<Row> findHolding(ListMyPassesQuery query, Instant listedAt) {
        List<Pass> held = passes.findHeld(query.getUserId(), query.getTenantId(), listedAt.atOffset(ZoneOffset.UTC));
        List<SuccessionWaiting> waiting = successions.findWaiting(query.getUserId(), query.getTenantId());
        boolean hasUnpaid = hasUnpaid(query.getUserId());
        Map<String, TenantSnapshot> tenants = findTenants(held.stream().map(Pass::getTenantId));
        List<Row> rows = new ArrayList<>();
        for (Pass pass : held) {
            List<BlockReason> reasons = findRestrictions(hasUnpaid, tenants.get(pass.getTenantId()), listedAt);
            PassDisplayStatus displayStatus = pass.findDisplayStatus(!reasons.isEmpty(), listedAt);
            rows.add(new Row(
                    MyPassPosition.of(displayStatus, pass.getIssuedAt(), pass.getPassId()),
                    displayStatus,
                    displayStatus == PassDisplayStatus.UNAVAILABLE ? reasons : List.of(),
                    pass,
                    null));
        }
        for (SuccessionWaiting request : waiting) {
            rows.add(new Row(
                    MyPassPosition.of(
                            PassDisplayStatus.SUCCESSION_WAITING, request.receivedAt(), request.successionId()),
                    PassDisplayStatus.SUCCESSION_WAITING,
                    List.of(),
                    null,
                    request));
        }
        return rows;
    }

    private List<Row> findPast(ListMyPassesQuery query, @Nullable MyPassPosition after, Instant listedAt, int limit) {
        @Nullable
        IssuedPosition position = after == null || !after.isPast() ? null : new IssuedPosition(after.at(), after.id());
        OffsetDateTime at = listedAt.atOffset(ZoneOffset.UTC);
        return passes.findPast(query.getUserId(), query.getTenantId(), at, position, limit).stream()
                .map(pass -> {
                    PassDisplayStatus displayStatus = pass.findDisplayStatus(false, listedAt);
                    return new Row(
                            MyPassPosition.of(displayStatus, pass.getIssuedAt(), pass.getPassId()),
                            displayStatus,
                            List.of(),
                            pass,
                            null);
                })
                .toList();
    }

    /** 사본에 없는 지자체는 제한하는지 알 수 없어 제한으로 보이지 않는다. 대여할 때 rental이 다시 확인한다. */
    private static List<BlockReason> findRestrictions(boolean hasUnpaid, @Nullable TenantSnapshot tenant, Instant now) {
        List<BlockReason> reasons = new ArrayList<>();
        if (hasUnpaid) {
            reasons.add(BlockReason.ARREARS);
        }
        if (tenant != null && tenant.hasStatus() && !tenant.isPurchaseAllowed(now)) {
            reasons.add(BlockReason.TENANT_RESTRICTED);
        }
        return reasons;
    }

    /** 이번 쪽에 보일 이용권에 붙는 값을 한 번에 읽는다. */
    private Details readDetails(String userId, List<Row> rows) {
        List<Pass> shown = rows.stream().map(Row::pass).filter(Objects::nonNull).toList();
        List<String> passIds = shown.stream().map(Pass::getPassId).toList();
        return new Details(
                withdrawalLocks.isWithdrawingOrWithdrawn(userId),
                passIds.isEmpty() ? Set.of() : new HashSet<>(usages.findPassIdsInUse(passIds)),
                passIds.isEmpty()
                        ? Map.of()
                        : refunds.findLatest(userId, passIds).stream()
                                .collect(Collectors.toMap(PassRefund::getPassId, Function.identity())),
                successions.findSuccessionIds(shown.stream()
                        .map(Pass::getSuccessionRequestId)
                        .filter(Objects::nonNull)
                        .toList()),
                findTenants(rows.stream().map(Row::tenantId)));
    }

    private MyPassResult toResult(Row row, Details details, Instant now) {
        @Nullable TenantSnapshot tenant = details.tenants().get(row.tenantId());
        @Nullable String tenantName = tenant == null ? null : tenant.name();
        @Nullable Pass pass = row.pass();
        if (pass == null) {
            return mapper.toWaiting(
                    Objects.requireNonNull(row.waiting()),
                    new MyPassResultMapper.WaitingEntry(row.position(), tenantName));
        }
        @Nullable String requestId = pass.getSuccessionRequestId();
        boolean isInUse = details.passIdsInUse().contains(pass.getPassId());
        return mapper.toResult(
                pass,
                RefundEstimate.of(pass, isInUse, details.isWithdrawing(), now),
                new MyPassResultMapper.PassEntry(
                        row.position(),
                        requestId == null ? null : details.successionIds().get(requestId),
                        tenantName,
                        row.displayStatus(),
                        row.displayReasons(),
                        details.lastRefunds().get(pass.getPassId())));
    }

    private boolean hasUnpaid(String userId) {
        return members.findById(userId).filter(Member::hasUnpaid).isPresent();
    }

    private Map<String, TenantSnapshot> findTenants(Stream<String> tenantIds) {
        return snapshots.findAll(tenantIds.collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(TenantSnapshot::tenantId, Function.identity()));
    }

    /** 목록의 한 줄. 이용권과 승계 대기 가운데 하나만 있다. */
    private record Row(
            MyPassPosition position,
            PassDisplayStatus displayStatus,
            List<BlockReason> displayReasons,
            @Nullable Pass pass,
            @Nullable SuccessionWaiting waiting) {

        String tenantId() {
            return pass != null
                    ? pass.getTenantId()
                    : Objects.requireNonNull(waiting).tenantId();
        }
    }

    private record Details(
            boolean isWithdrawing,
            Set<String> passIdsInUse,
            Map<String, PassRefund> lastRefunds,
            Map<String, String> successionIds,
            Map<String, TenantSnapshot> tenants) {}
}
