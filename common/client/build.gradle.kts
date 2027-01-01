plugins {
    id("moduta.common-library")
}

dependencies {
    api(projects.common.core)
    api(libs.spring.boot.starter.restclient)
    // 트랜잭션 안의 호출을 막는 데 쓴다
    implementation(libs.spring.tx)

    testImplementation(projects.common.web)
    testImplementation(testFixtures(projects.common.core))
    testImplementation(libs.wiremock.standalone)
    testImplementation(libs.spring.boot.starter.actuator)
    testImplementation(libs.spring.boot.starter.zipkin)
    testImplementation(libs.micrometer.tracing.bridge.brave)
}
