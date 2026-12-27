package com.dshmobile.probe;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.AtomicFile;
import android.util.LruCache;
import java.io.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Four independent poses, backed by one local sprite sheet or private user images. */
final class PetSkin {
    private PetSkin() {}
    static final String FISH="whale", USER="custom", OLD="classic";
    static final String[] LABELS={"待命","思考","工作","完成"};
    static final int[] SIZES={56,72,88,104,120};
    static final String SIZE="dot_pet_size";
    private static final String KEY="dot_pet_skin";
    private static final String HUD="dot_island_classic";
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static final ExecutorService IO=Executors.newSingleThreadExecutor();
    private static final LruCache<String,Bitmap> cache=new LruCache<>(6);
    private static volatile int revision;
    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(DshService.PREFS,Context.MODE_PRIVATE);
    }
    static String style(Context c) {
        SharedPreferences p=prefs(c);
        return p.getString(KEY,p.contains("overlay_ball_icon") ? OLD : FISH);
    }
    static boolean pet(Context c) { return !OLD.equals(style(c)); }
    static boolean classicIsland(Context c) { return prefs(c).getBoolean(HUD,false); }
    static void setClassicIsland(Context c,boolean classic) {
        prefs(c).edit().putBoolean(HUD,classic).apply();
        HudOverlayService.refresh(c);
    }
    static String name(Context c) {
        return FISH.equals(style(c))?"大肥鱼":USER.equals(style(c))?"自定义桌宠":BallIcon.current(c).label;
    }
    static void select(Context c,String skin) {
        prefs(c).edit().putString(KEY,skin).apply();
        revision++;
        BallWindow.refreshBallIcon(c);
        BallWindow.refreshSizes(c);
        HudOverlayService.refresh(c);
    }
    static int pose(int stage) {
        switch(stage) {
            case BallStage.BOOT: case BallStage.THINKING: case BallStage.ERROR: return 1;
            case BallStage.COMPILING: case BallStage.WORKING: return 2;
            case BallStage.DONE: return 3;
            default:return 0;
        }
    }
    static int islandPose(String kind) {
        if("done".equals(kind)||"ended".equals(kind))return 3;
        if("working".equals(kind)||"compiling".equals(kind))return 2;
        if("idle".equals(kind)||"stopped".equals(kind))return 0;
        return 1;
    }
    static int revision(){return revision;}
    static boolean has(Context c,int slot){return prefs(c).getBoolean("dot_slot_"+slot,false);}
    static boolean any(Context c){
        for(int i=0;i<4;i++)if(has(c,i))return true;
        return false;
    }
    private static AtomicFile file(Context c,int slot){
        return new AtomicFile(new File(c.getNoBackupFilesDir(),"dot-pose-"+slot+".png"));
    }
    interface Loaded {void show(Bitmap bitmap);}
    static void load(Context c,String style,int pose,Loaded callback) {
        Context app=c.getApplicationContext();
        int rev=revision;
        int slot=USER.equals(style)?(has(c,pose)?pose:has(c,0)?0:-1):-1;
        final String key=slot<0?"fish"+pose:"user"+slot+"-"+rev;
        Bitmap hit=cache.get(key);
        if(hit!=null){callback.show(hit);return;}
        IO.execute(()->{
            Bitmap image=cache.get(key);
            try {
                if(image==null && slot>=0) {
                    try(FileInputStream input=file(app,slot).openRead()){
                        image=BitmapFactory.decodeStream(input);
                    }catch(IOException ignored){}
                }
                if(image==null) {
                    BitmapFactory.Options opt=new BitmapFactory.Options();
                    opt.inScaled=false;
                    opt.inSampleSize=2;
                    Bitmap sheet=BitmapFactory.decodeResource(app.getResources(),R.drawable.tdsh_whale_pet,opt);
                    if(sheet!=null) {
                        int half=sheet.getWidth()/2;
                        image=Bitmap.createBitmap(sheet,(pose%2)*half,(pose/2)*half,half,half);
                        sheet.recycle();
                    }
                }
                if(image!=null && rev==revision) cache.put(key,image);
            }catch(RuntimeException | OutOfMemoryError ignored){}
            Bitmap ready=image;
            MAIN.post(()->{if(rev==revision)callback.show(ready);});
        });
    }

    interface Saved {void done(String error);}
    static void importImage(Context c,Uri uri,int slot,Saved result) {
        Context app=c.getApplicationContext();
        if(slot<0 || slot>=4 || uri==null || !"content".equals(uri.getScheme())){
            result.done("请选择本地图片");return;
        }
        IO.execute(()->{
            String error=null;
            File tmp=null;
            try {
                tmp=File.createTempFile("pet-import-", ".tmp",app.getCacheDir());
                try(InputStream in=app.getContentResolver().openInputStream(uri);
                    OutputStream out=new FileOutputStream(tmp)) {
                    if(in==null)throw new IOException();
                    int n,total=0;byte[] buf=new byte[32768];
                    while((n=in.read(buf))!=-1) {
                        if((total+=n)>12*1024*1024) throw new IllegalArgumentException();
                        out.write(buf,0,n);
                    }
                }
                BitmapFactory.Options o=new BitmapFactory.Options();
                o.inJustDecodeBounds=true;
                BitmapFactory.decodeFile(tmp.getPath(),o);
                int side=Math.max(o.outWidth,o.outHeight);
                if(o.outWidth<1||o.outHeight<1)throw new IOException();
                if(side>8192 || (long)o.outWidth*o.outHeight>32000000L)throw new IllegalArgumentException();
                o.inJustDecodeBounds=false;
                o.inSampleSize=1;
                while(side/o.inSampleSize>512)o.inSampleSize*=2;
                Bitmap image=BitmapFactory.decodeFile(tmp.getPath(),o);
                if(image==null)throw new IOException();
                try {
                    boolean visible=false;
                    int[] row=new int[image.getWidth()];
                    for(int y=0;y<image.getHeight()&&!visible;y++){
                        image.getPixels(row,0,row.length,0,y,row.length,1);
                        for(int px:row)if((px>>>24)>24){visible=true;break;}
                    }
                    if(!visible)throw new IOException();
                    AtomicFile target=file(app,slot);
                    FileOutputStream out=target.startWrite();
                    try {
                        if(!image.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException();
                        target.finishWrite(out);
                    }catch(IOException | RuntimeException | OutOfMemoryError ex){
                        target.failWrite(out);
                        throw ex;
                    }
                }finally{image.recycle();}
                prefs(app).edit().putBoolean("dot_slot_"+slot,true).apply();
            }catch(IllegalArgumentException ex){error="图片过大，请选择 12 MB、3200 万像素以内的图片（最长边 8192）";}
            catch(IOException | RuntimeException | OutOfMemoryError ex){error="图片无法读取或完全透明，请换一张图片";}
            finally {if(tmp!=null)tmp.delete();}
            String message=error;
            MAIN.post(()->{
                if(message==null)select(app,USER);
                result.done(message);
            });
        });
    }
    static void clear(Context c,int slot,Runnable done){
        Context app=c.getApplicationContext();
        IO.execute(()->{
            file(app,slot).delete();
            prefs(app).edit().remove("dot_slot_"+slot).apply();
            MAIN.post(()->{
                select(app,any(app)?USER:FISH);
                done.run();
            });
        });
    }
}
