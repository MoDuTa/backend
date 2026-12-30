plugins {
    id("moduta.service")
}

dependencies {
    implementation(projects.common.web)
    implementation(projects.common.client)
    implementation(projects.common.event)
    implementation(projects.common.persistence)

    testImplementation(projects.common.testSupport)
    testImplementation(testFixtures(projects.common.event))
    testImplementation(libs.wiremock.standalone)
}
