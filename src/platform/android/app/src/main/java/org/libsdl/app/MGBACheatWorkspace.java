/* SPDX-License-Identifier: MPL-2.0 */
package org.libsdl.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/** Local adaptation of the user's dual-column editor. Applying commits the whole list atomically. */
final class MGBACheatWorkspace {
    private static final String PAGE = "file:///android_asset/mgba-cheats.html";
    private final Activity activity;
    private final String rom;
    private final SharedPreferences preferences;
    private final WebView view;
    private AlertDialog dialog;
    private String baseline;
    private boolean applying;

    static void show(Activity activity) {
        if (MGBAMenu.filesBusy()) return;
        new MGBACheatWorkspace(activity).open();
    }

    private MGBACheatWorkspace(Activity activity) {
        this.activity = activity;
        rom = MGBAMenu.nativeRomPath();
        preferences = activity.getSharedPreferences("mgba_cheat_workspace", Activity.MODE_PRIVATE);
        view = new WebView(activity);
        view.setFocusable(true);
        view.setFocusableInTouchMode(true);
    }

    private void open() {
        baseline = MGBACheats.nativeAction(0,0,0,false,null,null,0);
        JSONObject initial = new JSONObject();
        try {
            initial.put("groups",new JSONArray(baseline));
            String saved = preferences.getString(rom, null);
            if (saved != null) {
                JSONObject state = new JSONObject(saved);
                if (baseline.equals(state.optString("baseline"))
                        || sameCheatsIgnoringDuplicates(baseline,state.optString("baseline")))
                    initial.put("draft",state.getJSONObject("draft"));
            }
        } catch (Exception e) {
            view.destroy();
            new MGBAUi.Builder(activity).setTitle("无法读取金手指").setMessage(baseline)
                .setPositiveButton("返回",(d,w)->MGBAMenu.fileManagerBack(activity)).show();
            return;
        }
        view.getSettings().setJavaScriptEnabled(true);
        view.getSettings().setAllowFileAccess(false);
        view.getSettings().setAllowContentAccess(false);
        view.getSettings().setBlockNetworkLoads(true);
        view.setWebChromeClient(new android.webkit.WebChromeClient());
        view.addJavascriptInterface(this,"AndroidCheats");
        final String json = initial.toString();
        view.setWebViewClient(new WebViewClient() {
            private boolean initialized;
            @Override public boolean shouldOverrideUrlLoading(WebView web, WebResourceRequest request) { return true; }
            @Override public boolean shouldOverrideUrlLoading(WebView web, String url) { return true; }
            @Override public void onPageFinished(WebView web, String url) {
                if (PAGE.equals(url) && !initialized) {
                    initialized=true;web.evaluateJavascript("initializeCheats("+json+")",null);
                }
            }
        });
        dialog = new MGBAUi.Builder(activity).setView(view).create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnKeyListener((d,key,event)-> {
            if (key == android.view.KeyEvent.KEYCODE_BACK) {
                if (event.getAction() == android.view.KeyEvent.ACTION_UP) view.evaluateJavascript("document.getElementById('back').click()",null);
                return true;
            }
            return false;
        });
        dialog.setOnDismissListener(d->{ view.removeJavascriptInterface("AndroidCheats"); view.destroy(); });
        dialog.show();
        // HTML inputs are not visible to AlertDialog's text-editor detection.
        android.view.Window window = dialog.getWindow();
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
            | android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            | android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        view.requestFocus();
        MGBAUi.wide(activity,dialog,true);
        view.loadUrl(PAGE);
    }

    private static boolean sameCheatsIgnoringDuplicates(String left, String right) {
        try {return cheatKeys(left).equals(cheatKeys(right));}
        catch(Exception e){return false;}
    }

    private static java.util.Map<String,Boolean> cheatKeys(String json) throws Exception {
        java.util.Map<String,Boolean> result=new java.util.LinkedHashMap<>();
        JSONArray groups=new JSONArray(json);
        for(int i=0;i<groups.length();i++) {
            JSONObject group=groups.getJSONObject(i);
            String code=group.optString("code").replaceAll("[ \\t\\r]","").toUpperCase(java.util.Locale.ROOT);
            String format=group.optString("directives").trim().toUpperCase(java.util.Locale.ROOT);
            String key=new JSONArray().put(format).put(code).put(code.isEmpty()?group.optString("name"):"").toString();
            result.put(key,Boolean.TRUE.equals(result.get(key)) || group.optBoolean("enabled"));
        }
        return result;
    }

