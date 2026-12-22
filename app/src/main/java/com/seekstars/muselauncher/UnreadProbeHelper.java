package com.seekstars.muselauncher;

/**
 * 未读消息探针：注入每个账号的 Muse 页面，检测新消息并经 MuseUnread 桥回报。
 *
 * 三路信号（任一命中即可）：
 * 1) document.title 的 "(n)" 前缀计数；
 * 2) aria-label / data-unread 里的未读计数；
 * 3) 最后一条 assistant 消息的签名（条数+长度+尾部哈希），内容稳定 2 秒后才回报，
 *    避免流式输出期间反复触发。原生层以首次签名为基线，后台账号签名变化即记一条未读。
 */
final class UnreadProbeHelper {

    private UnreadProbeHelper() {
    }

    static String buildProbeScript() {
        return "(function(){"
                + "if(window.__museUnreadProbe){try{window.__museUnreadProbe.scan();}catch(e){}return;}"
                + "var pendingSig=null,pendingTimer=null,scanTimer=null,lastSent='';"
                + "function hash(s){var h=5381;for(var i=0;i<s.length;i++){h=((h<<5)+h+s.charCodeAt(i))|0;}return h;}"
                + "function titleCount(){var m=/^\\s*\\((\\d+)\\)/.exec(document.title||'');"
                + "return m?parseInt(m[1],10):0;}"
                + "function ariaCount(){var n=0;try{"
                + "var els=document.querySelectorAll('[aria-label*=\"unread\" i],[aria-label*=\"\\u672a\\u8bfb\"],[data-unread]');"
                + "for(var i=0;i<els.length&&i<20;i++){"
                + "var v=els[i].getAttribute('data-unread')||els[i].getAttribute('aria-label')||'';"
                + "var m=/(\\d+)/.exec(v);n+=m?parseInt(m[1],10):1;}}catch(e){}return n;}"
                + "function msgSig(){try{"
                + "var nodes=document.querySelectorAll('[data-message-author-role=\"assistant\"],main article');"
                + "if(!nodes.length)return '';"
                + "var last=nodes[nodes.length-1];"
                + "var t=(last.innerText||last.textContent||'');"
                + "return nodes.length+':'+t.length+':'+hash(t.slice(-800));"
                + "}catch(e){return '';}}"
                + "function send(sig){"
                + "var payload=JSON.stringify({t:titleCount(),a:ariaCount(),s:sig});"
                + "if(payload===lastSent)return;lastSent=payload;"
                + "try{window.MuseUnread.onEvent(payload);}catch(e){}}"
                + "function scan(){var sig=msgSig();"
                + "if(sig!==pendingSig){pendingSig=sig;"
                + "if(pendingTimer)clearTimeout(pendingTimer);"
                + "pendingTimer=setTimeout(function(){send(pendingSig);},2000);"
                + "}else{send(sig);}}"
                + "function schedule(){if(scanTimer)return;"
                + "scanTimer=setTimeout(function(){scanTimer=null;scan();},800);}"
                + "try{new MutationObserver(schedule).observe(document.documentElement,"
                + "{subtree:true,childList:true,characterData:true});}catch(e){}"
                + "setInterval(scan,5000);scan();"
                + "window.__museUnreadProbe={scan:scan};"
                + "})();";
    }
}
