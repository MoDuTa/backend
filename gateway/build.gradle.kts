plugins {
    id("moduta.service")
}

dependencies {
    testImplementation(projects.common.testSupport)
    testImplementation(libs.wiremock.standalone)
    implementation(libs.nimbus.jwt)
    implementation(libs.redis.reactive)
    implementation(platform(libs.spring.cloud.bom))
    implementation(projects.common.core)
    implementation(libs.spring.cloud.starter.gateway)
}

// 운영 JAR에 포함하지 않고 테스트에서만 라우팅 표와 대조한다.
tasks.processTestResources {
    from(rootProject.file("docs/gateway/Gateway_API명세서.md"))
}
