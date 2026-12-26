package com.moduta.bike.api.internal;

import static com.moduta.bike.domain.BikeError.BIK_INVALID_REQUEST;
import static com.moduta.common.core.service.ServiceModule.*;

import com.moduta.bike.application.*;
import com.moduta.bike.domain.BikeSnapshots;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.web.auth.AllowedCallers;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

/** F-BIK-08 API-BIK-16~19. 자전거와 정비센터 대조 권한을 분리한다. */
@RestController
@RequestMapping("/internal/bike")
@RequiredArgsConstructor
public class InternalBikeController {
    private final ListBikeVersions versions;
    private final ListBikeSnapshots snapshots;
    private final ListCenterVersions centers;
    private final ListCenterSnapshots details;

    @AllowedCallers({RENTAL_REGIONAL, SIMULATOR})
    @GetMapping("/bikes/versions")
    public PageResponse<BikeSnapshots.Version> versions(@RequestParam MultiValueMap<String, String> query) {
        if (!Set.of("cursor", "size").containsAll(query.keySet())
                || query.values().stream().anyMatch(v -> v.size() != 1))
            throw new BusinessException(BIK_INVALID_REQUEST);
        var size = query.getFirst("size");
        if (size != null && !size.matches("[0-9]{1,4}")) throw new BusinessException(BIK_INVALID_REQUEST);
        return versions.execute(query.getFirst("cursor"), size == null ? 5000 : Integer.parseInt(size));
    }

    @AllowedCallers({RENTAL_REGIONAL, SIMULATOR})
    @GetMapping("/bikes/snapshots")
    public PageResponse<BikeSnapshots.Asset> assets(@RequestParam MultiValueMap<String, String> query) {
        var values = query.get("bikeNos");
        if (query.size() != 1 || values == null || values.size() != 1) throw new BusinessException(BIK_INVALID_REQUEST);
        return snapshots.execute(List.of(values.getFirst().split(",", -1)));
    }

    @AllowedCallers(FIELD_OPS)
    @GetMapping("/maintenance-centers/versions")
    public PageResponse<BikeSnapshots.CenterVersion> centers(@RequestParam MultiValueMap<String, String> query) {
        if (!query.isEmpty()) throw new BusinessException(BIK_INVALID_REQUEST);
        return centers.execute();
    }

    @AllowedCallers(FIELD_OPS)
    @GetMapping("/maintenance-centers/snapshots")
    public PageResponse<BikeSnapshots.Center> details(@RequestParam MultiValueMap<String, String> query) {
        var values = query.get("centerIds");
        if (query.size() != 1 || values == null) throw new BusinessException(BIK_INVALID_REQUEST);
        return details.execute(values);
    }
}
