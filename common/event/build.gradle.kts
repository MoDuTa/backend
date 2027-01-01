plugins {
    id("moduta.common-library")
}

dependencies {
    api(projects.common.core)
    api(libs.spring.boot.starter.kafka)
    implementation(projects.common.persistence)
    implementation(libs.spring.boot.starter.jackson)
    implementation(libs.micrometer.core)

    testFixturesApi(testFixtures(projects.common.persistence))
    testFixturesImplementation(libs.spring.boot.starter.jackson)

    testImplementation(projects.common.testSupport)
    testImplementation(libs.spring.boot.starter.actuator)
    testImplementation(libs.spring.boot.starter.zipkin)
    testImplementation(libs.micrometer.tracing.bridge.brave)
}
