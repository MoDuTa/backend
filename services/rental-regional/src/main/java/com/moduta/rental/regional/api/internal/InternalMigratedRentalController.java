package com.moduta.rental.regional.api.internal;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.rental.regional.api.internal.dto.FindMigrationResultsRequest;
import com.moduta.rental.regional.api.internal.dto.FindMigrationResultsResponse;
import com.moduta.rental.regional.api.internal.dto.SaveMigratedRentalRequest;
import com.moduta.rental.regional.api.internal.dto.SaveMigratedRentalResponse;
import com.moduta.rental.regional.api.internal.mapper.InternalMigratedRentalApiMapper;
import com.moduta.rental.regional.application.migration.FindMigrationResults;
import com.moduta.rental.regional.application.migration.SaveMigratedRental;
import jakarta.validation.Valid;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-RNT-35 이관된 과거 대여 저장. 저장은 같은 지역의 integration만, 결과 조회는 철거 전 확인을 하는 tenant도 부른다. */
@RestController
@RequestMapping("/internal/rental/migrated-rentals")
@RequiredArgsConstructor
@AllowedCallers(ServiceModule.INTEGRATION)
public class InternalMigratedRentalController {

    private final SaveMigratedRental saveMigratedRental;
    private final FindMigrationResults findMigrationResults;
    private final InternalMigratedRentalApiMapper mapper;

    /** API-RNT-44 이관 대여 저장 */
    @PostMapping
    public ApiResponse<SaveMigratedRentalResponse> saveMigratedRental(
            @Valid @RequestBody SaveMigratedRentalRequest request) {
        return ApiResponse.of(mapper.toResponse(
                saveMigratedRental.execute(mapper.toCommand(request)), Objects.requireNonNull(request.getTenantId())));
    }

    /** API-RNT-45 이관 대여 저장 결과 조회 */
    @PostMapping("/result-queries")
    @AllowedCallers({ServiceModule.INTEGRATION, ServiceModule.TENANT})
    public ApiResponse<FindMigrationResultsResponse> findMigrationResults(
            @Valid @RequestBody FindMigrationResultsRequest request) {
        return ApiResponse.of(mapper.toResponse(
                findMigrationResults.execute(Objects.requireNonNull(request.getReflectRequestIds())),
                Objects.requireNonNull(request.getTenantId())));
    }
}
