package com.obi.handcraft;

import android.graphics.Bitmap;
import androidx.camera.core.ImageProxy;
import com.google.mediapipe.framework.image.BitmapImageBuilder;
import com.google.mediapipe.framework.image.MPImage;
import com.google.mediapipe.tasks.core.BaseOptions;
import com.google.mediapipe.tasks.vision.core.RunningMode;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult;
import java.nio.ByteBuffer; import java.util.List; import java.util.concurrent.Executor;

class HandState { float x,y,z; boolean fist; HandState(float x,float y,float z,boolean f){this.x=x;this.y=y;this.z=z;this.fist=f;} }
public class HandTracker {
    interface Listener { void onHands(HandState left,HandState right,long fps); }
    private final HandLandmarker landmarker; private final Listener listener; private long frames,stamp;
    HandTracker(android.content.Context c,Listener l,Executor ex){ listener=l; try{ BaseOptions base=BaseOptions.builder().setModelAssetPath("hand_landmarker.task").build(); HandLandmarker.HandLandmarkerOptions o=HandLandmarker.HandLandmarkerOptions.builder().setBaseOptions(base).setNumHands(2).setMinHandDetectionConfidence(0.55f).setMinTrackingConfidence(0.55f).setRunningMode(RunningMode.LIVE_STREAM).setResultListener(this::result).build(); landmarker=HandLandmarker.createFromOptions(c,o); }catch(Exception e){throw new RuntimeException("MediaPipe model unavailable: "+e.getMessage(),e);} }
    void analyze(ImageProxy image){ try{ ByteBuffer buf=image.getPlanes()[0].getBuffer(); Bitmap b=Bitmap.createBitmap(image.getWidth(),image.getHeight(),Bitmap.Config.ARGB_8888); b.copyPixelsFromBuffer(buf); MPImage mp=new BitmapImageBuilder(b).build(); landmarker.detectAsync(mp,image.getImageInfo().getTimestamp()); } finally{image.close();} }
    private void result(HandLandmarkerResult r,MPImage input){ HandState left=null,right=null; List<com.google.mediapipe.tasks.components.containers.NormalizedLandmark> pts; for(int i=0;i<r.landmarks().size();i++){ pts=r.landmarks().get(i); if(pts.size()<21)continue; float x=pts.get(9).x(), y=pts.get(9).y(), z=pts.get(9).z(); boolean fist=distance(pts.get(8),pts.get(0))<distance(pts.get(8),pts.get(5))*1.15f && distance(pts.get(12),pts.get(0))<distance(pts.get(12),pts.get(9))*1.2f; String side=r.handedness().get(i).get(0).categoryName(); HandState s=new HandState(1-x,1-y,z,fist); if(side.toLowerCase().contains("left"))left=s; else right=s; } frames++; long now=System.currentTimeMillis(); if(stamp==0)stamp=now; if(now-stamp>1000){listener.onHands(left,right,frames*1000/(now-stamp));frames=0;stamp=now;} else listener.onHands(left,right,0); }
    private float distance(com.google.mediapipe.tasks.components.containers.NormalizedLandmark a,com.google.mediapipe.tasks.components.containers.NormalizedLandmark b){float dx=a.x()-b.x(),dy=a.y()-b.y(),dz=a.z()-b.z();return (float)Math.sqrt(dx*dx+dy*dy+dz*dz);}
    void close(){landmarker.close();}
}
