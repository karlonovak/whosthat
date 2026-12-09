# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

whosthat watches Hikvision CCTV cameras, runs person detection on JPEG snapshots and sends the snapshot to a
Telegram group when a person is found. Plain Java 21 (no framework, no web UI). One container runs per camera,
configured entirely by environment variables (see `README.md` and `whosthat.env.example`).

## Branches

The branches are separate product lines, not a linear history. Check which one you are on before changing anything.

- `2.0` — the plain-Java rewrite (this code), the only line in use. It is being rolled out camera by camera (image
  `whosthat:2026-12-plain`); cameras not yet switched run the old Spring build `whosthat:2023-06-stream-timeout`.
- `2.x-hotfix` — the old Spring Boot + OpenCV + YOLOv3 app (Java 11, Gradle 6.7.1), kept for reference and rollback.
- `3.0` — abandoned rewrite with YOLOv8 TorchScript. Its deployment files now live on `2.0`.
- `master` — older line, diverged from the others.

## Build and test

Gradle 9 needs JDK 17+; the project uses a Java 21 toolchain. Set
`export JAVA_HOME=$(/usr/libexec/java_home -v 21)` before every `./gradlew` call.

```sh
./gradlew build                          # compile + all tests
./gradlew test --tests '*MotionGateTest' # a single test class
./gradlew installDist                    # -> build/install/whosthat/bin/whosthat
```

Model tests need `models/yolov3.weights` + `models/yolov3.cfg` (and `models/yolo11m.onnx` for the ONNX test) and are
skipped when missing. `models/` is git-ignored; never commit model files, snapshots or credentials.

## Architecture

Package `hr.kn.whosthat`. Flow: **trigger -> snapshot -> crop -> detect -> notify**.

