# 사용: ./gradlew :services:billing:bootJar
#       docker build --build-arg MODULE_DIR=services/billing -t moduta/billing:<커밋> .
# 기반 이미지는 인프라팀과 맞춤(디렉터리 설계 9장). Dockerfile은 줄 끝 주석을 받지 않으므로 윗줄에 씀
ARG BASE_IMAGE=amazoncorretto:21-al2023-headless

FROM ${BASE_IMAGE} AS extract
ARG MODULE_DIR
WORKDIR /work
COPY ${MODULE_DIR}/build/libs/app.jar app.jar
RUN java -Djarmode=tools -jar app.jar extract --layers --launcher --destination extracted

FROM ${BASE_IMAGE}
WORKDIR /app
COPY --from=extract /work/extracted/dependencies/ ./
COPY --from=extract /work/extracted/spring-boot-loader/ ./
COPY --from=extract /work/extracted/snapshot-dependencies/ ./
COPY --from=extract /work/extracted/application/ ./
USER 10001
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "org.springframework.boot.loader.launch.JarLauncher"]
