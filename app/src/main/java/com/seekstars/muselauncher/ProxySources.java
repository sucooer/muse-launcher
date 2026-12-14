package com.seekstars.muselauncher;

import java.util.Objects;

/**
 * 代理来源值对象：同时保存手动链接与订阅节点引用，以及当前激活来源。
 * 不可变，切换来源不会丢失另一份数据。
 */
public final class ProxySources {

    public static final String MANUAL = "manual";
    public static final String SUBSCRIPTION = "subscription";
    public static final String NONE = "none";
    public static final String UNSET = "";

    public final String manual;
    public final String subscription;
    public final String active;

    private ProxySources(String manual, String subscription, String active) {
        this.manual = manual;
        this.subscription = subscription;
        this.active = active;
    }

    /** 规范化构造：处理 null/trim、旧数据降级、激活来源推断。 */
    public static ProxySources of(String manual, String subscription, String active) {
        String m = manual == null ? "" : manual.trim();
        String s = subscription == null ? "" : subscription.trim();
        String a = active == null ? "" : active.trim();

        // 规则2：manual 字段里存的是订阅引用，说明是旧单字段数据被覆盖，订阅优先
        if (SubscriptionRef.isSubscriptionRef(m)) {
            return new ProxySources("", m, SUBSCRIPTION);
        }

        // 规则3：合法 active 原样保留（即使对应值为空，代表用户显式选择）
        if (MANUAL.equals(a) || SUBSCRIPTION.equals(a) || NONE.equals(a)) {
            return new ProxySources(m, s, a);
        }

        // 规则4：非法/空 active 时推断
        String inferred;
        if (!m.isEmpty()) {
            inferred = MANUAL;
        } else if (!s.isEmpty()) {
            inferred = SUBSCRIPTION;
        } else {
            inferred = UNSET;
        }
        // 规则5：非引用的 subscription 字符串原样保留
        return new ProxySources(m, s, inferred);
    }

    /** 旧版单字段数据迁移。 */
    public static ProxySources legacy(String single) {
        return of(single, "", "");
    }

    public static ProxySources empty() {
        return new ProxySources("", "", UNSET);
    }

    /** 当前激活来源对应的值；NONE/UNSET 返回空串。 */
    public String current() {
        if (MANUAL.equals(active)) {
            return manual;
        }
        if (SUBSCRIPTION.equals(active)) {
            return subscription;
        }
        return "";
    }

    /** 设置手动链接并激活手动来源；若 text 是订阅引用，按规则2自动降级。 */
    public ProxySources withManual(String text) {
        return of(text, subscription, MANUAL);
    }

    /** 设置订阅引用并激活订阅来源，保留手动链接。 */
    public ProxySources withSubscription(String ref) {
        return of(manual, ref, SUBSCRIPTION);
    }

    /** 设置激活来源；非法值会经 of() 重新推断。 */
    public ProxySources withActive(String active) {
        return of(manual, subscription, active);
    }

    /** 是否已配置：任一存储值非空，或存在显式激活选择。 */
    public boolean isConfigured() {
        if (!manual.isEmpty() || !subscription.isEmpty()) {
            return true;
        }
        return MANUAL.equals(active) || SUBSCRIPTION.equals(active) || NONE.equals(active);
    }

    /**
     * 落盘时要写的来源：与「按有值的一份推断」相同就返回空串不写，
     * 旧数据迁移后 JSON 不无谓变动；显式 none、空手动却启用手动等
     * 推断不出来的选择才真正落盘。
     */
    public String persistedActive() {
        return active.equals(of(manual, subscription, "").active) ? "" : active;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ProxySources)) {
            return false;
        }
        ProxySources other = (ProxySources) o;
        return manual.equals(other.manual)
                && subscription.equals(other.subscription)
                && active.equals(other.active);
    }

    @Override
    public int hashCode() {
        return Objects.hash(manual, subscription, active);
    }

    /** 脱敏输出：不暴露 manual/subscription 内容，仅显示激活来源与是否已设置。 */
    @Override
    public String toString() {
        return "ProxySources{active=" + active
                + ", manualSet=" + !manual.isEmpty()
                + ", subscriptionSet=" + !subscription.isEmpty()
                + "}";
    }
}
