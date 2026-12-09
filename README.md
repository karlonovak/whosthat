# whosthat

whosthat watches CCTV cameras, detects people in JPEG snapshots and sends the snapshot to a Telegram group.
It is a plain Java 21 application (no framework) using OpenCV (YOLO via OpenCV DNN). One instance runs per camera,
configured only by environment variables.

![whosthat in action on my phone](whosthat.jpg "whosthat in action on my phone (blurred for privacy)")

Tested with Hikvision DS-7604NI-K1/4P (ISAPI picture and motion alert stream).

## How it works

trigger -> snapshot -> crop -> detect -> notify

* Trigger `motion`: subscribes to the camera's ISAPI alert stream (`MOTION_ADDRESS`); `VMD` events start a detection,
  debounced by `CAM_FREQUENCY_IN_S`, and ignored for 60 s after a positive detection. A `Motion stream alive` line is
  logged every minute.
* Any other `TRIGGER_TYPE` (e.g. `scheduled`) polls a snapshot every `CAM_FREQUENCY_IN_S`.
* Detection is YOLOv3 (darknet weights, default) or an ONNX YOLO11 model (off by default).
* Telegram gets the uncropped snapshot, rate limited by `TELEGRAM_NOTIFICATION_THRESHOLD_IN_S`.

## Build

Needs JDK 21.

```sh
./gradlew build          # compile and run the tests
./gradlew installDist    # -> build/install/whosthat/bin/whosthat
```

Some tests need the models in `models/` and are skipped without them.

## Models

Model files are not in the repository. Put them in `models/` (git-ignored); the container mounts it at `/models`.

* `yolov3.weights` and `yolov3.cfg` (darknet YOLOv3), used by `DETECTOR=yolov3`.
* Optional, for `DETECTOR=onnx`: `yolo11m.onnx`, exported with
  ```sh
  cd models && uvx --python 3.12 --from ultralytics yolo export model=yolo11m.pt format=onnx imgsz=640 opset=12
  ```

## Docker

```sh
docker build -t whosthat:dev .
docker run --rm -v "$PWD/models:/models:ro" --env-file whosthat.env whosthat:dev
```

`compose.yml` runs one service per camera, each with its own env file (`<name>.env`), and mounts `./models` at
`/models`. `watchdog.sh` is a cron helper that restarts a container whose log has been silent for 5 minutes.

## Environment variables

Copy `whosthat.env.example` and fill it in. Invalid values stop the app at startup with a message naming the variable.

| Variable | Default | Meaning |
| --- | --- | --- |
| `LOG_LEVEL` | `INFO` | Log level of the app |
| `TRIGGER_TYPE` | mandatory | `motion`, or anything else to poll snapshots |
| `MOTION_ADDRESS` | mandatory for `motion` | URL of the camera's ISAPI alert stream |
| `CAM_ADDRESS` | mandatory | URL of the camera's JPEG snapshot |
| `CAM_USER`, `CAM_PASS` | empty (no auth) | BASIC/DIGEST credentials |
| `CAM_FREQUENCY_IN_S` | `5` | Polling period, and the minimum gap between motion-triggered detections |
| `CAM_CROP_RECTANGLES` | none | Areas to black out before detection, e.g. `1980x0,2688x480_2400x0,2688x1520` |
| `DETECTOR` | `yolov3` | `yolov3` or `onnx` |
| `YOLO_WEIGHTS`, `YOLO_CONFIG` | `/models/yolov3.weights`, `/models/yolov3.cfg` | YOLOv3 files |
| `YOLO_MODEL` | `/models/yolo11m.onnx` | ONNX model (`DETECTOR=onnx`) |
| `YOLO_MODEL_SIZE` | `640` | ONNX model input size |
| `DETECTION_THRESHOLD` | `0.5` | Person confidence threshold (ONNX only; YOLOv3 uses 0.85) |
| `TELEGRAM_TOKEN` | mandatory | Bot token ([BotFather](https://core.telegram.org/bots#6-botfather)) |
| `TELEGRAM_CHAT_ID` | mandatory | Numeric chat id of the group |
| `TELEGRAM_NOTIFICATION_THRESHOLD_IN_S` | `60` | Minimum seconds between notifications |
