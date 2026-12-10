# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

whosthat watches Hikvision CCTV cameras, runs person detection on JPEG snapshots and sends the snapshot to a
Telegram group when a person is found. Plain Java 21 (no framework, no web UI). One container runs per camera,
configured entirely by environment variables (see `README.md` and `whosthat.env.example`).

## Branches

- `master` — the main line (this code): plain Java 21 with YOLO11m, deployed on both cameras. Work and deploy from here.
- `2.0` — where the plain-Java rewrite was developed; fast-forwarded into `master` on 2026-12-10 and frozen there.
- `2.x-hotfix` — the old Spring Boot + OpenCV + YOLOv3 app (Java 11, Gradle 6.7.1), kept for reference.
- `3.0` — abandoned rewrite with YOLOv8 TorchScript, kept for reference.

## Build and test

Gradle 9 needs JDK 17+; the project uses a Java 21 toolchain. Set
`export JAVA_HOME=$(/usr/libexec/java_home -v 21)` before every `./gradlew` call.

```sh
./gradlew build                          # compile + all tests
./gradlew test --tests '*MotionGateTest' # a single test class
./gradlew installDist                    # -> build/install/whosthat/bin/whosthat
```

The YOLO11m model is not in git: Gradle's `downloadModel` fetches `yolo11m.onnx` from the GitHub release
`model-yolo11m-1` (URL and SHA-256 in `build.gradle`), caches it in `~/.gradle/caches/whosthat/` and `modelJar` puts it
on the runtime classpath as `/model/yolo11m.onnx` in a reproducible `whosthat-model.jar`. Never commit model files,
snapshots or credentials.

## Architecture

Package `hr.kn.whosthat`. Flow: **trigger -> snapshot -> crop -> detect -> notify**.

- `Main`: `Config.fromEnv` (bad config logs the message and exits 2), loads OpenCV, wires everything. In motion mode
  it runs `MotionTrigger` on the main thread and logs `Motion stream alive: N events in the last minute` every minute
  (the server watchdog depends on it, don't remove it). If the trigger dies with an Error, `Main` exits 1 so Docker
  restarts the container. Otherwise `PollingTrigger` runs on a non-daemon executor.
- `Config`: all env vars (names and defaults unchanged from the Spring version, minus the YOLO paths, plus
  `DETECTION_THRESHOLD`). Unknown variables (e.g. old `YOLO_WEIGHTS`) are ignored. `CAM_CROP_RECTANGLES` format `x1xy1,x2xy2_...`.
- `camera/HikvisionCamera`: blocking Apache HttpClient 5, BASIC/DIGEST. Snapshot read timeout 20 s; motion stream is
  an endless response with a 60 s idle timeout (the camera sends heartbeats).
- `trigger/`: `MotionTrigger` reconnects forever after 5 s; `VMD` lines trigger, debounced by `MotionGate`
  (`CAM_FREQUENCY_IN_S`, +60 s after a positive detection). `PollingTrigger` runs a fixed-rate schedule.
- `image/`: `Images` (OpenCV loading/decoding), `Cropper` blacks out `CAM_CROP_RECTANGLES`.
- `detect/`: `PeopleDetector`, implemented by `YoloDetector` (YOLO11m ONNX via OpenCV DNN, loaded from the classpath,
  640x640 letterboxed, person score above `DETECTION_THRESHOLD`, no NMS). The model was exported with
  `uvx --python 3.12 --from ultralytics yolo export model=yolo11m.pt format=onnx imgsz=640 opset=12`. YOLOv3 was
  removed on 2026-12-10 after YOLO11 ran on both cameras without misses or false alarms.
- `notify/`: `TelegramNotifier` sends the *uncropped* snapshot (own OkHttp client: 10 s connect, 20 s read, 30 s per
  call, IPv4 preferred since the server has no IPv6 route; a network failure is retried once, then thrown);
  `RateLimitedNotifier` applies `TELEGRAM_NOTIFICATION_THRESHOLD_IN_S` and only counts sends that returned.
- `Pipeline.runOnce()`: one cycle; logs and returns false on any Exception, lets Errors propagate.

Memory is mostly native (OpenCV + YOLO11, ~0.6 GB per instance); the Java heap is small (`JAVA_OPTS=-Xmx256m` in compose,
`mem_limit: 1g`). `YoloDetector.load` streams the model to a temp file on purpose: reading it into a byte array grew the
heap by ~150 MB for good.

## Docker

Multi-stage `Dockerfile` (Gradle `installDist` in `eclipse-temurin:21-jdk`, run on `eclipse-temurin:21-jre`). It
downloads the model in its own cached layer and copies `whosthat-model.jar` in a separate layer, so code changes
don't re-ship the 80 MB model. No volumes besides `/tmp`. Build with `docker build -t whosthat:<tag> .`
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
  `restart: always`, `mem_limit: 1g`).
- `~/whosthat/watchdog.sh` (tracked): run by cron every minute (the crontab is `cron/crontab` in the private
  `karlonovak/home-server` repo), logs to `~/whosthat-watchdog.log`. It restarts a
  container whose last log line is older than 5 minutes.
- Images: current `whosthat:2026-12-yolo11`; rollback candidates `whosthat:2026-12-plain` (plain Java, still needs
  `./models:/models:ro` plus `DETECTOR=onnx` or the `YOLO_*` paths in the env files, kept in `~/whosthat/models/`) and
  the old Spring build `whosthat:2023-06-stream-timeout`.

### Monitoring

Grafana (https://grafana.karlo.dev, folder whosthat: dashboard and alerts "stuck", "stream empty", "keeps restarting")
and Alloy live in the `home-server` repo. whosthat has no metrics endpoint: Alloy turns these log lines into
`whosthat_*` metrics, so keep their wording or update `monitoring/config.alloy` there: `Processing took <n>ms`,
`Motion stream alive: <n> events`, `Notifying user via Telegram`, exception lines.

### Deploying a new version (confirm each server step with the owner)

On the server in `~/whosthat`: `git pull --ff-only origin master`, `docker build -t whosthat:<new-tag> .`, set the tag in
the `x-whosthat` anchor of `compose.yml`, commit and push that change from the local repo (the server's `compose.yml`
should match the tracked one), `docker compose up -d`. Verify with `docker compose ps`,
`docker logs --since 5m whosthat_kuca_ulaz` (`whosthat started (model=yolo11m, ...)`, then `Motion stream alive` every
minute), `docker stats --no-stream` and `tail ~/whosthat-watchdog.log`. Rollback: previous tag back, `docker compose up -d`.
