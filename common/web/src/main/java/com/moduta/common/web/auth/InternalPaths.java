package com.moduta.common.web.auth;

final class InternalPaths {

    static final String PATTERN = "/internal/**";

    private InternalPaths() {}

    static boolean isInternal(String path) {
        return path.startsWith("/internal/");
    }
}
