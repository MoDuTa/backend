package com.moduta.integration.api.internal;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.integration.application.StationNumbers;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
public class StationNumberController {
    private final StationNumbers numbers;

    @AllowedCallers(ServiceModule.PREDICTION)
    @GetMapping("/internal/integration/station-numbers")
    public ApiResponse<StationNumbers.Result> get() {
        return ApiResponse.of(numbers.execute());
    }
}