    @JavascriptInterface public void close() {
        activity.runOnUiThread(()->{if (!applying && dialog.isShowing()) {dialog.dismiss();MGBAMenu.fileManagerBack(activity);}});
    }
    @JavascriptInterface public void tools() {
        activity.runOnUiThread(()->{if (!applying && dialog.isShowing()) {dialog.dismiss();MGBACheats.more(activity);}});
    }
    @JavascriptInterface public void apply(String payload) {
        activity.runOnUiThread(()->{
            if (!dialog.isShowing() || applying) return;
            if (payload == null || payload.length()>512*1024 || rom == null || !rom.equals(MGBAMenu.nativeRomPath()) || MGBAMenu.filesBusy()) {
                result("游戏已切换或正在处理文件，请重新打开页面"); return;
            }
            try {
                JSONObject data = new JSONObject(payload);
                JSONArray groups = data.getJSONArray("groups");
                if (groups.length()>128) throw new IllegalArgumentException("最多 128 组金手指");
                StringBuilder text = new StringBuilder();
                for (int i=0;i<groups.length();i++) {
                    JSONObject group=groups.getJSONObject(i);
                    String name=group.getString("name").trim(), code=group.getString("code");
                    if (validationError(group) != null) continue;
                    text.append("!reset\n");
                    if (!group.optBoolean("enabled")) text.append("!disabled\n");
                    String directives=group.optString("directives");
                    for (String directive:directives.split("\n")) {
                        if (directive.isEmpty()) continue;
                        if (!directive.matches("GSAv1( raw)?|PARv3( raw)?")) throw new IllegalArgumentException("不支持的代码格式");
                        text.append('!').append(directive).append('\n');
                    }
                    text.append("# ").append(name).append('\n').append(code).append('\n');
                }
                if (text.length()==0) text.append("!reset\n");
                byte[] bytes=text.toString().getBytes(StandardCharsets.UTF_8);
                if (bytes.length>256*1024) throw new IllegalArgumentException("代码总量超过 256 KiB");
                if (!baseline.equals(MGBACheats.nativeAction(0,0,0,false,null,null,0)))
                    throw new IllegalArgumentException("金手指列表已变化，请重新打开页面");
                File candidate=File.createTempFile("cheat-workspace-",".cheats",activity.getCacheDir());
                try (FileOutputStream stream=new FileOutputStream(candidate)) {stream.write(bytes);}
                applying=true;
                MGBACheats.run(activity,5,1,0,false,null,candidate.getAbsolutePath(),data.optInt("backups")&3,error->{
                    candidate.delete();
                    applying=false;
                    if (error==null) {
                        baseline=MGBACheats.nativeAction(0,0,0,false,null,null,0);
                        try {
                            JSONObject state=new JSONObject().put("baseline",baseline).put("draft",data.getJSONObject("draft"));
                            if (!preferences.edit().putString(rom,state.toString()).commit()) error="已应用代码，但编辑布局保存失败";
                        } catch (Exception e) { error="已应用代码，但编辑布局保存失败"; }
                    }
                    result(error);
                });
            } catch (Exception e) { result(e.getMessage()); }
        });
    }

    private String validationError(JSONObject group) {
        String name=group.optString("name").trim(), code=group.optString("code");
        if (name.isEmpty() || name.getBytes(StandardCharsets.UTF_8).length>240
                || name.indexOf('\n')>=0 || name.indexOf('\r')>=0 || name.indexOf(0)>=0) return "名称为空或过长";
        if (code.trim().isEmpty() || code.getBytes(StandardCharsets.UTF_8).length>32768) return "代码为空或过长";
        for (String line:code.split("\\n")) {
            if (!line.trim().isEmpty() && !line.trim().matches("[0-9a-fA-F \t:-]+")) return "代码含无效字符";
        }
        String directives=group.optString("directives");
        for (String directive:directives.split("\\n")) {
            if (!directive.isEmpty() && !directive.matches("GSAv1( raw)?|PARv3( raw)?")) return "不支持的代码格式";
        }
        return MGBACheats.nativeAction(9,0,0,false,directives,code,0);
    }

    @JavascriptInterface public void validate(String payload, int ticket) {
        activity.runOnUiThread(()->{
            if (!dialog.isShowing() || applying) return;
            if (payload==null || payload.length()>512*1024 || rom==null || !rom.equals(MGBAMenu.nativeRomPath())
                    || MGBAMenu.filesBusy()) return;
            JSONArray errors=new JSONArray();
            try {
                JSONArray groups=new JSONArray(payload);
                if (groups.length()>128) return;
                for (int i=0;i<groups.length();i++) {
                    String error=validationError(groups.getJSONObject(i));
                    errors.put(error==null ? JSONObject.NULL : error);
                }
                view.evaluateJavascript("cheatValidation("+ticket+","+errors+")",null);
            } catch (Exception e) { result("无法验证代码"); }
        });
    }

    private void result(String error) {
        if (dialog.isShowing()) view.evaluateJavascript("cheatResult("+(error==null?"null":JSONObject.quote(error))+")",null);
    }
}
