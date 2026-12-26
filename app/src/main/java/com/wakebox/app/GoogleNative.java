package com.wakebox.app;

import android.app.Activity;
import android.content.Context;

/**
 * Native Google sign-in. The real code and its libraries are only in the Android 5+ build
 * (src/modern); older devices use the code method instead.
 */
final class GoogleNative {
    private GoogleNative() {
    }

    interface Cb {
        void ok(String idToken);

        void cancelled();

        void failed(String why);
    }

    interface Impl {
        boolean available(Context c);

        void signIn(Activity a, Cb cb);
    }

    private static Impl impl() {
        try {
            return (Impl) Class.forName("com.wakebox.app.GoogleNativeImpl").newInstance();
        } catch (Throwable t) {
            return null;
        }
    }

    static boolean available(Context c) {
        Impl i = impl();
        return i != null && i.available(c);
    }

    static void signIn(Activity a, Cb cb) {
        Impl i = impl();
        if (i == null) cb.failed("not in this build");
        else i.signIn(a, cb);
    }
}
