FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY gradlew build.gradle settings.gradle ./
COPY gradle/ gradle/
# Dependencies and the YOLO11 model (80 MB download) get their own cached layer; it is rebuilt only when
# build.gradle changes.
RUN ./gradlew --no-daemon dependencies modelJar
COPY src/ src/
RUN ./gradlew --no-daemon installDist -x test \
    && mkdir /model && mv build/install/whosthat/lib/whosthat-model.jar /model/

FROM eclipse-temurin:21-jre
# The model jar is reproducible, so this layer is reused across code changes.
COPY --from=build /model/whosthat-model.jar /app/lib/
COPY --from=build /src/build/install/whosthat /app
ENTRYPOINT ["/app/bin/whosthat"]
