package com.snowrun.mobile;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.SharedPreferences;
import android.app.KeyguardManager;
import android.graphics.*;
import android.hardware.HardwareBuffer;
import android.os.*;
import android.view.*;
import android.view.accessibility.*;
import android.widget.Button;
import java.util.*;

/** Local, screenshot-driven prototype. No game memory access or network access. */
public class MacroService extends AccessibilityService {
    // Timing and normalized joystick settings; calibrate in the same mobile layout.
    private static final long APPROACH_LIMIT=12000, TELEPORT_LIMIT=20000, COUNTDOWN=3000,
            RUN_LIMIT=100000, RETURN_LIMIT=35000, REWARD_WAIT=7000;
    private static final float JOY_X=.214f, JOY_Y=.72f, JOY_RADIUS=.072f;
    private static final int WIDTH=678, HEIGHT=305;
    private static final double CONF=.83;
    private final Handler h=new Handler(Looper.getMainLooper());
    private WindowManager wm; private Button overlay;
    private SharedPreferences prefs;
    // Shared with the companion activity's on/off control. Defaults to on for upgrades.
    public static final String OVERLAY_ENABLED = "overlay_enabled";
    private boolean connected = false;
    private long gestureUntil = 0;
    private final Runnable overlayMonitor = new Runnable() {
        @Override public void run() {
            if (!connected) return;
            refreshOverlay();
            if (connected) h.postDelayed(this, 500);
        }
    };
    private final Runnable captureTask = this::capture;
    // Keep a strong reference: SharedPreferences holds listeners weakly.
    private final SharedPreferences.OnSharedPreferenceChangeListener consentListener = (p, key) -> {
        if (MainActivity.CONSENT.equals(key) && !hasConsent()) {
            stop("Consent revoked");
            // Android will disconnect the service and cancel its ongoing work.
            removeOverlay();
            disableSelf();
        } else if (OVERLAY_ENABLED.equals(key)) {
            refreshOverlay();
        }
    };

    private boolean hasConsent() {
        return prefs != null && prefs.getBoolean(MainActivity.CONSENT, false);
    }

    private boolean overlayEnabled() {
        return prefs != null && prefs.getBoolean(OVERLAY_ENABLED, true);
    }

    private void removeOverlay() {
        if (wm != null && overlay != null) {
            try { wm.removeViewImmediate(overlay); } catch (RuntimeException ignored) {}
        }
        overlay = null;
    }

