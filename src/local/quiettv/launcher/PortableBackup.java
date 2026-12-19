package local.quiettv.launcher;

import android.content.*;
import android.net.Uri;
import java.io.*;
import java.util.*;
import org.json.*;

/** Data-only, owner-selected documents. Never import permission grants or local file paths. */
final class PortableBackup {
    static final int SAVE=920, RESTORE=921, RULES=922, HISTORY=923, WALL=924;
    static final int LIMIT=2097152;
    private static final String[] STORES={"home","weather","playback_history","playback_rules"};
    private static final Set<String> SWITCHES=new HashSet<>(Arrays.asList("banners","home_split_rows","home_show_inputs","home_show_favorites","wallpaper_motion","favorites_initialized"));
    static String expected(String key){
        if(SWITCHES.contains(key))return "boolean";
        if(key.equals("favorites")||key.equals("hidden")||key.matches("members_[a-zA-Z0-9_-]{1,100}"))return "set";
        if(key.equals("groups")||key.matches("order_[a-zA-Z0-9_-]{1,100}"))return "string";
        if(key.equals("theme")||key.equals("shade")||key.equals("slide_seconds"))return "int";
        return "";
    }
    static JSONObject item(String type,Object value)throws Exception{return new JSONObject().put("type",type).put("value",value);}
    static JSONObject snapshot(Context c,int mode)throws Exception{
        JSONObject result=new JSONObject().put("quiettv",1);
        JSONObject rules=new JSONObject(c.getSharedPreferences("playback_rules",0).getString("custom","{}"));
        result.put("rules",rules);
        if(mode==RULES)return result;
        JSONObject home=LocalMaintenanceReceiver.export(c.getSharedPreferences("home",0)),filtered=new JSONObject();
        for(Iterator<String> it=home.keys();it.hasNext();){
            String k=it.next();if(!expected(k).isEmpty())filtered.put(k,home.get(k));
        }
        result.put("layout",filtered);
        SharedPreferences weather=c.getSharedPreferences("weather",0);
        result.put("fahrenheit",weather.getBoolean("fahrenheit",false));
        if(weather.contains("place"))result.put("city",new JSONObject(weather.getString("place","{}")));
        if(mode==HISTORY){
            JSONArray a=new JSONArray(c.getSharedPreferences("playback_history",0).getString("records","[]"));
            for(int i=0;i<a.length();i++)a.getJSONObject(i).remove("cover");
            result.put("history",a);
        }
        return result;
    }
    static void write(Context c,Uri uri,int mode)throws Exception{
        if(!"content".equals(uri.getScheme()))throw new IOException();
        byte[] bytes=snapshot(c,mode).toString(2).getBytes("UTF-8");
        if(bytes.length>LIMIT)throw new IOException();
        try(OutputStream out=c.getContentResolver().openOutputStream(uri,"wt")){
            if(out==null)throw new IOException();out.write(bytes);
        }
    }
    static JSONObject read(Context c,Uri uri)throws Exception{
        if(!"content".equals(uri.getScheme()))throw new IOException();
        try(InputStream in=c.getContentResolver().openInputStream(uri);ByteArrayOutputStream buf=new ByteArrayOutputStream()){
            byte[] block=new byte[8192];int count;
            while((count=in.read(block))!=-1){if(buf.size()+count>LIMIT)throw new IOException();buf.write(block,0,count);}
            String text=buf.toString("UTF-8");PlaybackRule.boundedJson(text,24);
            JSONObject data=new JSONObject(text);
            if(data.getInt("quiettv")!=1||data.getJSONObject("rules").length()>16)throw new IOException();
            if(data.has("layout")){
                if(!data.has("fahrenheit")||!(data.get("fahrenheit") instanceof Boolean))throw new IOException();
                checkLayout(data.getJSONObject("layout"));
            }else if(data.has("history")||data.has("city"))throw new IOException();
            if(data.has("history")){
                JSONArray a=data.getJSONArray("history");if(a.length()>8)throw new IOException();
                for(int i=0;i<a.length();i++){
                    JSONObject value=a.getJSONObject(i);value.remove("cover");
                    if(!HistoryStore.decode(value).valid())throw new IOException();
                }
            }
            if(data.has("city")){
                WeatherRepository.Place place=WeatherRepository.Place.read(data.getJSONObject("city"));
                if(place==null||place.name.length()>160||place.area.length()>160||place.country.length()>160||place.zone.length()>100)throw new IOException();
                data.put("city",place.json());
            }
            JSONObject rules=data.getJSONObject("rules");
            for(Iterator<String> it=rules.keys();it.hasNext();){
                String id=it.next();PlaybackRule rule=PlaybackRules.get(c).parse(rules.getString(id));
                if(!id.equals(rule.id))throw new IOException();
            }
            return data;
        }
    }
    static void checkLayout(JSONObject layout)throws Exception{
        if(layout.length()>512||!LocalMaintenanceReceiver.valid(layout,"home"))throw new IOException();
        for(Iterator<String> it=layout.keys();it.hasNext();){
            String k=it.next();JSONObject value=layout.getJSONObject(k);
            String kind=expected(k);if(kind.isEmpty()||!kind.equals(value.getString("type")))throw new IOException();
            if(kind.equals("int")){
                int n=value.getInt("value");
                if(k.equals("theme")?(n<0||n>3):k.equals("shade")?(n<0||n>80):!(n==15||n==30||n==60||n==120))throw new IOException();
            }
            if(kind.equals("string")){
                JSONArray a=new JSONArray(value.getString("value"));if(a.length()>4096)throw new IOException();
                if(k.equals("groups")){
                    HashSet<String> ids=new HashSet<>();if(a.length()>128)throw new IOException();
                    for(int i=0;i<a.length();i++){
                        JSONObject g=a.getJSONObject(i);String id=g.getString("id");
                        if(!id.matches("[a-zA-Z0-9_-]{1,100}")||!ids.add(id)||g.getString("title").length()>160)throw new IOException();
                    }
                    if(!ids.contains("favorites")||!ids.contains("all"))throw new IOException();
                }else for(int i=0;i<a.length();i++)if(!(a.get(i) instanceof String))throw new IOException();
            }
        }
    }
    static void restore(Context c,JSONObject data)throws Exception{
        JSONObject[] stores=new JSONObject[4];
        for(int i=0;i<4;i++)stores[i]=LocalMaintenanceReceiver.export(c.getSharedPreferences(STORES[i],0));
        if(data.has("layout")){
            JSONObject layout=data.getJSONObject("layout");
            for(Iterator<String> it=stores[0].keys();it.hasNext();)if(!expected(it.next()).isEmpty())it.remove();
            for(Iterator<String> it=layout.keys();it.hasNext();){String k=it.next();stores[0].put(k,layout.get(k));}
            stores[1].put("fahrenheit",item("boolean",data.optBoolean("fahrenheit")));
            if(data.has("city")){
                stores[1].put("place",item("string",data.getJSONObject("city").toString()));stores[1].remove("cache");
            }
        }
        if(data.has("history")){
            stores[2].put("records",item("string",data.getJSONArray("history").toString()));
            stores[2].remove("vendor_sessions");
        }
        JSONObject rules=data.getJSONObject("rules");
        JSONObject custom=new JSONObject(c.getSharedPreferences("playback_rules",0).getString("custom","{}"));
        for(Iterator<String> it=rules.keys();it.hasNext();){
            String id=it.next();String raw=rules.getString(id);
            PlaybackRule r=PlaybackRules.get(c).parse(raw),old=PlaybackRules.get(c).find(id);
            if(old!=null&&r.revision<=old.revision)continue;
            if(old!=null)stores[3].put("previous_"+id,item("string",old.json.toString()));
            custom.put(id,raw);stores[3].put("enabled_"+id,item("boolean",false));
        }
        stores[3].put("custom",item("string",custom.toString()));
        for(int i=0;i<3;i++)if(!LocalMaintenanceReceiver.valid(stores[i],STORES[i]))throw new IOException();
        if(!PlaybackRules.validBackup(stores[3]))throw new IOException();
        LocalMaintenanceReceiver.importStores(c,stores);
        PlaybackRules.get(c).reload();
        if(data.has("history"))MediaArtwork.prune(c,true);
        LegacyHistoryListener.refresh();
    }
    private PortableBackup(){}
}
