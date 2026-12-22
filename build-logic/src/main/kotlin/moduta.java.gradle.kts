import net.ltgt.gradle.errorprone.CheckSeverity
import net.ltgt.gradle.errorprone.errorprone

plugins {
    java
    id("net.ltgt.errorprone")
    id("com.diffplug.spotless")
    id("moduta.test")
    id("moduta.dependency-rules")
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

dependencies {
    implementation(platform(lib("spring-boot-bom")))
    annotationProcessor(platform(lib("spring-boot-bom")))
    testImplementation(platform(lib("spring-boot-bom")))
    errorprone(platform(lib("spring-boot-bom")))

    compileOnly(lib("jspecify"))
    testCompileOnly(lib("jspecify"))

    // 순서를 지킨다: Lombok이 만든 getter·builder를 MapStruct가 읽는다
    compileOnly(lib("lombok"))
    annotationProcessor(lib("lombok"))
    annotationProcessor(lib("lombok-mapstruct-binding"))
    annotationProcessor(lib("mapstruct-processor"))
    implementation(lib("mapstruct"))

    testCompileOnly(lib("lombok"))
    testAnnotationProcessor(platform(lib("spring-boot-bom")))
    testAnnotationProcessor(lib("lombok"))

    errorprone(lib("error-prone-core"))
    errorprone(lib("nullaway"))
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(
        listOf(
            "-parameters",
            // processing: 매퍼가 없는 모듈에서도 MapStruct 옵션을 넘기므로 뜨는 경고라 끈다
            "-Xlint:all,-processing",
        ),
    )
    // 매퍼는 main에만 둔다. 시험 코드에는 MapStruct 처리기가 없다
    if (name == "compileJava") {
        options.compilerArgs.addAll(
            listOf(
                "-Amapstruct.defaultComponentModel=spring",
                "-Amapstruct.unmappedTargetPolicy=ERROR",
            ),
        )
    }
    options.errorprone {
        disableWarningsInGeneratedCode = true
        // null 검사는 main 코드만 한다
        val isMain = this@configureEach.name == "compileJava"
        check("NullAway", if (isMain) CheckSeverity.ERROR else CheckSeverity.OFF)
        option("NullAway:AnnotatedPackages", "com.moduta")
    }
}

spotless {
    java {
        target("src/*/java/**/*.java")
        palantirJavaFormat(libVersion("palantir-java-format"))
        removeUnusedImports()
        trimTrailingWhitespace()
        endWithNewline()
    }
}
