plugins {
    id("moduta.service")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation(projects.common.web)
    implementation(projects.common.client)
    implementation(projects.common.event)
    implementation(projects.common.persistence)
    implementation(projects.common.tenant)
    implementation(projects.common.scheduler)

    testImplementation(projects.common.testSupport)
}
