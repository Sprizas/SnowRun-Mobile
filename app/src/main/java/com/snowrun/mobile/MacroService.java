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

/** Snow Run V0.12: local image analysis and bounded touchscreen gestures. */
public class MacroService extends AccessibilityService {
    private static final long APPROACH_LIMIT=12000, TELEPORT_LIMIT=20000, COUNTDOWN=3000,
            RUN_LIMIT=100000, RETURN_LIMIT=35000, REWARD_WAIT=7000;
    private static final float JOY_X=.214f, JOY_Y=.72f, JOY_RADIUS=.072f;
    private static final int WIDTH=678, HEIGHT=305;
    private static final double CONF=.83;
    // Gameplay tuning: risk-aware lanes, progress watchdog and longer movement bursts.
    private static final int LANES=7, GRID_W=WIDTH/2, GRID_H=HEIGHT/2;
    private static final long TARGET_BLOCK_MS=5500, NO_GROWTH_MS=2800;
    private static final long MOVE_MS=1100, RETREAT_MS=420, TURN_MS=300, ESCAPE_MS=800;
    private static final long EARLY_STALL_MS=2600;
    private static final long MID_STALL_MS=2800;
    private static final double PRESENT_RISK=.92;
    private static final double TURN_ROUTE_GAIN=1.65;
    private static final double LOW_MOTION_THRESHOLD=2.2, MAX_LANE_RISK=.76;
    private final long[] blockedUntil=new long[LANES];
    private final byte[] mask=new byte[GRID_W*GRID_H];
    private final int[] queue=new int[GRID_W*GRID_H];
    private final Handler h=new Handler(Looper.getMainLooper());
    private WindowManager wm; private Button overlay;
    private SharedPreferences prefs;
    public static final String OVERLAY_ENABLED="overlay_enabled";
    private boolean connected=false;
    private long gestureUntil=0;
    private final Runnable overlayMonitor=new Runnable(){
        @Override public void run(){if(!connected)return;refreshOverlay();if(connected)h.postDelayed(this,500);}
    };
    private final Runnable captureTask=this::capture;
    private final SharedPreferences.OnSharedPreferenceChangeListener consentListener=(p,key)->{
        if(MainActivity.CONSENT.equals(key)&&!hasConsent()){
            stop("Consent revoked");removeOverlay();disableSelf();
        }else if(OVERLAY_ENABLED.equals(key))refreshOverlay();
    };
    private boolean hasConsent(){return prefs!=null&&prefs.getBoolean(MainActivity.CONSENT,false);}
    private boolean overlayEnabled(){return prefs!=null&&prefs.getBoolean(OVERLAY_ENABLED,true);}
    private void removeOverlay(){
        if(wm!=null&&overlay!=null){try{wm.removeViewImmediate(overlay);}catch(RuntimeException ignored){}}
        overlay=null;
    }
    private void refreshOverlay(){
        if(!connected)return;
        if(!hasConsent()||!overlayEnabled()||!roblox()){
            if(active)stop("Paused");removeOverlay();return;
        }
        if(overlay!=null||wm==null)return;
        Button button=new Button(this);button.setText("SNOW START");button.setTextSize(11);
        WindowManager.LayoutParams p=new WindowManager.LayoutParams(-2,-2,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT);
        p.gravity=Gravity.TOP|Gravity.RIGHT;p.y=110;
        button.setOnClickListener(v->{if(active)stop("Stopped");else begin();});
        try{wm.addView(button,p);overlay=button;}catch(RuntimeException ignored){}
    }
    private boolean permitted(){
        if(!hasConsent()){stop("Consent required");disableSelf();return false;}
        if(!overlayEnabled()||!roblox()){stop("Paused");return false;}
        return true;
    }
    private boolean active=false,busy=false;
    private int generation=0,errors=0,missing=0;
    private long since=0,nextCapture=0;
    private int realW,realH;
    private enum State{APPROACH,ENTER,COUNTDOWN,RUN,RETURN,REWARDS}
    private State state;
    private Template start,menu,running,lobby;
    private int[] previous=null;
    private boolean moved=false,steerValid=false;
    private int stuck=0,lastLane=-1,escapeStage=0,escapeSide=1,searchSide=1,emptyFrames=0;
    private float lastSteer=0;
    private int progressAnchor=-1,progressSamples=0,barPending=-1;
    private long lastGrowth=0,escapeGraceUntil=0;
    private int escapeCount=0;
    private long lastRouteTurn=0;
    // Native-resolution, locally matched HUD glyphs. No OCR service or new permissions.
    private int measuredSize=-1, frameSize=-1, pendingSize=-1;
    private long sizeSeenAt=0;
    // A verified increase in the HUD size makes an already safe route worth keeping.
    // Do not infer productivity from a changing camera or a progress-bar animation.
    private int paceAnchor=-1;
    private long paceAnchorAt=0, productiveUntil=0;
    private static final long PACE_WINDOW_MS=3000, PRODUCTIVE_HOLD_MS=1800;
    private static final int PACE_MIN_GAIN=20;
    private boolean productive(long now){return sizeFresh(now)&&now<productiveUntil;}
    private void updatePace(int size,long now){
        if(paceAnchor<0||now-paceAnchorAt>PACE_WINDOW_MS){paceAnchor=size;paceAnchorAt=now;return;}
        if(size-paceAnchor>=PACE_MIN_GAIN){
            // Never use an apparent one-frame OCR jump as evidence of a good route.
            if(now-paceAnchorAt>=650){productiveUntil=now+PRODUCTIVE_HOLD_MS;}
            paceAnchor=size;paceAnchorAt=now;
        }
    }
    private static final long SIZE_FRESH_MS=3200;
    private static final int OCR_W=195, OCR_H=26;
    private static final double OPEN_RISK=.36;
    private void resetNavigation(){
        previous=null;moved=false;steerValid=false;stuck=0;lastLane=-1;
        escapeStage=0;escapeSide=1;searchSide=1;emptyFrames=0;lastSteer=0;
        progressAnchor=-1;progressSamples=0;barPending=-1;lastGrowth=SystemClock.elapsedRealtime();
        escapeGraceUntil=0;escapeCount=0;lastRouteTurn=0; measuredSize=frameSize=pendingSize=-1; sizeSeenAt=0; paceAnchor=-1; paceAnchorAt=productiveUntil=0; Arrays.fill(blockedUntil,0L);
    }
    @Override protected void onServiceConnected(){
        super.onServiceConnected();connected=false;h.removeCallbacks(overlayMonitor);
        stop("Reconnected");removeOverlay();
        if(prefs!=null)prefs.unregisterOnSharedPreferenceChangeListener(consentListener);
        prefs=getSharedPreferences(MainActivity.PREFS,MODE_PRIVATE);
        prefs.registerOnSharedPreferenceChangeListener(consentListener);
        if(!hasConsent()){disableSelf();return;}
        try{start=load("start");menu=load("menu");running=load("running");lobby=load("lobby");}
        catch(Exception e){stopSelf();return;}
        wm=(WindowManager)getSystemService(WINDOW_SERVICE);connected=true;
        refreshOverlay();h.postDelayed(overlayMonitor,500);
    }
    private boolean roblox(){
        try{
            KeyguardManager keyguard=(KeyguardManager)getSystemService(KEYGUARD_SERVICE);
            PowerManager power=(PowerManager)getSystemService(POWER_SERVICE);
            if(keyguard==null||keyguard.isKeyguardLocked()||power==null||!power.isInteractive())return false;
            AccessibilityNodeInfo root=getRootInActiveWindow();if(root==null)return false;
            CharSequence pkg=root.getPackageName();boolean yes="com.roblox.client".contentEquals(pkg==null?"":pkg);
            root.recycle();return yes;
        }catch(Exception e){return false;}
    }
    private void begin(){
        if(!permitted())return;
        if(SystemClock.elapsedRealtime()<gestureUntil){if(overlay!=null)overlay.setText("START • Try again");return;}
        active=true;generation++;busy=false;errors=0;missing=0;resetNavigation();
        change(State.APPROACH);schedule(450);
    }
    private void stop(String why){active=false;generation++;busy=false;h.removeCallbacks(captureTask);previous=null;if(overlay!=null)overlay.setText("START • "+why);}
    private void change(State s){state=s;since=SystemClock.elapsedRealtime();missing=0;if(overlay!=null)overlay.setText("STOP • "+s.name());}
    private long age(){return SystemClock.elapsedRealtime()-since;}
    private void schedule(long ms){if(active){h.removeCallbacks(captureTask);h.postDelayed(captureTask,ms);}}
    private void capture(){
        if(!active||busy||!permitted())return;
        long delay=nextCapture-SystemClock.elapsedRealtime();if(delay>0){schedule(delay);return;}
        busy=true;nextCapture=SystemClock.elapsedRealtime()+360;final int ticket=generation;
        takeScreenshot(Display.DEFAULT_DISPLAY,getMainExecutor(),new TakeScreenshotCallback(){
            @Override public void onSuccess(ScreenshotResult s){
                HardwareBuffer buf=s.getHardwareBuffer();Bitmap software=null,scaled=null;
                try{
                    if(!active||ticket!=generation||!permitted())return;
                    Bitmap hw=Bitmap.wrapHardwareBuffer(buf,s.getColorSpace());if(hw==null)throw new IllegalStateException("No bitmap");
                    realW=hw.getWidth();realH=hw.getHeight();software=hw.copy(Bitmap.Config.ARGB_8888,false);hw.recycle();
                    if(realW<=realH||Math.abs((double)realW/realH-2712.0/1220)>.17){stop("Landscape/layout");return;}
                    scaled=Bitmap.createScaledBitmap(software,WIDTH,HEIGHT,true);
                    int[] px=new int[WIDTH*HEIGHT];scaled.getPixels(px,0,WIDTH,0,0,WIDTH,HEIGHT);
                    frameSize=state==State.RUN?readSize(software):-1;
                    busy=false;errors=0;step(px);
                }catch(Exception e){if(ticket==generation){busy=false;if(++errors>=4)stop("Screenshot error");else schedule(500);}}
                finally{if(scaled!=null&&scaled!=software)scaled.recycle();if(software!=null)software.recycle();buf.close();}
            }
            @Override public void onFailure(int code){if(ticket!=generation)return;busy=false;if(++errors>=5)stop("Capture "+code);else schedule(550);}
        });
    }
    // Entry, countdown, completion, rewards and repeat logic preserved from V0.5.
    private void step(int[] px){
        if(!active||!permitted())return;
        Match run=match(px,running,.55,.18,.72,.32);boolean inRun=run.score>=CONF;
        switch(state){
            case APPROACH:
                Match button=match(px,start,.39,.62,.62,.85),title=match(px,menu,.32,.17,.69,.34);
                if(button.score>=CONF&&title.score>=.78){change(State.ENTER);tap(button.x,button.y);}
                else if(age()>APPROACH_LIMIT)stop("No Start Run");
                else if(inRun)stop("Already in arena");else joystick(0,1,550);break;
            case ENTER:
                if(inRun){change(State.COUNTDOWN);schedule(300);}
                else if(age()>TELEPORT_LIMIT)stop("No arena");else schedule(350);break;
            case COUNTDOWN:
                if(age()>=COUNTDOWN){if(!inRun){if(age()>6000)stop("Lost arena");else schedule(300);break;}
                    change(State.RUN);resetNavigation();schedule(50);}else schedule(350);break;
            case RUN:
                if(!inRun){previous=null;moved=false;stuck=0;if(++missing>=4){change(State.RETURN);schedule(500);}else schedule(350);break;}
                missing=0;if(age()>RUN_LIMIT){change(State.RETURN);schedule(500);break;}
                navigate(px);break;
            case RETURN:
                if(inRun){if(age()>RETURN_LIMIT)stop("Run did not end");else schedule(500);}
                else if(++missing>=4){change(State.REWARDS);schedule(500);}else schedule(500);break;
            case REWARDS:
                if(inRun){if(age()>RETURN_LIMIT)stop("Still in arena");else schedule(500);}
                else if(age()>=REWARD_WAIT&&match(px,lobby,.49,.76,.66,.99).score>=.76){change(State.APPROACH);schedule(200);}
                else if(age()>RETURN_LIMIT)stop("Lobby not confirmed");else schedule(600);break;
        }
    }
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

