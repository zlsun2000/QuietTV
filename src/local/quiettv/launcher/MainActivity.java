package local.quiettv.launcher;

import android.app.*;
import android.os.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.hardware.display.DisplayManager;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.provider.Settings;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Native TV UI; independently implemented, with FLauncher and Emotn UI references. */
public class MainActivity extends Activity {
    private static final int WHITE=0xfff2f5fa, MUTED=0xffa9b6c7;
    private SharedPreferences prefs;
    private Set<String> hidden, favorites;
    private final ArrayList<App> apps=new ArrayList<>();
    private final ArrayList<Group> groups=new ArrayList<>();
    private final ArrayList<ArrayList<View>> focusRows=new ArrayList<>();
    private final ArrayList<CardRow> cardRows=new ArrayList<>();
    private final ArrayList<SectionHeading> sectionHeadings=new ArrayList<>();
    private final HashMap<String,App> appMap=new HashMap<>();
    private final Handler handler=new Handler();
    private final ExecutorService storageWorker=Executors.newSingleThreadExecutor();
    private FrameLayout root;
    private SlideShow slides;
    private TextView slideLink;
    private boolean slidePlaying;
    boolean isHomeVisible(){return foreground;}
    File wallpaperLibrary(){return wallpapers.library();}
    void slideVisible(boolean visible){
        if(slidePlaying==visible)return;
        slidePlaying=visible;
        if(visible)wallpapers.pause();else if(foreground)wallpapers.resume();
    }
    private HiResSurface highResolution;
    private HiResSurface dialogHighResolution;
    private boolean highResolutionConfigured;
    private String displaySignature="";
    private DisplayManager displayManager;
    private final DisplayManager.DisplayListener displayListener=new DisplayManager.DisplayListener(){
        public void onDisplayAdded(int id){}
        public void onDisplayRemoved(int id){}
        public void onDisplayChanged(int id){
            if(id!=getWindowManager().getDefaultDisplay().getDisplayId()||!foreground||desktopPage==null)return;
            if(!displaySignature.equals(currentDisplaySignature()))refreshHomeLayout();
        }
    };
    private LinearLayout desktopPage;
    private LinearLayout content;
    private CardScroll scroll;
    private TextView clock,dateLabel,selectionTitle,selectionSubtitle;
    private Dialog sheet;
    private ControlCenter controlCenter;
    private boolean controlWarmScheduled;
    private boolean controlWarmDone,controlCenterStale;
    private ControlCenter.Position controlPosition;

