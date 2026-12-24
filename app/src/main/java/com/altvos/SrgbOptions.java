package com.altvos;

import android.graphics.BitmapFactory;
import android.graphics.ColorSpace;

// Loaded only on API 26+, where ColorSpace and inPreferredColorSpace exist.
final class SrgbOptions {
    private SrgbOptions() { }

    static void apply(BitmapFactory.Options options) {
        options.inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB);
    }
}
