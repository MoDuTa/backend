package com.moduta.prediction.api.publicapi.dto;

import com.moduta.prediction.api.dto.IdFormats;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** API-PRD-01 지도용 포화도 조회 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GetSaturationLevelsRequest {

    @NotEmpty
    @Size(max = 200)
    private List<@NotNull @Pattern(regexp = IdFormats.ID) String> stationIds = List.of();
}