    // ------------------- V0.11 navigation -------------------
    private static class Target{final int lane;final float direction;final double score;Target(int l,float d,double s){lane=l;direction=d;score=s;}}
    private static class Scene{final double[] risk=new double[LANES],loot=new double[LANES],weighted=new double[LANES],far=new double[LANES],near=new double[LANES];final int[] count=new int[LANES],farCount=new int[LANES];}
    private static int laneFor(float d){return Math.max(0,Math.min(LANES-1,Math.round((d+1)*(LANES-1)/2f)));}
    private static float laneDirection(int lane){return lane*2f/(LANES-1)-1f;}
    private static float directionFor(int x){return Math.max(-1f,Math.min(1f,(x-WIDTH/2f)/(WIDTH*.37f)));}
    private static int r(int c){return(c>>16)&255;}private static int g(int c){return(c>>8)&255;}private static int b(int c){return c&255;}
    private static boolean cyan(int c){int r=r(c),g=g(c),b=b(c);return g>140&&b>150&&g-r>28&&b-r>35&&Math.abs(b-g)<85;}
    // Font masks (12 x 16) learned from the supplied video, not from game memory.
    private static final String GLYPH_CHARS="Size:cm0123456789";
    private static final String[][] GLYPH_HEX={
        {"fff0000000000000707feffef80fc03fe03f00ffffffe0e0",
         "0f03fe7feffcf04f00fc07f81fe03f00f60f7ffffeffc0e0",
         "fff0000000000000707feffef80fc03fe03f00f7ffffe0e0",
         "0f03fe7feffcf04f00fc07f81fe03f00f60f7ffffeffc1f0",
         "0f03fe7feffcf04f00fc07f83fe03f00f60f7ffffe7fc1f0",
         "0f03fe7feffcf04f00fc07f81fe07f00f60f7ffffe7fc1f0",
         "fff0000000000000f03feffcf04fc07f807f00f7ffffe1e0",
         "0f03fe7feffcf04f00fc07f81fe03f00f60f7ffffeffc0f0",
         "ffb0000000000000607feffef80fc03fe03f00f7ffffe0e0",
         "0703fe7feffef80f80fc07fc3fe03f00f60f7ffffeffc0e0",
         "0703fe7feffef80f80fc07fc1fe03f00f60f7ffffeffc0e0",
         "0703fe7feffef80f80fc07fc3fe03f00f40f7ffffeffc0e0",
         "0703fe7feffef80f80fc07fc3fe03f00f60f7ffffe7fc0e0",
         "0703fe7feffef80f80fc07fc3fe03f00f60f7ffffe7fc060",
         "7ff0000000000000707feffef80fc03fe03f01f7ffffe0e0",
         "0f03fe7feffcf04f00fc07f81fe07f00f60f7ffffeffc1f0"},
        {"3ffffffff07c0003ff3ff3ff3ff3ff3ff3ff3ff3ff3ff3ff",
         "3fcffffff3e0000fffffffffffffffffffffffffffffffff",
         "fff0000003fcffffff3e0fffffffffffffffffffffffffff",
         "ffcffffff3e0000fffffffffffffffffffffffffffffffff",
         "3fcffffff0600003ff3ff3ff3ff3ff3ff3ff3ff3ff3ff3ff",
         "3fcffffff07c0003ff3ff3ff3ff3ff3ff3ff3ff3ff3ff3ff",
         "3ffffffff0600003ff3ff3ff3ff3ff3ff3ff3ff3ff3ff3ff",
         "3ffffffff07c0003ff3ff3fffff3ff3ff3ff3ff3ff3ff3ff",
         "3ffffffff0600003fffff3fffff3ff3ff3ff3ff3ff3ff3ff"},
        {"fff000000000000000000ffffffffe1f81f83f0fe0ffffff",
         "7ff7ff7ff7ff07e07c0f81f81f81f03e07e0ffffffffffff",
         "fff000000000000000000ffffff0fe1f81f03f0fe0ffffff",
         "7ff7ff7ff7ff07e07c0f80f80f81f03e07e0ffffffffffff",
         "fff0000000000000000007ff7ff07e07c0f81f07e0ffffff",
         "fff000000000000000000ffffff0fe1f81f83f0fe0ffffff",
         "ffffffffffff3fe0fc1f81f81f83f07e0fe0ffffffffffff",
         "ffffffffffff0fe0fc1f81f01f03e07e0fe0ffffffffffff",
         "ffefffffffff1fe0fc1f81f01f03f07e0fe0ffffffffffff",
         "ffffffffffff8fe0fc0f81f01f03f07e0fe0ffeffeffcff8",
         "ffffffffffff0fe0fc0f81f81f83f07e0fe0ffffffffffff",
         "fff000000000000000000ffffff3fe1f81f83f0fe0ffffff",
         "fff0000000000000000007ff7ff67e0780f01f07e27fffff",
         "7ff7ff7ff7ff0fe07c0f80f80f81f03e07e0ffffffffffff",
         "ffffffffffff1fe0fc1f81f81f83f07e0fe0ffffffffffff"},
        {"fff0000000000000000000703fc79efffffff007f83fc070",
         "0603fc7fe7fefdff0fffffffffff80f80ffc7fe7fe1fe070",
         "fff0000000000000000000603fc79efffffff007f83fc070",
         "0603fc7fe7fef9ff0fffffffffff80f80ffc7fe7fe1fe030",
         "fff0000000000000000000603fcfdff0fffff80ffc7fe070",
         "0603fc7fe7fef9ff8fffffffffff80f80ffc7fe7fe1fe070",
         "0601f83fc3fc79e70effffffffff007007f83fc3fc1fc070",
         "0701f83fc3fc79e70effffffffff007007f83fc3fc1fc070",
         "0601f81f83fc79e70e70e7ffffff00f00700008004004004",
         "0701f83fc3fc79e70efffffffff7007007f83fc3fc1fc070"},
        {"fff0000000000000000000f0ffffff0f00000f0ffffff0f0",
         "0f03fcfffffffff3fc0f00000000f03fcfffffffff3fc0f0",
         "0f0ffcfffffffff3fc0f00000000f03fcfffffffff3fc0f0",
         "fff0000000000000000000f03fcfff3fc0000f0ffffff0f0",
         "0030000000000000000000f03fcfff3fc0000f0ffffff0f0",
         "0f0ffcfffffffff3fc0f00000000f0ffcfffffffff3fc0f0",
         "fff0000000000000000000f0ffffff0f0000030ffffff030",
         "0f00000000000000000000f0ffffff0f00000f0ffffff0f0",
         "0f03fcffffffffc3fc0f00000000f03fcfffffffff3fc0f0"},
        {"fff0000000000000000000303fe7fff80f80f807ff3fe030",
         "fff0000000000000000000301fc7fff8cf80f807ff7fe070",
         "fff0000000000000000000707ffffff00f00f00fff7ff070",
         "0301fe3ff3ff7ff7cef80f80f80f807ce7ff3ff3ff1fe030",
         "0301fc7fe7fe7fff8cf80f80f80f80f8c7ff7fe7fe1fc070",
         "fff0000000000000000000301fc7fff8cf80f807ff7fe030",
         "fff0000000000000000000603fcffff8cf00f00fff7fe060",
         "0301fe3ff3ff7ff7cef80f80f80f807c67ff3ff3ff1fe030",
         "fff0000000000000000000707ff7fff00f00f007ff3ff070",
         "0301fc3fe3fe7ff78cf80f80f80f8078c7ff3fe3fe1fc060",
         "0701fe3ff3ff7fff86f00f00f00f00f867ff7ff7ff1fe030",
         "0701fe7ff7ff7fff86f80f00f00f80f867ff3ff3ff1fe030",
         "0301fc3fe3fe7ff78cf80f80f80f8078c7ff3fe3fe1fc030",
         "0301fc3fe3fe7fff8cf80f80f80f8078c7ff3fe3fe1fc060",
         "fff0000000000000000000607fe7fff80f00f807fe7fe060",
         "fff0000000000000000000707ff7fff00f00f00fff7ff070",
         "fff0000000000000000000703fcffff8cf00f80fff7fe070",
         "0301fc3fe3fe7fff8cf80f80f80f80f8c7ff3fe3fe1fc030"},
        {"fff000000000000000000c84ffeffec67c67c67c67c67c67",
         "fff000000000000000000e84feefffef7e67e67e67e67e67",
         "fff000000000000000000cc4ffefffe63e63e63e63e63e63",
         "fff000000000000000000c84ffefffe77c63c63c63c63c63",
         "c84feeffeffeffeef7ee7e67e67e67e67e67e67e67e67e67",
         "e84feeffeffefffef7e77e67e67e67e67e67e67e67e67e67",
         "fff000000000000000000c84feeffeef7e67e67e67e67e67",
         "c84fdeffeffefffef7c67c63c63c63c63c63c63c63c63c63",
         "fff000000000000000000c84ffffffc63c63c63c63c63c63",
         "7ff000000000000000000c84ffefffe67c67c67c67c67c63",
         "c84fdeffeffeffeee7c67c67c67c67c67c67c67c67c67c67",
         "c84fdeffeffeffee67e67c67c67c67c67c67c67c67c67c67",
         "c84fdeffeffefffe77e67c67c67c67c67c63c67c67c67c63",
         "fff000000000000000000c84ffefffe63e63e63e63e63e63",
         "fff000000000000000000c84fdefffe77c63c63c63c63c63"},
        {"fff0000000000000607fe7fef9ff0ff0ff0ff9f7fe7fe060",
         "0f01f83fc7fef9ff0ff0ff0ff0ff0ff0ff9f7fe3fc1f80e0",
         "0401f87fc7fef9ff9ff0ff0ff0ff0ff1ff9f7fe3fc3f8060",
         "0603f87fe7fef9ff9ff0ff0ff0ff0ff9ff9f7fe7fe3f8060"},
        {"ffffffffffff0ff0ff0ff0ff0ff0ff0ff0ff0ff0ff0ff0ff",
         "fff000000000000fffffffff0ff0ff0ff0ff0ff0ff0ff0ff",
         "ffffffffffff07f07f07f07f07f07f07f07f07f07f07f07f"},
        {"3ff0000000000000e07fcfff61f01f03e0f81f0fffffffff",
         "0e07fcffefff61f01f01f03e07c0f81f07e0ffffffffffff",
         "fff0000000000000607feffe01e03e07c0f81e07ff7ff7ff",
         "03c0000000000000c0ffcffe01e03e0fc1f83f0fffffffff"},
        {"7ff7fe7ff7fe03c0780fc0ff0ff01f01f61f7ffffeffc0e0",
         "fff000000000000ffeffeffe0780fc0fe01f01fffeffe0c0",
         "ffe7fe7fe7fc0780f00fc0fe0fe01f01f63e7feffcff80c0",
         "ffe7fe7fe7fc0780f00fc0fe0fe01f01f63f7feffcff80c0",
         "7fe7fe7fe7fc0780f00fc0fe0fe01f01f63e7feffcff80e0",
         "fff000000000000ffeffeffe0f81fc1ff01f01ffffffe1e0"},
        {"fff0000000000000780781e01e03c07bcfffffffff03c03c",
         "fff00000000000003c0f00f03c03c079c7ffffffff01c01c",
         "bff0000000000000780f01e03c03c073cfffffffff03c03c",
         "03c0780700f01e03c03c03dc79c7fffffffffff01c01c01c",
         "0780f00f01e03c03c03c07bc73cffffffffffff03c03c03c",
         "0380780f00e01e03c03c03dc79cffffffffffff03c03c01c",
         "fff0000000000000780f01e03c03c07bcfffffffff03c03c"},
        {"fff0000000000003fe3fe3fe7e07fc7ff01f01f7feffe0e0",
         "7fe7fe7fe7fe7807e07fc7fe7ff01f01f63fffeffeff80c0",
         "fff0000000000003fe3fe3fe7f07fc7ff01f01f7feffe0e0",
         "fff00000000000073e7fe7feff07fcfff01f01fffeffe1e0",
         "7fe7fe7fe7fe7807e07fc7fe7fe03f01f43effeffcff81c0"},
        {"0381ff1fe3fe7c07987fcffefdff8ff8778f7df3fe1fc070",
         "fff0000000000000381fe7fc780ffcffef0ff0f7fe3fe070",
         "0381fe3fe7fcfc0fb0ffcffeffff9ff9ff8ffcf7fe3fc060"},
        {"fffffffffffff3ff3e03e03e03c07c0780f80f00f01e01e0",
         "fffffffffffff1ff3e03e03e03c03c0780780f00f00f01e0",
         "ffeffffffffff3ff3e03e03c03c0780780780f00f01e01e0",
         "dffffffffffff1ff3e03e03e03c03c0780780f00f00e01e0"},
        {"fff0000000000000f03fcf9ef1e7fe3fcf0ff0ff9f7fe0f0",
         "0f03fc7fe79e70f79e7fe3fc7fef0ff0ff0ff9f7fe1fc0f0",
         "0f03f87fc79e71e71e7fc3fc7fef1ef0ff0ff9e7fe3fc0e0",
         "fff0000000000000e03f8fbef1e7fc7fcf1ee0ffbeffe0e0"},
        {"fff0000000000000e03f8fbef0efff7ff00f01e7fc7f81c0",
         "fff0000000000000e07fc7bef0f7ff3ff00f00e3fc7f81c0",
         "3ef0000000000000e07fc7bef0e7ff3ff00e01e3fc7f8180"}
    };
    private static final int[][][] GLYPHS=decodeGlyphs();
    private static int[][][] decodeGlyphs(){
        int[][][] result=new int[GLYPH_HEX.length][][];
        for(int i=0;i<GLYPH_HEX.length;i++){
            result[i]=new int[GLYPH_HEX[i].length][16];
            for(int j=0;j<GLYPH_HEX[i].length;j++)for(int y=0;y<16;y++)
                result[i][j][y]=Integer.parseInt(GLYPH_HEX[i][j].substring(3*y,3*y+3),16);
        }
        return result;
    }
    private int readSize(Bitmap source){
        // Crop only the visible Size: ... cm label. Reject unsupported layout changes.
        int x=Math.round(source.getWidth()*1260f/2712), y=Math.round(source.getHeight()*296f/1220);
        int right=Math.round(source.getWidth()*1455f/2712), bottom=Math.round(source.getHeight()*322f/1220);
        if(x<0||y<0||right>source.getWidth()||bottom>source.getHeight()||right<=x||bottom<=y)return -1;
        Bitmap crop=null, normalized=null;
        try{
            crop=Bitmap.createBitmap(source,x,y,right-x,bottom-y);
            normalized=Bitmap.createScaledBitmap(crop,OCR_W,OCR_H,true);
            int[] p=new int[OCR_W*OCR_H]; normalized.getPixels(p,0,OCR_W,0,0,OCR_W,OCR_H);
            return readSizePixels(p);
        }catch(RuntimeException e){return -1;}
        finally{if(normalized!=null&&normalized!=crop&&normalized!=source)normalized.recycle();
            if(crop!=null&&crop!=source)crop.recycle();}
    }
    // Read white glyph interiors against the outlined HUD font. Ambiguous or occluded labels are rejected.
    private static int readSizePixels(int[] p){
        if(p.length!=OCR_W*OCR_H)return -1;
        boolean[] white=new boolean[p.length];int[] col=new int[OCR_W];
        for(int y=0;y<OCR_H;y++)for(int x=0;x<OCR_W;x++){
            int c=p[y*OCR_W+x];if(r(c)>220&&g(c)>220&&b(c)>220){white[y*OCR_W+x]=true;col[x]++;}
        }
        ArrayList<int[]> masks=new ArrayList<>();
        for(int x=0;x<OCR_W;){
            if(col[x]<=1){x++;continue;}
            int lo=x;while(x<OCR_W&&col[x]>1)x++;int hi=x;
            int top=OCR_H,bot=-1;
            for(int yy=0;yy<OCR_H;yy++)for(int xx=lo;xx<hi;xx++)if(white[yy*OCR_W+xx]){top=Math.min(top,yy);bot=Math.max(bot,yy);}
            if(bot<top)return -1;
            int[] glyph=new int[16];
            for(int yy=0;yy<16;yy++)for(int xx=0;xx<12;xx++){
                int sy=top+Math.min(bot-top,(int)((yy+.5)*(bot-top+1)/16));
                int sx=lo+Math.min(hi-lo-1,(int)((xx+.5)*(hi-lo)/12));
                if(white[sy*OCR_W+sx])glyph[yy]|=1<<(11-xx);
            }
            masks.add(glyph);if(masks.size()>11)return -1;
        }
        int n=masks.size();if(n<8||n>11)return -1;int value=0;
        for(int i=0;i<n;i++){
            int start=i<5?i:i>=n-2?5+i-(n-2):7, end=i<5||i>=n-2?start+1:17;
            int best=193,second=193,winner=-1;
            for(int ch=start;ch<end;ch++){
                int distance=193;
                for(int[] template:GLYPHS[ch]){int err=0;for(int y=0;y<16;y++)err+=Integer.bitCount(template[y]^masks.get(i)[y]);distance=Math.min(distance,err);}
                if(distance<best){second=best;best=distance;winner=ch;}else second=Math.min(second,distance);
            }
            if(best>46||winner<0||(end-start>1&&second-best<5))return -1;
            if(i>=5&&i<n-2)value=value*10+winner-7;
        }
        return value;
    }
    private boolean sizeFresh(long now){return measuredSize>=0&&now-sizeSeenAt<=SIZE_FRESH_MS;}
    private void updateSize(long now){
        if(frameSize<0)return;
        // Ignore small backwards OCR errors; require confirmation for unusually large jumps.
        if(measuredSize>=0&&frameSize<measuredSize)return;
        if(measuredSize>=0&&frameSize>measuredSize+35+Math.min(10,(now-sizeSeenAt)/1000)*28){
            if(pendingSize<0||Math.abs(frameSize-pendingSize)>25){pendingSize=frameSize;return;}
        }
        pendingSize=-1;
        if(measuredSize<0||frameSize>measuredSize){lastGrowth=now;escapeCount=0;}
        measuredSize=frameSize;sizeSeenAt=now;updatePace(frameSize,now);
    }
    private double growthStage(long elapsed){
        long now=SystemClock.elapsedRealtime();
        if(sizeFresh(now))return Math.min(1.0,measuredSize/650.0);
        // Never rely on OCR alone. Use conservative elapsed-time estimate when unreadable.
        return Math.min(1.0,elapsed/105000.0);
    }

