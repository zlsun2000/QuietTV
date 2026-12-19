package local.quiettv.launcher;

import android.app.*;
import android.content.*;
import android.os.*;
import java.util.*;
import android.widget.TextView;

/** Run after seeding a synthetic browsable channel on a disposable TV emulator. */
public final class PreviewChecks extends Instrumentation {
    @Override public void onCreate(Bundle args){super.onCreate(args);start();}
    @Override public void onStart(){
        Bundle result=new Bundle();
        Context c=getTargetContext();
        SharedPreferences p=c.getSharedPreferences("home",0);
        try{
            if(!"ranchu".equals(Build.HARDWARE)||Build.VERSION.SDK_INT<26)throw new AssertionError("TV emulator required");
            PreviewChannels.Channel found=null;
            for(PreviewChannels.Channel ch:PreviewChannels.channels(c,new CancellationSignal()))
                if(ch.pkg.equals("local.quiettv.checks"))found=ch;
            if(found==null)throw new AssertionError("No visible synthetic channel");
            p.edit().putBoolean("setup_seen",true).putInt("slide_mode",2).putBoolean("slide_web",false)
                    .putStringSet("slide_sources",Collections.singleton(found.key)).commit();
            ArrayList<PreviewChannels.Entry> rows=PreviewChannels.entries(c,p,new CancellationSignal());
            if(rows.size()!=1||!rows.get(0).title.equals("QuietTV preview"))throw new AssertionError("preview program unavailable");
            if(PreviewChannels.route(c,rows.get(0),p,new CancellationSignal())!=null)throw new AssertionError("unresolved route accepted");
            MainActivity a=(MainActivity)startActivitySync(new Intent(c,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            java.lang.reflect.Field link=MainActivity.class.getDeclaredField("slideLink");link.setAccessible(true);
            long end=SystemClock.uptimeMillis()+15000;boolean[] ok={false};
            while(!ok[0]&&SystemClock.uptimeMillis()<end){
                runOnMainSync(()->{try{
                    TextView label=(TextView)link.get(a);
                    ok[0]=label!=null&&label.isShown()&&label.getText().toString().contains("QuietTV preview")&&label.requestFocus();
                }catch(Exception ignored){}});
                Thread.sleep(150);
            }
            if(!ok[0])throw new AssertionError("poster was not visible or focusable");
            runOnMainSync(()->{try{((TextView)link.get(a)).performLongClick();}catch(Exception e){throw new AssertionError(e);}});
            if(!PreviewChannels.entries(c,p,new CancellationSignal()).isEmpty())throw new AssertionError("hidden item reappeared");
            p.edit().remove("slide_mode").remove("slide_sources").remove("slide_hidden").commit();
            result.putString("passed","preview source, row, route rejection, poster focus and hide");finish(Activity.RESULT_OK,result);
        }catch(Throwable e){result.putString("failed",e.toString());finish(Activity.RESULT_CANCELED,result);}
    }
}
