package com.moduta.bike.application;

import com.moduta.bike.domain.BikeReadRepository.Binding;
import com.moduta.bike.domain.BikeReadRepository.Counts;
import com.moduta.bike.domain.BikeReadRepository.Reason;
import com.moduta.bike.domain.BikeType;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** F-BIK-02 관리자 조회에 필요한 자전거와 현재 사유. */
public final class BikeLookup {
    private BikeLookup() {}

    public record Item(
            String bikeNo, String tenantId, BikeType bikeType, String operationStatus, List<Reason> reasons) {}

    public record ListResult(
            List<Item> items,
            @Nullable Counts counts,
            @Nullable String nextCursor,
            int size) {}

    public record Detail(
            Item item,
            @Nullable String currentBindingId,
            List<Binding> blockableBindings,
            @Nullable OffsetDateTime replaceableAt) {}
}
