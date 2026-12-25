package cn.pulse.player;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.os.Handler;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.ExecutorService;

/**
 * 外部音乐软件歌单批量导入与单曲一键换音源界面。
 */
final class PlaylistImportUi {
 private PlaylistImportUi(){}

 static void showImportDialog(Activity activity,PlayerService service,ExecutorService network,Handler handler,Runnable onChanged){
  showImportDialog(activity,service,network,handler,onChanged,"");
 }

 static void showImportDialog(Activity activity,PlayerService service,ExecutorService network,Handler handler,Runnable onChanged,String prefill){
  if(service==null){Toast.makeText(activity,"播放器正在连接，请稍后重试",Toast.LENGTH_SHORT).show();return;}
  float d=activity.getResources().getDisplayMetrics().density;

  ScrollView scroll=new ScrollView(activity);
  LinearLayout box=new LinearLayout(activity);
  box.setOrientation(LinearLayout.VERTICAL);
  box.setPadding(dp(d,16),dp(d,8),dp(d,16),dp(d,8));
  scroll.addView(box);

  TextView guide=new TextView(activity);
  guide.setText(
   "① 直连解析：网易云（含个人主页全选）/ QQ 音乐 / 波点音乐 / 酷我 / 酷狗（概念版链接、分享页或酷狗码）/ 汽水音乐 / 咪咕 / B站收藏夹，点「分享 → 复制链接」直接粘贴即可\n"
   +"② 万能文本：酷狗私密歌单 / Apple Music / Spotify 等，截屏后用相册长按提取文字，或每行一首「歌名 - 歌手」整段粘贴也能批量导入"
  );
  guide.setTextSize(11.5f);guide.setTextColor(0xffd4d4dc);guide.setLineSpacing(0,1.25f);
  guide.setBackground(UiStyle.roundedStrokeBg(activity,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,10));
  guide.setPadding(dp(d,11),dp(d,9),dp(d,11),dp(d,9));
  LinearLayout.LayoutParams gLp=new LinearLayout.LayoutParams(-1,-2);gLp.bottomMargin=dp(d,10);
  box.addView(guide,gLp);

  EditText input=new EditText(activity);
  input.setTextSize(12.5f);
  input.setHint("粘贴歌单分享链接，或每行一首的歌名列表…");
  input.setMinLines(4);input.setMaxLines(9);input.setGravity(Gravity.TOP);
  input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE);
  UiStyle.styleInput(activity,input);
  if(prefill!=null && !prefill.isEmpty())input.setText(prefill);
  box.addView(input,new LinearLayout.LayoutParams(-1,-2));

  LinearLayout tools=new LinearLayout(activity);
  Button pasteBtn=pill(activity,d,"从剪贴板粘贴",()->{
   try{
    ClipboardManager cb=(ClipboardManager)activity.getSystemService(Context.CLIPBOARD_SERVICE);
    ClipData clip=cb==null?null:cb.getPrimaryClip();
    if(clip==null || clip.getItemCount()==0){Toast.makeText(activity,"剪贴板为空",Toast.LENGTH_SHORT).show();return;}
    CharSequence txt=clip.getItemAt(0).coerceToText(activity);
    if(txt!=null)input.setText(txt);
   }catch(Exception e){Toast.makeText(activity,"无法读取剪贴板，请长按输入框手动粘贴",Toast.LENGTH_SHORT).show();}
  });
  Button clearBtn=pill(activity,d,"清空",()->input.setText(""));
  addRowBtn(tools,d,pasteBtn);addRowBtn(tools,d,clearBtn);
  box.addView(tools);

