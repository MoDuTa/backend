package com.moduta.bike.application;

import static com.moduta.bike.domain.BikeError.*;

import com.moduta.bike.domain.BikeNumber;
import com.moduta.bike.domain.BikeReadRepository;
import com.moduta.bike.domain.BikeReadRepository.BikeRow;
import com.moduta.bike.domain.BikeReadRepository.Filters;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.page.CursorCodec;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-BIK-02 목록과 집계를 한 시점의 검색 결과에서 읽는다. */
@Service
@RequiredArgsConstructor
public class ListBikes {
    private static final Set<String> STATES = Set.of("ACTIVE", "INSPECTION", "DEVICE_CHECK");
    private static final Set<String> TYPES = Set.of("STANDARD", "ELECTRIC");
    private static final Set<String> REASONS = Set.of(
            "BREAKDOWN_REPORT",
            "FIELD_FAULT",
            "BAD_SIGNATURE",
            "COMM_FAULT",
            "POST_RIDE_CHECK",
            "UNRECOVERED",
            "LTE_FAULT");

    public record Command(
            @Nullable String operationStatus,
            @Nullable String reasonType,
            @Nullable String bikeNo,
            @Nullable String bikeType,
            @Nullable String cursor,
            @Nullable String size) {}

    private final DeploymentNames names;
    private final BikeReadRepository bikes;
    private final CursorCodec cursors;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BikeLookup.ListResult execute(Command c, boolean central) {
        var status = c.operationStatus();
        var reason = c.reasonType();
        var number = c.bikeNo();
        var type = c.bikeType();
        if ((status != null && !STATES.contains(status))
                || (reason != null && !REASONS.contains(reason))
                || (number != null && !number.matches("[0-9-]{1,10}"))
                || (type != null && (central || !TYPES.contains(type))))
            throw new BusinessException(BIK_INVALID_REQUEST);
        int size = pageSize(c.size());
        String region = names.tenantId().orElseThrow().value();
        var filters = new Filters(status, type, number, reason);
        Object[] conditions = {central ? "API-BIK-05" : "API-BIK-02", region, filters, size};
        String token = c.cursor();
        if ("".equals(token)) throw new BusinessException(BIK_INVALID_CURSOR);
        String after = cursors.decode(token, String.class, conditions);
        if (after != null && !BikeNumber.isLocalNumber(after, region)) throw new BusinessException(BIK_INVALID_CURSOR);
        var page = PageSlice.of(bikes.list(filters, after, size + 1), size, BikeRow::bikeNo);
        var reasons = bikes.reasons(page.items().stream().map(BikeRow::bikeId).toList());
        var items = page.items().stream()
                .map(b -> new BikeLookup.Item(
                        b.bikeNo(),
                        region,
                        b.bikeType(),
                        b.operationStatus(),
                        reasons.getOrDefault(b.bikeId(), List.of())))
                .toList();
        return new BikeLookup.ListResult(
                items, central ? null : bikes.counts(filters), cursors.encode(page.nextKey(), conditions), size);
    }

    private static int pageSize(@Nullable String size) {
        if (size == null) return 20;
        if (!size.matches("[0-9]{1,3}")) throw new BusinessException(BIK_INVALID_REQUEST);
        int parsed = Integer.parseInt(size);
        if (parsed < 1 || parsed > 100) throw new BusinessException(BIK_INVALID_REQUEST);
        return parsed;
    }
}
