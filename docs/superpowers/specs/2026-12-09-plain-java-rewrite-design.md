# whosthat 2.x: plain Java rewrite, tests, swappable detection model

Date: 2026-12-09. Branch: `2.0` (the only line in use; `3.0` and `master` are abandoned).

## Intent

whosthat watches two Hikvision cameras at home, runs person detection on snapshots, and sends the snapshot to a
Telegram group. Detection today (OpenCV DNN + darknet YOLOv3, threshold 0.85) is flawless, even on night IR shots.
The owner's main goal is **simpler plumbing**: code, build and deployment that are easy to understand and change.
Secondary goals: tests, and a modern detection model that can be switched on later (not in this plan) once the owner has tested it by hand.

## Goals

- Replace Spring Boot with a plain Java 21 app: one `main`, explicit wiring, blocking code.
- Unit tests for all logic that doesn't need a camera. No tests on real camera snapshots (owner's decision).
- Detection model chosen by config: `yolov3` (darknet, default, stays in use) or a modern YOLO exported to ONNX, both
  through OpenCV DNN. The ONNX option is built and working but not switched on in production.
- A build that works from scratch: current Gradle wrapper, multi-stage Dockerfile, no layering onto the 2023 image.
- The same env var names, so the server's existing `kuca_ulaz.env` and `ured_ulaz.env` keep working unchanged.

## Non-goals

- New features (new notification channels, recording, web UI, several cameras in one process).
- Changes to detection behaviour while YOLOv3 is selected. The rewrite must be a drop-in replacement.
- Anything from the `3.0` branch apart from lessons learned (see Detection model).
- Switching any camera to the ONNX model, and any tooling to evaluate it on camera snapshots.

## Anti-goals (failure even if it "works")

- Detection quality worse than today: missed people at night, or a noticeably higher false alarm rate.
- An app that can hang silently. Today the server watchdog (`~/whosthat/watchdog.sh`, cron, restarts a container
  whose log is silent for 5 minutes) relies on the app logging at least once a minute.
- Committing real camera snapshots to the repo: it's public on GitHub, and they show people's homes and faces.
- Real credentials in committed files. (Checked: the tracked `whosthat.env` contains the README's sample token,
  not the live one used on the server, so no rotation or history rewrite is needed.)

## Constraints

- Server: Ubuntu 24.04, Docker 29, Xeon E3-1245 v3 (8 threads, AVX2, no GPU), 15 GB RAM, `mem_limit: 3g` per container,
  two containers. Other stacks run there too; touch only whosthat.
- Cameras: Hikvision ISAPI. Snapshot = `GET CAM_ADDRESS` (JPEG, about 2688×1520). Motion = `GET MOTION_ADDRESS`
  (`/ISAPI/Event/notification/alertStream`), an endless multipart/XML stream with a heartbeat line every few
  seconds; motion lines contain `VMD`. Auth is DIGEST (sometimes BASIC), so the HTTP client must support Digest.
  The JDK `HttpClient` does not, so keep Apache HttpClient 5, using its **classic** (blocking) API.
- YOLOv3 weights (248 MB) and cfg already sit on the server (`~/whosthat/yolov3.weights`,
  `~/whosthat/darknet/cfg/yolov3.cfg`, same md5 as inside the current image).
- Ultralytics YOLO models are AGPL-3.0. That's fine for this private home deployment; the model file is not committed.

## Approaches considered

- **A. Plain Java, no Spring (chosen).** Spring only does `@Value` injection and wiring of about 5 beans here; WebFlux and
  the embedded server on port 9009 are unused. Without them it's about 300 lines of plain code that is easy to test.
  Risk: a rewrite of the wiring, handled by a staged rollout.
- B. Keep Spring, upgrade to Boot 3 / Java 21 and delete the dead code. Less change, but the framework and its
  ceremony stay, which is exactly what the owner wants gone.
- C. Only tests and a new model. Doesn't address the plumbing.

## Design

### Runtime behaviour to preserve exactly

