package com.moduta.mileage.api.me.dto;

import com.moduta.common.core.response.PageResponse;

/** API-MIL-06 내 마일리지 조회 최상위 응답({@code {"data": {"summary": …, "entries": []}, "page": …}}). */
public record MyMileagePageResponse(MyMileageResponse data, PageResponse.Page page) {}
