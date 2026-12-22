package com.moduta.common.core.deployment;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;

/** 빈을 만들기 전에 배포 설정을 읽어야 하는 곳에서 쓴다. */
public final class Deployment {

    private Deployment() {}

    /** {@code moduta.*} 설정이 없으면(공통 모듈의 작은 시험 등) null이다. */
    public static @Nullable ModutaProperties bind(Environment environment) {
        return Binder.get(environment).bind("moduta", ModutaProperties.class).orElse(null);
    }
}
