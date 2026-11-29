/* SPDX-License-Identifier: MPL-2.0 */
package org.libsdl.app;

import android.app.*;
import android.net.Uri;
import android.text.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;

final class MGBACheats {
    private static final ExecutorService IO=Executors.newSingleThreadExecutor();
    private static volatile boolean busy;
    static boolean isBusy(){return busy;}
    interface Result { void done(String error); }
    static native String nativeAction(int action,int index,int format,boolean enabled,String name,String text,int backups);
    static void show(Activity a) { MGBACheatWorkspace.show(a); }

    private static void chooseChange(Activity a, String title, String message, String confirm,
            int action, int index, boolean enabled, String path) {
        MGBAUi.chooseBackup(a,title,message,confirm,true,
            flags->run(a,action,index,0,enabled,null,path,flags,err->finish(a,err)),()->show(a));
    }
    static void more(Activity a){new MGBAUi.Builder(a).setTitle("金手指工具").setItems(new String[]{"导入文件（追加／替换）…","导出当前金手指…","全部关闭","清空列表…","触发金手指按键一次并返回游戏"},(d,w)->{
        if(w==0)MGBAMenu.pickSystemFiles(a,7106,()->show(a));
        else if(w==1)run(a,6,0,0,false,null,null,0,result->{if(result==null || !result.startsWith("/"))error(a,result,()->show(a));else MGBABrowser.exportCopy(a,Uri.fromFile(new File(result)),"mgba-cheats.cheats",()->show(a));});
        else if(w==2)chooseChange(a,"关闭全部金手指？","关闭后，已经生效的修改可能会保留。","全部关闭",4,0,false,null);else if(w==3)confirmClear(a);
        else run(a,8,0,0,false,null,null,0,err->{if(err!=null)error(a,err,()->show(a));else MGBAMenu.returnToGame();});
    }).setNegativeButton("返回",(d,w)->show(a)).setOnCancelListener(d->show(a)).show();}
    static void confirmClear(Activity a) {
        chooseChange(a,"清空金手指列表？","将移除当前游戏的全部金手指。","清空",7,0,false,null);
    }
    static void importFile(Activity a,String path) {
        new MGBAUi.Builder(a).setTitle("导入金手指文件")
            .setMessage("支持 mGBA .cheats 和 Libretro .cht。导入后沿用文件内开关。")
            .setPositiveButton("追加",(d,w)->chooseChange(a,"追加金手指？","将保留目前的条目。","追加",5,0,false,path))
            .setNeutralButton("替换",(d,w)->chooseChange(a,"替换当前金手指？","将替换当前游戏的金手指列表。","替换",5,1,false,path))
            .setNegativeButton("取消",(d,w)->show(a)).setOnCancelListener(d->show(a)).show();
    }
    private static void finish(Activity a,String error){if(error!=null)error(a,error,()->show(a));else show(a);}
    static void run(Activity a,int action,int index,int type,boolean enabled,String name,String text,int backups,Result done){
        if(busy || MGBAMenu.filesBusy()){Toast.makeText(a,"正在处理文件，请稍候",Toast.LENGTH_SHORT).show();return;}busy=true;AlertDialog wait=new MGBAUi.Builder(a).setTitle("正在处理金手指").setMessage(action==6?"生成导出副本…":"检查金手指…").setCancelable(false).show();
        IO.execute(()->{String result=nativeAction(action,index,type,enabled,name,text,backups);a.runOnUiThread(()->{busy=false;wait.dismiss();if(!a.isFinishing() && !a.isDestroyed())done.done(result);});});
    }
    private static void error(Activity a,String message,Runnable back){new MGBAUi.Builder(a).setTitle("金手指操作未完成").setMessage(message==null?"核心未返回有效结果":message).setPositiveButton("返回",(d,w)->back.run()).setOnCancelListener(d->back.run()).show();}
}
