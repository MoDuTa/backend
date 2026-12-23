plugins {
    id("moduta.common-library")
}

dependencies {
    api(projects.common.core)
    // 서비스가 @Scheduled와 @SchedulerLock을 직접 붙인다
    api(libs.shedlock.spring)
    implementation(projects.common.persistence)
    implementation(libs.shedlock.provider.jdbc.template)
    implementation(libs.micrometer.core)

    testImplementation(testFixtures(projects.common.persistence))
    testImplementation(projects.common.testSupport)
}
