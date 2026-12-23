package com.seekstars.muselauncher;

import java.util.ArrayList;
import java.util.List;

public class Account {
    public final long id;
    public String name;
    /** 文字头像：1-2 个字符或 emoji，默认 "m"；设置图片头像后作为图片清除时的回退 */
    public String avatar = "m";

    /** 图片头像：true 时使用 AvatarStore 保存的 acct_<id>.png（照片/SVG 转换而来） */
    public boolean hasImage;
    /** 图片头像是否由网页虚拟形象自动同步（手动上传为 false，自动同步不覆盖手动图） */
    public boolean autoAvatar;

    /** 桌面快捷方式令牌：创建 pinned shortcut 时生成，启动时校验（防第三方 intent 冒开账号） */
    public String shortcutToken;
    /**
     * 手动填写的代理链接（旧字段名 proxy，旧数据/备份兼容）。与订阅选择
     * 分开存，见 {@link ProxySources}；消费方一律用 {@link #currentProxy()}，
     * 不要直接读本字段当「当前代理」。
     */
    public String proxy = "";
    /** 订阅节点引用 sub://&lt;id&gt;/&lt;节点名&gt;（不含凭据），空 = 没选过订阅节点 */
    public String proxySubscription = "";
    /** 当前启用来源：manual / subscription / none / ""（未设置，按有值的一份推断） */
    public String proxySource = "";

    /** 三份合起来的规范化视图（旧单字段 sub:// 会在这里归到订阅引用）。 */
    public ProxySources proxySources() {
        return ProxySources.of(proxy, proxySubscription, proxySource);
    }

    public void setProxySources(ProxySources sources) {
        ProxySources v = sources == null ? ProxySources.empty() : sources;
        proxy = v.manual;
        proxySubscription = v.subscription;
        proxySource = v.active;
    }

    /** 账号当前选中的代理（手动或订阅引用）；空 = 账号不设代理，走全局/直连。 */
    public String currentProxy() {
        return proxySources().current();
    }
    /** 标签（侧栏可按标签搜索） */
    public List<String> tags = new ArrayList<>();
    /** 登录态：运行时从 CookieManager 探测，不持久化 */
    public boolean logged;
    /** 周额已用百分比（0~100，-1 表示尚未探测） */
    public int weeklyPercentUsed = -1;
    /** 周额重置时间戳（Unix 毫秒，0 表示未知） */
    public long weeklyResetAtMs;
    /** 额外使用额度余额（-1 表示尚未探测） */
    public long topupBalance = -1L;
    /** Muse 返回的额外额度展示文案（如「已使用 0%（剩余 310 亿个词元）」），用于准确换算 xxxB */
    public String topupLabel = "";
    /** 是否处于休眠组（离线收纳、保留 Profile 登录态与额度缓存，点「启用」免密恢复上线） */
    public boolean hibernated;

    public Account(long id, String name) {
        this.id = id;
        this.name = name;
    }
}
