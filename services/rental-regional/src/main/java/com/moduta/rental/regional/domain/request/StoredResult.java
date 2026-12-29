package com.moduta.rental.regional.domain.request;

import org.jspecify.annotations.Nullable;

/**
 * 확정해 저장한 처음 결과.
 *
 * @param result 처음 돌려준 결과(JSON)
 */
public record StoredResult(@Nullable String contentHash, String result) {}
