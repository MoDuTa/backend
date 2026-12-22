plugins {
    id("moduta.common-library")
}

dependencies {
    api(projects.common.core)
    api(libs.spring.boot.starter.data.jpa)
    api(libs.spring.boot.starter.flyway)
    implementation(libs.spring.boot.starter.jackson)
    runtimeOnly(libs.flyway.database.postgresql)
    runtimeOnly(libs.postgresql)

    testFixturesApi(testFixtures(projects.common.core))
    testFixturesApi(libs.spring.boot.starter.data.jpa.test)

    testImplementation(projects.common.testSupport)
}
