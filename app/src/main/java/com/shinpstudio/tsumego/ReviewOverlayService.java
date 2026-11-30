package com.shinpstudio.tsumego;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Foreground screen capture service with a pass-through drawing window and
 * separate touch controls.
 */
public final class ReviewOverlayService extends Service {
    static final String EXTRA_CAPTURE="capture_data";
    private static final String ACTION_STOP="com.shinpstudio.tsumego.STOP";
    private static final String CHANNEL="tsumego";
    private static final String TAG="Tsumego";
    private static final int TICK_MS=400;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final List<View> windows=new ArrayList<>();
    private final Rect frame=new Rect();
    // Publish a new snapshot after calibration. Null pauses recognition.
    private volatile Rect captureFrame;
    private AppSettings settings;
    private FrameEngine analysisEngine;
    private Context overlayContext;
    private WindowManager manager;
    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private ImageReader reader;
    private HandlerThread captureThread;
    private Handler captureHandler;
    private int screenWidth,screenHeight,boardSize;
    private TextView toggleZone;
    private View upperHandle,lowerHandle;
    private WindowManager.LayoutParams toggleParams;
    private TextView status;
    private BoardDraw drawing;
    private BoardRecognizer.Position pending,stable,evaluated;
    private FrameEngine.Result result;
    private int confirmations,misses;
    private int generation;
    private boolean adjusting,shown;
    private long lastSample;
    private final MediaProjection.Callback projectionCallback=new MediaProjection.Callback(){
        @Override public void onStop(){ui.post(ReviewOverlayService.this::stopSelf);}
        @Override public void onCapturedContentResize(int width,int height){
            if(width!=screenWidth||height!=screenHeight){
                Log.w(TAG,"Captured content resized to "+width+"x"+height
                    +" (expected "+screenWidth+"x"+screenHeight+")");
                ui.post(()->{message("画面サイズが変わりました。解析を再開始してください");stopSelf();});
            }
        }
    };

    @Override public IBinder onBind(Intent i){return null;}

    @Override public int onStartCommand(Intent intent,int flags,int id){
        if(intent==null||ACTION_STOP.equals(intent.getAction())){stopSelf();return START_NOT_STICKY;}
        if(projection!=null)return START_NOT_STICKY;
        Intent consent=intent.getParcelableExtra(EXTRA_CAPTURE,Intent.class);
        if(consent==null){stopSelf();return START_NOT_STICKY;}
        try{
            settings=new AppSettings(this);
            boardSize=settings.boardSize();

            startForeground(1,notification());
            startCapture(consent);
            analysisEngine=new FrameEngine(overlayContext,settings);
            analysisEngine.warmup(settings.boardSize());
            buildWindows();
            captureFrame=new Rect(frame);
        }catch(Exception error){
            Log.e(TAG,"Cannot start review overlay",error);
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private Notification notification(){
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL,"詰碁盤面解析",NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop=PendingIntent.getService(this,0,new Intent(this,ReviewOverlayService.class)
            .setAction(ACTION_STOP),PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,CHANNEL)
            .setContentTitle("詰碁"+boardSize+"路 解析オーバーレイ")
            .setContentText("画面共有中。終了は通知から操作できます")
            .setSmallIcon(android.R.drawable.ic_menu_search).setOngoing(true)
            .addAction(new Notification.Action.Builder(null,"終了",stop).build()).build();
    }

    private void startCapture(Intent consent){
        Display display=getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        overlayContext=createDisplayContext(display)
            .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,null);
        manager=overlayContext.getSystemService(WindowManager.class);
        Rect bounds=manager.getMaximumWindowMetrics().getBounds();
        screenWidth=bounds.width();screenHeight=bounds.height();
        frame.set(settings.grid(screenWidth,screenHeight));
        captureThread=new HandlerThread("tsumego-capture");
        captureThread.start();captureHandler=new Handler(captureThread.getLooper());
        reader=ImageReader.newInstance(screenWidth,screenHeight,PixelFormat.RGBA_8888,3);
        projection=getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK,consent);
        if(projection==null)throw new IllegalStateException("画面共有を開始できません");
        projection.registerCallback(projectionCallback,ui);
        virtualDisplay=projection.createVirtualDisplay("Tsumego",screenWidth,screenHeight,
            overlayContext.getResources().getConfiguration().densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,reader.getSurface(),null,captureHandler);
        if(virtualDisplay==null)throw new IllegalStateException("仮想画面を作成できません");
        reader.setOnImageAvailableListener(this::readFrame,captureHandler);
        Log.i(TAG,"Screen capture started: "+screenWidth+"x"+screenHeight+", frame="+frame.toShortString());
    }