    /** HUD fill is a progress proxy, not a centimeter reading. Level-up resets count as progress. */
    private int progressFill(int[] p){
        int[] counts=new int[7];int row=0;
        for(int y=74;y<=80;y++){int n=0;for(int x=276;x<=400;x++)if(cyan(p[y*WIDTH+x]))n++;counts[row++]=n;}
        Arrays.sort(counts);
        // If a combo overlay hides the bar or colors are inconsistent, ignore that sample.
        if(counts[5]-counts[1]>45)return -1;
        return counts[3];
    }
    private void updateProgress(int[] p,long now){
        updateSize(now);
        // Treat bar changes as secondary evidence even when OCR repeats an old value.
        // Require two consistent samples to reduce false progress from combo overlays.
        int q=progressFill(p);
        if(q<0){barPending=-1;return;}
        progressSamples++;
        if(progressAnchor<0){progressAnchor=q;barPending=-1;lastGrowth=now;return;}
        boolean advance=q-progressAnchor>=3 || (progressAnchor>=75 && q<=35);
        if(advance){
            if(barPending>=0 && Math.abs(q-barPending)<=18){
                progressAnchor=q;barPending=-1;
                // A changing bar can be an animation or combo overlay. Do not
                // mask a stall if the current centimeter label is readable.
                if(!sizeFresh(now)){lastGrowth=now;escapeCount=0;}
            }else barPending=q;
        }else barPending=-1;
    }