    private NetworkStatus networkStatus = NetworkStatus.UNKNOWN;
    private boolean networkWasOffline;
    private Tool networkButton;
    private boolean networkReceiverRegistered;
    private final HashMap<String,Integer> settingsFocus=new HashMap<>();
    private Runnable settingsReturn;
    private boolean settingsOpen;
    private String selected="",moving="";
    private boolean verticalFocusTransition;
    private boolean manage=false;
    private int gridColumns=5,theme=0;
    private float uiScale=1.5f;
    private int designWidth=1280;
    private InputSources inputSources;
    private UiConfig ui;
    private Wallpapers wallpapers;
    private WeatherRepository weather;
    private WeatherButton weatherButton;
    private HistoryStore history;
    private Covers covers;
    private BiliMetadata biliMetadata;
    private boolean historyReceiverRegistered,legacyHistoryOwned;
    private String historyLayout="";
    private final HashMap<String,String> recordActions=new HashMap<>();
    private final BroadcastReceiver historyChanged=new BroadcastReceiver(){public void onReceive(Context c,Intent i){if(foreground&&prefs!=null&&!manage){refreshHistoryCards();if(biliMetadata!=null)biliMetadata.refresh();}}};
    private boolean foreground=false,startupShown=false,unlockReceiverRegistered=false,packageReceiverRegistered=false,timeReceiverRegistered=false,appsDirty=true,appsLoading=false,appsUiDirty=true;
    private final Runnable waitForUnlock=new Runnable(){public void run(){if(foreground&&prefs==null)resumeHome();}};
    private final Runnable resizeHome=new Runnable(){public void run(){if(!foreground||prefs==null||root==null)return;int w=root.getWidth(),h=root.getHeight();if(w<=0||h<=0)return;float scale=UiMetrics.scale(w,h);int units=UiMetrics.units(w,h);if(Math.abs(uiScale-scale)>.001f||designWidth!=units){uiScale=scale;designWidth=units;invalidateControlCenter();render();}}};
    private final BroadcastReceiver userUnlockReceiver=new BroadcastReceiver(){public void onReceive(Context c,Intent i){if(Intent.ACTION_USER_UNLOCKED.equals(i.getAction())&&foreground&&prefs==null)resumeHome();}};
    private static class App {String pkg,name;Intent intent;Drawable icon,banner;int color;InputSources.Port port;}
    private static class Group {String id,title;boolean row;Group(String i,String t,boolean r){id=i;title=t;row=r;}}
    private final BroadcastReceiver packagesChanged=new BroadcastReceiver(){public void onReceive(Context c,Intent i){appsDirty=true;if(foreground&&prefs!=null){handler.removeCallbacks(reloadApps);handler.postDelayed(reloadApps,400);}}};
    private final Runnable reloadApps=new Runnable(){public void run(){if(foreground&&prefs!=null)loadApps();}};
    private final BroadcastReceiver timeChanged=new BroadcastReceiver(){public void onReceive(Context c,Intent i){tickClock();}};
    private final BroadcastReceiver networkChanged = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { refreshNetworkStatus(); }
    };
    private final Runnable tick=new Runnable(){public void run(){tickClock();refreshNetworkStatus();refreshInputs();handler.postDelayed(this,60000);}};

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        if(state!=null)selected=state.getString("quiettv.focus","");
        ui=UiConfig.load(this);
        updateUiMetrics();
        getWindow().getDecorView().setSystemUiVisibility(5894);
        displayManager=(DisplayManager)getSystemService(DISPLAY_SERVICE);
        if(displayManager!=null)displayManager.registerDisplayListener(displayListener,handler);
        if(Build.VERSION.SDK_INT>=24){registerReceiver(userUnlockReceiver,new IntentFilter(Intent.ACTION_USER_UNLOCKED));unlockReceiverRegistered=true;}
        IntentFilter timeFilter=new IntentFilter();timeFilter.addAction(Intent.ACTION_TIME_CHANGED);timeFilter.addAction(Intent.ACTION_TIMEZONE_CHANGED);timeFilter.addAction(Intent.ACTION_DATE_CHANGED);registerReceiver(timeChanged,timeFilter);timeReceiverRegistered=true;
    }
    private boolean userStorageReady(){if(Build.VERSION.SDK_INT<24)return true;UserManager users=(UserManager)getSystemService(USER_SERVICE);return users!=null&&users.isUserUnlocked();}
    private void updateUiMetrics(){
        android.util.DisplayMetrics metrics=new android.util.DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(metrics);
        int w=getWindow().getDecorView().getWidth(),h=getWindow().getDecorView().getHeight();
        if(w<=0||h<=0){w=metrics.widthPixels;h=metrics.heightPixels;}
        if(w>0&&h>0){uiScale=UiMetrics.scale(w,h);designWidth=UiMetrics.units(w,h);}
    }
    private void initHome(){
        // Existing credential-protected preferences and media stay in place.
        // Never access them before Android finishes unlocking the user.
        prefs=getSharedPreferences("home",MODE_PRIVATE);
        boolean freshInstall=!prefs.contains("config_schema")&&prefs.getAll().isEmpty();
        if(!prefs.contains("config_schema")){boolean existing=!prefs.getAll().isEmpty();prefs.edit().putInt("config_schema",1).putBoolean("setup_seen",existing).apply();}
        hidden=new HashSet<>(prefs.getStringSet("hidden",Collections.<String>emptySet()));
        favorites=new HashSet<>(prefs.getStringSet("favorites",Collections.<String>emptySet()));
        theme=prefs.getInt("theme",0);inputSources=new InputSources(this);inputSources.observe(this::applyInputScan);wallpapers=new Wallpapers(this,prefs);slides=new SlideShow(this);loadGroups();
        if(freshInstall&&!prefs.contains("wallpaper_motion")&&isLowRamDevice())prefs.edit().putBoolean("wallpaper_motion",false).apply();
        history=new HistoryStore(this);legacyHistoryOwned=LegacyHistoryListener.acquire(this);covers=new Covers(this);biliMetadata=new BiliMetadata(this);
        weather=new WeatherRepository(this,new WeatherRepository.Changed(){public void changed(){if(weatherButton!=null)weatherButton.invalidate();}});
        registerReceiver(historyChanged,new IntentFilter(HistoryStore.CHANGED),"local.quiettv.launcher.permission.INTERNAL",null);historyReceiverRegistered=true;
        IntentFilter packages=new IntentFilter();packages.addAction(Intent.ACTION_PACKAGE_ADDED);packages.addAction(Intent.ACTION_PACKAGE_REMOVED);packages.addAction(Intent.ACTION_PACKAGE_CHANGED);packages.addAction(Intent.ACTION_PACKAGE_REPLACED);packages.addDataScheme("package");registerReceiver(packagesChanged,packages);packageReceiverRegistered=true;
    }
    private void resumeHome(){
        handler.removeCallbacks(waitForUnlock);
        getWindow().getDecorView().setSystemUiVisibility(5894);updateUiMetrics();
        if(prefs==null){
            if(!userStorageReady()){showStartup();handler.postDelayed(waitForUnlock,750);return;}
            initHome();
        }
        confirmHomeKeyReturn(getIntent());GenericMediaHistory.ensureConnected(this);WatchNextHistory.refresh();
        boolean needsRender=appsDirty||appsUiDirty||root==null;loadApps();wallpapers.resume();slides.resume();weather.start();if(needsRender)render();else refreshHistoryCards();scheduleControlWarmup();handler.removeCallbacks(tick);tick.run();
        if(!prefs.getBoolean("setup_seen",false))handler.post(()->{if(foreground&&sheet==null){prefs.edit().putBoolean("setup_seen",true).apply();showSetup();}});
    }
    private void showStartup(){
        if(startupShown)return;startupShown=true;
        root=new FrameLayout(this);root.setBackgroundColor(0xff09131d);
        ImageView background=new ImageView(this);background.setScaleType(ImageView.ScaleType.CENTER_CROP);
        BitmapFactory.Options options=new BitmapFactory.Options();options.inScaled=false;
        background.setImageBitmap(BitmapFactory.decodeResource(getResources(),R.raw.nature_lake,options));
        root.addView(background,new FrameLayout.LayoutParams(-1,-1));
        View shade=new View(this);shade.setBackgroundColor(0x66040b13);root.addView(shade,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout label=new LinearLayout(this);label.setOrientation(LinearLayout.VERTICAL);label.setGravity(Gravity.CENTER);
        label.addView(text(getString(R.string.app_name),40,WHITE));label.addView(text(getString(R.string.loading_desktop),18,WHITE));
        root.addView(label,new FrameLayout.LayoutParams(-1,-1));setContentView(root);
    }
    @Override public void onResume(){super.onResume();foreground=true;if(highResolution!=null)highResolution.setVisibility(View.VISIBLE);startNetworkStatus();confirmHomeKeyReturn(getIntent());resumeHome();if(desktopPage!=null&&!displaySignature.equals(currentDisplaySignature()))refreshHomeLayout();if(settingsReturn!=null&&prefs!=null){Runnable page=settingsReturn;settingsReturn=null;page.run();}}
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);confirmHomeKeyReturn(intent);}
    private void confirmHomeKeyReturn(Intent intent){if(intent!=null&&intent.getBooleanExtra("quiettv.home_key_request",false)&&prefs!=null){prefs.edit().putLong("home_key_last_return",System.currentTimeMillis()).remove("home_key_pending").apply();intent.removeExtra("quiettv.home_key_request");}}
    boolean isLowRamDevice(){try{android.app.ActivityManager manager=(android.app.ActivityManager)getSystemService(ACTIVITY_SERVICE);return manager!=null&&manager.isLowRamDevice();}catch(Exception ignored){return false;}}
    @Override public void onPause(){foreground=false;slidePlaying=false;if(slides!=null)slides.pause();if(highResolution!=null)highResolution.setVisibility(View.INVISIBLE);stopNetworkStatus();handler.removeCallbacks(waitForUnlock);handler.removeCallbacks(resizeHome);handler.removeCallbacks(tick);if(weather!=null)weather.stop();if(wallpapers!=null)wallpapers.pause();super.onPause();}
    @Override public void onSaveInstanceState(Bundle out){out.putString("quiettv.focus",selected);super.onSaveInstanceState(out);}
    @Override public void onTrimMemory(int level){super.onTrimMemory(level);if(wallpapers!=null)wallpapers.trimMemory(level);if(highResolution!=null&&level>=android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)highResolution.releaseCache();if(foreground&&level>=android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL&&level<android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)disableHighResolution();if(level>=android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)invalidateControlCenter();}
    @Override public void onDestroy(){if(slides!=null)slides.dispose();settingsReturn=null;if(sheet!=null){sheet.setOnCancelListener(null);sheet.dismiss();}if(displayManager!=null)displayManager.unregisterDisplayListener(displayListener);handler.removeCallbacks(waitForUnlock);handler.removeCallbacks(resizeHome);handler.removeCallbacks(tick);handler.removeCallbacks(reloadApps);if(unlockReceiverRegistered)unregisterReceiver(userUnlockReceiver);if(timeReceiverRegistered)unregisterReceiver(timeChanged);if(historyReceiverRegistered)unregisterReceiver(historyChanged);if(legacyHistoryOwned){LegacyHistoryListener.release();legacyHistoryOwned=false;}if(packageReceiverRegistered)unregisterReceiver(packagesChanged);storageWorker.shutdownNow();if(inputSources!=null)inputSources.dispose();if(weather!=null)weather.dispose();if(covers!=null)covers.dispose();if(biliMetadata!=null)biliMetadata.dispose();if(wallpapers!=null)wallpapers.dispose();super.onDestroy();}
    int dp(float n){return Math.round(n*uiScale);}
    int sp(float n){return Math.round(dp(n)*getResources().getConfiguration().fontScale);}
    TextView text(String value,int size,int color){TextView t=new TextView(this);t.setText(value);t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,sp(size));t.setTextColor(color);t.setFontFeatureSettings("kern");t.setIncludeFontPadding(false);return t;}
    TextView wallpaperText(String value, int size, int color) {
        TextView view = text(value, size, color);
        view.setShadowLayer(dp(size >= 26 ? 5 : 3), 0, dp(1), 0xeb040b13);
        return view;
    }

    private void startNetworkStatus() {
        if (!networkReceiverRegistered) {
            try {
                registerReceiver(networkChanged, new IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION));
                networkReceiverRegistered = true;
            } catch (RuntimeException ignored) {
                // The existing clock tick also refreshes status on restricted firmware.
            }
        }
        refreshNetworkStatus();
    }

    private void stopNetworkStatus() {
        if (networkReceiverRegistered) {
            unregisterReceiver(networkChanged);
            networkReceiverRegistered = false;
        }
    }

    private void refreshNetworkStatus() {
        if (!foreground) return;
        NetworkStatus current = NetworkStatus.read(this);
        if (current == networkStatus) return;
        if (current == NetworkStatus.OFFLINE) networkWasOffline = true;
        else if (networkWasOffline && current != NetworkStatus.UNKNOWN) {
            networkWasOffline = false;
            WatchNextHistory.networkRestored();
            if (covers != null) {
                covers.retryLocal();
                for (ArrayList<View> row : focusRows)
                    for (View tile : row) if (tile instanceof RecentTile) tile.invalidate();
            }
        }
        networkStatus = current;
        if (networkButton != null) networkButton.update(getString(current.label), current.glyph);
        if (controlCenter != null) controlCenter.refresh(ControlCenter.Section.NETWORK);
    }
    void loadGroups(){
        groups.clear();try{JSONArray a=new JSONArray(prefs.getString("groups","[]"));for(int i=0;i<a.length();i++){JSONObject o=a.getJSONObject(i);groups.add(new Group(o.getString("id"),o.getString("title"),o.optBoolean("row")));}}catch(JSONException ignored){}
        if(groups.isEmpty()){groups.add(new Group("favorites",getString(R.string.group_favorites),true));groups.add(new Group("all",getString(R.string.group_all_apps),false));}
        if(findGroup("inputs")==null)groups.add(Math.max(0,groups.size()-1),new Group("inputs",getString(R.string.group_inputs),true));
        if(findGroup("recent")==null){int at=0;while(at<groups.size()&&groups.get(at).id.equals("favorites"))at++;groups.add(at,new Group("recent",getString(R.string.heading_continue_playing),true));}
    }
    void saveGroups(){
        JSONArray a=new JSONArray();for(Group g:groups){JSONObject o=new JSONObject();try{o.put("id",g.id);o.put("title",g.title);o.put("row",g.row);a.put(o);}catch(JSONException ignored){}}prefs.edit().putString("groups",a.toString()).apply();
    }
    void save(){prefs.edit().putStringSet("hidden",new HashSet<>(hidden)).putStringSet("favorites",new HashSet<>(favorites)).apply();}
    void loadApps(){
        if(!appsDirty||appsLoading)return;appsDirty=false;appsLoading=true;final PackageManager pm=getPackageManager();final String ownPackage=getPackageName();
        if(inputSources!=null)inputSources.scanAsync(this::applyInputScan);
        try{storageWorker.execute(()->{final ArrayList<App> found=new ArrayList<>();final HashSet<String> seen=new HashSet<>();for(String category:new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER,Intent.CATEGORY_LAUNCHER}){
            List<ResolveInfo> matches;try{matches=pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(category),0);}catch(Exception ignored){continue;}
            for(ResolveInfo ri:matches){if(ri==null||ri.activityInfo==null)continue;String pkg=ri.activityInfo.packageName;if(pkg==null||pkg.equals(ownPackage)||seen.contains(pkg))continue;try{ApplicationInfo ai=pm.getApplicationInfo(pkg,0);if(!ai.enabled||!ri.activityInfo.enabled)continue;CharSequence label=ri.loadLabel(pm);Drawable icon=ri.loadIcon(pm);if(label==null||icon==null)continue;App app=new App();app.pkg=pkg;app.name=label.toString();app.icon=icon;try{app.banner=ri.activityInfo.loadBanner(pm);}catch(Exception ignored){}app.color=iconColor(icon);app.intent=new Intent(Intent.ACTION_MAIN).addCategory(category).setComponent(new ComponentName(pkg,ri.activityInfo.name)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);found.add(app);seen.add(pkg);}catch(Exception ignored){}}
        }Collections.sort(found,new Comparator<App>(){public int compare(App a,App b){return a.name.compareToIgnoreCase(b.name);}});handler.post(()->{appsLoading=false;if(isFinishing()||isDestroyed())return;if(appsDirty){loadApps();return;}ArrayList<App> currentInputs=appsSnapshotInputs();appMap.clear();apps.clear();for(App app:found){appMap.put(app.pkg,app);apps.add(app);}for(App current:currentInputs){appMap.put(current.pkg,current);apps.add(current);}Collections.sort(apps,new Comparator<App>(){public int compare(App a,App b){return a.name.compareToIgnoreCase(b.name);}});if(!prefs.getBoolean("favorites_initialized",false)){if(!prefs.contains("favorites")){for(App app:apps)if(app.port==null&&!hidden.contains(app.pkg)){favorites.add(app.pkg);break;}}save();prefs.edit().putBoolean("favorites_initialized",true).apply();}appsUiDirty=true;if(foreground)render();});});}catch(Exception ignored){appsLoading=false;appsDirty=true;}
    }
    private ArrayList<App> appsSnapshotInputs(){ArrayList<App> result=new ArrayList<>();for(App old:apps)if(old.port!=null){App current=new App();current.port=old.port;current.pkg=old.pkg;current.name=old.name;current.color=old.color;current.intent=old.port.intent;result.add(current);}return result;}
    int iconColor(Drawable icon){
        try{Bitmap b=Bitmap.createBitmap(12,12,Bitmap.Config.ARGB_8888);Canvas c=new Canvas(b);Rect old=new Rect(icon.getBounds());icon.setBounds(0,0,12,12);icon.draw(c);icon.setBounds(old);long r=0,g=0,bl=0,n=0;
            for(int x=0;x<12;x++)for(int y=0;y<12;y++){int p=b.getPixel(x,y);if(Color.alpha(p)>100){r+=Color.red(p);g+=Color.green(p);bl+=Color.blue(p);n++;}}b.recycle();if(n>0)return Color.rgb((int)(r/n*.52+18),(int)(g/n*.52+18),(int)(bl/n*.52+18));
        }catch(Exception ignored){}return 0xff30435a;
    }
    ArrayList<App> groupApps(Group group,boolean includeHidden){
        Set<String> members=group.id.equals("favorites")?favorites:prefs.getStringSet("members_"+group.id,Collections.<String>emptySet());ArrayList<App> result=new ArrayList<>();
        for(App a:apps){if(!includeHidden&&hidden.contains(a.pkg))continue;if(group.id.equals("inputs")?a.port!=null:group.id.equals("all")?a.port==null:members.contains(a.pkg))result.add(a);}
        final ArrayList<String> order=readOrder(group.id);Collections.sort(result,new Comparator<App>(){public int compare(App a,App b){int ai=order.indexOf(a.pkg),bi=order.indexOf(b.pkg);if(ai<0)ai=Integer.MAX_VALUE;if(bi<0)bi=Integer.MAX_VALUE;if(ai!=bi)return Integer.compare(ai,bi);if(group.id.equals("inputs"))return InputSources.compare(a.port,b.port);return a.name.compareToIgnoreCase(b.name);}});return result;
    }
    private ArrayList<App> homeApps(Group group) {
        ArrayList<App> items = groupApps(group, false);
        if (!prefs.getBoolean("home_show_inputs", true)) {
            for (Iterator<App> it = items.iterator(); it.hasNext();) {
                if (it.next().port != null) it.remove();
            }
        }
        return items;
    }
    ArrayList<String> readOrder(String id){ArrayList<String> a=new ArrayList<>();try{JSONArray j=new JSONArray(prefs.getString("order_"+id,"[]"));for(int i=0;i<j.length();i++)a.add(j.getString(i));}catch(JSONException ignored){}return a;}
    void saveOrder(Group g,ArrayList<App> list){JSONArray a=new JSONArray();for(App item:list)a.put(item.pkg);for(String p:readOrder(g.id))if(!containsPackage(list,p))a.put(p);prefs.edit().putString("order_"+g.id,a.toString()).apply();}
    boolean containsPackage(ArrayList<App> list,String p){for(App a:list)if(a.pkg.equals(p))return true;return false;}

    void render(){
        appsUiDirty=false;
        // Adding fresh focusable views may trigger Android's automatic initial focus.
        // Keep the requested card stable while those focus callbacks rebuild the page.
        final String desiredSelection=selected;
        refreshRecordActions();
        boolean newRoot=desktopPage==null;
        if(newRoot)root=new HomeLayer(this);else root.removeView(desktopPage);
        slideVisible(false);wallpapers.attach(root,theme);LinearLayout page=new LinearLayout(this);desktopPage=page;page.setOrientation(LinearLayout.VERTICAL);root.addView(page,new FrameLayout.LayoutParams(-1,-1));if(newRoot)setContentView(root);
        final FrameLayout measuredRoot=root;
        if(newRoot)root.addOnLayoutChangeListener(new View.OnLayoutChangeListener(){public void onLayoutChange(View v,int l,int t,int r,int b,int oldL,int oldT,int oldR,int oldB){if(root==measuredRoot&&foreground&&r>l&&b>t){handler.removeCallbacks(resizeHome);handler.post(resizeHome);}}});
        focusRows.clear();cardRows.clear();sectionHeadings.clear();gridColumns=ui.columns;
        LinearLayout header=new LinearLayout(this);header.setGravity(Gravity.CENTER_VERTICAL);header.setPadding(dp(48),dp(12),dp(48),dp(6));
        TextView brand = wallpaperText(getString(R.string.app_name), ui.brandSize, WHITE);
        brand.setLetterSpacing(.12f);
        brand.setTypeface(Typeface.create("sans-serif-medium", 0));
        fitLine(brand, getString(R.string.app_name), ui.brandSize, 76);
        header.addView(brand, new LinearLayout.LayoutParams(dp(76), -2));
        ArrayList<View> tools = new ArrayList<>();
        weatherButton = null;
        if (weather.enabled()) {
            weatherButton = new WeatherButton(this, weather, this::showWeather);
            header.addView(weatherButton, new LinearLayout.LayoutParams(dp(ui.weatherWidth), dp(42)));
            tools.add(weatherButton);
        }
        header.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        networkButton = tool(getString(networkStatus.label), "network-status", networkStatus.glyph,
                () -> showControlCenter(ControlCenter.Section.NETWORK));
        tools.add(networkButton);
        header.addView(networkButton);
        Tool controlButton = tool(getString(R.string.control_center), "home-settings",
                UiIcon.Glyph.SETTINGS, this::showControlCenter);
        tools.add(controlButton);
        header.addView(controlButton);
        focusRows.add(tools);
        page.addView(header,new LinearLayout.LayoutParams(-1,dp(54)));
        LinearLayout hero=new LinearLayout(this);hero.setGravity(Gravity.BOTTOM);hero.setPadding(dp(48),0,dp(48),dp(8));
        LinearLayout timeBlock=new LinearLayout(this);timeBlock.setOrientation(LinearLayout.VERTICAL);clock=wallpaperText("",ui.clockSize,WHITE);clock.setTypeface(Typeface.create("sans-serif-light",0));timeBlock.addView(clock);
        dateLabel=wallpaperText("",14,0xffe0e9ee);LinearLayout.LayoutParams dateLp=new LinearLayout.LayoutParams(-2,-2);dateLp.topMargin=dp(4);timeBlock.addView(dateLabel,dateLp);hero.addView(timeBlock,new LinearLayout.LayoutParams(dp(200),-2));
        slideLink=wallpaperText("",17,WHITE);
        slideLink.setFocusable(true);slideLink.setMaxLines(2);slideLink.setEllipsize(TextUtils.TruncateAt.END);
        slideLink.setGravity(Gravity.CENTER_VERTICAL);slideLink.setPadding(dp(15),dp(7),dp(15),dp(7));
        slideLink.setBackgroundColor(0x8805111d);
        FrameLayout slot=new FrameLayout(this);slot.addView(slideLink,new FrameLayout.LayoutParams(-1,-2,Gravity.CENTER_VERTICAL));
        hero.addView(slot,new LinearLayout.LayoutParams(0,dp(78),1));
        slides.attach(wallpapers.backgroundLayer(),slideLink);
        if(prefs.getInt("slide_mode",0)==2)focusRows.add(new ArrayList<View>(Collections.singletonList(slideLink)));
        LinearLayout details=new LinearLayout(this);details.setOrientation(LinearLayout.VERTICAL);details.setGravity(Gravity.END);selectionTitle=wallpaperText("",26,WHITE);selectionTitle.setSingleLine(true);boolean titleMotion=android.os.Build.VERSION.SDK_INT<26||android.animation.ValueAnimator.areAnimatorsEnabled();selectionTitle.setEllipsize(titleMotion?TextUtils.TruncateAt.MARQUEE:TextUtils.TruncateAt.END);selectionTitle.setMarqueeRepeatLimit(1);selectionTitle.setSelected(titleMotion);selectionTitle.setGravity(Gravity.END);selectionTitle.setTypeface(Typeface.create("sans-serif-medium",0));details.addView(selectionTitle);
        selectionSubtitle=wallpaperText("",12,0xffd7e4eb);selectionSubtitle.setSingleLine(true);selectionSubtitle.setEllipsize(TextUtils.TruncateAt.END);LinearLayout.LayoutParams detailLp=new LinearLayout.LayoutParams(-2,-2);detailLp.topMargin=dp(7);details.addView(selectionSubtitle,detailLp);hero.addView(details,new LinearLayout.LayoutParams(dp(490),-2));Paint.FontMetrics clockMetrics=clock.getPaint().getFontMetrics(),dateMetrics=dateLabel.getPaint().getFontMetrics();int heroHeight=Math.max(dp(96),(int)Math.ceil(clockMetrics.bottom-clockMetrics.top+dateMetrics.bottom-dateMetrics.top+dp(12)));page.addView(hero,new LinearLayout.LayoutParams(-1,heroHeight));
        scroll=new CardScroll(this);scroll.setFillViewport(true);scroll.setVerticalScrollBarEnabled(false);scroll.setClipChildren(true);scroll.setClipToPadding(true);scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);content=new LinearLayout(this);content.setOrientation(LinearLayout.VERTICAL);content.setPadding(dp(36),dp(12),dp(36),dp(25));content.setClipChildren(false);content.setClipToPadding(false);scroll.addView(content);page.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        if (manage) {
            addCategory(findGroup("inputs"), "整理输入源", true);
            addCategory(findGroup("all"), "整理应用", true);
        } else {
            renderHomeRows();
        }
        configureHighResolution(page);
        historyLayout=historyFingerprint();View target=desiredSelection.isEmpty()?null:root.findViewWithTag(desiredSelection);if(target==null)for(ArrayList<View> row:focusRows){if(!row.isEmpty()&&row.get(0).getParent() instanceof CardRow){target=row.get(0);break;}}if(target==null)target=tools.get(0);target.requestFocus();tickClock();
        scheduleControlWarmup();
    }

    private void renderHomeRows() {
        boolean split = prefs.getBoolean("home_split_rows", false);
        boolean showFavorites = prefs.getBoolean("home_show_favorites", true);
        boolean showInputs = prefs.getBoolean("home_show_inputs", true);
        Group favoriteGroup = findGroup("favorites");
        ArrayList<PlaybackRecord> records = history.visible();
        ArrayList<App> topFavorites = !split && showFavorites && favoriteGroup != null && !records.isEmpty()
                ? homeApps(favoriteGroup) : null;
        boolean primary = topFavorites != null && !topFavorites.isEmpty();
        if (primary) addPrimary(favoriteGroup, topFavorites, records);

        boolean recentAdded = primary;
        for (Group group : groups) {
            if (group.id.equals("favorites") && (primary || !showFavorites)) continue;
            if (group.id.equals("inputs") && !showInputs) continue;
            if (group.id.equals("recent")) {
                if (split) {
                    addRecent();
                    recentAdded = true;
                }
                continue;
            }
            if (!split && !recentAdded && !group.id.equals("favorites")) {
                addRecent();
                recentAdded = true;
            }
            addCategory(group, group.title, false);
        }
        if (!recentAdded) addRecent();
    }
    Group findGroup(String id){for(Group g:groups)if(g.id.equals(id))return g;return null;}
    // The first band groups applications and one complete content card side by side.
    // Both panes share vertical visibility and a single left/right focus sequence.
    void addPrimary(Group favoriteGroup, ArrayList<App> favoriteApps, ArrayList<PlaybackRecord> records) {
        LinearLayout band=new LinearLayout(this);band.setOrientation(LinearLayout.HORIZONTAL);band.setClipChildren(false);band.setClipToPadding(false);
        int available=designWidth-72,leftWidth=Math.round((available-24)*ui.favoriteRatio),rightWidth=available-24-leftWidth;
        LinearLayout left=new LinearLayout(this);left.setOrientation(LinearLayout.VERTICAL);left.setClipChildren(false);band.addView(left,new LinearLayout.LayoutParams(dp(leftWidth),-2));
        LinearLayout right=new LinearLayout(this);right.setOrientation(LinearLayout.VERTICAL);right.setClipChildren(false);LinearLayout.LayoutParams rightLp=new LinearLayout.LayoutParams(dp(rightWidth),-2);rightLp.leftMargin=dp(24);band.addView(right,rightLp);
        SectionHeading leftHeading=primaryHeading(getString(R.string.heading_favorite_apps),favoriteApps.size()+" 个应用"),rightHeading=primaryHeading(getString(R.string.heading_continue_playing),records.size()+" 项");left.addView(leftHeading);right.addView(rightHeading);
        PaneStrip appStrip=new PaneStrip(this);
        CardRow appRow=new CardRow(this);appRow.visibilityBand=band;appRow.heading=leftHeading;leftHeading.row=appRow;appRow.setPadding(dp(12),dp(6),dp(12),dp(10));appRow.setClipChildren(false);appRow.setClipToPadding(false);cardRows.add(appRow);
        ArrayList<View> focuses=new ArrayList<>();int appWidth=(leftWidth-24-18)/2;
        for(int index=0;index<favoriteApps.size();index++){Tile tile=makeTile(favoriteApps.get(index),favoriteGroup);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(appWidth),dp(appWidth*9f/16+27));lp.rightMargin=index<favoriteApps.size()-1?dp(18):0;appRow.addView(tile,lp);focuses.add(tile);}
        appStrip.addView(appRow);left.addView(appStrip,new LinearLayout.LayoutParams(dp(leftWidth),-2));
        RecentStrip recentStrip=new RecentStrip(this);CardRow recentRow=new CardRow(this);recentRow.visibilityBand=band;recentRow.heading=rightHeading;rightHeading.row=recentRow;recentRow.setPadding(dp(12),dp(6),dp(12),dp(10));recentRow.setClipChildren(false);recentRow.setClipToPadding(false);cardRows.add(recentRow);int recentWidth=rightWidth-24;
        for(int index=0;index<records.size();index++){RecentTile tile=recentTile(records.get(index));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(recentWidth),dp(recentWidth*9f/16+50));lp.rightMargin=index<records.size()-1?dp(24):0;recentRow.addView(tile,lp);focuses.add(tile);}
        recentStrip.addView(recentRow);right.addView(recentStrip,new LinearLayout.LayoutParams(dp(rightWidth),-2));content.addView(band);focusRows.add(focuses);content.addView(new View(this),new LinearLayout.LayoutParams(1,dp(14)));
    }
    SectionHeading primaryHeading(String title, String count) {
        SectionHeading heading = new SectionHeading(this);
        sectionHeadings.add(heading);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.setPaddingRelative(dp(12), 0, dp(12), dp(4));
        TextView label = wallpaperText(title, 17, WHITE);
        label.setTypeface(Typeface.create("sans-serif-medium", 0));
        heading.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        heading.addView(wallpaperText(count, 11, 0xffd1dfe7));
        return heading;
    }
    RecentTile recentTile(final PlaybackRecord record){RecentTile tile=new RecentTile(this,record,covers);tile.setId(View.generateViewId());tile.setOnClickListener(v->resumeRecord(record));tile.setOnLongClickListener(v->{panel(getString(R.string.heading_continue_playing),record.title+"\n"+record.service()+" · "+record.details()+(record.generic()?"\n应用提供的播放信息；重启后能否续播由原应用决定":""),new String[]{recordAction(record),"从桌面移除",record.apple()?"打开 Apple Music":record.bili()?"B 站全部历史":"打开 "+record.service()},new Choice(){public void pick(int i){if(i==0)resumeRecord(record);else if(i==1){history.remove(record.key());render();}else if(record.bili())openBiliHistory();else openPackage(record.source);}},true);return true;});return tile;}
    void refreshRecordActions(){recordActions.clear();recordActions.putAll(GenericMediaHistory.actions(this,history.visible()));}
    String recordAction(PlaybackRecord r){String value=recordActions.get(r.key());return value==null?r.actionLabel():value;}
    String historyFingerprint(){StringBuilder key=new StringBuilder();ArrayList<PlaybackRecord> visible=history.visible();for(PlaybackRecord r:visible)key.append(r.key()).append('\n').append(r.title).append('\n').append(r.episode).append('\n').append(r.cover).append('\n').append(r.command).append('\n').append(r.routeId).append('\n').append(r.episodeId).append('\n').append(r.routeChannel).append('\n').append(r.sourceLabel).append('\n').append(r.audio).append('\n').append(r.ruleId).append('\n').append(r.ruleData).append('\n');if(visible.isEmpty())key.append("empty:").append(history.enabled()).append(':').append(history.genericEnabled()).append(':').append(GenericMediaHistory.lowRamListenerUnsupported(this)).append(':').append(GenericMediaHistory.permission(this)).append(':').append(history.list().isEmpty());return key.toString();}
    void refreshHistoryCards(){if(!historyLayout.equals(historyFingerprint())){render();return;}refreshRecordActions();HashMap<String,PlaybackRecord> latest=new HashMap<>();for(PlaybackRecord r:history.visible())latest.put(r.key(),r);for(ArrayList<View> row:focusRows)for(View view:row)if(view instanceof RecentTile){PlaybackRecord current=((RecentTile)view).record,fresh=latest.get(current.key());if(fresh!=null){current.position=fresh.position;current.duration=fresh.duration;current.positionKnown=fresh.positionKnown;current.updated=fresh.updated;((RecentTile)view).updateDescription();view.invalidate();}}View focused=getCurrentFocus();if(focused instanceof RecentTile)updateSelection(focused);}
    void resumeRecord(PlaybackRecord record){GenericMediaHistory.open(this,record);}
    void addRecent(){
        if (!history.enabled()) return;
        ArrayList<PlaybackRecord> records=history.visible();
        SectionHeading heading = primaryHeading(getString(R.string.heading_continue_playing), records.size()+" 项");
        content.addView(heading);
        if(records.isEmpty()){int message;if(!history.genericEnabled())message=R.string.empty_recent_detection_off;else if(GenericMediaHistory.lowRamListenerUnsupported(this))message=R.string.empty_recent_unsupported;else if(!GenericMediaHistory.permission(this))message=R.string.empty_recent_permission;else message=history.list().isEmpty()?R.string.empty_recent_none:R.string.empty_recent_unavailable;addEmptyAction(heading,"empty|recent",getString(message),this::showContentSettings);return;}
        PaneStrip horizontal=new PaneStrip(this);CardRow row=new CardRow(this);row.heading=heading;heading.row=row;cardRows.add(row);row.setPadding(dp(12),dp(6),dp(12),dp(10));row.setClipChildren(false);row.setClipToPadding(false);ArrayList<View> focuses=new ArrayList<>();int width=(designWidth-96-3*20)/4;
        for(final PlaybackRecord record:records){RecentTile tile=recentTile(record);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(width),dp(width*9f/16+50));lp.rightMargin=record==records.get(records.size()-1)?0:dp(20);row.addView(tile,lp);focuses.add(tile);}
        horizontal.addView(row);content.addView(horizontal);focusRows.add(focuses);content.addView(new View(this),new LinearLayout.LayoutParams(1,dp(6)));
    }
    void openBiliHistory(){
        Uri uri=new Uri.Builder().scheme("yst").authority(PlaybackRecord.PACKAGE).appendQueryParameter("type","10").appendQueryParameter("from","quiettv").appendQueryParameter("out","1").build();
        launch(new Intent(Intent.ACTION_VIEW,uri).setPackage(PlaybackRecord.PACKAGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),"B 站历史");
    }
    void showWeather(){
        if(!weather.consented()){weatherConsent();return;}
        WeatherRepository.Data d=weather.data();String title=d==null?getString(R.string.weather_title):d.place.name+" · "+weather.degrees(d.temperature)+" · "+weather.conditionLabel(d.code);StringBuilder detail=new StringBuilder();
        if(d==null)detail.append(weather.message());else{for(int i=0;i<d.days.size();i++){WeatherRepository.Day day=d.days.get(i);detail.append(weather.dayLabel(day,System.currentTimeMillis())).append("  ").append(weather.conditionLabel(day.code)).append("  ").append(weather.degrees(day.low)).append(" — ").append(weather.degrees(day.high)).append('\n');}detail.append(getString(R.string.weather_updated,android.text.format.DateFormat.getTimeFormat(this).format(new Date(d.updated)))).append(d.stale()?getString(R.string.weather_stale):"");if(!weather.message().isEmpty())detail.append('\n').append(weather.message());}
        detail.append('\n').append(getString(R.string.weather_attribution));
        String unit=weather.unitLabel();
        settingsPanel("weather-forecast",title,detail.toString(),new String[]{getString(R.string.weather_refresh),getString(R.string.weather_change_city),getString(R.string.temperature_unit)+" · "+unit,getString(R.string.weather_terms),getString(R.string.weather_disable)},i->{if(i==0){weather.refresh(true);Toast.makeText(this,R.string.weather_refreshing,Toast.LENGTH_SHORT).show();showWeather();}else if(i==1)searchWeatherCity();else if(i==2){weather.fahrenheit(!weather.fahrenheit());showWeather();}else if(i==3)weatherServiceInfo();else{weather.enable(false);render();showWeatherSettings();}},this::showWeatherSettings);
    }
    void weatherConsent(){settingsPanel("weather-consent",getString(R.string.weather_consent_title),getString(R.string.weather_consent_body),new String[]{getString(R.string.weather_consent_accept),getString(R.string.weather_consent_view_terms),getString(R.string.weather_consent_cancel)},i->{if(i==0){weather.consent("manual");weather.enable(true);render();searchWeatherCity();}else if(i==1)weatherServiceInfo();else showWeatherSettings();},this::showWeatherSettings);}
    void weatherServiceInfo(){settingsPanel("weather-service",getString(R.string.weather_sources_title),getString(R.string.weather_sources_body),new String[]{getString(R.string.weather_source_open_meteo),getString(R.string.weather_source_cc_by),getString(R.string.weather_source_geonames),getString(R.string.weather_source_terms),getString(R.string.back)},i->{String[] urls={"https://open-meteo.com/en/licence","https://creativecommons.org/licenses/by/4.0/","https://www.geonames.org/about.html","https://open-meteo.com/en/terms"};if(i<urls.length){settingsReturn=this::weatherServiceInfo;launch(new Intent(Intent.ACTION_VIEW,Uri.parse(urls[i])),getString(R.string.weather_title));}else if(weather.consented())showWeatherSettings();else weatherConsent();},weather.consented()?this::showWeatherSettings:this::weatherConsent);}
    void searchWeatherCity(){
        final EditText input=new EditText(this);input.setSingleLine(true);input.setTextColor(WHITE);input.setTextSize(18);input.setHint(R.string.weather_search_hint);input.setHintTextColor(MUTED);input.setPaddingRelative(dp(16),dp(15),dp(16),dp(15));input.setInputType(android.text.InputType.TYPE_CLASS_TEXT);input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        final AlertDialog dialog=new AlertDialog.Builder(this).setTitle(R.string.weather_select_city_title).setView(input).setPositiveButton(R.string.search,null).setNegativeButton(R.string.cancel,(d,n)->showWeatherSettings()).create();dialog.setOnCancelListener(d->showWeatherSettings());dialog.setOnShowListener(v->{final Runnable search=new Runnable(){public void run(){final String query=input.getText().toString().trim();if(query.isEmpty()||query.length()>80)return;dialog.dismiss();Toast.makeText(MainActivity.this,R.string.weather_searching,Toast.LENGTH_SHORT).show();weather.search(query,new WeatherRepository.Cities(){public void found(final ArrayList<WeatherRepository.Place> places,String error){if(!foreground)return;if(!error.isEmpty()){Toast.makeText(MainActivity.this,error,Toast.LENGTH_LONG).show();searchWeatherCity();return;}if(places.isEmpty()){Toast.makeText(MainActivity.this,R.string.weather_city_not_found,Toast.LENGTH_LONG).show();searchWeatherCity();return;}String[] names=new String[places.size()+1];for(int i=0;i<places.size();i++)names[i]=places.get(i).label();names[places.size()]="Open-Meteo / GeoNames";settingsPanel("weather-cities",getString(R.string.weather_select_city_title),getString(R.string.weather_city_source),names,i->{if(i==places.size())weatherServiceInfo();else{weather.select(places.get(i));render();showWeatherSettings();}},MainActivity.this::showWeatherSettings);}});}};dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v2->search.run());input.setOnEditorActionListener((v2,action,event)->{if(action==android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH){search.run();return true;}return false;});});dialog.show();input.requestFocus();
    }

    String settingState(String label,boolean enabled){return label+"  "+(enabled?"●":"○")+" "+getString(enabled?R.string.setting_on:R.string.setting_off);}
    void showContentSettings(){returnToSettings(ControlCenter.Section.PLAYBACK);}
    void playbackTools(){
        settingsPanel("playback-tools","续播管理","媒体识别 · "+GenericMediaHistory.availability(this),new String[]{
            "适配规则与导入","封面与缓存","权限与连接诊断","清空播放记录"
        },i->{
            if(i==0)showPlaybackRules();
            else if(i==1)artworkSettings();
            else if(i==2)showMediaPermission(this::playbackTools);
            else settingsPanel("clear-history","清空播放记录？","仅清除静幕的播放记录和缓存，原应用的记录会保留。",new String[]{"取消","清空"},n->{
                if(n==1){history.clear();render();}playbackTools();
            },this::playbackTools);
        },this::showContentSettings);
    }
    private void artworkSettings(){
        long bytes=0;File[] files=new File(getCacheDir(),"media_artwork").listFiles();
        if(files!=null)for(File f:files)bytes+=f.length();
        settingsPanel("cover-options","联网封面与缓存","仅适用于你启用的广播规则。图片网站会看到公网 IP 和图片路径。系统继续观看海报仍由各自规则控制。\n本机续播封面占用 "+(bytes/1024)+" KB",new String[]{
            settingState("允许广播规则下载封面",prefs.getBoolean("rule_images",false)),"清除续播封面缓存"
        },i->{
            if(i==0&&!prefs.getBoolean("rule_images",false)){
                settingsPanel("art-consent","允许下载广播封面？","仅启用可信来源。应用签名可核对安装版本，无法证明每条广播的发送者。第三方图片网站将看到你的公网 IP 和图片路径。",new String[]{"取消","允许"},a->{
                    if(a==1)prefs.edit().putBoolean("rule_images",true).apply();artworkSettings();
                },this::artworkSettings);return;
            }else if(i==0)prefs.edit().putBoolean("rule_images",false).apply();
            else{MediaArtwork.prune(this,true);render();Toast.makeText(this,"已清除封面，原记录保留",Toast.LENGTH_SHORT).show();}
            artworkSettings();
        },this::playbackTools);
    }
    void showPlaybackRules(){
        PlaybackRules registry=PlaybackRules.get(this);ArrayList<PlaybackRule> rules=registry.list();String[] labels=new String[rules.size()+1];labels[0]="＋ 导入 JSON 规则";
        for(int i=0;i<rules.size();i++){PlaybackRule rule=rules.get(i);labels[i+1]=rule.name+" · v"+rule.revision+" · "+registry.status(rule);}
        settingsPanel("rules",getString(R.string.playback_rules),getString(R.string.playback_rules_hint),labels,i->{if(i==0)pickPlaybackRule();else showPlaybackRule(rules.get(i-1));},this::playbackTools);
    }
    void showPlaybackRule(PlaybackRule rule){
        PlaybackRules registry=PlaybackRules.get(this);ArrayList<String> labels=new ArrayList<>();labels.add(registry.enabled(rule)?"停用规则":"启用规则");labels.add("检查配置与最近记录");boolean rollback=registry.canRollback(rule);if(rollback)labels.add("回退上一个版本（停用）");boolean removable=!rule.builtin&&!rule.id.equals(PlaybackRule.BILI)&&!rule.id.equals(PlaybackRule.QIYI);if(removable)labels.add("删除规则（保留记录）");labels.add("返回规则列表");
        settingsPanel("rule-"+rule.id,rule.name+" · v"+rule.revision,"状态："+registry.status(rule)+"\n\n"+registry.describe(rule),labels.toArray(new String[0]),i->{
            try{if(i==0){boolean enable=!registry.enabled(rule);registry.enabled(rule,enable);render();if(enable&&rule.adapter.equals("watch_next")&&android.os.Build.VERSION.SDK_INT>=26&&checkSelfPermission(TvHistoryInspection.READ)!=PackageManager.PERMISSION_GRANTED){panel("读取系统继续观看记录","此规则需要电视节目表权限，只读取已启用规则对应应用的记录。拒绝后仍可使用桌面。",new String[]{"授权读取","稍后"},n->{if(n==0)requestPermissions(new String[]{TvHistoryInspection.READ},905);else showPlaybackRule(rule);});}else showPlaybackRule(rule);}else if(i==1){settingsPanel("rule-check-"+rule.id,getString(R.string.rule_check),registry.preview(rule),new String[]{getString(R.string.back)},n->showPlaybackRule(rule),()->showPlaybackRule(rule));}else if(rollback&&i==2){registry.rollback(rule);render();showPlaybackRules();}else if(removable&&i==(rollback?3:2)){registry.remove(rule);render();showPlaybackRules();}else showPlaybackRules();}
            catch(Exception e){Toast.makeText(this,ruleError(e),Toast.LENGTH_LONG).show();showPlaybackRules();}
        },this::showPlaybackRules);
    }
    void pickPlaybackRule(){Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"application/json","text/plain","application/octet-stream"}).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);try{startActivityForResult(intent,904);}catch(Exception first){try{startActivityForResult(new Intent(intent).setAction(Intent.ACTION_GET_CONTENT),904);}catch(Exception ignored){browsePlaybackRuleRoots();}}}
    void browsePlaybackRuleRoots(){
        final ArrayList<File> roots=new ArrayList<>();final ArrayList<String> names=new ArrayList<>();File received=getExternalFilesDir("playback-configs");if(received==null)received=new File(getFilesDir(),"playback-configs");received.mkdirs();roots.add(received);names.add("已收到的适配文件");
        final boolean permission=checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)==PackageManager.PERMISSION_GRANTED;
        if(permission){File local=Environment.getExternalStorageDirectory();if(local!=null){roots.add(new File(local,"Download"));names.add("下载文件夹");roots.add(local);names.add("电视本地文件");}File[] storage=new File("/storage").listFiles();if(storage!=null)for(File f:storage){String name=f.getName();if(f.isDirectory()&&f.canRead()&&!name.equals("emulated")&&!name.equals("self")){roots.add(f);names.add("U 盘 / 存储 · "+name);}}}else names.add("允许读取电视文件和 U 盘");
        settingsPanel("rule-storage","选择适配文件的位置","只导入你选中的 JSON 文件，每份不超过 64 KB。",names.toArray(new String[0]),i->{if(i<roots.size())browsePlaybackRuleFolder(roots.get(i),roots.get(i));else requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE},906);},this::showPlaybackRules);
    }
    void browsePlaybackRuleFolder(final File folder,final File allowedRoot){
        storageWorker.execute(()->{final ArrayList<File> items=new ArrayList<>();boolean read=false;boolean capped=false;try{String base=allowedRoot.getCanonicalPath(),path=folder.getCanonicalPath();if(!path.equals(base)&&!path.startsWith(base+File.separator))throw new java.io.IOException();File[] files=folder.listFiles();read=files!=null;if(files!=null)for(File file:files){String canonical=file.getCanonicalPath();if(!RecoveryPolicy.jsonChild(base,canonical,file.getName(),file.isDirectory()))continue;if(file.isDirectory()||file.isFile()){if(items.size()>=256){capped=true;break;}items.add(file);}}Collections.sort(items,(a,b)->a.isDirectory()!=b.isDirectory()?(a.isDirectory()?-1:1):a.getName().compareToIgnoreCase(b.getName()));}catch(Exception ignored){read=false;}final boolean readable=read,truncated=capped;
            handler.post(()->{if(isFinishing()||isDestroyed())return;if(!readable){Toast.makeText(this,"这个位置暂时无法读取，请检查权限或更换存储位置",Toast.LENGTH_LONG).show();return;}final boolean parent=!folder.equals(allowedRoot);ArrayList<String> labels=new ArrayList<>();labels.add(parent?"返回上一级":"返回存储位置");for(File file:items)labels.add((file.isDirectory()?"文件夹 · ":"JSON · ")+file.getName());String hint=items.isEmpty()?"这里还没有 JSON 文件，可放入文件后重新打开。":truncated?"此目录只显示前 256 项，请把适配文件放到单独的文件夹。":"选中后会先显示适用的应用，确认后才会保存。";settingsPanel("rule-folder-"+folder.getAbsolutePath(),folder.getName(),hint,labels.toArray(new String[0]),i->{if(i==0){if(parent)browsePlaybackRuleFolder(folder.getParentFile(),allowedRoot);else browsePlaybackRuleRoots();return;}File file=items.get(i-1);if(file.isDirectory())browsePlaybackRuleFolder(file,allowedRoot);else importPlaybackRule(Uri.fromFile(file));},()->{if(parent)browsePlaybackRuleFolder(folder.getParentFile(),allowedRoot);else browsePlaybackRuleRoots();});});
        });
    }
    void importPlaybackRule(Uri uri){
        storageWorker.execute(()->{PlaybackRule parsed=null;String error="";try{if(!"content".equals(uri.getScheme())&&!"file".equals(uri.getScheme()))throw new PlaybackRule.Invalid("请选择本地 JSON 文件");try(java.io.InputStream input=getContentResolver().openInputStream(uri)){parsed=PlaybackRules.get(this).parse(PlaybackRules.read(input));}}catch(Exception e){error=ruleError(e);}final PlaybackRule rule=parsed;final String problem=error;
            handler.post(()->{if(isFinishing()||isDestroyed())return;if(rule==null){Toast.makeText(this,problem,Toast.LENGTH_LONG).show();return;}PlaybackRules registry=PlaybackRules.get(this);rulePanel("导入规则 · "+rule.name,registry.describe(rule)+"\n\n保存后保持停用。",new String[]{"保存规则（停用）","取消"},i->{if(i==0)try{registry.install(rule);render();showPlaybackRule(registry.find(rule.id));}catch(Exception e){Toast.makeText(this,ruleError(e),Toast.LENGTH_LONG).show();}});});});
    }
    private String ruleError(Exception error){return error instanceof PlaybackRule.Invalid?error.getMessage():"JSON 格式、字段类型或本地文件不正确";}


    void showMediaPermission(Runnable back){
        settingsPanel("media-permission",getString(R.string.media_permission_title),getString(R.string.media_permission_body,GenericMediaHistory.availability(this))+"\n通知访问："+(GenericMediaHistory.permission(this)?"已授权":"未授权")+"\n监听服务："+(GenericMediaHistory.serviceConnected()?"已连接":"未连接")+"\n系统继续观看："+(!slides.channelSupport()?"系统未提供节目表":WatchNextHistory.availability(this).isEmpty()?"可查询":WatchNextHistory.availability(this))+"\n已授权仍无记录时，请尝试重连。若仍未连接，请到系统设置关闭再开启通知访问。",new String[]{getString(R.string.media_permission_open),"尝试重新连接",getString(R.string.back)},i->{
            if(i==0){Intent intent=SystemEntrypoints.notificationAccessSettings(this);if(intent==null){Toast.makeText(this,R.string.media_permission_missing,Toast.LENGTH_LONG).show();showMediaPermission(back);}else{settingsReturn=()->showMediaPermission(back);launch(intent,getString(R.string.media_permission_title));}}
            else if(i==1){
                GenericMediaHistory.ensureConnected(this);WatchNextHistory.refresh();
                Toast.makeText(this,!history.enabled()||!history.genericEnabled()?"请先开启播放记录和自动识别":!GenericMediaHistory.permission(this)?"请先授权通知访问":GenericMediaHistory.serviceConnected()?"服务已经连接":"正在检查连接，请稍后刷新",Toast.LENGTH_SHORT).show();
                showMediaPermission(back);
                Dialog active=sheet;handler.postDelayed(()->{if(foreground&&sheet==active&&active.isShowing())showMediaPermission(back);},1800);
            }else back.run();
        },back);
    }

    void showMediaApps(Runnable back){
        final ArrayList<App> eligible=new ArrayList<>();for(App app:apps)if(app.port==null&&GenericMediaHistory.eligible(this,app.pkg))eligible.add(app);
        String[] labels=new String[eligible.size()];for(int i=0;i<labels.length;i++){App app=eligible.get(i);String hint="";
            for(PlaybackRecord r:history.visible())if(app.pkg.equals(r.source)){hint=" · "+recordAction(r);break;}
            labels[i]=settingState(app.name,history.appEnabled(app.pkg))+hint;}
        String body=getString(eligible.isEmpty()?R.string.media_apps_empty:R.string.media_apps_simple_hint);if(!history.enabled())body=getString(R.string.media_history_disabled)+"\n\n"+body;else if(!history.genericEnabled())body=getString(R.string.media_generic_disabled)+"\n\n"+body;
        settingsPanel("media-apps",getString(R.string.media_apps_title),body,labels,i->{App app=eligible.get(i);history.appEnabled(app.pkg,!history.appEnabled(app.pkg));render();showMediaApps(back);},back);
    }
    boolean hasInputs(){for(App a:apps)if(a.port!=null)return true;return false;}
    void focusInputs(){for(ArrayList<View> row:focusRows)for(View v:row)if(v instanceof Tile&&((Tile)v).group.id.equals("inputs")){v.requestFocus();return;}Intent fallback=SystemEntrypoints.inputSettings(this);if(fallback!=null)launch(fallback,"系统输入源设置");else Toast.makeText(this,"请使用遥控器输入源键或电视设置",Toast.LENGTH_LONG).show();}
    String inputStatus(InputSources.Port p){return InputSources.status(this,p);}

    private static UiIcon.Glyph sourceGlyph(InputSources.Port port) {
        if (port.number > 0 || port.enumName.contains("HDMI")) return UiIcon.Glyph.HDMI;
        if (port.enumName.contains("AV")) return UiIcon.Glyph.AV;
        return UiIcon.Glyph.TV;
    }
    void refreshInputs(){if(inputSources!=null)inputSources.scanAsync(this::applyInputScan);}
    private boolean migrateInputAliases(ArrayList<InputSources.Port> ports){
        Map<String,String> aliases=InputSources.aliases(ports);if(aliases.isEmpty())return false;
        selected=InputSources.remapSelection(selected,aliases);moving=InputSources.remapSelection(moving,aliases);
        Set<String> nextHidden=new HashSet<>(InputSources.remapKeys(hidden,aliases)),nextFavorites=new HashSet<>(InputSources.remapKeys(favorites,aliases));
        SharedPreferences.Editor edit=prefs.edit();boolean changed=!hidden.equals(nextHidden)||!favorites.equals(nextFavorites);
        if(!hidden.equals(nextHidden))edit.putStringSet("hidden",nextHidden);
        if(!favorites.equals(nextFavorites))edit.putStringSet("favorites",nextFavorites);
        hidden=nextHidden;favorites=nextFavorites;
        // Keep unknown/stale keys and the first saved position of an equivalent route.
        // Remap all categories, including retained preferences for a removed category.
        for(Map.Entry<String,?> entry:prefs.getAll().entrySet()){
            String key=entry.getKey();Object value=entry.getValue();
            if(key.startsWith("members_")&&value instanceof Set){
                Set<String> old=new HashSet<>();for(Object item:(Set<?>)value)if(item instanceof String)old.add((String)item);
                Set<String> next=new HashSet<>(InputSources.remapKeys(old,aliases));if(!old.equals(next)){edit.putStringSet(key,next);changed=true;}
            }else if(key.startsWith("order_")&&value instanceof String){
                try{JSONArray saved=new JSONArray((String)value);ArrayList<String> old=new ArrayList<>();for(int i=0;i<saved.length();i++)old.add(saved.getString(i));ArrayList<String> next=InputSources.remapKeys(old,aliases);if(!old.equals(next)){edit.putString(key,new JSONArray(next).toString());changed=true;}}catch(JSONException ignored){}
            }
        }
        if(changed)edit.apply();return changed;
    }
    private void applyInputScan(ArrayList<InputSources.Port> ports){
        if(!foreground||apps==null)return;HashMap<String,InputSources.Port> found=new HashMap<>();for(InputSources.Port p:ports)found.put(p.key(),p);
        boolean structureChanged=migrateInputAliases(ports),labelsChanged=false;
        for(int i=apps.size()-1;i>=0;i--){App a=apps.get(i);if(a.port!=null&&!found.containsKey(a.pkg)){apps.remove(i);appMap.remove(a.pkg);structureChanged=true;if(selected.equals(a.pkg))selected="";}}
        for(InputSources.Port p:ports){App a=appMap.get(p.key());if(a==null){a=new App();a.pkg=p.key();a.name=p.name;a.port=p;a.intent=p.intent;a.color=0xff274453;appMap.put(a.pkg,a);apps.add(a);structureChanged=true;labelsChanged=true;}else{if(!a.name.equals(p.name)||InputSources.compare(a.port,p)!=0){a.name=p.name;labelsChanged=true;}a.port=p;a.intent=p.intent;}}
        if (controlCenter != null) controlCenter.refresh(ControlCenter.Section.NETWORK);
        if(structureChanged||labelsChanged){Collections.sort(apps,new Comparator<App>(){public int compare(App a,App b){return a.name.compareToIgnoreCase(b.name);}});render();return;}
        for(ArrayList<View> row:focusRows)for(View v:row)if(v instanceof Tile&&((Tile)v).app.port!=null){Tile t=(Tile)v;t.setContentDescription(t.app.name+"，"+inputStatus(t.app.port));t.invalidate();}
        View focused=getCurrentFocus();if(focused instanceof Tile&&((Tile)focused).app.port!=null)updateSelection(focused);
    }
    void addCategory(final Group group,String title,boolean includeHidden){
        if(group==null||(group.id.equals("inputs")&&!hasInputs()))return;
        ArrayList<App> items=includeHidden?groupApps(group,true):homeApps(group);
        SectionHeading heading = primaryHeading(title, items.size() + (group.id.equals("inputs") ? " 个入口" : " 个应用"));
        content.addView(heading);
        boolean row=(group.row||(group.id.equals("favorites")&&prefs.getBoolean("home_split_rows",false)))&&!manage;if(items.isEmpty()){if(group.id.equals("favorites")&&!manage){addEmptyAction(heading,"empty|favorites",getString(R.string.empty_favorites_action),()->{manage=true;selected="";render();});}else{TextView empty=wallpaperText(getString(R.string.empty_group_hint),14,WHITE);empty.setPaddingRelative(dp(20),dp(25),dp(20),dp(25));content.addView(empty);}return;}
        if(row){
            PaneStrip h=new PaneStrip(this);CardRow line=new CardRow(this);line.heading=heading;heading.row=line;cardRows.add(line);line.setPadding(dp(12),dp(6),dp(12),dp(10));line.setClipChildren(false);line.setClipToPadding(false);ArrayList<View> focuses=new ArrayList<>();
            boolean sources=group.id.equals("inputs");int cardWidth=(designWidth-96-(sources?3:gridColumns-1)*18)/(sources?4:gridColumns);
            for(int i=0;i<items.size();i++){App a=items.get(i);Tile tile=makeTile(a,group);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(cardWidth),dp(sources?84:cardWidth*9f/16+27));lp.rightMargin=i<items.size()-1?dp(18):0;line.addView(tile,lp);focuses.add(tile);}h.addView(line);content.addView(h);focusRows.add(focuses);
        }else{
            int available=designWidth-96;int cardWidth=(available-(gridColumns-1)*18)/gridColumns;
            for(int i=0;i<items.size();i+=gridColumns){CardRow line=new CardRow(this);if(i==0){line.heading=heading;heading.row=line;}cardRows.add(line);line.setPadding(dp(12),dp(6),dp(12),dp(24));line.setClipChildren(false);line.setClipToPadding(false);ArrayList<View> focuses=new ArrayList<>();
                for(int j=0;j<gridColumns;j++){View v;if(i+j<items.size()){v=makeTile(items.get(i+j),group);focuses.add(v);}else v=new View(this);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(cardWidth),dp(cardWidth*9f/16+27));lp.rightMargin=j<gridColumns-1?dp(18):0;line.addView(v,lp);}content.addView(line);focusRows.add(focuses);
            }
        }
        View gap=new View(this);content.addView(gap,new LinearLayout.LayoutParams(1,dp(6)));
    }
    void addEmptyAction(SectionHeading heading,String tag,String message,Runnable action){
        CardRow row=new CardRow(this);row.heading=heading;heading.row=row;cardRows.add(row);row.setPadding(dp(12),dp(6),dp(12),dp(10));row.setClipChildren(false);row.setClipToPadding(false);
        TextView button = wallpaperText(message, 15, WHITE);
        button.setTag(tag);
        button.setId(View.generateViewId());
        button.setGravity(Gravity.CENTER_VERTICAL);
        button.setPaddingRelative(dp(12), 0, dp(12), 0);
        button.setCompoundDrawablePadding(dp(10));
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null,
                new UiIcon(UiIcon.Glyph.CHEVRON, dp(17), WHITE, true), null);
        button.setFocusableInTouchMode(true);
        button.setClickable(true);
        button.setOnClickListener(v -> action.run());
        button.setOnFocusChangeListener((v, focused) -> {
            button.setBackground(focused ? desktopFocusOutline(10) : null);
            button.setPaddingRelative(dp(12), 0, dp(12), 0);
            focusChanged(v, focused);
        });
        row.addView(button,new LinearLayout.LayoutParams(-2,dp(72)));content.addView(row);ArrayList<View> focuses=new ArrayList<>();focuses.add(button);focusRows.add(focuses);content.addView(new View(this),new LinearLayout.LayoutParams(1,dp(6)));
    }
    Tile makeTile(final App a,final Group group){
        final Tile t=new Tile(this,a,group);t.setId(View.generateViewId());t.setOnClickListener(new View.OnClickListener(){public void onClick(View v){if(!moving.isEmpty()){finishMoving();return;}App current=t.app;if(manage){if(hidden.contains(current.pkg))hidden.remove(current.pkg);else hidden.add(current.pkg);save();t.setContentDescription(current.name+(hidden.contains(current.pkg)?"，已隐藏":"，已显示"));t.invalidate();Toast.makeText(MainActivity.this,current.name+(hidden.contains(current.pkg)?" 已隐藏":" 已显示"),Toast.LENGTH_SHORT).show();}else openApp(current);}});
        t.setOnLongClickListener(new View.OnLongClickListener(){public boolean onLongClick(View v){selected=(String)t.getTag();showAppMenu(t.app,t.group);return true;}});return t;
    }
    Tool tool(String label, String tag, UiIcon.Glyph glyph, Runnable action) {
        Tool button = new Tool(this, label, glyph);
        button.setTag(tag);
        button.setId(View.generateViewId());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, dp(36));
        params.setMarginStart(dp(10));
        button.setLayoutParams(params);
        button.setOnClickListener(v -> action.run());
        return button;
    }
    void focusChanged(final View v,boolean focused){
        if(highResolution!=null)highResolution.pulse(250);
        // Shorten the previous card's return so rapid key presses leave fewer
        // simultaneous focus animations, while keeping the selected animation.
        long duration=focused?(verticalFocusTransition?120:180):90;
        v.animate().scaleX(focused?1.045f:1).scaleY(focused?1.045f:1).translationY(0).setDuration(duration).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();v.setTranslationZ(focused?dp(8):0);v.invalidate();if(focused){selected=(String)v.getTag();updateSelection(v);v.post(()->revealFocusedView(v));}
    }
    private boolean focusGeometryReady(View v){return scroll!=null&&v.getWidth()>0&&v.getHeight()>0&&scroll.getHeight()>0&&!v.isLayoutRequested()&&!scroll.isLayoutRequested();}
    private void revealFocusedView(final View v){
        if(!v.isFocused()||!v.isAttachedToWindow()||scroll==null)return;
        if(!focusGeometryReady(v)){
            final View page=desktopPage;final ViewTreeObserver observer=v.getViewTreeObserver();
            observer.addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener(){public void onGlobalLayout(){
                boolean current=page==desktopPage&&v.isAttachedToWindow()&&v.isFocused();
                if(!current||focusGeometryReady(v)){
                    if(observer.isAlive())observer.removeOnGlobalLayoutListener(this);
                    if(current)revealFocusedView(v);
                }
            }});return;
        }
        if(v.getParent() instanceof CardRow)scroll.revealTile(v);else scroll.scrollTo(0,0);
        Rect r=new Rect(-dp(8),-dp(8),v.getWidth()+dp(8),v.getHeight()+dp(8));v.requestRectangleOnScreen(r,false);
        if(v.getParent() instanceof CardRow&&((View)v.getParent()).getParent() instanceof RecentStrip)((RecentStrip)((View)v.getParent()).getParent()).scrollTo(Math.max(0,v.getLeft()-dp(12)),0);
    }
    // Keep partially visible rows in the focus graph, but paint only complete cards.
    // This rule applies to every scroll position, including repeated up/down moves.
    class SectionHeading extends LinearLayout {
        CardRow row;
        SectionHeading(Context c) { super(c); }
        @Override protected void dispatchDraw(Canvas canvas) {
            if (row == null || row.fullyVisible()) super.dispatchDraw(canvas);
        }
    }
    class PaneStrip extends HorizontalScrollView {
        private final Paint indicatorPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final UiIcon indicator = new UiIcon(UiIcon.Glyph.CHEVRON, 24, WHITE, false);
        PaneStrip(Context c){super(c);setHorizontalScrollBarEnabled(false);setClipChildren(true);setClipToPadding(true);}
        @Override protected void dispatchDraw(Canvas canvas){
            // Ancestors allow focus enlargement, so enforce this pane's viewport explicitly.
            int saved=canvas.save();canvas.clipRect(getScrollX(),getScrollY(),getScrollX()+getWidth(),getScrollY()+getHeight());super.dispatchDraw(canvas);
            if(getChildCount()>0&&getChildAt(0) instanceof CardRow){
                CardRow row=(CardRow)getChildAt(0);
                if(row.fullyVisible()&&row.getChildCount()>0){
                    View first=row.getChildAt(0),last=row.getChildAt(row.getChildCount()-1);float y=getScrollY()+first.getTop()+(first.getHeight()-dp(first instanceof RecentTile?48:27))/2f;
                    // Ignore blank edge padding; arrows describe hidden cards, not spare scroll range.
                    if(first.getLeft()<getScrollX()-dp(1))drawMore(canvas,getScrollX()+dp(16),y,-1);
                    if(last.getRight()>getScrollX()+getWidth()+dp(1))drawMore(canvas,getScrollX()+getWidth()-dp(16),y,1);
                }
            }
            canvas.restoreToCount(saved);
        }
        void drawMore(Canvas canvas, float x, float y, int direction) {
            indicatorPaint.setColor(0xda13252f);
            canvas.drawCircle(x, y, dp(12), indicatorPaint);
            int radius = dp(10);
            int saved = canvas.save();
            canvas.scale(direction, 1, x, y);
            indicator.setBounds(Math.round(x) - radius, Math.round(y) - radius,
                    Math.round(x) + radius, Math.round(y) + radius);
            indicator.draw(canvas);
            canvas.restoreToCount(saved);
        }
        @Override protected void onScrollChanged(int x,int y,int oldX,int oldY){super.onScrollChanged(x,y,oldX,oldY);invalidate();}
    }
    class RecentStrip extends PaneStrip {
        RecentStrip(Context c){super(c);}
    }
    class CardRow extends LinearLayout {
        SectionHeading heading;
        View visibilityBand;
        CardRow(Context c){super(c);}
        Rect cardBounds(){
            Rect bounds=new Rect();if(getChildCount()==0||content==null)return bounds;
            if(visibilityBand!=null){bounds.set(0,0,visibilityBand.getWidth(),visibilityBand.getHeight());content.offsetDescendantRectToMyCoords(visibilityBand,bounds);bounds.inset(0,-dp(8));return bounds;}
            View card=getChildAt(0);bounds.set(0,0,card.getWidth(),card.getHeight());
            content.offsetDescendantRectToMyCoords(card,bounds);if(heading!=null){Rect title=new Rect(0,0,heading.getWidth(),heading.getHeight());content.offsetDescendantRectToMyCoords(heading,title);bounds.top=Math.min(bounds.top,title.top);}bounds.inset(0,-dp(8));return bounds;
        }
        @Override protected void dispatchDraw(Canvas canvas){
            if(fullyVisible())super.dispatchDraw(canvas);
        }
        boolean fullyVisible(){Rect bounds=cardBounds();if(scroll==null||bounds.height()<=0)return false;int top=scroll.getScrollY(),bottom=top+scroll.getHeight();return bounds.top>=top&&bounds.bottom<=bottom;}
    }
    class CardScroll extends ScrollView {
        CardScroll(Context c){super(c);}
        // Vertical focus is handled below. Horizontal rows still reveal their cards normally.
        @Override protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect){return 0;}
        void revealTile(View tile){
            if(!(tile.getParent() instanceof CardRow)||getHeight()<=0)return;
            CardRow focused=(CardRow)tile.getParent();ArrayList<Rect> bands=new ArrayList<>();int index=-1;
            for(CardRow row:cardRows){Rect bounds=row.cardBounds();if(bands.isEmpty()||!bands.get(bands.size()-1).equals(bounds))bands.add(bounds);if(row==focused)index=bands.size()-1;}
            int[] tops=new int[bands.size()],bottoms=new int[bands.size()];for(int i=0;i<bands.size();i++){tops[i]=bands.get(i).top;bottoms[i]=bands.get(i).bottom;}
            scrollTo(0,RowViewport.reveal(tops,bottoms,index,getHeight(),getScrollY(),Math.max(0,content.getHeight()-getHeight())));
        }
        @Override protected void onScrollChanged(int x,int y,int oldX,int oldY){
            super.onScrollChanged(x,y,oldX,oldY);
            // Rebuild row display lists when scrolling changes their visibility.
            for(CardRow row:cardRows){row.invalidate();if(row.getParent() instanceof PaneStrip)((PaneStrip)row.getParent()).invalidate();}
            for(SectionHeading heading:sectionHeadings)heading.invalidate();
        }
    }
    void updateSelection(View view) {
        if (selectionTitle == null) return;
        if (view instanceof Tile) {
            Tile tile = (Tile)view;
            selectionTitle.setText(tile.app.name);
            selectionSubtitle.setText(tile.app.port == null ? tile.group.title : inputStatus(tile.app.port));
        } else if (view instanceof RecentTile) {
            PlaybackRecord record = ((RecentTile)view).record;
            selectionTitle.setText(record.title);
            selectionSubtitle.setText(record.service() + " · " + record.details());
        } else {
            selectionTitle.setText("");
            selectionSubtitle.setText("");
        }
    }
    @Override public boolean dispatchKeyEvent(KeyEvent e){
        if(e.getKeyCode()==KeyEvent.KEYCODE_MENU&&prefs!=null&&!manage&&moving.isEmpty()){
            if(e.getAction()==KeyEvent.ACTION_UP&&!e.isCanceled())showSettings();
            return true;
        }
        int code=e.getKeyCode();boolean arrow=code==19||code==20||code==21||code==22;if(arrow&&e.getAction()==KeyEvent.ACTION_DOWN){View focused=getCurrentFocus();if(!moving.isEmpty()&&focused instanceof Tile){moveApp((Tile)focused,code);return true;}
            for(int r=0;r<focusRows.size();r++){ArrayList<View> row=focusRows.get(r);int i=row.indexOf(focused);if(i<0)continue;int nr=r,ni=i;if(code==21)ni--;else if(code==22)ni++;else if(code==19)nr--;else nr++;if(nr!=r&&nr==1&&focusRows.size()>1&&focusRows.get(1).contains(slideLink)&&slideLink.getVisibility()!=View.VISIBLE)nr+=code==19?-1:1;if(nr>=0&&nr<focusRows.size()){ArrayList<View> next=focusRows.get(nr);if(nr!=r)ni=Math.min(ni,next.size()-1);if(ni>=0&&ni<next.size()){
                // Reuse the focus animation within the row's existing visibility inset.
                View target=next.get(ni);boolean transition=nr!=r&&target.getParent() instanceof CardRow&&!isLowRamDevice()&&(Build.VERSION.SDK_INT<26||android.animation.ValueAnimator.areAnimatorsEnabled());
                if(transition)target.setTranslationY(code==19?-dp(3):dp(3));
                verticalFocusTransition=transition;
                try{if(!target.requestFocus()&&transition)target.setTranslationY(0);}finally{verticalFocusTransition=false;}
            }}return true;}
        }return super.dispatchKeyEvent(e);
    }
    private void beginMoving(App app,Group group){
        moving=group.id+"|"+app.pkg;selected=moving;
        View target=root==null?null:root.findViewWithTag(moving);
        if(target==null){render();return;}
        target.invalidate();target.requestFocus();
    }
    private void finishMoving(){
        String previous=moving;moving="";
        View target=root==null?null:root.findViewWithTag(previous);
        if(target!=null)target.invalidate();
    }
    void moveApp(Tile tile,int code){
        ArrayList<App> list=manage?groupApps(tile.group,true):homeApps(tile.group);int index=-1;
        for(int i=0;i<list.size();i++)if(list.get(i).pkg.equals(tile.app.pkg))index=i;
        boolean horizontal=tile.group.row||(!manage&&tile.group.id.equals("favorites")&&prefs.getBoolean("home_split_rows",false));
        int step=code==21?-1:code==22?1:horizontal?0:code==19?-gridColumns:gridColumns;int next=index+step;
        if(index<0||step==0||next<0||next>=list.size())return;
        App movingApp=tile.app,otherApp=list.get(next);
        View target=root==null?null:root.findViewWithTag(tile.group.id+"|"+otherApp.pkg);
        Collections.swap(list,index,next);saveOrder(tile.group,list);
        if(!(target instanceof Tile)||target==tile){render();return;}
        // Keep the desktop and its wallpaper attached; only the two changed slots need repainting.
        tile.bind(otherApp);Tile destination=(Tile)target;destination.bind(movingApp);
        if(!destination.requestFocus())render();
    }
    void fitLine(TextView view,String value,int size,int width){
        view.setSingleLine(true);view.setEllipsize(TextUtils.TruncateAt.END);view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,sp(size));view.setText(value);
        float available=Math.max(1,dp(width));
        // Older Android fonts round glyph advances after a size change. A
        // proportional estimate alone can still exceed the container by pixels.
        for(int attempt=0;attempt<4;attempt++){
            float measured=view.getPaint().measureText(value);if(measured<=available)break;
            view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,Math.max(1,view.getTextSize()*Math.max(1,available-1)/measured));
        }
    }
    void tickClock(){Date now=new Date();if(clock!=null)fitLine(clock,DateFormat.getTimeFormat(this).format(now),ui.clockSize,200);if(dateLabel!=null){Locale locale=Locale.getDefault();String skeleton=getString(R.string.header_date_skeleton);String pattern=DateFormat.getBestDateTimePattern(locale,skeleton);fitLine(dateLabel,new SimpleDateFormat(pattern,locale).format(now),14,200);}if(controlCenter!=null&&controlCenter.isShowing())controlCenter.updateClock(now);}

    interface Choice {void pick(int index);}
    void panel(String title,String subtitle,final String[] choices,final Choice callback){
        panel(title,subtitle,choices,callback,false);
    }
    void rulePanel(String title,String subtitle,final String[] choices,final Choice callback){panel(title,subtitle,choices,callback,true);}
    void settingsPanel(String key,String title,String subtitle,String[] choices,Choice callback,Runnable parent){
        settingsOpen=true;displayPanel(title,subtitle,choices,callback,true,key,parent);
    }
    void panel(String title,String subtitle,final String[] choices,final Choice callback,boolean scrollInfo){displayPanel(title,subtitle,choices,callback,scrollInfo,"",null);}
    void displayPanel(String title,String subtitle,final String[] choices,final Choice callback,boolean scrollInfo,final String page,final Runnable parent){
        final Integer savedFocus=settingsFocus.get(page);
        if(sheet!=null)sheet.dismiss();sheet=new Dialog(this);final Dialog current=sheet;LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPaddingRelative(dp(28),dp(34),dp(28),dp(24));GradientDrawable panelBackground=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{0xff253a46,0xff101e2b});panelBackground.setStroke(dp(1),0x335d818e);box.setBackground(panelBackground);TextView heading=text(title,25,WHITE);heading.setTag("settings-title");heading.setTypeface(Typeface.create("sans-serif-medium",0));box.addView(heading);
        TextView sub=text(subtitle,13,MUTED);LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(-1,-2);sp.topMargin=dp(10);sp.bottomMargin=dp(24);
        if(!subtitle.isEmpty()&&scrollInfo){ScrollView information=new ScrollView(this);information.setFocusable(false);information.setVerticalScrollBarEnabled(true);information.addView(sub);sub.measure(View.MeasureSpec.makeMeasureSpec(dp(page.isEmpty()?309:364),View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));int available=root==null?dp(720):root.getHeight();sp.height=Math.min(sub.getMeasuredHeight(),Math.max(dp(80),Math.min(dp(280),Math.round(available*.38f))));information.setFocusable(sub.getMeasuredHeight()>sp.height);box.addView(information,sp);}else if(!subtitle.isEmpty())box.addView(sub,sp);
        ScrollView list=new ScrollView(this);list.setVerticalScrollBarEnabled(false);LinearLayout options=new LinearLayout(this);options.setOrientation(LinearLayout.VERTICAL);list.addView(options);box.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        for (int i = 0; i < choices.length; i++) {
            final int index = i;
            TextView button = text(choices[i], 16, WHITE);
            button.setPaddingRelative(dp(16), dp(15), dp(16), dp(15));
            button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            button.setFocusableInTouchMode(true);
            button.setClickable(true);
            button.setTag("settings-option:" + i);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.bottomMargin = dp(6);
            options.addView(button, params);
            button.setBackground(panelButton(false));
            button.setOnFocusChangeListener((v, focused) -> {
                button.setBackground(panelButton(focused));
                button.setTextColor(focused ? 0xff142034 : WHITE);

                if (focused && !page.isEmpty()) settingsFocus.put(page, index);
            });
            button.setOnClickListener(v -> {
                current.dismiss();
                callback.pick(index);
            });
        }
        TextView back=text(getString(parent==null?R.string.settings_close_hint:R.string.settings_back_hint),12,MUTED);back.setPaddingRelative(dp(16),dp(15),0,0);back.setGravity(Gravity.START);box.addView(back);current.setContentView(highResolutionPanel(box));Window w=current.getWindow();if(w!=null){w.setBackgroundDrawableResource(android.R.color.transparent);w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);WindowManager.LayoutParams lp=w.getAttributes();lp.width=dp(page.isEmpty()?365:420);lp.height=-1;lp.gravity=Gravity.END;lp.dimAmount=.45f;w.setAttributes(lp);w.getDecorView().setSystemUiVisibility(5894);}current.setOnDismissListener(new DialogInterface.OnDismissListener(){public void onDismiss(DialogInterface d){if(sheet==current){sheet=null;dialogHighResolution=null;}}});current.setOnCancelListener(d->{if(parent!=null&&!isFinishing())parent.run();else if(!page.isEmpty())settingsOpen=false;});
        if(w!=null&&!page.isEmpty())w.setWindowAnimations(isLowRamDevice()?0:R.style.SettingsFade);
        if(options.getChildCount()>0&&w!=null){final View initial=options.getChildAt(Math.max(0,Math.min(options.getChildCount()-1,savedFocus==null?0:savedFocus)));final View decor=w.getDecorView();final Runnable restore=()->{if(sheet==current&&current.isShowing()&&decor.hasWindowFocus()&&current.getCurrentFocus()==null&&initial.isShown())initial.requestFocus();};decor.getViewTreeObserver().addOnWindowFocusChangeListener(new ViewTreeObserver.OnWindowFocusChangeListener(){public void onWindowFocusChanged(boolean focused){if(focused){restore.run();if(decor.getViewTreeObserver().isAlive())decor.getViewTreeObserver().removeOnWindowFocusChangeListener(this);}}});current.show();initial.requestFocus();decor.postOnAnimation(restore);}else current.show();
    }
    Drawable panelButton(boolean focused) {
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(dp(10));
        background.setColor(focused ? 0xffdbf2ed : 0xff203340);
        return background;
    }

    Drawable desktopFocusOutline(int radius) {
        GradientDrawable outline = new GradientDrawable();
        outline.setCornerRadius(dp(radius));
        outline.setColor(Color.TRANSPARENT);
        outline.setStroke(dp(1.5f), 0xffdbf2ed);
        return outline;
    }

    void invalidateControlCenter() {
        controlWarmDone = false;
        if (controlCenter == null) return;
        controlPosition = controlCenter.position();
        if (controlCenter.isShowing()) {
            controlCenterStale = true;
        } else {
            controlCenter = null;
            controlCenterStale = false;
        }
    }

    private ControlCenter getControlCenter() {
        if (controlCenterStale && controlCenter != null && !controlCenter.isShowing()) {
            controlPosition = controlCenter.position();
            controlCenter = null;
            controlCenterStale = false;
        }
        if (controlCenter == null) {
            controlCenter = new ControlCenter(this);
            controlCenter.position(controlPosition);
        }
        return controlCenter;
    }

    void scheduleControlWarmup() {
        if (controlWarmDone || controlWarmScheduled || isLowRamDevice() || root == null) return;
        controlWarmScheduled = true;
        Looper.myQueue().addIdleHandler(() -> {
            controlWarmScheduled = false;
            if (!foreground || isFinishing() || root == null || root.getHeight() <= 0
                    || controlCenterStale || (controlCenter != null && controlCenter.isShowing())) return false;
            controlWarmDone = getControlCenter().warmUp(root.getHeight());
            return false;
        });
    }

    void showControlCenter() { showControlCenter(ControlCenter.Section.HOME, false); }

    private void showControlCenter(ControlCenter.Section destination) {
        showControlCenter(destination, false);
    }

    private void resumeControlCenter() { showControlCenter(null, false); }

    private void showControlCenter(ControlCenter.Section destination, boolean restore) {
        settingsOpen = true;

        if (sheet != null && sheet != controlCenter) sheet.dismiss();
        ControlCenter current = getControlCenter();
        current.setOnDismissListener(dialog -> {
            if (sheet == current) sheet = null;
            if (controlCenter == current) {
                controlPosition = current.position();
                if (controlCenterStale) {
                    controlCenter = null;
                    controlCenterStale = false;
                }
            }
        });
        current.setOnCancelListener(dialog -> {
            settingsOpen = false;
        });
        Window window = current.getWindow();
        if (window != null) window.setWindowAnimations(isLowRamDevice() ? 0 : R.style.SettingsFade);
        sheet = current;
        if(restore){current.returnTo(destination);return;}
        current.present(destination == null ? current.position() : new ControlCenter.Position(destination, null));
    }

    private ControlCenter.Item link(String key,String title,UiIcon.Glyph icon,Runnable run){
        return new ControlCenter.Item(key,title,null,icon,null,true,run);
    }
    private ControlCenter.Item toggle(String key,String title,UiIcon.Glyph icon,boolean value,Runnable run){
        return new ControlCenter.Item(key,title,null,icon,value,false,run);
    }
    private void changedSetting(){
        render();
        if(controlCenter!=null&&controlCenter.isShowing())controlCenter.refresh();
    }
    private void playbackChanged(){
        GenericMediaHistory.ensureConnected(this);
        if(history.enabled())WatchNextHistory.refresh();
        changedSetting();
    }
    private void desktopOptions(){
        settingsPanel("desktop-options","桌面启动方式","当前默认桌面 · "+(SystemEntrypoints.defaultHome(this)?"静幕":"其他桌面"),new String[]{
            "选择默认桌面","Home 键设置","打开其他桌面"
        },i->{if(i==0){settingsReturn=this::desktopOptions;chooseDefaultHome();}
            else if(i==1)showHomeKeyFix();else openOriginal();},this::showSystemSettings);
    }
    ControlCenter.Page controlPage(ControlCenter.Section section) {
        ArrayList<ControlCenter.Item> items = new ArrayList<>();
        String status="";
        switch (section) {
            case HOME:
                items.add(link("organize",getString(R.string.pref_arrange),UiIcon.Glyph.APPS,()->{
                    controlCenter.dismiss();manage=true;selected="";render();
                }));
                items.add(link("groups",getString(R.string.pref_groups),UiIcon.Glyph.LAYOUT,this::showGroups));
                items.add(toggle("split",getString(R.string.pref_split),UiIcon.Glyph.LAYOUT,
                    prefs.getBoolean("home_split_rows",false),()->toggleHomeLayout("home_split_rows",false)));
                items.add(toggle("favorites",getString(R.string.pref_favorites),UiIcon.Glyph.APPS,
                    prefs.getBoolean("home_show_favorites",true),()->toggleHomeLayout("home_show_favorites",true)));
                items.add(toggle("inputs",getString(R.string.pref_inputs),UiIcon.Glyph.INPUT,
                    prefs.getBoolean("home_show_inputs",true),()->toggleHomeLayout("home_show_inputs",true)));
                items.add(toggle("banners",getString(R.string.pref_banners),UiIcon.Glyph.TV,
                    prefs.getBoolean("banners",true),()->toggleHomeLayout("banners",true)));
                break;
            case WALLPAPER:
                String kind=wallpapers.kind();
                int mode=prefs.getInt("slide_mode",0);
                String current=mode==2&&!slides.channelSupport()?getString(R.string.pref_original):mode==2?getString(R.string.pref_poster):mode!=0?getString(R.string.pref_album):kind.equals("video")?getString(R.string.pref_video):kind.equals("image")?getString(R.string.pref_pic):kind.equals("theme")?getString(R.string.pref_theme):getString(R.string.pref_builtin);
                status=getString(R.string.pref_current)+current;
                items.add(link("wallpaper",getString(R.string.pref_choose),UiIcon.Glyph.PICTURE,this::chooseWallpaper));
                items.add(link("colors",getString(R.string.pref_theme),UiIcon.Glyph.LAYOUT,this::chooseTheme));
                items.add(link("slides",slides.channelSupport()?getString(R.string.pref_slides):getString(R.string.pref_local),UiIcon.Glyph.REFRESH,slides::menu));
                items.add(new ControlCenter.Item("shade",getString(R.string.pref_shade)+prefs.getInt("shade",0)+"%",null,
                    UiIcon.Glyph.SUN,null,false,()->{
                        prefs.edit().putInt("shade",(prefs.getInt("shade",0)+10)%90).apply();changedSetting();
                    }));
                if(mode==0&&!kind.equals("video")&&!kind.equals("theme"))
                    items.add(toggle("motion",getString(R.string.pref_motion),UiIcon.Glyph.PICTURE,prefs.getBoolean("wallpaper_motion",true),
                        ()->{prefs.edit().putBoolean("wallpaper_motion",!prefs.getBoolean("wallpaper_motion",true)).apply();changedSetting();}));
                break;
            case PLAYBACK:
                status=history.enabled()?getString(R.string.pref_count):getString(R.string.pref_paused);
                items.add(toggle("record",getString(R.string.pref_record),UiIcon.Glyph.PLAYBACK,history.enabled(),
                    ()->{history.enabled(!history.enabled());playbackChanged();}));
                if(history.enabled()){
                    items.add(toggle("detect",getString(R.string.pref_detect),UiIcon.Glyph.TV,history.genericEnabled(),
                        ()->{history.genericEnabled(!history.genericEnabled());playbackChanged();}));
                    if(history.genericEnabled()&&!GenericMediaHistory.permission(this))
                        items.add(link("grant",getString(R.string.pref_grant),UiIcon.Glyph.LINK,()->showMediaPermission(this::showContentSettings)));
                    items.add(link("apps",getString(R.string.pref_apps),UiIcon.Glyph.APPS,()->showMediaApps(this::showContentSettings)));
                }
                items.add(link("tools",getString(R.string.pref_tools),UiIcon.Glyph.SETTINGS,this::playbackTools));
                break;
            case WEATHER:
                WeatherRepository.Data data=weather.data();
                status=weather.enabled()&&data!=null?data.place.name+"  ·  "+weather.degrees(data.temperature):"";
                items.add(toggle("weather",getString(R.string.pref_weather),UiIcon.Glyph.CLOUD,weather.enabled(),()->{
                    if(!weather.consented()){weatherConsent();return;}
                    weather.enable(!weather.enabled());changedSetting();
                }));
                if(weather.enabled()){
                    items.add(link("city",getString(R.string.pref_city),UiIcon.Glyph.LAYOUT,()->{controlCenter.dismiss();searchWeatherCity();}));
                    items.add(link("forecast",getString(R.string.pref_forecast),UiIcon.Glyph.SUN,this::showWeather));
                    items.add(new ControlCenter.Item("unit",getString(R.string.pref_unit)+weather.unitLabel(),null,UiIcon.Glyph.SUN,null,false,
                        ()->{weather.fahrenheit(!weather.fahrenheit());changedSetting();}));
                }
                items.add(link("terms",getString(R.string.pref_terms),UiIcon.Glyph.LINK,this::weatherServiceInfo));
                break;
            case NETWORK:
                status=getString(networkStatus.label);
                Intent network=SystemEntrypoints.first(this,new Intent(Settings.ACTION_WIRELESS_SETTINGS),new Intent(Settings.ACTION_WIFI_SETTINGS));
                if(network!=null)items.add(link("network-settings",getString(R.string.pref_network),networkStatus.glyph,()->launchFromControl(network,getString(R.string.pref_network),true)));
                Group inputs = findGroup("inputs");
                if (inputs != null) for (App app : groupApps(inputs, false)) {
                    InputSources.Port port = app.port;
                    if (port.children.size() < 2) {
                        addControlInput(items, port, app.name, inputStatus(port));
                    } else {
                        addControlInput(items, port, getString(R.string.input_physical_route, app.name), inputStatus(port));
                        for (InputSources.Port child : port.children) {
                            addControlInput(items, child, child.name, app.name + " · " + inputStatus(child));
                        }
                    }
                }

                items.add(new ControlCenter.Item("refresh-inputs", getString(R.string.control_refresh_inputs), null,
                        UiIcon.Glyph.REFRESH, null, false, () -> {
                            refreshInputs();
                            Toast.makeText(this, R.string.control_refreshing_inputs, Toast.LENGTH_SHORT).show();
                        }));
                Intent inputSettings = SystemEntrypoints.inputSettings(this);
                if (inputSettings != null) {
                    String title = getString(R.string.control_input_system);
                    items.add(new ControlCenter.Item("input-settings", title, null, UiIcon.Glyph.SETTINGS,
                            null, true, () -> launchFromControl(inputSettings, title, true)));
                }
                break;
            case SETTINGS:
                Intent tv=SystemEntrypoints.settings(this);
                if(tv!=null)items.add(link("tv-settings",getString(R.string.pref_tv),UiIcon.Glyph.TV,()->launchFromControl(tv,getString(R.string.pref_tv),true)));
                items.add(link("defaults",getString(R.string.pref_defaults),UiIcon.Glyph.LAYOUT,this::desktopOptions));
                items.add(link("backup",getString(R.string.pref_backup),UiIcon.Glyph.REFRESH,this::backupMenu));
                if(highResolutionAvailable()||prefs.getBoolean("home_4k",false))
                    items.add(toggle("4k",getString(R.string.pref_4k),UiIcon.Glyph.PICTURE,prefs.getBoolean("home_4k",false),this::toggleHighResolution));
                items.add(link("compatibility",getString(R.string.pref_device),UiIcon.Glyph.SETTINGS,this::showCompatibility));
                items.add(link("help",getString(R.string.pref_help),UiIcon.Glyph.LINK,this::showSetup));
                break;
        }
        return new ControlCenter.Page(status,items);
    }

    private void addControlInput(List<ControlCenter.Item> items, InputSources.Port port, String title, String status) {
        items.add(new ControlCenter.Item(port.key(), title, status, sourceGlyph(port),
                null, true, () -> launchFromControl(port.intent, title, false)));
    }

    private void launchFromControl(Intent intent, String title, boolean returnToControl) {
        try {
            startActivity(intent);
            if (returnToControl) settingsReturn = this::resumeControlCenter;
            else settingsOpen = false;
            if (controlCenter != null) controlCenter.dismiss();
        } catch (RuntimeException ignored) {
            Toast.makeText(this, "暂时无法打开" + title, Toast.LENGTH_LONG).show();
        }
    }

    private void toggleHomeLayout(String key, boolean defaultValue) {
        prefs.edit().putBoolean(key, !prefs.getBoolean(key, defaultValue)).apply();
        refreshHomeLayout();
    }

    private String currentDisplaySignature(){
        Display display=getWindowManager().getDefaultDisplay();Point size=new Point();display.getRealSize(size);
        Display.Mode mode=display.getMode();return mode.getPhysicalWidth()+"x"+mode.getPhysicalHeight()+"/"+size.x+"x"+size.y;
    }
    private boolean highResolutionAvailable(){
        if(Build.VERSION.SDK_INT<26||isLowRamDevice())return false;
        Display.Mode mode=getWindowManager().getDefaultDisplay().getMode();
        if(mode.getPhysicalWidth()<3840||mode.getPhysicalHeight()<2160)return false;
        if(highResolutionConfigured)return true;
        ActivityManager manager=(ActivityManager)getSystemService(ACTIVITY_SERVICE);
        if(manager==null)return false;
        ActivityManager.MemoryInfo info=new ActivityManager.MemoryInfo();manager.getMemoryInfo(info);
        return !info.lowMemory&&info.availMem>=192L*1024*1024;
    }
    private void configureHighResolution(View page){
        boolean enabled=prefs.getBoolean("home_4k",false)&&highResolutionAvailable();
        Display display=getWindowManager().getDefaultDisplay();Display.Mode mode=display.getMode();Point logical=new Point();display.getRealSize(logical);
        displaySignature=currentDisplaySignature();highResolutionConfigured=enabled;
        Point target=HiResSurface.targetSize(mode);
        wallpapers.highResolutionImages(enabled,target.x,target.y);
        boolean mirror=enabled&&(logical.x<target.x||logical.y<target.y);
        if(mirror){if(highResolution==null){highResolution=new HiResSurface(this,(HomeLayer)root,wallpapers,this::disableHighResolution);root.addView(highResolution,new FrameLayout.LayoutParams(-1,-1));}highResolution.updateBufferSize(highResolution.getWidth(),highResolution.getHeight());highResolution.content(page);}
        else if(highResolution!=null){root.removeView(highResolution);highResolution=null;}
        if(!mirror&&dialogHighResolution!=null){if(dialogHighResolution.getParent() instanceof ViewGroup)((ViewGroup)dialogHighResolution.getParent()).removeView(dialogHighResolution);dialogHighResolution=null;}
        else if(dialogHighResolution!=null)dialogHighResolution.updateBufferSize(dialogHighResolution.getWidth(),dialogHighResolution.getHeight());
        if(controlCenter!=null)controlCenter.highResolution(mirror);
    }
    boolean highResolutionSurfaceActive(){return highResolution!=null;}
    private View highResolutionPanel(View panel){
        dialogHighResolution=null;
        if(!highResolutionSurfaceActive())return panel;
        HomeLayer host=new HomeLayer(this);host.addView(panel,new FrameLayout.LayoutParams(-1,-1));
        dialogHighResolution=new HiResSurface(this,host,null,this::disableHighResolution);
        host.addView(dialogHighResolution,new FrameLayout.LayoutParams(-1,-1));dialogHighResolution.content(panel);return host;
    }
    private void toggleHighResolution(){
        boolean on=prefs.getBoolean("home_4k",false);
        if(!on&&!highResolutionAvailable()){Toast.makeText(this,R.string.home_4k_unavailable,Toast.LENGTH_LONG).show();return;}
        prefs.edit().putBoolean("home_4k",!on).apply();refreshHomeLayout();
    }
    void disableHighResolution(){
        if(prefs==null||!prefs.getBoolean("home_4k",false))return;
        prefs.edit().putBoolean("home_4k",false).apply();
        if(dialogHighResolution!=null){if(dialogHighResolution.getParent() instanceof ViewGroup)((ViewGroup)dialogHighResolution.getParent()).removeView(dialogHighResolution);dialogHighResolution=null;}
        if(controlCenter!=null)controlCenter.highResolution(false);
        Toast.makeText(this,R.string.home_4k_fallback,Toast.LENGTH_LONG).show();
        if(root!=null)refreshHomeLayout();
    }

    private void refreshHomeLayout() {
        render();
        if (controlCenter != null && controlCenter.isShowing()) controlCenter.refresh();
    }
    private void returnToSettings(ControlCenter.Section tab){
        showControlCenter(tab,true);
    }
    void showSettings(){showControlCenter();}
    void showAppSettings(){returnToSettings(ControlCenter.Section.HOME);}
    void showAppearance(){returnToSettings(ControlCenter.Section.WALLPAPER);}
    void showWeatherSettings(){returnToSettings(ControlCenter.Section.WEATHER);}
    void showSystemSettings(){returnToSettings(ControlCenter.Section.SETTINGS);}
    void backupMenu(){
        settingsPanel("backup","备份与恢复","选好文件后，可在系统文件选择器里选择 U 盘。配置包含布局、分类、收藏、天气城市和自定义规则。历史记录和背景原文件需单独选择。",new String[]{
            "导出配置（不含历史）","恢复配置或规则","仅导出自定义规则","导出配置和播放历史","另存当前背景文件","重置主页布局"
        },i->{
            if(i==5){
                settingsPanel("reset-layout","重置主页布局","恢复默认分类和排序，保留收藏、背景和播放记录。",new String[]{"取消","重置"},a->{
                    if(a==0){backupMenu();return;}
                    SharedPreferences.Editor editor=prefs.edit();
                    for(String k:prefs.getAll().keySet())if(k.equals("groups")||k.startsWith("members_")||k.startsWith("order_")||k.startsWith("home_show_")||k.equals("home_split_rows"))editor.remove(k);
                    editor.apply();recreate();
                },this::backupMenu);return;
            }
            if(i==3){
                settingsPanel("backup-history","包含播放历史？","文件为明文，可能包含节目名称、播放进度和城市。请保存在自己的设备上。",new String[]{"取消","继续导出"},a->{if(a==0)backupMenu();else backupPicker(923);},this::backupMenu);
            }else backupPicker(920+i);
        },this::showSystemSettings);
    }
    private File activeBackground(){
        File f=new File(prefs.getString("wallpaper_path",""));
        return (wallpapers.kind().equals("image")||wallpapers.kind().equals("video"))&&wallpapers.inLibrary(f)&&f.isFile()?f:null;
    }
    private void backupPicker(int code){
        boolean open=code==921;
        Intent intent=new Intent(open?Intent.ACTION_OPEN_DOCUMENT:Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(open?"*/*":"application/json");
        if(code==924){
            File f=activeBackground();
            if(f==null){Toast.makeText(this,"请先选择已导入的图片或视频",Toast.LENGTH_LONG).show();backupMenu();return;}
            intent.setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE,f.getName());
        }else if(!open)intent.putExtra(Intent.EXTRA_TITLE,code==922?"QuietTV-rules.json":code==923?"QuietTV-with-history.json":"QuietTV-settings.json");
        try{startActivityForResult(intent,code);}catch(Exception e){Toast.makeText(this,"系统缺少文件选择器，请安装支持打开和保存文档的文件管理器",Toast.LENGTH_LONG).show();backupMenu();}
    }
    private void finishBackup(int code,int result,Intent data){
        if(result!=RESULT_OK||data==null||data.getData()==null){backupMenu();return;}
        Uri uri=data.getData();File background=activeBackground();
        storageWorker.execute(()->{
            try{
                if(code==921){
                    JSONObject saved=PortableBackup.read(this,uri);
                    String summary=(saved.has("layout")?"替换主页布局、分类、收藏、温度单位，以及主题颜色、背景加深、动态效果和轮播间隔。"+(saved.has("city")?"替换天气城市。":"保留本机城市。"):"只合并规则。")+
                        "\n包含 "+saved.getJSONObject("rules").length()+" 份规则，跳过同版或旧版，新规则保持停用。"+
                        (saved.has("history")?"\n将替换本机播放历史。":"\n保留本机播放历史。")+
                        "\n保留本机壁纸文件、轮播来源和权限。";
                    handler.post(()->{
                        if(isDestroyed()||isFinishing())return;
                        settingsPanel("backup-confirm","恢复前确认",summary,new String[]{"取消","确认恢复"},i->{
                            if(i==0){backupMenu();return;}
                            try{PortableBackup.restore(this,saved);recreate();}catch(Exception e){backupResult(false);}
                        },this::backupMenu);
                    });return;
                }
                if(code==924){
                    if(background==null||!"content".equals(uri.getScheme()))throw new java.io.IOException();
                    try(java.io.InputStream in=new java.io.FileInputStream(background);java.io.OutputStream out=getContentResolver().openOutputStream(uri,"wt")){
                        byte[] buf=new byte[65536];int count;while((count=in.read(buf))!=-1){if(Thread.currentThread().isInterrupted())throw new java.io.IOException();out.write(buf,0,count);}
                    }
                }else PortableBackup.write(this,uri,code);
                handler.post(()->backupResult(true));
            }catch(Exception e){handler.post(()->backupResult(false));}
        });
    }
    private void backupResult(boolean ok){
        if(isDestroyed()||isFinishing())return;
        Toast.makeText(this,ok?"文件已保存":"操作失败，请检查文件格式、可用空间和读写权限",Toast.LENGTH_LONG).show();backupMenu();
    }
    void chooseTheme(){settingsPanel("theme",getString(R.string.appearance_colors),getString(R.string.appearance_colors_hint),new String[]{getString(R.string.theme_ocean),getString(R.string.theme_dusk),getString(R.string.theme_graphite),getString(R.string.theme_forest)},i->{theme=i;prefs.edit().putInt("theme",theme).putInt("slide_mode",0).putString("wallpaper_kind","theme").apply();render();chooseTheme();},this::showAppearance);}
    void chooseWallpaper(){
        ArrayList<String> rows=new ArrayList<>();
        rows.add("浏览电视和 U 盘");rows.add(getString(R.string.wallpaper_saved,wallpapers.librarySummary()));
        rows.add("恢复内置风景");
        for(String action:new String[]{Intent.ACTION_OPEN_DOCUMENT,Intent.ACTION_GET_CONTENT}){
            Intent pick=new Intent(action).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            if(pick.resolveActivity(getPackageManager())!=null){rows.add(getString(R.string.wallpaper_picker));break;}
        }
        settingsPanel("wallpaper","更换壁纸","选择图片或视频后会立即应用，并保存到电视。",rows.toArray(new String[0]),i->{
            if(i==0){
                if(checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)!=PackageManager.PERMISSION_GRANTED)
                    requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE},902);
                else browseRoots();
            }else if(i==1)browseFolder(wallpapers.library(),wallpapers.library());
            else if(i==2){prefs.edit().putInt("slide_mode",0).putString("wallpaper_kind","builtin").apply();render();showAppearance();}
            else pickDocument();
        },this::showAppearance);
    }
    void pickDocument(){Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"image/*","video/*"}).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);try{startActivityForResult(i,903);}catch(Exception first){try{Intent fallback=new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"image/*","video/*"}).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);startActivityForResult(fallback,903);}catch(Exception second){Toast.makeText(this,"系统没有文件选择器，可使用 U 盘 / 旧系统文件浏览",Toast.LENGTH_LONG).show();chooseWallpaper();}}}
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request==930){slides.tree(result==RESULT_OK&&data!=null?data.getData():null);return;}if(request>=920&&request<=924){finishBackup(request,result,data);return;}if((request==903||request==904)&&(result!=RESULT_OK||data==null||data.getData()==null)){if(settingsOpen){if(request==903)chooseWallpaper();else showPlaybackRules();}return;}if(request==904&&result==RESULT_OK&&data!=null&&data.getData()!=null){importPlaybackRule(data.getData());return;}if(request==903&&result==RESULT_OK&&data!=null&&data.getData()!=null){ProgressDialog progress=new ProgressDialog(this);progress.setTitle("正在导入背景");progress.setMessage("正在复制选定文件…");progress.setIndeterminate(true);progress.setCancelable(true);progress.setOnCancelListener(d->wallpapers.cancelImport());progress.show();wallpapers.importDocument(data.getData(),(ok,video)->{if(progress.isShowing())progress.dismiss();if(!isFinishing())Toast.makeText(this,ok?"已应用背景":"导入失败；请检查格式、容量、存储空间或文件提供器",Toast.LENGTH_LONG).show();if(!isFinishing()){if(ok)render();if(settingsOpen)chooseWallpaper();}});}}
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results){super.onRequestPermissionsResult(request,permissions,results);if(request==931){slides.channels(false);return;}if(request==906){browsePlaybackRuleRoots();return;}if(request==905){WatchNextHistory.refresh();render();Toast.makeText(this,results.length>0&&results[0]==PackageManager.PERMISSION_GRANTED?"已授权，等待系统继续观看记录":"未授权，仍可打开原应用",Toast.LENGTH_LONG).show();if(settingsOpen)showPlaybackRules();}if(request==902){if(results.length>0&&results[0]==PackageManager.PERMISSION_GRANTED)browseRoots();else{Toast.makeText(this,"未授权，仍可使用内置风景和已保存背景",Toast.LENGTH_LONG).show();if(settingsOpen)chooseWallpaper();}}}
    void browseRoots(){
        final ArrayList<File> roots=new ArrayList<>();final ArrayList<String> names=new ArrayList<>();File local=Environment.getExternalStorageDirectory();if(local!=null){roots.add(local);names.add("电视本地文件");}File[] storage=new File("/storage").listFiles();if(storage!=null)for(File f:storage){String n=f.getName();if(f.isDirectory()&&f.canRead()&&!n.equals("emulated")&&!n.equals("self")){roots.add(f);names.add("U 盘 / 存储 · "+n);}}roots.add(wallpapers.library());names.add("已保存背景");settingsPanel("storage","选择存储位置","只读取你选定的图片或视频",names.toArray(new String[0]),i->browseFolder(roots.get(i),roots.get(i)),this::chooseWallpaper);
    }
    void browseFolder(final File folder,final File allowedRoot){
        try{String base=allowedRoot.getCanonicalPath(),path=folder.getCanonicalPath();if(!path.equals(base)&&!path.startsWith(base+File.separator))return;}catch(Exception e){return;}
        storageWorker.execute(()->{File[] files=folder.listFiles();final ArrayList<File> items=new ArrayList<>();if(files!=null)for(File f:files)if(!f.getName().startsWith(".")&&(f.isDirectory()||Wallpapers.picture(f)||Wallpapers.video(f)))items.add(f);Collections.sort(items,new Comparator<File>(){public int compare(File a,File b){if(a.isDirectory()!=b.isDirectory())return a.isDirectory()?-1:1;return a.getName().compareToIgnoreCase(b.getName());}});handler.post(()->{if(!foreground||isFinishing())return;if(files==null){Toast.makeText(MainActivity.this,"这个位置暂时无法读取",Toast.LENGTH_LONG).show();return;}showFolder(folder,allowedRoot,items,0);});});
    }
    private void showFolder(final File folder,final File allowedRoot,final ArrayList<File> items,final int page){final boolean parent=!folder.equals(allowedRoot);final int pageSize=40,start=page*pageSize,end=Math.min(items.size(),start+pageSize);ArrayList<String> labels=new ArrayList<>();labels.add(parent?"返回上一级":"返回存储位置");if(page>0)labels.add("上一页");for(int i=start;i<end;i++){File f=items.get(i);labels.add((f.isDirectory()?"文件夹 · ":Wallpapers.video(f)?"视频 · ":"图片 · ")+f.getName());}if(end<items.size())labels.add("下一页（"+(items.size()-end)+" 项未显示）");settingsPanel("folder-"+folder.getAbsolutePath(),folder.equals(allowedRoot)?"选择图片或视频":folder.getName(),"第 "+(page+1)+" 页 · "+items.size()+" 项；图片 50 MB 内、视频 400 MB 内；背景库上限 64 项 / 1 GB",labels.toArray(new String[0]),new Choice(){public void pick(int i){if(i==0){if(parent)browseFolder(folder.getParentFile(),allowedRoot);else browseRoots();return;}int itemStart=1;if(page>0){if(i==1){showFolder(folder,allowedRoot,items,page-1);return;}itemStart++;}int itemIndex=start+i-itemStart;if(itemIndex>=end){showFolder(folder,allowedRoot,items,page+1);return;}File f=items.get(itemIndex);if(f.isDirectory())browseFolder(f,allowedRoot);else if(wallpapers.inLibrary(f))manageSavedWallpaper(f);else importWallpaper(f);}},()->{if(parent)browseFolder(folder.getParentFile(),allowedRoot);else browseRoots();});}
    void importWallpaper(final File f){final ProgressDialog progress=new ProgressDialog(this);progress.setTitle("正在导入背景");progress.setMessage(f.getName());progress.setIndeterminate(true);progress.setCancelable(true);progress.setOnCancelListener(d->wallpapers.cancelImport());progress.show();wallpapers.importFile(f,new Wallpapers.Imported(){public void done(boolean ok,boolean video){if(progress.isShowing())progress.dismiss();if(!isFinishing())Toast.makeText(MainActivity.this,ok?(video?"已应用视频背景":"已应用图片背景"):"导入失败；请检查格式、容量、存储空间或文件读取权限",Toast.LENGTH_LONG).show();if(!isFinishing()){if(ok)render();if(settingsOpen)chooseWallpaper();}}});}
    void manageSavedWallpaper(final File file){
        String kind=prefs.getString("wallpaper_kind","builtin");final boolean current=(kind.equals("image")||kind.equals("video"))&&file.getAbsolutePath().equals(prefs.getString("wallpaper_path",""));
        settingsPanel("saved-wallpaper","已保存背景",file.getName()+" · "+(file.length()/1048576)+" MB",new String[]{"应用此背景",current?"删除并恢复内置背景":"删除保存文件",getString(R.string.back)},i->{
            if(i==0)importWallpaper(file);else if(i==2)chooseWallpaper();else settingsPanel("delete-wallpaper","删除保存背景？",current?"当前背景将先恢复为内置背景。":"该文件将从静幕的背景库中删除。",new String[]{getString(R.string.cancel),"删除"},n->{if(n==0)manageSavedWallpaper(file);else if(wallpapers.deleteSaved(file.getAbsolutePath())){render();chooseWallpaper();}else{Toast.makeText(this,"无法删除该文件",Toast.LENGTH_LONG).show();manageSavedWallpaper(file);}},()->manageSavedWallpaper(file));
        },this::chooseWallpaper);
    }
    void showGroups(){ArrayList<String> names=new ArrayList<>();for(Group g:groups)names.add(g.title+" · "+((g.id.equals("recent")||g.row||(g.id.equals("favorites")&&prefs.getBoolean("home_split_rows",false)))?"横向一排":"网格"));names.add("＋ 添加分类");settingsPanel("groups",getString(R.string.settings_categories),getString(R.string.categories_hint),names.toArray(new String[0]),i->{if(i==groups.size())addGroup();else editGroup(groups.get(i));},this::showAppSettings);}
    void addGroup(){settingsPanel("add-group","添加分类","长按应用卡片可添加到分类",new String[]{"影音","工具","游戏","其他","自定义名称"},i->{if(i==4)editName(null);else createGroup(new String[]{"影音","工具","游戏","其他"}[i]);},this::showGroups);}
    void createGroup(String title){groups.add(Math.max(0,groups.size()-1),new Group("group-"+System.currentTimeMillis(),title,true));saveGroups();render();showGroups();}
    void editName(final Group group){final EditText input=new EditText(this);input.setSingleLine(true);input.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,sp(18));input.setText(group==null?"":group.title);input.setHint("分类名称");input.setPaddingRelative(dp(16),dp(10),dp(16),dp(10));new AlertDialog.Builder(this).setTitle(group==null?"新分类":"分类名称").setView(input).setPositiveButton("保存",new DialogInterface.OnClickListener(){public void onClick(DialogInterface d,int which){String name=input.getText().toString().trim();if(name.isEmpty())return;if(group==null)createGroup(name);else{group.title=name;saveGroups();render();editGroup(group);}}}).setNegativeButton("取消",(d,n)->{if(group==null)showGroups();else editGroup(group);}).setOnCancelListener(d->{if(group==null)showGroups();else editGroup(group);}).show();}
    void editGroup(final Group g){if(g.id.equals("favorites")&&prefs.getBoolean("home_split_rows",false)){settingsPanel("group-favorites",g.title,getString(R.string.favorite_order_hint),new String[]{"重命名","分类上移","分类下移"},i->{if(i==0){editName(g);return;}int at=groups.indexOf(g),next=at+(i==1?-1:1);if(next>=0&&next<groups.size())Collections.swap(groups,at,next);saveGroups();render();editGroup(g);},this::showGroups);return;}if(g.id.equals("recent")){settingsPanel("group-recent",g.title,getString(R.string.recent_order_hint),new String[]{"分类上移","分类下移"},i->{int at=groups.indexOf(g),next=at+(i==0?-1:1);if(next>=0&&next<groups.size())Collections.swap(groups,at,next);saveGroups();render();editGroup(g);},this::showGroups);return;}ArrayList<String> options=new ArrayList<>(Arrays.asList("重命名",g.row?"改为网格":"改为横向一排","分类上移","分类下移"));if(!g.id.equals("favorites")&&!g.id.equals("all")&&!g.id.equals("inputs"))options.add("删除此分类");settingsPanel("group-"+g.id,g.title,getString(R.string.category_hint),options.toArray(new String[0]),i->{if(i==0){editName(g);return;}if(i==1)g.row=!g.row;if(i==2||i==3){int at=groups.indexOf(g),next=at+(i==2?-1:1);if(next>=0&&next<groups.size())Collections.swap(groups,at,next);}if(i==4)groups.remove(g);saveGroups();render();if(i==4)showGroups();else editGroup(g);},this::showGroups);}
    void selectNeighborAfterRemoval(App app,Group group){ArrayList<App> items=homeApps(group);int index=-1;for(int i=0;i<items.size();i++)if(items.get(i).pkg.equals(app.pkg)){index=i;break;}selected=group.id.equals("favorites")?"empty|favorites":"";if(index>=0){int neighbor=index+1<items.size()?index+1:index-1;if(neighbor>=0)selected=group.id+"|"+items.get(neighbor).pkg;}}
    void showAppMenu(final App a,final Group g){String details=(a.port==null?"应用操作":inputStatus(a.port))+"\n"+getString(R.string.organize_move_hint);panel(a.name,details,new String[]{a.port==null?"打开应用":"进入输入源",favorites.contains(a.pkg)?"从常用移除":"添加到常用","移动位置",hidden.contains(a.pkg)?"显示在主页":"从主页隐藏","添加 / 移出分类",a.port==null?"应用信息":"刷新接入状态"},new Choice(){public void pick(int i){if(i==0){openApp(a);return;}if(i==1){boolean removed=favorites.contains(a.pkg);if(removed&&g.id.equals("favorites"))selectNeighborAfterRemoval(a,g);if(removed)favorites.remove(a.pkg);else favorites.add(a.pkg);save();render();Toast.makeText(MainActivity.this,removed?R.string.organize_favorite_removed:R.string.organize_favorite_added,Toast.LENGTH_SHORT).show();}else if(i==2){beginMoving(a,g);}else if(i==3){boolean hide=!hidden.contains(a.pkg);if(hide&&!manage)selectNeighborAfterRemoval(a,g);if(hide)hidden.add(a.pkg);else hidden.remove(a.pkg);save();render();Toast.makeText(MainActivity.this,hide?R.string.organize_hidden:R.string.organize_shown,Toast.LENGTH_SHORT).show();}else if(i==4)chooseMembership(a);else if(i==5){if(a.port==null){Intent info=SystemEntrypoints.appInfo(MainActivity.this,a.pkg);if(info==null)Toast.makeText(MainActivity.this,"系统未提供应用信息入口",Toast.LENGTH_LONG).show();else launch(info,"应用信息");}else refreshInputs();}}});}
    void chooseMembership(final App a){final ArrayList<Group> custom=new ArrayList<>();ArrayList<String> choices=new ArrayList<>();for(Group g:groups)if(!g.id.equals("favorites")&&!g.id.equals("all")&&!g.id.equals("inputs")&&!g.id.equals("recent")){custom.add(g);boolean member=prefs.getStringSet("members_"+g.id,Collections.<String>emptySet()).contains(a.pkg);choices.add((member?"移出 · ":"添加到 · ")+g.title);}if(custom.isEmpty()){addGroup();return;}panel("应用分类",a.name,choices.toArray(new String[0]),new Choice(){public void pick(int i){Group g=custom.get(i);Set<String> m=new HashSet<>(prefs.getStringSet("members_"+g.id,Collections.<String>emptySet()));if(m.contains(a.pkg))m.remove(a.pkg);else m.add(a.pkg);prefs.edit().putStringSet("members_"+g.id,m).apply();render();}});}
    void openApp(App app){
        if(app.port==null||app.port.children.size()<2){launch(app.intent,app.name);return;}
        final ArrayList<InputSources.Port> routes=new ArrayList<>();routes.add(app.port);routes.addAll(app.port.children);
        String[] labels=new String[routes.size()];labels[0]=getString(R.string.input_physical_route,app.name);for(int i=1;i<labels.length;i++)labels[i]=routes.get(i).name;
        panel(getString(R.string.input_choose_device,app.name),getString(R.string.input_choose_hint),labels,i->{InputSources.Port route=routes.get(i);launch(route.intent,route.name);});
    }
    void launch(Intent i,String name){try{if(i==null)throw new ActivityNotFoundException();startActivity(i);}catch(Exception e){Toast.makeText(this,"暂时无法打开"+name,Toast.LENGTH_LONG).show();}}
    void openPackage(String p){Intent i=getPackageManager().getLeanbackLaunchIntentForPackage(p);if(i==null)i=getPackageManager().getLaunchIntentForPackage(p);if(i==null){Toast.makeText(this,"这个应用尚未安装或没有可用入口",Toast.LENGTH_LONG).show();return;}launch(i,"");}
    void openSettings(){Intent i=SystemEntrypoints.settings(this);if(i!=null)launch(i,"设置");else Toast.makeText(this,"请使用遥控器或原桌面的系统设置入口",Toast.LENGTH_LONG).show();}
    void showSetup(){final boolean fromSettings=settingsOpen;String status=getString(SystemEntrypoints.defaultHome(this)?R.string.setup_home_active:R.string.setup_home_inactive);settingsPanel("setup",getString(R.string.settings_help),status+"\n\n"+getString(R.string.setup_navigation_guide)+"\n\n"+getString(R.string.setup_features)+"\n\n"+getString(R.string.setup_home_behavior),new String[]{getString(R.string.settings_done),getString(R.string.settings_default_home),getString(R.string.settings_home_key),getString(R.string.settings_playback),getString(R.string.settings_other_home),getString(R.string.settings_compatibility)},i->{if(i==0){if(fromSettings)showSystemSettings();else settingsOpen=false;}else if(i==1)chooseDefaultHome();else if(i==2)showHomeKeyFix();else if(i==3)showContentSettings();else if(i==4)openOriginal();else if(i==5)showCompatibility();},fromSettings?this::showSystemSettings:null);}
    void chooseDefaultHome(){Intent i=SystemEntrypoints.homeSettings(this);if(i!=null){launch(i,"默认桌面设置");return;}panel("默认桌面设置","系统未提供通用的默认桌面设置页。可按 Home 查看是否出现桌面选择，选择静幕并设为始终使用；部分厂商需要使用电脑设置。\n\n恢复时在同一入口选择原桌面即可。",new String[]{"打开电视设置","返回"},n->{if(n==0)openSettings();});}
    void showHomeKeyFix(){
        boolean enabled=prefs.getBoolean("home_key_fix",false),service=homeKeyServiceEnabled(),connected=HomeKeyService.connected;long verified=prefs.getLong("home_key_last_return",0),pending=prefs.getLong("home_key_pending",0);String requested=enabled?"Home 键修复 · 已申请":"Home 键修复 · 已关闭";String serviceState=!service?"无障碍服务 · 未启用":connected?"无障碍服务 · 已连接":"无障碍服务 · 等待系统连接";String effect=pending>0&&System.currentTimeMillis()-pending<60000?"等待用户按 Home 验证":verified>0?"最近返回静幕 · "+new SimpleDateFormat("M/d HH:mm",Locale.getDefault()).format(new Date(verified)):"Home 键效果 · 尚未验证";
        settingsPanel("home-key",getString(R.string.settings_home_key),requested+"\n"+serviceState+"\n"+effect+"\n\n部分固件会保留原厂 Home 路由，长按 Home 的系统菜单也可能受影响。先在系统无障碍设置中由你启用服务，再关闭此页并按一次遥控器 Home；返回后状态会记录为已返回。遇到按键异常，可关闭本功能或在系统设置中停用服务。",
            new String[]{requested,serviceState,"准备 Home 键验证","打开系统无障碍设置","返回"},
            new Choice(){public void pick(int i){
                if(i==0){prefs.edit().putBoolean("home_key_fix",!enabled).apply();HomeKeyService.requestFiltering(!enabled);if(!enabled&&!service){Toast.makeText(MainActivity.this,"还差一步：在系统无障碍设置中启用“静幕 · Home 键修复”",Toast.LENGTH_LONG).show();openAccessibilitySettings();}else showHomeKeyFix();}
                else if(i==1){if(service)showHomeKeyFix();else openAccessibilitySettings();}
                else if(i==2){prefs.edit().putLong("home_key_pending",System.currentTimeMillis()).apply();Toast.makeText(MainActivity.this,"请关闭此页后按遥控器 Home；返回静幕后会记录结果",Toast.LENGTH_LONG).show();}
                else if(i==3)openAccessibilitySettings();else showSystemSettings();
            }},this::showSystemSettings);
    }
    boolean homeKeyServiceEnabled(){try{String values=Settings.Secure.getString(getContentResolver(),Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);return DevicePolicy.accessibilityServiceEnabled(values,getPackageName(),HomeKeyService.class.getName());}catch(Exception e){return false;}}
    void openAccessibilitySettings(){Intent i=SystemEntrypoints.accessibilitySettings(this);if(i!=null){settingsReturn=this::showHomeKeyFix;launch(i,"无障碍设置");}else Toast.makeText(this,"系统未提供无障碍设置入口",Toast.LENGTH_LONG).show();}
    void showCompatibility(){
        String version="未知";try{version=getPackageManager().getPackageInfo(getPackageName(),0).versionName;}catch(Exception ignored){}
        android.app.ActivityManager manager=(android.app.ActivityManager)getSystemService(ACTIVITY_SERVICE);boolean lowRam=manager!=null&&manager.isLowRamDevice();int inputCount=0;for(App app:apps)if(app.port!=null)inputCount++;
        int windowWidth=root==null?0:root.getWidth(),windowHeight=root==null?0:root.getHeight();
        DeviceCapability home=SystemEntrypoints.defaultHome(this)?DeviceCapability.available("home","静幕是当前默认桌面"):DeviceCapability.optional("home","其他桌面或系统不可读");
        DeviceCapability inputs=InputSources.capability(inputCount);
        DeviceCapability media=GenericMediaHistory.capability(this),video=wallpapers.videoCapability();
        DeviceCapability homeSettings=SystemEntrypoints.capability(this,"home_settings","系统未提供默认桌面设置入口",SystemEntrypoints.homeSettings(this));
        DeviceCapability notificationSettings=SystemEntrypoints.capability(this,"notification_settings","系统未提供通知访问设置入口",SystemEntrypoints.notificationAccessSettings(this));
        String detail="静幕 "+version+" · Android "+Build.VERSION.RELEASE+" / API "+Build.VERSION.SDK_INT+"\n"+Build.MANUFACTURER+" "+Build.MODEL+(lowRam?" · 低内存设备":"")+"\n应用窗口："+windowWidth+" × "+windowHeight+" px\n"+capabilityLine("当前 HOME",home)+"\n"+capabilityLine("输入源",inputs)+"\n"+capabilityLine("媒体识别",media)+"\n"+capabilityLine("视频背景",video)+"\n节目海报轮播 · "+(slides.channelSupport()?"系统提供节目表，内容取决于视频应用":"系统未提供兼容的电视节目表，可使用本地图片轮播")+"\n"+capabilityLine("默认桌面设置",homeSettings)+"\n"+capabilityLine("通知访问设置",notificationSettings)+"\nHome 键修复："+(prefs.getBoolean("home_key_fix",false)?(homeKeyServiceEnabled()?(HomeKeyService.connected?"服务已连接":"服务已启用，等待连接"):"已申请，服务未启用"):"未开启，可选")+"\n\n多厂商实机验证仍在进行。HOME 路由、输入源、解码器和续播能力取决于设备及应用。";
        settingsPanel("compatibility",getString(R.string.settings_compatibility),detail,new String[]{getString(R.string.settings_help),getString(R.string.back)},i->{if(i==0)showSetup();else showSystemSettings();},this::showSystemSettings);
    }
    String capabilityLine(String label,DeviceCapability capability){String state=capability.state==DeviceCapability.State.AVAILABLE?getString(R.string.capability_available):capability.state==DeviceCapability.State.OPTIONAL?getString(R.string.capability_optional):capability.state==DeviceCapability.State.WAITING?getString(R.string.capability_waiting):capability.state==DeviceCapability.State.UNSUPPORTED?getString(R.string.capability_unsupported):getString(R.string.capability_inactive);return label+"："+state+" · "+capability.reason;}
    void openOriginal(){final ArrayList<ResolveInfo> homes=SystemEntrypoints.otherHomes(this);if(homes.isEmpty()){panel("其他桌面","没有检测到可打开的其他桌面。请通过系统默认应用设置恢复；不要停用或卸载原桌面。",new String[]{"打开电视设置","返回"},i->{if(i==0)openSettings();});return;}String[] labels=new String[homes.size()];for(int n=0;n<labels.length;n++)labels[n]=homes.get(n).loadLabel(getPackageManager()).toString();Choice open=n->{ResolveInfo r=homes.get(n);launch(SystemEntrypoints.homeQuery().setComponent(new ComponentName(r.activityInfo.packageName,r.activityInfo.name)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),labels[n]);};if(homes.size()==1)open.pick(0);else panel("打开其他桌面","这次打开不改变默认桌面；长期恢复请到系统默认应用设置选择",labels,open);}
    @Override public void onBackPressed(){if(prefs==null)return;if(!moving.isEmpty()){finishMoving();return;}if(manage){manage=false;selected="";render();if(settingsOpen)showAppSettings();return;}panel("返回原厂桌面？","新桌面的设置会自动保存",new String[]{"留在新桌面","返回原厂桌面"},new Choice(){public void pick(int i){if(i==1)openOriginal();}});}

    class Tile extends View {
        App app;final Group group;final Paint p=new Paint(3);final RectF r=new RectF();final Path clip=new Path();
        UiIcon inputIcon;
        UiIcon hiddenIcon;
        Tile(Context context, App app, Group group) {
            super(context);
            this.group = group;
            setFocusableInTouchMode(true);
            setClickable(true);
            bind(app);
            setOnFocusChangeListener((v, focused) -> focusChanged(v, focused));
        }
        void bind(App app) {
            this.app = app;
            setTag(group.id+"|"+app.pkg);
            inputIcon = app.port == null ? null : new UiIcon(sourceGlyph(app.port), dp(26), WHITE, false);
            boolean hiddenApp = hidden.contains(app.pkg);
            hiddenIcon = manage || hiddenApp ? new UiIcon(UiIcon.Glyph.EYE_OFF, dp(18), WHITE, true) : null;
            setContentDescription(app.name + (app.port != null ? "，" + inputStatus(app.port)
                    : hiddenApp ? "，已隐藏" : ""));
            invalidate();
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);float w=getWidth(),h=getHeight();boolean f=isFocused(),compact=app.port!=null&&group.id.equals("inputs")&&group.row&&!manage;float bottom=compact?h-dp(3):h-dp(27);r.set(dp(3),dp(3),w-dp(3),bottom);float radius=dp(12);p.setStyle(Paint.Style.FILL);
            p.setColor(f?0x5a030b13:0x35030b13);c.drawRoundRect(new RectF(r.left,r.top+dp(4),r.right,r.bottom+dp(4)),radius,radius,p);
            p.setShader(new LinearGradient(0,0,w,bottom,new int[]{app.port==null?app.color:0xbe273c48,0xea122330},null,Shader.TileMode.CLAMP));c.drawRoundRect(r,radius,radius,p);p.setShader(null);
            c.save();clip.reset();clip.addRoundRect(r,radius,radius,Path.Direction.CW);c.clipPath(clip);
            if(app.port!=null){
                boolean rtl=getLayoutDirection()==View.LAYOUT_DIRECTION_RTL;float x=compact?(rtl?w-dp(37):dp(37)):w/2,y=compact?r.centerY():r.centerY()-dp(6);p.setColor(0x22cce0e9);c.drawCircle(x,y,dp(22),p);
                inputIcon.setBounds((int)x - dp(13), (int)y - dp(13), (int)x + dp(13), (int)y + dp(13));
                inputIcon.draw(c);
                if(compact){float textX=rtl?w-dp(73):dp(73);p.setTypeface(Typeface.create("sans-serif-medium",0));p.setTextAlign(rtl?Paint.Align.RIGHT:Paint.Align.LEFT);p.setColor(WHITE);p.setTextSize(sp(16));c.drawText(app.name,textX,y-dp(3),p);}
                float textX=compact?(rtl?w-dp(73):dp(73)):w/2;p.setTypeface(Typeface.create("sans-serif",0));p.setTextAlign(compact?(rtl?Paint.Align.RIGHT:Paint.Align.LEFT):Paint.Align.CENTER);p.setTextSize(sp(11));p.setColor(InputSources.displayState(app.port)==InputSources.CONNECTED?0xffa5e8cb:0xffa5bac6);String status=TextUtils.ellipsize(inputStatus(app.port),new android.text.TextPaint(p),w-dp(compact?90:20),TextUtils.TruncateAt.END).toString();c.drawText(status,textX,compact?y+dp(17):r.bottom-dp(9),p);
                if(app.port.number>0){p.setColor(InputSources.displayState(app.port)==InputSources.CONNECTED?0xff80dbb2:0xff647984);c.drawCircle(rtl?dp(15):w-dp(15),dp(15),dp(3),p);}
            }
            else if(app.banner!=null&&prefs.getBoolean("banners",true)){int bw=Math.max(1,app.banner.getIntrinsicWidth()),bh=Math.max(1,app.banner.getIntrinsicHeight());float scale=Math.max(r.width()/bw,r.height()/bh);int sw=(int)(bw*scale),sh=(int)(bh*scale);int x=(int)(r.centerX()-sw/2f),y=(int)(r.centerY()-sh/2f);app.banner.setBounds(x,y,x+sw,y+sh);app.banner.draw(c);}
            else{p.setShader(new RadialGradient(w*.5f,r.centerY(),w*.65f,new int[]{0x30ffffff,0x00ffffff},null,Shader.TileMode.CLAMP));c.drawRect(r,p);p.setShader(null);int size=(int)(r.height()*.50);int x=(int)(w-size)/2,y=(int)(r.centerY()-size/2f);app.icon.setBounds(x,y,x+size,y+size);app.icon.draw(c);}
            if(!f||hidden.contains(app.pkg)){p.setColor(hidden.contains(app.pkg)?0x990a1220:0x180a1220);c.drawRect(r,p);}c.restore();p.setColor(f?WHITE:0x35c2d6e2);p.setStrokeWidth(dp(f?2:1));p.setStyle(Paint.Style.STROKE);c.drawRoundRect(r,radius,radius,p);p.setStyle(Paint.Style.FILL);
            boolean rtl = getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            boolean hiddenApp = hidden.contains(app.pkg);
            if (hiddenIcon != null && hiddenApp) {
                int left = rtl ? getWidth() - dp(29) : dp(11);
                hiddenIcon.setBounds(left, dp(10), left + dp(18), dp(28));
                hiddenIcon.draw(c);
            }
            p.setTypeface(Typeface.create("sans-serif-medium", 0));
            p.setTextAlign(Paint.Align.CENTER);
            p.setShadowLayer(dp(3), 0, dp(1), 0xeb040b13);
            if (!compact) {
                p.setTextSize(sp(13));
                String label = TextUtils.ellipsize(app.name, new android.text.TextPaint(p),
                        w - dp(18), TextUtils.TruncateAt.END).toString();
                p.setColor(hiddenApp ? MUTED : f ? WHITE : 0xffe0e9ee);
                c.drawText(label, w / 2, h - dp(7), p);
            }
            if (moving.equals(getTag())) {
                p.setTextSize(sp(12));
                p.setColor(WHITE);
                c.drawText(rtl ? "→  移动位置  ←" : "←  移动位置  →", w / 2, dp(27), p);
            }
            p.clearShadowLayer();
        }
    }
    class Tool extends TextView {
        private final UiIcon icon;
        private final Drawable focusOutline;

        Tool(Context context, String label, UiIcon.Glyph glyph) {
            super(context);
            icon = new UiIcon(glyph, dp(20), WHITE, true);
            focusOutline = desktopFocusOutline(16);
            setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null);
            setCompoundDrawablePadding(dp(7));
            setPaddingRelative(dp(10), 0, dp(10), 0);
            setGravity(Gravity.CENTER);
            setSingleLine(true);
            setEllipsize(TextUtils.TruncateAt.END);
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, sp(12));
            setTextColor(WHITE);
            setTypeface(Typeface.create("sans-serif-medium", 0));
            setShadowLayer(dp(3), 0, dp(1), 0xeb040b13);
            setFocusableInTouchMode(true);
            setClickable(true);
            setOnFocusChangeListener((view, focused) -> {
                setBackground(focused ? focusOutline : null);
                setPaddingRelative(dp(10), 0, dp(10), 0);
                focusChanged(view, focused);
            });
            update(label, glyph);
        }

        void update(String label, UiIcon.Glyph glyph) {
            setText(label);
            setContentDescription(label);
            icon.setGlyph(glyph);
        }
    }
}
