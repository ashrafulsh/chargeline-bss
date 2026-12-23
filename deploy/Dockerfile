ARG JRE_IMAGE
FROM ${JRE_IMAGE} AS layers
ARG MODULE
WORKDIR /layers
COPY ${MODULE}/target/*.jar service.jar
RUN java -Djarmode=tools -jar service.jar extract --layers --launcher --destination extracted

FROM ${JRE_IMAGE}
RUN apk upgrade --no-cache
RUN addgroup -S -g 10001 chargeline && adduser -S -D -H -u 10001 -G chargeline chargeline
WORKDIR /service
COPY --from=layers /layers/extracted/dependencies/ ./
COPY --from=layers /layers/extracted/spring-boot-loader/ ./
COPY --from=layers /layers/extracted/snapshot-dependencies/ ./
COPY --from=layers /layers/extracted/application/ ./
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+ExitOnOutOfMemoryError"
USER 10001:10001
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
