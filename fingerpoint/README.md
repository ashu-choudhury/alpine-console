# Fingerpoint 0.1 prototype

A screen reader that reads the screen instead of the accessibility tree.

Touch a point, hear what is there. Nothing is read from the accessibility node tree: no
roles, no labels, no traversal. The framework is used for two things only, both of which
have no substitute without root: the screen image, and the touch coordinates.

Built for a blind user on a CMF Phone 2 Pro (MediaTek Dimensity 7300 Pro, Android 16).

## How it works

1. An accessibility service with `canTakeScreenshot` grabs the screen with
   `AccessibilityService.takeScreenshot`. No MediaProjection, no consent dialog.
2. `FLAG_SEND_MOTION_EVENTS` plus `FLAG_REQUEST_TOUCH_EXPLORATION_MODE` delivers raw
   `MotionEvent`s to `onMotionEvent`. The finger position is the localisation. No model is
   ever asked where something is.
3. A crop around the finger is cut from the cached frame and sent to a small on-device
   vision model (SmolVLM 256M or 500M, GGUF, run through llama.cpp's Android binary which
   ships inside the APK).
4. The answer goes out through TextToSpeech.

## Heat discipline

The user's hard requirement: the phone must not get hot. The design spends inference only
when it has to.

- Inference runs on touch-up, or after the finger has rested 280 ms. Never while it moves.
- One screenshot per gesture. Crops come from that cached frame, so the platform's
  screenshot rate limit applies once, not per move.
- Descriptions are cached per frame hash and screen region. Re-touching the same spot on
  an unchanged frame costs nothing at all.
- Accessibility events (`TYPE_WINDOW_CONTENT_CHANGED` and friends) are used only as a dirty
  flag. Nothing is read from them. Games emit no such events, so a 32x32 grey frame hash
  backs them up: microseconds against seconds of inference.
- The model process exits after every request. Nothing stays resident, nothing runs on a
  timer, nothing is warm between touches. The cost of that choice is a model load per
  request, which is the single largest term in the latency budget.

## Controls

- Button 5 toggles reading on and off. Reading on means touch exploration is on, which
  takes single taps away from the app underneath; that is the price of getting touch
  coordinates without root. Reading off gives the game its taps back.
- The self test runs nine points across the screen and reports latency, cache hits, thermal
  status before and after, and battery percentage before and after.

## What is measured, and what is not

Measured on one core of an AMD EPYC 9655P, single-threaded, Q8_0 weights:

| Model | One request, whole process | Tokens 1 vs 40 |
| --- | --- | --- |
| SmolVLM 256M | 3.6 s | 3636 ms vs 3594 ms |
| SmolVLM 500M | 4.2 s | 4188 ms vs 4210 ms |

Text generation is free at this size; the cost is model load plus vision encode. That is
why a persistent server (one load, many requests) would be the obvious next step, at the
price of a process that stays resident and warm.

Not measured: anything on the actual phone. No device was available. Latency, thermal
behaviour and battery drain on the Dimensity 7300 Pro are unknown until the self test is
run on it.

## Accuracy, measured

The same crop (a game screen region containing the text "RACE REWARD: 100"):

- 256M: `ROCCE REEVARD: 10C` -- the digits are wrong. For a blind user reading coins or a
  score, that is a wrong answer, not a near miss.
- 500M: `RCE AWARD: 100` -- digits correct, words garbled.

Neither model described the scene. Both read text approximately and neither said "a car on
a road". Treat this as reading with errors, not as vision.

## Build

Requires Android build-tools 35, platform android-35, and a JDK.

```
./build.sh /path/to/android-sdk
```

Output: `build/fingerpoint.apk`, signed with the included throwaway debug key.

## Layout

- `ProbeService` - accessibility service, touch handling, cache, orchestration
- `FrameGrab` - screenshot, crop, dirty-check hash
- `MtmdEngine` - llama.cpp subprocess, prompt, output cleaning
- `PixelEngine` - no-model fallback: colour, brightness, edge density
- `RegionCache` - per-frame, per-region description cache
- `Speaker` - TTS
- `MainActivity` - setup, model download, self test
