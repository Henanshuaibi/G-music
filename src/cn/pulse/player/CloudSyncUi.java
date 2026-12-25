package cn.pulse.player;
import android.app.*;
import android.content.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.ExecutorService;

/** Cloud account sync and encrypted share-code dialogs extracted from MainActivity. */
final class CloudSyncUi {
 private CloudSyncUi(){}

 static void showAccountDialog(MainActivity act,PlayerService service,ExecutorService network,Handler handler,Runnable afterSync){
  ScrollView scroll=new ScrollView(act);LinearLayout box=new LinearLayout(act);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(act.dp(16),act.dp(8),act.dp(16),act.dp(8));scroll.addView(box);
  TextView info=act.text(CloudAccount.statusSummary(act)+"\n\n说明：采用端到端 AES-256-GCM 加密。在手机和平板登录同一个账号密码，打开应用或点红心会自动双向同步「我的喜欢」与「我的歌单」（取消喜欢与移出歌单也会同步生效）。",12,0xffcccccc);
  info.setGravity(Gravity.LEFT);info.setLineSpacing(0,1.2f);info.setPadding(act.dp(4),act.dp(4),act.dp(4),act.dp(10));box.addView(info);
  LinearLayout.LayoutParams btnLp=new LinearLayout.LayoutParams(-1,act.dp(44));btnLp.setMargins(act.dp(4),act.dp(3),act.dp(4),act.dp(3));
  final AlertDialog[] holder=new AlertDialog[1];
  boolean logged=CloudAccount.isLoggedIn(act);
  if(logged){
   box.addView(act.button("立即双向同步（手机 ↔ 平板）",()->{
    if(service==null){act.toast("播放器正在连接");return;}
    ProgressDialog pd=act.showProgress("正在加密同步云端歌库…",false);
    service.syncCloudAccount((ok,msg)->{if(!act.isFinishing() && !act.isDestroyed()){act.dismissProgress(pd);info.setText(CloudAccount.statusSummary(act));act.toast(msg);act.refresh();if(ok && afterSync!=null)afterSync.run();}});
   }),btnLp);
  }
  box.addView(act.button(logged?"切换账号 / WebDAV 设置":"登录或创建云同步账号（免注册直登）",()->{if(holder[0]!=null)holder[0].dismiss();showLoginDialog(act,service,afterSync);}),btnLp);
  box.addView(act.button("生成传歌暗号（分享歌单给好友）",()->{if(holder[0]!=null)holder[0].dismiss();showShareCreateDialog(act,service,network,handler);}),btnLp);
  box.addView(act.button("输入传歌暗号收歌",()->{if(holder[0]!=null)holder[0].dismiss();showShareReceiveDialog(act,service,network,handler);}),btnLp);
  if(logged){
   box.addView(act.button("退出当前账号（保留本机已有歌曲）",()->{
    CloudAccount.logout(act);if(holder[0]!=null)holder[0].dismiss();act.toast("已退出云账号，本机歌曲已保留");act.refresh();
   }),btnLp);
  }
  holder[0]=new AlertDialog.Builder(act).setTitle("账号与多端云同步").setView(scroll).setNegativeButton("关闭",null).create();
  act.showStyled(holder[0]);
 }

