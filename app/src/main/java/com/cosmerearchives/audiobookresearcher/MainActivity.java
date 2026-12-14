package com.cosmerearchives.audiobookresearcher;

import android.app.Activity;
import android.os.Bundle;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.database.Cursor;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.speech.RecognizerIntent;
import android.media.MediaRecorder;
import android.Manifest;
import android.content.pm.PackageManager;
import android.speech.tts.TextToSpeech;
import java.io.File;
import java.util.ArrayList;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.ProgressBar;
import android.widget.ImageView;
import android.graphics.BitmapFactory;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private static final int PICK_AUDIO = 200;
    private static final int PICK_AUDIOBOOK_FOLDER = 205;
    private static final int PICK_COVER_FOLDER = 204;
    private static final int DICTATE_NOTE = 201;
    private static final int DICTATION_PERMISSION = 206;
    private BookmarkDictation dictation;
    private boolean requestingDictationPermission;
    private static final int MIC_PERMISSION = 202;
    private String section="library";
    private Runnable buttonTestTicker;
    private TextView lastLaunchDetails;
    private TextView assistantOverlayDetails;
    private ScrollView libraryScroll;
    private TextView compactPlay, compactTime, playerTitle, compactTitle;
    private ProgressBar compactProgress;
    private String renderedPlaybackUri;
    private String openCollection;
    private String compactPartLabel="";
    private boolean libraryGrid;
    private boolean sortByTitle;
    private static final int BORDER=0xFFDED8DE;
    private static final int MUTED=0xFF6F6676;
    private int pendingLibraryScroll=-1;
    private MediaPlayer notePlayer;
    private Note playingNote;
    private Runnable noteTicker;
    private TextView notePlayButton;
    private void stopNotePlayer(){
        if(noteTicker!=null)handler.removeCallbacks(noteTicker);
        noteTicker=null;
        if(notePlayer!=null){try{notePlayer.release();}catch(Exception ignored){}notePlayer=null;}
        if(notePlayButton!=null)notePlayButton.setText("▶");
        notePlayButton=null;playingNote=null;
    }
    private String clipTime(int millis){
        int secs=Math.max(0,millis/1000);
        return String.format(java.util.Locale.US,"%d:%02d",secs/60,secs%60);
    }
    private void toggleNoteClip(Note note,TextView playControl,TextView timer){
        if(notePlayer!=null && playingNote==note){
            if(notePlayer.isPlaying()){notePlayer.pause();playControl.setText("▶");}
            else{notePlayer.start();playControl.setText("❚❚");}
            return;
        }
        stopNotePlayer();
        try{
            MediaPlayer mp=new MediaPlayer();
            mp.setDataSource(note.audioPath);mp.prepare();
            notePlayer=mp;playingNote=note;notePlayButton=playControl;
            mp.setOnCompletionListener(done->{
                if(notePlayer!=done)return;
                done.seekTo(0);
                playControl.setText("▶");
                timer.setText("0:00 / "+clipTime(done.getDuration()));
            });
            timer.setText("0:00 / "+clipTime(mp.getDuration()));
            mp.start();playControl.setText("❚❚");
            noteTicker=new Runnable(){public void run(){
                if(notePlayer!=mp)return;
                timer.setText(clipTime(mp.getCurrentPosition())+" / "+clipTime(mp.getDuration()));
                handler.postDelayed(this,250);
            }};
            handler.post(noteTicker);
        }catch(Exception e){
            stopNotePlayer();
            new android.app.AlertDialog.Builder(this).setMessage("Unable to play voice note: "+e.getMessage()).setPositiveButton("OK",null).show();
        }
    }
    private void deleteVoiceNote(Note note){
        new android.app.AlertDialog.Builder(this).setTitle("Delete voice note?")
            .setMessage("This permanently deletes the saved recording and bookmark.")
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Delete",(dialog,which)->{
                if(playingNote==note)stopNotePlayer();
                notes.remove(note);saveNotes();
                if(note.audioPath!=null&&!note.audioPath.isEmpty())new File(note.audioPath).delete();
                render();
            }).show();
    }

    private MediaRecorder recorder;
    private File recordingFile;
    private android.app.AlertDialog recordingDialog;
    private TextToSpeech tts;
    private boolean recording;
    private final ArrayList<Note> notes = new ArrayList<>();
    private String pendingBookUri;
    private int pendingPosition;
    private boolean resumeAfterNote;
    private boolean voiceNoteRequested;
    private boolean autoSaveDictation;
    private boolean canStartVoiceNote;

    static final String ACTION_NOTE = "com.cosmerearchives.audiobookresearcher.DICTATE_BOOKMARK";
    static final String OPEN_TO_DICTATE = "openToDictate";
    static final String EXTRA_NOTE_BOOK_URI = "codexNoteBookUri";
    static final String EXTRA_NOTE_POSITION = "codexNotePosition";
    static final String EXTRA_NOTE_RESUME = "codexNoteResume";
    private String requestedBookUri;
    private int requestedPosition;
    private boolean requestedResume;

    private static final int PURPLE = Color.rgb(105,92,137);
    private static final int INK = Color.rgb(62,60,58);
    private static final int BG = Color.rgb(247,246,242);
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final java.util.ArrayList<Book> books = new java.util.ArrayList<>();
    private SharedPreferences prefs;
    private MediaPlayer player;
    private PlaybackService playback;
    private boolean bound;
    private boolean pendingOpenPlayer;
    private boolean automaticPlayerLaunchConsumed;
    private final android.content.ServiceConnection serviceConnection=new android.content.ServiceConnection(){
        @Override public void onServiceConnected(android.content.ComponentName name,android.os.IBinder binder){
            playback=((PlaybackService.LocalBinder)binder).service();bound=true;
            boolean launchPlayer=!automaticPlayerLaunchConsumed && (pendingOpenPlayer || getIntent().getBooleanExtra("openPlayer",false));
            boolean restoreLibraryBook=!automaticPlayerLaunchConsumed && !getIntent().hasExtra("section");
            automaticPlayerLaunchConsumed=true;
            pendingOpenPlayer=false;
            if(playback.player==null&&(launchPlayer||restoreLibraryBook)&&!books.isEmpty()){
                try{
                    String recent=prefs.getString("lastBookUri","");
                    Book book=books.get(0);
                    for(Book candidate:books)if(candidate.uri.equals(recent)){book=candidate;break;}
                    active=book;
                    startService(new Intent(MainActivity.this,PlaybackService.class));
                    playback.open(book.uri,book.title,book.position);
                    playback.pause();
                }catch(Exception ignored){}
            }
            if(playback.player!=null){
                player=playback.player;
                for(Book book:books)if(book.uri.equals(playback.uri)){active=book;break;}
                render();
                if(launchPlayer && !voiceNoteRequested){
                    getIntent().putExtra("section","library");
                    startActivity(new Intent(MainActivity.this,NowPlayingActivity.class));
                }
            }
            startRequestedVoiceNote();
            if(canStartVoiceNote && autoSaveDictation && pendingBookUri!=null) openBookmarkDictation();
        }
        @Override public void onServiceDisconnected(android.content.ComponentName name){bound=false;playback=null;player=null;}
    };
    private Book active;
    private TextView status, progress, playButton;
    private ProgressBar updateProgress;
    private TextView updateDetails, installUpdate;
    private SeekBar seek;
    private boolean tracking;
    private UpdateManager updater;

    private static class Book {
        String uri, title, coverUri="", folderUri="", album="", artist="", track=""; int position, duration; long openedAt; boolean started=false,completed=false;
        Book(String u, String t, int p) { uri=u; title=t; position=p; }
    }

    private static class Note {
        String bookUri, body, audioPath; int position;
        /** Snapshot of where the note sits in the book when saved; -1 if unknown. */
        double percent=-1; String chapter="";
        Note(String u, String b, int p) {this(u,b,p,"");}
        Note(String u, String b, int p,String a) { bookUri=u; body=b; position=p; audioPath=a; }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        prefs = getSharedPreferences("library", MODE_PRIVATE);
        section=getIntent().getStringExtra("section");
        if(section==null)section="library";
        restoreBooks();
        restoreNotes();
        if(state==null){
            acceptNoteRequest(getIntent());
        }else{
            voiceNoteRequested=state.getBoolean("voiceNoteRequested");
            requestedBookUri=state.getString("requestedBookUri");
            requestedPosition=state.getInt("requestedPosition");
            requestedResume=state.getBoolean("requestedResume");
            autoSaveDictation=state.getBoolean("autoSaveDictation");
            requestingDictationPermission=state.getBoolean("requestingDictationPermission");
            pendingBookUri=state.getString("pendingBookUri");
            pendingPosition=state.getInt("pendingPosition");
            resumeAfterNote=state.getBoolean("resumeAfterNote");
        }
        tts=new TextToSpeech(this,result->{});
        render();
        bindService(new Intent(this,PlaybackService.class),serviceConnection,BIND_AUTO_CREATE);
        handler.postDelayed(ticker, 1000);
    }

    private boolean overLockScreen;

    private void endLockScreenDictation() {
        if(!overLockScreen)return;
        overLockScreen=false;
        LockScreenDictation.hide(this);
    }

    private void acceptNoteRequest(Intent intent) {
        if (!ACTION_NOTE.equals(intent.getAction()) || pendingBookUri != null) return;
        if (intent.getBooleanExtra(LockScreenDictation.EXTRA_OVER_LOCK, false)) {
            overLockScreen=true;
            LockScreenDictation.show(this);
        }
        voiceNoteRequested=true;
        requestedBookUri=intent.getStringExtra(EXTRA_NOTE_BOOK_URI);
        requestedPosition=intent.getIntExtra(EXTRA_NOTE_POSITION, 0);
        requestedResume=intent.getBooleanExtra(EXTRA_NOTE_RESUME, false);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        acceptNoteRequest(intent);
        startRequestedVoiceNote();
    }

    @Override protected void onPostResume() {
        super.onPostResume();
        canStartVoiceNote=true;
        startRequestedVoiceNote();
        if(autoSaveDictation && pendingBookUri!=null && playback!=null) openBookmarkDictation();
        AssistantOverlayDiagnostics.registerForeground(this,
            () -> canStartVoiceNote && playback != null && pendingBookUri == null && !voiceNoteRequested,
            () -> {
                voiceNoteRequested = true;
                startRequestedVoiceNote();
            });
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if(hasFocus) AssistantOverlayDiagnostics.onForegroundWindowFocused(this);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("voiceNoteRequested",voiceNoteRequested);
        state.putString("requestedBookUri",requestedBookUri);
        state.putInt("requestedPosition",requestedPosition);
        state.putBoolean("requestedResume",requestedResume);
        state.putBoolean("autoSaveDictation",autoSaveDictation);
        state.putBoolean("requestingDictationPermission",requestingDictationPermission);
        state.putString("pendingBookUri",pendingBookUri);
        state.putInt("pendingPosition",pendingPosition);
        state.putBoolean("resumeAfterNote",resumeAfterNote);
    }

    private void startRequestedVoiceNote() {
        if(!voiceNoteRequested || !canStartVoiceNote || playback==null)return;
        voiceNoteRequested=false;
        if(pendingBookUri!=null)return;
        if(playback.player==null || playback.uri==null){
            requestedBookUri=null;
            requestedResume=false;
            android.widget.Toast.makeText(this,"Open an audiobook before making a note.",android.widget.Toast.LENGTH_LONG).show();
            endLockScreenDictation();
            return;
        }
        // Prefer the snapshot supplied by the launcher; it was taken before
        // the activity transition and the audiobook was paused at that time.
        boolean sameBook = requestedBookUri != null && requestedBookUri.equals(playback.uri);
        pendingBookUri=playback.uri;
        pendingPosition=sameBook ? requestedPosition : playback.position();
        resumeAfterNote=sameBook ? requestedResume : playback.pauseForNote();
        if (sameBook && playback.isPlaying()) playback.pause();
        requestedBookUri=null;
        requestedResume=false;
        autoSaveDictation=true;
        openBookmarkDictation();
    }

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if(playback!=null && playback.player!=null){
                player=playback.player;
                String uri=playback.uri;
                if(active==null || !active.uri.equals(uri)){
                    active=null;
                    for(Book book:books)if(book.uri.equals(uri)){active=book;break;}
                }
                if(active!=null){
                    active.position=playback.position();
                    active.duration=playback.duration();
                    active.started=active.started||playback.isPlaying()||active.position>0;
                }
                if(isHomeSection() && !java.util.Objects.equals(renderedPlaybackUri,uri)){
                    pendingLibraryScroll=libraryScroll==null?0:libraryScroll.getScrollY();
                    render();
                }
                updateLibraryPlayback();
                if(playback.isPlaying())saveBooks();
            }
            handler.postDelayed(this, 1000);
        }
    };

    private int dp(int v) { return (int)(getResources().getDisplayMetrics().density*v + .5f); }
    private GradientDrawable shape(int fill, int radius, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill); d.setCornerRadius(dp(radius));
        if (stroke != 0) d.setStroke(dp(1), stroke);
        return d;
    }
    private boolean isDefaultAssistant() {
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            android.app.role.RoleManager roles=getSystemService(android.app.role.RoleManager.class);
            return roles!=null && roles.isRoleAvailable(android.app.role.RoleManager.ROLE_ASSISTANT)
                && roles.isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT);
        }
        String assistant=android.provider.Settings.Secure.getString(getContentResolver(),"assistant");
        return assistant!=null && assistant.startsWith(getPackageName()+"/");
    }

    private void openAssistantSettings() {
        // The assistant role cannot be requested with a dialog, so send the user to
        // the system picker. "Voice input" opens Digital assistant app on most phones.
        String[] actions={android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS,
            android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS,
            android.provider.Settings.ACTION_SETTINGS};
        for (String action:actions) {
            try { startActivity(new Intent(action)); return; }
            catch (android.content.ActivityNotFoundException ignored) {}
        }
    }

    private TextView text(String value, int size, boolean bold) {
        TextView t = new TextView(this);
        t.setText(value); t.setTextSize(size); t.setTextColor(INK);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }
    private void space(LinearLayout l, int height) {
        View v = new View(this); l.addView(v, new LinearLayout.LayoutParams(1,dp(height)));
    }
    private TextView button(String label, boolean primary) {
        TextView b = text(label, 15, true);
        b.setGravity(Gravity.CENTER); b.setPadding(dp(16),dp(13),dp(16),dp(13));
        b.setTextColor(primary ? Color.WHITE : INK);
        b.setBackground(shape(primary ? PURPLE : Color.WHITE, 14, primary ? 0 : 0xFFDCDAD6));
        return b;
    }
    private boolean isHomeSection(){
        return "library".equals(section)||"collections".equals(section)
            ||"nowPlaying".equals(section)||"notes".equals(section);
    }

    private void navigate(String destination) {
        section=destination;
        render();
    }

    private TextView control(String label, String description, boolean selected, int size) {
        TextView view=text(label,size,true);
        view.setGravity(Gravity.CENTER);
        view.setMinimumHeight(dp(46));
        view.setContentDescription(description);
        view.setTextColor(selected?Color.WHITE:INK);
        view.setBackground(shape(selected?PURPLE:0xFFFFFCFA,12,BORDER));
        return view;
    }

    private LinearLayout card() {
        LinearLayout card=new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12),dp(10),dp(12),dp(10));
        card.setBackground(shape(0xFFFFFCFA,18,BORDER));
        return card;
    }

    private ImageView cover(Book book, int size) {
        ImageView image=new ImageView(this);
        image.setLayoutParams(new LinearLayout.LayoutParams(dp(size),dp(size)));
        image.setBackground(shape(0xFFE9E0EF,10,0));
        image.setClipToOutline(true);
        showCover(image,book);
        return image;
    }

    private void showCover(ImageView image, Book book) {
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setImageDrawable(null);
        image.setTag(book==null?null:book.uri);
        if(book!=null && !book.coverUri.isEmpty()){
            try{image.setImageURI(Uri.parse(book.coverUri));}catch(RuntimeException ignored){}
        }
        if(image.getDrawable()!=null)return;
        image.setImageBitmap(letterTile(book==null?"":displayTitle(book.album.isEmpty()?book.title:book.album)));
        if(book!=null)loadEmbeddedCover(image,book.uri);
    }

    private android.graphics.Bitmap letterTile(String name){
        android.graphics.Bitmap tile=android.graphics.Bitmap.createBitmap(160,160,android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas canvas=new android.graphics.Canvas(tile);
        canvas.drawColor(0xFFE9E0EF);
        android.graphics.Paint paint=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        paint.setColor(PURPLE);paint.setTextSize(78);paint.setFakeBoldText(true);
        paint.setTextAlign(android.graphics.Paint.Align.CENTER);
        String words=name.replaceFirst("(?i)^(the|a|an) ","").trim();
        String letter=words.isEmpty()?"♪":words.substring(0,words.offsetByCodePoints(0,1)).toUpperCase(java.util.Locale.getDefault());
        canvas.drawText(letter,80,80-(paint.ascent()+paint.descent())/2,paint);
        return tile;
    }

    private static final android.util.LruCache<String,android.graphics.Bitmap> EMBEDDED=
        new android.util.LruCache<String,android.graphics.Bitmap>(16*1024){
            @Override protected int sizeOf(String key,android.graphics.Bitmap art){return art.getByteCount()/1024;}
        };
    private static final java.util.Set<String> NO_EMBEDDED=java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final java.util.concurrent.ExecutorService ART=java.util.concurrent.Executors.newSingleThreadExecutor();

    private void loadEmbeddedCover(ImageView image,String uri){
        android.graphics.Bitmap cached=EMBEDDED.get(uri);
        if(cached!=null){image.setImageBitmap(cached);return;}
        if(NO_EMBEDDED.contains(uri))return;
        android.content.Context context=getApplicationContext();
        ART.execute(()->{
            android.graphics.Bitmap art=EMBEDDED.get(uri);
            if(art==null)art=embeddedCover(context,uri);
            if(art==null){NO_EMBEDDED.add(uri);return;}
            EMBEDDED.put(uri,art);
            final android.graphics.Bitmap found=art;
            handler.post(()->{if(uri.equals(image.getTag()))image.setImageBitmap(found);});
        });
    }

    private static android.graphics.Bitmap embeddedCover(android.content.Context context,String uri){
        android.media.MediaMetadataRetriever retriever=new android.media.MediaMetadataRetriever();
        try{
            retriever.setDataSource(context,Uri.parse(uri));
            byte[] data=retriever.getEmbeddedPicture();
            if(data==null)return null;
            android.graphics.BitmapFactory.Options options=new android.graphics.BitmapFactory.Options();
            options.inJustDecodeBounds=true;
            android.graphics.BitmapFactory.decodeByteArray(data,0,data.length,options);
            options.inSampleSize=1;
            while(Math.max(options.outWidth,options.outHeight)/options.inSampleSize>640)options.inSampleSize*=2;
            options.inJustDecodeBounds=false;
            return android.graphics.BitmapFactory.decodeByteArray(data,0,data.length,options);
        }catch(Exception ignored){return null;}
        finally{try{retriever.release();}catch(Exception ignored){}}
    }

    /** File names stand in for missing title tags; drop the extension when showing them. */
    private static String displayTitle(String title){
        return title.replaceFirst("(?i)\\.(mp3|m4b|m4a|aac|flac|ogg|opus|wav|wma)$","");
    }

    private ProgressBar progressBar(boolean onPurple) {
        ProgressBar bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgressTintList(ColorStateList.valueOf(onPurple?Color.WHITE:PURPLE));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(onPurple?0xFF9E90AE:0xFFDCD4E2));
        return bar;
    }

    private LinearLayout libraryHeader() {
        LinearLayout header=new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(9),dp(7),dp(9),dp(5));
        LinearLayout titleRow=new LinearLayout(this);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        ImageView mark=new ImageView(this);
        mark.setImageResource(R.drawable.ic_open_book);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams markSize=new LinearLayout.LayoutParams(dp(38),dp(38));
        markSize.rightMargin=dp(9);
        titleRow.addView(mark,markSize);
        titleRow.addView(text("Codex",24,true),new LinearLayout.LayoutParams(0,-2,1));
        TextView settings=control("⚙","Settings",false,22);
        settings.setBackground(null);
        titleRow.addView(settings,new LinearLayout.LayoutParams(dp(48),dp(48)));
        settings.setOnClickListener(v->navigate("options"));
        header.addView(titleRow);
        space(header,9);
        LinearLayout tabs=new LinearLayout(this);
        tabs.setPadding(dp(3),dp(3),dp(3),dp(3));
        tabs.setBackground(shape(0xFFFFFCFA,15,BORDER));
        String[] labels={"Library","Collections","Notes"};
        String[] destinations={"library","collections","notes"};
        for(int index=0;index<labels.length;index++){
            String destination=destinations[index];
            boolean selected=destination.equals(section);
            TextView item=control(labels[index],labels[index],selected,14);
            item.setMinimumHeight(0);
            item.setSingleLine(true);
            if(!selected)item.setBackgroundColor(Color.TRANSPARENT);
            tabs.addView(item,new LinearLayout.LayoutParams(0,dp(40),1));
            item.setOnClickListener(v->{openCollection=null;navigate(destination);});
        }
        header.addView(tabs);
        return header;
    }

    private void showLibraryMenu(View anchor) {
        android.widget.PopupMenu menu=new android.widget.PopupMenu(this,anchor);
        menu.getMenu().add("Import audio file").setOnMenuItemClickListener(item->{
            Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("audio/*");
            picker.addCategory(Intent.CATEGORY_OPENABLE);
            picker.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(picker,PICK_AUDIO);
            return true;
        });
        menu.getMenu().add("Create book").setOnMenuItemClickListener(item->{editCustomBook(null);return true;});
        menu.getMenu().add("Rescan Audiobooks folder").setOnMenuItemClickListener(item->{
            String saved=prefs.getString("audiobookFolder","");
            if(saved.isEmpty())navigate("mediaGallery");
            else scanAudiobookFolder(Uri.parse(saved));
            return true;
        });
        menu.getMenu().add("Tools").setOnMenuItemClickListener(item->{navigate("tools");return true;});
        menu.show();
    }

    @Override public void onBackPressed() {
        if("collections".equals(section)&&openCollection!=null){openCollection=null;render();}
        else if(!"library".equals(section))navigate("library");
        else super.onBackPressed();
    }

    private void addNowPlaying(LinearLayout root) {
        if(playback==null || playback.player==null){
            root.addView(text("Choose an audiobook in Library to start listening.",15,false));
            return;
        }
        LinearLayout panel=card();
        LinearLayout row=new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setGravity(Gravity.CENTER_HORIZONTAL);
        row.addView(cover(active,Math.min(210,getResources().getConfiguration().screenWidthDp-64)));
        LinearLayout copy=new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setPadding(0,dp(12),0,0);
        copy.setGravity(Gravity.CENTER_HORIZONTAL);
        playerTitle=text("",23,true);
        playerTitle.setGravity(Gravity.CENTER);
        copy.addView(playerTitle);
        if(active!=null && !active.artist.isEmpty())copy.addView(text(active.artist,16,false));
        LibraryEntry current=currentLibraryEntry();
        String partLabel=currentPartLabel(current);
        if(!partLabel.isEmpty())copy.addView(text(partLabel,13,false));
        progress=text("",12,false);
        progress.setTextColor(MUTED);
        seek=new SeekBar(this);
        seek.setContentDescription("Audiobook position");
        seek.setProgressTintList(ColorStateList.valueOf(PURPLE));
        seek.setThumbTintList(ColorStateList.valueOf(PURPLE));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            @Override public void onProgressChanged(SeekBar bar,int position,boolean fromUser){
                if(fromUser && playback!=null)progress.setText(format(position)+" / "+format(playback.duration()));
            }
            @Override public void onStartTrackingTouch(SeekBar bar){tracking=true;}
            @Override public void onStopTrackingTouch(SeekBar bar){tracking=false;seekTo(bar.getProgress());}
        });
        copy.addView(seek,new LinearLayout.LayoutParams(-1,dp(27)));
        copy.addView(progress);
        row.addView(copy,new LinearLayout.LayoutParams(-1,-2));
        panel.addView(row);
        space(panel,8);
        LinearLayout controls=new LinearLayout(this);
        controls.setGravity(Gravity.CENTER);
        TextView rewind=control("↶ 15","Back 15 seconds",false,15);
        TextView forward=control("15 ↷","Forward 15 seconds",false,15);
        TextView speed=control(formatSpeed(playback.speed()),"Playback speed",false,13);
        TextView queue=control("☰","View queue",false,19);
        playButton=control("▶","Play",true,22);
        rewind.setBackground(null);
        forward.setBackground(null);
        speed.setMinimumHeight(0);
        queue.setMinimumHeight(0);
        playButton.setBackground(shape(PURPLE,25,0));
        controls.addView(speed,new LinearLayout.LayoutParams(dp(43),dp(44)));
        controls.addView(rewind,new LinearLayout.LayoutParams(0,dp(46),1));
        controls.addView(playButton,new LinearLayout.LayoutParams(dp(50),dp(50)));
        controls.addView(forward,new LinearLayout.LayoutParams(0,dp(46),1));
        controls.addView(queue,new LinearLayout.LayoutParams(dp(43),dp(44)));
        rewind.setOnClickListener(v->{seekTo(playback.position()-15000);updateLibraryPlayback();});
        forward.setOnClickListener(v->{seekTo(playback.position()+15000);updateLibraryPlayback();});
        speed.setOnClickListener(v->chooseSpeed(speed));
        queue.setOnClickListener(v->showQueue());
        playButton.setOnClickListener(v->toggle());
        panel.addView(controls);
        root.addView(panel);
        space(root,18);
        addQueue(root);
    }

    private View buildCompactPlayer() {
        LinearLayout panel=new LinearLayout(this);
        panel.setGravity(Gravity.CENTER_VERTICAL);
        panel.setPadding(dp(10),dp(6),dp(7),dp(6));
        panel.setBackground(shape(PURPLE,15,0));
        panel.addView(cover(active,43));
        compactPartLabel=currentPartLabel(currentLibraryEntry());
        LinearLayout copy=new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setPadding(dp(10),0,dp(8),0);
        compactProgress=progressBar(true);
        copy.addView(compactProgress,new LinearLayout.LayoutParams(-1,dp(4)));
        compactTitle=text("",13,true);
        compactTitle.setSingleLine(true);
        compactTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        compactTitle.setTextColor(Color.WHITE);
        copy.addView(compactTitle);
        compactTime=text("",11,false);
        compactTime.setTextColor(0xFFF1EAF7);
        copy.addView(compactTime);
        panel.addView(copy,new LinearLayout.LayoutParams(0,-2,1));
        TextView rewind=control("↶15","Back 15 seconds",true,15);
        rewind.setBackground(null);
        panel.addView(rewind,new LinearLayout.LayoutParams(dp(48),dp(48)));
        rewind.setOnClickListener(v->{seekTo(playback.position()-15000);updateLibraryPlayback();});
        compactPlay=control("▶","Play",true,21);
        compactPlay.setBackground(shape(PURPLE,24,Color.WHITE));
        panel.addView(compactPlay,new LinearLayout.LayoutParams(dp(48),dp(48)));
        compactPlay.setOnClickListener(v->toggle());
        copy.setOnClickListener(v->navigate("nowPlaying"));
        panel.getChildAt(0).setOnClickListener(v->navigate("nowPlaying"));
        LinearLayout.LayoutParams outer=new LinearLayout.LayoutParams(-1,-2);
        outer.setMargins(dp(8),dp(4),dp(8),dp(8));
        panel.setLayoutParams(outer);
        return panel;
    }

    private void updateLibraryPlayback() {
        if(playback==null || playback.player==null)return;
        int length=playback.duration(), position=playback.position();
        String times=format(position)+" / "+format(length);
        String title=playback.title;
        JSONObject group=BookOrganizer.groupFor(this,playback.uri);
        title=group!=null?group.optString("name",title):displayTitle(title);
        if(progress!=null && !tracking)progress.setText(times);
        if(playerTitle!=null)playerTitle.setText(title);
        if(compactTitle!=null)compactTitle.setText(title);
        if(compactTime!=null){
            compactTime.setText(compactPartLabel.isEmpty()?times:compactPartLabel+"  •  "+times);
        }
        if(compactProgress!=null)compactProgress.setProgress(length>0?(int)(1000L*position/length):0);
        if(seek!=null && !tracking){seek.setMax(length);seek.setProgress(position);}
        String glyph=playback.isPlaying()?"Ⅱ":"▶";
        String label=playback.isPlaying()?"Pause":"Play";
        if(playButton!=null){playButton.setText(glyph);playButton.setContentDescription(label);}
        if(compactPlay!=null){compactPlay.setText(glyph);compactPlay.setContentDescription(label);}
    }

    private void render() {
        playButton=null;seek=null;progress=null;tracking=false;
        compactPlay=null;compactTime=null;compactTitle=null;compactProgress=null;playerTitle=null;
        renderedPlaybackUri=playback==null?null:playback.uri;
        lastLaunchDetails=null;
        assistantOverlayDetails=null;
        if(notePlayer!=null)stopNotePlayer();
        ScrollView scroll = new ScrollView(this);
        if(section.equals("library"))libraryScroll=scroll;
        scroll.setFillViewport(true); scroll.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20),dp(28),dp(20),dp(30)); scroll.addView(root);
        if(!isHomeSection()){
        TextView back=button("‹  Library",false);
        root.addView(back);back.setOnClickListener(v->navigate("library"));
        space(root,15);
        TextView heading = text("Codex", 28, true); root.addView(heading);
        space(root,7);
        TextView sub = text(section.equals("notes")?"Your bookmarked notes":section.equals("options")?"App settings":section.equals("tools")?"Diagnostics and utilities":section.equals("mediaGallery")?"Audiobook folder and artwork settings":"Your listening library",15,false);
        sub.setTextColor(0xFF807D77); root.addView(sub);
        space(root,12);
        }
        if(section.equals("library")){
        root.setPadding(dp(8),dp(6),dp(8),dp(16));
        LinearLayout headingRow=new LinearLayout(this);
        headingRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView libraryTitle=text("Your Audiobooks",18,true);
        headingRow.addView(libraryTitle,new LinearLayout.LayoutParams(0,-2,1));
        TextView sort=control(sortByTitle?"Title ⌄":"Recent ⌄","Sort audiobooks",false,12);
        sort.setMinimumHeight(0);
        headingRow.addView(sort,new LinearLayout.LayoutParams(dp(76),dp(42)));
        sort.setOnClickListener(v->new android.app.AlertDialog.Builder(this).setTitle("Sort audiobooks")
            .setSingleChoiceItems(new String[]{"Recent","Title"},sortByTitle?1:0,(d,w)->{
                sortByTitle=w==1;d.dismiss();render();
            }).setNegativeButton("Cancel",null).show());
        root.addView(headingRow);
        TextView layout=control(libraryGrid?"▤":"▦",libraryGrid?"Show list":"Show grid",false,17);
        layout.setBackground(null);
        headingRow.addView(layout,new LinearLayout.LayoutParams(dp(42),dp(42)));
        layout.setOnClickListener(v->{libraryGrid=!libraryGrid;render();});
        space(root,8);
        if (books.isEmpty()) {
            TextView empty = text("No audiobooks yet. Import an MP3, M4B, or another audio file to start listening.",15,false);
            empty.setPadding(dp(16),dp(22),dp(16),dp(22));
            empty.setBackground(shape(Color.WHITE,16,0xFFE0DDD8));
            root.addView(empty);
        }
        if(books.isEmpty()){
            TextView browse=button("Choose Audiobooks folder",true);
            root.addView(browse);browse.setOnClickListener(v->navigate("mediaGallery"));
        }
        showBookEntries(root,libraryEntries(),libraryGrid);
        }
        if(section.equals("collections"))addCollections(root);
        if(section.equals("nowPlaying"))addNowPlaying(root);
        if(section.equals("options")){
        TextView manage=button("Manage audiobook library",false);
        root.addView(manage);space(root,10);
        manage.setOnClickListener(v->showLibraryMenu(manage));
        TextView mediaGallery=button("Media Gallery  ›",false);
        root.addView(mediaGallery);space(root,12);
        mediaGallery.setOnClickListener(v->{
            section="mediaGallery";
            render();
        });
        }
        if(section.equals("mediaGallery")){
        TextView mediaTitle=text("Media Gallery",21,true);
        root.addView(mediaTitle);space(root,12);
        TextView artwork=button(active!=null&&!active.coverUri.isEmpty()?"Change artwork folder":"Select audiobook artwork folder",false);
        root.addView(artwork);
        artwork.setOnClickListener(v->{
            if(active==null){android.widget.Toast.makeText(this,"Select a book first to set its artwork folder",android.widget.Toast.LENGTH_LONG).show();return;}
            Intent folder=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            folder.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(folder,PICK_COVER_FOLDER);
        });
        space(root,10);
        TextView audiobooks=button(prefs.getString("audiobookFolder","").isEmpty()?"Choose Audiobooks folder":"Change Audiobooks folder",true);
        root.addView(audiobooks);
        audiobooks.setOnClickListener(v->{
            Intent folder=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            folder.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(folder,PICK_AUDIOBOOK_FOLDER);
        });
        space(root,12);
        TextView optionsBack=button("‹ Back to Options",false);
        root.addView(optionsBack);
        optionsBack.setOnClickListener(v->{section="options";render();});
        }
        if(section.equals("options")){
        {
            android.widget.CheckBox geminiDictation=new android.widget.CheckBox(this);
            geminiDictation.setText("Dictate when returning from Gemini with a book open");
            geminiDictation.setChecked(prefs.getBoolean(AssistantOverlayDiagnostics.DICTATE_AFTER_GEMINI,false));
            geminiDictation.setOnCheckedChangeListener((view,checked)->
                prefs.edit().putBoolean(AssistantOverlayDiagnostics.DICTATE_AFTER_GEMINI,checked).apply());
            root.addView(geminiDictation);
            root.addView(text("Requires Codex assistant overlay test in Android Accessibility.",14,false));
            space(root,10);
            root.addView(text("Recommended: make Codex your digital assistant. Then pressing and holding the side button (Samsung: Settings > Advanced features > Side button > Press and hold > Digital assistant) opens dictation directly, without Gemini or the accessibility service.",14,false));
            space(root,6);
            TextView assistantStatus=text(isDefaultAssistant()?"Codex is the default digital assistant.":"Codex is not the default digital assistant yet.",14,true);
            root.addView(assistantStatus);
            TextView chooseAssistant=button("Choose default digital assistant",true);
            root.addView(chooseAssistant);
            chooseAssistant.setOnClickListener(v->openAssistantSettings());
            space(root,10);
            root.addView(text("Side button shortcut: In Samsung Settings > Advanced features > Side button, set Double press to open Codex. Enable the option below, then double-press during audiobook playback to start a timestamped dictated note. Android may require unlocking first.",14,false));
            space(root,8);
            android.widget.CheckBox captureOnOpen=new android.widget.CheckBox(this);
            captureOnOpen.setText("Start dictation when opening Codex during audiobook playback (side-button shortcut)");
            captureOnOpen.setChecked(prefs.getBoolean(OPEN_TO_DICTATE,false));
            captureOnOpen.setOnCheckedChangeListener((view,checked)->
                prefs.edit().putBoolean(OPEN_TO_DICTATE,checked).apply());
            root.addView(captureOnOpen);
            space(root,10);
            android.widget.CheckBox includeWrapping=new android.widget.CheckBox(this);
            includeWrapping.setText("Include wrapping chapters and sections");
            includeWrapping.setChecked(prefs.getBoolean("includeWrapping",false));
            root.addView(includeWrapping);
            includeWrapping.setOnCheckedChangeListener((view,checked)->prefs.edit().putBoolean("includeWrapping",checked).apply());
            space(root,10);
            space(root,18);
        }
        }
        if(section.equals("notes")){
        if(active!=null&&player!=null){
            TextView addNote=button("+ Add bookmarked note",true);
            root.addView(addNote);addNote.setOnClickListener(v->startNote());space(root,16);
        }
        TextView notesHeading=text("Bookmarked notes",21,true);root.addView(notesHeading);
        space(root,10);
        int noteCount=0;
        for(int i=notes.size()-1;i>=0;i--) {
            Note n=notes.get(i);
            if(active==null || !n.bookUri.equals(active.uri))continue;
            noteCount++;
            LinearLayout noteRow=new LinearLayout(this);
            noteRow.setOrientation(LinearLayout.VERTICAL);
            noteRow.setPadding(dp(15),dp(13),dp(15),dp(13));
            noteRow.setBackground(shape(Color.WHITE,14,0xFFE0DDD8));
            String place="";
            try{place="  •  "+ReadAlongStore.describe(this,n.bookUri,n.position).label();}
            catch(Exception ignored){if(n.percent>=0)place="  •  "+(int)Math.floor(n.percent)+"%"+(n.chapter.isEmpty()?"":"  •  "+n.chapter);}
            TextView timestamp=text("BOOKMARK  •  "+format(n.position)+place,12,true);
            timestamp.setTextColor(PURPLE);noteRow.addView(timestamp);
            space(noteRow,6);
            TextView body=text(n.body,15,false);noteRow.addView(body);
            if(n.audioPath!=null&&!n.audioPath.isEmpty()){
                LinearLayout mini=new LinearLayout(this);mini.setGravity(Gravity.CENTER_VERTICAL);
                TextView listen=button("▶",false);
                listen.setContentDescription("Play or pause voice note");
                mini.addView(listen,new LinearLayout.LayoutParams(dp(64),dp(58)));
                TextView timer=text("0:00 / --:--",14,true);
                timer.setGravity(Gravity.CENTER);
                mini.addView(timer,new LinearLayout.LayoutParams(0,dp(58),1));
                TextView delete=button("Delete",false);
                delete.setTextColor(0xFFB3261E);
                mini.addView(delete,new LinearLayout.LayoutParams(dp(90),dp(58)));
                noteRow.addView(mini);
                listen.setOnClickListener(v->toggleNoteClip(n,listen,timer));
                delete.setOnClickListener(v->deleteVoiceNote(n));
                space(noteRow,8);
            }
            space(noteRow,8);
            TextView jump=button("Play from 15s before",false);
            noteRow.addView(jump);
            jump.setOnClickListener(v -> {
                seekTo(n.position-15000);
                if(player!=null&&!player.isPlaying())toggle();
            });
            root.addView(noteRow);space(root,10);
        }
        if(noteCount==0)root.addView(text(active==null?"Open an audiobook to view its notes.":"No notes for this audiobook yet.",14,false));
        space(root,18);
        }
        if(section.equals("tools")){
            root.addView(text("Last launch",21,true));
            space(root,6);
            lastLaunchDetails=text("",14,false);
            lastLaunchDetails.setTextIsSelectable(true);
            root.addView(lastLaunchDetails);
            refreshLaunchDiagnostics();
            space(root,12);
            root.addView(text("Assistant overlay test",21,true));
            root.addView(text("Enable Codex assistant overlay test in Android Accessibility. "
                +"This records the time and window class for Google and Gemini on this device.",14,false));
            space(root,8);
            TextView accessibilitySettings=button("Open Accessibility settings",false);
            root.addView(accessibilitySettings);
            accessibilitySettings.setOnClickListener(v->
                startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)));
            space(root,8);
            assistantOverlayDetails=text("",14,false);
            assistantOverlayDetails.setTextIsSelectable(true);
            root.addView(assistantOverlayDetails);
            TextView refreshOverlay=button("Refresh overlay events",false);
            root.addView(refreshOverlay);
            refreshOverlay.setOnClickListener(v->refreshLaunchDiagnostics());
            TextView clearOverlay=button("Clear overlay events",false);
            root.addView(clearOverlay);
            clearOverlay.setOnClickListener(v->{
                prefs.edit().remove(AssistantOverlayDiagnostics.HISTORY)
                    .remove(AssistantOverlayDiagnostics.HANDOFF_STATUS).apply();
                refreshLaunchDiagnostics();
            });
            refreshLaunchDiagnostics();
            space(root,12);
            TextView lifecycle=text("Player lifecycle: "+prefs.getString("playerLifecycle","not recorded"),14,true);
            root.addView(lifecycle);space(root,8);
            TextView crashTitle=text("Startup & crash diagnostics",21,true);
            root.addView(crashTitle);space(root,8);
            TextView crashReport=text(prefs.getString("lastCrashReport","No Java crash recorded yet."),12,false);
            crashReport.setTextIsSelectable(true);
            crashReport.setPadding(dp(12),dp(12),dp(12),dp(12));
            crashReport.setBackground(shape(Color.WHITE,12,0xFFE0DDD8));
            root.addView(crashReport);space(root,8);
            TextView copyCrash=button("Copy crash report",false);
            root.addView(copyCrash);
            copyCrash.setOnClickListener(v->{
                android.content.ClipboardManager clipboard=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Codex crash",prefs.getString("lastCrashReport","No Java crash recorded.")));
                android.widget.Toast.makeText(this,"Crash report copied",android.widget.Toast.LENGTH_SHORT).show();
            });
            space(root,18);
            TextView testerTitle=text("Bluetooth Button Tester",21,true);
            root.addView(testerTitle);space(root,8);
            TextView guidance=text("While parked, connect Bluetooth audio and press a steering-wheel button. Only media events Android delivers to the app can appear here. Phone answer and hang-up buttons may not emit media events.",15,false);
            root.addView(guidance);space(root,12);
            TextView result=text("Waiting for media button…",17,true);
            result.setPadding(dp(16),dp(22),dp(16),dp(22));
            result.setBackground(shape(Color.WHITE,16,0xFFE0DDD8));
            root.addView(result);
            if(buttonTestTicker!=null)handler.removeCallbacks(buttonTestTicker);
            final Runnable[] updater=new Runnable[1];
            updater[0]=()->{
                if(!section.equals("tools"))return;
                String event=PlaybackService.lastMediaButton;
                long at=PlaybackService.lastMediaButtonAt;
                result.setText(event+(at>0?"\\nReceived: "+new java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.US).format(new java.util.Date(at)):""));
                handler.postDelayed(updater[0],350);
            };
            buttonTestTicker=updater[0];
            handler.post(buttonTestTicker);
            space(root,12);
            TextView testNote=text("This tester observes Android MediaSession events. It does not intercept telephone calls or remap calling buttons. Playback may respond normally to tested media controls.",13,false);
            root.addView(testNote);
        }
        if(section.equals("options")){
        TextView updaterTitle = text("App updates",20,true); root.addView(updaterTitle);
        space(root,9);
        status=text("Checking for new versions…",14,true); root.addView(status);
        space(root,8);
        updateProgress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        updateProgress.setProgressTintList(ColorStateList.valueOf(PURPLE));
        updateProgress.setIndeterminateTintList(ColorStateList.valueOf(PURPLE));
        updateProgress.setVisibility(View.GONE);
        root.addView(updateProgress,new LinearLayout.LayoutParams(-1,dp(8)));
        space(root,8);
        updateDetails=text("",13,false);
        updateDetails.setTextColor(0xFF807D77);root.addView(updateDetails);
        space(root,10);
        installUpdate=button("Install downloaded update",true);
        installUpdate.setVisibility(View.GONE);root.addView(installUpdate);
        space(root,10);
        TextView updateButton=button("Check for updates",false); root.addView(updateButton);
        if(updater!=null)updater.onDestroy();
        updater=new UpdateManager(this,status,updateProgress,updateDetails,installUpdate);
        updateButton.setOnClickListener(v->updater.check());
        updater.check();
        }
        LinearLayout screen=new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(BG);
        screen.setOnApplyWindowInsetsListener((view,insets)->{
            view.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets;
        });
        if(isHomeSection())screen.addView(libraryHeader());
        screen.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        if(isHomeSection()&&!"nowPlaying".equals(section)&&playback!=null&&playback.player!=null)screen.addView(buildCompactPlayer());
        setContentView(screen);
        updateLibraryPlayback();
        if(section.equals("library")&&pendingLibraryScroll>=0){
            final int restoreY=pendingLibraryScroll;
            pendingLibraryScroll=-1;
            scroll.post(()->scroll.scrollTo(0,restoreY));
        }
    }
    private void startNote() {
        if(active==null||player==null||pendingBookUri!=null)return;
        pendingBookUri=active.uri;
        pendingPosition=player.getCurrentPosition();
        resumeAfterNote=player.isPlaying();
        if(resumeAfterNote){if(playback!=null)playback.pause();else player.pause();}
        updateLibraryPlayback();
        String[] choices={"Record voice note","Dictate note","Type note","Cancel"};
        new android.app.AlertDialog.Builder(this)
            .setTitle("Bookmark at "+format(pendingPosition))
            .setItems(choices,(dialog,which)->{
                if(which==0)beginRecording();
                else if(which==1)dictateNote();
                else if(which==2)typeNote("");
                else resumeAfterCapture();
            }).setOnCancelListener(d -> resumeAfterCapture()).show();
    }
    private void beginRecording(){
        if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},MIC_PERMISSION);return;
        }
        File directory=new File(getFilesDir(),"voice_notes");
        if(!directory.exists()&&!directory.mkdirs()){resumeAfterCapture();return;}
        recordingFile=new File(directory,"note_"+System.currentTimeMillis()+".m4a");
        try{
            recorder=new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setOutputFile(recordingFile.getAbsolutePath());
            recorder.prepare();recorder.start();
            recording=true;
            recordingDialog=new android.app.AlertDialog.Builder(this).setTitle("Voice bookmark")
              .setMessage("Speak your note, then tap Save note.")
              .setPositiveButton("Save note",(d,w)->finishRecording(true))
              .setNegativeButton("Discard",(d,w)->finishRecording(false))
              .setOnCancelListener(d->finishRecording(false))
              .show();
        }catch(Exception ex){
            recording=false;
            if(recorder!=null){try{recorder.release();}catch(Exception ignored){}recorder=null;}
            if(recordingFile!=null)recordingFile.delete();
            resumeAfterCapture();
            new android.app.AlertDialog.Builder(this).setMessage("Microphone unavailable: "+ex.getMessage()).setPositiveButton("OK",null).show();
        }
    }
    private void finishRecording(boolean save){
        if(!recording)return;
        recording=false;
        boolean valid=true;
        try{recorder.stop();}catch(Exception ex){valid=false;}
        try{recorder.release();}catch(Exception ignored){}
        recorder=null;
        if(recordingDialog!=null){recordingDialog.dismiss();recordingDialog=null;}
        if(save&&valid&&recordingFile!=null&&recordingFile.exists()&&recordingFile.length()>0){
            notes.add(tagged(new Note(pendingBookUri,"Voice note • tap to listen",pendingPosition,recordingFile.getAbsolutePath())));
            saveNotes();
            if(tts!=null)tts.speak("Note saved",TextToSpeech.QUEUE_FLUSH,null,"note-saved");
        }else if(recordingFile!=null)recordingFile.delete();
        resumeAfterCapture();
        render();
    }
    private void playNoteAudio(String path){
        try{
            MediaPlayer recordingPlayer=new MediaPlayer();
            recordingPlayer.setDataSource(path);
            recordingPlayer.prepare();
            recordingPlayer.setOnCompletionListener(mp->{mp.release();});
            recordingPlayer.start();
        }catch(Exception e){
            new android.app.AlertDialog.Builder(this).setMessage("Unable to play saved note: "+e.getMessage()).setPositiveButton("OK",null).show();
        }
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results){
        super.onRequestPermissionsResult(request,permissions,results);
        if(request==DICTATION_PERMISSION){
            requestingDictationPermission=false;
            if(results.length>0 && results[0]==PackageManager.PERMISSION_GRANTED){
                if(canStartVoiceNote && playback!=null) openBookmarkDictation();
            }else{
                android.widget.Toast.makeText(this,"Microphone permission is needed for dictation.",android.widget.Toast.LENGTH_LONG).show();
                resumeAfterCapture();
            }
            return;
        }
        if(request==MIC_PERMISSION){
            if(results.length>0&&results[0]==PackageManager.PERMISSION_GRANTED)beginRecording();
            else resumeAfterCapture();
        }
    }
    private void openBookmarkDictation() {
        if(dictation!=null || requestingDictationPermission || pendingBookUri==null)return;
        if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
            requestingDictationPermission=true;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},DICTATION_PERMISSION);
            return;
        }
        dictation=new BookmarkDictation(this, handler, format(pendingPosition), this::finishBookmarkDictation);
        dictation.show();
        AssistantOverlayDiagnostics.recordHandoff(this,"Dictation dialog opened from "+section);
    }

    private void finishBookmarkDictation(String transcript) {
        dictation=null;
        if(!transcript.isEmpty() && pendingBookUri!=null){
            notes.add(tagged(new Note(pendingBookUri,transcript,pendingPosition)));
            saveNotes();
            android.widget.Toast.makeText(this,"Note saved",android.widget.Toast.LENGTH_SHORT).show();
            if(tts!=null)tts.speak("Note saved",TextToSpeech.QUEUE_FLUSH,null,"note-saved");
        }
        resumeAfterCapture();
        render();
    }

    private void dictateNote() {
        Intent intent=new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_PROMPT,"Speak your audiobook note");
        try { startActivityForResult(intent,DICTATE_NOTE); }
        catch(android.content.ActivityNotFoundException ex) {
            new android.app.AlertDialog.Builder(this).setMessage("No speech recognition service is installed. Type your note instead.")
            .setPositiveButton("Type note",(d,w)->typeNote(""))
            .setNegativeButton("Cancel",(d,w)->resumeAfterCapture())
            .setOnCancelListener(d->resumeAfterCapture()).show();
        }
    }
    private void typeNote(String initial) {
        EditText input=new EditText(this);
        input.setSingleLine(false);input.setMinLines(3);
        input.setText(initial);input.setHint("Your note…");
        LinearLayout wrapper=new LinearLayout(this);
        wrapper.setPadding(dp(20),dp(8),dp(20),0);wrapper.addView(input);
        new android.app.AlertDialog.Builder(this)
            .setTitle("Save note at "+format(pendingPosition))
            .setView(wrapper)
            .setPositiveButton("Save",(d,w)->{
                String value=input.getText().toString().trim();
                if(!value.isEmpty()) {
                    notes.add(tagged(new Note(pendingBookUri,value,pendingPosition)));
                    saveNotes();
                }
                resumeAfterCapture();
                render();
            })
            .setNegativeButton("Cancel",(d,w)->resumeAfterCapture())
            .setOnCancelListener(d->resumeAfterCapture()).show();
    }
    private void resumeAfterCapture() {
        if(resumeAfterNote && player!=null && (playback==null || playback.uri!=null && playback.uri.equals(pendingBookUri))) {
            if(playback!=null)playback.play();else player.start();
            updateLibraryPlayback();
        }
        resumeAfterNote=false;
        pendingBookUri=null;
        autoSaveDictation=false;
        // Put the lock screen back over Codex once the note is saved or canceled.
        endLockScreenDictation();
    }
    /** Records the book percentage and chapter (from the synced ebook when there is one). */
    private Note tagged(Note note) {
        try {
            ReadAlongStore.Location at=ReadAlongStore.describe(this,note.bookUri,note.position);
            note.percent=at.percent;note.chapter=at.chapter;
        }catch(Exception ignored){}
        return note;
    }
    private void restoreNotes() {
        try {
            JSONArray a=new JSONArray(prefs.getString("notes","[]"));
            for(int i=0;i<a.length();i++) {
                JSONObject n=a.getJSONObject(i);
                Note note=new Note(n.getString("bookUri"),n.getString("body"),n.getInt("position"),n.optString("audioPath",""));
                note.percent=n.optDouble("percent",-1);note.chapter=n.optString("chapter","");
                notes.add(note);
            }
        }catch(Exception ignored){}
    }
    private void saveNotes() {
        JSONArray a=new JSONArray();
        for(Note n:notes) {
            JSONObject o=new JSONObject();
            try {
                o.put("bookUri",n.bookUri);o.put("body",n.body);o.put("position",n.position);o.put("audioPath",n.audioPath);
                if(n.percent>=0){o.put("percent",n.percent);o.put("chapter",n.chapter);}
            }catch(Exception ignored){}
            a.put(o);
        }
        prefs.edit().putString("notes",a.toString()).apply();
    }
    private void toggle() {
        if(player==null)return;
        if(playback!=null)playback.toggle();else if(player.isPlaying())player.pause();else player.start();
        updateLibraryPlayback();saveBooks();
    }
    private void seekTo(int requested) {
        if(player==null)return;
        int position=Math.max(0,Math.min(requested,player.getDuration()));
        if(playback!=null)playback.seek(position);else player.seekTo(position); active.position=position;saveBooks();
    }
    private void openBook(Book book) {
        active=book;
        if(playback==null) {
            new android.app.AlertDialog.Builder(this).setMessage("Player is initializing. Please try again.").setPositiveButton("OK",null).show();
            return;
        }
        try {
            startService(new Intent(this,PlaybackService.class));
            if(playback.player!=null && book.uri.equals(playback.uri)) playback.play();
            else playback.open(book.uri,book.title,book.position);
            player=playback.player;
            book.started=true;book.completed=false;book.openedAt=System.currentTimeMillis();book.duration=playback.duration();
            saveBooks();
            navigate("nowPlaying");
        }catch(Exception ex){
            new android.app.AlertDialog.Builder(this).setTitle("Unable to open audiobook").setMessage(ex.getMessage()).setPositiveButton("OK",null).show();
        }
    }
    private static String format(int millis) {
        int seconds=Math.max(0,millis/1000);
        return String.format(java.util.Locale.US,"%d:%02d:%02d",seconds/3600,(seconds/60)%60,seconds%60);
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(request==PICK_AUDIOBOOK_FOLDER){
            if(result==RESULT_OK&&data!=null&&data.getData()!=null){
                Uri folder=data.getData();
                try{
                    getContentResolver().takePersistableUriPermission(folder,Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    prefs.edit().putString("audiobookFolder",folder.toString()).apply();
                    scanAudiobookFolder(folder);
                }catch(Exception e){
                    new android.app.AlertDialog.Builder(this).setMessage("Unable to access folder: "+e.getMessage())
                        .setPositiveButton("OK",null).show();
                }
            }
            return;
        }
        if(request==PICK_COVER_FOLDER) {
            if(result==RESULT_OK&&data!=null&&data.getData()!=null&&active!=null){
                Uri folder=data.getData();
                try{getContentResolver().takePersistableUriPermission(folder,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(Exception ignored){}
                active.folderUri=folder.toString();
                Uri cover=CoverArt.find(this,folder);
                active.coverUri=cover==null?"":cover.toString();
                saveBooks();render();
                if(cover==null)new android.app.AlertDialog.Builder(this).setMessage("No JPG, PNG, or WEBP cover file found in the selected folder. Try selecting the folder containing the audiobook artwork.").setPositiveButton("OK",null).show();
            }
            return;
        }
        if(request==DICTATE_NOTE) {
            ArrayList<String> results=result==RESULT_OK && data!=null
                ? data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS) : null;
            String transcript=results==null || results.isEmpty() || results.get(0)==null
                ? "" : results.get(0).trim();
            if(result==RESULT_OK && pendingBookUri!=null){
                typeNote(transcript);
            }else{
                resumeAfterCapture();
            }
            return;
        }
        if(request!=PICK_AUDIO || result!=RESULT_OK || data==null || data.getData()==null)return;
        Uri uri=data.getData();
        try {getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(Exception ignored){}
        String title="Audiobook";
        try(Cursor c=getContentResolver().query(uri,null,null,null,null)){
            if(c!=null&&c.moveToFirst()){int index=c.getColumnIndex(OpenableColumns.DISPLAY_NAME);if(index>=0)title=c.getString(index);}
        }catch(Exception ignored){}
        for(Book b:books)if(b.uri.equals(uri.toString())){openBook(b);return;}
        Book b=new Book(uri.toString(),title,0);
        books.add(0,b);saveBooks();openBook(b);
    }
    private void scanAudiobookFolder(Uri folder){
        if(folder==null)return;
        android.app.ProgressDialog progress=new android.app.ProgressDialog(this);
        progress.setMessage("Scanning audiobook folders…");
        progress.setCancelable(false);
        progress.show();
        new Thread(()->{
            java.util.ArrayList<AudiobookFolderScanner.Found> found=null;
            Exception failure=null;
            try{found=AudiobookFolderScanner.scan(getApplicationContext(),folder);}
            catch(Exception e){failure=e;}
            final java.util.ArrayList<AudiobookFolderScanner.Found> results=found;
            final Exception error=failure;
            runOnUiThread(()->{
                if(isFinishing()||isDestroyed()){progress.dismiss();return;}
                progress.dismiss();
                if(error!=null){
                    new android.app.AlertDialog.Builder(this).setTitle("Folder scan failed")
                        .setMessage(error.getMessage()).setPositiveButton("OK",null).show();return;
                }
                java.util.HashSet<String> existing=new java.util.HashSet<>();
                for(Book b:books)existing.add(b.uri);
                int added=0;
                for(AudiobookFolderScanner.Found item:results){
                    if(existing.add(item.uri)){
                        Book book=new Book(item.uri,item.title,0);
                        book.folderUri=item.folderUri;book.coverUri=item.coverUri;
                        book.album=item.album;book.artist=item.artist;book.track=item.track;
                        books.add(book);added++;
                    }else{
                        for(Book book:books)if(book.uri.equals(item.uri)){
                            if(!item.album.isEmpty())book.album=item.album;
                            if(!item.artist.isEmpty())book.artist=item.artist;
                            if(!item.track.isEmpty())book.track=item.track;
                            if(book.coverUri.isEmpty()&&!item.coverUri.isEmpty())book.coverUri=item.coverUri;
                            break;
                        }
                    }
                }
                saveBooks();render();
                new android.app.AlertDialog.Builder(this).setTitle("Audiobooks scanned")
                    .setMessage("Found "+results.size()+" audio files. Added "+added+" new entries to your library.")
                    .setPositiveButton("OK",null).show();
            });
        }).start();
    }

    private String playbackStatus(Book b){
        if(b.completed)return "Completed";
        if(!b.started&&b.position<=0)return "Not started";
        return "Resume at "+format(b.position);
    }
    private ArrayList<LibraryEntry> libraryEntries() {
        ArrayList<LibraryEntry> entries=new ArrayList<>();
        java.util.HashSet<String> consumed=new java.util.HashSet<>();
        org.json.JSONArray custom=BookOrganizer.groups(this);
        for(int g=0;g<custom.length();g++){
            org.json.JSONObject group=custom.optJSONObject(g);if(group==null)continue;
            org.json.JSONArray members=group.optJSONArray("parts");if(members==null)continue;
            java.util.ArrayList<Book> parts=new java.util.ArrayList<>();
            for(int p=0;p<members.length();p++){
                String uri=members.optString(p);
                for(Book b:books)if(b.uri.equals(uri)){parts.add(b);consumed.add(uri);break;}
            }
            if(parts.isEmpty())continue;
            String name=group.optString("name","Custom Book");
            entries.add(new LibraryEntry("custom:"+group.optString("id",Integer.toString(g)),name,parts,group));
        }
        for(PartGrouping.Group book:BookOrganizer.automatic(this)){
            java.util.ArrayList<Book> parts=new java.util.ArrayList<>();
            for(String uri:book.uris)
                for(Book b:books)if(b.uri.equals(uri)&&!consumed.contains(uri)){parts.add(b);break;}
            if(!parts.isEmpty())entries.add(new LibraryEntry(book.key,displayTitle(book.name),parts,null));
        }
        if(sortByTitle)entries.sort((a,b)->a.name.compareToIgnoreCase(b.name));
        else entries.sort((a,b)->Long.compare(b.lastOpened(),a.lastOpened()));
        return entries;
    }

    private void showBookEntries(LinearLayout root, ArrayList<LibraryEntry> entries, boolean grid) {
        LinearLayout row=null;
        for(int i=0;i<entries.size();i++){
            LibraryEntry entry=entries.get(i);
            if(!grid){
                addBookGroup(root,entry.name,entry.parts,entry.group);
                continue;
            }
            if(i%2==0){row=new LinearLayout(this);root.addView(row);space(root,6);}
            Book book=resumePart(entry.parts);
            LinearLayout tile=card();
            tile.setGravity(Gravity.CENTER_HORIZONTAL);
            tile.addView(cover(book==null?entry.parts.get(0):book,90));
            TextView name=text(entry.name,14,true);
            name.setGravity(Gravity.CENTER);
            name.setMaxLines(2);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tile.addView(name,new LinearLayout.LayoutParams(-1,dp(44)));
            LinearLayout.LayoutParams cell=new LinearLayout.LayoutParams(0,-2,1);
            cell.setMargins(dp(3),0,dp(3),0);
            row.addView(tile,cell);
            tile.setOnClickListener(v->{if(book!=null)openBook(book);});
            if(i%2==0 && i+1==entries.size())row.addView(new View(this),new LinearLayout.LayoutParams(0,0,1));
        }
    }

    private LibraryEntry currentLibraryEntry(){
        if(playback==null||playback.uri==null)return null;
        for(LibraryEntry entry:libraryEntries()){
            for(Book book:entry.parts)if(playback.uri.equals(book.uri))return entry;
        }
        return null;
    }

    private String currentPartLabel(LibraryEntry entry){
        if(entry==null||entry.parts.size()<2)return "";
        for(int i=0;i<entry.parts.size();i++){
            if(entry.parts.get(i).uri.equals(playback.uri))return "Part "+(i+1)+" of "+entry.parts.size();
        }
        return "";
    }

    private String formatSpeed(float speed){
        return String.format(java.util.Locale.getDefault(),"%.2f",speed).replaceFirst("0$","")+"×";
    }

    private void chooseSpeed(TextView control){
        float[] speeds={0.75f,1f,1.25f,1.5f,1.75f,2f};
        String[] labels=new String[speeds.length];
        int selected=-1;
        for(int i=0;i<speeds.length;i++){
            labels[i]=formatSpeed(speeds[i]);
            if(playback.speed()==speeds[i])selected=i;
        }
        new android.app.AlertDialog.Builder(this).setTitle("Playback speed")
            .setSingleChoiceItems(labels,selected,(dialog,index)->{
                if(playback!=null&&playback.setSpeed(speeds[index]))control.setText(labels[index]);
                else android.widget.Toast.makeText(this,"Playback speed unavailable.",android.widget.Toast.LENGTH_SHORT).show();
                dialog.dismiss();
            }).setNegativeButton("Cancel",null).show();
    }

    private ArrayList<Book> upcomingParts(){
        ArrayList<Book> upcoming=new ArrayList<>();
        if(playback==null||playback.uri==null)return upcoming;
        String uri=BookOrganizer.next(this,playback.uri);
        while(uri!=null){
            Book next=null;
            for(Book book:books)if(book.uri.equals(uri)){next=book;break;}
            if(next==null||upcoming.contains(next))break;
            upcoming.add(next);
            uri=BookOrganizer.next(this,uri);
        }
        return upcoming;
    }

    private void addQueue(LinearLayout root){
        LinearLayout panel=card();
        LinearLayout heading=new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.addView(text("Up Next",21,true),new LinearLayout.LayoutParams(0,-2,1));
        TextView view=button("View queue  ›",false);
        heading.addView(view);
        view.setOnClickListener(v->showQueue());
        panel.addView(heading);
        ArrayList<Book> upcoming=upcomingParts();
        if(upcoming.isEmpty())panel.addView(text("No upcoming parts.",14,false));
        for(int i=0;i<Math.min(2,upcoming.size());i++){
            Book book=upcoming.get(i);
            addCoverRow(panel,book,book.title,book.duration>0?format(book.duration):"",42,()->openBook(book));
        }
        root.addView(panel);
    }

    private void showQueue(){
        ArrayList<Book> upcoming=upcomingParts();
        android.app.AlertDialog.Builder dialog=new android.app.AlertDialog.Builder(this).setTitle("Up Next");
        if(upcoming.isEmpty())dialog.setMessage("No upcoming parts.");
        else dialog.setItems(upcoming.stream().map(book->book.title).toArray(String[]::new),
            (d,index)->openBook(upcoming.get(index)));
        dialog.setNegativeButton("Close",null).show();
    }

    private void addCoverRow(LinearLayout panel,Book book,String title,String detail,int size,Runnable open){
        LinearLayout row=new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0,dp(6),0,dp(6));
        row.addView(cover(book,size));
        LinearLayout copy=new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setPadding(dp(12),0,dp(6),0);
        copy.addView(text(title,17,true));
        if(!detail.isEmpty())copy.addView(text(detail,14,false));
        row.addView(copy,new LinearLayout.LayoutParams(0,-2,1));
        row.addView(text("›",24,true));
        row.setOnClickListener(v->open.run());
        panel.addView(row);
    }

    private JSONObject readCollections(){
        try{return new JSONObject(prefs.getString("audiobookCollections","{}"));}
        catch(org.json.JSONException ignored){return new JSONObject();}
    }

    private ArrayList<LibraryEntry> collectionBooks(ArrayList<LibraryEntry> entries,JSONArray members){
        ArrayList<LibraryEntry> matching=new ArrayList<>();
        for(LibraryEntry entry:entries){
            if(members!=null && isMember(members,entry))matching.add(entry);
            if(members==null && entry.parts.stream().noneMatch(b->b.started||b.completed||b.position>0))matching.add(entry);
        }
        return matching;
    }

    private static boolean isMember(JSONArray members,LibraryEntry entry){
        if(BookOrganizer.indexOf(members,entry.key)>=0)return true;
        for(Book part:entry.parts)if(BookOrganizer.indexOf(members,"single:"+part.uri)>=0)return true;
        return false;
    }

    private void addCollections(LinearLayout root){
        ArrayList<LibraryEntry> entries=libraryEntries();
        JSONObject collections=readCollections();
        LinearLayout heading=new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.addView(text(openCollection==null?"Collections":openCollection,22,true),
            new LinearLayout.LayoutParams(0,-2,1));
        if(openCollection==null||collections.has(openCollection)){
            TextView edit=button(openCollection==null?"+ New Collection":"Edit",true);
            heading.addView(edit);
            edit.setOnClickListener(v->editCollection(entries,openCollection));
        }
        root.addView(heading);
        space(root,12);
        if(openCollection!=null){
            TextView back=button("‹ Collections",false);
            root.addView(back);
            back.setOnClickListener(v->{openCollection=null;render();});
            space(root,8);
            ArrayList<LibraryEntry> matching=collectionBooks(entries,collections.optJSONArray(openCollection));
            if(matching.isEmpty())root.addView(text("No audiobooks in this collection.",14,false));
            else showBookEntries(root,matching,false);
            return;
        }
        java.util.Iterator<String> names=collections.keys();
        while(names.hasNext()){
            String name=names.next();
            addCollectionCard(root,name,collectionBooks(entries,collections.optJSONArray(name)));
        }
        addCollectionCard(root,"Unread",collectionBooks(entries,null));
    }

    private void addCollectionCard(LinearLayout root,String name,ArrayList<LibraryEntry> entries){
        LinearLayout panel=card();
        addCoverRow(panel,entries.isEmpty()?null:entries.get(0).parts.get(0),name,
            entries.size()+" audiobook"+(entries.size()==1?"":"s"),60,
            ()->{openCollection=name;render();});
        root.addView(panel);
        space(root,8);
    }

    private void editCollection(ArrayList<LibraryEntry> entries,String existing){
        JSONObject collections=readCollections();
        EditText name=new EditText(this);
        name.setSingleLine(true);
        name.setHint("Collection name");
        if(existing!=null)name.setText(existing);
        JSONArray members=existing==null?null:collections.optJSONArray(existing);
        LinearLayout fields=new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(16),0,dp(16),0);
        fields.addView(name);
        ArrayList<android.widget.CheckBox> selected=new ArrayList<>();
        for(LibraryEntry entry:entries){
            android.widget.CheckBox check=new android.widget.CheckBox(this);
            check.setText(entry.name);
            check.setChecked(isMember(members,entry));
            fields.addView(check);
            selected.add(check);
        }
        ScrollView scroll=new ScrollView(this);
        scroll.addView(fields);
        android.app.AlertDialog dialog=new android.app.AlertDialog.Builder(this)
            .setTitle(existing==null?"New collection":"Edit collection").setView(scroll)
            .setPositiveButton("Save",null).setNegativeButton("Cancel",null).show();
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String label=name.getText().toString().trim();
            if(label.isEmpty()||"Unread".equalsIgnoreCase(label)||(!label.equals(existing)&&collections.has(label))){
                name.setError("Choose a unique collection name");
                return;
            }
            JSONArray chosen=new JSONArray();
            for(int i=0;i<entries.size();i++)if(selected.get(i).isChecked())chosen.put(entries.get(i).key);
            try{
                if(existing!=null&&!existing.equals(label))collections.remove(existing);
                collections.put(label,chosen);
                prefs.edit().putString("audiobookCollections",collections.toString()).apply();
                openCollection=label;
                dialog.dismiss();
                render();
            }catch(org.json.JSONException ignored){}
        });
    }

    private static final class LibraryEntry {
        final String key, name;
        final ArrayList<Book> parts;
        final JSONObject group;

        LibraryEntry(String key,String name,ArrayList<Book> parts,JSONObject group){
            this.key=key;this.name=name;this.parts=parts;this.group=group;
        }

        long lastOpened(){
            long latest=0;
            for(Book part:parts)latest=Math.max(latest,part.openedAt);
            return latest;
        }

    }

    private Book resumePart(ArrayList<Book> parts) {
        Book first=null;
        Book recent=null;
        for(Book part:parts){
            if(BookOrganizer.isWholeWrapping(this,part.uri))continue;
            if(first==null)first=part;
            if(playback!=null && part.uri.equals(playback.uri))return part;
            if(!part.completed && (part.started||part.position>0)
                    && (recent==null||part.openedAt>recent.openedAt))recent=part;
        }
        return recent==null?first:recent;
    }

    private void addBookGroup(LinearLayout root,String name,ArrayList<Book> parts,JSONObject group){
        LinearLayout panel=card();
        panel.setPadding(dp(8),dp(5),dp(4),dp(5));
        LinearLayout row=new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        Book resume=resumePart(parts);
        row.addView(cover(resume==null?parts.get(0):resume,58));
        LibraryEntry current=currentLibraryEntry();
        boolean playing=false;
        if(current!=null)for(Book part:parts)if(part.uri.equals(playback.uri))playing=true;
        if(playing)panel.setBackground(shape(0xFFF3EEF8,18,PURPLE));
        LinearLayout copy=new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setPadding(dp(12),0,dp(4),0);
        TextView title=text(name,16,true);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        copy.addView(title);
        TextView detail=text(entryDetail(parts,resume),12,false);
        detail.setTextColor(MUTED);
        detail.setSingleLine(true);
        detail.setEllipsize(android.text.TextUtils.TruncateAt.END);
        copy.addView(detail);
        if(resume!=null&&!resume.completed&&resume.position>0&&resume.duration>0){
            ProgressBar bar=progressBar(false);
            bar.setProgress((int)(1000L*resume.position/resume.duration));
            copy.addView(bar,new LinearLayout.LayoutParams(-1,dp(3)));
        }
        row.addView(copy,new LinearLayout.LayoutParams(0,-2,1));
        row.setContentDescription("Play "+name);
        row.setOnClickListener(v->{if(resume!=null)openBook(resume);});

        TextView more=control("⋮","More options for "+name,false,20);
        more.setBackground(null);
        row.addView(more,new LinearLayout.LayoutParams(dp(40),dp(48)));
        more.setOnClickListener(v->showBookDetails(name,parts,group));
        panel.addView(row);
        root.addView(panel);
        space(root,6);
    }

    /** "Author  •  Part 2 of 5  •  Resume at 0:12:00" */
    private String entryDetail(ArrayList<Book> parts,Book resume){
        Book book=resume==null?parts.get(0):resume;
        ArrayList<String> facts=new ArrayList<>();
        if(!book.artist.isEmpty())facts.add(book.artist);
        if(parts.size()>1)facts.add("Part "+(parts.indexOf(book)+1)+" of "+parts.size());
        facts.add(playbackStatus(book));
        return String.join("  •  ",facts);
    }

    private void showBookDetails(String name,ArrayList<Book> parts,JSONObject group){
        ScrollView scroll=new ScrollView(this);
        LinearLayout root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14),dp(8),dp(14),0);
        scroll.addView(root);
        android.app.AlertDialog details=new android.app.AlertDialog.Builder(this)
            .setTitle(name).setView(scroll).setNegativeButton("Close",null).create();
        if(group!=null){
            TextView edit=button("Edit Book / Arrange Parts",false);root.addView(edit);
            edit.setOnClickListener(v->{details.dismiss();editCustomBook(group);});
            TextView ungroup=button("Ungroup book (keep audio and notes)",false);
            root.addView(ungroup);
            ungroup.setOnClickListener(v->new android.app.AlertDialog.Builder(this)
                .setTitle("Ungroup "+name+"?")
                .setMessage("Parts will return to your normal library. No audio or bookmarks will be deleted.")
                .setNegativeButton("Cancel",null)
                .setPositiveButton("Ungroup",(d,w)->{
                    org.json.JSONArray all=BookOrganizer.groups(this);
                    org.json.JSONArray kept=new org.json.JSONArray();
                    for(int i=0;i<all.length();i++){
                        org.json.JSONObject item=all.optJSONObject(i);
                        if(item!=null&&!item.optString("id").equals(group.optString("id")))kept.put(item);
                    }
                    BookOrganizer.save(this,kept);details.dismiss();render();
                }).show());
        }
        for(Book part:parts){
            LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(20),dp(12),dp(12),dp(12));
            row.setBackground(shape(Color.WHITE,12,0xFFE0DDD8));
            TextView title=text(part.title,16,true);row.addView(title);
            String detailText=(part.track.isEmpty()?"":"Track "+part.track+" • ")+playbackStatus(part);
            if(BookOrganizer.isWholeWrapping(this,part.uri))detailText+=" • Wrapping (auto-skip)";
            TextView progress=text(detailText,13,false);row.addView(progress);
            root.addView(row);space(root,6);
            row.setOnClickListener(v->{details.dismiss();openBook(part);});
            TextView wrap=button("Edit wrapping: "+part.title,false);
            root.addView(wrap);
            wrap.setOnClickListener(v->{details.dismiss();editWrapping(part);});
            space(root,6);
        }
        details.show();
    }
    private void editCustomBook(org.json.JSONObject existing){
        org.json.JSONObject group=existing==null?new org.json.JSONObject():existing;
        android.widget.EditText name=new android.widget.EditText(this);
        name.setHint("Book title");name.setText(group.optString("name",""));
        LinearLayout layout=new LinearLayout(this);layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(20),dp(4),dp(20),0);
        layout.addView(name);
        java.util.ArrayList<Book> candidates=new java.util.ArrayList<>(books);
        boolean[] chosen=new boolean[candidates.size()];
        org.json.JSONArray selected=group.optJSONArray("parts");
        for(int i=0;i<candidates.size();i++)chosen[i]=BookOrganizer.indexOf(selected,candidates.get(i).uri)>=0;
        String[] labels=new String[candidates.size()];
        for(int i=0;i<candidates.size();i++)labels[i]=candidates.get(i).title+(candidates.get(i).album.isEmpty()?"":" ("+candidates.get(i).album+")");
        TextView hint=text("Choose chapters, then tap Save Book. Arrange their order afterward.",13,false);
        layout.addView(hint);
        TextView count=text("0 selected",14,true);layout.addView(count);
        Runnable recount=()->{
            int n=0;for(boolean selectedPart:chosen)if(selectedPart)n++;
            count.setText(n+" chapters selected");
        };
        recount.run();
        android.widget.ScrollView scroller=new android.widget.ScrollView(this);
        LinearLayout choices=new LinearLayout(this);choices.setOrientation(LinearLayout.VERTICAL);
        for(int i=0;i<labels.length;i++){
            final int index=i;
            android.widget.CheckBox check=new android.widget.CheckBox(this);
            check.setText(labels[i]);check.setChecked(chosen[i]);
            check.setPadding(dp(4),dp(8),dp(4),dp(8));
            check.setOnCheckedChangeListener((control,value)->{chosen[index]=value;recount.run();});
            choices.addView(check);
        }
        scroller.addView(choices);
        layout.addView(scroller,new LinearLayout.LayoutParams(-1,dp(350)));
        new android.app.AlertDialog.Builder(this).setTitle(existing==null?"Create Book":"Edit Book")
            .setView(layout)
            .setPositiveButton("Save Book",(d,w)->{
                String title=name.getText().toString().trim();
                if(title.isEmpty()){android.widget.Toast.makeText(this,"Enter a book title",android.widget.Toast.LENGTH_LONG).show();return;}
                org.json.JSONArray picked=new org.json.JSONArray();
                if(selected!=null)for(int i=0;i<selected.length();i++){
                    String uri=selected.optString(i);
                    for(int j=0;j<candidates.size();j++)if(chosen[j]&&candidates.get(j).uri.equals(uri)){picked.put(uri);chosen[j]=false;break;}
                }
                for(int i=0;i<candidates.size();i++)if(chosen[i])picked.put(candidates.get(i).uri);
                try{group.put("name",title);group.put("parts",picked);}catch(Exception ignored){}
                org.json.JSONArray groups=BookOrganizer.groups(this);
                if(existing==null)groups.put(group);
                else{
                    for(int i=0;i<groups.length();i++)if(groups.optJSONObject(i)!=null&&groups.optJSONObject(i).optString("id").equals(group.optString("id"))){try{groups.put(i,group);}catch(Exception ignored){}break;}
                }
                if(group.optString("id").isEmpty()){
                    try{group.put("id",java.util.UUID.randomUUID().toString());}catch(Exception ignored){}
                }
                BookOrganizer.save(this,groups);
                render();
                arrangeParts(group);
            }).setNegativeButton("Cancel",null).show();
    }
    private void arrangeParts(org.json.JSONObject group){
        org.json.JSONArray arr=group.optJSONArray("parts");if(arr==null)return;
        java.util.ArrayList<String> order=new java.util.ArrayList<>();
        for(int i=0;i<arr.length();i++)order.add(arr.optString(i));
        showPartOrder(group,order);
    }
    private void showPartOrder(org.json.JSONObject group,java.util.ArrayList<String> order){
        String[] labels=new String[order.size()];
        for(int i=0;i<order.size();i++){
            String title=order.get(i);
            for(Book b:books)if(b.uri.equals(order.get(i))){title=b.title;break;}
            labels[i]=(i+1)+". "+title;
        }
        new android.app.AlertDialog.Builder(this).setTitle("Arrange Parts")
            .setItems(labels,(d,index)->{
                String part=order.get(index);
                new android.app.AlertDialog.Builder(this).setTitle(labels[index])
                    .setItems(new String[]{"Move up","Move down","Mark wrapping"},(dd,choice)->{
                        if(choice==0&&index>0)java.util.Collections.swap(order,index,index-1);
                        if(choice==1&&index<order.size()-1)java.util.Collections.swap(order,index,index+1);
                        if(choice==2)for(Book b:books)if(b.uri.equals(part)){editWrapping(b);break;}
                        showPartOrder(group,order);
                    }).show();
            })
            .setPositiveButton("Save order",(d,w)->{
                org.json.JSONArray ordered=new org.json.JSONArray();
                for(String part:order)ordered.put(part);
                try{group.put("parts",ordered);}catch(Exception ignored){}
                org.json.JSONArray groups=BookOrganizer.groups(this);
                for(int i=0;i<groups.length();i++)if(group.optString("id").equals(groups.optJSONObject(i).optString("id"))){
                    try{groups.put(i,group);}catch(Exception ignored){}break;
                }
                BookOrganizer.save(this,groups);render();
            }).setNegativeButton("Done",null).show();
    }
    private void editWrapping(Book b){
        org.json.JSONObject marker=BookOrganizer.marker(this,b.uri);
        LinearLayout layout=new LinearLayout(this);layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(20),dp(4),dp(20),0);
        android.widget.CheckBox whole=new android.widget.CheckBox(this);
        whole.setText("Entire chapter is wrapping (skip automatically)");
        whole.setChecked(marker.optBoolean("whole",false));layout.addView(whole);
        TextView hint=text("Optional timed wrapping regions (seconds). Add multiple ranges separated by commas, e.g. 0-45, 3500-3560.",14,false);
        layout.addView(hint);
        android.widget.EditText ranges=new android.widget.EditText(this);
        ranges.setHint("0-45, 3500-3560");
        org.json.JSONArray existing=marker.optJSONArray("ranges");
        StringBuilder initial=new StringBuilder();
        if(existing!=null)for(int i=0;i<existing.length();i++){
            org.json.JSONArray pair=existing.optJSONArray(i);if(pair==null)continue;
            if(initial.length()>0)initial.append(", ");
            initial.append(pair.optInt(0)/1000).append("-").append(pair.optInt(1)/1000);
        }
        ranges.setText(initial.toString());layout.addView(ranges);
        new android.app.AlertDialog.Builder(this).setTitle("Wrapping • "+b.title).setView(layout)
            .setPositiveButton("Save",(d,w)->{
                org.json.JSONArray output=new org.json.JSONArray();
                for(String item:ranges.getText().toString().split(",")){
                    String[] bounds=item.trim().split("-");
                    if(bounds.length!=2)continue;
                    try{
                        int from=(int)(Double.parseDouble(bounds[0].trim())*1000);
                        int to=(int)(Double.parseDouble(bounds[1].trim())*1000);
                        if(from>=0&&to>from)output.put(new org.json.JSONArray().put(from).put(to));
                    }catch(Exception ignored){}
                }
                try{marker.put("whole",whole.isChecked());marker.put("ranges",output);}catch(Exception ignored){}
                BookOrganizer.setMarker(this,b.uri,marker);render();
            }).setNegativeButton("Cancel",null).show();
    }
    private void restoreBooks() {
        try {
            JSONArray items=new JSONArray(prefs.getString("books","[]"));
            for(int i=0;i<items.length();i++){
                JSONObject o=items.getJSONObject(i);
                Book b=new Book(o.getString("uri"),o.getString("title"),o.optInt("position",0));
                b.coverUri=o.optString("coverUri","");b.folderUri=o.optString("folderUri","");
                b.album=o.optString("album","");b.artist=o.optString("artist","");b.track=o.optString("track","");
                b.duration=o.optInt("duration");b.openedAt=o.optLong("openedAt");
                b.started=o.optBoolean("started",b.position>0);b.completed=o.optBoolean("completed",false);
                books.add(b);
            }
        }catch(Exception ignored){}
    }
    private void saveBooks() {
        // Merge rather than replace: multiple Activity instances and the playback
        // service can update the same SharedPreferences library concurrently.
        synchronized(MainActivity.class){
            JSONObject saved=new JSONObject();
            try{
                JSONArray previous=new JSONArray(prefs.getString("books","[]"));
                for(int i=0;i<previous.length();i++){
                    JSONObject item=previous.optJSONObject(i);
                    if(item!=null&&!item.optString("uri").isEmpty())saved.put(item.optString("uri"),item);
                }
                for(Book b:books){
                    JSONObject item=saved.optJSONObject(b.uri);
                    if(item==null)item=new JSONObject();
                    item.put("uri",b.uri);
                    item.put("title",b.title);
                    // Do not overwrite a more recent service position with
                    // a stale Activity snapshot of the same playing file.
                    boolean currentlyPlaying=PlaybackService.instance!=null
                        &&b.uri.equals(PlaybackService.instance.uri);
                    int position=currentlyPlaying?PlaybackService.instance.position():b.position;
                    boolean completed=item.optBoolean("completed",false)||b.completed;
                    item.put("duration",currentlyPlaying?PlaybackService.instance.duration():Math.max(b.duration,item.optInt("duration")));
                    item.put("openedAt",Math.max(b.openedAt,item.optLong("openedAt")));
                    item.put("position",completed?Math.max(position,item.optInt("position",0)):position);
                    item.put("coverUri",b.coverUri);item.put("folderUri",b.folderUri);
                    item.put("album",b.album);item.put("artist",b.artist);item.put("track",b.track);
                    item.put("started",item.optBoolean("started",false)||b.started||position>0);
                    item.put("completed",completed);
                    saved.put(b.uri,item);
                }
                JSONArray items=new JSONArray();
                java.util.Iterator<String> keys=saved.keys();
                while(keys.hasNext()){JSONObject item=saved.optJSONObject(keys.next());if(item!=null)items.put(item);}
                prefs.edit().putString("books",items.toString()).commit();
            }catch(Exception e){android.util.Log.e("AudiobookLibrary","Cannot save books",e);}
        }
    }
    private void refreshLaunchDiagnostics(){
        if(assistantOverlayDetails!=null){
            assistantOverlayDetails.setText(prefs.getString(AssistantOverlayDiagnostics.HANDOFF_STATUS,
                "No dictation handoff recorded yet.") + "\n\n"
                + prefs.getString(AssistantOverlayDiagnostics.HISTORY,
                    "No Google or Gemini window events recorded yet."));
        }
        if(lastLaunchDetails!=null){
            lastLaunchDetails.setText(prefs.getString(CodexLauncherActivity.LAST_LAUNCH,
                "No launch recorded yet. Open Codex from your home screen."));
        }
    }

    @Override protected void onResume(){super.onResume();if(prefs!=null&&section.equals("options"))render();refreshLaunchDiagnostics();if(buttonTestTicker!=null&&section.equals("tools"))handler.post(buttonTestTicker);if(updater!=null)updater.onResume();if(prefs!=null){notes.clear();restoreNotes();}}
    @Override protected void onPause(){AssistantOverlayDiagnostics.unregisterForeground(this);canStartVoiceNote=false;if(buttonTestTicker!=null)handler.removeCallbacks(buttonTestTicker);super.onPause();saveBooks();}
    @Override protected void onStop(){
        if(!isChangingConfigurations())endLockScreenDictation();
        if(dictation!=null){
            dictation.close();
            dictation=null;
            if(!isChangingConfigurations()) resumeAfterCapture();
        }
        super.onStop();
    }
    @Override protected void onDestroy(){stopNotePlayer();if(recording)finishRecording(false);if(tts!=null)tts.shutdown();if(updater!=null)updater.onDestroy();handler.removeCallbacks(ticker);if(bound)unbindService(serviceConnection);super.onDestroy();}
}
