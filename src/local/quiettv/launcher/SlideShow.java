package local.quiettv.launcher;

import android.content.*;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/** A foreground-only layer. The original wallpaper selection remains untouched. */
final class SlideShow {
    private final MainActivity host;
    private final SharedPreferences prefs;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final ArrayList<Object> items=new ArrayList<>();
    private final Runnable advance=this::next,retry=this::resumeAfterDelay;
    private FrameLayout layer;
    private ImageView front,back;
    private TextView label;
    private PreviewChannels.Entry current;
    private CancellationSignal cancel;
    private Future<?> task;
    private volatile int generation;
    private boolean active,showing,opening;
    private int index,misses;
    private long lastClick;
    SlideShow(MainActivity a){host=a;prefs=a.getSharedPreferences("home",0);}
    private int mode(){int n=prefs.getInt("slide_mode",0);return n>=0&&n<=3?n:0;}
    private int seconds(){return Math.max(15,Math.min(120,prefs.getInt("slide_seconds",30)));}
    private void toast(String text){Toast.makeText(host,text,Toast.LENGTH_LONG).show();}
    private void stopTask(){
        generation++;main.removeCallbacks(advance);main.removeCallbacks(retry);
        if(cancel!=null)cancel.cancel();
        if(task!=null)task.cancel(true);
        opening=false;
    }
    private CancellationSignal signal(){
        CancellationSignal value=new CancellationSignal();cancel=value;
        main.postDelayed(value::cancel,7000);return value;
    }
    void pause(){active=false;stopTask();items.clear();current=null;showing=false;
        if(front!=null){front.animate().cancel();back.animate().cancel();front.setAlpha(0f);back.setAlpha(0f);front.setImageDrawable(null);back.setImageDrawable(null);}
        if(label!=null)label.setVisibility(View.GONE);
    }
    void dispose(){pause();io.shutdownNow();}
    void attach(FrameLayout root,TextView link){
        pause();
        if(layer!=null&&layer.getParent() instanceof ViewGroup)((ViewGroup)layer.getParent()).removeView(layer);
        label=link;label.setVisibility(View.GONE);
        label.setOnClickListener(v->open());
        label.setOnLongClickListener(v->{hide();return true;});
        label.setOnFocusChangeListener((v,on)->{
            v.setBackgroundColor(on?0xffd0eee7:0x8805111d);label.setTextColor(on?0xff132331:Color.WHITE);
            if(on)main.removeCallbacks(advance);else if(active&&showing)schedule();
        });
        layer=new FrameLayout(host);layer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        root.addView(layer,new FrameLayout.LayoutParams(-1,-1));
        front=image();back=image();
        View shade=new View(host);int strength=prefs.getInt("shade",0);
        shade.setBackgroundColor(Color.argb(strength*255/100,0,0,0));layer.addView(shade,new FrameLayout.LayoutParams(-1,-1));
        if(host.isHomeVisible())resume();
    }
    private ImageView image(){
        ImageView v=new ImageView(host);v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        v.setForeground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0x54071321,0x33071321,0xe8091520}));
        v.setAlpha(0f);layer.addView(v,new FrameLayout.LayoutParams(-1,-1));return v;
    }
    void resume(){
        if(active||layer==null||mode()==0)return;
        active=true;int ticket=++generation;int kind=mode();index=0;misses=0;
        CancellationSignal token=signal();
        task=io.submit(()->{
            ArrayList<Object> found=new ArrayList<>();
            try{
                if(kind==2)found.addAll(PreviewChannels.entries(host,prefs,token));
                else if(kind==3)folder(found,token);
                else{
                    File[] files=host.wallpaperLibrary().listFiles();
                    if(files!=null){Arrays.sort(files);for(File f:files){
                        if(f.isFile()&&Wallpapers.picture(f)&&f.getCanonicalFile().getParentFile().equals(host.wallpaperLibrary().getCanonicalFile()))found.add(f);
                        if(found.size()>=64)break;
                    }}
                }
            }catch(Exception ignored){}
            main.post(()->{if(generation!=ticket||!active)return;items.addAll(found);
                if(items.isEmpty()){fallback();main.postDelayed(retry,120000);return;}next();});
        });
    }
    private void folder(ArrayList<Object> result,CancellationSignal token)throws Exception{
        Uri tree=Uri.parse(prefs.getString("slide_tree",""));
        Uri list=DocumentsContract.buildChildDocumentsUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));
        try(Cursor r=host.getContentResolver().query(list,new String[]{"document_id","mime_type","_size"},null,null,null,token)){
            for(int i=0;r!=null&&i<512&&result.size()<64&&r.moveToNext();i++){
                token.throwIfCanceled();String mime=r.getString(1);
                if(mime!=null&&mime.matches("image/(jpeg|png|webp|bmp)")&&r.getLong(2)<=16777216)
                    result.add(DocumentsContract.buildDocumentUriUsingTree(tree,r.getString(0)));
            }
        }
    }
    private void fallback(){
        showing=false;current=null;label.setVisibility(View.GONE);
        front.setImageDrawable(null);back.setImageDrawable(null);host.slideVisible(false);
    }
    private void schedule(){main.removeCallbacks(advance);if(active&&items.size()>1&&!label.isFocused())main.postDelayed(advance,seconds()*1000L);}
    private void next(){
        if(!active||items.isEmpty()||label.isFocused())return;
        if(!host.hasWindowFocus()){main.postDelayed(advance,2000);return;}
        int ticket=generation;Object item=items.get(index++%items.size());
        task=io.submit(()->{
            Bitmap result=null;
            try{result=load(item,ticket);}catch(Exception|OutOfMemoryError ignored){}
            Bitmap picture=result;
            main.post(()->{
                if(generation!=ticket||!active||label.isFocused()||!host.hasWindowFocus()){
                    if(picture!=null)picture.recycle();
                    if(active&&generation==ticket&&!label.isFocused())main.postDelayed(advance,2000);
                    return;
                }
                if(picture==null){
                    if(++misses>=items.size()){fallback();main.postDelayed(retry,120000);}
                    else main.postDelayed(advance,350);
                    return;
                }
                misses=0;
                current=item instanceof PreviewChannels.Entry?(PreviewChannels.Entry)item:null;
                if(current!=null){
                    label.setText(current.title+"\n"+current.source.name+"  ›");
                    label.setContentDescription(current.title+"，"+current.source.name+"，确认打开，长按隐藏");
                    label.setVisibility(View.VISIBLE);
                }
                ImageView old=front;front=back;back=old;
                int duration=host.isLowRamDevice()?0:650;
                front.setImageBitmap(picture);front.animate().alpha(1f).setDuration(duration).start();
                old.animate().alpha(0f).setDuration(duration).withEndAction(()->{if(old!=front)old.setImageDrawable(null);}).start();
                if(!showing){showing=true;host.slideVisible(true);}
                schedule();
            });
        });
    }
    private void resumeAfterDelay(){if(active&&!showing){active=false;resume();}}
    private Bitmap load(Object obj,int ticket)throws Exception{
        int limit=host.isLowRamDevice()?960:1920;
        PreviewChannels.Entry entry=obj instanceof PreviewChannels.Entry?(PreviewChannels.Entry)obj:null;
        Uri uri=entry==null?(obj instanceof Uri?(Uri)obj:null):Uri.parse(entry.art);
        Bitmap bitmap;
        if(entry!=null&&"https".equals(uri.getScheme())){
            String domain=uri.getHost();
            if(domain==null||uri.getEncodedQuery()!=null||!prefs.getBoolean("slide_web",false))return null;
            JSONObject policy=new JSONObject().put("httpsHosts",new JSONArray().put(domain));
            WatchNextArtwork.validatePolicy(policy);
            bitmap=WatchNextArtwork.read(policy,entry.art,()->ticket==generation&&prefs.getBoolean("slide_web",false)
                &&prefs.getStringSet("slide_sources",Collections.emptySet()).contains(entry.source.key)
                &&WatchNextHistory.availability(host).isEmpty(),limit);
        }else{
            if(entry!=null){
                if(!"content".equals(uri.getScheme())||uri.getUserInfo()!=null||!WatchNextHistory.availability(host).isEmpty())return null;
                ProviderInfo provider=host.getPackageManager().resolveContentProvider(uri.getAuthority(),0);
                if(provider==null||!entry.source.pkg.equals(provider.packageName)||!provider.exported)return null;
            }
            int max=entry!=null?2097152:16777216;
            try(InputStream input=obj instanceof File?new FileInputStream((File)obj):host.getContentResolver().openInputStream(uri);
                ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] block=new byte[8192];int n;
                while((n=input.read(block))!=-1){if(ticket!=generation||out.size()+n>max)return null;out.write(block,0,n);}
                byte[] bytes=out.toByteArray();BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;
                BitmapFactory.decodeByteArray(bytes,0,bytes.length,o);
                if(o.outWidth<1||o.outHeight<1||o.outWidth>8192||o.outHeight>8192)return null;
                o.inJustDecodeBounds=false;o.inSampleSize=1;
                while(Math.max(o.outWidth,o.outHeight)/o.inSampleSize>limit)o.inSampleSize*=2;
                bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.length,o);
            }
        }
        if(entry!=null&&bitmap!=null&&!SlidePolicy.landscape(bitmap.getWidth(),bitmap.getHeight())){bitmap.recycle();return null;}
        return bitmap;
    }
    private void open(){
        if(current==null||opening||SystemClock.elapsedRealtime()-lastClick<800)return;
        lastClick=SystemClock.elapsedRealtime();
        PreviewChannels.Entry selected=current;int ticket=generation;opening=true;
        CancellationSignal token=signal();
        task=io.submit(()->{
            Intent result=null;
            try{result=PreviewChannels.route(host,selected,prefs,token);}catch(Exception ignored){}
            Intent route=result;
            main.post(()->{
                if(generation!=ticket)return;opening=false;
                if(!active||!host.hasWindowFocus()||current!=selected||!label.isFocused())return;
                if(route!=null)try{host.startActivity(route);return;}catch(Exception ignored){}
                host.panel("暂时无法打开节目","原应用没有提供可验证的节目入口。",new String[]{"返回","打开来源应用"},i->{if(i==1)host.openPackage(selected.source.pkg);});
            });
        });
    }
    private void hide(){
        if(current==null)return;
        Set<String> hidden=new HashSet<>(prefs.getStringSet("slide_hidden",Collections.emptySet()));
        if(hidden.size()>=128){toast("已隐藏 128 项，可在轮播设置中重置");return;}
        hidden.add(current.key);prefs.edit().putStringSet("slide_hidden",hidden).apply();host.render();
    }
    private void mode(int n){
        prefs.edit().putInt("slide_mode",n).apply();host.render();menu();
    }
    void menu(){
        String[] modes={"使用原背景","已保存图片","系统推荐频道","指定相册"};
        host.settingsPanel("slides","背景轮播与亮度","当前："+modes[mode()]+
            "\n推荐模式只读取勾选的频道，内容可能因账号而异。无合适横图时显示原背景。聚焦标题可暂停轮播，长按可隐藏节目。",new String[]{
            "使用原背景","轮播已导入的图片","选择相册文件夹","选择系统推荐频道（实验）",
            "切换间隔 · "+seconds()+" 秒","背景加深 · "+prefs.getInt("shade",0)+"%",
            "频道联网海报 · "+(prefs.getBoolean("slide_web",false)?"已开启":"已关闭"),"取消所有隐藏"
        },i->{
            if(i<=1)mode(i);
            else if(i==2)try{host.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),930);}
                catch(Exception e){toast("系统无法选择文件夹，可选择已导入的图片");menu();}
            else if(i==3)channels(true);
            else if(i==4){prefs.edit().putInt("slide_seconds",SlidePolicy.interval(seconds())).apply();host.render();menu();}
            else if(i==5){prefs.edit().putInt("shade",(prefs.getInt("shade",0)+10)%90).apply();host.render();menu();}
            else if(i==6){
                if(prefs.getBoolean("slide_web",false)){prefs.edit().putBoolean("slide_web",false).apply();host.render();menu();}
                else host.settingsPanel("slides-network","允许加载频道海报？","只读取所选频道提供的公开图片。图片网站可见公网 IP 和图片路径，可能推断你的偏好。仅在桌面显示期间联网。",new String[]{"取消","允许加载"},v->{
                    if(v==1){prefs.edit().putBoolean("slide_web",true).apply();host.render();}menu();
                },this::menu);
            }else{prefs.edit().remove("slide_hidden").apply();host.render();menu();}
        },host::showAppearance);
    }
    void tree(Uri tree){
        if(tree!=null)try{
            if(!"content".equals(tree.getScheme())||!DocumentsContract.isTreeUri(tree))throw new IOException();
            host.getContentResolver().takePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION);
            String old=prefs.getString("slide_tree","");
            prefs.edit().putString("slide_tree",tree.toString()).apply();
            if(!old.isEmpty()&&!old.equals(tree.toString()))try{host.getContentResolver().releasePersistableUriPermission(Uri.parse(old),Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(Exception ignored){}
            mode(3);return;
        }catch(Exception e){toast("未能取得文件夹读取权限");}
        menu();
    }
    void channels(boolean prompt){
        if(Build.VERSION.SDK_INT<26){toast("系统推荐频道需要 Android 8 或更新版本");menu();return;}
        if(prompt&&host.checkSelfPermission(TvHistoryInspection.READ)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
            host.requestPermissions(new String[]{TvHistoryInspection.READ},931);return;
        }
        String reason=WatchNextHistory.availability(host);
        if(!reason.isEmpty()){toast(reason);menu();return;}
        int ticket=generation;CancellationSignal token=signal();
        io.execute(()->{
            ArrayList<PreviewChannels.Channel> sources=new ArrayList<>();
            try{sources.addAll(PreviewChannels.channels(host,token));}catch(Exception ignored){}
            main.post(()->{if(ticket==generation&&!host.isDestroyed()&&!host.isFinishing())sourceMenu(sources);});
        });
    }
    private void sourceMenu(ArrayList<PreviewChannels.Channel> sources){
        if(sources.isEmpty()){toast("系统没有提供可读取的推荐频道");menu();return;}
        Set<String> selected=new HashSet<>(prefs.getStringSet("slide_sources",Collections.emptySet()));
        Set<String> known=new HashSet<>();for(PreviewChannels.Channel c:sources)known.add(c.key);
        selected.retainAll(known);
        String[] names=new String[sources.size()+1];names[0]="使用选中的频道";
        for(int i=0;i<sources.size();i++){PreviewChannels.Channel ch=sources.get(i);names[i+1]=(selected.contains(ch.key)?"✓  ":"○  ")+ch.name;}
        host.settingsPanel("channels","系统推荐频道","最多选择 8 个频道。不会使用继续播放记录。需要联网的海报请在上一级单独开启。",names,i->{
            if(i==0){mode(selected.isEmpty()?0:2);return;}
            String key=sources.get(i-1).key;
            if(!selected.remove(key)){if(selected.size()<8)selected.add(key);else toast("最多选择 8 个频道");}
            prefs.edit().putStringSet("slide_sources",selected).apply();
            if(mode()==2)host.render();
            sourceMenu(sources);
        },this::menu);
    }
}
