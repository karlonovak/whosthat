# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

whosthat watches Hikvision CCTV cameras, runs person detection on JPEG snapshots and sends the snapshot to a
Telegram group when a person is found. Spring Boot 2.4 app (no web UI; `DumpController` is a leftover stub).
One container runs per camera, configured entirely by environment variables.

## Branches

The branches are separate product lines, not a linear history. Check which one you are on before changing anything.

- `2.0` / `2.x-hotfix` — OpenCV + YOLOv3 (darknet), Java 11, Gradle 6.7.1. **This is what runs in production.**
  Hotfixes go on `2.x-hotfix` and are fast-forwarded into `2.0`.
- `3.0` — rewrite with YOLOv8 TorchScript (`PeopleDetectorYOLO8`), Java 21, Spring Boot bootBuildImage. Also holds the
  deployment files (`compose.yml`, `watchdog.sh`, `whosthat.env.example`, `.dockerignore`). The server's
  `~/whosthat` checkout is on this branch, but it is **not** what is deployed.
- `master` — older line, diverged from both.

A fix to the motion stream or detection logic on 2.x usually also needs porting to `3.0`.

## Build

Gradle 6.7.1 needs **JDK 11** (it does not run on 17+). On this Mac, `java` defaults to 11; if not, set
`JAVA_HOME=$(/usr/libexec/java_home -v 11)`.

```sh
./gradlew compileJava   # quick check
./gradlew bootJar       # -> build/libs/whosthat-0.0.1-SNAPSHOT.jar (fat jar, ~145 MB, bundles linux x86_64 OpenCV natives)
```

There are no tests (`src/test` does not exist). Check behaviour by deploying and watching the logs.

`build/libs/` can hold stale jars from other branches (e.g. `*-plain.jar`). Only `whosthat-0.0.1-SNAPSHOT.jar` matters.

Don't use `./gradlew docker` or the `Dockerfile` to build images any more. The base image `openjdk:17.0.1-slim-buster`
and the darknet weights download no longer work. Production images are built by layering a new jar onto the
existing image (see Deployment).

## Architecture

Flow: **trigger → snapshot → crop → detect → notify**, all wired in `DetectionScheduler` (constructor starts it).

- **Trigger** (`TRIGGER_TYPE`):
  - `motion`: subscribes to the camera's ISAPI alert stream (`MOTION_ADDRESS`, an endless HTTP response) via
    `CameraCommunicator.acquireCameraMotions()`. Lines containing `VMD` trigger detection, debounced by
    `CAM_FREQUENCY_IN_S`. After a positive detection, motion is ignored for another 60 s.
    The camera sends heartbeat lines every few seconds, so 60 s with no lines → `timeout` → the stream terminates
    and reconnects after 5 s. A `Motion stream alive: N events` line is logged every minute; the server
    watchdog depends on it (see below). Don't remove it.
  - anything else: polls a snapshot every `CAM_FREQUENCY_IN_S`.
- **Snapshot**: `CameraCommunicator.acquireCameraPhoto()` GETs `CAM_ADDRESS` (blocking, 20 s timeout). Both camera
  clients are WebClients over Apache HttpClient 5 with BASIC/DIGEST creds (`config/HttpClientConfig`).
- **Crop**: `PhotoCropper` blacks out `CAM_CROP_RECTANGLES` (format `x1xy1,x2xy2_...`, e.g. `1980x0,2688x480`).
- **Detect**: `PeopleDetector` interface. `PeopleDetectorYOLO` is `@Primary` (OpenCV DNN, YOLOv3 darknet weights/cfg from
  `YOLO_WEIGHTS`/`YOLO_CONFIG`, confidence 0.85). `PeopleDetectorHog` and `PeopleDetectorMotion` are unused alternatives
  (Motion has a hardcoded ROI). The native OpenCV lib is loaded in `WhosThatApplication.main` (`OpenCV.loadShared()`).
- **Notify**: `TelegramService.sendPhoto` sends the *uncropped* snapshot, rate limited by
  `TELEGRAM_NOTIFICATION_THRESHOLD_IN_S`.

`event/CamEventStreamerOkHttp` is a standalone `main` experiment, not used by the app.

Config: `application.properties` maps env vars to properties. `TRIGGER_TYPE` and `MOTION_ADDRESS` are required
(no defaults) but are missing from the README and `whosthat.env`. `SERVER_PORT` must differ per instance if they share
a network. `whosthat.env` is tracked on this branch; don't put real camera or Telegram credentials in it.

Memory: most of the memory is native (OpenCV + YOLO, ~2–3 GB per instance). The Java heap is small (`-Xmx512m`).
`DetectionScheduler` calls `System.gc()` after each detection on purpose, to free native Mats.

## Deployment (home server)

```sh
ssh -i ~/.ssh/home_server_id_ed25519 knovak@192.168.6.193
```

Ubuntu 24.04, Docker 29, linux x86_64. The server also runs unrelated stacks (themountain, pokedon, cloudflared,
karlo-dev). Touch only whosthat.

- `~/whosthat/compose.yml`: two services sharing one anchor, `whosthat_kuca_ulaz` and `whosthat_ured_ulaz`, each with
  its own env file (`kuca_ulaz.env`, `ured_ulaz.env`, real secrets, never copy them off the server).
  The image tag is set once in the `x-whosthat` anchor (`pull_policy: never`, `restart: always`, `mem_limit: 3g`).
- `~/whosthat/watchdog.sh`: run by cron every minute, logs to `~/whosthat-watchdog.log`. It restarts a container
  whose last log line is older than 5 minutes, so the app must keep logging (the "Motion stream alive" line).
- Images: `whosthat:2023-06` (= `latest`, original full build with darknet in `/opt/darknet`) and
  `whosthat:2023-06-stream-timeout` (currently deployed = `2.x-hotfix` @ `bb639f4`). The latter was built in
  `~/whosthat-hotfix-build/` with `Dockerfile.hotfix`:
  ```dockerfile
  FROM whosthat:2023-06
  COPY build/libs/whosthat-0.0.1-SNAPSHOT.jar /opt/whosthat.jar
  ```

### Deploying a new 2.x version from the local repo

```sh
# 1. build locally (JDK 11)
./gradlew bootJar

# 2. copy the jar into the server's build context
scp -i ~/.ssh/home_server_id_ed25519 build/libs/whosthat-0.0.1-SNAPSHOT.jar \
    knovak@192.168.6.193:whosthat-hotfix-build/build/libs/

# 3. on the server: build a new tag on top of the 2023-06 base (use a new descriptive tag, keep the old one for rollback)
cd ~/whosthat-hotfix-build && docker build -f Dockerfile.hotfix -t whosthat:2023-06-<name> .

# 4. point compose at it and recreate both instances
cd ~/whosthat && sed -i 's|image: whosthat:.*|image: whosthat:2023-06-<name>|' compose.yml && docker compose up -d

# 5. verify
docker compose ps
docker logs --tail 50 whosthat_kuca_ulaz   # "Started WhosThatApplication", then "Motion stream alive" each minute
tail ~/whosthat-watchdog.log               # no new restarts
```

To roll back, put the previous tag back in `compose.yml` and run `docker compose up -d`. `compose.yml` is tracked on the
server's `3.0` checkout, so a changed image tag shows up as a local modification there. Commit it to `3.0` if it should
stay.
