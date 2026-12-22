plugins {
    `kotlin-dsl`
}

dependencies {
    implementation(libs.plugin.spring.boot)
    implementation(libs.plugin.error.prone)
    implementation(libs.plugin.spotless)
}