    // Visibility is independent of permission: switching apps stops the run, not the service.
    // Only display the controls over Roblox. Never restart gameplay automatically.
    private void refreshOverlay() {
        if (!connected) return;
        if (!hasConsent() || !overlayEnabled() || !roblox()) {
            if (active) stop("Paused");
            removeOverlay();
            return;
        }
        if (overlay != null || wm == null) return;
        Button button = new Button(this);
        button.setText("SNOW START");
        button.setTextSize(11);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(-2,-2,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.RIGHT;
        p.y = 110;
        button.setOnClickListener(v -> { if(active) stop("Stopped"); else begin(); });
        try { wm.addView(button, p); overlay = button; }
        catch (RuntimeException ignored) { /* retry on next monitor tick */ }
    }

    // Check consent and active app every time before capturing or sending input.
    private boolean permitted() {
        if (!hasConsent()) {
            stop("Consent required");
            disableSelf();
            return false;
        }
        if (!overlayEnabled() || !roblox()) {
            stop("Paused");
            return false;
        }
        return true;
    }
    private boolean active=false, busy=false; private int generation=0, errors=0, missing=0, stuck=0, searchTurn=0;
    private long since=0, nextCapture=0; private int realW,realH;
    private enum State { APPROACH, ENTER, COUNTDOWN, RUN, RETURN, REWARDS }
    private State state; private Template start, menu, running, lobby;
    private int[] previous=null; private boolean moved=false;

    @Override protected void onServiceConnected(){
        super.onServiceConnected();
        connected = false;
        h.removeCallbacks(overlayMonitor);
        stop("Reconnected");
        removeOverlay();
        if (prefs != null) prefs.unregisterOnSharedPreferenceChangeListener(consentListener);
        prefs = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE);
        prefs.registerOnSharedPreferenceChangeListener(consentListener);
        if (!hasConsent()) {
            disableSelf();
            return;
        }
        try {start=load("start"); menu=load("menu"); running=load("running"); lobby=load("lobby");} catch(Exception e){stopSelf();return;}
        wm=(WindowManager)getSystemService(WINDOW_SERVICE);
        connected = true;
        refreshOverlay();
        h.postDelayed(overlayMonitor, 500);
    }
    private boolean roblox(){
        // Fail closed: only inject gestures when the active app is Roblox.
        try {
            KeyguardManager keyguard = (KeyguardManager)getSystemService(KEYGUARD_SERVICE);
            PowerManager power = (PowerManager)getSystemService(POWER_SERVICE);
            if (keyguard == null || keyguard.isKeyguardLocked() || power == null || !power.isInteractive()) return false;
            AccessibilityNodeInfo root=getRootInActiveWindow(); if(root==null)return false;
            CharSequence pkg=root.getPackageName(); boolean yes="com.roblox.client".contentEquals(pkg==null?"":pkg); root.recycle(); return yes;
        }catch(Exception e){return false;}
    }
    private void begin(){
        if (!permitted()) return;
        if (SystemClock.elapsedRealtime() < gestureUntil) {
            if (overlay != null) overlay.setText("START • Try again");
            return;
        }
        active=true; generation++; busy=false; errors=0; missing=0; stuck=0; previous=null; moved=false;
        change(State.APPROACH); schedule(450);
    }
    private void stop(String why){active=false; generation++; busy=false; h.removeCallbacks(captureTask); previous=null; if(overlay!=null)overlay.setText("START • "+why);}
    private void change(State s){state=s; since=SystemClock.elapsedRealtime(); missing=0; if(overlay!=null)overlay.setText("STOP • "+s.name());}
    private long age(){return SystemClock.elapsedRealtime()-since;}
    private void schedule(long ms){
        if(active){h.removeCallbacks(captureTask); h.postDelayed(captureTask,ms);}
    }
    private void capture(){
        if(!active||busy)return;
        if(!permitted())return;
        long delay=nextCapture-SystemClock.elapsedRealtime(); if(delay>0){schedule(delay);return;}
        busy=true; nextCapture=SystemClock.elapsedRealtime()+360; final int ticket=generation;
        takeScreenshot(Display.DEFAULT_DISPLAY,getMainExecutor(),new TakeScreenshotCallback(){
            @Override public void onSuccess(ScreenshotResult s){
                HardwareBuffer buf=s.getHardwareBuffer(); Bitmap software=null, scaled=null;
                try{
                    if(!active||ticket!=generation)return;
                    // The foreground may have changed while Android took the screenshot.
                    // Discard the result without reading pixels unless still permitted.
                    if(!permitted())return;
                    Bitmap hw=Bitmap.wrapHardwareBuffer(buf,s.getColorSpace()); if(hw==null)throw new IllegalStateException("No bitmap");
                    realW=hw.getWidth();realH=hw.getHeight();software=hw.copy(Bitmap.Config.ARGB_8888,false); hw.recycle();
                    if(realW<=realH || Math.abs((double)realW/realH-2712.0/1220)>.17){stop("Landscape/layout");return;}
                    scaled=Bitmap.createScaledBitmap(software,WIDTH,HEIGHT,true);
                    int[] px=new int[WIDTH*HEIGHT];scaled.getPixels(px,0,WIDTH,0,0,WIDTH,HEIGHT);
                    busy=false;errors=0;step(px);
                }catch(Exception e){if(ticket==generation){busy=false;if(++errors>=4)stop("Screenshot error");else schedule(500);}}
                finally{if(scaled!=null&&scaled!=software)scaled.recycle();if(software!=null)software.recycle();buf.close();}
            }
            @Override public void onFailure(int code){if(ticket!=generation)return;busy=false;if(++errors>=5)stop("Capture "+code);else schedule(550);}
        });
    }
    private void step(int[] px){
        if(!active||!permitted())return;
        Match run=match(px,running,.55,.18,.72,.32);
        boolean inRun=run.score>=CONF;
        switch(state){
            case APPROACH:
                Match button=match(px,start,.39,.62,.62,.85), title=match(px,menu,.32,.17,.69,.34);
                if(button.score>=CONF && title.score>=.78){change(State.ENTER);tap(button.x,button.y);}
                else if(age()>APPROACH_LIMIT)stop("No Start Run");
                else if(inRun)stop("Already in arena");
                else joystick(0,1,550,false);
                break;
            case ENTER:
                if(inRun){change(State.COUNTDOWN);schedule(300);}
                else if(age()>TELEPORT_LIMIT)stop("No arena");else schedule(350);
                break;
            case COUNTDOWN:
                if(age()>=COUNTDOWN){if(!inRun){if(age()>6000)stop("Lost arena");else schedule(300);break;}change(State.RUN);previous=null;stuck=0; moved=false; schedule(50);}
                else schedule(350);break;
            case RUN:
                if(!inRun){if(++missing>=4){change(State.RETURN);schedule(500);}else schedule(350);break;}
                missing=0;
                if(age()>RUN_LIMIT){change(State.RETURN);schedule(500);break;}
                if(moved&&previous!=null){double diff=motion(px,previous);stuck=diff<4?stuck+1:0;}
                previous=px;
                if(stuck>=3){stuck=0;moved=false;joystick((searchTurn++%2==0?.7f:-.7f),.8f,750,false);break;}
                float direction=target(px);
                if(Float.isNaN(direction)){moved=false; joystick(0,0,420,true);}
                else {moved=true;joystick(direction,-1,620,false);}
                break;
            case RETURN:
                if(inRun){if(age()>RETURN_LIMIT)stop("Run did not end");else schedule(500);}
                else if(++missing>=4){change(State.REWARDS);schedule(500);}else schedule(500);break;
            case REWARDS:
                if(inRun){if(age()>RETURN_LIMIT)stop("Still in arena");else schedule(500);}
                else if(age()>=REWARD_WAIT && match(px,lobby,.49,.76,.66,.99).score>=.76){change(State.APPROACH);schedule(200);}
                else if(age()>RETURN_LIMIT)stop("Lobby not confirmed");else schedule(600);break;
        }
    }
    // Sparse normalized color correlation with a color-error penalty, limited to expected UI regions.
    private static class Template{int w,h;int[] p;Template(Bitmap b){w=b.getWidth();h=b.getHeight();p=new int[w*h];b.getPixels(p,0,w,0,0,w,h);}}
    private Template load(String name)throws Exception{try(java.io.InputStream in=getAssets().open(name+".png")){Bitmap b=BitmapFactory.decodeStream(in);Template t=new Template(b);b.recycle();return t;}}
    private static class Match{double score=-1;float x,y;}
    private Match match(int[] px,Template t,double l,double top,double r,double bottom){
        Match best=new Match();
        for(int y=(int)(top*HEIGHT);y+t.h<=(int)(bottom*HEIGHT);y++)for(int x=(int)(l*WIDTH);x+t.w<=(int)(r*WIDTH);x++){
            double sa=0,sb=0,aa=0,bb=0,ab=0,err=0;int n=0;
            for(int j=0;j<t.h;j+=2)for(int i=0;i<t.w;i+=2){int a=t.p[j*t.w+i],b=px[(y+j)*WIDTH+x+i];for(int sh=0;sh<=16;sh+=8){int u=(a>>sh)&255,v=(b>>sh)&255;sa+=u;sb+=v;aa+=u*u;bb+=v*v;ab+=u*v;err+=Math.abs(u-v);n++;}}
            double denom=Math.sqrt(Math.max(0,aa-sa*sa/n)*Math.max(0,bb-sb*sb/n));double s=denom<1?-1:(ab-sa*sb/n)/denom-err/(n*255.0)*.35;
            if(s>best.score){best.score=s;best.x=(x+t.w/2f)/WIDTH;best.y=(y+t.h/2f)/HEIGHT;}
        }return best;
    }
    // Color-based proposal only: not semantic recognition or a snowball size classifier.
    // Excludes HUD and character/pet row. Prefer nearer colorful clusters over isolated pixels.
    private float target(int[] p){
        double best=0;int bx=0;
        for(int y=91;y<181;y+=8)for(int x=70;x<608;x+=8){int count=0;
            for(int yy=y;yy<Math.min(y+16,181);yy+=2)for(int xx=x;xx<x+16;xx+=2){int c=p[yy*WIDTH+xx],r=(c>>16)&255,g=(c>>8)&255,b=c&255;int hi=Math.max(r,Math.max(g,b)),lo=Math.min(r,Math.min(g,b)); if(hi>100&&hi-lo>95&&!(r<90&&g<150&&b>r+55))count++;}
            double score=count*(.65+y/180.0)*(1.0-.25*Math.abs(x-WIDTH/2.0)/(WIDTH/2.0));if(count>=7&&score>best){best=score;bx=x+8;}}
        return best==0?Float.NaN:Math.max(-.9f,Math.min(.9f,(bx-WIDTH/2f)/(WIDTH*.27f)));
    }
    private double motion(int[] a,int[] b){long sum=0;int n=0;for(int y=92;y<180;y+=5)for(int x=75;x<600;x+=5){int c=a[y*WIDTH+x],d=b[y*WIDTH+x];for(int s=0;s<=16;s+=8){sum+=Math.abs(((c>>s)&255)-((d>>s)&255));n++;}}return (double)sum/n;}
    private void tap(float x,float y){Path p=new Path();p.moveTo(x*realW,y*realH);dispatch(p,90);}
    private void joystick(float dx,float dy,long ms,boolean camera){Path p=new Path();
        if(camera){float sign=(searchTurn++%2==0?1:-1);p.moveTo(realW*.72f,realH*.59f);p.lineTo(realW*(.72f+sign*.13f),realH*.59f);dispatch(p,ms);return;}
        float len=(float)Math.hypot(dx,dy);if(len>1){dx/=len;dy/=len;}
        float x=JOY_X*realW,y=JOY_Y*realH,r=JOY_RADIUS*realH;
        float ex=x+dx*r,ey=y+dy*r;p.moveTo(x,y);p.lineTo(ex,ey);
        // A single finite stroke replaces the previous continued touch. Small
        // movements near the endpoint approximate a joystick hold, with no
        // second gesture needed after the foreground app changes.
        float distance=(float)Math.hypot(ex-x,ey-y);
        if(distance>0 && ms>120){
            float ux=(ex-x)/distance,uy=(ey-y)/distance;
            float wiggle=Math.max(1f,Math.min(4f,distance*.06f));
            float remaining=distance*(ms-120)/120f;
            boolean inward=true;
            float pos=0;
            for(int i=0;i<512 && remaining>.01f;i++){
                float step=Math.min(wiggle,remaining);
                pos+=inward?-step:step;
                p.lineTo(ex+ux*pos,ey+uy*pos);
                remaining-=step;
                inward=!inward;
            }
        }
        dispatch(p,ms);
    }
    private void dispatch(Path p,long ms){
        if(!active||!permitted())return;final int ticket=generation;
        // A dispatched stroke is bounded and ends without any follow-up input.
        gestureUntil=SystemClock.elapsedRealtime()+ms+100;
        boolean ok=dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p,0,ms)).build(),new GestureResultCallback(){
            @Override public void onCompleted(GestureDescription g){if(active&&ticket==generation)schedule(70);}
            @Override public void onCancelled(GestureDescription g){if(active&&ticket==generation)stop("Gesture cancelled");}
        },h);if(!ok)stop("Gesture rejected");
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent e){
        if (connected) refreshOverlay();
    }
    @Override public void onInterrupt(){stop("Interrupted");}
    @Override public void onDestroy(){
        connected=false;
        h.removeCallbacks(overlayMonitor);
        stop("Disabled");
        if(prefs!=null) prefs.unregisterOnSharedPreferenceChangeListener(consentListener);
        removeOverlay();
        super.onDestroy();
    }
}
