plugins {
    id("moduta.common-library")
}

dependencies {
    api(projects.common.core)
    api(libs.spring.boot.starter.webmvc)
    api(libs.spring.boot.starter.validation)
}
