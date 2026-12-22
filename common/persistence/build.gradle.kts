plugins {
    id("moduta.common-library")
}

dependencies {
    api(projects.common.core)
    api(libs.spring.boot.starter.data.jpa)
    api(libs.spring.boot.starter.flyway)
    runtimeOnly(libs.flyway.database.postgresql)
    runtimeOnly(libs.postgresql)
}