    private static final int POSITION_SLOTS=5;

    private void buildWindows(){
        shown=settings.show();
        drawing=new BoardDraw(overlayContext);
        WindowManager.LayoutParams canvasParams=params(-1,-1,"IgoAnalysisDisplay");
        canvasParams.flags|=WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        // Android untrusted touch overlay limit: keep this window below 0.8.
        canvasParams.alpha=.74f;
        add(drawing,canvasParams);
        addHandle(true);
        addHandle(false);

        // A visible green toggle ABOVE the topmost stones. Never place it beside the
        // rightmost intersections: MediaProjection would read the toggle as board pixels.
        toggleZone=new TextView(overlayContext);
        toggleZone.setGravity(Gravity.CENTER);
        toggleZone.setTextColor(Color.WHITE);
        toggleZone.setTypeface(Typeface.DEFAULT_BOLD);
        toggleZone.setTextSize(11);
        toggleZone.setPadding(dp(6),0,dp(6),0);
        toggleZone.setOnClickListener(v->{
            shown=!shown;settings.show(shown);
            updateToggle();drawing.invalidate();

        });
        toggleParams=params(dp(126),dp(23),"IgoAboveBoardToggle");
        positionToggle();
        add(toggleZone,toggleParams);

        LinearLayout panel=new LinearLayout(overlayContext);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setPadding(dp(8),dp(5),dp(8),dp(5));
        panel.setBackground(round(0xee233749,dp(10)));
        status=new TextView(overlayContext);
        status.setText(boardSize+"路の盤面を読み取り中…");status.setTextColor(Color.WHITE);
        status.setTextSize(12);status.setGravity(Gravity.CENTER);
        LinearLayout header=new LinearLayout(overlayContext);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(status,new LinearLayout.LayoutParams(0,-2,1f));
        Button positions=new Button(overlayContext);
        positions.setAllCaps(false);positions.setText("盤面位置");positions.setTextSize(11);
        positions.setMinWidth(0);positions.setMinimumWidth(0);
        positions.setOnClickListener(v->showPositionMenu(v));
        header.addView(positions,new LinearLayout.LayoutParams(-2,-2));
        panel.addView(header,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout row=new LinearLayout(overlayContext);
        row.setGravity(Gravity.CENTER);
        panel.addView(row);
        Button black=new Button(overlayContext);
        black.setAllCaps(false);black.setText("黒番解析");black.setTextSize(12);
        black.setOnClickListener(v->requestAnalysis(BoardRecognizer.BLACK));
        row.addView(black,buttonWidth());
        Button white=new Button(overlayContext);
        white.setAllCaps(false);white.setText("白番解析");white.setTextSize(12);
        white.setOnClickListener(v->requestAnalysis(BoardRecognizer.WHITE));
        row.addView(white,buttonWidth());
        Button adjust=new Button(overlayContext);
        adjust.setAllCaps(false);adjust.setText("枠調整");adjust.setTextSize(11);
        adjust.setOnClickListener(v->{
            adjusting=!adjusting;
            captureFrame=null;
            upperHandle.setVisibility(adjusting?View.VISIBLE:View.GONE);
            lowerHandle.setVisibility(adjusting?View.VISIBLE:View.GONE);
            adjust.setText(adjusting?"調整完了":"枠調整");
            misses=0;
            clearPosition();
            if(adjusting)message("左右のハンドルを外周交点に合わせてください");
            else{
                settings.saveGrid(frame,screenWidth,screenHeight);
                message("盤面枠を保存しました。認識を再開します");
                captureFrame=new Rect(frame);
                Log.i(TAG,"Board calibrated: "+frame.toShortString());
            }
        });
        row.addView(adjust,buttonWidth());
        Button stop=new Button(overlayContext);
        stop.setAllCaps(false);stop.setText("終了");stop.setTextSize(12);
        stop.setOnClickListener(v->stopSelf());
        row.addView(stop,buttonWidth());
        WindowManager.LayoutParams panelParams=params(
            Math.min(dp(360),screenWidth-dp(12)),-2,"TsumegoControls");
        panelParams.gravity=Gravity.TOP|Gravity.CENTER_HORIZONTAL;
        panelParams.y=Math.min(Math.round(screenHeight*.83f),screenHeight-dp(95));
        add(panel,panelParams);
    }


    // Named local slots are independent of the last-used frame.
    private android.content.SharedPreferences positionPreferences() {
        return getSharedPreferences("board-position-presets", MODE_PRIVATE);
    }

    private String positionKey(int slot) {
        return "go_" + boardSize + "_" + slot;
    }

    private boolean validPosition(Rect r) {
        if (r.left < 0 || r.top < 0 || r.right > screenWidth || r.bottom > screenHeight
                || r.width() < dp(240) || r.height() < dp(240)) return false;
        return true;
    }

    private Rect readPosition(int slot) {
        String value = positionPreferences().getString(positionKey(slot), "");
        String[] parts = value.split(",");
        if (parts.length != 4) return null;
        try {
            float[] coords = new float[4];
            for (int i = 0; i < 4; i++) {
                coords[i] = Float.parseFloat(parts[i]);
                if (!Float.isFinite(coords[i]) || coords[i] < 0 || coords[i] > 1) return null;
            }
            Rect r = new Rect(Math.round(coords[0] * screenWidth), Math.round(coords[1] * screenHeight),
                    Math.round(coords[2] * screenWidth), Math.round(coords[3] * screenHeight));
            return validPosition(r) ? r : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void writePosition(int slot, Rect r) {
        String value = (r.left / (float) screenWidth) + "," + (r.top / (float) screenHeight)
                + "," + (r.right / (float) screenWidth) + "," + (r.bottom / (float) screenHeight);
        positionPreferences().edit().putString(positionKey(slot), value).apply();
    }

    private void showPositionMenu(View anchor) {
        PopupMenu popup = new PopupMenu(overlayContext, anchor);
        android.view.SubMenu saves = popup.getMenu().addSubMenu("現在の枠を保存");
        for (int i = 1; i <= POSITION_SLOTS; i++) {
            boolean exists = readPosition(i) != null;
            popup.getMenu().add(0, i, i, "位置 " + i + (exists ? " を呼び出す" : "（未保存）"))
                    .setEnabled(exists);
            boolean occupied = positionPreferences().contains(positionKey(i));
            saves.add(0, 100 + i, i, "位置 " + i + (occupied ? " に上書き保存" : " に保存"));
        }
        popup.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id >= 101 && id <= 100 + POSITION_SLOTS) {
                if (!validPosition(frame)) {
                    Toast.makeText(this, "盤面枠を調整してから保存してください", Toast.LENGTH_SHORT).show();
                    return true;
                }
                int slot = id - 100;
                writePosition(slot, frame);
                settings.saveGrid(frame,screenWidth,screenHeight);
                Toast.makeText(this, "位置 " + slot + " を保存しました", Toast.LENGTH_SHORT).show();
                return true;
            }
            if (id >= 1 && id <= POSITION_SLOTS) {
                Rect r = readPosition(id);
                if (r == null) return true;
                applyPosition(r);
                Toast.makeText(this, "位置 " + id + " を呼び出しました", Toast.LENGTH_SHORT).show();
                return true;
            }
            return false;
        });
        popup.show();
    }

