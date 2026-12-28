package com.moduta.integration.api.internal;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.integration.application.AssetNotice;
import com.moduta.integration.application.ReceiveAssets.Receipt;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** F-ITG-01 자산 완료 목록 통지. */
@RestController
@RequiredArgsConstructor
public class AssetNoticeController {
    private final AssetNotice receive;

    @AllowedCallers(ServiceModule.INTEGRATION)
    @PostMapping("/internal/integration/asset-submissions")
    public ResponseEntity<ApiResponse<Receipt>> submit(@RequestBody AssetNotice.Notice notice) {
        var result = receive.execute(notice);
        return ResponseEntity.status(result.created() ? 201 : 200).body(ApiResponse.of(result));
    }
}
