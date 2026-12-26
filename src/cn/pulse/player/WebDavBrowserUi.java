package cn.pulse.player;
import android.app.*;
import android.graphics.Color;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.ExecutorService;

/**
 * WebDAV / Alist / NAS Lossless Music Library Browser UI.
 * Lets users configure their Alist/NAS WebDAV endpoint, browse folders, play lossless FLAC/WAV/DSD directly,
 * or batch-import an entire lossless album directory into the queue with 1 tap.
 */
final class WebDavBrowserUi {
 private WebDavBrowserUi(){}

 static void show(MainActivity act,PlayerService service,ExecutorService ioPool,Handler mainHandler){
  WebDavClient.Config cfg=WebDavClient.load(act);
  if(!cfg.isConfigured())showConfigDialog(act,service,ioPool,mainHandler,true);
  else showFolderDialog(act,service,ioPool,mainHandler,cfg,cfg.baseUrl,new ArrayDeque<>());
 }

 static void showConfigDialog(MainActivity act,PlayerService service,ExecutorService ioPool,Handler mainHandler,boolean openBrowserOnSave){
  WebDavClient.Config cur=WebDavClient.load(act);
  LinearLayout box=new LinearLayout(act);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(act.dp(18),act.dp(8),act.dp(18),act.dp(4));

  TextView tip=act.text("支持 Alist / OpenList / 群晖 / 威联通 / 坚果云等标准 WebDAV，直连播放 24bit FLAC / WAV / DSD 无损曲库（局域网如 http://192.168.1.10:5244/dav）。",12,0xffa8a8b2);
  tip.setGravity(Gravity.LEFT);tip.setLineSpacing(0,1.25f);tip.setPadding(0,0,0,act.dp(8));
  box.addView(tip);

  EditText urlEt=act.styledInput("WebDAV 地址（例：https://nas.example.com/dav）");urlEt.setText(cur.baseUrl);
  EditText userEt=act.styledInput("用户名（公开目录可留空）");userEt.setText(cur.user);
  EditText passEt=act.styledInput("密码 / 应用令牌（可留空）");passEt.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);passEt.setText(cur.pass);
  box.addView(urlEt,act.inputMarginLp());
  box.addView(userEt,act.inputMarginLp());
  box.addView(passEt,act.inputMarginLp());

