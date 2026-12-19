package local.quiettv.launcher;

import android.content.*;
import android.content.pm.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.CancellationSignal;
import java.util.*;

/** Only visible preview channels. No use of Watch Next rows, accounts or catalog APIs. */
final class PreviewChannels {
    static final Uri CHANNELS=Uri.parse("content://android.media.tv/channel");
    static final Uri PROGRAMS=Uri.parse("content://android.media.tv/preview_program");
    static final class Channel {
        final String pkg,name,key;
        final long id;
        Channel(Context c,Cursor row)throws Exception{
            id=row.getLong(0);pkg=row.getString(1);
            PackageManager pm=c.getPackageManager();
            PackageInfo info=pm.getPackageInfo(pkg,PackageManager.GET_SIGNATURES);
            if(!info.applicationInfo.enabled||info.signatures==null||info.signatures.length==0)throw new IllegalArgumentException();
            name=pm.getApplicationLabel(info.applicationInfo)+" · "+MediaRecordPolicy.text(row.getString(2),80);
            key=MediaRecordPolicy.digest(pkg+"|"+id+"|"+info.signatures[0].toCharsString());
        }
    }
    static final class Entry {
        final Channel source;
        final String title,art,key;
        final long id;
        Entry(Channel channel,Cursor row){
            source=channel;id=row.getLong(0);
            title=MediaRecordPolicy.text(row.getString(3),120);
            art=row.getString(4);
            key=MediaRecordPolicy.digest(source.key+"|"+id+"|"+title);
        }
    }
    static ArrayList<Channel> channels(Context c,CancellationSignal cancel)throws Exception{
        ArrayList<Channel> result=new ArrayList<>();
        if(!WatchNextHistory.availability(c).isEmpty())return result;
        String[] fields={"_id","package_name","display_name","type","browsable"};
        try(Cursor r=c.getContentResolver().query(CHANNELS,fields,null,null,null,cancel)){
            for(int i=0;r!=null&&i<256&&result.size()<48&&r.moveToNext();i++){
                cancel.throwIfCanceled();
                if(!"TYPE_PREVIEW".equals(r.getString(3))||r.getInt(4)!=1)continue;
                try{result.add(new Channel(c,r));}catch(Exception ignored){}
            }
        }
        return result;
    }
    static ArrayList<Entry> entries(Context c,SharedPreferences prefs,CancellationSignal cancel)throws Exception{
        Set<String> selected=prefs.getStringSet("slide_sources",Collections.emptySet());
        Set<String> hidden=prefs.getStringSet("slide_hidden",Collections.emptySet());
        ArrayList<Entry> result=new ArrayList<>();
        if(selected.isEmpty())return result;
        ArrayList<ArrayList<Entry>> groups=new ArrayList<>();
        for(Channel channel:channels(c,cancel)){
            if(!selected.contains(channel.key))continue;
            ArrayList<Entry> group=new ArrayList<>();
            Uri uri=PROGRAMS.buildUpon().appendQueryParameter("channel",Long.toString(channel.id)).build();
            try(Cursor r=c.getContentResolver().query(uri,new String[]{"_id","channel_id","package_name","title","poster_art_uri","browsable"},null,null,null,cancel)){
                for(int i=0;r!=null&&i<48&&group.size()<8&&r.moveToNext();i++){
                    cancel.throwIfCanceled();
                    if(r.getLong(1)!=channel.id||!channel.pkg.equals(r.getString(2))||r.getInt(5)!=1)continue;
                    Entry e=new Entry(channel,r);
                    if(!hidden.contains(e.key)&&!e.title.isEmpty()&&e.art!=null&&e.art.length()<=1500)group.add(e);
                }
            }catch(Exception ignored){cancel.throwIfCanceled();}
            groups.add(group);
        }
        for(int i=0;i<8;i++)for(ArrayList<Entry> group:groups)if(group.size()>i&&result.size()<8)result.add(group.get(i));
        return result;
    }
    static Intent route(Context c,Entry selected,SharedPreferences prefs,CancellationSignal cancel)throws Exception{
        if(!prefs.getStringSet("slide_sources",Collections.emptySet()).contains(selected.source.key))return null;
        boolean allowed=false;
        for(Channel channel:channels(c,cancel))if(channel.key.equals(selected.source.key))allowed=true;
        if(!allowed)return null;
        Uri row=ContentUris.withAppendedId(PROGRAMS,selected.id);
        try(Cursor r=c.getContentResolver().query(row,new String[]{"_id","channel_id","package_name","title","poster_art_uri","browsable","intent_uri"},null,null,null,cancel)){
            if(r==null||!r.moveToFirst()||r.getInt(5)!=1||!selected.source.pkg.equals(r.getString(2))||
                    r.getLong(1)!=selected.source.id||!selected.key.equals(new Entry(selected.source,r).key))return null;
            String raw=r.getString(6);if(raw==null||raw.length()>4096)return null;
            Intent original=Intent.parseUri(raw,Intent.URI_INTENT_SCHEME);
            Uri data=original.getData();String pkg=selected.source.pkg;
            if(!Intent.ACTION_VIEW.equals(original.getAction())||data==null||data.getScheme()==null||
                    original.getSelector()!=null||original.getClipData()!=null||
                    (original.getPackage()!=null&&!pkg.equals(original.getPackage()))||
                    (original.getComponent()!=null&&!pkg.equals(original.getComponent().getPackageName())))return null;
            if(!"https".equals(data.getScheme())||data.getHost()==null||data.getUserInfo()!=null||
                    data.getFragment()!=null||(data.getPort()!=-1&&data.getPort()!=443))return null;
            // Never forward components, extras or grants supplied by the provider.
            Intent safe=new Intent(Intent.ACTION_VIEW,data).setPackage(pkg);
            ResolveInfo target=c.getPackageManager().resolveActivity(safe,0);
            return target!=null&&target.activityInfo!=null&&target.activityInfo.enabled&&target.activityInfo.exported
                    &&pkg.equals(target.activityInfo.packageName)?safe:null;
        }
    }
    private PreviewChannels(){}
}