 private static void showLoginDialog(MainActivity act,PlayerService service,Runnable afterSync){
  ScrollView scroll=new ScrollView(act);LinearLayout box=new LinearLayout(act);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(act.dp(18),act.dp(8),act.dp(18),act.dp(4));scroll.addView(box);
  EditText userIn=act.styledInput("自定义账号名（如你的昵称，2～40字）");userIn.setText(CloudAccount.username(act));box.addView(userIn);
  EditText passIn=act.styledInput("同步密码（至少4位，用于端到端加密）");
  passIn.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);passIn.setText(CloudAccount.password(act));box.addView(passIn,act.inputMarginLp());
  TextView advHint=act.text("可选高级项：留空即使用内置免配置加密云；若你有坚果云等 WebDAV 可填下方地址",11,0xff888888);advHint.setGravity(Gravity.LEFT);advHint.setPadding(act.dp(4),act.dp(10),act.dp(4),act.dp(2));box.addView(advHint);
  EditText davUrlIn=act.styledInput("选填 WebDAV 地址 (https://...)");davUrlIn.setTextSize(12);davUrlIn.setText(CloudAccount.webdavUrl(act));box.addView(davUrlIn,act.inputMarginLp());
  EditText davUserIn=act.styledInput("选填 WebDAV 用户名");davUserIn.setTextSize(12);davUserIn.setText(CloudAccount.webdavUser(act));box.addView(davUserIn,act.inputMarginLp());
  EditText davPassIn=act.styledInput("选填 WebDAV 应用密码");davPassIn.setTextSize(12);
  davPassIn.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);davPassIn.setText(CloudAccount.webdavPass(act));box.addView(davPassIn,act.inputMarginLp());
  AlertDialog dlg=new AlertDialog.Builder(act).setTitle("登录 / 创建云同步账号").setMessage("首次输入新账号密码会自动建号；在平板上输入相同账号密码即可自动合并同步。")
   .setView(scroll).setPositiveButton("登录并同步",null).setNegativeButton("取消",null).create();
  dlg.setOnShowListener(x->dlg.getButton(-1).setOnClickListener(v->{
   try{
    CloudAccount.saveCredentials(act,userIn.getText().toString(),passIn.getText().toString(),davUrlIn.getText().toString(),davUserIn.getText().toString(),davPassIn.getText().toString());
   }catch(IllegalArgumentException ex){act.toast(ex.getMessage());return;}
   dlg.dismiss();
   if(service==null){act.toast("账号已保存");return;}
   ProgressDialog pd=act.showProgress("正在连接云端并双向合并喜欢与歌单…",false);
   service.syncCloudAccount((ok,msg)->{if(!act.isFinishing() && !act.isDestroyed()){act.dismissProgress(pd);act.toast(msg);act.refresh();if(ok && afterSync!=null)afterSync.run();}});
  }));
  act.showStyled(dlg);
 }

 private static void showShareCreateDialog(MainActivity act,PlayerService service,ExecutorService network,Handler handler){
  if(service==null)return;
  ArrayList<PlaylistStore.Playlist> pls=service.playlists().list();
  ArrayList<String> names=new ArrayList<>();names.add("我的喜欢（"+service.favorites().size()+" 首）");
  for(PlaylistStore.Playlist p:pls)names.add("歌单："+p.name+"（"+p.tracks.size()+" 首）");
  act.showStyled(new AlertDialog.Builder(act).setTitle("选择要分享给TA的歌单").setItems(names.toArray(new String[0]),(d,which)->{
   final String bundleTitle=which==0?"TA 分享的喜欢":pls.get(which-1).name;
   final List<PlayerService.Track> songs=which==0?service.favorites():pls.get(which-1).tracks;
   LinearLayout box=new LinearLayout(act);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(act.dp(18),act.dp(8),act.dp(18),act.dp(4));
   EditText codeIn=act.styledInput("留空自动生成 10 位安全暗号（推荐），也可填专属暗号");box.addView(codeIn);
   act.showStyled(new AlertDialog.Builder(act).setTitle("生成传歌暗号 · "+bundleTitle).setMessage("对方在 G music「账号与云同步 → 输入传歌暗号收歌」中填入暗号，即可一键收到全部在线歌曲。留空自动生成高熵随机暗号更安全。")
    .setView(box).setPositiveButton("生成暗号",(d2,w2)->{
     final String rawCode=codeIn.getText().toString().trim();
     if(!rawCode.isEmpty() && CloudAccount.isWeakPublicCode(rawCode)){
      act.toast("提示：短纯数字暗号较易被扫描碰撞，留空可自动生成 10 位安全暗号");
     }
     ProgressDialog pd=act.showProgress("正在加密上传传歌礼包…",false);
     network.execute(()->{
      try{
       final String finalCode=CloudAccount.uploadShareBundle(rawCode,bundleTitle,songs);
       handler.post(()->{
        if(act.isFinishing() || act.isDestroyed())return;act.dismissProgress(pd);
        try{((ClipboardManager)act.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("G music 传歌暗号",finalCode));}catch(Exception ignored){}
        act.showStyled(new AlertDialog.Builder(act).setTitle("传歌暗号已生成并复制").setMessage("暗号："+finalCode+"\n\n已自动复制到剪贴板，发给你的女朋友或好友输入即可收歌！").setPositiveButton("好的",null).create());
       });
      }catch(Exception e){handler.post(()->{if(!act.isFinishing() && !act.isDestroyed()){act.dismissProgress(pd);act.toast(e.getMessage()==null?"生成失败，请检查网络":e.getMessage());}});}
     });
    }).setNegativeButton("取消",null).create());
  }).setNegativeButton("取消",null).create());
 }

 private static void showShareReceiveDialog(MainActivity act,PlayerService service,ExecutorService network,Handler handler){
  if(service==null)return;
  LinearLayout box=new LinearLayout(act);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(act.dp(18),act.dp(8),act.dp(18),act.dp(4));
  EditText codeIn=act.styledInput("输入对方发来的传歌暗号");box.addView(codeIn);
  AlertDialog dlg=new AlertDialog.Builder(act).setTitle("输入传歌暗号收歌").setView(box).setPositiveButton("接收歌单",null).setNegativeButton("取消",null).create();
  dlg.setOnShowListener(x->dlg.getButton(-1).setOnClickListener(v->{
   final String raw=codeIn.getText().toString().trim();
   if(raw.length()<4){codeIn.setError("请输入至少 4 位暗号");return;}
   dlg.dismiss();
   ProgressDialog pd=act.showProgress("正在解密接收歌单…",false);
   network.execute(()->{
    try{
     final CloudAccount.ShareBundle bundle=CloudAccount.downloadShareBundle(raw);
     handler.post(()->{
      if(act.isFinishing() || act.isDestroyed() || service==null)return;act.dismissProgress(pd);
      String plName=bundle.title.length()>36?bundle.title.substring(0,36):bundle.title;
      String id=service.playlists().create(plName);
      service.playlists().add(id,bundle.tracks);
      service.notifyPlaylistTracksAdded(id,bundle.tracks);
      act.showStyled(new AlertDialog.Builder(act).setTitle("已收到「"+plName+"」").setMessage("共 "+bundle.tracks.size()+" 首好歌已存入你的歌单！")
       .setPositiveButton("立即播放",(d2,w2)->service.playPlaylist(bundle.tracks,0))
       .setNeutralButton("同时加入我的喜欢",(d2,w2)->{service.addFavoritesBatch(bundle.tracks);service.playPlaylist(bundle.tracks,0);act.refresh();})
       .setNegativeButton("稍后听",null).create());
      act.refresh();
     });
    }catch(Exception e){handler.post(()->{if(!act.isFinishing() && !act.isDestroyed()){act.dismissProgress(pd);act.toast(e.getMessage()==null?"接收失败，请检查暗号或网络":e.getMessage());}});}
   });
  }));
  act.showStyled(dlg);
 }
}
