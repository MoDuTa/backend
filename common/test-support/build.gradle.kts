plugins {
    id("moduta.common-library")
}

dependencies {
    api(projects.common.core)
    api(libs.spring.boot.starter.test)
    api(libs.spring.boot.testcontainers)
    api(libs.testcontainers.postgresql)
    api(libs.testcontainers.kafka)
}

// 시험 컨테이너도 로컬과 같은 스키마·계정 스크립트를 쓴다
tasks.processResources {
    from(rootProject.layout.projectDirectory.file("local/init-schemas.sql"))
    val postgresImage = "postgres:${libs.versions.image.postgres.get()}"
    val kafkaImage = "apache/kafka:${libs.versions.image.kafka.get()}"
    val redisImage = "redis:${libs.versions.image.redis.get()}"
    inputs.property("redisImage", redisImage)
    inputs.property("postgresImage", postgresImage)
    inputs.property("kafkaImage", kafkaImage)
    filesMatching("moduta-test-images.properties") {
        expand("postgresImage" to postgresImage, "kafkaImage" to kafkaImage, "redisImage" to redisImage)
    }
}
