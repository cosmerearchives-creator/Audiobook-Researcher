package com.cosmerearchives.audiobookresearcher;

import android.app.Activity;
import android.os.Bundle;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.media.MediaMetadataRetriever;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;

/** Distraction-minimized player; playback remains owned by PlaybackService. */
public class NowPlayingActivity extends Activity {
    private static final int PURPLE=0xFF7F64B7;
    private PlaybackService playback;
    private String displayedUri="";
    private TextView play,elapsed,remaining;
    private SeekBar seek;
    private boolean dragging;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Runnable ticker=new Runnable(){public void run(){refresh();handler.postDelayed(this,500);}};
    private int dp(int n){return (int)(getResources().getDisplayMetrics().density*n+.5f);}
    private GradientDrawable bg(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private TextView label(String value,int size,boolean bold){
        TextView t=new TextView(this);t.setText(value);t.setTextSize(size);t.setTextColor(Color.WHITE);
        t.setGravity(Gravity.CENTER);if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return t;
    }
    private String format(int ms){
        int s=Math.max(0,ms/1000);
        return String.format(java.util.Locale.US,"%d:%02d:%02d",s/3600,(s/60)%60,s%60);
    }
    private String coverFor(String uri){
        SharedPreferences p=getSharedPreferences("library",MODE_PRIVATE);
        try{
            JSONArray books=new JSONArray(p.getString("books","[]"));
            for(int i=0;i<books.length();i++){
                JSONObject b=books.getJSONObject(i);
                if(uri.equals(b.optString("uri")))return b.optString("coverUri","");
            }
        }catch(Exception ignored){}
        return "";
    }
    @Override public void onCreate(Bundle b){super.onCreate(b);
        getWindow().setStatusBarColor(0xFF392E51);
        getWindow().setNavigationBarColor(0xFF392E51);
        playback=PlaybackService.instance;
        if(playback==null||playback.player==null){
            android.widget.Toast.makeText(this,"No audiobook session is loaded",android.widget.Toast.LENGTH_SHORT).show();
            finish();return;
        }
        displayedUri=playback.uri;
        FrameLayout screen=new FrameLayout(this);screen.setBackgroundColor(PURPLE);
        String cover=coverFor(playback.uri);
        if(!cover.isEmpty()){
            try{
                ImageView art=new ImageView(this);art.setScaleType(ImageView.ScaleType.CENTER_CROP);
                art.setImageURI(Uri.parse(cover));
                screen.addView(art,new FrameLayout.LayoutParams(-1,-1));
                View veil=new View(this);veil.setBackgroundColor(0xA82E214A);
                screen.addView(veil,new FrameLayout.LayoutParams(-1,-1));
            }catch(Exception ignored){}
        }
        LinearLayout column=new LinearLayout(this);column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(20),dp(12),dp(20),dp(24));
        screen.addView(column,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout top=new LinearLayout(this);top.setGravity(Gravity.CENTER_VERTICAL);
        TextView menu=label("☰",31,true);menu.setContentDescription("Open navigation menu");
        top.addView(menu,new LinearLayout.LayoutParams(dp(64),dp(64)));
        menu.setOnClickListener(v->{
            final String[] items={"Read along","Media Library","Notes","Options","Tools"};
            new android.app.AlertDialog.Builder(this).setTitle("Codex")
                .setItems(items,(dialog,picked)->{
                    if(picked==0){startActivity(new Intent(this,ReadAlongActivity.class));return;}
                    int which=picked-1;
                    String section=which==0?"library":which==1?"notes":which==2?"options":"tools";
                    startActivity(new Intent(this,MainActivity.class).putExtra("section",section));
                    finish();
                }).show();
        });
        View filler=new View(this);top.addView(filler,new LinearLayout.LayoutParams(0,dp(1),1));
        ImageView readAlong=new ImageView(this);readAlong.setImageResource(R.drawable.ic_open_book);
        readAlong.setColorFilter(Color.WHITE);readAlong.setPadding(dp(14),dp(14),dp(14),dp(14));
        readAlong.setContentDescription("Read along in the ebook");
        readAlong.setOnClickListener(v->startActivity(new Intent(this,ReadAlongActivity.class)));
        top.addView(readAlong,new LinearLayout.LayoutParams(dp(64),dp(64)));
        column.addView(top);
        org.json.JSONObject customGroup=BookOrganizer.groupFor(this,playback.uri);
        String displayTitle=customGroup==null?playback.title:customGroup.optString("name",playback.title);
        TextView title=label(displayTitle,26,true);
        column.addView(title,new LinearLayout.LayoutParams(-1,dp(70)));
        TextView chapter=label(customGroup==null?"NOW PLAYING":playback.title,14,false);
        chapter.setTextColor(0xFFDCD2F6);column.addView(chapter);
        FrameLayout middle=new FrameLayout(this);
        column.addView(middle,new LinearLayout.LayoutParams(-1,0,1));
        FrameLayout coverButton=new FrameLayout(this);
        coverButton.setContentDescription("Play or pause audiobook");
        coverButton.setClickable(true);
        coverButton.setFocusable(true);
        coverButton.setOnClickListener(v->{
            PlaybackService p=PlaybackService.instance;
            if(p!=null)p.toggle();
            refresh();
        });
        // Keep a square regardless of artwork, scaled to fit both screen width
        // and the available vertical player space.
        // The artwork must itself be the hit target, not just the icon.
        // Match its bounds to the entire available square and keep the icon
        // and artwork non-clickable so touches reach the parent.
        middle.addView(coverButton,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        middle.addOnLayoutChangeListener((v,left,topEdge,right,bottom,oldLeft,oldTop,oldRight,oldBottom)->{
            int side=Math.min(right-left,bottom-topEdge);
            FrameLayout.LayoutParams size=new FrameLayout.LayoutParams(side,side,Gravity.CENTER);
            coverButton.setLayoutParams(size);
        });
        ImageView largeCover=new ImageView(this);
        largeCover.setScaleType(ImageView.ScaleType.FIT_CENTER);
        largeCover.setClickable(false);
        largeCover.setFocusable(false);
        largeCover.setAlpha(0.48f);
        boolean hasArt=false;
        if(!cover.isEmpty()){
            try{largeCover.setImageURI(Uri.parse(cover));hasArt=largeCover.getDrawable()!=null;}catch(Exception ignored){}
        }
        if(!hasArt){
            MediaMetadataRetriever mmr=new MediaMetadataRetriever();
            try{
                mmr.setDataSource(this,Uri.parse(playback.uri));
                byte[] embedded=mmr.getEmbeddedPicture();
                if(embedded!=null&&embedded.length>0){
                    largeCover.setImageBitmap(BitmapFactory.decodeByteArray(embedded,0,embedded.length));
                    hasArt=largeCover.getDrawable()!=null;
                }
            }catch(Exception ignored){}
            finally{try{mmr.release();}catch(Exception ignored){}}
        }
        if(hasArt){
            coverButton.addView(largeCover,new FrameLayout.LayoutParams(-1,-1));
        }else{
            GradientDrawable outline=new GradientDrawable();
            outline.setColor(Color.TRANSPARENT);
            outline.setStroke(dp(3),0xAADFD0F6);
            outline.setCornerRadius(dp(3));
            coverButton.setBackground(outline);
        }
        play=label(playback.isPlaying()?"❚❚":"▶",96,true);
        play.setContentDescription("Play or pause audiobook");
        play.setClickable(false);
        play.setEnabled(false);
        play.setFocusable(false);
        play.setBackground(bg(0x557F64B7,100));
        coverButton.addView(play,new FrameLayout.LayoutParams(dp(200),dp(200),Gravity.CENTER));
        LinearLayout times=new LinearLayout(this);times.setOrientation(LinearLayout.HORIZONTAL);
        elapsed=label("0:00",17,true);elapsed.setGravity(Gravity.LEFT);
        remaining=label("0:00",17,true);remaining.setGravity(Gravity.RIGHT);
        times.addView(elapsed,new LinearLayout.LayoutParams(0,dp(30),1));
        times.addView(remaining,new LinearLayout.LayoutParams(0,dp(30),1));
        column.addView(times);
        seek=new SeekBar(this);seek.setMax(Math.max(1,playback.duration()));
        seek.setProgress(playback.position());seek.setMinimumHeight(dp(50));
        column.addView(seek,new LinearLayout.LayoutParams(-1,dp(54)));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){dragging=true;}
            public void onProgressChanged(SeekBar s,int value,boolean user){if(user)elapsed.setText(format(value));}
            public void onStopTrackingTouch(SeekBar s){PlaybackService p=PlaybackService.instance;if(p!=null)p.seek(s.getProgress());dragging=false;}
        });
        LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER);
        TextView back=label("↶ 15s",33,true),forward=label("30s ↷",33,true);
        for(TextView control:new TextView[]{back,forward}){
            control.setBackground(bg(0x556C529F,22));
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,dp(100),1);
            params.setMargins(dp(4),dp(8),dp(4),0);row.addView(control,params);
        }
        back.setContentDescription("Rewind fifteen seconds");
        forward.setContentDescription("Skip forward thirty seconds");
        back.setOnClickListener(v->{PlaybackService p=PlaybackService.instance;if(p!=null)p.seek(p.position()-15000);refresh();});
        forward.setOnClickListener(v->{PlaybackService p=PlaybackService.instance;if(p!=null)p.seek(p.position()+30000);refresh();});
        column.addView(row);
        setContentView(screen);
    }
    private void refresh(){
        PlaybackService p=PlaybackService.instance;
        if(p==null||p.player==null){if(play!=null)play.setText("▶");return;}
        if(!displayedUri.equals(p.uri)){displayedUri=p.uri; /* Avoid activity recreation loops during audio transitions. */}
        if(play!=null)play.setText(p.isPlaying()?"❚❚":"▶");
        if(elapsed!=null)elapsed.setText(format(p.position()));
        if(remaining!=null)remaining.setText(format(p.duration()));
        if(seek!=null&&!dragging){seek.setMax(Math.max(1,p.duration()));seek.setProgress(p.position());}
    }
    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if(hasFocus) AssistantOverlayDiagnostics.onForegroundWindowFocused(this);
    }

    private void openGeminiDictation() {
        startActivity(new Intent(this, MainActivity.class)
            .setAction(MainActivity.ACTION_NOTE)
            .putExtra("section", "notes"));
    }

    private void noteLifecycle(String event){
        getSharedPreferences("library",MODE_PRIVATE).edit()
            .putString("playerLifecycle",event+" • "+new java.text.SimpleDateFormat("HH:mm:ss.SSS",java.util.Locale.US).format(new java.util.Date()))
            .commit();
    }
    @Override protected void onStop(){noteLifecycle("NowPlaying onStop");super.onStop();}
    @Override protected void onDestroy(){noteLifecycle("NowPlaying onDestroy; finishing="+isFinishing());super.onDestroy();}
    @Override protected void onResume(){noteLifecycle("NowPlaying onResume");super.onResume();handler.post(ticker);AssistantOverlayDiagnostics.registerForeground(this, () -> true, this::openGeminiDictation);}
    @Override protected void onPause(){AssistantOverlayDiagnostics.unregisterForeground(this);handler.removeCallbacks(ticker);super.onPause();}
}
