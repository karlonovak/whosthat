# whosthat plain Java rewrite Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the Spring Boot app on the 2.x line with a plain Java 21 app that behaves exactly like today (YOLOv3,
same env vars), is unit tested, builds from scratch in Docker, and has a switchable (but unused) ONNX YOLO detector.

**Architecture:** One `Main` reads `Config` from env vars and wires a few plain objects: `HikvisionCamera` (Apache
HttpClient 5 classic, Digest/Basic), `Cropper`, a `PeopleDetector` (`Yolo3Detector` or `OnnxYoloDetector`, both
OpenCV DNN), and a rate-limited `TelegramNotifier`, joined by `Pipeline`. `MotionTrigger` (blocking line reader +
`MotionGate` debounce) or `PollingTrigger` drives the pipeline. Time is injected as `LongSupplier` so logic is testable.

**Tech Stack:** Java 21 (toolchain), Gradle 9.9.3 wrapper with the `application` plugin, `org.openpnp:opencv:4.9.0-0`,
`org.apache.httpcomponents.client5:httpclient5:5.6.5`, `com.github.pengrad:java-telegram-bot-api:10.4.0`,
`org.slf4j:slf4j-api:2.0.20` + `ch.qos.logback:logback-classic:1.6.8`, JUnit Jupiter 6.1.3, AssertJ 3.27.7.

**Spec:** `docs/superpowers/specs/2026-12-09-plain-java-rewrite-design.md`

## Global Constraints

- Work on branch `2.x-plain-java` cut from `2.0`; merge into `2.0` only after both cameras run the new image.
- Env var names and defaults unchanged: `LOG_LEVEL` (INFO), `TRIGGER_TYPE` (mandatory), `MOTION_ADDRESS`, `CAM_ADDRESS`
  (mandatory), `CAM_USER`/`CAM_PASS` (empty = no auth), `CAM_FREQUENCY_IN_S` (5), `CAM_CROP_RECTANGLES` (none),
  `YOLO_WEIGHTS` (`/models/yolov3.weights`), `YOLO_CONFIG` (`/models/yolov3.cfg`), `TELEGRAM_TOKEN` (mandatory),
  `TELEGRAM_CHAT_ID` (mandatory, `long`), `TELEGRAM_NOTIFICATION_THRESHOLD_IN_S` (60). New: `DETECTOR` (`yolov3`),
  `YOLO_MODEL` (`/models/yolo11m.onnx`), `YOLO_MODEL_SIZE` (640), `DETECTION_THRESHOLD` (0.5, ONNX only). Unknown vars ignored.
- YOLOv3 detection is byte-for-byte today's algorithm: 608×608 blob, scale `0.00392`, mean 0, swapRB `true`, crop
  `false`, class score = max of columns 5.., person = class 0, threshold `0.85` (strictly greater).
- Motion: 60 s read idle timeout, 5 s reconnect delay, `VMD` lines trigger, debounce `CAM_FREQUENCY_IN_S`, +60 s
  suppression after a positive detection, liveness line `Motion stream alive: {} events in the last minute` every minute.
- Snapshot read timeout 20 s. Telegram sends the **uncropped** JPEG, caption `String.format(Locale.ROOT, "A person! %.2f%% sure.", conf * 100)`.
- Log pattern: `%d{yyyy-MM-dd HH:mm:ss.SSS} %5level [%thread] %logger{36} : %msg%n`; level of `hr.kn` from `LOG_LEVEL`.
- Gradle 9 needs JDK 17+ to run: use `export JAVA_HOME=$(/usr/libexec/java_home -v 21)` for every `./gradlew` command.
- No real camera snapshots, model files, or credentials committed. `models/` is git-ignored.
- Any command on the home server (`ssh -i ~/.ssh/home_server_id_ed25519 knovak@192.168.6.193`) is confirmed with the
  owner first; touch only whosthat there.

## Review Focus

