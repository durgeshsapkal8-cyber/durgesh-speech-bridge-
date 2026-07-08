# SpeechBridge — App Developer Intern Assignment

Real-time human-speech isolation from ambient audio, amplified and streamed
to a connected Bluetooth device.

## Approach

**Stack:** React Native (UI/control layer) + native Android (Kotlin) audio
engine. Low-latency raw audio buffer access and Bluetooth SCO routing are
not available through RN's JS bridge, so the actual signal chain runs
natively and is exposed to JS as a single native module (`SpeechBridge`)
with `startPipeline()` / `stopPipeline()` / `setGain()`.

**Pipeline (all native, `android/app/src/main/java/com/speechbridge/audio/`):**

1. **`AudioCaptureEngine.kt`** — captures mic audio via `AudioRecord` at
   16kHz mono 16-bit PCM (standard speech-processing rate), in 20ms frames
   (320 samples), on a dedicated max-priority thread to avoid glitches.

2. **`SpeechIsolationEngine.kt`** — Task 1.1, the isolation core:
   - **VAD (voice activity detection):** each frame is scored by short-term
     RMS energy and zero-crossing rate against an adaptive noise-floor
     estimate. A frame is classified as speech only if both indicators
     land in the expected ranges for voiced human speech.
   - **Spectral subtraction:** a running FFT-based noise magnitude profile
     is learned during non-speech frames and subtracted from every frame's
     spectrum, suppressing steady background noise (fans, traffic, hiss)
     even during speech.
   - **Gating with hangover:** non-speech frames are heavily attenuated
     (not hard-muted, to avoid audible clicking) rather than passed
     through; a short hangover window prevents clipping the trailing edge
     of words.
   - This is a lightweight, fully explainable, real-time-safe DSP pipeline
     with no model download and no network dependency — deliberately
     chosen over a heavier neural separation model, which would add
     latency, binary size, and a native inference dependency not
     justified for this scope.

3. **`BluetoothAudioOutput.kt`** — Task 1.2: routes output over Android's
   Bluetooth SCO link (`AudioManager.startBluetoothSco()`), the same
   low-latency voice-call path Android exposes to paired headsets/speakers.
   Processed frames are amplified (linear gain, tuned to 4.0x during
   real-device testing, clip-guarded) and streamed continuously via
   `AudioTrack` in `MODE_STREAM`, keeping end-to-end delay to roughly one
   frame (20ms) plus system audio latency.

4. **`SpeechBridgeModule.kt` / `SpeechBridgePackage.kt`** — wires the three
   pieces together and exposes them to the RN JS layer, and emits a
   `SpeechBridgeStatus` event (`isSpeech`, `level`) per frame so the UI can
   show a live meter.

**UI (`App.tsx`):** requests `RECORD_AUDIO` + Bluetooth runtime permissions,
Start/Stop control, live speaking-status indicator and level meter.

## Folder structure
```
/YourName_AppDeveloper
 |- App.tsx, index.js, app.json, package.json      # RN app + entrypoint
 |- android/                                        # native Android project
 |    |- app/src/main/java/com/speechbridge/         # RN bootstrap (MainActivity/MainApplication)
 |    |- app/src/main/java/com/speechbridge/audio/    # audio engine (capture/isolation/BT/bridge)
 |    |- app/src/main/AndroidManifest.xml
 |- assets/
 |- screenshots/                                    # demo videos
 |- SpeechBridge.apk                                # ready-to-install release build
 |- README.md
```
## Running it

**Option A — install the pre-built release APK directly (recommended for quick testing):**

```bash
adb install SpeechBridge.apk
```

This is a standalone release build — it does not require Metro, a
development server, or a USB/Wi-Fi connection to a computer once installed.

**Option B — build and run from source:**

```bash
npm install
```

Then open the `android/` folder in Android Studio, let Gradle sync
complete, select a connected physical device (Bluetooth testing requires
real hardware, not an emulator), and click Run. For a release build, use
Android Studio's **Build → Generate App Bundles or APKs → Generate APKs**
menu with the build variant set to `release`.

**Before testing:** pair a Bluetooth headset or speaker with the test
device first, then tap **Start Listening** and grant the microphone +
Bluetooth permission prompts.

## Libraries / APIs used

- [React Native](https://reactnative.dev/) — UI and app shell
- Android `AudioRecord` / `AudioTrack` (`android.media`) — raw PCM
  capture/playback
- Android `AudioManager` Bluetooth SCO APIs — Bluetooth audio routing
- No third-party DSP/ML libraries — VAD, spectral subtraction, and FFT are
  implemented directly in Kotlin (see `SpeechIsolationEngine.kt`) to avoid
  native-library/model-download dependencies and keep the pipeline fully
  offline and inspectable.

## Known limitations / what I'd improve with more time

- Spectral subtraction can introduce "musical noise" artifacts under very
  low SNR; a minimum-statistics noise estimator or a small RNNoise-style
  learned model would improve quality further.
- Bluetooth SCO caps audio quality at narrowband (8kHz effective on many
  headsets) — a custom A2DP sink would allow higher fidelity but at
  meaningfully higher implementation complexity and latency. This is also
  why transmitted speech can sound slightly muffled compared to normal
  Bluetooth music playback — an inherent trade-off of the low-latency SCO
  channel, not a bug.
- No automated tests included given the real-time/hardware-dependent
  nature of the pipeline; manual testing was done via the Start/Stop flow
  with paired Bluetooth earbuds on a physical Android device.

## Demo

See `screenshots/` for recorded demo videos showing the app running live
with a paired Bluetooth device, real-time speech detection, and audio
transmission.