| Behaviour | Today |
|---|---|
| Trigger | `TRIGGER_TYPE=motion` → motion stream; anything else → poll every `CAM_FREQUENCY_IN_S` (default 5) |
| Motion debounce | a `VMD` line triggers detection only if more than `CAM_FREQUENCY_IN_S` has passed since the last trigger; after a **positive** detection, motion is ignored for another 60 s |
| Stream idle timeout | no line for 60 s → close the stream, reconnect after 5 s; any end or error of the stream → reconnect after 5 s |
| Liveness | log `Motion stream alive: N events in the last minute` every minute (motion mode). **The watchdog depends on it**; scheduled mode logs on every detection, which is often enough |
| Snapshot | GET with a 20 s timeout |
| Crop | black out `CAM_CROP_RECTANGLES` (`x1xy1,x2xy2_...`) before detection |
| Notify | send the **uncropped** snapshot with caption `A person! 87.12% sure.`; at most one message per `TELEGRAM_NOTIFICATION_THRESHOLD_IN_S` (default 60) |
| Errors | an error in one detection cycle is logged and the loop continues; it never kills the app |

### Structure

Package `hr.kn.whosthat`, roughly:

- `Main`: reads `Config`, loads OpenCV, builds the objects and starts either `MotionTrigger` or `PollingTrigger`.
- `Config`: a record built from env vars (same names as today, same defaults). Missing mandatory vars fail fast with a
  clear message. Unknown vars (e.g. `SERVER_PORT`, still in the server env files) are ignored.
- `Camera`: `byte[] snapshot()` and `motionLines()` (a blocking `Stream<String>`, or a callback, with idle timeout),
  using Apache HttpClient 5 classic with Digest/Basic credentials.
- `MotionTrigger`: one thread reads lines and decides when to detect. The debounce/suppression logic is a small pure
  class taking a `Clock` (or `long now`), so it can be unit tested.
- `PollingTrigger`: a `ScheduledExecutorService` at a fixed rate.
- `Pipeline` (or `Detection`): snapshot → crop → detect → notify; catches and logs errors per cycle.
- `Cropper`: as today, but releases its OpenCV `Mat`s explicitly.
- `PeopleDetector` interface with `Yolo3Detector` and `OnnxYoloDetector`, selected by config.
- `Telegram`: keep the pengrad `java-telegram-bot-api` (simple photo upload), with the rate limit using a `Clock`.

Liveness logging lives inside the motion loop. Timeouts that previously had to be bolted onto a reactive stream
become plain socket and read timeouts on the HTTP client.

Delete: `DumpController`, `PeopleDetectorHog`, `PeopleDetectorMotion`, `event/CamEventStreamerOkHttp`,
`HttpClientConfig`, `application.properties`, the tracked `whosthat.env` (replace it with `whosthat.env.example`, without secrets,
documenting `TRIGGER_TYPE` and `MOTION_ADDRESS`), `devEnv/`, and the dependencies Spring, WebFlux, jetty-reactive,
picocli, native-lib-loader, okhttp-digest, lombok and devtools.
Logging: SLF4J + Logback with the same line format (timestamp, level, logger, message), so `docker logs` stays readable.
Use explicit `Mat.release()` instead of the current `System.gc()` after each detection.

### Detection model

- `DETECTOR=yolov3` (default): exactly today's algorithm: `Dnn.readNetFromDarknet(YOLO_CONFIG, YOLO_WEIGHTS)`,
  608×608 blob, scale 1/255, swapRB, person class 0, confidence 0.85. The reported confidence is the max over
  person boxes.
  Note: today's code adds boxes of *all* classes above 0.85 and checks whether any is a person, and its confidence
  value is the max of all classes. Fix this to persons only; it doesn't change whether a person is detected.
- `DETECTOR=onnx`: a modern YOLO (`YOLO_MODEL=/models/yolo11m.onnx`, threshold `DETECTION_THRESHOLD`) via
  `Dnn.readNetFromONNX`, **letterboxed** to the export size (keep the aspect ratio, pad with grey), output decoding for
  the v8/v11 head (`[1, 84, N]`), person class 0, NMS.
