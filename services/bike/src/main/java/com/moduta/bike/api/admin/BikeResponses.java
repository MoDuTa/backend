package com.moduta.bike.api.admin;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.moduta.common.core.response.PageResponse.Page;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.Builder;
import org.jspecify.annotations.Nullable;

/** F-BIK-02 각 관리자 범위에 맞춘 응답. 단말 공개키는 응답에 포함하지 않는다. */
public final class BikeResponses {
    private BikeResponses() {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    @Builder
    public record Reason(String reasonType, @Nullable String basisId, OffsetDateTime assignedAt) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    @Builder
    public record Binding(
            String bindingId,
            @Nullable String deviceId,
            OffsetDateTime boundAt,
            String keyState,
            @Nullable OffsetDateTime expiresAt) {}

    @Builder
    public record Item(String bikeNo, String tenantId, String bikeType, String operationStatus, List<Reason> reasons) {}

    public record Counts(long active, long inspection, long deviceCheck) {}

    public record ListResponse(List<Item> data, Page page, Counts counts) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Detail(
            String bikeNo,
            String tenantId,
            String bikeType,
            String operationStatus,
            List<Reason> reasons,
            @Nullable String currentBindingId,
            List<Binding> blockableBindings,
            @Nullable OffsetDateTime replaceableAt) {}

    public record Central(String bikeNo, String operationStatus, List<String> reasons) {}
}
