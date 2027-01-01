package com.moduta.rental.regional.application.bike.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 관리자가 찾은 미회수 자전거 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RestoreFoundBikeCommand {
    private final String bikeNo;

    /** 발견 대여소 */
    private final String stationId;

    private final @Nullable String memo;

    /** 처리하는 관리자의 계정 번호 */
    private final String adminId;
}