- Lessons from `3.0` (YOLOv8 via DJL "missed tons of detections"): it stretched 2688×1520 to a 1280×1280 square
  (distorted people), used threshold 0.70, which is too high for v8/v11 scoring, and, most damning, wrote debug
  files to `/Users/knovak/Downloads/...` on every detection, which throws on the server and is caught as "no person".
  None of these is a model problem.
- Upgrade `org.openpnp:opencv` to the newest available (4.9.0-0). If it can't load YOLO11 (newer attention layers),
  fall back to YOLOv8 ONNX, and only then consider ONNX Runtime Java for inference.
- Export: `uvx --from ultralytics yolo export model=yolo11m.pt format=onnx imgsz=640 opset=12` (or similar; 640 is the
  builder's starting point, the owner can re-export larger when testing). The model file is not committed. It goes in `models/` (git-ignored) locally and in `~/whosthat/models/` on the server.

### Scope end and model switch

This plan ends with the rewrite deployed on **both cameras running YOLOv3**, behaving exactly as today, with
`DETECTOR=onnx` implemented and working but **not switched on**. No evaluation tool and no snapshot collection:
when the owner later switches a camera to ONNX, they test it by hand (owner's decision). Until then, `DETECTOR=onnx`
only has to load a model, detect the person in `pedestrians.jpg`, and run end to end on one camera in a manual check.

### Tests (JUnit 5, `./gradlew test`)

- `Config`: defaults, missing mandatory vars, crop rectangle parsing (including empty).
- Motion debounce/suppression with a fake clock: first motion triggers; motion within `CAM_FREQUENCY_IN_S` doesn't; after
  a positive detection, nothing for 60 s.
- Telegram rate limit with a fake clock (with the send itself behind an interface).
- `Camera` against a local fake HTTP server (the JDK `com.sun.net.httpserver` is enough): Digest auth, snapshot
  timeout, motion stream with idle timeout, reconnect after the stream closes.
- `Pipeline`: an exception in snapshot/detect is logged and the next cycle still runs; the uncropped image is sent.
- `Cropper`: the given rectangles are black in the output.
- Detectors: a smoke test on `src/test/resources/pedestrians.jpg` (move it from `src/main/resources`; it's a stock
  image, not a camera shot) when the model file is present, skipped otherwise (models aren't in the repo).

### Build and deployment

- Gradle wrapper 8.x, Java 21 toolchain, the `application` plugin or a plain fat jar (Shadow plugin), builder's call.
- Multi-stage `Dockerfile`: build stage on a Gradle/JDK 21 image runs the build; runtime stage `eclipse-temurin:21-jre`
  (glibc, x86_64; check that the OpenCV natives load). No model files in the image: compose mounts
  `~/whosthat/models:/models:ro`.
  Defaults `YOLO_WEIGHTS=/models/yolov3.weights` and `YOLO_CONFIG=/models/yolov3.cfg`. The existing server env files set
  `/opt/darknet/...` paths explicitly, so those lines are updated on the server during rollout (a one-time server edit).
- Build on the server from a git checkout of `2.0`: `docker build -t whosthat:<date>-<desc> .`, no jar copying.
  The server's `~/whosthat` checkout is on `3.0` with `compose.yml`, `watchdog.sh` and the env files. Bring `compose.yml`,
  `watchdog.sh` and `whosthat.env.example` into `2.0` and switch the checkout to `2.0`, keeping the git-ignored env
  files, `yolov3.weights` and `darknet/` in place.
- Rollout: deploy the new image to **one** camera (`ured_ulaz`) first, keeping the other on
  `whosthat:2023-06-stream-timeout`. Compare for a few days (alerts arrive, no watchdog restarts, memory), then switch the
  second. Rollback = put the old tag back in `compose.yml`, `docker compose up -d`.
- Update `README.md` and `CLAUDE.md` for the new build, config and deployment.

## Left to the builder

Class names and exact package layout; fat jar vs `application` distribution; Logback config details; how the motion
stream is exposed (stream vs callback); the fake HTTP server approach; which ONNX model size to export (n/s/m); task order.
