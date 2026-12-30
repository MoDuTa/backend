package com.moduta.policy.api.operatingquery;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.policy.application.operatingquery.ListSellingPassProducts;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** F-POL-02 판매 중 이용권 확인 */
@RestController
@RequiredArgsConstructor
public class PassProductController {
    private final ListSellingPassProducts products;

    // API-POL-03 판매 중 이용권 목록
    @GetMapping("/policy/pass-products")
    public ApiResponse<JsonNode> list(@RequestParam String tenantId) {
        return ApiResponse.of(products.execute(tenantId));
    }
}
