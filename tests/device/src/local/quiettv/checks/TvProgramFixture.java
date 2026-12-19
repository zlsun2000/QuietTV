package local.quiettv.checks;

import android.content.*;
import android.net.Uri;
import android.os.Build;

/** Disposable-emulator publisher. No media, network or owner-device operation. */
public final class TvProgramFixture extends BroadcastReceiver {
    private void clearPreview(Context c){
        Uri channels=Uri.parse("content://android.media.tv/channel");
        try(android.database.Cursor rows=c.getContentResolver().query(channels,
                new String[]{"_id","package_name","display_name"},null,null,null)){
            while(rows!=null&&rows.moveToNext()){
                if(c.getPackageName().equals(rows.getString(1))&&"QuietTV sample".equals(rows.getString(2)))
                    c.getContentResolver().delete(ContentUris.withAppendedId(channels,rows.getLong(0)),null,null);
            }
        }
    }
    @Override public void onReceive(Context c,Intent request){
        if(!(Build.FINGERPRINT.contains("generic")||Build.MODEL.contains("sdk")||Build.MODEL.contains("Emulator")||(Build.FINGERPRINT.startsWith("google/sdk_google_atv_x86/emulator_x86_arm:14/")&&"ranchu".equals(Build.HARDWARE))))return;
        Uri table=Uri.parse("content://android.media.tv/watch_next_program");
        try{
            if("local.quiettv.checks.SEED_PREVIEW".equals(request.getAction())){
                clearPreview(c);
                Uri channels=Uri.parse("content://android.media.tv/channel");
                ContentValues v=new ContentValues();v.put("type","TYPE_PREVIEW");v.put("display_name","QuietTV sample");
                v.put("app_link_intent_uri","https://example.invalid/");v.put("searchable",1);
                Uri saved=c.getContentResolver().insert(channels,v);
                long id=ContentUris.parseId(saved);
                ContentValues program=new ContentValues();program.put("type",0);program.put("channel_id",id);
                program.put("title","QuietTV preview");program.put("poster_art_uri","content://local.quiettv.checks.documents/landscape");
                program.put("intent_uri","https://example.invalid/synthetic");program.put("searchable",1);
                c.getContentResolver().insert(Uri.parse("content://android.media.tv/preview_program"),program);
                android.media.tv.TvContract.requestChannelBrowsable(c,id);
                setResultCode(-1);setResultData("seeded_preview_"+id);return;
            }
            if("local.quiettv.checks.CLEAR_PREVIEW".equals(request.getAction())){
                clearPreview(c);return;
            }
            c.getContentResolver().delete(table,null,null);
            if(!"local.quiettv.checks.SEED_TV_PROGRAMS".equals(request.getAction()))return;
            // A previous preview run can survive an interrupted emulator session.
            clearPreview(c);
            for(int i=0;i<3;i++){
                ContentValues row=new ContentValues();row.put("title","QuietTV synthetic fixture");row.put("type",0);row.put("watch_next_type",i==2?1:0);row.put("searchable",1);row.put("internal_provider_id",i==2?"fixture.next":i==0?"80000001":"80000002");row.put("last_playback_position_millis",83000);row.put("duration_millis",300000);
                Intent route=new Intent("local.quiettv.checks.RESUME").setComponent(new ComponentName(i==1?"org.example.foreign":c.getPackageName(),i==1?"org.example.foreign.Player":"local.quiettv.checks.RuleTargetActivity"));
                if(i==0)row.put("poster_art_uri","content://local.quiettv.checks.documents/image");row.put("last_engagement_time_utc_millis",System.currentTimeMillis()-i*1000);route.setData(Uri.parse("https://example.invalid/deeplink?payload=fixture%2Bvalue%2F%3D"));
                row.put("intent_uri",route.toUri(i==0?0:Intent.URI_INTENT_SCHEME));c.getContentResolver().insert(table,row);
            }
            setResultCode(-1);setResultData("synthetic_programs_seeded");
        }catch(Exception ignored){setResultCode(0);setResultData("synthetic_programs_unavailable");}
    }
}