- `Main`: `Config.fromEnv` (bad config logs the message and exits 2), loads OpenCV, wires everything. In motion mode
  it runs `MotionTrigger` on the main thread and logs `Motion stream alive: N events in the last minute` every minute
  (the server watchdog depends on it, don't remove it). If the trigger dies with an Error, `Main` exits 1 so Docker
  restarts the container. Otherwise `PollingTrigger` runs on a non-daemon executor.
- `Config`: all env vars (names and defaults unchanged from the Spring version, plus `DETECTOR`, `YOLO_MODEL`,
  `YOLO_MODEL_SIZE`, `DETECTION_THRESHOLD`). `CAM_CROP_RECTANGLES` format `x1xy1,x2xy2_...`.
- `camera/HikvisionCamera`: blocking Apache HttpClient 5, BASIC/DIGEST. Snapshot read timeout 20 s; motion stream is
  an endless response with a 60 s idle timeout (the camera sends heartbeats).
- `trigger/`: `MotionTrigger` reconnects forever after 5 s; `VMD` lines trigger, debounced by `MotionGate`
  (`CAM_FREQUENCY_IN_S`, +60 s after a positive detection). `PollingTrigger` runs a fixed-rate schedule.
- `image/`: `Images` (OpenCV loading/decoding), `Cropper` blacks out `CAM_CROP_RECTANGLES`.
- `detect/`: `PeopleDetector` with `Yolo3Detector` (default; darknet via OpenCV DNN, 608x608, threshold 0.85, same
  algorithm as the old app) and `OnnxYoloDetector` (`DETECTOR=onnx`, YOLO11, letterboxed, off by default).
  `Detectors.create(Config)` picks one. The ONNX model is yolo11m, exported in `models/` with
  `uvx --python 3.12 --from ultralytics yolo export model=yolo11m.pt format=onnx imgsz=640 opset=12`.
- `notify/`: `TelegramNotifier` sends the *uncropped* snapshot (own OkHttp client: 10 s connect, 20 s read, 30 s per
  call, IPv4 preferred since the server has no IPv6 route; a network failure is retried once, then thrown);
  `RateLimitedNotifier` applies `TELEGRAM_NOTIFICATION_THRESHOLD_IN_S` and only counts sends that returned.
- `Pipeline.runOnce()`: one cycle; logs and returns false on any Exception, lets Errors propagate.

Memory is mostly native (OpenCV + YOLO, ~2-3 GB per instance); the Java heap is small (`JAVA_OPTS=-Xmx512m` in compose).

## Docker

Multi-stage `Dockerfile` (Gradle `installDist` in `eclipse-temurin:21-jdk`, run on `eclipse-temurin:21-jre`). It
contains no models; they come from the `./models:/models:ro` volume. Build with `docker build -t whosthat:<tag> .`
(on the x86_64 server; on an Apple Silicon Mac add `--platform linux/amd64`).

## Deployment (home server)

```sh
ssh -i ~/.ssh/home_server_id_ed25519 knovak@192.168.6.193
```

Ubuntu 24.04, Docker 29, linux x86_64. The server also runs unrelated stacks (themountain, pokedon, cloudflared,
karlo-dev). Touch only whosthat, and confirm every server command with the owner first.

- `~/whosthat/compose.yml` (tracked in this repo): two services sharing one anchor, `whosthat_kuca_ulaz` and
  `whosthat_ured_ulaz`, each with its own untracked env file (`kuca_ulaz.env`, `ured_ulaz.env`, real secrets, never
  copy them off the server). The image tag is set once in the `x-whosthat` anchor (`pull_policy: never`,
  `restart: always`, `mem_limit: 3g`), and `./models` is mounted at `/models`.
- `~/whosthat/watchdog.sh` (tracked): run by cron every minute, logs to `~/whosthat-watchdog.log`. It restarts a
  container whose last log line is older than 5 minutes.
- Old images `whosthat:2023-06` and `whosthat:2023-06-stream-timeout` stay for rollback. Planned new tag:
  `whosthat:2026-12-plain`.

### Rollout of the plain-Java version (each step confirmed with the owner)

1. (done 2026-12-09) Server checkout: in `~/whosthat`, `git stash push -m "3.0 Dockerfile WIP"`,
   `git fetch && git checkout 2.0`; then set the `compose.yml` anchor back to `whosthat:2023-06-stream-timeout` as a
   local server edit (2.0's anchor already names the new tag). Check that `kuca_ulaz.env`, `ured_ulaz.env`, `yolov3.weights`, `darknet/` and `old/` are untouched.
   `mkdir -p models && ln yolov3.weights models/yolov3.weights && cp darknet/cfg/yolov3.cfg models/`.
2. (done 2026-12-09) Env files: back up both to `old/*.env.bak`, then set `YOLO_WEIGHTS=/models/yolov3.weights` and
   `YOLO_CONFIG=/models/yolov3.cfg` with `sed -i`. The old image sees `/models` through the compose anchor too, so
   rollback keeps working.
3. (done 2026-12-09) Build on the server: `docker build -t whosthat:2026-12-plain .`
4. One camera first: edit `compose.yml` locally on the server so the anchor keeps
   `whosthat:2023-06-stream-timeout` and `ured_ulaz` gets `image: whosthat:2026-12-plain`; `docker compose up -d`.
   Verify: `docker logs --since 5m whosthat_ured_ulaz` shows `whosthat started (detector=yolov3, trigger=motion)` and
   `Motion stream alive` once a minute; `docker stats --no-stream` under 3 GB; the watchdog log shows no restarts;
   walking past the camera produces a Telegram photo.
5. After a few days, if the owner is happy: point the anchor at `whosthat:2026-12-plain`, remove the per-service
   override (leaving `compose.yml` identical to the tracked one), `docker compose up -d`, verify both cameras.
   Rollback at any point: put the previous tag back and `docker compose up -d`. The 2.x code was already merged into
   `2.0` (2026-12-09).

Verify any deploy with `docker compose ps`, `docker logs --tail 50 whosthat_kuca_ulaz` and `tail ~/whosthat-watchdog.log`.
