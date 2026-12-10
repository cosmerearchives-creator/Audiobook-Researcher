package com.cosmerearchives.audiobookresearcher;

import android.app.Activity;
import android.app.ComponentCaller;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;

import java.text.DateFormat;
import java.util.Date;

public class CodexLauncherActivity extends Activity {
    static final String LAST_LAUNCH = "lastLauncherDelivery";
    private static final String LAUNCH_COUNT = "launcherDeliveryCount";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (isDirectNoteRequest(getIntent())) LockScreenDictation.show(this);
        if (state == null) {
            ComponentCaller caller = Build.VERSION.SDK_INT >= 35 ? getInitialCaller() : null;
            recordLaunch(getIntent(), caller, getReferrer());
        }
        openCodex(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (isDirectNoteRequest(intent)) LockScreenDictation.show(this);
        ComponentCaller caller = Build.VERSION.SDK_INT >= 35 ? getCurrentCaller() : null;
        recordLaunch(intent, caller, null);
        openCodex(intent);
    }

    private void recordLaunch(Intent intent, ComponentCaller caller, Uri referrer) {
        SharedPreferences prefs = getSharedPreferences("library", MODE_PRIVATE);
        int count = prefs.getInt(LAUNCH_COUNT, 0) + 1;
        String callerPackage = caller == null ? null : caller.getPackage();
        String referrerPackage = referrer != null && "android-app".equals(referrer.getScheme())
            ? referrer.getHost() : null;
        String action = intent.getAction();
        String report = "Launch #" + count + " • "
            + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM).format(new Date())
            + "\nCaller: " + (callerPackage == null ? "Unavailable" : callerPackage)
            + "\nReferrer (unverified): " + (referrerPackage == null ? "Unavailable" : referrerPackage)
            + "\nAction: " + (action == null ? "None" : action);
        prefs.edit().putInt(LAUNCH_COUNT, count).putString(LAST_LAUNCH, report).apply();
    }

    static boolean isDirectNoteRequest(Intent intent) {
        String action = intent.getAction();
        return MainActivity.ACTION_NOTE.equals(action)
            || Intent.ACTION_ASSIST.equals(action)
            || Intent.ACTION_VOICE_COMMAND.equals(action);
    }

    private void openCodex(Intent intent) {

        PlaybackService playback = PlaybackService.instance;
        // Default-assistant launches (side-button hold, headset voice button) and the
        // Make a note shortcut always mean "dictate now", even if the book is paused.
        boolean noteRequested = isDirectNoteRequest(intent)
            || AssistantOverlayDiagnostics.claimForLauncher(this);
        boolean captureOnOpen = getSharedPreferences("library", MODE_PRIVATE)
            .getBoolean(MainActivity.OPEN_TO_DICTATE, false);
        if (captureOnOpen && playback != null && playback.wasPlayingBeforeNote()) {
            noteRequested = true;
        }

        Intent destination = new Intent(this, MainActivity.class);
        if (noteRequested) {
            // Capture the position before launching another activity, so navigation
            // or delayed service binding cannot shift the bookmark.
            if (playback != null && playback.player != null && playback.uri != null) {
                destination.putExtra(MainActivity.EXTRA_NOTE_BOOK_URI, playback.uri);
                destination.putExtra(MainActivity.EXTRA_NOTE_POSITION, playback.position());
                destination.putExtra(MainActivity.EXTRA_NOTE_RESUME, playback.pauseForNote());
            }
            destination.setAction(MainActivity.ACTION_NOTE);
            if (isDirectNoteRequest(intent) && LockScreenDictation.isLocked(this)) {
                destination.putExtra(LockScreenDictation.EXTRA_OVER_LOCK, true);
            }
            destination.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        }
        startActivity(destination);
        finish();
    }
}
