package com.cosmerearchives.audiobookresearcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Layout;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.BackgroundColorSpan;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Shows the companion ebook scrolling along with audiobook playback. */
public class ReadAlongActivity extends Activity {
    private static final int PICK_EPUB = 301;
    private static final int PURPLE = 0xFF7F64B7, INK = 0xFF2A2433, PAPER = 0xFFFBF8F3, MUTED = 0xFF6F6676;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() { public void run() { refresh(); handler.postDelayed(this, 500); } };

    private String audioUri;
    private ReadAlongText text;
    private ReadAlongStore.Timeline timeline;
    private TextView status, chapterTitle, page, follow, action;
    private ScrollView scroller;
    private int shownChapter = -1;
    private int highlightStart = -1, highlightEnd = -1;
    private Spannable shownText;
    private final BackgroundColorSpan highlight = new BackgroundColorSpan(0x55B9A3E8);
    private long followPausedUntil;
    private boolean loading;

    private int dp(int n) { return (int) (getResources().getDisplayMetrics().density * n + .5f); }

    private TextView label(String value, int size, boolean bold, int color) {
        TextView t = new TextView(this);
        t.setText(value); t.setTextSize(size); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }

    private TextView pill(String value) {
        TextView t = label(value, 15, true, Color.WHITE);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(PURPLE); bg.setCornerRadius(dp(20));
        t.setBackground(bg);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(18), dp(10), dp(18), dp(10));
        return t;
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(0xFF392E51);
        PlaybackService p = PlaybackService.instance;
        if (p == null || p.player == null) {
            Toast.makeText(this, "Open an audiobook first", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        audioUri = p.uri;

        FrameLayout screen = new FrameLayout(this);
        screen.setBackgroundColor(PAPER);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        screen.addView(column, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout top = new LinearLayout(this);
        top.setBackgroundColor(0xFF392E51);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(8), dp(6), dp(8), dp(6));
        TextView back = label("←", 26, true, Color.WHITE);
        back.setGravity(Gravity.CENTER);
        back.setContentDescription("Back to player");
        back.setOnClickListener(v -> finish());
        top.addView(back, new LinearLayout.LayoutParams(dp(52), dp(52)));
        LinearLayout heading = new LinearLayout(this);
        heading.setOrientation(LinearLayout.VERTICAL);
        chapterTitle = label("Read along", 17, true, Color.WHITE);
        chapterTitle.setSingleLine(true);
        status = label("", 12, false, 0xFFDCD2F6);
        heading.addView(chapterTitle);
        heading.addView(status);
        top.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        TextView menu = label("⋮", 26, true, Color.WHITE);
        menu.setGravity(Gravity.CENTER);
        menu.setContentDescription("Ebook options");
        menu.setOnClickListener(v -> showMenu());
        top.addView(menu, new LinearLayout.LayoutParams(dp(48), dp(52)));
        column.addView(top);

        action = pill("");
        action.setVisibility(View.GONE);
        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(-1, -2);
        actionParams.setMargins(dp(20), dp(12), dp(20), 0);
        column.addView(action, actionParams);

        scroller = new ScrollView(this);
        page = label("", 19, false, INK);
        page.setLineSpacing(dp(4), 1f);
        page.setPadding(dp(22), dp(18), dp(22), dp(400));
        page.setTextIsSelectable(false);
        page.setOnLongClickListener(v -> { playFromTouch(); return true; });
        page.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) { lastTouchX = e.getX(); lastTouchY = e.getY(); }
            return false;
        });
        scroller.addView(page);
        scroller.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_MOVE) pauseFollowing();
            return false;
        });
        column.addView(scroller, new LinearLayout.LayoutParams(-1, 0, 1));

        follow = pill("Follow playback");
        follow.setVisibility(View.GONE);
        follow.setOnClickListener(v -> { followPausedUntil = 0; follow.setVisibility(View.GONE); scrollToHighlight(true); });
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        fp.bottomMargin = dp(28);
        screen.addView(follow, fp);

        setContentView(screen);
        load();
    }

    private float lastTouchX, lastTouchY;

    private void pauseFollowing() {
        followPausedUntil = System.currentTimeMillis() + 15_000;
        follow.setVisibility(View.VISIBLE);
    }

    private void load() {
        loading = true;
        page.setText("");
        status.setText("Loading ebook…");
        String uri = audioUri;
        new Thread(() -> {
            ReadAlongStore.Timeline tl = ReadAlongStore.timeline(this, uri);
            ReadAlongText t = ReadAlongStore.text(this, uri);
            runOnUiThread(() -> {
                loading = false;
                timeline = tl;
                text = t;
                shownChapter = -1;
                if (t == null) showImportPrompt();
                else refresh();
            });
        }).start();
    }

    private void showImportPrompt() {
        chapterTitle.setText("Read along");
        status.setText("No ebook linked to this audiobook yet");
        page.setText("Import the EPUB edition of this book and Codex will scroll the text along with the audio. "
            + "Your notes will also show the chapter and how far into the book you were.\n\n"
            + "Codex listens to short samples of the audiobook with offline speech recognition and matches them "
            + "to the text. It skips over parts that don't match, like the sound effects, music and dropped "
            + "\"he said\" lines in GraphicAudio productions, and estimates the position in between.\n\n"
            + "The EPUB must be DRM-free.");
        action.setText("Import EPUB");
        action.setVisibility(View.VISIBLE);
        action.setOnClickListener(v -> pickEpub());
    }

    private void pickEpub() {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/epub+zip", "application/octet-stream", "application/zip"});
        startActivityForResult(pick, PICK_EPUB);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_EPUB || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri epub = data.getData();
        ReadAlongSyncService.stop(this);
        status.setText("Importing EPUB…");
        action.setVisibility(View.GONE);
        String uri = audioUri;
        new Thread(() -> {
            String error = null;
            try { ReadAlongStore.importEpub(this, uri, epub); }
            catch (Exception e) { error = e.getMessage() == null ? "Couldn't read that EPUB" : e.getMessage(); }
            String message = error;
            runOnUiThread(() -> {
                if (message != null) {
                    new AlertDialog.Builder(this).setTitle("Import failed").setMessage(message).setPositiveButton("OK", null).show();
                    showImportPrompt();
                } else {
                    load();
                    confirmSync();
                }
            });
        }).start();
    }

    private void confirmSync() {
        String download = ReadAlongSyncService.modelReady(this) ? ""
            : "The first sync downloads an offline English speech model (about 40 MB). Wi-Fi is recommended.\n\n";
        new AlertDialog.Builder(this).setTitle("Sync text with audio?")
            .setMessage(download + "Codex will listen to a short sample every two minutes of the audiobook, starting "
                + "near where you are now. Reading along works right away and gets more precise as the sync "
                + "fills in. It runs in the background; you can keep listening.")
            .setPositiveButton("Start sync", (d, w) -> ReadAlongSyncService.start(this, audioUri))
            .setNegativeButton("Not now", null).show();
    }

    private void showMenu() {
        if (text == null) { pickEpub(); return; }
        boolean syncing = ReadAlongSyncService.running;
        String[] items = {syncing ? "Stop sync" : "Sync text with audio", "Jump to chapter", "Import a different EPUB"};
        new AlertDialog.Builder(this).setItems(items, (d, which) -> {
            if (which == 0) { if (syncing) ReadAlongSyncService.stop(this); else confirmSync(); }
            else if (which == 1) pickChapter();
            else pickEpub();
        }).show();
    }

    private void pickChapter() {
        String[] titles = new String[text.chapters.size()];
        for (int i = 0; i < titles.length; i++) titles[i] = text.chapters.get(i).title;
        new AlertDialog.Builder(this).setTitle("Play from chapter").setItems(titles, (d, which) ->
            seekToWord(text.wordAtChar(text.chapters.get(which).start))).show();
    }

    private void playFromTouch() {
        if (text == null || shownChapter < 0 || page.getLayout() == null) return;
        int local = page.getOffsetForPosition(lastTouchX, lastTouchY);
        int offset = text.chapters.get(shownChapter).start + Math.max(0, local);
        int word = text.wordAtChar(offset);
        int end = Math.min(text.text.length(), offset + 60);
        String preview = text.text.substring(text.charAtWord(word), Math.max(text.charAtWord(word), end)).replace('\n', ' ');
        new AlertDialog.Builder(this).setTitle("Play from here?")
            .setMessage("“" + preview + "…”")
            .setPositiveButton("Play", (d, w) -> seekToWord(word))
            .setNegativeButton("Cancel", null).show();
    }

    private void seekToWord(int word) {
        PlaybackService p = PlaybackService.instance;
        if (p == null || timeline == null || text == null) return;
        ReadAlongAligner.AnchorMap map = ReadAlongStore.anchors(this, audioUri, timeline, text);
        long at = map.timeAt(word);
        long[] where = timeline.locate(at);
        String part = timeline.parts[(int) where[0]];
        try {
            if (part.equals(p.uri)) p.seek((int) where[1]);
            else p.open(part, ReadAlongStore.titleFor(this, part), (int) where[1]);
            if (!p.isPlaying()) p.play();
        } catch (Exception e) {
            Toast.makeText(this, "Couldn't open that part of the audiobook", Toast.LENGTH_SHORT).show();
        }
        followPausedUntil = 0;
        follow.setVisibility(View.GONE);
    }

    private void refresh() {
        PlaybackService p = PlaybackService.instance;
        if (loading || p == null || p.player == null) return;
        if (timeline != null && timeline.indexOf(p.uri) < 0) {
            // Playback moved to a different book.
            audioUri = p.uri;
            load();
            return;
        }
        audioUri = p.uri;
        if (text == null || timeline == null) return;

        ReadAlongAligner.AnchorMap map = ReadAlongStore.anchors(this, audioUri, timeline, text);
        long at = timeline.toTimeline(p.uri, p.position());
        int word = (int) Math.round(map.wordAt(at));
        int offset = text.charAtWord(word);
        int chapter = text.chapterIndexAt(offset);
        if (chapter != shownChapter) showChapter(chapter);
        highlightSentence(offset - text.chapters.get(chapter).start);

        int pct = (int) Math.floor(100.0 * word / Math.max(1, text.wordCount()));
        String sync;
        if (ReadAlongSyncService.running && audioUri.equals(ReadAlongSyncService.runningUri)) sync = ReadAlongSyncService.status;
        else if (map.size() == 0) sync = "Not synced yet: position is estimated from time";
        else if (map.gapAt(at) > 5 * 60_000) sync = "Approximate here: sync hasn't reached this part";
        else sync = "Synced";
        status.setText(pct + "% through the book  •  " + sync);
        if (map.size() == 0 && !ReadAlongSyncService.running) {
            action.setText("Sync text with audio");
            action.setVisibility(View.VISIBLE);
            action.setOnClickListener(v -> confirmSync());
        } else action.setVisibility(View.GONE);

        if (System.currentTimeMillis() > followPausedUntil) {
            follow.setVisibility(View.GONE);
            scrollToHighlight(false);
        }
    }

    private void showChapter(int index) {
        shownChapter = index;
        ReadAlongText.Chapter ch = text.chapters.get(index);
        chapterTitle.setText(ch.title);
        shownText = new SpannableString(text.text.substring(ch.start, text.chapterEnd(index)));
        page.setText(shownText, TextView.BufferType.SPANNABLE);
        shownText = (Spannable) page.getText();
        highlightStart = highlightEnd = -1;
        scroller.scrollTo(0, 0);
    }

    /** Highlights the sentence around a position; alignment is accurate to a few words, not one. */
    private void highlightSentence(int local) {
        if (shownText == null) return;
        String s = shownText.toString();
        local = Math.max(0, Math.min(local, s.length()));
        int start = local, end = local;
        while (start > 0 && !boundary(s.charAt(start - 1))) start--;
        while (end < s.length() && !boundary(s.charAt(end))) end++;
        if (end < s.length()) end++;
        while (start < end && Character.isWhitespace(s.charAt(start))) start++;
        if (start == highlightStart && end == highlightEnd) return;
        highlightStart = start;
        highlightEnd = end;
        shownText.removeSpan(highlight);
        if (end > start) shownText.setSpan(highlight, start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private static boolean boundary(char c) { return c == '.' || c == '!' || c == '?' || c == '\n'; }

    private int lastScrolledLine = -1;

    private void scrollToHighlight(boolean force) {
        Layout layout = page.getLayout();
        if (layout == null || highlightStart < 0) return;
        int line = layout.getLineForOffset(highlightStart);
        if (!force && line == lastScrolledLine) return;
        lastScrolledLine = line;
        int y = page.getPaddingTop() + layout.getLineTop(line) - scroller.getHeight() / 3;
        scroller.smoothScrollTo(0, Math.max(0, y));
    }

    @Override protected void onResume() { super.onResume(); handler.post(ticker); }
    @Override protected void onPause() { handler.removeCallbacks(ticker); super.onPause(); }
}
