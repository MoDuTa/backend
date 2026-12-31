package com.moduta.rental.regional.infra.client.central.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-52 응답. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PreserveRidesClientResponse {
    private @Nullable Integer createdCount;
    private @Nullable Integer mergedCount;
    private @Nullable List<String> unlinkedIds;
}
