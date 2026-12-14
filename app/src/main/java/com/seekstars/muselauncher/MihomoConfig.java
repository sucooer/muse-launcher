package com.seekstars.muselauncher;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

// mihomo 配置模板与控制器 API JSON 辅助
public final class MihomoConfig {

    static final String PROVIDER_FILE = "provider.data";
    static final String GROUP = "SELECT";
    static final String PROVIDER = "sub";

    private MihomoConfig() {}

    // 生成 config.yaml：dns 关闭走系统解析；空组回退 REJECT 保证失败即断网；
    // rules 必须加引号；控制器仅回环并配随机 secret；store-selected 关闭避免旧选择残留
    static String configYaml(String secret, int mixedPort, int controllerPort) {
        StringBuilder sb = new StringBuilder();
        sb.append("mixed-port: ").append(mixedPort).append("\n");
        sb.append("allow-lan: false\n");
        sb.append("bind-address: 127.0.0.1\n");
        sb.append("mode: rule\n");
        sb.append("log-level: warning\n");
        sb.append("ipv6: false\n");
        sb.append("external-controller: 127.0.0.1:").append(controllerPort).append("\n");
        sb.append("secret: ").append(yamlQuote(secret)).append("\n");
        sb.append("profile:\n");
        sb.append("  store-selected: false\n");
        sb.append("  store-fake-ip: false\n");
        sb.append("dns:\n");
        sb.append("  enable: false\n");
        sb.append("proxy-providers:\n");
        sb.append("  ").append(PROVIDER).append(":\n");
        sb.append("    type: file\n");
        sb.append("    path: ./").append(PROVIDER_FILE).append("\n");
        sb.append("    health-check:\n");
        sb.append("      enable: false\n");
        sb.append("    override:\n");
        sb.append("      udp: true\n");
        sb.append("proxy-groups:\n");
        sb.append("  - name: ").append(GROUP).append("\n");
        sb.append("    type: select\n");
        sb.append("    use: [").append(PROVIDER).append("]\n");
        sb.append("    empty-fallback: REJECT\n");
        sb.append("rules: [\"MATCH,").append(GROUP).append("\"]\n");
        return sb.toString();
    }

    // YAML 双引号标量转义
    static String yamlQuote(String s) {
        if (s == null) s = "";
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': sb.append("\\\\"); break;
                case '"': sb.append("\\\""); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    // 从 provider JSON 提取节点名列表
    static List<String> nodeNames(String providerJson) {
        List<String> out = new ArrayList<>();
        if (providerJson == null) return out;
        try {
            JSONObject root = new JSONObject(providerJson);
            JSONArray arr = root.optJSONArray("proxies");
            if (arr == null) return out;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String name = o.optString("name", "");
                if (!name.isEmpty()) out.add(name);
            }
        } catch (Exception e) {
            return new ArrayList<>();
        }
        return out;
    }

    // 查询指定节点的 udp 字段
    static Boolean nodeUdp(String providerJson, String name) {
        if (providerJson == null || name == null) return null;
        try {
            JSONObject root = new JSONObject(providerJson);
            JSONArray arr = root.optJSONArray("proxies");
            if (arr == null) return null;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                if (name.equals(o.optString("name", ""))) {
                    if (!o.has("udp")) return null;
                    return o.optBoolean("udp", false);
                }
            }
        } catch (Exception e) {
            return null;
        }
        return null;
    }

    // 选择节点请求体
    static String selectBody(String name) {
        try {
            JSONObject o = new JSONObject();
            o.put("name", name == null ? "" : name);
            return o.toString();
        } catch (Exception e) {
            return "{\"name\":\"\"}";
        }
    }
}
