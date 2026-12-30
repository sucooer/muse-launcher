package com.seekstars.muselauncher;

import org.json.JSONObject;

/** Export production scripts to the offline DOM tests without a WebView or an Android build. */
public final class QuickAskScriptFixture {
    public static void main(String[] args) {
        String page = args[0], key = args[1], caption = args[2], name = args[3];
        int bytes = Integer.parseInt(args[4]);
        long expires = Long.parseLong(args[5]);
        JSONObject scripts = new JSONObject();
        for (int i = 0; i < 2; i++) {
            scripts.put("part" + i, QuickAskHelper.buildImageChunkScript(page, key, i, args[6 + i],
                    name, "image/png", bytes, expires));
        }
        scripts.put("fill", QuickAskHelper.buildFillScript(caption, page, key));
        scripts.put("imageOnly", QuickAskHelper.buildFillScript("", page, key));
        scripts.put("text", QuickAskHelper.buildFillComposerOnlyScript(caption, page));
        System.out.print(scripts);
    }
}
