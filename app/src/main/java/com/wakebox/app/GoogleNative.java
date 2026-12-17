package com.wakebox.app;

import android.app.Activity;
import android.content.Context;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;

import androidx.credentials.Credential;
import androidx.credentials.CredentialManager;
import androidx.credentials.CredentialManagerCallback;
import androidx.credentials.CustomCredential;
import androidx.credentials.GetCredentialRequest;
import androidx.credentials.GetCredentialResponse;
import androidx.credentials.exceptions.GetCredentialCancellationException;
import androidx.credentials.exceptions.GetCredentialException;

import com.google.android.gms.common.ConnectionResult;
import com.google.android.gms.common.GoogleApiAvailability;
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption;
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential;

import java.util.concurrent.Executor;

/**
 * Native Google sign-in: the system shows a small sheet with the Google accounts on the phone, one tap and done.
 * It only produces Google's id_token; Fb.signInGoogle() turns it into the Firebase account exactly like the code
 * method does, so nothing else in the app changes. Everything here is best effort: if anything is missing
 * (web client id, Play services, no account on the phone) the caller falls back to the code method.
 */
final class GoogleNative {
    private GoogleNative() {
    }

    interface Cb {
        void ok(String idToken);

        void cancelled();

        void failed(String why);
    }

    /** True when the native sheet can be tried on this phone. */
    static boolean available(Context c) {
        if (Fb.GOOGLE_WEB_CLIENT_ID.length() == 0) return false;
        try {
            return GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(c) == ConnectionResult.SUCCESS;
        } catch (Throwable t) {
            return false;
        }
    }

    /** All callbacks arrive on the main thread. */
    static void signIn(final Activity a, final Cb cb) {
        final Handler main = new Handler(Looper.getMainLooper());
        try {
            CredentialManager cm = CredentialManager.create(a);
            GetSignInWithGoogleOption opt = new GetSignInWithGoogleOption.Builder(Fb.GOOGLE_WEB_CLIENT_ID).build();
            GetCredentialRequest req = new GetCredentialRequest.Builder().addCredentialOption(opt).build();
            Executor onMain = new Executor() {
                public void execute(Runnable r) {
                    main.post(r);
                }
            };
            cm.getCredentialAsync(a, req, new CancellationSignal(), onMain,
                    new CredentialManagerCallback<GetCredentialResponse, GetCredentialException>() {
                        public void onResult(GetCredentialResponse res) {
                            try {
                                Credential cr = res.getCredential();
                                if (cr instanceof CustomCredential
                                        && GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL.equals(cr.getType())) {
                                    String idt = GoogleIdTokenCredential.createFrom(((CustomCredential) cr).getData()).getIdToken();
                                    if (idt != null && idt.length() > 0) {
                                        cb.ok(idt);
                                        return;
                                    }
                                }
                                cb.failed("unexpected credential");
                            } catch (Throwable t) {
                                cb.failed(String.valueOf(t));
                            }
                        }

                        public void onError(GetCredentialException e) {
                            if (e instanceof GetCredentialCancellationException) cb.cancelled();
                            else cb.failed(e.getType() + ": " + e.getMessage());
                        }
                    });
        } catch (Throwable t) {
            cb.failed(String.valueOf(t));
        }
    }
}
