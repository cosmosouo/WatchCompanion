package cn.watchcompanion.toolbox;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.text.DateFormat;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import rikka.shizuku.Shizuku;

public final class MainActivity extends Activity {
    private static final int INK=0xff182d28, MUTED=0xff52645c, GREEN=0xff096554, PALE=0xffe5efe7, PAPER=0xfff4f6f2, WHITE=0xffffffff;
    private static final int PICK=31, SOURCES=32, SHIZUKU=33;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService workers=Executors.newFixedThreadPool(3);
    private final Map<String,Catalog.Release> releases=new HashMap<>();
    private final Map<String,String> issues=new HashMap<>();
    private final Map<String,Integer> scrollOffsets=new HashMap<>();
    private Apps apps; private Transfers transfers;
    private LinearLayout root, page, activityBar; private ScrollView scroll; private TextView progress;
    private boolean permissions, busy, waitingAuth, binding, executing, serviceAttached;
    private String pickId, workLabel=""; private AtomicBoolean cancellation;
    private Shizuku.UserServiceArgs serviceArgs;
    private List<String> accessSelection; private boolean accessMirror,accessMotion;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved); apps=new Apps(this); transfers=new Transfers(apps);
        permissions=saved!=null && saved.getBoolean("permissions"); pickId=saved==null?null:saved.getString("pickId");
        serviceArgs=new Shizuku.UserServiceArgs(new ComponentName(this,PermissionService.class)).daemon(false).processNameSuffix("watch_permissions").version(1);
        Shizuku.addBinderReceivedListenerSticky(binderReady); Shizuku.addBinderDeadListener(binderLost);
        Shizuku.addRequestPermissionResultListener(permissionResult);
        render();
    }
    @Override protected void onResume() { super.onResume(); if(apps!=null){transfers.tidy();render();} }
    @Override protected void onSaveInstanceState(Bundle out) {super.onSaveInstanceState(out);out.putBoolean("permissions",permissions);out.putString("pickId",pickId);}
    @Override protected void onDestroy() {
        if(cancellation!=null) cancellation.set(true); workers.shutdownNow(); main.removeCallbacksAndMessages(null);
        Shizuku.removeBinderReceivedListener(binderReady);Shizuku.removeBinderDeadListener(binderLost);Shizuku.removeRequestPermissionResultListener(permissionResult);
        detachService();super.onDestroy();
    }
    private void ui(Runnable action) { main.post(()->{if(!isFinishing()&&!isDestroyed()) action.run();}); }
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private GradientDrawable shape(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    private void pad(View v,int x,int y){v.setPadding(dp(x),dp(y),dp(x),dp(y));}
    private void space(LinearLayout parent,int height){parent.addView(new Space(this),new LinearLayout.LayoutParams(1,dp(height)));}
    private void gap(LinearLayout parent){parent.addView(new Space(this),new LinearLayout.LayoutParams(dp(8),1));}
    private void weighted(LinearLayout p,View v){p.addView(v,new LinearLayout.LayoutParams(0,-2,1));}
    private TextView text(String value,int sp,int color,boolean bold){
        TextView t=new TextView(this);t.setText(value);t.setTextColor(color);t.setTextSize(sp);t.setIncludeFontPadding(true);
        if(bold)t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));return t;
    }
    private Button btn(String label,boolean primary,Runnable click){
        Button b=new Button(this);b.setText(label);b.setTextSize(14);b.setAllCaps(false);b.setMinWidth(0);b.setMinimumWidth(0);
        b.setMinHeight(dp(44));b.setMinimumHeight(dp(44));pad(b,12,5);b.setTextColor(primary?WHITE:GREEN);b.setStateListAnimator(null);
        b.setBackground(shape(primary?GREEN:PALE,11));b.setOnClickListener(v->click.run());return b;
    }
    private LinearLayout card(int color){LinearLayout box=column();pad(box,15,14);box.setBackground(shape(color,16));page.addView(box,new LinearLayout.LayoutParams(-1,-2));space(page,10);return box;}
    private void subhead(String s){space(page,5);page.addView(text(s,16,INK,true));space(page,8);}
    private CheckBox check(LinearLayout container,String label,boolean initial,java.util.function.Consumer<Boolean> change){
        CheckBox c=new CheckBox(this);c.setText(label);c.setTextColor(INK);c.setTextSize(15);c.setMinHeight(dp(44));
        c.setChecked(initial);c.setOnCheckedChangeListener((v,on)->change.accept(on));container.addView(c);return c;
    }
    private void note(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    private void message(String title,String s){if(!isFinishing()) new AlertDialog.Builder(this).setTitle(title).setMessage(s).setPositiveButton("知道了",null).show();}
    private void go(Intent intent){try{startActivity(intent);}catch(RuntimeException e){message("无法打开", "此系统未提供对应页面。可在手机设置中搜索这项功能。");}}
    private void web(String u){go(new Intent(Intent.ACTION_VIEW,Uri.parse(u)));}
    private void details(String id){go(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+id)));}
    private void openWear(){
        Intent launch=apps.pm.getLaunchIntentForPackage(Catalog.WEAR);
        if(launch!=null){go(launch);return;}
        if(apps.installed(Catalog.WEAR)==null){note("先在应用更新页安装三星智能穿戴");switchPage(false);}
        else details(Catalog.WEAR);
    }
    private void openShizuku(){Intent i=apps.pm.getLaunchIntentForPackage("moe.shizuku.privileged.api");if(i!=null)go(i);else web("https://shizuku.rikka.app/zh-hans/guide/setup/");}
    private String pageKey(){return permissions?"access":"updates";}
    private void switchPage(boolean access){if(scroll!=null)scrollOffsets.put(pageKey(),scroll.getScrollY());permissions=access;scroll=null;render();}
    private void render(){
        if(isDestroyed()||apps==null)return;
        if(scroll!=null)scrollOffsets.put(pageKey(),scroll.getScrollY());
        root=column();root.setBackgroundColor(PAPER);setContentView(root);
        LinearLayout header=column();pad(header,18,9);root.addView(header);header.addView(text("手表配对助手",25,INK,true));space(header,8);
        LinearLayout tabs=row();header.addView(tabs);weighted(tabs,btn("应用更新",!permissions,()->switchPage(false)));gap(tabs);weighted(tabs,btn("权限设置",permissions,()->switchPage(true)));
        activityBar=row();pad(activityBar,18,6);root.addView(activityBar);progress=text(workLabel,14,GREEN,true);weighted(activityBar,progress);
        if(busy && cancellation!=null)activityBar.addView(btn("取消",false,()->{cancellation.set(true);setProgress("正在取消…");}));
        activityBar.setVisibility(busy?View.VISIBLE:View.GONE);
        scroll=new ScrollView(this);scroll.setFillViewport(false);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        page=column();pad(page,18,7);scroll.addView(page);if(permissions)drawAccess();else drawUpdates();space(page,16);
        final ScrollView target=scroll;final int y=scrollOffsets.getOrDefault(pageKey(),0);if(y>0)target.post(()->target.scrollTo(0,y));
    }
    private boolean free(){if(!busy&&!waitingAuth)return true;note("请先等待当前操作完成");return false;}
    private void begin(String label,boolean canCancel){busy=true;workLabel=label;cancellation=canCancel?new AtomicBoolean():null;render();}
    private void setProgress(String s){workLabel=s;if(progress!=null)progress.setText(s);}
    private void finishWork(){busy=false;cancellation=null;workLabel="";render();}
    private static String error(Throwable e){String s=e.getMessage();return s==null||s.trim().isEmpty()?e.getClass().getSimpleName():s;}
    private String since(String key){long t=apps.prefs.getLong(key,0);return t==0?"尚未检查":DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(new Date(t));}

    private void drawUpdates(){
        List<String> ids=apps.ids();int installed=0;for(String id:Catalog.CORE)if(apps.installed(id)!=null)installed++;
        LinearLayout summary=card(0xff164d43);summary.addView(text("已安装 "+installed+" / 3 个配套应用",21,WHITE,true));
        summary.addView(text("上次检查  "+since("checked"),13,0xffd3e8de,false));space(summary,10);
        summary.addView(btn("检查全部更新",false,()->checkVersions(apps.ids())));
        if(transfers.pending()!=null){
            String id=apps.prefs.getString("ready.id","");LinearLayout ready=card(0xffdfefdf);
            ready.addView(text("待安装 · "+apps.title(id),17,INK,true));ready.addView(text(apps.prefs.getString("ready.version",""),14,MUTED,false));space(ready,8);
            LinearLayout line=row();ready.addView(line);weighted(line,btn("继续系统安装",true,this::installReady));gap(line);line.addView(btn("清除暂存",false,()->{if(free()){transfers.discard();render();}}));
        }
        subhead("配套应用");for(String id:Catalog.CORE)appCard(id);
        subhead("手表型号插件");LinearLayout tools=card(WHITE);
        tools.addView(text(ids.size()==3?"首次配对时由三星智能穿戴识别表款。已有新版插件文件时，可在此导入。":"已识别 "+(ids.size()-3)+" 个插件。可导入新版 APK，也可为插件指定 HTTPS 更新源。",14,MUTED,false));space(tools,9);
        LinearLayout actions=row();tools.addView(actions);weighted(actions,btn("打开三星智能穿戴",false,this::openWear));gap(actions);weighted(actions,btn("导入 APK",false,()->pick(null)));
        for(String id:ids)if(Catalog.plugin(id))appCard(id);
    }
    private void appCard(String id){
        boolean plugin=Catalog.plugin(id);PackageInfo p=apps.installed(id);Catalog.Release release=releases.get(id);
        LinearLayout box=card(WHITE);LinearLayout heading=row();box.addView(heading);weighted(heading,text(apps.title(id),18,INK,true));
        Button more=btn("···",false,()->{});more.setContentDescription(apps.title(id)+"的操作");heading.addView(more);more.setOnClickListener(v->appMenu(more,id));
        String role=Catalog.WEAR.equals(id)?"添加手表、管理设备和通知":Catalog.HEALTH.equals(id)?"查看运动、睡眠和健康记录":Catalog.OS.equals(id)?"国行配对向导提示时安装":id;
        box.addView(text(role,13,MUTED,false));space(box,8);
        box.addView(text("本机   "+(p==null?"未安装":p.versionName),14,INK,false));
        String source=apps.prefs.getString("source."+id,"");
        if(release!=null){String remote=release.name.isEmpty()?"下载后核对版本":release.name;
            box.addView(text((plugin?"自选源   ":"应用宝   ")+remote,14,GREEN,false));}
        else if(plugin) box.addView(text(source.isEmpty()?"尚未指定在线来源":"已保存自选来源",13,MUTED,false));
        if(issues.containsKey(id))box.addView(text(issues.get(id),13,0xff944322,false));space(box,8);
        if(plugin && source.isEmpty())box.addView(btn("选择新版插件 APK",false,()->pick(id)));
        else if(release==null)box.addView(btn("检查版本",false,()->checkVersions(Collections.singletonList(id))));
        else if(p!=null && !release.name.isEmpty() && (release.code>0?release.code<=p.getLongVersionCode():release.name.equals(p.versionName)))
            box.addView(btn("重新检查版本",false,()->checkVersions(Collections.singletonList(id))));
        else {String action=p==null?"下载安装包":"下载并核对更新";box.addView(btn(action+(release.size>0?"  ·  "+Math.round(release.size/1048576.0)+" MB":""),true,()->download(id,release)));}
    }
    private void appMenu(View anchor,String id){
        PopupMenu menu=new PopupMenu(this,anchor);
        if(Catalog.CORE.contains(id))menu.getMenu().add("打开版本页").setOnMenuItemClickListener(x->{web(Catalog.page(id));return true;});
        if(Catalog.WEAR.equals(id))menu.getMenu().add("三星官方下载").setOnMenuItemClickListener(x->{web("https://apps.samsung.cn/gear");return true;});
        if(Catalog.plugin(id))menu.getMenu().add("设置插件更新源").setOnMenuItemClickListener(x->{editSource(id);return true;});
        menu.getMenu().add("从文件选择 APK").setOnMenuItemClickListener(x->{pick(id);return true;});
        if(apps.installed(id)!=null)menu.getMenu().add("系统应用信息").setOnMenuItemClickListener(x->{details(id);return true;});
        menu.show();
    }
    private void editSource(String id){
        if(!free())return;EditText input=new EditText(this);input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);input.setSingleLine();
        input.setHint("https://…");input.setText(apps.prefs.getString("source."+id,""));LinearLayout fields=column();pad(fields,20,4);fields.addView(input);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("插件更新源").setMessage("可填固定的最新版 APK 地址，或以 .json 结尾的版本清单地址。安装前会核对包名和已有签名。留空可清除来源。").setView(fields).setNegativeButton("取消",null).setPositiveButton("保存",null).create();
        d.setOnShowListener(x->d.getButton(-1).setOnClickListener(v->{String value=input.getText().toString().trim();
            try{if(!value.isEmpty())Catalog.https(value);apps.prefs.edit().putString("source."+id,value).apply();releases.remove(id);issues.remove(id);d.dismiss();render();}
            catch(Exception e){input.setError("请输入完整的 HTTPS 地址");}}));d.show();
    }
    private void checkVersions(List<String> ids){
        if(!free())return;List<String> targets=new ArrayList<>();for(String id:ids)if(Catalog.CORE.contains(id)||!apps.prefs.getString("source."+id,"").isEmpty())targets.add(id);
        if(targets.isEmpty())return;begin("正在检查版本…",false);final int[] pending={targets.size()}, ok={0};
        for(String id:targets){String source=apps.prefs.getString("source."+id,"");workers.execute(()->{
            Catalog.Release result=null;String problem=null;try{result=Catalog.check(id,source);}catch(Exception e){problem=error(e);}
            final Catalog.Release found=result;final String reason=problem;ui(()->{
                if(found!=null){releases.put(id,found);issues.remove(id);ok[0]++;}else{releases.remove(id);issues.put(id,"检查失败 · "+reason);}
                if(--pending[0]==0){apps.prefs.edit().putLong("checked",System.currentTimeMillis()).apply();finishWork();note("已取得 "+ok[0]+" / "+targets.size()+" 项来源信息");}
                else setProgress("检查版本 · 剩余 "+pending[0]+" 项");
            });});}
    }
    private void pick(String id){if(!free())return;pickId=id;
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try{startActivityForResult(i,PICK);}catch(RuntimeException e){message("无法选择文件","请启用手机的系统文件选择器。");}}
    private void download(String id,Catalog.Release release){if(free())stage(id,release,null);}
    private void stage(String id,Catalog.Release release,Uri uri){
        String description=uri==null?"正在下载":"正在导入";begin(description,true);final AtomicBoolean cancel=cancellation;
        Transfers.Progress report=(done,total)->{if(cancel.get())throw new CancellationException();ui(()->setProgress(description+"  "+(done/1048576)+" MB"+(total>0?" / "+Math.round(total/1048576.0)+" MB":"")));};
        workers.execute(()->{try{
            if(uri!=null)transfers.importFile(uri,id,report);else transfers.download(id,release,report);
            ui(()->{finishWork();if(hasWindowFocus())launchInstaller();else note("安装包已校验，可点继续系统安装");});
        }catch(CancellationException e){ui(()->{finishWork();note("已取消");});}
        catch(Exception e){ui(()->{finishWork();message("安装包处理结果",error(e));});}});
    }
    private void installReady(){
        if(!free())return;File f=transfers.pending();if(f==null){note("暂存文件已清理，请重新下载");render();return;}
        begin("正在核对待安装文件…",false);workers.execute(()->{try{apps.verify(f,apps.prefs.getString("ready.id",""),null);ui(()->{finishWork();launchInstaller();});}
            catch(Exception e){ui(()->{transfers.discard();finishWork();message("安装包处理结果",error(e));});}});
    }
    private void launchInstaller(){
        File f=transfers.pending();if(f==null){render();return;}
        if(!apps.pm.canRequestPackageInstalls()){
            new AlertDialog.Builder(this).setTitle("允许助手发起安装").setMessage("在系统页面打开“允许此来源的应用”。返回后由 Android 显示安装确认。").setNegativeButton("稍后",null)
                .setPositiveButton("打开设置",(d,w)->{try{startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+getPackageName())),SOURCES);}catch(RuntimeException e){details(getPackageName());}}).show();return;
        }
        Uri uri=ApkProvider.uri(f.getName());Intent install=new Intent(Intent.ACTION_VIEW).setDataAndType(uri,ApkProvider.TYPE);
        install.setClipData(ClipData.newRawUri("APK",uri));install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);go(install);
    }
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);
        if(request==PICK && result==RESULT_OK && data!=null && data.getData()!=null && !busy)stage(pickId,null,data.getData());
        if(request==SOURCES && apps.pm.canRequestPackageInstalls() && !busy)installReady();
    }

    private int shizuku(){try{if(!Shizuku.pingBinder())return 0;if(Shizuku.isPreV11()||Shizuku.getVersion()<13)return 1;
        return Shizuku.checkSelfPermission()==PackageManager.PERMISSION_GRANTED?3:2;}catch(RuntimeException e){return 0;}}
    private void drawAccess(){
        int status=shizuku();String[] names={"Shizuku 未连接","需要 Shizuku 13 或更高版本","Shizuku 等待授权","Shizuku 已授权"};
        LinearLayout hero=card(0xff164d43);hero.addView(text(names[status],21,WHITE,true));hero.addView(text(status==3?"选定应用后，可一次配置配对权限。":"在 Shizuku 中用无线调试或 root 启动服务。首次配置时会请求你的授权。",14,0xffd3e8de,false));
        if(status<2){space(hero,8);hero.addView(btn("打开 Shizuku",false,this::openShizuku));}
        subhead("选择要配置的应用");boolean any=false;
        for(String id:apps.ids()){
            PackageInfo p=apps.installed(id);if(p==null)continue;any=true;LinearLayout box=card(WHITE);
            if(apps.trusted(p))check(box,apps.title(id),apps.prefs.getBoolean("selected."+id,true),v->apps.prefs.edit().putBoolean("selected."+id,v).apply());
            else {box.addView(text(apps.title(id),16,INK,true));box.addView(text("签名待核对，暂不参与批量授权。",13,MUTED,false));
                if(Catalog.plugin(id))box.addView(btn("查看已装插件签名",false,()->reviewTrust(id)));}
            box.addView(text("版本 "+p.versionName+"  ·  "+id,12,MUTED,false));space(box,7);
            box.addView(btn("系统权限与后台设置",false,()->details(id)));
        }
        if(!any){LinearLayout empty=card(WHITE);empty.addView(text("尚未找到配套应用。先在应用更新页安装三星智能穿戴。",14,MUTED,false));}
        subhead("配置内容");LinearLayout settings=card(WHITE);
        settings.addView(text("按应用声明开启附近设备和发送通知。旧版蓝牙扫描会用到定位。",14,MUTED,false));
        check(settings,"允许手表读取手机通知",apps.prefs.getBoolean("mirror",false),v->apps.prefs.edit().putBoolean("mirror",v).apply());
        settings.addView(text("仅授予选中的穿戴应用或型号插件，可能读取微信等消息内容。",13,MUTED,false));
        check(settings,"允许三星健康记录身体活动",apps.prefs.getBoolean("motion",false),v->apps.prefs.edit().putBoolean("motion",v).apply());space(settings,7);
        settings.addView(btn("一键配置权限",true,this::startAccess));space(settings,8);
        settings.addView(btn("系统通知使用权",false,()->go(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))));
        space(settings,8);settings.addView(text("自启动、锁屏省电和后台运行请在对应应用的系统设置里调整。",13,MUTED,false));
        String result=apps.prefs.getString("result","");if(!result.isEmpty()){
            subhead("最近配置结果");LinearLayout report=card(WHITE);report.addView(text(since("configured"),12,MUTED,false));space(report,4);
            TextView detail=text(result,14,INK,false);detail.setTextIsSelectable(true);report.addView(detail);
        }
    }
    private void reviewTrust(String id){PackageInfo p=apps.installed(id);Set<String> certs=Apps.signatures(p,false);
        if(certs.size()!=1){message("无法确认签名","请使用系统设置管理该插件。");return;}
        new AlertDialog.Builder(this).setTitle("核对已安装的插件").setMessage(id+"\n\n签名 SHA-256\n"+certs.iterator().next()+"\n\n请确认这是你通过三星智能穿戴或可信原版安装包装好的插件。确认后允许助手为此签名配置配对权限。").setNegativeButton("返回",null)
                .setPositiveButton("信任此签名",(d,w)->{PackageInfo now=apps.installed(id);if(now!=null&&certs.equals(Apps.signatures(now,false)))apps.trustInstalledPlugin(now);render();}).show();}
    private final Shizuku.OnBinderReceivedListener binderReady=()->ui(this::render);
    private final Shizuku.OnBinderDeadListener binderLost=()->ui(()->{if(binding&&!executing){unbindFailed("Shizuku 已停止，请重新启动");}else render();});
    private final Shizuku.OnRequestPermissionResultListener permissionResult=(request,result)->ui(()->{
        if(request!=SHIZUKU || !waitingAuth)return;waitingAuth=false;
        if(result==PackageManager.PERMISSION_GRANTED)bindServiceForAccess();else {render();message("Shizuku 未授权","请在 Shizuku 的已授权应用页面允许手表配对助手，然后再次配置。");}});
    private void startAccess(){
        if(!free())return;accessSelection=new ArrayList<>();
        for(String id:apps.ids())if(apps.trusted(apps.installed(id)) && apps.prefs.getBoolean("selected."+id,true))accessSelection.add(id);
        if(accessSelection.isEmpty()){note("请先安装并选择至少一个签名已确认的应用");return;}
        accessMirror=apps.prefs.getBoolean("mirror",false);accessMotion=apps.prefs.getBoolean("motion",false);
        int state=shizuku();if(state<2){openShizuku();return;}
        if(state==2){try{if(Shizuku.shouldShowRequestPermissionRationale()){openShizuku();return;}waitingAuth=true;Shizuku.requestPermission(SHIZUKU);}
            catch(RuntimeException e){waitingAuth=false;message("授权请求失败",error(e));}return;}
        bindServiceForAccess();
    }
    private final Runnable serviceTimeout=()->{if(binding&&!executing)unbindFailed("连接授权服务超时，请确认 Shizuku 仍在运行，然后重试。");};
    private void bindServiceForAccess(){begin("正在连接授权服务…",false);binding=true;
        try{serviceAttached=true;Shizuku.bindUserService(serviceArgs,connection);main.postDelayed(serviceTimeout,18000);}
        catch(RuntimeException e){unbindFailed(error(e));}}
    private void detachService(){main.removeCallbacks(serviceTimeout);if(serviceAttached){try{Shizuku.unbindUserService(serviceArgs,connection,true);}catch(RuntimeException ignored){}serviceAttached=false;}}
    private void unbindFailed(String why){binding=false;executing=false;detachService();finishWork();message("权限配置未完成",why);}
    private final ServiceConnection connection=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName name,IBinder service){ui(()->{
            if(!binding||executing)return;executing=true;main.removeCallbacks(serviceTimeout);setProgress("正在配置并核验授权结果…");
            List<String> targets=new ArrayList<>(accessSelection);boolean mirror=accessMirror,motion=accessMotion;
            workers.execute(()->{String result;try{result=Access.configure(apps,service,targets,mirror,motion);}catch(Exception e){result="连接中断，可重新执行核对已完成的项目。\n"+error(e);}
                String report=result;ui(()->{binding=false;executing=false;detachService();apps.prefs.edit().putString("result",report).putLong("configured",System.currentTimeMillis()).apply();finishWork();message("权限配置结果",report);});});});}
        @Override public void onServiceDisconnected(ComponentName name){ui(()->{if(binding&&!executing)unbindFailed("授权服务已断开");});}
    };
}
