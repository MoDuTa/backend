package com.moduta.rental.regional.domain.migration;

import org.jspecify.annotations.Nullable;

/**
 * 반영 요청 번호 하나의 확정 결과(ERD 3.34)
 *
 * @param historyId 저장했거나 연결한 이관 대여. 거절이면 없다
 * @param rejectReason 거절한 이유. 거절이 아니면 없다
 */
public record MigrationRequest(
        String reflectRequestId,
        MigrationOutcome outcome,
        @Nullable String historyId,
        @Nullable MigrationRejectReason rejectReason,
        String contentHash) {

    public static MigrationRequest saved(String reflectRequestId, MigratedRental rental) {
        return new MigrationRequest(
                reflectRequestId, MigrationOutcome.SAVED, rental.getHistoryId(), null, rental.getContentHash());
    }

    public static MigrationRequest linked(String reflectRequestId, MigratedRental rental) {
        return new MigrationRequest(
                reflectRequestId, MigrationOutcome.LINKED, rental.getHistoryId(), null, rental.getContentHash());
    }

    public static MigrationRequest withdrawn(String reflectRequestId, String contentHash) {
        return new MigrationRequest(
                reflectRequestId, MigrationOutcome.REJECTED, null, MigrationRejectReason.WITHDRAWN, contentHash);
    }
}
