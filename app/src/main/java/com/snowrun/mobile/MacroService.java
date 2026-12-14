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

/** Snow Run V0.7: local image analysis and bounded touchscreen gestures. */
public class MacroService extends AccessibilityService {
    private static final long APPROACH_LIMIT=12000, TELEPORT_LIMIT=20000, COUNTDOWN=3000,
            RUN_LIMIT=100000, RETURN_LIMIT=35000, REWARD_WAIT=7000;
    private static final float JOY_X=.214f, JOY_Y=.72f, JOY_RADIUS=.072f;
    private static final int WIDTH=678, HEIGHT=305;
    private static final double CONF=.83;
    // Gameplay tuning: risk-aware lanes, progress watchdog and longer movement bursts.
    private static final int LANES=7, GRID_W=WIDTH/2, GRID_H=HEIGHT/2;
    private static final long TARGET_BLOCK_MS=5500, NO_GROWTH_MS=2800;
    private static final long MOVE_MS=950, RETREAT_MS=420, TURN_MS=300, ESCAPE_MS=800;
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
    private int progressAnchor=-1,progressSamples=0;
    private long lastGrowth=0,escapeGraceUntil=0;
    private int escapeCount=0;
    private static final double OPEN_RISK=.36;
    private void resetNavigation(){
        previous=null;moved=false;steerValid=false;stuck=0;lastLane=-1;
        escapeStage=0;escapeSide=1;searchSide=1;emptyFrames=0;lastSteer=0;
        progressAnchor=-1;progressSamples=0;lastGrowth=SystemClock.elapsedRealtime();
        escapeGraceUntil=0;escapeCount=0;Arrays.fill(blockedUntil,0L);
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

    // ------------------- V0.7 navigation -------------------
    private static class Target{final int lane;final float direction;final double score;Target(int l,float d,double s){lane=l;direction=d;score=s;}}
    private static class Scene{final double[] risk=new double[LANES],loot=new double[LANES],weighted=new double[LANES],far=new double[LANES],near=new double[LANES];}
    private static int laneFor(float d){return Math.max(0,Math.min(LANES-1,Math.round((d+1)*(LANES-1)/2f)));}
    private static float laneDirection(int lane){return lane*2f/(LANES-1)-1f;}
    private static float directionFor(int x){return Math.max(-1f,Math.min(1f,(x-WIDTH/2f)/(WIDTH*.37f)));}
    private static int r(int c){return(c>>16)&255;}private static int g(int c){return(c>>8)&255;}private static int b(int c){return c&255;}
    private static boolean cyan(int c){int r=r(c),g=g(c),b=b(c);return g>140&&b>150&&g-r>28&&b-r>35&&Math.abs(b-g)<85;}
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
        int q=progressFill(p);
        if(q<0)return;
        if(progressAnchor<0){progressAnchor=q;lastGrowth=now;progressSamples=1;return;}
        progressSamples++;
        // A genuine fill increase, or a substantial bar reset after leveling.
        // Small negative changes can be caused by text/particle occlusion.
        if(q-progressAnchor>=4 || (progressAnchor>=75 && q<=35)){
            progressAnchor=q;lastGrowth=now;escapeCount=0;
        }
    }
    private int objectColor(int c){
        int r=r(c),g=g(c),b=b(c),hi=Math.max(r,Math.max(g,b)),lo=Math.min(r,Math.min(g,b));
        if(hi<105)return 0;if(cyan(c))return 2;if(hi-lo<74)return 0;
        if(r>g+28&&r>b+28)return 1;if(g>r+22&&g>b+18)return 3;
        if(b>g+25&&r>g+15)return 4;if(r>150&&g>120&&b<Math.min(r,g)-50)return 5;
        if(hi-lo>95&&b>r+35)return 2;return 0;
    }
    private static boolean wallColor(int c){int r=r(c),g=g(c),b=b(c);return r<184&&g<209&&b>r+9&&b-g<75&&Math.max(r,Math.max(g,b))-Math.min(r,Math.min(g,b))<100;}
    /** Estimate wall risk and detect large colorful structures BEFORE cropping the target area. */
    private Scene analyze(int[] p,long elapsed){
        Scene s=new Scene();Arrays.fill(mask,(byte)0);
        double growth=Math.min(1.0,elapsed/90000.0);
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
            s.risk[l]=Math.max(s.risk[l],Math.min(.95,hazard));
        }
        // New object pass, including low-saturation cyan ice, excludes pet row and attached objects.
        Arrays.fill(mask,(byte)0);double selfRx=42+36*growth,selfRy=28+27*growth;
        for(int gy=46;gy<=102;gy++)for(int gx=19;gx<GRID_W-19;gx++){
            int x=gx*2,y=gy*2;double ux=(x-WIDTH*.5)/selfRx,uy=(y-177)/selfRy;
            if(ux*ux+uy*uy<1)continue;
            if(y>=174&&(x<185||x>530))continue;
            int color=objectColor(p[y*WIDTH+x]);if(color!=0)mask[gy*GRID_W+gx]=(byte)color;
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
            double limit=22+37*growth;
            if(w>limit*1.45||h>limit*1.45||tail>480+400*growth)continue;
            double density=(double)tail/((maxX-minX+1)*(maxY-minY+1));if(density<.13)continue;
            float d=directionFor(x);int lane=laneFor(d);if(s.risk[lane]>=MAX_LANE_RISK)continue;
            double near=.70+1.10*Math.max(0,Math.min(1,(y-92)/112.0));
            double penalty=1/(1+Math.max(0,Math.max(w,h)/limit-.55)*1.6);
            double quality=Math.min(4.8,Math.sqrt(tail))*near*penalty*(h>w*2.7?.65:1);
            // Early collection favors small candy/gifts; ice becomes attractive later.
            if(color==2)quality*=growth<.22?.72:1.28;
            if(growth<.33&&Math.max(w,h)<=12)quality*=1.35;
            // Avoid overwhelming the score with one large multicolored object.
            s.loot[lane]+=quality;s.weighted[lane]+=quality*d;
            if(y<138)s.far[lane]+=quality;else s.near[lane]+=quality;
        }
        return s;
    }
    /** Score a collection corridor, not merely the brightest individual target. */
    private Target chooseTarget(Scene s,long now){
        Target best=null;
        for(int lane=0;lane<LANES;lane++){
            if(blockedUntil[lane]>now||s.risk[lane]>=MAX_LANE_RISK||s.loot[lane]<1.1)continue;
            float d=(float)(s.weighted[lane]/s.loot[lane]);
            double score=(Math.min(s.near[lane],17)+.76*Math.min(s.far[lane],19))*(1-.88*s.risk[lane]);
            // Nearby lanes with more small objects make a useful sustained route.
            for(int j=Math.max(0,lane-1);j<=Math.min(LANES-1,lane+1);j++){
                if(j!=lane&&s.risk[j]<MAX_LANE_RISK&&blockedUntil[j]<=now)
                    score+=.20*Math.min(s.loot[j],13)*(1-s.risk[j]);
            }
            score*=1-.20*Math.abs(d);
            if(steerValid&&Math.abs(d-lastSteer)<.32f)score*=1.16;
            if(best==null||score>best.score)best=new Target(lane,d,score);
        }return best;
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
        boolean stalled=progressSamples>=3&&now-lastGrowth>=NO_GROWTH_MS;
        boolean blocked=lastLane>=0&&scene.risk[lastLane]>=.90;
        if(now>=escapeGraceUntil&&(stuck>=2||stalled||(blocked&&target==null))){
            if(lastLane>=0)blockedUntil[lastLane]=now+TARGET_BLOCK_MS;
            escapeCount++;
            int side=openSide(scene);
            // Repeated failed escapes: alternate instead of oscillating at a wall.
            escapeSide=escapeCount>=2?-escapeSide:side;
            escapeStage=1;moved=false;steerValid=false;stuck=0;emptyFrames=0;
            joystick(escapeSide*.65f,.85f,RETREAT_MS);return;
        }
        if(target==null){
            moved=false;steerValid=false;emptyFrames++;
            if(emptyFrames==1||emptyFrames%4==0)searchSide=openSide(scene);
            // Keep gathering while the forward path is visibly open. Limit blind exploration.
            if(emptyFrames%2==1&&scene.risk[LANES/2]<OPEN_RISK&&blockedUntil[LANES/2]<=now){
                moved=true;lastLane=LANES/2;joystick(0,-1,620);return;
            }
            cameraSweep(searchSide,TURN_MS,.19f);return;
        }
        emptyFrames=0;float d=target.direction;
        if(steerValid&&Math.abs(d-lastSteer)<.35f){float smooth=.75f*d+.25f*lastSteer;
            if(scene.risk[laneFor(smooth)]<MAX_LANE_RISK&&blockedUntil[laneFor(smooth)]<=now)d=smooth;}
        lastLane=laneFor(d);lastSteer=d;steerValid=true;moved=true;
        // Near a wall, steer away laterally rather than repeatedly driving into it.
        if(scene.risk[LANES/2]>=.78&&Math.abs(d)>.45f){joystick(d<0?-1f:1f,-.15f,570);return;}
        // Commit longer only on a centered, low-risk, loot-rich route. Turn more
        // frequently on uncertain routes, and use short pulses near the boundary.
        long duration=scene.risk[lastLane]<OPEN_RISK&&Math.abs(d)<.55f&&target.score>=4?MOVE_MS:620;
        joystick(d,Math.abs(d)>.70f?-.58f:-1f,duration);
    }
    private double motion(int[] a,int[] b){
        double[] changes=new double[8];int index=0;
        for(int y0:new int[]{99,140})for(int x0:new int[]{65,165,435,535}){long sum=0;int n=0;
            for(int y=y0;y<y0+35;y+=4)for(int x=x0;x<x0+70;x+=4){int c=a[y*WIDTH+x],d=b[y*WIDTH+x];for(int sh=0;sh<=16;sh+=8){sum+=Math.abs(((c>>sh)&255)-((d>>sh)&255));n++;}}
            changes[index++]=(double)sum/n;
        }Arrays.sort(changes);return(changes[3]+changes[4]+changes[5])/3;
    }
    private void cameraSweep(int direction,long ms,float fraction){Path p=new Path();p.moveTo(realW*.72f,realH*.59f);p.lineTo(realW*(.72f+direction*fraction),realH*.59f);dispatch(p,ms);}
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
