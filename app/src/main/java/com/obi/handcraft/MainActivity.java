package com.obi.handcraft;

import android.Manifest;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.*;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import com.google.common.util.concurrent.ListenableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity implements HandTracker.Listener {
    private FrameLayout root; private PreviewView cameraPreview; private WorldView world; private TextView hud; private HandTracker tracker; private ExecutorService executor;
    private static final int CAMERA_REQUEST=42;
    @Override public void onCreate(Bundle b){ super.onCreate(b); showMenu(); }
    private TextView label(String text,int size){ TextView v=new TextView(this); v.setText(text); v.setTextColor(Color.WHITE); v.setTextSize(size); v.setGravity(Gravity.CENTER); return v; }
    private Button button(String text){ Button b=new Button(this); b.setText(text); b.setTextColor(Color.WHITE); b.setTextSize(18); b.setAllCaps(false); b.setBackgroundColor(Color.rgb(25,65,72)); return b; }
    private void showMenu(){ LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setGravity(Gravity.CENTER); box.setPadding(48,40,48,40); box.setBackgroundColor(Color.rgb(7,17,27));
        TextView title=label("HANDCRAFT",36); title.setTextColor(Color.rgb(124,255,107)); box.addView(title,new LinearLayout.LayoutParams(-1,90));
        TextView sub=label("Hand Controlled World\n0.1 Experimental MVP",16); sub.setPadding(0,0,0,40); box.addView(sub,new LinearLayout.LayoutParams(-1,100));
        Button play=button("PLAY"); Button settings=button("SETTINGS"); Button exit=button("EXIT");
        box.addView(play,new LinearLayout.LayoutParams(-1,64)); addSpace(box,16); box.addView(settings,new LinearLayout.LayoutParams(-1,64)); addSpace(box,16); box.addView(exit,new LinearLayout.LayoutParams(-1,64));
        settings.setOnClickListener(v->new AlertDialog.Builder(this).setTitle("SETTINGS").setMessage("Graphics: Low Poly\nHands: up to 2\nCamera: back camera\nTracking: MediaPipe Hand Landmarker").setPositiveButton("OK",null).show());
        exit.setOnClickListener(v->finish()); play.setOnClickListener(v->startGame()); setContentView(box); }
    private void addSpace(LinearLayout p,int h){ Space s=new Space(this); p.addView(s,new LinearLayout.LayoutParams(1,h)); }
    private void startGame(){ if(ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){ ActivityCompat.requestPermissions(this,new String[]{Manifest.permission.CAMERA},CAMERA_REQUEST); return; }
        root=new FrameLayout(this); world=new WorldView(this); root.addView(world,new FrameLayout.LayoutParams(-1,-1));
        cameraPreview=new PreviewView(this); cameraPreview.setScaleType(PreviewView.ScaleType.FILL_CENTER); FrameLayout.LayoutParams cp=new FrameLayout.LayoutParams(260,195,Gravity.TOP|Gravity.END); cp.setMargins(0,24,16,0); root.addView(cameraPreview,cp);
        hud=label("FPS --  |  CAMERA starting\nHands 0  |  L: --  R: --",12); hud.setGravity(Gravity.TOP|Gravity.START); hud.setPadding(18,22,0,0); root.addView(hud,new FrameLayout.LayoutParams(-1,110));
        Button pause=button("Ⅱ"); pause.setTextSize(16); FrameLayout.LayoutParams pp=new FrameLayout.LayoutParams(58,58,Gravity.BOTTOM|Gravity.END); pp.setMargins(0,0,18,24); root.addView(pause,pp); pause.setOnClickListener(v->{ world.togglePause(); pause.setText(world.paused?"▶":"Ⅱ"); });
        Button back=button("MENU"); FrameLayout.LayoutParams bp=new FrameLayout.LayoutParams(100,52,Gravity.BOTTOM|Gravity.START); bp.setMargins(16,0,0,24); root.addView(back,bp); back.setOnClickListener(v->{ stopGame(); showMenu(); }); setContentView(root); executor=Executors.newSingleThreadExecutor(); tracker=new HandTracker(this,this,executor); startCamera(); }
    private void startCamera(){ ListenableFuture<ProcessCameraProvider> f=ProcessCameraProvider.getInstance(this); f.addListener(()->{ try{ ProcessCameraProvider p=f.get(); Preview preview=new Preview.Builder().build(); preview.setSurfaceProvider(cameraPreview.getSurfaceProvider()); ImageAnalysis a=new ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888).build(); a.setAnalyzer(executor,tracker::analyze); p.unbindAll(); p.bindToLifecycle(this,CameraSelector.DEFAULT_BACK_CAMERA,preview,a); hud.setText("FPS --  |  CAMERA ready\nHands 0  |  L: --  R: --"); }catch(Exception e){hud.setText("CAMERA error: "+e.getMessage());}},ContextCompat.getMainExecutor(this)); }
    private void stopGame(){ if(tracker!=null) tracker.close(); if(executor!=null) executor.shutdownNow(); }
    @Override public void onHands(HandState left,HandState right,long fps){ runOnUiThread(()->{if(world!=null){world.setHands(left,right); hud.setText(String.format("FPS %d  |  CAMERA ready\nHands %d  |  L: %s  R: %s",fps,(left!=null?1:0)+(right!=null?1:0),left==null?"--":(left.fist?"FIST":"OPEN"),right==null?"--":(right.fist?"FIST":"OPEN")));}}); }
    @Override public void onRequestPermissionsResult(int r,@NonNull String[] p,@NonNull int[] g){super.onRequestPermissionsResult(r,p,g); if(r==CAMERA_REQUEST&&g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED) startGame();}
    @Override protected void onDestroy(){stopGame();super.onDestroy();}
}
