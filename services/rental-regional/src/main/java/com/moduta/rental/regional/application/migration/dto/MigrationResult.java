package com.moduta.rental.regional.application.migration.dto;

import com.moduta.rental.regional.domain.migration.MigratedRental;
import com.moduta.rental.regional.domain.migration.MigrationOutcome;
import com.moduta.rental.regional.domain.migration.MigrationRejectReason;
import org.jspecify.annotations.Nullable;

/**
 * 반영 요청 번호 하나의 저장 결과
 *
 * @param firstReflectRequestId 처음 저장한 건의 번호. 원본이 같아 연결한 번호일 때만 있다
 * @param rental 저장한 값. 거절이거나 기록이 없으면 없다
 */
public record MigrationResult(
        String reflectRequestId,
        MigrationOutcome outcome,
        @Nullable MigrationRejectReason rejectReason,
        @Nullable String firstReflectRequestId,
        @Nullable MigratedRental rental) {}