1. Camera returns a non-JPEG body (HTML error page, empty body) → the cycle logs an error, sends nothing, the loop goes on. Test in Task 7.
2. Crop rectangle partly outside the image or with corners reversed → no exception, the in-bounds part is blacked out. Test in Task 3.
3. Telegram unreachable or bad token (send throws) → logged, `runOnce()` returns `false` (as today, so the next motion retries soon), loop goes on. Test in Task 7.
4. Motion endpoint refuses connections or answers 401 → reconnect every 5 s forever; the trigger thread never dies. Test in Task 8.
5. Malformed `CAM_CROP_RECTANGLES` (e.g. `1980x0`) or non-numeric numbers → startup fails with a message naming the variable. Test in Task 1.

---

### Task 1: Build setup, dead code removal, `Config`

**Files:**
- Create: `gradle/wrapper/*`, `gradlew`, `gradlew.bat` (regenerated), `src/main/java/hr/kn/whosthat/Config.java`,
  `src/main/java/hr/kn/whosthat/CropRect.java`, `src/main/resources/logback.xml`, `src/test/java/hr/kn/whosthat/ConfigTest.java`
- Modify: `build.gradle`, `.gitignore`
- Delete: everything under `src/main/java/hr/kn/whosthat/` (old code stays readable via `git show 2.0:<path>`),
  `src/main/resources/application.properties`, `whosthat.env`, `devEnv/`
- Move: `src/main/resources/pedestrians.jpg` → `src/test/resources/pedestrians.jpg`

**Interfaces:**
- Produces: `record CropRect(int x1, int y1, int x2, int y2)`;
  `record Config(String triggerType, String motionAddress, String camAddress, String camUser, String camPass, int camFrequencySeconds, List<CropRect> cropRectangles, String detector, String yoloWeights, String yoloConfig, String yoloModel, int yoloModelSize, float detectionThreshold, String telegramToken, long telegramChatId, int telegramThresholdSeconds)`
  with `static Config fromEnv(Map<String, String> env)` (throws `IllegalArgumentException` naming the variable) and `boolean motionMode()` (`"motion".equals(triggerType)`).

- [ ] **Step 1: Branch and build setup**

`git checkout -b 2.x-plain-java 2.0`. Commit the already-written `CLAUDE.md`, spec and this plan first
(`git add CLAUDE.md docs && git commit -m "docs: CLAUDE.md, rewrite design and plan"`).
Regenerate the wrapper: `gradle wrapper --gradle-version 9.9.3` (or run the old wrapper with JDK 11: `./gradlew wrapper --gradle-version 9.9.3`).
`build.gradle`: plugins `java`, `application`; toolchain 21; `mainClass = 'hr.kn.whosthat.Main'`; dependencies exactly
the Tech Stack line (no Spring, no buildscript/palantir block, no extra repositories beyond `mavenCentral()`);
`test { useJUnitPlatform() }`. Add `junit-platform-launcher` as `testRuntimeOnly`.
`.gitignore`: add `models/`, `*.env` with `!whosthat.env.example`.
`logback.xml`: console appender with the Global Constraints pattern, `<logger name="hr.kn" level="${LOG_LEVEL:-INFO}"/>`, root `INFO`.

- [ ] **Step 2: Write failing `ConfigTest`**

