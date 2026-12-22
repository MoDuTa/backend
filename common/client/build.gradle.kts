plugins {
    id("moduta.common-library")
}

dependencies {
    api(projects.common.core)
    api(libs.spring.boot.starter.restclient)
}
