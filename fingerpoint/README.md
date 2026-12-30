# Fingerpoint

A screen reader that reads the screen instead of the accessibility tree.

Touch a point, hear what is there. Nothing is read from the accessibility node tree: no roles,
no labels, no traversal. The framework is used for two things only, both of which have no
substitute without root: the screen image, and the touch coordinates.

Built for a blind user on a CMF Phone 2 Pro (MediaTek Dimensity 7300 Pro, Android 16).

## How it works

1. An accessibility service with `canTakeScreenshot` grabs the screen with
   `AccessibilityService.takeScreenshot`. No MediaProjection, no consent dialog.
2. `FLAG_SEND_MOTION_EVENTS` with `FLAG_REQUEST_TOUCH_EXPLORATION_MODE` delivers raw
   `MotionEvent`s. The finger position is the localisation; no model is ever asked where
   something is.
3. A crop around the finger is cut from the cached frame and described by Mirage, a 51M
   parameter vision model post-trained for assistive description, running on-device through
   the Cactus runtime.
4. The answer goes out through TextToSpeech.

## Heat discipline

The user's hard requirement: the phone must not get hot. Inference is spent only when it has
to be.

- On touch-up, or after the finger rests 280 ms. Never while it moves.
- One screenshot per gesture; crops come from that cached frame, so the platform's screenshot
  rate limit applies once, not per move.
- Descriptions cached per frame hash and screen region. Re-touching an unchanged region costs
  no model work at all.
- Change detection is a 32x32 grey frame hash and nothing else. Accessibility events were
  tried and removed: a content-changed event says a window changed, not that a pixel inside a
  game did.
- The model is loaded once and stays resident. That costs memory, not CPU: nothing runs on a
  timer, and an idle loaded model does no work.

## Controls

- "Pause reading" gives the app underneath its single taps back. Reading on means touch
  exploration is on, which takes taps away from the app; that is the price of getting touch
  coordinates without root.
- The self test runs nine points across the screen and reports latency, cache hits, thermal
  status and battery before and after.

## Status: 0.2, unverified

Nothing here has run on a phone. Specifically untested: that the Cactus runtime initialises
and downloads Mirage on this device, the image path Cactus expects, and any latency or thermal
number at all. The previous 0.1 build measured its own model on a desktop core; this build has
not been measured anywhere.

What is verified: it compiles against the real `cactus-android` AAR, so every API call it
makes exists with those signatures, and the APK is signed and well-formed.

A no-model fallback engine (colour, brightness, edge density) is built in, so the
touch-crop-speak loop still demonstrates itself if the model path fails.

## Build

```
./build.sh /path/to/android-sdk [/path/to/kotlinc]
```

Needs android build-tools 35, platform android-35, a JDK, kotlinc 2.x, and network access to
Maven Central. No Gradle. Produces a signed `build/fingerpoint.apk`.

Read `LICENSE-NOTES.md` before distributing anything you build.
