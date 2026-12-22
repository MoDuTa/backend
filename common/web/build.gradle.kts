plugins {
    id("moduta.common-library")
}

dependencies {
    api(projects.common.core)
    api(libs.spring.boot.starter.webmvc)
    api(libs.spring.boot.starter.validation)

    testFixturesApi(testFixtures(projects.common.core))
    testFixturesApi(libs.spring.boot.starter.webmvc.test)

    testImplementation(testFixtures(projects.common.core))
}
