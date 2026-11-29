/* SPDX-License-Identifier: MPL-2.0 */
package org.libsdl.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class MGBADeveloper {
    private static final int PICK_SCRIPT = 7130;
    private static final int MAX_SCRIPT = 32768;
    private static final int STATUS = 0, INSPECT = 1, STEP = 2, START = 3, STOP = 4;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final String EXAMPLE = "console:log('Lua 已启动')\n"
        + "callbacks:add('frame', function()\n"
        + "  local frame = emu:currentFrame()\n"
        + "  if frame % 60 == 0 then console:log('Frame: ' .. frame) end\n"
        + "end)\n";
    private static volatile boolean busy;
    private static Runnable pickerBack;
    private static String pickerRom;

    static boolean isBusy() { return busy; }
    private static native byte[] nativeAction(int action, int address, byte[] source);

    static void show(Activity a, Runnable back) {
        new MGBAUi.Builder(a).setTitle("调试与 Lua")
            .setItems(new String[]{"CPU 与内存", "Lua 脚本"}, (d, which) -> {
                Runnable parent = () -> show(a, back);
                if (which == 0) debugger(a, parent);
                else lua(a, parent);
            }).setNegativeButton("返回", (d,w) -> back.run()).setOnCancelListener(d -> back.run()).show();
    }

    private static String action(int which, int address, byte[] source) {
        byte[] output = nativeAction(which, address, source);
        return output == null || output.length == 0 ? "游戏已关闭" : new String(output, StandardCharsets.UTF_8);
    }

    private static LinearLayout column(Activity a) {
        LinearLayout view = new LinearLayout(MGBAUi.context(a));
        view.setOrientation(LinearLayout.VERTICAL);
        int pad = MGBAUi.dp(a,16);
        view.setPadding(pad,0,pad,0);
        return view;
    }

    private static TextView output(LinearLayout view) {
        ScrollView scroll = new ScrollView(view.getContext());
        TextView text = new TextView(view.getContext());
        text.setTypeface(Typeface.MONOSPACE);
        text.setTextSize(13);
        text.setTextIsSelectable(true);
        scroll.addView(text);
        view.addView(scroll,new LinearLayout.LayoutParams(-1,MGBAUi.dp(view.getContext(),168)));
        return text;
    }

    private static void debugger(Activity a, Runnable back) {
        LinearLayout body = column(a);
        EditText address = new EditText(body.getContext());
        address.setSingleLine(true);
        address.setHint("十六进制起始地址");
        boolean gb = MGBAMenu.nativeGetPlatform() == 1;
        address.setText(gb ? "C000" : "02000000");
        body.addView(address);
        TextView info = output(body);
        Runnable refresh = () -> inspect(address, info, INSPECT);
        AlertDialog dialog = new MGBAUi.Builder(a).setTitle("CPU 与内存").setView(body)
            .setPositiveButton("单步",null).setNeutralButton("查看",null)
            .setNegativeButton("返回",(d,w)->back.run()).setOnCancelListener(d->back.run()).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->inspect(address,info,STEP));
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->refresh.run());
        refresh.run();
        MGBAUi.wide(a,dialog,false);
    }

    private static void inspect(EditText field, TextView info, int which) {
        String hex = field.getText().toString().trim();
        if (hex.startsWith("0x") || hex.startsWith("0X")) hex = hex.substring(2);
        if (!hex.matches("[0-9a-fA-F]{1,8}")) {
            field.setError("请输入十六进制地址");
            return;
        }
        info.setText(action(which, (int) Long.parseLong(hex,16), null));
    }

    private static void lua(Activity a, Runnable back) {
        LinearLayout body = column(a);
        TextView info = output(body);
        info.setText(action(STATUS,0,null));
        Runnable reopen = () -> lua(a,back);
        AlertDialog dialog = new MGBAUi.Builder(a).setTitle("Lua 脚本").setView(body)
            .setPositiveButton("返回游戏",(d,w)->MGBAMenu.returnToGame())
            .setNeutralButton("操作", (d,w)->luaActions(a,reopen))
            .setNegativeButton("返回",(d,w)->back.run()).setOnCancelListener(d->back.run()).show();
        MGBAUi.wide(a,dialog,false);
    }

    private static void luaActions(Activity a, Runnable back) {
        new MGBAUi.Builder(a).setTitle("Lua 操作")
            .setItems(new String[]{"选择 .lua 文件…","运行帧计数示例","停止脚本"},(d,w)->{
                if (w == 0) pick(a,back);
                else if (w == 1) confirm(a, "帧计数示例", EXAMPLE.getBytes(StandardCharsets.UTF_8), MGBAMenu.nativeRomPath(), back);
                else { action(STOP,0,null); back.run(); }
            }).setNegativeButton("返回",(d,w)->back.run()).setOnCancelListener(d->back.run()).show();
    }

    private static void pick(Activity a, Runnable back) {
        pickerBack = back;
        pickerRom = MGBAMenu.nativeRomPath();
        try {
            a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), PICK_SCRIPT);
        } catch (Exception e) {
            pickerBack = null;
            pickerRom = null;
            message(a,"无法打开文件选择器",back);
        }
    }

    static boolean onActivityResult(Activity a, int request, int result, Intent data) {
        if (request != PICK_SCRIPT) return false;
        Runnable back = pickerBack;
        String rom = pickerRom;
        pickerBack = null;
        pickerRom = null;
        if (back == null) return true;
        if (result != Activity.RESULT_OK || data == null || data.getData() == null) {
            back.run();
            return true;
        }
        if (!Objects.equals(rom,MGBAMenu.nativeRomPath()) || !MGBAMenu.isMenuOpen()) return true;
        busy = true;
        AlertDialog wait = new MGBAUi.Builder(a).setTitle("正在读取脚本").setCancelable(false).show();
        IO.execute(()->{
            byte[] script = null;
            String problem = null;
            try (InputStream in = a.getContentResolver().openInputStream(data.getData())) {
                if (in == null) throw new IOException("无法读取所选文件");
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                for (int count; (count=in.read(buffer)) != -1;) {
                    if (out.size()+count > MAX_SCRIPT) throw new IOException("脚本最多 32 KiB");
                    out.write(buffer,0,count);
                }
                script = out.toByteArray();
            } catch (Exception e) {
                problem = e.getMessage();
            }
            final byte[] content = script;
            final String error = problem;
            a.runOnUiThread(()->{
                busy = false;
                boolean showing = wait.isShowing();
                wait.dismiss();
                if (!showing || a.isFinishing() || a.isDestroyed()) return;
                if (content == null) message(a,error,back);
                else confirm(a,"所选 Lua 文件",content,rom,back);
            });
        });
        return true;
    }

    private static void confirm(Activity a, String name, byte[] source, String rom, Runnable back) {
        new MGBAUi.Builder(a).setTitle("运行 " + name + "？")
            .setMessage("只允许读取当前游戏的内存和帧号、输出日志。每次运行会替换现有脚本，切换游戏后停止。")
            .setPositiveButton("运行",(d,w)->{
                if (rom != null && rom.equals(MGBAMenu.nativeRomPath())) {
                    action(START,0,source);
                    back.run();
                } else message(a,"游戏已切换，请重新选择脚本",back);
            }).setNegativeButton("取消",(d,w)->back.run()).setOnCancelListener(d->back.run()).show();
    }

    private static void message(Activity a, String text, Runnable back) {
        new MGBAUi.Builder(a).setTitle("Lua 脚本").setMessage(text == null ? "无法读取脚本" : text)
            .setPositiveButton("返回",(d,w)->back.run()).setOnCancelListener(d->back.run()).show();
    }
}
