package com.altvos;

// Replaces java.util.function.IntConsumer (API 24) so the updater works on API 23.
interface Progress {
    void accept(int percent);
}
