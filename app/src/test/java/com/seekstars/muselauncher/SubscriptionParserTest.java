package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;

/** 订阅内容解析（合成数据，纯 JVM）。 */
public class SubscriptionParserTest {

    private static String b64(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    private static String b64UrlNoPad(String s) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void yamlBlockFlowQuotedAndGroupsIgnored() {
        String yaml = String.join("\n",
                "mixed-port: 7890",
                "proxies:",
                "  - name: 香港 01",
                "    type: ss",
                "    server: example.invalid",
                "  - type: vmess",
                "    name: \"JP: 东京, 02\"",
                "    ws-opts:",
                "      name: 嵌套的假名字",
                "      headers: {Host: example.invalid}",
                "  - {name: 'It''s SG', type: trojan, server: example.invalid, port: 443}",
                "  - {type: ss, ws-opts: {name: 假的}, name: 台湾 03, port: 8388}",
                "  # - name: 注释节点",
                "  - name: 香港 01",
                "    type: ss",
                "  - type: ss",
                "    server: 无名.invalid",
                "proxy-groups:",
                "  - name: 节点选择",
                "    type: select",
                "rules:",
                "  - MATCH,节点选择");
        SubscriptionParser.Result r = SubscriptionParser.parse(yaml);
        assertEquals(SubscriptionParser.Format.YAML, r.format);
        assertEquals(Arrays.asList("香港 01", "JP: 东京, 02", "It's SG", "台湾 03"),
                r.nodeNames());
        assertNull(r.nodes.get(0).link);
    }

    @Test
    public void yamlSameIndentListAndMultilineFlow() {
        String yaml = String.join("\n",
                "proxies:",
                "- name: A",
                "  type: ss",
                "- {name: \"B \\u6e2f\",",
                "   type: ss, port: 1}",
                "proxy-groups:",
                "- name: 组");
        assertEquals(Arrays.asList("A", "B 港"),
                SubscriptionParser.parse(yaml).nodeNames());
    }

    @Test
    public void yamlFlowListQuotedKeyAndComments() {
        assertEquals(Arrays.asList("一", "二"),
                SubscriptionParser.parse(
                        "proxies: [{name: 一, type: ss},\n  {\"name\": \"二\", type: ss}]\n"
                                + "rules: []").nodeNames());
        assertEquals(Collections.singletonList("带#号"),
                SubscriptionParser.parse("proxies:\n  - name: 带#号 # 这是注释\n    type: ss")
                        .nodeNames());
        assertEquals(Collections.singletonList("锚点名"),
                SubscriptionParser.parse("proxies:\n  - name: &a 锚点名\n    type: ss")
                        .nodeNames());
    }

    @Test
    public void yamlEmptyAndProvidersOnly() {
        SubscriptionParser.Result empty = SubscriptionParser.parse("proxies: []\nrules: []");
        assertEquals(SubscriptionParser.Format.YAML, empty.format);
        assertTrue(empty.nodes.isEmpty());
        // 只有 proxy-providers：不拿里面的 url 猜节点
        SubscriptionParser.Result p = SubscriptionParser.parse(String.join("\n",
                "proxy-providers:",
                "  p1:",
                "    type: http",
                "    url: https://example.invalid/sub"));
        assertTrue(p.nodes.isEmpty());
    }

    @Test
    public void uriListNames() {
        String vmess = "vmess://" + b64(
                "{\"v\":\"2\",\"ps\":\"VM 节点\",\"add\":\"example.invalid\",\"port\":\"443\"}");
        String ssr = "ssr://" + b64UrlNoPad("example.invalid:8388:origin:aes-256-cfb:plain:"
                + b64UrlNoPad("pw") + "/?remarks=" + b64UrlNoPad("SSR 节点") + "&group=x");
        String content = String.join("\n",
                "vless://00000000-0000-0000-0000-000000000000@example.invalid:443"
                        + "?security=tls#%E9%A6%99%E6%B8%AF%2001",
                vmess,
                ssr,
                "trojan://pw@example.invalid:443?remarks=%E5%A4%87%E6%B3%A8%E5%90%8D",
                "ss://YWVzLTI1Ni1nY206cHc=@example.invalid:8388",
                "",
                "这不是链接",
                "sub://1/不该出现");
        SubscriptionParser.Result r = SubscriptionParser.parse(content);
        assertEquals(SubscriptionParser.Format.URI_LIST, r.format);
        assertEquals(Arrays.asList("香港 01", "VM 节点", "SSR 节点", "备注名", "SS-5"),
                r.nodeNames());
        assertEquals(vmess, r.find("VM 节点").link);
    }

    @Test
    public void uriDuplicatesDisambiguated() {
        String content = String.join("\n",
                "ss://a@example.invalid:1#同名",
                "ss://b@example.invalid:2#同名%20(2)",
                "ss://c@example.invalid:3#同名");
        assertEquals(Arrays.asList("同名", "同名 (2)", "同名 (3)"),
                SubscriptionParser.parse(content).nodeNames());
    }

    @Test
    public void base64WholeContent() {
        String links = "ss://a@example.invalid:1#甲\nss://b@example.invalid:2#乙\n";
        assertEquals(Arrays.asList("甲", "乙"),
                SubscriptionParser.parse(b64(links)).nodeNames());
        // url-safe、缺 padding、带换行
        String wrapped = b64UrlNoPad(links);
        wrapped = wrapped.substring(0, 20) + "\n" + wrapped.substring(20);
        assertEquals(Arrays.asList("甲", "乙"),
                SubscriptionParser.parse(wrapped).nodeNames());
        // base64 里装 YAML 也认
        assertEquals(Collections.singletonList("丙"),
                SubscriptionParser.parse(b64("proxies:\n  - name: 丙\n    type: ss\n"))
                        .nodeNames());
    }

    @Test
    public void junkIsUnknownEmpty() {
        for (String s : new String[]{null, "", "  \n ", "<html>403 Forbidden</html>",
                "{\"error\":\"invalid token\"}", "!!!not base64!!!"}) {
            SubscriptionParser.Result r = SubscriptionParser.parse(s);
            assertTrue(String.valueOf(s), r.nodes.isEmpty());
        }
    }

    @Test
    public void disappearedDetection() {
        assertEquals(Arrays.asList("乙", "丁"), SubscriptionParser.disappeared(
                Arrays.asList("甲", "乙", "乙", "丙", "丁"), Arrays.asList("丙", "甲", "戊")));
        assertTrue(SubscriptionParser.disappeared(null, Arrays.asList("甲")).isEmpty());
        assertEquals(Collections.singletonList("甲"),
                SubscriptionParser.disappeared(Collections.singletonList("甲"), null));
    }
}
