package com.moduta.rental.regional.application.migration;

import com.moduta.rental.regional.application.copy.CopyTestConfig;
import com.moduta.rental.regional.application.migration.dto.SaveMigratedRentalCommand;
import com.moduta.rental.regional.domain.rental.EndReason;
import java.time.OffsetDateTime;

/** API-RNT-44 요청 예시의 값 */
final class MigrationTestData {

    static final String USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632040";

    private MigrationTestData() {}

    static SaveMigratedRentalCommand command(String reflectRequestId) {
        return command(reflectRequestId, "R-2025-000871", 1000);
    }

    static SaveMigratedRentalCommand command(String reflectRequestId, String legacyRentalId, Integer legacyFee) {
        return SaveMigratedRentalCommand.builder()
                .reflectRequestId(reflectRequestId)
                .userId(USER)
                .legacyOrgId("SEOUL_BIKE")
                .legacyRentalId(legacyRentalId)
                .bikeNo(CopyTestConfig.BIKE)
                .rentStationId(CopyTestConfig.STATION)
                .returnStationId("001-S2")
                .startedAt(OffsetDateTime.parse("2025-11-02T09:00:00+09:00"))
                .endedAt(OffsetDateTime.parse("2025-11-02T09:40:00+09:00"))
                .endReason(EndReason.RETURNED)
                .legacyFee(legacyFee)
                .legacyFeeUnit(legacyFee == null ? null : "KRW")
                .build();
    }
}
