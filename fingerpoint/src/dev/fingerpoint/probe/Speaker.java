package dev.fingerpoint.probe;

import android.content.Context;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;

import java.util.Locale;

/** Speech output. One utterance at a time: a new description interrupts the old one. */
public final class Speaker {
    private static final String TAG = "Fingerpoint";
    private TextToSpeech tts;
    private volatile boolean ready;

    public Speaker(Context ctx) {
        final Context app = ctx.getApplicationContext();
        tts = new TextToSpeech(app, status -> {
            if (status == TextToSpeech.SUCCESS) {
                int r = tts.setLanguage(Locale.UK);
                if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts.setLanguage(Locale.US);
                }
                tts.setSpeechRate(Prefs.rate(app));
                ready = true;
            } else {
                Log.w(TAG, "tts init failed: " + status);
            }
        });
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) {}
            @Override public void onDone(String id) {}
            @Override public void onError(String id) {}
        });
    }

    public boolean isReady() { return ready; }

    public void say(String text) {
        if (text == null || text.trim().isEmpty()) return;
        if (!ready) { Log.i(TAG, "say(before ready): " + text); return; }
        Bundle p = new Bundle();
        tts.speak(text.trim(), TextToSpeech.QUEUE_FLUSH, p, "fp");
    }

    public void queue(String text) {
        if (text == null || text.trim().isEmpty() || !ready) return;
        tts.speak(text.trim(), TextToSpeech.QUEUE_ADD, new Bundle(), "fp-q");
    }

    public void stop() {
        if (tts != null) tts.stop();
    }

    public void shutdown() {
        if (tts != null) { tts.stop(); tts.shutdown(); tts = null; ready = false; }
    }
}
