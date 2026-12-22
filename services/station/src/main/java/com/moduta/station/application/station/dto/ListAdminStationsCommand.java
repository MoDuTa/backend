package com.moduta.station.application.station.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-STN-02 관리자 대여소 조회와 정보·운영 상태 변경. 관리 대여소 검색 조건. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListAdminStationsCommand {
    private final @Nullable String status;
    private final @Nullable String cursor;
    private final @Nullable Integer size;
}