    /** Low-contrast, cool snow mound candidate. The contrast against nearby
     * bright ground is essential: plain snow, UI white and flat cliffs are not targets.
     * This is a visual approximation, not an actual object or size classification. */
    private boolean paleSnow(int[] p,int x,int y){
        int c=p[y*WIDTH+x],rr=r(c),gg=g(c),bb=b(c);
        if(rr<208||rr>238||gg<222||gg>248||bb<230||bb>252||gg<rr||bb<gg||bb-rr>26)return false;
        int bright=0, total=0;
        for(int dy=-10;dy<=10;dy+=10)for(int dx=-10;dx<=10;dx+=10){
            if(dx==0&&dy==0)continue;
            int q=p[(y+dy)*WIDTH+x+dx];total++;
            if(r(q)>=239&&g(q)>=246&&b(q)>=250&&r(q)-rr>=5)bright++;
        }
        return total==8&&bright>=3;
    }
    private int objectColor(int c){
        int r=r(c),g=g(c),b=b(c),hi=Math.max(r,Math.max(g,b)),lo=Math.min(r,Math.min(g,b));
        if(hi<105)return 0;if(cyan(c))return 2;if(hi-lo<74)return 0;
        if(r>g+28&&r>b+28)return 1;if(g>r+22&&g>b+18)return 3;
        if(b>g+25&&r>g+15)return 4;if(r>150&&g>120&&b<Math.min(r,g)-50)return 5;
        if(hi-lo>95&&b>r+35)return 2;return 0;
    }
    private static boolean wallColor(int c){int r=r(c),g=g(c),b=b(c);return r<184&&g<209&&b>r+9&&b-g<75&&Math.max(r,Math.max(g,b))-Math.min(r,Math.min(g,b))<100;}
    private static boolean trunkColor(int c){
        int r=r(c),g=g(c),b=b(c);
        return r>=65&&r<=205&&r-g>=28&&g<r*.73&&b<g*.85&&g>=20;
    }
    /**
     * The giant decorative purple presents are a recurring boundary landmark.
     * Recognize tall, broad magenta panels by column support even when the
     * timer/score interrupts their visible outline. Ignore the lower ball area.
     * This deliberately does not classify small purple collectibles as obstacles.
     */
    private static boolean presentPurple(int c){
        int rr=r(c),gg=g(c),bb=b(c);
        return rr>=100&&bb>=145&&gg<115&&rr-gg>=55&&bb-gg>=80;
    }
    private void markGiantPresents(int[] p,Scene scene){
        int[] votes=new int[WIDTH],tops=new int[WIDTH],bottoms=new int[WIDTH];
        Arrays.fill(tops,HEIGHT);
        for(int x=12;x<WIDTH-12;x+=2){
            for(int y=4;y<=140;y+=2){
                if(y<48&&((x>=42&&x<=205)||x>600))continue;
                if(y>=56&&y<=86&&x>=260&&x<=451)continue;
                if(presentPurple(p[y*WIDTH+x])){
                    votes[x]++;tops[x]=Math.min(tops[x],y);bottoms[x]=y;
                }
            }
        }
        // A ribbon can split one large panel into two. Allow a short gap.
        for(int x=12;x<WIDTH-12;){
            if(votes[x]<10){x+=2;continue;}
            int left=x,right=x,top=HEIGHT,bottom=0,columns=0,pixels=0,gap=0;
            while(x<WIDTH-12&&gap<=12){
                if(votes[x]>=10){
                    right=x;top=Math.min(top,tops[x]);bottom=Math.max(bottom,bottoms[x]);
                    columns++;pixels+=votes[x];gap=0;
                }else gap+=2;
                x+=2;
            }
            int width=right-left+2, height=bottom-top+2;
            if(width<32||height<43||columns<13||pixels<250||bottom<80)continue;
            double hazard=bottom>=92?PRESENT_RISK:.70;
            int lo=laneFor(directionFor(left-12)),hi=laneFor(directionFor(right+12));
            for(int lane=lo;lane<=hi;lane++)scene.risk[lane]=Math.max(scene.risk[lane],hazard);
            if(lo>0)scene.risk[lo-1]=Math.max(scene.risk[lo-1],hazard*.60);
            if(hi+1<LANES)scene.risk[hi+1]=Math.max(scene.risk[hi+1],hazard*.60);
        }
    }

