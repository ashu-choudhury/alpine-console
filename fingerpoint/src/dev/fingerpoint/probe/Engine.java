package dev.fingerpoint.probe;

import android.graphics.Bitmap;

/** Anything that can turn a crop into words. */
public interface Engine {
    String name();
    boolean ready();
    void start();
    /** Returns a short spoken description, or null if it could not produce one. */
    String describe(Bitmap crop);
    void stop();
}
