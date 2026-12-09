FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY gradlew build.gradle settings.gradle ./
COPY gradle/ gradle/
RUN ./gradlew --no-daemon dependencies
COPY src/ src/
RUN ./gradlew --no-daemon installDist -x test

FROM eclipse-temurin:21-jre
COPY --from=build /src/build/install/whosthat /app
ENTRYPOINT ["/app/bin/whosthat"]
