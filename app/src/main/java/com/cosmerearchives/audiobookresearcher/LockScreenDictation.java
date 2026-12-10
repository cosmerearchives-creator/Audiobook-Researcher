package com.cosmerearchives.audiobookresearcher;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.os.Build;
import android.view.WindowManager;

/**
 * Lets the assistant/side-button dictation flow appear over the lock screen.
 * Only the dictation dialog is shown while locked; as soon as it finishes the
 * flag is cleared and the keyguard covers Codex again.
 */
final class LockScreenDictation {
    static final String EXTRA_OVER_LOCK = "codexDictateOverLockScreen";

    private LockScreenDictation() {}

    static boolean isLocked(Context context) {
        KeyguardManager keyguard = context.getSystemService(KeyguardManager.class);
        return keyguard != null && keyguard.isKeyguardLocked();
    }

    @SuppressWarnings("deprecation")
    static void show(Activity activity) {
        if (Build.VERSION.SDK_INT >= 27) {
            activity.setShowWhenLocked(true);
            activity.setTurnScreenOn(true);
        } else {
            activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
    }

    @SuppressWarnings("deprecation")
    static void hide(Activity activity) {
        if (Build.VERSION.SDK_INT >= 27) {
            activity.setShowWhenLocked(false);
            activity.setTurnScreenOn(false);
        } else {
            activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
    }
}
