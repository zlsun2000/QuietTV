package local.quiettv.launcher;

import android.content.*;

/** Reconnect only an existing owner-approved listener after a covering update. */
public final class HistoryReconnectReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c,Intent intent){
        if(intent!=null&&Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction()))GenericMediaHistory.ensureConnected(c);
    }
}
