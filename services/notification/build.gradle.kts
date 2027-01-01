plugins {
    id("moduta.service")
}

dependencies {
    implementation(projects.common.web)
    implementation(projects.common.client)
    implementation(projects.common.event)
    implementation(projects.common.persistence)
    // 보관 기간이 지난 공통 테이블의 줄을 지우는 작업을 돌린다
    implementation(projects.common.scheduler)

    testImplementation(projects.common.testSupport)
    testImplementation(testFixtures(projects.common.event))
}
