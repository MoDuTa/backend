plugins {
    id("moduta.service")
}

dependencies {
    implementation(projects.common.web)
    implementation(projects.common.client)
    implementation(projects.common.event)
    implementation(projects.common.persistence)
    implementation(projects.common.tenant)
    implementation(projects.common.scheduler)

    // AI팀 자료를 S3에 올린다(F-PRD-08). 쓰지 않는 HTTP 클라이언트는 빼고 JDK의 것을 쓰는 가벼운 것만 둔다
    implementation(libs.aws.s3) {
        exclude(group = "software.amazon.awssdk", module = "apache5-client")
        exclude(group = "software.amazon.awssdk", module = "netty-nio-client")
    }
    implementation(libs.aws.url.connection.client)

    testImplementation(projects.common.testSupport)
    testImplementation(testFixtures(projects.common.event))
    testImplementation(libs.wiremock.standalone)
}