  AlertDialog dlg=new AlertDialog.Builder(act)
   .setTitle("挂载 WebDAV / Alist 无损曲库")
   .setView(box)
   .setPositiveButton("连接并浏览",null)
   .setNeutralButton("清除配置",(d,w)->{WebDavClient.save(act,new WebDavClient.Config("","",""));act.toast("已清除 WebDAV 配置");})
   .setNegativeButton("取消",null)
   .create();
  dlg.setOnShowListener(x->dlg.getButton(-1).setOnClickListener(v->{
   String u=urlEt.getText().toString().trim();
   if(u.isEmpty()){urlEt.setError("请输入 WebDAV 地址");return;}
   WebDavClient.Config next=new WebDavClient.Config(u,userEt.getText().toString(),passEt.getText().toString());
   WebDavClient.save(act,next);
   dlg.dismiss();
   if(openBrowserOnSave)showFolderDialog(act,service,ioPool,mainHandler,next,next.baseUrl,new ArrayDeque<>());
   else act.toast("已保存 WebDAV 配置");
  }));
  act.showStyled(dlg);
 }

 private static void showFolderDialog(MainActivity act,PlayerService service,ExecutorService ioPool,Handler mainHandler,WebDavClient.Config cfg,String dirUrl,ArrayDeque<String> history){
  LinearLayout root=new LinearLayout(act);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(act.dp(14),act.dp(6),act.dp(14),act.dp(6));

  TextView pathTv=act.text("正在连接："+dirUrl,11,0xff9ee8c7);
  pathTv.setGravity(Gravity.LEFT);pathTv.setMaxLines(2);pathTv.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
  pathTv.setPadding(act.dp(4),act.dp(2),act.dp(4),act.dp(6));
  root.addView(pathTv);

  LinearLayout bar=new LinearLayout(act);
  Button backBtn=act.button("← 上级",()->{});
  Button importAllBtn=act.button("导入本目录全部音频",()->{});
  Button cfgBtn=act.button("换服务器",()->{});
  act.addButton(bar,backBtn);act.addButton(bar,importAllBtn);act.addButton(bar,cfgBtn);
  root.addView(bar,new LinearLayout.LayoutParams(-1,-2));

  ListView lv=new ListView(act);
  lv.setDivider(new android.graphics.drawable.ColorDrawable(UiStyle.DIVIDER));
  lv.setDividerHeight(Math.max(1,act.dp(0.6f)));
  root.addView(lv,new LinearLayout.LayoutParams(-1,act.dp(340)));

  final ArrayList<WebDavClient.Entry> entries=new ArrayList<>();
  final ArrayList<String> rows=new ArrayList<>();
  rows.add("正在读取无损曲库目录…");
  ArrayAdapter<String> adapter=new ArrayAdapter<String>(act,android.R.layout.simple_list_item_1,rows){
   public View getView(int pos,View cv,ViewGroup parent){
    TextView tv=(TextView)super.getView(pos,cv,parent);
    tv.setTextColor(Color.WHITE);tv.setTextSize(13f);tv.setPadding(act.dp(8),act.dp(10),act.dp(8),act.dp(10));
    return tv;
   }
  };
  lv.setAdapter(adapter);

  final AlertDialog dlg=new AlertDialog.Builder(act).setTitle("WebDAV / Alist 无损曲库").setView(root).setNegativeButton("关闭",null).create();
  backBtn.setEnabled(!history.isEmpty());
  backBtn.setAlpha(history.isEmpty()?0.4f:1f);
  backBtn.setOnClickListener(v->{
   if(history.isEmpty())return;
   String prev=history.pop();
   dlg.dismiss();
   showFolderDialog(act,service,ioPool,mainHandler,cfg,prev,history);
  });
  cfgBtn.setOnClickListener(v->{dlg.dismiss();showConfigDialog(act,service,ioPool,mainHandler,true);});
  importAllBtn.setOnClickListener(v->{
   if(service==null){act.toast("播放器尚未连接");return;}
   ArrayList<PlayerService.Track> batch=new ArrayList<>();
   for(WebDavClient.Entry e:entries){
    if(e.isAudio())batch.add(new PlayerService.Track(WebDavClient.cleanTitle(e.name),"WebDAV 无损",e.url,0));
   }
   if(batch.isEmpty()){act.toast("当前目录没有可导入的音频文件");return;}
   int start=service.tracks.size();
   int added=service.addUnique(batch);
   if(service.current()==null && !service.tracks.isEmpty())service.play(Math.min(start,service.tracks.size()-1));
   act.refresh();
   act.toast("已从 WebDAV 导入 "+added+" 首无损曲目（重复已跳过）");
  });

  lv.setOnItemClickListener((a,v,pos,id)->{
   if(pos<0 || pos>=entries.size())return;
   WebDavClient.Entry e=entries.get(pos);
   if(e.directory){
    history.push(dirUrl);
    dlg.dismiss();
    showFolderDialog(act,service,ioPool,mainHandler,cfg,e.url,history);
   }else if(e.isAudio()){
    if(service==null){act.toast("播放器尚未连接");return;}
    PlayerService.Track t=new PlayerService.Track(WebDavClient.cleanTitle(e.name),"WebDAV 无损",e.url,0);
    int existingIdx=-1;
    for(int i=0;i<service.tracks.size();i++)if(e.url.equals(service.tracks.get(i).url)){existingIdx=i;break;}
    if(existingIdx>=0)service.play(existingIdx);
    else{int idx=service.tracks.size();service.add(Collections.singletonList(t));service.play(idx);}
    act.refresh();
    dlg.dismiss();
    act.toast("正在无损直连播放："+t.title);
   }
  });

  act.showStyled(dlg);
  ioPool.execute(()->{
   try{
    ArrayList<WebDavClient.Entry> list=WebDavClient.list(cfg,dirUrl);
    mainHandler.post(()->{
     if(act.isFinishing() || act.isDestroyed() || !dlg.isShowing())return;
     entries.clear();entries.addAll(list);
     rows.clear();
     int audioCnt=0;
     for(WebDavClient.Entry e:list){
      if(e.directory)rows.add("📁  "+e.name);
      else{
       audioCnt++;
       String tag=e.isLossless()?"✨ ":"🎵 ";
       String sz=WebDavClient.formatSize(e.sizeBytes);
       rows.add(tag+e.name+(sz.isEmpty()?"":("  ·  "+sz)));
      }
     }
     if(rows.isEmpty())rows.add("（此目录为空或无支持的音频文件）");
     pathTv.setText(dirUrl+"（共 "+audioCnt+" 首音频）");
     adapter.notifyDataSetChanged();
    });
   }catch(Exception ex){
    mainHandler.post(()->{
     if(act.isFinishing() || act.isDestroyed() || !dlg.isShowing())return;
     rows.clear();
     rows.add("连接失败："+(ex.getMessage()==null?"请检查网络与 WebDAV 配置":ex.getMessage()));
     pathTv.setText("连接失败 · 点右上角「换服务器」重新配置");
     adapter.notifyDataSetChanged();
    });
   }
  });
 }
}