    /** Estimate wall risk and detect large colorful structures BEFORE cropping the target area. */
    private Scene analyze(int[] p,long elapsed){
        Scene s=new Scene();Arrays.fill(mask,(byte)0);
        double growth=growthStage(elapsed);
        // Large scenery must be recognized at its full visible extent, including above the HUD.
        // Merge all saturated colors here so a present and its ribbon are one obstacle.
        for(int gy=0;gy<=95;gy++)for(int gx=0;gx<GRID_W;gx++){
            int x=gx*2,y=gy*2;
            if(y<48&&((x>=42&&x<=205)||x>600))continue; // top UI
            if(y>=56&&y<=86&&x>=260&&x<=451)continue; // timer and score
            if(y>142&&Math.abs(x-WIDTH*.5)<(45+50*growth))continue; // ball
            if(objectColor(p[y*WIDTH+x])!=0)mask[gy*GRID_W+gx]=1;
        }
        // Large connected scenery: strong risk across occupied lanes. Do not reward its lower fragments.
        for(int idx=0;idx<mask.length;idx++){
            if(mask[idx]==0)continue;int head=0,tail=0;queue[tail++]=idx;mask[idx]=0;
            int minX=GRID_W,maxX=0,minY=GRID_H,maxY=0;
            while(head<tail){int j=queue[head++],x=j%GRID_W,y=j/GRID_W;
                minX=Math.min(minX,x);maxX=Math.max(maxX,x);minY=Math.min(minY,y);maxY=Math.max(maxY,y);
                if(x>0&&mask[j-1]!=0){mask[j-1]=0;queue[tail++]=j-1;}
                if(x+1<GRID_W&&mask[j+1]!=0){mask[j+1]=0;queue[tail++]=j+1;}
                if(y>0&&mask[j-GRID_W]!=0){mask[j-GRID_W]=0;queue[tail++]=j-GRID_W;}
                if(y+1<GRID_H&&mask[j+GRID_W]!=0){mask[j+GRID_W]=0;queue[tail++]=j+GRID_W;}
            }
            int w=(maxX-minX+1)*2,h=(maxY-minY+1)*2;
            if(maxY*2<90||minY*2>130)continue;
            if((h>=57&&tail>=55)||(w>=68&&tail>=130)||(h>=40&&w>=40&&tail>=240)){
                int left=laneFor(directionFor(minX*2)),right=laneFor(directionFor(maxX*2));
                // Distant scenery must not completely ban an otherwise productive lane.
                double hazard=maxY*2>=146?.96:maxY*2>=115?.78:.35;
                for(int l=left;l<=right;l++)s.risk[l]=Math.max(s.risk[l],hazard);
            }
        }
        markGiantPresents(p,s);
        // Broad grey/blue cliff faces: use ground-facing band and upper reference band.
        for(int l=0;l<LANES;l++){
            int x=Math.round(WIDTH*.5f+laneDirection(l)*WIDTH*.37f);int n=0,walls=0;
            for(int yy=100;yy<159;yy+=3)for(int xx=Math.max(0,x-34);xx<Math.min(WIDTH,x+35);xx+=3){
                if(yy>137&&Math.abs(xx-WIDTH*.5)<45+50*growth)continue;
                n++;if(wallColor(p[yy*WIDTH+xx]))walls++;
            }
            double ratio=n==0?0:(double)walls/n;
            // Weight wall-like pixels near the ground more heavily than distant cliffs.
            int close=0,closeN=0;
            for(int yy=145;yy<=190;yy+=3)for(int xx=Math.max(0,x-23);xx<Math.min(WIDTH,x+24);xx+=3){
                if(Math.abs(xx-WIDTH*.5)<45+42*growth)continue;
                if(yy>174&&(xx<185||xx>530))continue;
                closeN++;if(wallColor(p[yy*WIDTH+xx]))close++;
            }
            double closeRatio=closeN==0?0:(double)close/closeN;
            double hazard=Math.max(ratio*1.12,closeRatio*1.50);
            // Tall nearby tree trunks are immovable. Require vertical continuity to
            // avoid penalizing small gingerbread collectibles of a similar color.
            int bands=0;double strongest=0;
            for(int y0=87;y0<159;y0+=18){
                int total=0,brown=0;
                for(int yy=y0;yy<y0+18;yy+=3)for(int xx=Math.max(0,x-28);xx<Math.min(WIDTH,x+29);xx+=3){
                    if(yy>137&&Math.abs(xx-WIDTH*.5)<35+40*growth)continue;
                    total++;if(trunkColor(p[yy*WIDTH+xx]))brown++;
                }
                double f=total==0?0:(double)brown/total;
                if(f>.30)bands++;strongest=Math.max(strongest,f);
            }
            if(bands>=3&&strongest>.50)hazard=Math.max(hazard,.94);
            s.risk[l]=Math.max(s.risk[l],Math.min(.95,hazard));
        }
        // New object pass, including low-saturation cyan ice, excludes pet row and attached objects.
        Arrays.fill(mask,(byte)0);double selfRx=42+36*growth,selfRy=28+27*growth;
        for(int gy=43;gy<=94;gy++)for(int gx=19;gx<GRID_W-19;gx++){
            int x=gx*2,y=gy*2;double ux=(x-WIDTH*.5)/selfRx,uy=(y-177)/selfRy;
            if(ux*ux+uy*uy<1)continue;
            // Attached objects and collection particles cover more of the middle
            // of the screen as the ball grows. Ignore the near-central strip.
            if(growth>.25&&y>153-22*growth&&Math.abs(x-WIDTH*.5)<30+29*growth)continue;
            if(y>=174&&(x<185||x>530))continue;
            int color=objectColor(p[y*WIDTH+x]);
            if(color==0&&growth<.62&&y>=94&&y<=180&&paleSnow(p,x,y))color=6;
            if(color!=0)mask[gy*GRID_W+gx]=(byte)color;
        }
        for(int idx=0;idx<mask.length;idx++){
            int color=mask[idx];if(color==0)continue;
            int head=0,tail=0;queue[tail++]=idx;mask[idx]=0;
            int minX=GRID_W,maxX=0,minY=GRID_H,maxY=0,sumX=0,sumY=0;
            while(head<tail){int j=queue[head++],x=j%GRID_W,y=j/GRID_W;
                minX=Math.min(minX,x);maxX=Math.max(maxX,x);minY=Math.min(minY,y);maxY=Math.max(maxY,y);sumX+=x;sumY+=y;
                if(x>0&&mask[j-1]==color){mask[j-1]=0;queue[tail++]=j-1;}
                if(x+1<GRID_W&&mask[j+1]==color){mask[j+1]=0;queue[tail++]=j+1;}
                if(y>0&&mask[j-GRID_W]==color){mask[j-GRID_W]=0;queue[tail++]=j-GRID_W;}
                if(y+1<GRID_H&&mask[j+GRID_W]==color){mask[j+GRID_W]=0;queue[tail++]=j+GRID_W;}
            }
            if(tail<3)continue;
            int w=(maxX-minX+1)*2,h=(maxY-minY+1)*2,x=sumX*2/tail,y=sumY*2/tail;
            double limit=24+44*growth;
            if(w>limit*1.45||h>limit*1.45||tail>480+400*growth)continue;
            double density=(double)tail/((maxX-minX+1)*(maxY-minY+1));if(density<.13)continue;
            // Pale snow candidates must be compact, not large terrain shadows or long borders.
            if(color==6&&(tail<4||tail>115||w>29||h>29||w>h*3||h>w*3||density<.25))continue;
            float d=directionFor(x);int lane=laneFor(d);if(s.risk[lane]>=MAX_LANE_RISK)continue;
            double near=.70+1.10*Math.max(0,Math.min(1,(y-92)/112.0));
            double penalty=1/(1+Math.max(0,Math.max(w,h)/limit-.55)*1.6);
            double quality=Math.min(4.8,Math.sqrt(tail))*near*penalty*(h>w*2.7?.65:1);
            // Early collection favors small candy/gifts; ice becomes attractive later.
            if(color==2)quality*=growth<.22?.70:growth>.55?1.55:1.28;
            if(growth<.33&&Math.max(w,h)<=14)quality*=1.45;
            if(color==6)quality*=growth<.20?1.35:growth<.42?.80:.40;
            // Avoid overwhelming the score with one large multicolored object.
            s.loot[lane]+=quality;s.weighted[lane]+=quality*d;
            s.count[lane]++;
            if(y<138){s.far[lane]+=quality;s.farCount[lane]++;}else s.near[lane]+=quality;
        }
        return s;
    }
    /** Score forward collection corridors. Counts help a group of distinct
     * smaller candidates outrank a single bright object. They are still visual
     * components, not guaranteed separate collectible objects. */
    private double routeScore(Scene s,int lane,long now){
        if(blockedUntil[lane]>now||s.risk[lane]>=MAX_LANE_RISK||s.loot[lane]<1.1)return 0;
        double score=(.92*Math.min(s.near[lane],15)+1.08*Math.min(s.far[lane],22)
                +.70*Math.min(s.farCount[lane],12)+.28*Math.min(s.count[lane],16))
                *Math.pow(1-s.risk[lane],1.65);
        for(int j=Math.max(0,lane-1);j<=Math.min(LANES-1,lane+1);j++){
            if(j==lane||s.risk[j]>=MAX_LANE_RISK||blockedUntil[j]>now)continue;
            score+=.19*Math.min(s.far[j]+.5*s.near[j],16)*(1-s.risk[j])*(1-s.risk[lane]);
        }
        float d=(float)(s.weighted[lane]/s.loot[lane]);
        score*=1-.30*Math.abs(d);
        if(steerValid&&Math.abs(d-lastSteer)<.32f)score*=1.13;
        // Small preference for continuing a proven safe direction. Risk limits
        // and blocked lanes are checked above, so progress never overrides safety.
        if(productive(now)&&s.risk[lane]<.36){
            if(steerValid&&Math.abs(d-lastSteer)<.33f)score*=1.25;
            if(Math.abs(d)<.35f)score*=1.12;
        }
        return score;
    }
    private Target chooseTarget(Scene s,long now){
        Target best=null;
        for(int lane=0;lane<LANES;lane++){
            double score=routeScore(s,lane,now);
            if(score<=0)continue;
            float d=(float)(s.weighted[lane]/s.loot[lane]);
            if(best==null||score>best.score)best=new Target(lane,d,score);
        }return best;
    }
    /** Turn to face a clearly more productive side rather than strafing along a wall.
     * Require multiple distant candidates and a meaningful score advantage. */
    private boolean shouldTurn(Scene s,Target t,long now){
        if(t==null||Math.abs(t.direction)<.65f||now-lastRouteTurn<3000)return false;
        int center=LANES/2;
        double ahead=Math.max(routeScore(s,center,now),Math.max(routeScore(s,center-1,now),routeScore(s,center+1,now)));
        double gain=productive(now)&&s.risk[center]<.48?2.45:TURN_ROUTE_GAIN;
        return s.risk[t.lane]<.48&&s.farCount[t.lane]>=3&&t.score>Math.max(7,ahead*gain);
    }
    private double sideValue(Scene s,int side){
        double score=0;
        for(int i=0;i<LANES;i++){
            if((side<0&&i>=LANES/2)||(side>0&&i<=LANES/2))continue;
            score+=(1-s.risk[i])*(.75+Math.min(s.loot[i],18)/5.0);
        }return score;
    }
    private int openSide(Scene s){
        double left=sideValue(s,-1),right=sideValue(s,1);
        if(Math.abs(left-right)<.20)return -escapeSide;
        return left>right?-1:1;
    }
    private void navigate(int[] px){
        long now=SystemClock.elapsedRealtime();updateProgress(px,now);
        if(moved&&previous!=null)stuck=motion(px,previous)<LOW_MOTION_THRESHOLD?stuck+1:0;else stuck=0;
        previous=px;
        Scene scene=analyze(px,age());
        Target target=chooseTarget(scene,now);
        if(escapeStage==1){
            // Retreated. Turn into the side with more open ground and loot.
            escapeStage=2;moved=false;
            cameraSweep(escapeSide,TURN_MS,escapeCount>=2?.29f:.22f);return;
        }
        if(escapeStage==2){
            escapeStage=0;Arrays.fill(blockedUntil,0L);steerValid=false;stuck=0;
            target=chooseTarget(scene,now);
            // A turn changes lane coordinates. Reassess; don't force forward into a wall.
            if(target!=null){lastLane=target.lane;lastSteer=target.direction;steerValid=true;moved=true;
                joystick(target.direction,-.90f,ESCAPE_MS);}
            else if(scene.risk[LANES/2]<OPEN_RISK){lastLane=LANES/2;moved=true;joystick(0,-1,ESCAPE_MS);}
            else{moved=false;cameraSweep(escapeSide,TURN_MS,.20f);}
            lastGrowth=now;escapeGraceUntil=now+800;return;
        }
        // Proactively turn toward a safe, populated side when the forward
        // direction is occupied by a large obstacle. Avoid waiting for contact.
        int center=LANES/2;
        if(now>=escapeGraceUntil&&now-lastRouteTurn>=2000
                &&scene.risk[center]>=.78&&target!=null
                &&Math.abs(target.direction)>=.30f&&scene.risk[target.lane]<.48){
            escapeSide=target.direction<0?-1:1;
            lastRouteTurn=now;escapeStage=2;steerValid=false;moved=false;stuck=0;
            cameraSweep(escapeSide,TURN_MS,.22f);return;
        }
        double growth=growthStage(age());
        long stallLimit=growth<.20?EARLY_STALL_MS:growth<.62?MID_STALL_MS:2600;
        boolean stalled=progressSamples>=3&&now-lastGrowth>=stallLimit;
        boolean blocked=lastLane>=0&&scene.risk[lastLane]>=.90;
        boolean nearHazard=blocked&&now-lastGrowth>=1250;
        // Do not continue pushing a high-risk direction merely because another target exists.
        if(now>=escapeGraceUntil&&(stuck>=2||stalled||nearHazard||(blocked&&target==null))){
            if(lastLane>=0)blockedUntil[lastLane]=now+TARGET_BLOCK_MS;
            escapeCount++; productiveUntil=0; paceAnchor=-1;
            int side=openSide(scene);
            // Repeated failed escapes: alternate instead of oscillating at a wall.
            escapeSide=escapeCount>=2?-escapeSide:side;
            boolean retreat=stuck>=2||nearHazard||scene.risk[LANES/2]>=.82;
            moved=false;steerValid=false;stuck=0;emptyFrames=0;
            // Low growth alone does not mean a physical collision. Skip the
            // backwards stroke when there is no evidence of an obstruction.
            if(!retreat){escapeStage=2;lastRouteTurn=now;cameraSweep(escapeSide,TURN_MS,.22f);return;}
            escapeStage=1;joystick(escapeSide*.65f,.85f,RETREAT_MS);return;
        }
        if(target==null){
            moved=false;steerValid=false;emptyFrames++;
            if(emptyFrames==1||emptyFrames%4==0)searchSide=openSide(scene);
            // Keep gathering while the forward path is visibly open. Limit blind exploration.
            if(emptyFrames%2==1&&scene.risk[LANES/2]<OPEN_RISK&&blockedUntil[LANES/2]<=now
                    &&(emptyFrames==1||now-lastGrowth<1600)){
                moved=true;lastLane=LANES/2;joystick(0,-1,620);return;
            }
            cameraSweep(searchSide,TURN_MS,.19f);return;
        }
        emptyFrames=0;
        if(age()<83000&&shouldTurn(scene,target,now)){
            lastRouteTurn=now;steerValid=false;moved=false;stuck=0;
            // The camera turn changes the screen-relative lane coordinates.
            Arrays.fill(blockedUntil,0L);
            cameraSweep(target.direction<0?-1:1,260,.14f);return;
        }
        float d=target.direction;
        if(steerValid&&Math.abs(d-lastSteer)<.35f){float smooth=.75f*d+.25f*lastSteer;
            if(scene.risk[laneFor(smooth)]<MAX_LANE_RISK&&blockedUntil[laneFor(smooth)]<=now)d=smooth;}
        lastLane=laneFor(d);lastSteer=d;steerValid=true;moved=true;
        // Near a wall, steer away laterally rather than repeatedly driving into it.
        if(scene.risk[LANES/2]>=.78&&Math.abs(d)>.45f){joystick(d<0?-1f:1f,-.15f,570);return;}
        // Commit longer only on a centered, low-risk, loot-rich route. Turn more
        // frequently on uncertain routes, and use short pulses near the boundary.
        long duration=movementDuration(scene.risk[lastLane],d,target.score,productive(now));
        joystick(d,Math.abs(d)>.70f?-.70f:-1f,duration);
    }
    /** Reduce release/reacquire overhead on ordinary safe routes. Preserve the
     * V0.11 maximum gesture duration and short corrections near obstacles. */
    private static long movementDuration(double risk,float d,double score,boolean productive){
        if(risk<OPEN_RISK&&Math.abs(d)<.55f&&score>=4)return MOVE_MS;
        if(risk<.48&&Math.abs(d)<.75f&&score>=3)return productive?1050:900;
        if(risk<.58&&Math.abs(d)<.85f)return 740;
        return 500;
    }
    private double motion(int[] a,int[] b){
        double[] changes=new double[8];int index=0;
        for(int y0:new int[]{99,140})for(int x0:new int[]{65,165,435,535}){long sum=0;int n=0;
            for(int y=y0;y<y0+35;y+=4)for(int x=x0;x<x0+70;x+=4){int c=a[y*WIDTH+x],d=b[y*WIDTH+x];for(int sh=0;sh<=16;sh+=8){sum+=Math.abs(((c>>sh)&255)-((d>>sh)&255));n++;}}
            changes[index++]=(double)sum/n;
        }Arrays.sort(changes);return(changes[3]+changes[4]+changes[5])/3;
    }
    private void cameraSweep(int direction,long ms,float fraction){
        // Keep both swipe endpoints on-screen and away from edge navigation.
        float end=Math.max(.36f,Math.min(.94f,.66f+direction*fraction));
        Path p=new Path();p.moveTo(realW*.66f,realH*.59f);p.lineTo(realW*end,realH*.59f);dispatch(p,ms);
    }
    private void tap(float x,float y){Path p=new Path();p.moveTo(x*realW,y*realH);dispatch(p,90);}
    private void joystick(float dx,float dy,long ms){
        Path p=new Path();float len=(float)Math.hypot(dx,dy);if(len>1){dx/=len;dy/=len;}
        float x=JOY_X*realW,y=JOY_Y*realH,r=JOY_RADIUS*realH,ex=x+dx*r,ey=y+dy*r;p.moveTo(x,y);p.lineTo(ex,ey);
        // Preserve V0.4's finite, non-continuing joystick stroke; no input is held indefinitely.
        float distance=(float)Math.hypot(ex-x,ey-y);
        if(distance>0&&ms>120){float ux=(ex-x)/distance,uy=(ey-y)/distance;
            float wiggle=Math.max(1f,Math.min(4f,distance*.06f)),remaining=distance*(ms-120)/120f,pos=0;boolean inward=true;
            for(int i=0;i<512&&remaining>.01f;i++){float step=Math.min(wiggle,remaining);pos+=inward?-step:step;p.lineTo(ex+ux*pos,ey+uy*pos);remaining-=step;inward=!inward;}
        }dispatch(p,ms);
    }
    private void dispatch(Path p,long ms){
        if(!active||!permitted())return;final int ticket=generation;gestureUntil=SystemClock.elapsedRealtime()+ms+100;
        boolean ok=dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p,0,ms)).build(),new GestureResultCallback(){
            @Override public void onCompleted(GestureDescription g){if(active&&ticket==generation)schedule(70);}
            @Override public void onCancelled(GestureDescription g){if(active&&ticket==generation)stop("Gesture cancelled");}
        },h);if(!ok)stop("Gesture rejected");
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent e){if(connected)refreshOverlay();}
    @Override public void onInterrupt(){stop("Interrupted");}
    @Override public void onDestroy(){connected=false;h.removeCallbacks(overlayMonitor);stop("Disabled");if(prefs!=null)prefs.unregisterOnSharedPreferenceChangeListener(consentListener);removeOverlay();super.onDestroy();}
}
