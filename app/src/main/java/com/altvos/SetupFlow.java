package com.altvos;

// Only the Android UI thread advances the flow. Rust reads the published screen.
abstract class SetupFlow {
    static final int INTRO = 1, WIFI = 2, BLUETOOTH = 3, TV = 4, PHOTO = 5, WRITE = 6,
            QUIET = 7, POWER = 8, UPDATE = 9, HOME = 10, FINISH = 11;
    static final int PRIMARY = 0, SKIP = 1, LATER = 2, REOPEN = 3;
    static final int CLOSED = -1, WAITING = -2, DECLINED = 100;
    volatile int state;
    private int page;

    abstract boolean complete(int step);
    abstract void save(int step, boolean later);
    abstract void request(int step);

    final void restore(int saved, boolean later) {
        page = saved == CLOSED || (saved >= INTRO && saved <= FINISH) ? saved : INTRO;
        if (later || page == CLOSED) state = CLOSED;
        else show(page);
    }

    private void show(int next) {
        while (next >= WIFI && next <= HOME && (next == UPDATE || complete(next))) next++;
        page = next;
        save(page, false);
        state = page;
    }

    final void advance(int command) {
        if (command == REOPEN) {
            show(page == CLOSED ? INTRO : page);
        } else if (command == LATER || page == FINISH) {
            if (page == FINISH) page = CLOSED;
            save(page, page != CLOSED);
            state = CLOSED;
        } else if (command == SKIP || page < WIFI || complete(page)) {
            show(page + 1);
        } else {
            state = WAITING;
            try {
                request(page);
            } catch (RuntimeException unavailable) {
                state = DECLINED + page;
            }
        }
    }

    final void result() {
        if (state != WAITING) return;
        if (complete(page)) show(page + 1);
        else state = DECLINED + page;
    }
}