Use a helper `Map<String,String> minimal()` = `TRIGGER_TYPE=motion, MOTION_ADDRESS=http://cam/alert, CAM_ADDRESS=http://cam/pic, TELEGRAM_TOKEN=t, TELEGRAM_CHAT_ID=-1001234567890`.
- `defaults()`: from `minimal()` → `camUser=""`, `camPass=""`, `camFrequencySeconds=5`, `cropRectangles` empty, `detector="yolov3"`,
  `yoloWeights="/models/yolov3.weights"`, `yoloConfig="/models/yolov3.cfg"`, `yoloModel="/models/yolo11m.onnx"`, `yoloModelSize=640`,
  `detectionThreshold=0.5f`, `telegramChatId=-1001234567890L` (doesn't fit an int), `telegramThresholdSeconds=60`, `motionMode()` true.
- `missingMandatoryNamesVariable()`: for each of `TRIGGER_TYPE, CAM_ADDRESS, TELEGRAM_TOKEN, TELEGRAM_CHAT_ID`, removing it
  throws `IllegalArgumentException` whose message contains that name.
- `motionAddressRequiredOnlyInMotionMode()`: `TRIGGER_TYPE=scheduled` without `MOTION_ADDRESS` is fine; `motion` without it throws mentioning `MOTION_ADDRESS`.
- `parsesCropRectangles()`: `"1980x0,2688x480_2400x0,2688x1520"` → `[CropRect(1980,0,2688,480), CropRect(2400,0,2688,1520)]`.
- `emptyCropRectanglesMeansNone()`: `""` and `"  "` → empty list.
- `malformedCropRectanglesFailsFast()`: `"1980x0"`, `"axb,cxd"`, `"1x2,3"` each throw mentioning `CAM_CROP_RECTANGLES`.
- `valuesAreTrimmed()`: `CAM_FREQUENCY_IN_S=" 7 "` → 7; `TELEGRAM_TOKEN="t \r"` → `"t"`.

- [ ] **Step 3: Run, expect FAIL** — `./gradlew test --tests '*ConfigTest'` → compilation failure (`Config` missing).

- [ ] **Step 4: Implement `CropRect` and `Config.fromEnv`** in `hr.kn.whosthat`. Blank values count as missing.

- [ ] **Step 5: Run, expect PASS** — `./gradlew test --tests '*ConfigTest'`.

- [ ] **Step 6: Commit** — `git add -A && git commit -m "Plain Java build setup and Config; drop Spring and dead code"`

---

### Task 2: Telegram notifier with rate limit

**Files:**
- Create: `src/main/java/hr/kn/whosthat/notify/Notifier.java`, `TelegramNotifier.java`, `RateLimitedNotifier.java`
- Test: `src/test/java/hr/kn/whosthat/notify/RateLimitedNotifierTest.java`

**Interfaces:**
- Produces: `interface Notifier { void send(byte[] jpeg, String caption); }` (unchecked exceptions on failure);
  `TelegramNotifier(String token, long chatId) implements Notifier`;
  `RateLimitedNotifier(Notifier delegate, Duration minInterval, LongSupplier nowMillis) implements Notifier`.

- [ ] **Step 1: Write failing `RateLimitedNotifierTest`** (fake delegate recording calls, mutable clock starting at 1_000_000, interval 60 s)
- `firstSendGoesThrough()`: 1 delegate call.
- `secondSendWithinIntervalIsDropped()`: send at t, t+59_999 → 1 call; at t+60_001 → 2 calls (strictly greater, as today).
- `failedSendStillStartsInterval()`: delegate throws `RuntimeException` → exception propagates to the caller; another send at t+1000 is dropped (today's code sets the time after `execute`, which only throws on I/O; keep "attempt counts").

- [ ] **Step 2: Run, expect FAIL** — `./gradlew test --tests '*RateLimitedNotifierTest'`.

- [ ] **Step 3: Implement.** `RateLimitedNotifier.send` is `synchronized`; record the attempt time in a `finally`, and log `Notifying user via Telegram` before delegating.
`TelegramNotifier.send`: `bot.execute(new SendPhoto(chatId, jpeg).caption(caption))`; if `!response.isOk()` throw
`IllegalStateException("Telegram error " + response.errorCode() + ": " + response.description())`. Check the
pengrad 10.x constructor signature against the jar; adjust only the call, not the interface.

- [ ] **Step 4: Run, expect PASS.**

- [ ] **Step 5: Commit** — `git commit -m "Telegram notifier with rate limit"`

---

### Task 3: OpenCV loading and `Cropper`

**Files:**
- Create: `src/main/java/hr/kn/whosthat/image/Cropper.java`, `src/main/java/hr/kn/whosthat/image/Images.java`
- Test: `src/test/java/hr/kn/whosthat/image/CropperTest.java`

**Interfaces:**
- Consumes: `CropRect` (Task 1).
- Produces: `Images.loadOpenCv()` (idempotent, calls `nu.pattern.OpenCV.loadLocally()`; **not** `loadShared`, which fails on Java 12+);
  `Mat Images.decode(byte[] jpeg)` throwing `IllegalArgumentException("Not an image (" + n + " bytes)")` when the Mat is empty;
  `Cropper(List<CropRect> rects)` with `byte[] blackOut(byte[] jpeg)`, which returns the JPEG unchanged when `rects` is empty.

- [ ] **Step 1: Write failing `CropperTest`** (`@BeforeAll Images.loadOpenCv()`; build a 200×100 white JPEG in the test with `Imgcodecs.imencode`)
- `blacksOutRectangle()`: rect `(10,10,50,40)` → pixel (30,25) dark (all channels < 20), pixel (100,50) light (> 235); output size still 200×100.
- `reversedCornersWork()`: `(50,40,10,10)` gives the same result as above.
- `outOfBoundsRectangleIsClipped()`: `(150,50,400,400)` → no exception, pixel (190,90) dark.
- `noRectanglesReturnsInputUnchanged()`: same array contents.
- `garbageInputThrowsIllegalArgument()`: `"<html>401</html>".getBytes()` → `IllegalArgumentException`.

- [ ] **Step 2: Run, expect FAIL.**

- [ ] **Step 3: Implement** with `Imgproc.rectangle(mat, new Point(x1,y1), new Point(x2,y2), new Scalar(0,0,0), -1)` and
`Imgcodecs.imencode(".jpg", ...)`; `release()` every `Mat` in a `finally`. Verify that `opencv-4.9.0-0.jar` has natives for
`osx/ARMv8` (tests on the Mac) and `linux/x86_64` (server): `unzip -l` it and look for `nu/pattern/opencv/`.

- [ ] **Step 4: Run, expect PASS.**

- [ ] **Step 5: Commit** — `git commit -m "Cropper on OpenCV 4.9"`

---

### Task 4: `PeopleDetector` and `Yolo3Detector`

**Files:**
- Create: `src/main/java/hr/kn/whosthat/detect/PeopleDetector.java`, `Detection.java`, `Yolo3Detector.java`, `Detectors.java`
- Test: `src/test/java/hr/kn/whosthat/detect/Yolo3DetectorTest.java`, `DetectorsTest.java`

**Interfaces:**
- Consumes: `Images.decode` (Task 3), `Config` (Task 1).
- Produces: `record Detection(boolean personFound, float confidence)` with `static Detection none()`;
  `interface PeopleDetector { Detection detect(byte[] jpeg); }`; `Yolo3Detector(String cfgPath, String weightsPath)`;
  `static PeopleDetector Detectors.create(Config c)` (`yolov3` → `Yolo3Detector`, `onnx` → `OnnxYoloDetector` from Task 5; anything else → `IllegalArgumentException` mentioning `DETECTOR`).

- [ ] **Step 1: Fetch the model files locally** (owner confirms): `mkdir -p models && scp -i ~/.ssh/home_server_id_ed25519 knovak@192.168.6.193:whosthat/yolov3.weights knovak@192.168.6.193:whosthat/darknet/cfg/yolov3.cfg models/`. Check `md5 models/yolov3.weights` = `c84e5b99d0e52cd466ae710cadf6d84c`.

- [ ] **Step 2: Write failing tests**
- `Yolo3DetectorTest` (`assumeTrue(Files.exists(Path.of("models/yolov3.weights")))`, so it's skipped when no model is present):
  `detectsPersonInPedestrians()` → `personFound` true, `confidence` > 0.85 and ≤ 1;
  `noPersonInBlankImage()` → a 640×480 grey JPEG gives `Detection.none()` (`personFound` false);
  `garbageThrows()` → `IllegalArgumentException`.
- `DetectorsTest.unknownDetectorNamesVariable()` (needs no model): `DETECTOR=foo` → message contains `DETECTOR`.

- [ ] **Step 3: Run, expect FAIL.**

- [ ] **Step 4: Implement `Yolo3Detector`.** Port `git show 2.0:src/main/java/hr/kn/whosthat/camera/detection/PeopleDetectorYOLO.java`
with the Global Constraints values. Changes: consider only rows whose best class is 0 (person) with score > 0.85;
`confidence` = the max of those scores; no drawing, no NMS (they don't affect the decision); release Mats; log
`Person detected!` at INFO when found. Output layer names: `getUnconnectedOutLayers()` indices are 1-based, as today.

- [ ] **Step 5: Run, expect PASS** (`Yolo3DetectorTest` must actually run here, not be skipped: check the report).

- [ ] **Step 6: Commit** — `git commit -m "YOLOv3 detector (unchanged algorithm, person-only confidence)"`

---

### Task 5: `OnnxYoloDetector` (switchable, not deployed)

**Files:**
- Create: `src/main/java/hr/kn/whosthat/detect/OnnxYoloDetector.java`
- Modify: `src/main/java/hr/kn/whosthat/detect/Detectors.java`
- Test: `src/test/java/hr/kn/whosthat/detect/OnnxYoloDetectorTest.java`

**Interfaces:**
- Produces: `OnnxYoloDetector(String modelPath, int inputSize, float threshold) implements PeopleDetector`.

- [ ] **Step 1: Export the model** — `cd models && uvx --python 3.12 --from ultralytics yolo export model=yolo11m.pt format=onnx imgsz=640 opset=12`
→ `models/yolo11m.onnx`. If OpenCV 4.9 can't load it in Step 4, export `yolov8m` the same way and use that instead
(record the choice in `CLAUDE.md`); only if both fail, stop and report back. Don't switch to ONNX Runtime on your own.

- [ ] **Step 2: Write failing `OnnxYoloDetectorTest`** (skipped if `models/yolo11m.onnx` is missing; threshold 0.5, size 640)
- `detectsPersonInPedestrians()`: `personFound` true, confidence in (0.5, 1].
- `noPersonInBlankImage()`: `personFound` false.
- `letterboxKeepsAspectRatio()`: test the package-private `static Mat letterbox(Mat src, int size)` on a 2688×1520 Mat →
  640×640 result whose content area is 640×362 (vertically centred), padding value 114.

- [ ] **Step 3: Run, expect FAIL.**

- [ ] **Step 4: Implement.** `Dnn.readNetFromONNX`; letterbox (scale = `size / max(w,h)`, resize, pad with `Scalar(114,114,114)`);
`blobFromImage(letterboxed, 1/255.0, Size(size,size), Scalar(0), true, false)`; output `[1, 4+80, N]` → reshape to
`84×N`, transpose to `N×84`; person score = column 4; `personFound` = any score > threshold, `confidence` = max. No NMS.
Wire `onnx` into `Detectors.create`.

- [ ] **Step 5: Run, expect PASS** — `./gradlew test` (whole suite).

- [ ] **Step 6: Commit** — `git commit -m "Switchable ONNX YOLO detector (off by default)"`

---

### Task 6: `HikvisionCamera`

**Files:**
- Create: `src/main/java/hr/kn/whosthat/camera/Camera.java`, `HikvisionCamera.java`
- Test: `src/test/java/hr/kn/whosthat/camera/HikvisionCameraTest.java`, `src/test/java/hr/kn/whosthat/camera/FakeCamera.java` (a `com.sun.net.httpserver.HttpServer` on port 0)

**Interfaces:**
- Produces: `interface Camera { byte[] snapshot() throws IOException; void streamMotion(Consumer<String> onLine) throws IOException; }`.
  `streamMotion` blocks, calls `onLine` per line, returns when the server closes the stream, and throws
  `SocketTimeoutException` (an `IOException`) after the idle timeout without data.
  `HikvisionCamera(String snapshotUrl, String motionUrl, String user, String pass, Duration snapshotTimeout, Duration motionIdleTimeout)`;
  production values are 20 s and 60 s.

- [ ] **Step 1: Write failing tests** (`FakeCamera` supports: fixed bytes for `/pic`; Digest challenge
`WWW-Authenticate: Digest realm="cam", nonce="abc", qop="auth"` that validates the client's MD5 response for `u`/`p`;
Basic check; a `/alert` endpoint writing given lines with given delays and then either closing or hanging)
- `snapshotWithDigestAuth()`: returns the exact bytes; the server saw a valid Digest response.
- `snapshotWithBasicAuth()`: same with a Basic-only server.
- `snapshotWithoutCredentialsWhenUserEmpty()`.
- `snapshotTimesOut()`: the server sleeps 2 s, timeout 300 ms → `IOException` within 1.5 s.
- `snapshotNon2xxThrows()`: 500 → `IOException` whose message contains `500`.
- `streamDeliversLinesThenReturnsOnClose()`: lines `a`, `<eventType>VMD</eventType>`, `b` → those 3 lines, in order, then a normal return.
- `streamIdleTimeout()`: one line, then hang; idle 300 ms → `SocketTimeoutException` within 1.5 s.

- [ ] **Step 2: Run, expect FAIL.**

- [ ] **Step 3: Implement** with one `CloseableHttpClient` (`BasicCredentialsProvider` scoped to the host and port of
`snapshotUrl`; Apache picks Digest or Basic from the challenge; connect timeout 10 s) and per-request
`RequestConfig.responseTimeout` (snapshot vs idle). Read the stream with a `BufferedReader` (UTF-8) over the entity content.

- [ ] **Step 4: Run, expect PASS.**

- [ ] **Step 5: Commit** — `git commit -m "Hikvision camera client (blocking, Digest/Basic, timeouts)"`

---

### Task 7: `Pipeline`

**Files:**
- Create: `src/main/java/hr/kn/whosthat/Pipeline.java`
- Test: `src/test/java/hr/kn/whosthat/PipelineTest.java`

**Interfaces:**
- Consumes: `Camera`, `Cropper`, `PeopleDetector`, `Notifier`.
- Produces: `Pipeline(Camera, Cropper, PeopleDetector, Notifier)` with `boolean runOnce()`: true only if a person was found **and** the notification call didn't throw; never throws.

- [ ] **Step 1: Write failing `PipelineTest`** (fakes for all four; `Cropper` with no rects; a fake detector records the bytes it got)
- `personFoundSendsUncroppedSnapshotWithCaption()`: the detector returns `(true, 0.87123f)` → the notifier got the original bytes and `"A person! 87.12% sure."`; returns true.
- `cropsBeforeDetecting()`: with a real `Cropper` with 1 rect and a real JPEG, the detector receives bytes ≠ the original, and the notifier receives the original.
- `noPersonSendsNothing()`: returns false.
- `garbageSnapshotIsLoggedNotThrown()`: the camera returns `"<html>".getBytes()` with a real `Cropper` with rects → false, no notification.
- `cameraIOExceptionReturnsFalse()`.
- `notifierFailureReturnsFalse()`.

- [ ] **Step 2: Run, expect FAIL.**

- [ ] **Step 3: Implement.** Log, as today: `Image size in bytes is {}`, `Processing took {}ms`. Catch `Exception` and log it
with its stack trace via SLF4J (`logger.error("Detection failed", e)`), not `printStackTrace`. No `System.gc()`.

- [ ] **Step 4: Run, expect PASS.**

- [ ] **Step 5: Commit** — `git commit -m "Detection pipeline"`

---

### Task 8: Triggers

**Files:**
- Create: `src/main/java/hr/kn/whosthat/trigger/MotionGate.java`, `MotionTrigger.java`, `PollingTrigger.java`
- Test: `src/test/java/hr/kn/whosthat/trigger/MotionGateTest.java`, `MotionTriggerTest.java`

**Interfaces:**
- Consumes: `Camera`, a `BooleanSupplier detection` (`pipeline::runOnce`).
- Produces: `MotionGate(Duration minInterval, Duration suppressAfterHit)` with `boolean shouldDetect(long now)` and
  `void record(long triggeredAt, boolean personFound)`, keeping today's semantics: detect if `now - mark > minInterval`;
  after the run, `mark = triggeredAt + suppressAfterHit` if found, else `mark = triggeredAt`; initial `mark = 0`.
  `MotionTrigger(Camera, MotionGate, BooleanSupplier detection, LongSupplier nowMillis, Duration reconnectDelay)` with
  `void run()` (blocking loop, never returns while not interrupted) and `long takeEventCount()` (returns and resets the line count).
  `PollingTrigger(BooleanSupplier detection, Duration period)` with `void start()` (`scheduleAtFixedRate`, initial delay 0).

- [ ] **Step 1: Write failing `MotionGateTest`** (interval 5 s, suppress 60 s)
- `firstMotionDetects()`; `motionWithin5sAfterMissIsSkipped()` (record(t,false); t+5000 false, t+5001 true);
  `hitSuppressesFor65s()` (record(t,true); t+65_000 false, t+65_001 true).

- [ ] **Step 2: Write failing `MotionTriggerTest`** (fake `Camera` whose `streamMotion` plays a scripted sequence per call; run `run()` in a thread, interrupt it at the end; reconnect delay 10 ms)
- `vmdLineRunsDetectionOtherLinesDont()`: lines `heartbeat`, `<eventType>VMD</eventType>` → detection called once; `takeEventCount()` == 2, then 0.
- `reconnectsAfterStreamEnds()`: the 1st call returns normally, the 2nd throws `SocketTimeoutException`, the 3rd blocks → `streamMotion` called 3 times.
- `keepsReconnectingWhenCameraRefuses()`: every call throws `IOException("401")` → ≥ 5 calls within 500 ms, thread still alive.
- `detectionExceptionDoesNotKillLoop()`: detection throws `RuntimeException` → the next VMD line on the next connection still runs detection.

- [ ] **Step 3: Run, expect FAIL.**

- [ ] **Step 4: Implement.** `MotionTrigger.run` logs `Starting observer in motion mode...`; on stream end or error, it logs
`Motion stream terminated, reconnecting in 5s...` (with the actual delay) plus the error message at WARN, then sleeps.
An `InterruptedException` ends the loop. `PollingTrigger` logs `Starting observer in scheduled mode...` and wraps the
task in `try/catch (RuntimeException)`, so `scheduleAtFixedRate` never stops silently.

- [ ] **Step 5: Run, expect PASS.**

- [ ] **Step 6: Commit** — `git commit -m "Motion and polling triggers"`

---

### Task 9: `Main`, Docker image, repo deployment files, docs

**Files:**
- Create: `src/main/java/hr/kn/whosthat/Main.java`, `compose.yml`, `watchdog.sh`, `whosthat.env.example`, `.dockerignore`
- Modify: `Dockerfile`, `README.md`, `CLAUDE.md`

**Interfaces:**
- Consumes: everything above.

- [ ] **Step 1: Implement `Main.main`**: `Config.fromEnv(System.getenv())` (on `IllegalArgumentException`, log the message and `System.exit(2)`),
`Images.loadOpenCv()`, build the objects (`RateLimitedNotifier(TelegramNotifier, threshold, System::currentTimeMillis)`,
`MotionGate(camFrequency, 60 s)`, camera timeouts 20 s/60 s, reconnect 5 s). In motion mode, start a single-thread
scheduler logging `Motion stream alive: {} events in the last minute` with `takeEventCount()` every 1 min (initial delay 1 min),
then call `motionTrigger.run()` on the main thread. Otherwise call `pollingTrigger.start()` and keep the JVM alive (non-daemon executor).
Log `whosthat started (detector={}, trigger={})`.

- [ ] **Step 2: Check fail-fast locally** — `./gradlew installDist && env -i PATH="$PATH" JAVA_HOME="$JAVA_HOME" build/install/whosthat/bin/whosthat; echo $?`
→ one log line naming `TRIGGER_TYPE`, exit code 2.

- [ ] **Step 3: Dockerfile** (multi-stage):
build stage `eclipse-temurin:21-jdk`, `WORKDIR /src`, copy `gradlew gradle/ build.gradle settings.gradle`, run `./gradlew --no-daemon dependencies`
(caches the layer), copy `src/`, then `./gradlew --no-daemon installDist -x test`;
runtime `eclipse-temurin:21-jre`, `COPY --from=build /src/build/install/whosthat /app`, `ENTRYPOINT ["/app/bin/whosthat"]`
(the start script honours `JAVA_OPTS`). No JMX flags, no darknet, no model files.
`.dockerignore`: `build/ .gradle/ .git/ models/ darknet/ *.weights *.env old/ *.log`.
Check: `docker build --platform linux/amd64 -t whosthat:dev .` succeeds, then
`docker run --rm --platform linux/amd64 -v "$PWD/models:/models:ro" -e TRIGGER_TYPE=scheduled -e CAM_ADDRESS=http://127.0.0.1:9/pic -e TELEGRAM_TOKEN=x -e TELEGRAM_CHAT_ID=1 -e CAM_FREQUENCY_IN_S=2 whosthat:dev`
→ logs `whosthat started (detector=yolov3, ...)`, then a `Detection failed` (connection refused) every ~2 s, and keeps running. That proves OpenCV
natives and YOLOv3 load on linux/amd64. Stop it with Ctrl-C.

- [ ] **Step 4: Deployment files into the repo.** Take `compose.yml`, `watchdog.sh` and `whosthat.env.example` from `git show 3.0:<file>`.
In `compose.yml`, change the anchor image to `whosthat:2026-12-plain`, add the volume `./models:/models:ro`, and drop `SERVER_PORT` from the example.
`whosthat.env.example`: add `DETECTOR=yolov3` with a comment on `onnx`/`YOLO_MODEL`/`YOLO_MODEL_SIZE`/`DETECTION_THRESHOLD`,
and set `YOLO_WEIGHTS=/models/yolov3.weights` and `YOLO_CONFIG=/models/yolov3.cfg`.

- [ ] **Step 5: Docs.** Rewrite `README.md` (build with `./gradlew build`, Docker, env vars including `TRIGGER_TYPE`/`MOTION_ADDRESS`/`DETECTOR`, models dir).
Update `CLAUDE.md`: build/test commands (JDK 21, `./gradlew test`, single test `./gradlew test --tests '*MotionGateTest'`), the new
architecture, the new deployment procedure (Task 10), and remove the jar-layering procedure and the Spring/JDK 11 notes.

- [ ] **Step 6: Full check** — `./gradlew clean build` → BUILD SUCCESSFUL, model tests ran (not skipped).

- [ ] **Step 7: Commit** — `git add -A && git commit -m "Main, Docker image and deployment files; docs"`, then `git push -u origin 2.x-plain-java`.

---

### Task 10: Staged rollout on the home server (each step confirmed with the owner)

- [ ] **Step 1: Prepare the server checkout.** In `~/whosthat`: `git stash push -m "3.0 Dockerfile WIP"` (the staged Dockerfile change),
`git fetch && git checkout 2.x-plain-java`. Check that `kuca_ulaz.env`, `ured_ulaz.env`, `yolov3.weights`, `darknet/` and `old/` are untouched (`ls`).
`mkdir -p models && ln yolov3.weights models/yolov3.weights && cp darknet/cfg/yolov3.cfg models/`.

- [ ] **Step 2: Env files.** Back up (`cp kuca_ulaz.env old/kuca_ulaz.env.bak` and the same for `ured_ulaz`), then in both set
`YOLO_WEIGHTS=/models/yolov3.weights` and `YOLO_CONFIG=/models/yolov3.cfg` with `sed -i`. Both images see `/models`
through the compose anchor, so rollback to the old image keeps working.

- [ ] **Step 3: Build** — `docker build -t whosthat:2026-12-plain .` (on the server, x86_64).

- [ ] **Step 4: One camera first.** Edit `compose.yml` locally on the server: the anchor keeps `whosthat:2023-06-stream-timeout`,
and the `ured_ulaz` service gets `image: whosthat:2026-12-plain`. Run `docker compose up -d`.
Verify: `docker logs --since 5m whosthat_ured_ulaz` shows `whosthat started (detector=yolov3, trigger=motion)` and
`Motion stream alive` once a minute; `docker stats --no-stream` memory under 3 GB; `tail ~/whosthat-watchdog.log` shows
no restarts of `whosthat_ured_ulaz`; walking past the camera produces a Telegram photo.

- [ ] **Step 5: After a few days the owner is happy with** → point the anchor at `whosthat:2026-12-plain`, remove the per-service override,
`docker compose up -d`, verify as in Step 4 for both. Rollback at any point: put the previous tag back, `docker compose up -d`.

- [ ] **Step 6: Merge** — locally: `git checkout 2.0 && git merge --ff-only 2.x-plain-java && git push origin 2.0`; on the server: `git checkout 2.0`.
