plugins {
    id("moduta.service")
}

dependencies {
    implementation(platform(libs.spring.cloud.bom))
    implementation(projects.common.core)
    implementation(libs.spring.cloud.starter.gateway)
}