    private void applyPosition(Rect r) {
        captureFrame=null;
        frame.set(r);
        WindowManager.LayoutParams upper=(WindowManager.LayoutParams)upperHandle.getLayoutParams();
        WindowManager.LayoutParams lower=(WindowManager.LayoutParams)lowerHandle.getLayoutParams();
        moveHandle(upper,true);manager.updateViewLayout(upperHandle,upper);
        moveHandle(lower,false);manager.updateViewLayout(lowerHandle,lower);
        positionToggle();
        clearPosition();
        misses=0;
        settings.saveGrid(frame,screenWidth,screenHeight);
        message(adjusting?"調整完了を押すと認識を再開します":"盤面を読み取り中…");
        if(!adjusting)captureFrame=new Rect(frame);
    }

    private LinearLayout.LayoutParams buttonWidth(){
        return new LinearLayout.LayoutParams(0,-2,1f);
    }
    private WindowManager.LayoutParams params(int w,int h,String title){
        WindowManager.LayoutParams p=new WindowManager.LayoutParams(w,h,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN |
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE |
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT);
        p.gravity=Gravity.TOP|Gravity.LEFT;
        p.setFitInsetsTypes(0);
        p.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        p.setTitle(title);
        return p;
    }
    private void add(View view,WindowManager.LayoutParams p){
        manager.addView(view,p);windows.add(view);
    }
    private void addHandle(boolean upper){
        TextView knob=new TextView(overlayContext);
        knob.setText(upper?"↖":"↘");knob.setTextSize(17);
        knob.setTextColor(Color.WHITE);knob.setGravity(Gravity.CENTER);
        knob.setBackground(round(0xff137365,dp(9)));
        knob.setVisibility(View.GONE);
        if(upper)upperHandle=knob;else lowerHandle=knob;
        knob.setContentDescription(upper?"左上交点を移動":"右下交点を移動");
        WindowManager.LayoutParams p=params(dp(30),dp(30),upper?"IgoTopLeft":"IgoBottomRight");
        moveHandle(p,upper);
        knob.setOnTouchListener(new View.OnTouchListener(){
            float downX,downY;int oldX,oldY;
            @Override public boolean onTouch(View v,MotionEvent event){
                switch(event.getActionMasked()){
                    case MotionEvent.ACTION_DOWN:
                        downX=event.getRawX();downY=event.getRawY();
                        oldX=upper?frame.left:frame.right;oldY=upper?frame.top:frame.bottom;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int x=oldX+Math.round(event.getRawX()-downX);
                        int y=oldY+Math.round(event.getRawY()-downY);
                        if(upper){
                            frame.left=clamp(x,0,frame.right-dp(240));
                            frame.top=clamp(y,0,frame.bottom-dp(240));
                        }else{
                            frame.right=clamp(x,frame.left+dp(240),screenWidth-1);
                            frame.bottom=clamp(y,frame.top+dp(240),screenHeight-1);
                        }
                        moveHandle(p,upper);manager.updateViewLayout(v,p);
                        positionToggle();drawing.invalidate();
                        clearPosition();
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        settings.saveGrid(frame,screenWidth,screenHeight);
                        return true;
                    default:return true;
                }
            }
        });
        add(knob,p);
    }
    private void moveHandle(WindowManager.LayoutParams p,boolean upper){
        p.x=clamp((upper?frame.left:frame.right)-p.width/2,0,screenWidth-p.width);
        p.y=clamp((upper?frame.top:frame.bottom)-p.height/2,0,screenHeight-p.height);
    }
    private void positionToggle(){
        if(toggleZone==null)return;
        // Keep the ENTIRE bar above the stone silhouettes (roughly half a cell
        // above the top intersection), even when the user moves the board frame.
        float cell=Math.min(frame.width(),frame.height())/(float)(boardSize-1);
        int stoneTop=frame.top-Math.round(cell*.50f);
        int barBottom=stoneTop-dp(4);
        if(barBottom<toggleParams.height){
            toggleZone.setVisibility(View.GONE);
            return;
        }
        toggleParams.x=clamp(frame.centerX()-toggleParams.width/2,0,screenWidth-toggleParams.width);
        toggleParams.y=barBottom-toggleParams.height;
        toggleZone.setVisibility(View.VISIBLE);
        updateToggle();
        if(toggleZone.getParent()!=null)manager.updateViewLayout(toggleZone,toggleParams);
    }
    private void updateToggle(){
        if(toggleZone!=null){
            // Both states stay green, so the control is always discoverable.
            toggleZone.setBackground(round(shown?0xee13875e:0xee426c58,dp(8)));
            toggleZone.setText(shown?"評価表示 ON":"評価表示 OFF");
            toggleZone.setContentDescription(shown?"評価値を非表示にする":"評価値を表示する");
        }
    }
    private void readFrame(ImageReader source){
        Rect snapshot=captureFrame;
        try(Image image=source.acquireLatestImage()){
            if(image==null||snapshot==null)return;
            long now=SystemClock.elapsedRealtime();
            if(now-lastSample<TICK_MS)return;
            lastSample=now;
            try{
                BoardRecognizer.Position p=BoardRecognizer.read(image,snapshot,boardSize);
                ui.post(()->{if(snapshot==captureFrame)received(p);});
            }catch(BoardRecognizer.RecognitionException e){
                String detail="image="+image.getWidth()+"x"+image.getHeight()
                    +", frame="+snapshot.toShortString()+", "+e.detail;
                frameRejected(snapshot,e.getMessage(),detail,null);
            }
        }catch(RuntimeException e){
            frameRejected(snapshot,"画面の取得に失敗しました。画面共有を再開始してください",
                "Cannot read captured image",e);
        }
    }
    private void frameRejected(Rect snapshot,String text,String detail,RuntimeException error){
        if(snapshot==null)return;
        ui.post(()->{
            if(snapshot!=captureFrame)return;
            pending=null;
            confirmations=0;
            if(++misses==1)Log.w(TAG,detail,error);
            if(misses==6)clearPosition();
            if(misses>=6)message(text);
        });
    }
    private void received(BoardRecognizer.Position p){
        misses=0;
        if(!p.sameStones(pending)){pending=p;confirmations=1;return;}
        if(++confirmations<2)return;
        if(p.sameStones(stable))return;
        stable=p;generation++;
        result=null;evaluated=null;drawing.invalidate();
        message("盤面認識済み · 黒番 / 白番を選択");
    }
    private void requestAnalysis(int color){
        if(adjusting||stable==null||!stable.sameStones(pending)){
            message("盤面認識を確認してください");return;
        }
        shown=true;settings.show(true);updateToggle();
        BoardRecognizer.Position p=new BoardRecognizer.Position(stable.stones.clone(),stable.last,color);
        generation++;final int expected=generation;
        evaluated=null;result=null;drawing.invalidate();
        message("KataGoで詰碁を探索中…");
        analysisEngine.analyze(p.stones,p.size,p.turn,settings.budgetMs(),settings.candidates(),(computed,error)->{
            if(generation!=expected)return;
            if(error!=null){message("解析エラー: "+error);return;}
            evaluated=p;result=computed;drawing.invalidate();
            String side=p.turn==BoardRecognizer.BLACK?"黒":"白";
            message(computed.moves.isEmpty()?"候補手なし / 判定不能":
                String.format(Locale.JAPAN,"%s番 %s / %d手 / %d visits / %dms",side,
                    computed.frame,computed.moves.size(),computed.evaluations,computed.millis));
        });
    }
    private void clearPosition(){
        pending=null;stable=null;confirmations=0;
        generation++;
        result=null;evaluated=null;
        if(drawing!=null)drawing.invalidate();
    }
    private void message(String text){if(status!=null&&!text.contentEquals(status.getText()))status.setText(text);}
    private GradientDrawable round(int color,int radius){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(radius);return d;
    }
    private int dp(int x){return Math.round(x*overlayContext.getResources().getDisplayMetrics().density);}
    private float dp(float x){return x*overlayContext.getResources().getDisplayMetrics().density;}
    private static int clamp(int v,int min,int max){return Math.max(min,Math.min(max,v));}

