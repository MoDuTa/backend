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
    implementation(libs.bouncycastle.provider)

    testImplementation(projects.common.testSupport)
    testImplementation(testFixtures(projects.common.event))
    testImplementation(libs.wiremock.standalone)
}

// 시험이 명세의 단말 메시지 샘플을 읽는다. 샘플이 바뀌면 시험을 다시 돌린다
tasks.withType<Test>().configureEach {
    inputs.file(isolated.rootProject.projectDirectory.file("docs/rental/Rent_단말메시지_샘플.json"))
}
