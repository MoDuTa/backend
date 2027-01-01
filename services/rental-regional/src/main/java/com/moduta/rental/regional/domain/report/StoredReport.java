package com.moduta.rental.regional.domain.report;

import org.jspecify.annotations.Nullable;

/**
 * 처리할 신고.
 *
 * @param targetId 대여 요청 번호나 대여 번호. 두 번호는 같으므로 대여가 확정됐으면 어느 쪽이든 그 대여의 번호다
 * @param decisionId 받아들인 결정 이력 번호. 처리 전이면 null
 */
public record StoredReport(
        UserReport report, String targetId, @Nullable String decisionId) {}
