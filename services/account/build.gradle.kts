plugins {
    id("moduta.service")
}

dependencies {
    implementation(libs.nimbus.jwt)
    implementation(libs.redis.sync)
    implementation(libs.bouncycastle.provider)
    implementation(projects.common.web)
    implementation(projects.common.client)
    implementation(projects.common.event)
    implementation(projects.common.persistence)
    implementation(projects.common.tenant)
    implementation(projects.common.scheduler)

    testImplementation(projects.common.testSupport)
    testImplementation(libs.wiremock.standalone)
}
