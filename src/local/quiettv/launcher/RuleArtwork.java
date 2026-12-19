package local.quiettv.launcher;

import android.content.Context;
import org.json.JSONObject;
import java.util.Map;

/** Explicit opt-in. A broadcast never chooses a destination outside the reviewed rule. */
final class RuleArtwork {
    private static MediaArtwork worker;
    static void validate(PlaybackRule rule)throws Exception {
        JSONObject a=rule.json.getJSONObject("artwork");
        PlaybackRule.keys(a,"source,key,httpsHosts");
        PlaybackRule.require(rule.adapter.equals("broadcast") && rule.target.has("certSha256")
                && "field".equals(a.getString("source")),"图片字段仅支持限定应用签名的广播规则");
        String key=PlaybackRule.string(a,"key",100);
        PlaybackRule.require(PlaybackRule.key(key)&&!key.matches("(?i).*(token|password|cookie|auth|credential|account|profile|session|play.?url|stream|media.?url).*"),"请选择公开的封面字段");
        WatchNextArtwork.validatePolicy(a);
        PlaybackRule.require(a.getJSONArray("httpsHosts").length()>0&&!a.getJSONArray("httpsHosts").toString().contains("*"),"请选择具体的图片域名");
    }
    static boolean eligible(Context c,PlaybackRule r){
        if(r.adapter.equals("watch_next"))return WatchNextHistory.eligible(c,r);
        PlaybackRules registry=PlaybackRules.get(c);
        HistoryStore h=new HistoryStore(c);
        return r.json.has("artwork")&&registry.find(r.id)==r&&registry.enabled(r)&&registry.targetStatus(r).isEmpty()
            &&h.enabled()&&h.appEnabled(r.pkg)&&c.getSharedPreferences("home",0).getBoolean("rule_images",false);
    }
    static void receive(Context c,PlaybackRule rule,PlaybackRecord r,Map<String,Object> event){
        if(!rule.json.has("artwork")||!eligible(c,rule))return;
        try{
            JSONObject a=rule.json.getJSONObject("artwork");
            Object raw=event.get(a.getString("key"));
            if(!(raw instanceof String)||WatchNextArtwork.allowed(a,(String)raw)==null)return;
            if(worker==null)worker=new MediaArtwork(c);
            worker.captureWatchNext(r,rule,(String)raw);
        }catch(Exception ignored){}
    }
    private RuleArtwork(){}
}
