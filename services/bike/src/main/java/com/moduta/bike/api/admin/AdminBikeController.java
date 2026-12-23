package com.moduta.bike.api.admin;

import com.moduta.bike.application.ChangeBikeType;
import com.moduta.bike.application.GetBike;
import com.moduta.bike.application.ListBikes;
import com.moduta.bike.application.RegisterBike;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse.Page;
import com.moduta.common.web.user.CurrentUser;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

/** F-BIK-01·02 관할 관리자 자전거 등록·조회·종류 변경. */
@RestController
@RequestMapping("/admin/bike/bikes")
@RequiredArgsConstructor
public class AdminBikeController {
    private final BikeAccess access;
    private final BikeAdminInput input;
    private final BikeReadApiMapper mapper;
    private final RegisterBike registerBike;
    private final ListBikes listBikes;
    private final GetBike getBike;
    private final ChangeBikeType changeBikeType;

    @PostMapping
    public ResponseEntity<?> register(CurrentUser user, IdempotencyKey key, @RequestBody JsonNode request) {
        access.local(user);
        var result = registerBike.execute(key, input.registration(request));
        return ResponseEntity.status(result.status()).body(result.body());
    }

    @GetMapping
    public BikeResponses.ListResponse list(CurrentUser user, @RequestParam MultiValueMap<String, String> query) {
        access.local(user);
        var result = listBikes.execute(BikeAdminInput.query(query, false), false);
        return new BikeResponses.ListResponse(
                mapper.toItems(result.items()),
                new Page(result.nextCursor(), result.size()),
                mapper.toCounts(Objects.requireNonNull(result.counts())));
    }

    @GetMapping("/{bikeRef}")
    public ApiResponse<BikeResponses.Detail> detail(CurrentUser user, @PathVariable String bikeRef) {
        access.local(user);
        return ApiResponse.of(mapper.toDetail(getBike.execute(bikeRef, false)));
    }

    @PatchMapping("/{bikeRef}")
    public ApiResponse<ChangeBikeType.Result> change(
            CurrentUser user, @PathVariable String bikeRef, @RequestBody JsonNode request) {
        access.local(user);
        return ApiResponse.of(changeBikeType.execute(bikeRef, user.userId(), input.change(request)));
    }
}
