# syntax=docker/dockerfile:1
# One image recipe for every service:
#   docker build --build-arg SERVICE=account-service -t digital-bank/account-service .
# The build stage is identical for all services, so Docker reuses it and the Gradle build runs once.

FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace
COPY gradlew settings.gradle build.gradle ./
COPY gradle gradle
RUN sed -i 's/\r$//' gradlew && chmod +x gradlew && ./gradlew --no-daemon --version > /dev/null
COPY . .
RUN sed -i 's/\r$//' gradlew \
 && ./gradlew --no-daemon -q bootJar \
 && mkdir /jars \
 && for jar in */build/libs/*.jar; do \
      case "$jar" in *-plain.jar) ;; *) cp "$jar" "/jars/$(dirname "$(dirname "$(dirname "$jar")")").jar" ;; esac; \
    done

FROM eclipse-temurin:21-jdk AS layers
ARG SERVICE
WORKDIR /layers
COPY --from=build /jars/${SERVICE}.jar app.jar
RUN java -Djarmode=tools -jar app.jar extract --layers --launcher --destination extracted

FROM eclipse-temurin:21-jre
ARG SERVICE
LABEL org.opencontainers.image.title="digital-bank-${SERVICE}" \
      org.opencontainers.image.source="https://github.com/abdullaabdullayev/digital-bank"
RUN groupadd --system --gid 10001 bank && useradd --system --uid 10001 --gid bank --no-create-home bank
WORKDIR /app
# least-changing layers first: dependencies rarely change, application classes change on every commit
COPY --from=layers /layers/extracted/dependencies/ ./
COPY --from=layers /layers/extracted/spring-boot-loader/ ./
COPY --from=layers /layers/extracted/snapshot-dependencies/ ./
COPY --from=layers /layers/extracted/application/ ./
USER 10001:10001
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError -Djava.io.tmpdir=/tmp"
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
