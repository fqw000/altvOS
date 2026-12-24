package com.altvos;

import android.media.ExifInterface;
import java.io.IOException;
import java.io.InputStream;

// Loaded only on API 24+, where ExifInterface(InputStream) is available.
final class ExifReader {
    private ExifReader() { }

    static int orientation(InputStream in) throws IOException {
        return new ExifInterface(in).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
    }
}