    @Override public void onConfigurationChanged(Configuration c){
        super.onConfigurationChanged(c);
        if(manager!=null){
            Rect r=manager.getMaximumWindowMetrics().getBounds();
            if(r.width()!=screenWidth||r.height()!=screenHeight)stopSelf();
        }
    }
    @Override public void onDestroy(){
        captureFrame=null;
        generation++;
        if(analysisEngine!=null){analysisEngine.close();analysisEngine=null;}
        if(reader!=null){reader.setOnImageAvailableListener(null,null);reader.close();reader=null;}
        if(virtualDisplay!=null){virtualDisplay.release();virtualDisplay=null;}
        if(projection!=null){projection.unregisterCallback(projectionCallback);projection.stop();projection=null;}
        if(captureThread!=null)captureThread.quitSafely();
        if(manager!=null)for(View view:windows)manager.removeViewImmediate(view);
        windows.clear();
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    private final class BoardDraw extends View {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF chip=new RectF();
        private final int[] origin=new int[2];
        BoardDraw(Context c){super(c);setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);}
        @Override protected void onDraw(Canvas canvas){
            super.onDraw(canvas);
            getLocationOnScreen(origin);
            canvas.save();canvas.translate(-origin[0],-origin[1]);
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(1.5f));
            paint.setColor(0xff40e080);
            canvas.drawRect(frame,paint);
            canvas.restore();
            if(!shown||result==null||evaluated==null)return;
            canvas.save();canvas.translate(-origin[0],-origin[1]);
            float sx=frame.width()/(float)(boardSize-1),sy=frame.height()/(float)(boardSize-1);
            int max=Math.min(settings.candidates(),result.moves.size());
            for(int i=0;i<max;i++){
                FrameEngine.Candidate move=result.moves.get(i);
                if(move.index<0||move.index>=evaluated.stones.length||evaluated.stones[move.index]!=BoardRecognizer.EMPTY)continue;
                int row=move.index/evaluated.size,col=move.index%evaluated.size;
                float cx=frame.left+col*sx,cy=frame.top+row*sy;
                // Keep markers INSIDE the recognizer's 0.325-grid sampling annulus.
                // Otherwise MediaProjection may re-read our overlay as stones.
                float radius=Math.min(sx,sy)*.24f;
                int shade=i==0?0xff0f815c:0xff213a55;
                int alpha=Math.round(settings.opacity()*2.55f);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor((alpha<<24)|(shade&0xffffff));
                canvas.drawCircle(cx,cy,radius,paint);
                paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(2f));
                paint.setColor(i==0?0xff48f6ab:0xfffbd38c);
                canvas.drawCircle(cx,cy,radius,paint);
                paint.setStyle(Paint.Style.FILL);paint.setTypeface(Typeface.DEFAULT_BOLD);
                paint.setTextAlign(Paint.Align.CENTER);paint.setColor(Color.WHITE);
                float textScale=settings.fontScalePercent()/100f;
                drawFittedText(canvas,Integer.toString(i+1),cx,cy+.09f*sy,
                    Math.min(dp(15f),sy*.26f)*textScale,radius);
            }
            canvas.restore();
        }

        // Keep large user-selected text within the marker, avoiding the
        // screenshot recognizer's sampling annulus outside the marker.
        private void drawFittedText(Canvas canvas,String label,float x,float y,
                float requestedSize,float markerRadius){
            paint.setTextSize(requestedSize);
            float measured=paint.measureText(label);
            float availableWidth=markerRadius*1.9f;
            if(measured>availableWidth&&measured>0f)
                paint.setTextSize(requestedSize*availableWidth/measured);
            canvas.drawText(label,x,y,paint);
        }
    }
}