  EditText nameIn=new EditText(activity);
  nameIn.setSingleLine(true);nameIn.setTextSize(13);
  nameIn.setHint("选填歌单名称（留空自动使用原歌单名）");
  nameIn.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(36)});
  UiStyle.styleInput(activity,nameIn);
  LinearLayout.LayoutParams nLp=new LinearLayout.LayoutParams(-1,-2);nLp.topMargin=dp(d,4);nLp.bottomMargin=dp(d,6);
  box.addView(nameIn,nLp);

  final boolean[] alsoFav={false};
  Button favToggle=pill(activity,d,"同时加入「我的喜欢」：关",()->{});
  favToggle.setOnClickListener(v->{
   alsoFav[0]=!alsoFav[0];
   favToggle.setText(alsoFav[0]?"同时加入「我的喜欢」：开（导入后直接进喜欢）":"同时加入「我的喜欢」：关");
  });
  LinearLayout.LayoutParams ftLp=new LinearLayout.LayoutParams(-1,dp(d,40));ftLp.topMargin=dp(d,6);
  box.addView(favToggle,ftLp);

  AlertDialog dlg=new AlertDialog.Builder(activity)
   .setTitle("批量导入其他软件歌单")
   .setView(scroll)
   .setPositiveButton("一键导入",null)
   .setNegativeButton("取消",null)
   .create();
  dlg.setOnShowListener(x->dlg.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v->{
   String raw=input.getText().toString().trim();
   if(raw.isEmpty()){input.setError("先粘贴歌单链接或歌名列表");return;}
   String customName=nameIn.getText().toString().trim();
   dlg.dismiss();
   startImport(activity,service,network,handler,raw,customName,alsoFav[0],onChanged);
  }));
  UiStyle.styleDialog(activity,dlg,accentColor(activity));
 }

 private static void startImport(Activity activity,PlayerService service,ExecutorService network,Handler handler,String raw,String customName,boolean alsoFav,Runnable onChanged){
  ProgressDialog pd=new ProgressDialog(activity);
  pd.setMessage("正在解析歌单…");pd.setCancelable(false);pd.show();
  network.execute(()->{
   try{
    long neUid=PlaylistImporter.detectNeteaseUserId(raw);
    if(neUid>0){
     handler.post(()->{if(!activity.isFinishing() && !activity.isDestroyed())pd.setMessage("正在读取网易云账号全部公开歌单…");});
     ArrayList<PlaylistImporter.NeteaseProfilePlaylist> pls=PlaylistImporter.fetchNeteaseUserPlaylists(neUid);
     handler.post(()->{
      if(activity.isFinishing() || activity.isDestroyed())return;
      pd.dismiss();
      showNeteaseProfilePicker(activity,service,network,handler,pls,alsoFav,onChanged);
     });
     return;
    }
    PlaylistImporter.ImportedPlaylist imported=PlaylistImporter.importFromInput(raw,customName,msg->handler.post(()->{
     if(!activity.isFinishing() && !activity.isDestroyed() && pd.isShowing())pd.setMessage(msg);
    }));
    handler.post(()->{
     if(activity.isFinishing() || activity.isDestroyed())return;
     pd.dismiss();
     saveImportedPlaylists(activity,service,Collections.singletonList(imported),alsoFav,onChanged);
    });
   }catch(Exception e){
    handler.post(()->{
     if(activity.isFinishing() || activity.isDestroyed())return;
     pd.dismiss();
     AlertDialog errDlg=new AlertDialog.Builder(activity)
      .setTitle("歌单导入未完成")
      .setMessage(e.getMessage()==null?"读取歌单失败，请检查链接是否公开或网络是否通畅":e.getMessage())
      .setPositiveButton("重新输入",(d,w)->showImportDialog(activity,service,network,handler,onChanged,raw))
      .setNegativeButton("关闭",null).create();
     UiStyle.styleDialog(activity,errDlg,accentColor(activity));
    });
   }
  });
 }

 private static void showNeteaseProfilePicker(Activity activity,PlayerService service,ExecutorService network,Handler handler,ArrayList<PlaylistImporter.NeteaseProfilePlaylist> pls,boolean alsoFav,Runnable onChanged){
  String[] labels=new String[pls.size()];
  boolean[] checked=new boolean[pls.size()];
  for(int i=0;i<pls.size();i++){
   PlaylistImporter.NeteaseProfilePlaylist p=pls.get(i);
   labels[i]=p.name+"（"+p.trackCount+" 首）";
   checked[i]=true;
  }
  AlertDialog pickDlg=new AlertDialog.Builder(activity)
   .setTitle("选择要导入的网易云歌单（已全选 "+pls.size()+" 个）")
   .setMultiChoiceItems(labels,checked,(d,which,isChecked)->checked[which]=isChecked)
   .setPositiveButton("一键导入所选",(d,w)->{
    ArrayList<PlaylistImporter.NeteaseProfilePlaylist> selected=new ArrayList<>();
    for(int i=0;i<pls.size();i++)if(checked[i])selected.add(pls.get(i));
    if(selected.isEmpty()){Toast.makeText(activity,"未勾选任何歌单",Toast.LENGTH_SHORT).show();return;}
    ProgressDialog pd=new ProgressDialog(activity);
    pd.setMessage("正在批量拉取 "+selected.size()+" 个歌单…");pd.setCancelable(false);pd.show();
    network.execute(()->{
     ArrayList<PlaylistImporter.ImportedPlaylist> results=new ArrayList<>();
     int failed=0;
     for(int i=0;i<selected.size();i++){
      PlaylistImporter.NeteaseProfilePlaylist item=selected.get(i);
      final int idx=i+1;
      handler.post(()->{if(!activity.isFinishing() && !activity.isDestroyed() && pd.isShowing())pd.setMessage("正在导入 ("+idx+"/"+selected.size()+")："+item.name);});
      try{
       results.add(PlaylistImporter.fetchNeteasePlaylist(item.id,item.name,msg->handler.post(()->{
        if(!activity.isFinishing() && !activity.isDestroyed() && pd.isShowing())pd.setMessage("("+idx+"/"+selected.size()+") "+msg);
       })));
      }catch(Exception ignored){failed++;}
     }
     final int failCount=failed;
     handler.post(()->{
      if(activity.isFinishing() || activity.isDestroyed())return;
      pd.dismiss();
      if(results.isEmpty()){Toast.makeText(activity,"所选歌单均无法读取（可能设为私密）",Toast.LENGTH_LONG).show();return;}
      saveImportedPlaylists(activity,service,results,alsoFav,onChanged);
      if(failCount>0)Toast.makeText(activity,"其中 "+failCount+" 个私密或空歌单已跳过",Toast.LENGTH_LONG).show();
     });
    });
   })
   .setNegativeButton("取消",null).create();
  UiStyle.styleDialog(activity,pickDlg,accentColor(activity));
 }

 private static void saveImportedPlaylists(Activity activity,PlayerService service,List<PlaylistImporter.ImportedPlaylist> items,boolean alsoFav,Runnable onChanged){
  int totalSongs=0,createdPlaylists=0;
  ArrayList<PlayerService.Track> firstPlaylistTracks=null;
  String firstTitle="";
  for(PlaylistImporter.ImportedPlaylist imp:items){
   CoverArt.rememberCoverUrls(activity,imp.coverUrls);
   ArrayList<PlayerService.Track> all=imp.tracks;
   if(all.isEmpty())continue;
   if(firstPlaylistTracks==null){firstPlaylistTracks=all;firstTitle=imp.name;}
   int chunks=(all.size()+999)/1000;
   for(int c=0;c<chunks;c++){
    int from=c*1000,to=Math.min(all.size(),from+1000);
    List<PlayerService.Track> slice=all.subList(from,to);
    String baseName=imp.name.length()>34?imp.name.substring(0,34):imp.name;
    String plName=chunks>1?(baseName+"("+(c+1)+")"):baseName;
    try{
     String id=service.playlists().create(plName);
     service.playlists().add(id,slice);
     service.notifyPlaylistTracksAdded(id,slice);
     createdPlaylists++;
     totalSongs+=slice.size();
    }catch(Exception e){
     Toast.makeText(activity,"部分歌单导入受限："+e.getMessage(),Toast.LENGTH_LONG).show();
    }
   }
   if(alsoFav){
    service.addFavoritesBatch(all);
   }
  }
  if(createdPlaylists==0)service.notifyPlaylistChanged(null);
  if(onChanged!=null)onChanged.run();
  if(totalSongs==0){Toast.makeText(activity,"未能写入歌曲，请检查歌单上限",Toast.LENGTH_LONG).show();return;}
  final ArrayList<PlayerService.Track> playTracks=firstPlaylistTracks;
  String summary=items.size()==1
   ?("已从 "+items.get(0).platform+" 成功导入「"+firstTitle+"」，共 "+totalSongs+" 首歌曲！\n\n点播放时会自动在油管 + B站双源智能匹配原版音轨并缓存，连播下一首也会提前静默匹配；如果某首歌匹配的版本不满意，点歌词里的「换音源」就能一键切换。")
   :("已成功批量导入 "+createdPlaylists+" 个歌单，共 "+totalSongs+" 首歌曲！\n已存入「歌单」并自动同步云端（如已登录）。");
  AlertDialog doneDlg=new AlertDialog.Builder(activity)
   .setTitle("歌单导入完成")
   .setMessage(summary)
   .setPositiveButton("立即播放",(d,w)->{
    if(playTracks!=null && !playTracks.isEmpty()){
     service.playPlaylist(playTracks,0);
     if(onChanged!=null)onChanged.run();
    }
   })
   .setNegativeButton("好的",null).create();
  UiStyle.styleDialog(activity,doneDlg,accentColor(activity));
 }

 /** Lets the user manually pick a different Bilibili / YouTube version for any auto-matched imported track. */
 static void showSwitchSourceDialog(Activity activity,PlayerService service,PlayerService.Track track,ExecutorService network,Handler handler,Runnable onChanged){
  if(service==null || track==null || !PlaylistImporter.isAutoSource(track.url))return;
  ProgressDialog pd=new ProgressDialog(activity);
  pd.setMessage("正在双源查找「"+track.title+"」可选音源版本…");pd.setCancelable(true);pd.show();
  network.execute(()->{
   final ArrayList<PlayerService.Track> cands=PlaylistImporter.searchCandidatesForTrack(track);
   handler.post(()->{
    if(activity.isFinishing() || activity.isDestroyed() || !pd.isShowing())return;
    pd.dismiss();
    if(cands.isEmpty()){
     Toast.makeText(activity,"未找到更多音源候选，请检查网络或尝试在「找歌」手动搜索",Toast.LENGTH_LONG).show();
     return;
    }
    int limit=Math.min(18,cands.size());
    CharSequence[] labels=new CharSequence[limit];
    for(int i=0;i<limit;i++){
     PlayerService.Track c=cands.get(i);
     String tag=c.url.startsWith("yt:")?"[油管] ":"[B站] ";
     String dur=c.expectedMs>0?String.format(Locale.ROOT," · %d:%02d",c.expectedMs/60000,c.expectedMs/1000%60):"";
     labels[i]=UiStyle.twoLineText((i+1)+". "+tag+c.title,c.artist+dur,Color.WHITE,UiStyle.TEXT_SUB);
    }
    AlertDialog swDlg=new AlertDialog.Builder(activity)
     .setTitle("切换音源版本 · "+track.title)
     .setItems(labels,(d,which)->{
      PlayerService.Track picked=cands.get(which);
      service.bindAutoSource(track.url,picked.url);
      Toast.makeText(activity,"已绑定音源并重新播放："+picked.title,Toast.LENGTH_SHORT).show();
      if(onChanged!=null)onChanged.run();
     })
     .setNegativeButton("取消",null).create();
    UiStyle.styleDialog(activity,swDlg,accentColor(activity));
   });
  });
 }

 private static Button pill(Activity a,float d,String text,Runnable r){
  Button b=new Button(a);b.setText(text);b.setTextColor(Color.WHITE);b.setTextSize(12.5f);b.setAllCaps(false);
  b.setMinWidth(0);b.setMinimumWidth(0);b.setPadding(dp(d,10),0,dp(d,10),0);
  b.setStateListAnimator(null);
  b.setBackground(UiStyle.roundedStrokeBg(a,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,14));
  UiStyle.applyRipple(a,b,false);
  b.setOnClickListener(v->r.run());return b;
 }

 private static void addRowBtn(LinearLayout row,float d,Button b){
  LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(d,40),1);
  int m=dp(d,4);lp.setMargins(m,m,m,m);row.addView(b,lp);
 }

 private static int accentColor(Activity a){ThemePack p=ThemePack.active(a);return p==null?0xffeeeeee:p.accent;}
 private static int dp(float d,float v){return (int)(v*d+0.5f);}
}
