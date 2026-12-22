package com.moduta.common.core.idempotency;

import com.moduta.common.core.deployment.DeploymentNames;

/**
 * 멱등 키를 보낸 주체. 같은 키라도 주체가 다르면 다른 요청이다(공통 API·DB 규격 10장).
 *
 * @param type {@code USER} 또는 {@code SERVICE}
 * @param id 계정 번호 또는 {@code central.billing}, {@code 001.rental}
 */
public record RequestActor(Type type, String id) {

    public enum Type {
        USER,
        SERVICE
    }

    public static RequestActor user(String userId) {
        return new RequestActor(Type.USER, userId);
    }

    public static RequestActor service(DeploymentNames caller) {
        String scope = caller.tenantId().map(Object::toString).orElse("central");
        return new RequestActor(Type.SERVICE, scope + "." + caller.serviceName());
    }
}
