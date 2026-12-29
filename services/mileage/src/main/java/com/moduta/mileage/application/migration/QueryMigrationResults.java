package com.moduta.mileage.application.migration;

import static com.moduta.mileage.domain.MileageErrorCode.MIL_FORBIDDEN;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_RESULT_QUERY_INVALID;

import com.moduta.common.core.error.BusinessException;
import com.moduta.mileage.domain.migration.MigrationRepository;
import com.moduta.mileage.domain.migration.MigrationRepository.MigrationAdjustmentRow;
import com.moduta.mileage.domain.migration.MigrationRepository.MigrationRequestRow;
import com.moduta.mileage.domain.migration.MigrationRepository.MigrationRow;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-MIL-13 이관 저장 결과 조회(API-MIL-14, D-MIL-37·42·47).
 *
 * <p>읽기 전용으로 integration·tenant가 요청한 번호 목록(1~100개)의 저장/정정 결과를 요청 순서대로 반환한다.
 * 다른 지자체 번호나 미저장 번호는 NOT_FOUND로 답하며, 아무것도 저장하거나 잔액을 바꾸지 않는다.
 */
@Service
@RequiredArgsConstructor
public class QueryMigrationResults {

    private static final int MAX_IDS = 100;
    private static final Pattern TENANT_PATTERN = Pattern.compile("^[0-9]{3}$");

    private final MigrationRepository repository;

    @Transactional(readOnly = true)
    public Result execute(@Nullable String headerTenantId, Command cmd) {
        if (cmd.tenantId() == null || !TENANT_PATTERN.matcher(cmd.tenantId()).matches()) {
            throw new BusinessException(MIL_RESULT_QUERY_INVALID, "지자체 번호 형식이 올바르지 않습니다.");
        }
        if (headerTenantId == null || !headerTenantId.equals(cmd.tenantId())) {
            throw new BusinessException(MIL_FORBIDDEN, "호출 지역과 요청 지자체 번호가 일치하지 않습니다.");
        }
        String requestType = cmd.requestType();
        if (!"MIGRATION".equals(requestType) && !"ADJUSTMENT".equals(requestType)) {
            throw new BusinessException(MIL_RESULT_QUERY_INVALID, "requestType은 MIGRATION 또는 ADJUSTMENT여야 합니다.");
        }
        List<String> requestIds = cmd.requestIds();
        if (requestIds == null || requestIds.isEmpty() || requestIds.size() > MAX_IDS) {
            throw new BusinessException(MIL_RESULT_QUERY_INVALID);
        }
        Set<String> seen = new HashSet<>(requestIds.size());
        for (String id : requestIds) {
            if (id == null || id.isBlank() || id.length() > 40 || !seen.add(id)) {
                throw new BusinessException(MIL_RESULT_QUERY_INVALID, "요청 번호 목록에 빈 값 또는 중복이 있습니다.");
            }
        }

        if ("MIGRATION".equals(requestType)) {
            return queryMigrations(cmd.tenantId(), requestIds);
        }
        return queryAdjustments(cmd.tenantId(), requestIds);
    }

    private Result queryMigrations(String tenantId, List<String> requestIds) {
        List<MigrationRequestRow> rows = repository.findMigrationRequestsByIds(tenantId, requestIds);
        Map<String, MigrationRequestRow> byReqId = new HashMap<>(rows.size());
        for (MigrationRequestRow row : rows) {
            byReqId.put(row.requestId(), row);
        }

        List<Item> items = new ArrayList<>(requestIds.size());
        for (String reqId : requestIds) {
            MigrationRequestRow req = byReqId.get(reqId);
            if (req == null) {
                items.add(Item.notFound(reqId));
                continue;
            }
            if ("REJECTED".equals(req.outcome())) {
                items.add(
                        new Item(reqId, "REJECTED", req.rejectReason(), null, null, null, req.decidedAt(), null, null));
                continue;
            }
            String migrationId = req.migrationId();
            MigrationRow migration = migrationId == null
                    ? null
                    : repository.findMigrationById(migrationId).orElse(null);
            if (migration == null) {
                items.add(Item.notFound(reqId));
                continue;
            }
            String linkedRequestId = "LINKED".equals(req.outcome()) ? migration.firstRequestId() : null;
            StoreMigratedMileage.Result stored =
                    StoreMigratedMileage.fromMigration(migration.firstRequestId(), "STORED", migration);
            items.add(new Item(
                    reqId,
                    "STORED",
                    null,
                    linkedRequestId,
                    migration.migrationId(),
                    null,
                    migration.storedAt(),
                    stored,
                    null));
        }
        return new Result("MIGRATION", List.copyOf(items));
    }

    private Result queryAdjustments(String tenantId, List<String> requestIds) {
        List<MigrationAdjustmentRow> rows = repository.findAdjustmentsByRequestIds(tenantId, requestIds);
        Map<String, MigrationAdjustmentRow> byReqId = new HashMap<>(rows.size());
        for (MigrationAdjustmentRow row : rows) {
            byReqId.put(row.requestId(), row);
        }

        List<Item> items = new ArrayList<>(requestIds.size());
        for (String reqId : requestIds) {
            MigrationAdjustmentRow row = byReqId.get(reqId);
            if (row == null) {
                items.add(Item.notFound(reqId));
                continue;
            }
            MigrationAdjustmentRow effective = row;
            String linkedRequestId = null;
            if ("LINKED".equals(row.outcome()) && row.linkedRequestId() != null) {
                linkedRequestId = row.linkedRequestId();
                effective = repository
                        .findAdjustmentByRequestId(row.linkedRequestId())
                        .orElse(row);
            }
            MigrationRow migration =
                    repository.findMigrationById(effective.migrationId()).orElse(null);
            if (migration == null) {
                items.add(Item.notFound(reqId));
                continue;
            }
            AdjustMigratedMileage.Result adjResult = AdjustMigratedMileage.fromRow(effective, migration, null);
            items.add(new Item(
                    reqId,
                    effective.outcome(),
                    effective.rejectReason(),
                    linkedRequestId,
                    effective.migrationId(),
                    effective.adjustmentId(),
                    effective.decidedAt(),
                    null,
                    adjResult));
        }
        return new Result("ADJUSTMENT", List.copyOf(items));
    }

    public record Command(
            @Nullable String tenantId,
            @Nullable String requestType,
            @Nullable List<String> requestIds) {}

    public record Result(String requestType, List<Item> results) {}

    public record Item(
            String requestId,
            String result,
            @Nullable String rejectReason,
            @Nullable String linkedRequestId,
            @Nullable String migrationId,
            @Nullable String adjustmentId,
            @Nullable Instant decidedAt,
            StoreMigratedMileage.@Nullable Result stored,
            AdjustMigratedMileage.@Nullable Result adjustment) {

        static Item notFound(String requestId) {
            return new Item(requestId, "NOT_FOUND", null, null, null, null, null, null, null);
        }
    }
}
