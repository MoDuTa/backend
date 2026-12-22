package com.moduta.common.scheduler;

import java.util.function.Supplier;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.jspecify.annotations.Nullable;
import org.springframework.util.function.SingletonSupplier;

/** 프록시를 만드는 빈은 다른 빈보다 먼저 뜬다. 지표와 번호 만드는 빈까지 일찍 만들지 않게 처음 돌 때 가져온다. */
final class LazyJobRunInterceptor implements MethodInterceptor {

    private final Supplier<JobRunInterceptor> target;

    LazyJobRunInterceptor(Supplier<JobRunInterceptor> target) {
        this.target = SingletonSupplier.of(target);
    }

    @Override
    public @Nullable Object invoke(MethodInvocation call) throws Throwable {
        return target.get().invoke(call);
    }
}
