package com.moduta.rental.regional.application.migration.dto;

import com.moduta.rental.regional.domain.migration.MigratedRental;
import com.moduta.rental.regional.domain.migration.MigrationHeldField;
import com.moduta.rental.regional.domain.migration.MigrationOutcome;
import com.moduta.rental.regional.domain.migration.MigrationRejectReason;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 이관 대여 저장의 결과
 *
 * @param heldFields 사본에 없는 항목. 보류일 때만 있다
 * @param rental 저장한 값. 저장했거나 처음 건에 연결했을 때만 있다
 */
public record SaveMigratedRentalResult(
        String reflectRequestId,
        MigrationOutcome outcome,
        @Nullable MigrationRejectReason rejectReason,
        @Nullable List<MigrationHeldField> heldFields,
        @Nullable MigratedRental rental) {}
