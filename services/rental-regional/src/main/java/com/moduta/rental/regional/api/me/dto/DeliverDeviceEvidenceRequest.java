package com.moduta.rental.regional.api.me.dto;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** API-RNT-04 단말 증거 전달 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DeliverDeviceEvidenceRequest {

    /** 빠지거나 null이면 빈 목록이 되어 거절된다. */
    @Size(min = 1, max = 50)
    @JsonSetter(nulls = Nulls.SKIP)
    private List<@NotNull @Valid DeviceEvidenceRequest> evidences = List.of();
}
