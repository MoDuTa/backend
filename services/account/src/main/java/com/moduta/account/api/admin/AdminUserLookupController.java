package com.moduta.account.api.admin;

import static com.moduta.account.api.StaffHeaders.actor;

import com.moduta.account.application.staff.LookupUsers;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

/** F-ACC-21 지자체 이용자 최소 정보 제공. 회원 번호를 숫자에서 문자열로 강제 변환하지 않는다. */
@RestController
@RequiredArgsConstructor
public class AdminUserLookupController {
    private final LookupUsers lookup;

    @PostMapping("/admin/account/user-lookups")
    public ApiResponse<LookupUsers.Result> users(CurrentUser user, @RequestBody JsonNode body) {
        var token = body.path("userVerifyToken");
        var requested = body.path("userIds");
        List<String> ids = new ArrayList<>();
        if (requested.isArray())
            for (var id : requested) {
                if (!id.isString() || id.asString().isBlank()) {
                    ids.clear();
                    break;
                }
                ids.add(id.asString());
                if (ids.size() > 100) break;
            }
        return ApiResponse.of(lookup.execute(actor(user), token.isString() ? token.asString() : "", ids));
    }
}
