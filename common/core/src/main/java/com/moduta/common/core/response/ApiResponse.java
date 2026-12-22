package com.moduta.common.core.response;

/** 단건 성공 응답 {@code {"data": …}} */
public record ApiResponse<T>(T data) {

    public static <T> ApiResponse<T> of(T data) {
        return new ApiResponse<>(data);
    }
}
