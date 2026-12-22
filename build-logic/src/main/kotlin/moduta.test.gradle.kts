import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins {
    java
}

dependencies {
    testImplementation(platform(lib("spring-boot-bom")))
    testImplementation(lib("spring-boot-starter-test"))
    testRuntimeOnly(lib("junit-platform-launcher"))
}

tasks.withType<Test>().configureEach {
    testLogging {
        events("failed")
        exceptionFormat = TestExceptionFormat.FULL
        showStandardStreams = false
    }
}

// Docker 없이 끝나는 시험
val unitTest = tasks.named<Test>("test") {
    useJUnitPlatform { excludeTags("integration") }
}

// 컨테이너를 쓰는 시험(@IntegrationTest)
val integrationTest = tasks.register<Test>("integrationTest") {
    description = "컨테이너를 쓰는 시험을 돌립니다."
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("integration") }
    shouldRunAfter(unitTest)
    // 태그가 붙은 시험이 없는 모듈도 있다
    failOnNoDiscoveredTests = false
}

unitTest { failOnNoDiscoveredTests = false }

tasks.named("check") {
    dependsOn(integrationTest)
}
